package com.hamp.vid.data.innertube

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.javascript.Context as RhinoContext
import org.mozilla.javascript.ContextFactory as RhinoContextFactory
import org.mozilla.javascript.Function as RhinoFunction
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.PriorityQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Generates BotGuard / WebPO Proof-of-Origin tokens using an in-process Mozilla Rhino VM
 * with zero WebView / Chromium renderer dependency.
 */
class AndroidBotGuardPoTokenProvider(
    @Suppress("UNUSED_PARAMETER") context: Context? = null,
    private val httpClient: OkHttpClient
) : PoTokenProvider {

    private class BotGuardExecutionLimitError(message: String) : Error(message)

    private class BoundedRhinoContextFactory(
        private val maxInstructions: Long = 1_500_000_000L,
        private val timeoutMs: Long = 26_000L
    ) : RhinoContextFactory() {
        private class TimedContext(factory: RhinoContextFactory) : RhinoContext(factory) {
            val startedAtMs: Long = System.currentTimeMillis()
            var instructions: Long = 0L
        }

        override fun makeContext(): RhinoContext = TimedContext(this).apply {
            optimizationLevel = -1
            languageVersion = RhinoContext.VERSION_ES6
            instructionObserverThreshold = 100_000
        }

        override fun observeInstructionCount(cx: RhinoContext, instructionCount: Int) {
            val timed = cx as? TimedContext ?: return
            timed.instructions += instructionCount
            if (timed.instructions > maxInstructions) {
                throw BotGuardExecutionLimitError("BotGuard Rhino JS exceeded instruction budget.")
            }
            if (System.currentTimeMillis() - timed.startedAtMs > timeoutMs) {
                throw BotGuardExecutionLimitError("BotGuard Rhino JS exceeded time budget.")
            }
        }
    }

    private inline fun <T> withBoundedRhinoContext(
        timeoutMs: Long = 26_000L,
        maxInstructions: Long = 1_500_000_000L,
        block: (RhinoContext) -> T
    ): T {
        val cx = BoundedRhinoContextFactory(maxInstructions, timeoutMs).enterContext()
        return try {
            block(cx)
        } catch (err: BotGuardExecutionLimitError) {
            throw IllegalStateException(err.message ?: "BotGuard JS execution budget exceeded.", err)
        } finally {
            RhinoContext.exit()
        }
    }

    private val sessionMutex = Mutex()

    @Volatile
    private var cachedSession: WarmBotGuardSession? = null

    @Volatile
    private var lastError: String? = null

    @Volatile
    private var lastFailureAt: Long = 0L

    @Volatile
    private var cachedWaaApiKey: String? = null

    @Volatile
    private var playerIdHint: String? = null

    override fun updatePlayerIdHint(playerId: String?) {
        if (!playerId.isNullOrBlank()) {
            playerIdHint = playerId
        }
    }

    private data class BgChallenge(
        val program: String,
        val globalName: String,
        val interpreterUrl: String? = null,
        val inlineInterpreterJs: String? = null,
        val interpreterArgs: List<Any?> = emptyList()
    )

    private data class IntegrityTokenResult(
        val integrityToken: String?,
        val estimatedTtlMs: Long,
        val fallbackToken: String?
    )

    private data class TimerTask(
        val id: Int,
        val runAtMs: Long,
        val seq: Long,
        val intervalMs: Long?,
        val fn: RhinoFunction,
        val args: Array<Any?>
    ) : Comparable<TimerTask> {
        override fun compareTo(other: TimerTask): Int {
            val timeCmp = runAtMs.compareTo(other.runAtMs)
            return if (timeCmp != 0) timeCmp else seq.compareTo(other.seq)
        }
    }

    class RhinoRuntime(
        val scope: ScriptableObject
    ) {
        private val microtasks = ArrayDeque<Pair<RhinoFunction, Array<Any?>>>()
        private val timers = PriorityQueue<TimerTask>()
        private val cancelledIds = HashSet<Int>()
        private val nextTimerId = AtomicInteger(1)
        private val seqCounter = AtomicLong(0L)
        private val startNano = System.nanoTime()
        private val startWallMs = System.currentTimeMillis().toDouble()
        private val secureRandom = SecureRandom()
        @Volatile var lastAsyncError: String? = null

        fun resetQueues() {
            microtasks.clear()
            timers.clear()
            cancelledIds.clear()
            lastAsyncError = null
        }

        fun perfNowMs(): Double = (System.nanoTime() - startNano) / 1_000_000.0
        fun timeOriginMs(): Double = startWallMs

        fun randomBytes(length: Int): IntArray {
            val safeLen = length.coerceIn(0, 65_536)
            val bytes = ByteArray(safeLen)
            secureRandom.nextBytes(bytes)
            return IntArray(safeLen) { bytes[it].toInt() and 0xFF }
        }

        fun encodeUtf8(text: String?): IntArray {
            val bytes = (text ?: "").toByteArray(Charsets.UTF_8)
            return IntArray(bytes.size) { bytes[it].toInt() and 0xFF }
        }

        fun decodeUtf8(values: Any?): String {
            val bytes = extractByteArray(values)
            return String(bytes, Charsets.UTF_8)
        }

        fun atob(encoded: String?): String {
            val clean = (encoded ?: "").replace("\\s+".toRegex(), "")
            val padded = when (clean.length % 4) {
                2 -> "$clean=="
                3 -> "$clean="
                else -> clean
            }
            val bytes = Base64.getDecoder().decode(padded)
            return String(bytes, Charsets.ISO_8859_1)
        }

        fun btoa(binary: String?): String {
            val bytes = (binary ?: "").toByteArray(Charsets.ISO_8859_1)
            return Base64.getEncoder().encodeToString(bytes)
        }

        fun extractByteArray(jsValue: Any?): ByteArray {
            if (jsValue is ByteArray) return jsValue
            if (jsValue is IntArray) return ByteArray(jsValue.size) { jsValue[it].toByte() }
            if (jsValue is Scriptable) {
                val lenVal = ScriptableObject.getProperty(jsValue, "length")
                if (lenVal is Number) {
                    val len = lenVal.toInt().coerceIn(0, 1_048_576)
                    val out = ByteArray(len)
                    for (i in 0 until len) {
                        val item = ScriptableObject.getProperty(jsValue, i)
                        if (item is Number) {
                            out[i] = (item.toInt() and 0xFF).toByte()
                        }
                    }
                    return out
                }
            }
            return ByteArray(0)
        }

        fun queueMicrotask(fn: Any?) {
            if (fn is RhinoFunction) {
                microtasks.addLast(fn to emptyArray())
            }
        }

        fun setTimer(fn: Any?, delayMs: Double, repeat: Boolean, jsArgs: Any?): Int {
            val id = nextTimerId.getAndIncrement()
            if (fn !is RhinoFunction) return id
            val clampedDelay = delayMs.toLong().coerceIn(0L, 60_000L)
            val argArray: Array<Any?> = if (jsArgs is Scriptable) {
                val lenVal = ScriptableObject.getProperty(jsArgs, "length")
                val len = if (lenVal is Number) lenVal.toInt().coerceIn(0, 32) else 0
                Array(len) { idx -> ScriptableObject.getProperty(jsArgs, idx) }
            } else {
                emptyArray()
            }
            timers.add(
                TimerTask(
                    id = id,
                    runAtMs = System.currentTimeMillis() + clampedDelay,
                    seq = seqCounter.incrementAndGet(),
                    intervalMs = if (repeat) maxOf(1L, clampedDelay) else null,
                    fn = fn,
                    args = argArray
                )
            )
            return id
        }

        fun clearTimer(id: Int) {
            cancelledIds.add(id)
        }

        fun drainUntil(
            cx: RhinoContext,
            timeoutMs: Long = 10_000L,
            stopWhen: () -> Boolean
        ) {
            val deadline = System.currentTimeMillis() + timeoutMs
            var steps = 0
            while (!stopWhen() && System.currentTimeMillis() < deadline && steps < 20_000) {
                if (microtasks.isNotEmpty()) {
                    val (fn, args) = microtasks.removeFirst()
                    steps++
                    runCatching {
                        fn.call(cx, scope, scope, args)
                    }.onFailure { err ->
                        if (err is BotGuardExecutionLimitError) throw err
                        if (lastAsyncError == null) lastAsyncError = err.message ?: err.toString()
                        Log.w(TAG, "Rhino microtask error: ${err.message}")
                    }
                    continue
                }
                while (timers.isNotEmpty() && timers.peek()!!.id in cancelledIds) {
                    cancelledIds.remove(timers.poll()!!.id)
                }
                val nextTimer = timers.peek() ?: break
                val now = System.currentTimeMillis()
                if (nextTimer.runAtMs <= now) {
                    timers.poll()
                    if (nextTimer.id in cancelledIds) {
                        cancelledIds.remove(nextTimer.id)
                        continue
                    }
                    steps++
                    runCatching {
                        nextTimer.fn.call(cx, scope, scope, nextTimer.args)
                    }.onFailure { err ->
                        if (err is BotGuardExecutionLimitError) throw err
                        if (lastAsyncError == null) lastAsyncError = err.message ?: err.toString()
                        Log.w(TAG, "Rhino timer error: ${err.message}")
                    }
                    nextTimer.intervalMs?.let { interval ->
                        if (nextTimer.id !in cancelledIds && !stopWhen()) {
                            timers.add(
                                nextTimer.copy(
                                    runAtMs = System.currentTimeMillis() + interval,
                                    seq = seqCounter.incrementAndGet()
                                )
                            )
                        }
                    }
                } else {
                    val sleepMs = minOf(nextTimer.runAtMs - now, minOf(deadline - now, 15L))
                    if (sleepMs > 0L) {
                        Thread.sleep(sleepMs)
                    }
                }
            }
            // Drain any remaining immediate microtasks queued by callbacks.
            var postMicro = 0
            while (microtasks.isNotEmpty() && postMicro < 256) {
                val (fn, args) = microtasks.removeFirst()
                postMicro++
                runCatching { fn.call(cx, scope, scope, args) }
                    .onFailure { err -> if (err is BotGuardExecutionLimitError) throw err }
            }
        }
    }

    private class WarmBotGuardSession(
        val visitorData: String?,
        val expiresAtMs: Long,
        val runtime: RhinoRuntime,
        val fallbackToken: String?,
        val hasMinter: Boolean,
        var streamingPoToken: String?
    ) {
        fun isValid(requestedVisitorData: String?, now: Long): Boolean {
            if (now >= expiresAtMs) return false
            if (!requestedVisitorData.isNullOrBlank() && visitorData != requestedVisitorData) return false
            return true
        }
    }

    companion object {
        private const val TAG = "HampBotGuard"
        private const val WAA_REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
        private const val FAILURE_COOLDOWN_MS = 15_000L
        private val PROTOBUF_JSON_MEDIA_TYPE = "application/json+protobuf; charset=utf-8".toMediaType()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    override fun lastErrorMessage(): String? = lastError

    override fun invalidateSession() {
        cachedSession = null
        lastFailureAt = 0L
        lastError = null
    }

    override suspend fun getTokens(
        visitorData: String?,
        videoId: String?,
        apiKey: String?,
        region: String
    ): PoTokenBundle? {
        return sessionMutex.withLock {
            val now = System.currentTimeMillis()
            val existing = cachedSession?.takeIf { it.isValid(visitorData, now) }
            if (existing != null) {
                val playerToken = if (!videoId.isNullOrBlank() && existing.hasMinter) {
                    mintBoundToken(existing.runtime, videoId) ?: existing.streamingPoToken ?: existing.fallbackToken
                } else {
                    existing.streamingPoToken ?: existing.fallbackToken
                }
                val streamingToken = existing.streamingPoToken ?: existing.fallbackToken ?: playerToken
                if (!playerToken.isNullOrBlank() || !streamingToken.isNullOrBlank()) {
                    lastError = null
                    return@withLock PoTokenBundle(
                        playerPoToken = playerToken,
                        streamingPoToken = streamingToken,
                        visitorData = existing.visitorData,
                        source = "botguard-rhino-cached"
                    )
                }
                cachedSession = null
            }

            if (lastFailureAt > 0L && now - lastFailureAt < FAILURE_COOLDOWN_MS) {
                return@withLock null
            }

            return@withLock runCatching {
                val language = InnerTubeConstants.defaultLanguage()
                val created = createWarmSession(visitorData, apiKey, region, language)
                cachedSession = created
                val playerToken = if (!videoId.isNullOrBlank() && created.hasMinter) {
                    mintBoundToken(created.runtime, videoId) ?: created.streamingPoToken ?: created.fallbackToken
                } else {
                    created.streamingPoToken ?: created.fallbackToken
                }
                val streamingToken = created.streamingPoToken ?: created.fallbackToken ?: playerToken
                if (playerToken.isNullOrBlank() && streamingToken.isNullOrBlank()) {
                    throw IllegalStateException("BotGuard generated no integrity or fallback PO token.")
                }
                lastError = null
                lastFailureAt = 0L
                PoTokenBundle(
                    playerPoToken = playerToken,
                    streamingPoToken = streamingToken,
                    visitorData = created.visitorData,
                    source = "botguard-rhino"
                )
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                lastError = err.message ?: "BotGuard attestation failed."
                lastFailureAt = System.currentTimeMillis()
                Log.w(TAG, "BotGuard PO token generation failed: $lastError")
                null
            }
        }
    }

    private suspend fun createWarmSession(
        visitorData: String?,
        apiKey: String?,
        region: String,
        language: String
    ): WarmBotGuardSession {
        val challenge = fetchChallenge(visitorData, apiKey, region, language)
        val interpreterJs = challenge.inlineInterpreterJs?.takeIf { it.isNotBlank() }
            ?: challenge.interpreterUrl?.let { fetchInterpreterScript(it, language, region) }
            ?: throw IllegalStateException("BotGuard challenge missing interpreter script.")

        val runtime = createRhinoRuntime(interpreterJs, language, region)
        val (bgResponse, signalReady) = runSnapshotInRhino(runtime, challenge)
        val waaKey = resolveWaaApiKey(apiKey)
        val integrity = requestIntegrityToken(bgResponse, waaKey)

        var streamingPoToken: String? = integrity.fallbackToken
        var minterReady = false
        if (signalReady && !integrity.integrityToken.isNullOrBlank()) {
            minterReady = initializeMinterInRhino(runtime, integrity.integrityToken)
            if (minterReady && !visitorData.isNullOrBlank()) {
                mintBoundToken(runtime, visitorData)?.let { minted ->
                    streamingPoToken = minted
                }
            }
        }

        val ttlMs = integrity.estimatedTtlMs.coerceIn(60_000L, 12L * 60L * 60L * 1000L)
        return WarmBotGuardSession(
            visitorData = visitorData,
            expiresAtMs = System.currentTimeMillis() + ttlMs - 30_000L,
            runtime = runtime,
            fallbackToken = integrity.fallbackToken,
            hasMinter = minterReady,
            streamingPoToken = streamingPoToken
        )
    }

    private suspend fun createRhinoRuntime(
        interpreterJs: String,
        language: String,
        region: String
    ): RhinoRuntime = withContext(Dispatchers.Default) {
        withBoundedRhinoContext(timeoutMs = 20_000L, maxInstructions = 750_000_000L) { cx ->
            val scope = cx.initStandardObjects()
            val runtime = RhinoRuntime(scope)
            ScriptableObject.putProperty(scope, "__hampHost", RhinoContext.javaToJS(runtime, scope))
            val envShim = buildRhinoEnvironmentShim(language, region)
            cx.evaluateString(scope, envShim, "hampvid-bg-env.js", 1, null)
            cx.evaluateString(scope, interpreterJs, "botguard-vm.js", 1, null)
            runtime.drainUntil(cx, timeoutMs = 150L) { false }
            runtime
        }
    }

    private fun buildRhinoEnvironmentShim(language: String, region: String): String {
        val ua = JSONObject.quote(InnerTubeConstants.WATCH_WEB_USER_AGENT)
        val langTag = "${language.lowercase(Locale.US)}-${region.uppercase(Locale.US)}"
        val baseLang = language.lowercase(Locale.US)
        val langTagJs = JSONObject.quote(langTag)
        val baseLangJs = JSONObject.quote(baseLang)
        return """
            (function(global) {
              global.window = global;
              global.self = global;
              global.globalThis = global;
              if (typeof global.console === 'undefined') {
                global.console = { log: function(){}, warn: function(){}, error: function(){}, info: function(){}, debug: function(){} };
              }
              global.atob = function(s) { return String(__hampHost.atob(String(s || ''))); };
              global.btoa = function(s) { return String(__hampHost.btoa(String(s || ''))); };
              global.queueMicrotask = function(fn) { __hampHost.queueMicrotask(fn); };
              global.setTimeout = function(fn, delay) {
                var args = Array.prototype.slice.call(arguments, 2);
                return Number(__hampHost.setTimer(fn, Number(delay || 0), false, args));
              };
              global.setInterval = function(fn, delay) {
                var args = Array.prototype.slice.call(arguments, 2);
                return Number(__hampHost.setTimer(fn, Number(delay || 16), true, args));
              };
              global.clearTimeout = function(id) { __hampHost.clearTimer(Number(id || 0)); };
              global.clearInterval = function(id) { __hampHost.clearTimer(Number(id || 0)); };
              if (typeof global.TextEncoder === 'undefined') {
                global.TextEncoder = function() {};
                global.TextEncoder.prototype.encode = function(str) {
                  var raw = __hampHost.encodeUtf8(str == null ? '' : String(str));
                  var u8 = new Uint8Array(raw.length);
                  for (var i = 0; i < raw.length; i++) u8[i] = raw[i];
                  return u8;
                };
              }
              if (typeof global.TextDecoder === 'undefined') {
                global.TextDecoder = function() {};
                global.TextDecoder.prototype.decode = function(arr) {
                  if (!arr) return '';
                  if (arr instanceof ArrayBuffer) return String(__hampHost.decodeUtf8(new Uint8Array(arr)));
                  if (ArrayBuffer.isView(arr)) {
                    return String(__hampHost.decodeUtf8(new Uint8Array(arr.buffer, arr.byteOffset, arr.byteLength)));
                  }
                  return String(__hampHost.decodeUtf8(arr));
                };
              }
              if (typeof global.Promise === 'undefined') {
                var HampPromise = function(executor) {
                  var state = 0, value, handlers = [];
                  function resolve(v) {
                    if (state !== 0) return;
                    if (v && (typeof v === 'object' || typeof v === 'function')) {
                      try {
                        var then = v.then;
                        if (typeof then === 'function') { then.call(v, resolve, reject); return; }
                      } catch (e) { reject(e); return; }
                    }
                    state = 1; value = v; scheduleDrain();
                  }
                  function reject(r) {
                    if (state !== 0) return;
                    state = 2; value = r; scheduleDrain();
                  }
                  function handle(h) {
                    if (state === 0) { handlers.push(h); return; }
                    global.queueMicrotask(function() {
                      var cb = state === 1 ? h.onFulfilled : h.onRejected;
                      if (typeof cb !== 'function') {
                        if (state === 1) h.resolve(value); else h.reject(value);
                        return;
                      }
                      try { h.resolve(cb(value)); } catch (err) { h.reject(err); }
                    });
                  }
                  function scheduleDrain() {
                    while (handlers.length) handle(handlers.shift());
                  }
                  this.then = function(onF, onR) {
                    return new HampPromise(function(res, rej) {
                      handle({ onFulfilled: onF, onRejected: onR, resolve: res, reject: rej });
                    });
                  };
                  this['catch'] = function(onR) { return this.then(undefined, onR); };
                  try { executor(resolve, reject); } catch (ex) { reject(ex); }
                };
                HampPromise.resolve = function(v) {
                  return v instanceof HampPromise ? v : new HampPromise(function(res) { res(v); });
                };
                HampPromise.reject = function(r) {
                  return new HampPromise(function(_, rej) { rej(r); });
                };
                HampPromise.all = function(arr) {
                  return new HampPromise(function(res, rej) {
                    var list = Array.prototype.slice.call(arr || []);
                    if (!list.length) { res([]); return; }
                    var out = new Array(list.length), rem = list.length;
                    list.forEach(function(item, idx) {
                      HampPromise.resolve(item).then(function(val) {
                        out[idx] = val;
                        if (--rem === 0) res(out);
                      }, rej);
                    });
                  });
                };
                global.Promise = HampPromise;
              }
              global.crypto = {
                getRandomValues: function(typedArray) {
                  if (!typedArray || !typedArray.length) return typedArray;
                  var rnd = __hampHost.randomBytes(typedArray.length);
                  for (var i = 0; i < typedArray.length; i++) typedArray[i] = rnd[i];
                  return typedArray;
                }
              };
              global.performance = {
                now: function() { return Number(__hampHost.perfNowMs()); },
                timeOrigin: Number(__hampHost.timeOriginMs()),
                mark: function(){},
                measure: function(){},
                getEntriesByType: function(){ return []; }
              };
              global.navigator = {
                userAgent: $ua,
                appVersion: '5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36',
                platform: 'Win32',
                language: $langTagJs,
                languages: [$langTagJs, $baseLangJs, 'en-US', 'en'],
                hardwareConcurrency: 4,
                deviceMemory: 8,
                maxTouchPoints: 0,
                cookieEnabled: true,
                onLine: true,
                webdriver: false,
                plugins: [{ name: 'PDF Viewer', filename: 'internal-pdf-viewer', description: 'Portable Document Format' }],
                mimeTypes: [{ type: 'application/pdf', suffixes: 'pdf', description: 'Portable Document Format' }],
                vendor: 'Google Inc.'
              };
              global.location = {
                href: 'https://www.youtube.com/',
                origin: 'https://www.youtube.com',
                protocol: 'https:',
                host: 'www.youtube.com',
                hostname: 'www.youtube.com',
                port: '',
                pathname: '/',
                search: '',
                hash: ''
              };
              global.screen = {
                width: 1920,
                height: 1080,
                availWidth: 1920,
                availHeight: 1040,
                colorDepth: 24,
                pixelDepth: 24
              };
              global.innerWidth = 1920;
              global.innerHeight = 1080;
              global.outerWidth = 1920;
              global.outerHeight = 1080;
              global.devicePixelRatio = 1;
              global.history = { length: 1, pushState: function(){}, replaceState: function(){} };
              var noop = function(){};
              var fakeCanvas2d = {
                fillStyle: '#000',
                strokeStyle: '#000',
                font: '10px sans-serif',
                textBaseline: 'top',
                fillRect: noop,
                strokeRect: noop,
                clearRect: noop,
                fillText: noop,
                strokeText: noop,
                beginPath: noop,
                closePath: noop,
                moveTo: noop,
                lineTo: noop,
                arc: noop,
                fill: noop,
                stroke: noop,
                measureText: function(t) { return { width: String(t || '').length * 6 }; },
                getImageData: function(x, y, w, h) {
                  var len = Math.max(0, Number(w || 1) * Number(h || 1) * 4);
                  return { data: new Uint8ClampedArray(Math.min(len, 16384)) };
                },
                putImageData: noop
              };
              var fakeEl = function(tag) {
                var upperTag = String(tag || 'DIV').toUpperCase();
                return {
                  tagName: upperTag,
                  style: {},
                  setAttribute: noop,
                  getAttribute: function() { return null; },
                  appendChild: function(c) { return c; },
                  removeChild: noop,
                  addEventListener: noop,
                  removeEventListener: noop,
                  getContext: function(kind) {
                    if (upperTag === 'CANVAS' && (!kind || String(kind).toLowerCase() === '2d')) {
                      return fakeCanvas2d;
                    }
                    return null;
                  },
                  toDataURL: function() {
                    return upperTag === 'CANVAS'
                      ? 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=='
                      : '';
                  },
                  width: 300,
                  height: 150
                };
              };
              var cookieMap = {};
              global.document = {
                hidden: false,
                visibilityState: 'visible',
                URL: 'https://www.youtube.com/',
                documentURI: 'https://www.youtube.com/',
                domain: 'www.youtube.com',
                referrer: '',
                title: 'YouTube',
                readyState: 'complete',
                compatMode: 'CSS1Compat',
                defaultView: global,
                head: fakeEl('head'),
                body: fakeEl('body'),
                documentElement: fakeEl('html'),
                createElement: fakeEl,
                createElementNS: function(_, t) { return fakeEl(t); },
                getElementsByTagName: function() { return []; },
                getElementById: function() { return null; },
                querySelector: function() { return null; },
                querySelectorAll: function() { return []; },
                addEventListener: noop,
                removeEventListener: noop
              };
              Object.defineProperty(global.document, 'cookie', {
                configurable: true,
                get: function() {
                  var pairs = [];
                  for (var k in cookieMap) {
                    if (Object.prototype.hasOwnProperty.call(cookieMap, k)) {
                      pairs.push(k + '=' + cookieMap[k]);
                    }
                  }
                  return pairs.join('; ');
                },
                set: function(raw) {
                  var first = String(raw || '').split(';')[0];
                  var eq = first.indexOf('=');
                  if (eq > 0) {
                    var name = first.slice(0, eq).trim();
                    var val = first.slice(eq + 1).trim();
                    if (name) cookieMap[name] = val;
                  }
                }
              });
              var eventListeners = {};
              global.addEventListener = function(type, fn) {
                if (typeof fn !== 'function') return;
                var list = eventListeners[type] || (eventListeners[type] = []);
                if (list.indexOf(fn) === -1) list.push(fn);
              };
              global.removeEventListener = function(type, fn) {
                var list = eventListeners[type];
                if (!list) return;
                var idx = list.indexOf(fn);
                if (idx !== -1) list.splice(idx, 1);
              };
              global.dispatchEvent = function(ev) {
                var type = ev && ev.type;
                var list = (eventListeners[type] || []).slice();
                for (var i = 0; i < list.length; i++) {
                  try { list[i].call(global, ev); } catch (_) {}
                }
                return true;
              };
              global.postMessage = function(data) {
                global.queueMicrotask(function() {
                  global.dispatchEvent({ type: 'message', data: data, origin: 'https://www.youtube.com', source: global });
                });
              };
              if (typeof global.MessageChannel === 'undefined') {
                global.MessageChannel = function() {
                  var p1 = { onmessage: null };
                  var p2 = { onmessage: null };
                  p1.postMessage = function(msg) {
                    global.queueMicrotask(function() {
                      if (typeof p2.onmessage === 'function') p2.onmessage({ data: msg });
                    });
                  };
                  p2.postMessage = function(msg) {
                    global.queueMicrotask(function() {
                      if (typeof p1.onmessage === 'function') p1.onmessage({ data: msg });
                    });
                  };
                  this.port1 = p1;
                  this.port2 = p2;
                };
              }
              global.requestAnimationFrame = function(cb) {
                return global.setTimeout(function() { cb(global.performance.now()); }, 16);
              };
              global.cancelAnimationFrame = function(id) { global.clearTimeout(id); };
              global.matchMedia = function(q) {
                return { matches: false, media: String(q || ''), addListener: noop, removeListener: noop };
              };
            })(this);
        """.trimIndent()
    }

    private suspend fun runSnapshotInRhino(
        runtime: RhinoRuntime,
        challenge: BgChallenge
    ): Pair<String, Boolean> = withContext(Dispatchers.Default) {
        withBoundedRhinoContext(timeoutMs = 26_000L, maxInstructions = 1_500_000_000L) { cx ->
            val scope = runtime.scope
            ScriptableObject.deleteProperty(scope, "__hampSnapshotDone")
            ScriptableObject.deleteProperty(scope, "__hampSnapshotResp")
            ScriptableObject.deleteProperty(scope, "__hampSnapshotErr")
            ScriptableObject.deleteProperty(scope, "__hampWebPoSignals")

            val fArgJson = challenge.interpreterArgs.getOrNull(0)?.let(::toJsLiteral) ?: "undefined"
            val qArgJson = challenge.interpreterArgs.getOrNull(1)?.let(::toJsLiteral) ?: "undefined"
            val runnerScript = """
                (function() {
                  window.__hampSnapshotDone = false;
                  window.__hampSnapshotResp = null;
                  window.__hampSnapshotErr = null;
                  window.__hampWebPoSignals = [];
                  try {
                    var globalName = ${JSONObject.quote(challenge.globalName)};
                    var program = ${JSONObject.quote(challenge.program)};
                    var bgObj = window[globalName];
                    if (!bgObj) {
                      window.__hampSnapshotErr = 'BotGuard global not initialized: ' + globalName;
                      window.__hampSnapshotDone = true;
                      return;
                    }
                    var runner = bgObj.a || bgObj.bg || (typeof bgObj === 'function' ? bgObj : null);
                    if (typeof runner !== 'function') {
                      window.__hampSnapshotErr = 'BotGuard runner entrypoint missing';
                      window.__hampSnapshotDone = true;
                      return;
                    }
                    var signals = window.__hampWebPoSignals;
                    runner.call(
                      bgObj,
                      program,
                      function(vmArg) {
                        try {
                          var snapshotFn = typeof vmArg === 'function'
                            ? vmArg
                            : (Array.isArray(vmArg) ? vmArg[0] : (vmArg && vmArg.a));
                          if (typeof snapshotFn !== 'function') {
                            window.__hampSnapshotErr = 'BotGuard asyncSnapshotFunction unavailable';
                            window.__hampSnapshotDone = true;
                            return;
                          }
                          snapshotFn(
                            function(bgResponse) {
                              window.__hampSnapshotResp = bgResponse == null ? '' : String(bgResponse);
                              window.__hampSnapshotDone = true;
                            },
                            [{}, undefined, signals, undefined]
                          );
                        } catch (innerErr) {
                          window.__hampSnapshotErr = String(innerErr);
                          window.__hampSnapshotDone = true;
                        }
                      },
                      true,
                      undefined,
                      function() {},
                      [[], signals],
                      $fArgJson,
                      $qArgJson
                    );
                  } catch (outerErr) {
                    window.__hampSnapshotErr = String(outerErr);
                    window.__hampSnapshotDone = true;
                  }
                })();
            """.trimIndent()

            try {
                cx.evaluateString(scope, runnerScript, "hampvid-bg-snapshot.js", 1, null)
                runtime.drainUntil(cx, timeoutMs = 25_000L) {
                    ScriptableObject.getProperty(scope, "__hampSnapshotDone") == true
                }

                val done = ScriptableObject.getProperty(scope, "__hampSnapshotDone") == true
                val errObj = ScriptableObject.getProperty(scope, "__hampSnapshotErr")
                if (errObj != null && errObj !is Undefined) {
                    throw IllegalStateException(errObj.toString())
                }
                if (!done) {
                    val asyncDetail = runtime.lastAsyncError?.let { " ($it)" } ?: ""
                    throw IllegalStateException("Timed out executing BotGuard VM snapshot in Rhino.$asyncDetail")
                }
                val resp = ScriptableObject.getProperty(scope, "__hampSnapshotResp")?.toString().orEmpty()
                if (resp.isBlank()) {
                    throw IllegalStateException("BotGuard VM returned an empty response.")
                }
                val signals = ScriptableObject.getProperty(scope, "__hampWebPoSignals")
                val hasSignalFn = signals is Scriptable &&
                    ScriptableObject.getProperty(signals, 0) is RhinoFunction
                resp to hasSignalFn
            } finally {
                runtime.resetQueues()
            }
        }
    }

    private suspend fun initializeMinterInRhino(
        runtime: RhinoRuntime,
        integrityToken: String
    ): Boolean = withContext(Dispatchers.Default) {
        withBoundedRhinoContext(timeoutMs = 9_000L, maxInstructions = 150_000_000L) { cx ->
            val scope = runtime.scope
            ScriptableObject.deleteProperty(scope, "__hampMinterDone")
            ScriptableObject.deleteProperty(scope, "__hampMinterReady")
            ScriptableObject.deleteProperty(scope, "__hampMinter")

            val script = """
                (function() {
                  window.__hampMinterDone = false;
                  window.__hampMinterReady = false;
                  try {
                    var signals = window.__hampWebPoSignals;
                    if (!Array.isArray(signals) || typeof signals[0] !== 'function') {
                      window.__hampMinterDone = true;
                      return;
                    }
                    var tokenStr = ${JSONObject.quote(integrityToken)};
                    var b64 = tokenStr.replace(/-/g, '+').replace(/_/g, '/');
                    while (b64.length % 4 !== 0) b64 += '=';
                    var bin = atob(b64);
                    var bytes = new Uint8Array(bin.length);
                    for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                    Promise.resolve(signals[0](bytes)).then(function(minter) {
                      window.__hampMinter = minter || null;
                      window.__hampMinterReady = !!minter;
                      window.__hampMinterDone = true;
                    }, function() {
                      window.__hampMinterDone = true;
                    });
                  } catch (e) {
                    window.__hampMinterDone = true;
                  }
                })();
            """.trimIndent()

            try {
                cx.evaluateString(scope, script, "hampvid-bg-minter-init.js", 1, null)
                runtime.drainUntil(cx, timeoutMs = 8_000L) {
                    ScriptableObject.getProperty(scope, "__hampMinterDone") == true
                }
                ScriptableObject.getProperty(scope, "__hampMinterReady") == true
            } finally {
                runtime.resetQueues()
            }
        }
    }

    private suspend fun mintBoundToken(
        runtime: RhinoRuntime,
        binding: String
    ): String? = withContext(Dispatchers.Default) {
        withBoundedRhinoContext(timeoutMs = 6_000L, maxInstructions = 100_000_000L) { cx ->
            val scope = runtime.scope
            val minter = ScriptableObject.getProperty(scope, "__hampMinter")
            if (minter == null || minter is Undefined) return@withBoundedRhinoContext null

            ScriptableObject.deleteProperty(scope, "__hampMintDone")
            ScriptableObject.deleteProperty(scope, "__hampMintValue")

            val script = """
                (function() {
                  window.__hampMintDone = false;
                  window.__hampMintValue = null;
                  try {
                    var minter = window.__hampMinter;
                    if (!minter) { window.__hampMintDone = true; return; }
                    var encoded = new TextEncoder().encode(${JSONObject.quote(binding)});
                    var outP;
                    if (typeof minter === 'function') {
                      outP = Promise.resolve(minter(encoded));
                    } else if (typeof minter.mintAsWebsafeString === 'function') {
                      outP = Promise.resolve(minter.mintAsWebsafeString(encoded));
                    } else if (typeof minter.a === 'function') {
                      outP = Promise.resolve(minter.a(encoded));
                    } else {
                      window.__hampMintDone = true;
                      return;
                    }
                    outP.then(function(raw) {
                      if (typeof raw === 'string') {
                        window.__hampMintValue = raw;
                      } else if (raw && typeof raw.length === 'number') {
                        var bin = '';
                        for (var i = 0; i < raw.length; i++) bin += String.fromCharCode(raw[i] & 0xFF);
                        window.__hampMintValue = btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
                      }
                      window.__hampMintDone = true;
                    }, function() {
                      window.__hampMintDone = true;
                    });
                  } catch (e) {
                    window.__hampMintDone = true;
                  }
                })();
            """.trimIndent()

            try {
                cx.evaluateString(scope, script, "hampvid-bg-mint.js", 1, null)
                runtime.drainUntil(cx, timeoutMs = 5_000L) {
                    ScriptableObject.getProperty(scope, "__hampMintDone") == true
                }
                val minted = ScriptableObject.getProperty(scope, "__hampMintValue")
                if (minted != null && minted !is Undefined) minted.toString().takeIf { it.isNotBlank() } else null
            } finally {
                runtime.resetQueues()
            }
        }
    }

    private fun toJsLiteral(value: Any?): String = when (value) {
        null -> "null"
        is JSONArray -> value.toString()
        is JSONObject -> value.toString()
        is Number, is Boolean -> value.toString()
        else -> JSONObject.quote(value.toString())
    }

    private suspend fun fetchChallenge(
        visitorData: String?,
        apiKey: String?,
        region: String,
        language: String
    ): BgChallenge = withContext(Dispatchers.IO) {
        val attChallenge = runCatching {
            fetchChallengeViaInnerTubeAtt(visitorData, apiKey, region, language)
        }.getOrNull()
        if (attChallenge != null) return@withContext attChallenge

        val waaChallenge = runCatching { fetchChallengeViaWaaCreate(apiKey) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()
        if (waaChallenge != null) return@withContext waaChallenge

        throw IllegalStateException("Could not acquire BotGuard challenge from /att/get or Waa/Create.")
    }

    private fun fetchChallengeViaInnerTubeAtt(
        visitorData: String?,
        apiKey: String?,
        region: String,
        language: String
    ): BgChallenge? {
        val cleanUrl = buildString {
            append(InnerTubeConstants.INNERTUBE_BASE_URL)
            append("/att/get")
            if (!apiKey.isNullOrBlank()) {
                append("?key=").append(apiKey).append("&prettyPrint=false")
            } else {
                append("?prettyPrint=false")
            }
        }
        val config = InnerTubeConstants.WEB
        val body = JSONObject().apply {
            put("context", InnerTubeConstants.buildContext(config, visitorData, language, region))
            put("engagementType", "ENGAGEMENT_TYPE_UNBOUND")
        }
        val reqBuilder = Request.Builder()
            .url(cleanUrl)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
        InnerTubeConstants.buildHeaders(config, visitorData, language, region).forEach { (k, v) ->
            reqBuilder.header(k, v)
        }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val raw = resp.body?.string() ?: return null
            val json = JSONObject(raw)
            val challenge = json.optJSONObject("bgChallenge") ?: return null
            val program = challenge.optString("program").takeIf { it.isNotBlank() } ?: return null
            val globalName = challenge.optString("globalName").takeIf { it.isNotBlank() } ?: return null
            val interpObj = challenge.optJSONObject("interpreterUrl")
                ?: challenge.optJSONObject("interpreterSafeUrl")
            val rawInterp = interpObj?.optString("privateDoNotAccessOrElseTrustedResourceUrlWrappedValue")
                ?.takeIf { it.isNotBlank() }
                ?: challenge.optString("interpreterUrl").takeIf { it.isNotBlank() }
                ?: return null
            return BgChallenge(
                program = program,
                globalName = globalName,
                interpreterUrl = normalizeUrl(rawInterp)
            )
        }
    }

    private suspend fun fetchChallengeViaWaaCreate(fallbackApiKey: String? = null): BgChallenge? {
        val endpoints = listOf(
            "https://jnn-pa.googleapis.com/\$rpc/google.internal.waa.v1.Waa/Create",
            "https://www.youtube.com/api/jnn/v1/Create"
        )
        val waaKey = resolveWaaApiKey(fallbackApiKey)
        val payload = JSONArray().put(WAA_REQUEST_KEY).toString()
        return withContext(Dispatchers.IO) {
            for (url in endpoints) {
                val parsed = runCatching {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", InnerTubeConstants.WATCH_WEB_USER_AGENT)
                        .header("Origin", "https://www.youtube.com")
                        .header("Referer", "https://www.youtube.com/")
                        .header("Content-Type", "application/json+protobuf")
                        .apply {
                            if (!waaKey.isNullOrBlank()) {
                                header("X-Goog-Api-Key", waaKey)
                            }
                        }
                        .header("X-User-Agent", "grpc-web-javascript/0.1")
                        .post(payload.toRequestBody(PROTOBUF_JSON_MEDIA_TYPE))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val raw = resp.body?.string()?.trim() ?: return@use null
                        parseWaaCreatePayload(raw)
                    }
                }.getOrNull()
                if (parsed != null) return@withContext parsed
            }
            null
        }
    }

    private fun decodeShiftedWaaChallenge(encoded: String): BgChallenge? {
        return runCatching {
            val bytes = Base64.getDecoder().decode(encoded)
            val shifted = ByteArray(bytes.size) { ((bytes[it].toInt() and 0xFF) + 97).toByte() }
            val text = String(shifted, Charsets.UTF_8).trim()
            if (!text.startsWith("[")) return@runCatching null
            val cArr = JSONArray(text)
            val slot1 = cArr.optJSONArray(1)
            val inlineJs = slot1?.optString(5)?.takeIf { it.isNotBlank() && it != "null" }
            val interpUrl = slot1?.optString(4)?.takeIf { it.isNotBlank() && it != "null" }?.let(::normalizeUrl)
            val program = cArr.optString(4).takeIf { it.isNotBlank() && it != "null" } ?: return@runCatching null
            val globalName = cArr.optString(5).takeIf { it.isNotBlank() && it != "null" } ?: return@runCatching null
            if (inlineJs == null && interpUrl == null) return@runCatching null
            val extra = cArr.optJSONArray(7)
            val extraArgs = if (extra != null) {
                listOf(extra.opt(1), extra.opt(2))
            } else {
                emptyList()
            }
            BgChallenge(
                program = program,
                globalName = globalName,
                interpreterUrl = interpUrl,
                inlineInterpreterJs = inlineJs,
                interpreterArgs = extraArgs
            )
        }.getOrNull()
    }

    private fun parseWaaCreatePayload(raw: String): BgChallenge? {
        if (raw.startsWith("{")) {
            val obj = JSONObject(raw)
            val interp = obj.optJSONObject("interpreterUrl")
                ?.optString("privateDoNotAccessOrElseTrustedResourceUrlWrappedValue")
                ?.takeIf { it.isNotBlank() }
                ?: obj.optString("interpreterUrl").takeIf { it.isNotBlank() }
                ?: return null
            val program = obj.optString("program").takeIf { it.isNotBlank() } ?: return null
            val globalName = obj.optString("globalName").takeIf { it.isNotBlank() } ?: return null
            return BgChallenge(program, globalName, interpreterUrl = normalizeUrl(interp))
        }
        if (raw.startsWith("[")) {
            val arr = JSONArray(raw)
            val strings = mutableListOf<String>()
            fun collectStrings(node: Any?) {
                when (node) {
                    is String -> if (node.isNotBlank()) strings.add(node)
                    is JSONArray -> for (i in 0 until node.length()) collectStrings(node.opt(i))
                }
            }
            collectStrings(arr)
            for (candidate in strings) {
                if (candidate.length > 100 && !candidate.contains("http")) {
                    decodeShiftedWaaChallenge(candidate)?.let { return it }
                }
            }
            val interp = strings.firstOrNull {
                it.contains("botguard") || it.contains("/_/js/") || it.startsWith("https://") || it.startsWith("//")
            } ?: return null
            val program = strings.filter { it != interp }.maxByOrNull { it.length } ?: return null
            val globalName = strings.firstOrNull {
                it != interp && it != program && it.length in 2..48 && !it.contains('/') && !it.contains(' ')
            } ?: return null
            return BgChallenge(program, globalName, interpreterUrl = normalizeUrl(interp))
        }
        return null
    }

    private suspend fun resolveWaaApiKey(fallbackApiKey: String? = null): String? {
        cachedWaaApiKey?.let { return it }
        val discovered = CipherDecipherer.extractWaaApiKey(httpClient, playerIdHint)
        val resolved = discovered ?: fallbackApiKey?.takeIf { it.isNotBlank() }
        if (!resolved.isNullOrBlank()) {
            cachedWaaApiKey = resolved
        }
        return resolved
    }

    private suspend fun fetchInterpreterScript(
        url: String,
        language: String,
        region: String
    ): String = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", InnerTubeConstants.WATCH_WEB_USER_AGENT)
            .header("Referer", "https://www.youtube.com/")
            .header("Accept-Language", InnerTubeConstants.buildAcceptLanguage(language, region))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("BotGuard interpreter download failed (HTTP ${resp.code}).")
            }
            val js = resp.body?.string().orEmpty()
            if (js.isBlank()) throw IllegalStateException("BotGuard interpreter script was empty.")
            js
        }
    }

    private suspend fun requestIntegrityToken(
        botguardResponse: String,
        waaApiKey: String?
    ): IntegrityTokenResult = withContext(Dispatchers.IO) {
        val endpoints = listOf(
            "https://www.youtube.com/api/jnn/v1/GenerateIT",
            "https://jnn-pa.googleapis.com/\$rpc/google.internal.waa.v1.Waa/GenerateIT"
        )
        val payload = JSONArray()
            .put(WAA_REQUEST_KEY)
            .put(botguardResponse)
            .toString()

        var lastErr: Throwable? = null
        for (url in endpoints) {
            val result = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", InnerTubeConstants.WATCH_WEB_USER_AGENT)
                    .header("Origin", "https://www.youtube.com")
                    .header("Referer", "https://www.youtube.com/")
                    .header("Content-Type", "application/json+protobuf")
                    .apply {
                        if (!waaApiKey.isNullOrBlank()) {
                            header("X-Goog-Api-Key", waaApiKey)
                        }
                    }
                    .header("X-User-Agent", "grpc-web-javascript/0.1")
                    .post(payload.toRequestBody(PROTOBUF_JSON_MEDIA_TYPE))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("GenerateIT failed (HTTP ${resp.code})")
                    }
                    val raw = resp.body?.string()?.trim().orEmpty()
                    parseIntegrityTokenResponse(raw)
                        ?: throw IllegalStateException("GenerateIT response missing integrity and fallback tokens.")
                }
            }
            result.getOrNull()?.let { return@withContext it }
            val err = result.exceptionOrNull()
            if (err is CancellationException) throw err
            lastErr = err
        }
        throw (lastErr ?: IllegalStateException("All GenerateIT endpoints failed."))
    }

    private fun parseIntegrityTokenResponse(raw: String): IntegrityTokenResult? {
        if (raw.startsWith("{")) {
            val obj = JSONObject(raw)
            val token = if (obj.isNull("integrityToken")) null
            else obj.optString("integrityToken").takeIf { it.isNotBlank() && it != "null" }
            val fallback = if (obj.isNull("websafeFallbackToken")) null
            else obj.optString("websafeFallbackToken").takeIf { it.isNotBlank() && it != "null" }
            if (token == null && fallback == null) return null
            val ttlSecs = obj.optLong("estimatedTtlSecs", 21_600L).takeIf { it > 0L } ?: 21_600L
            return IntegrityTokenResult(token, ttlSecs * 1000L, fallback)
        }
        if (raw.startsWith("[")) {
            val arr = JSONArray(raw)
            val token = if (arr.isNull(0)) null
            else arr.optString(0).takeIf { it.isNotBlank() && it != "null" }
            val fallback = if (arr.length() <= 3 || arr.isNull(3)) null
            else arr.optString(3).takeIf { it.isNotBlank() && it != "null" }
            if (token == null && fallback == null) return null
            val ttlSecs = arr.optLong(1, 21_600L).takeIf { it > 0L } ?: 21_600L
            return IntegrityTokenResult(token, ttlSecs * 1000L, fallback)
        }
        return null
    }

    private fun normalizeUrl(url: String): String = when {
        url.startsWith("//") -> "https:$url"
        url.startsWith("/") -> "https://www.youtube.com$url"
        else -> url
    }
}
