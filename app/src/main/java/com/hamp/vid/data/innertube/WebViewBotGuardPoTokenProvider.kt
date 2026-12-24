package com.hamp.vid.data.innertube

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Generates BotGuard / WebPO Proof-of-Origin tokens using a headless, off-screen Android [WebView]
 * running real Chromium JS/DOM/Crypto APIs.
 *
 * Strictly NO UI attachment, NO iframe, and NO embedded YouTube video player — this only executes
 * the BotGuard attestation script and mints cryptographic `poToken` values for native ExoPlayer.
 */
class WebViewBotGuardPoTokenProvider(
    context: Context,
    private val httpClient: OkHttpClient
) : PoTokenProvider {

    private val appContext = context.applicationContext
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sessionMutex = Mutex()
    private val closeLock = Any()
    private val reqSeq = AtomicLong(1L)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<String>>()

    @Volatile
    private var closed = false

    @Volatile
    private var cachedSession: WarmWebViewSession? = null

    @Volatile
    private var lastError: String? = null

    @Volatile
    private var lastFailureAt: Long = 0L

    @Volatile
    private var rendererCrashUntilMs: Long = 0L

    @Volatile
    private var cachedWaaApiKey: String? = null

    @Volatile
    private var playerIdHint: String? = null

    private class WarmWebViewSession(
        val webView: WebView,
        val visitorData: String?,
        val expiresAtMs: Long,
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

    private inner class BotGuardBridge {
        @JavascriptInterface
        fun onResult(requestId: String?, payload: String?) {
            if (requestId.isNullOrBlank()) return
            val deferred = pending.remove(requestId) ?: return
            deferred.complete(payload.orEmpty())
        }
    }

    override fun updatePlayerIdHint(playerId: String?) {
        if (!playerId.isNullOrBlank()) {
            playerIdHint = playerId
        }
    }

    override fun lastErrorMessage(): String? = lastError

    override fun invalidateSession() {
        val toDestroy: WebView?
        val isClosed: Boolean
        synchronized(closeLock) {
            toDestroy = cachedSession?.webView
            cachedSession = null
            isClosed = closed
        }
        lastFailureAt = 0L
        lastError = null
        cancelAllPending()
        if (toDestroy != null && !isClosed) {
            cleanupScope.launch { destroyWebViewSafely(toDestroy, rendererGone = false) }
        }
    }

    fun close() {
        val toDestroy: WebView?
        val alreadyClosed: Boolean
        synchronized(closeLock) {
            alreadyClosed = closed
            closed = true
            toDestroy = cachedSession?.webView
            cachedSession = null
        }
        if (alreadyClosed) return
        cancelAllPending()
        if (toDestroy != null) {
            cleanupScope.launch { destroyWebViewSafely(toDestroy, rendererGone = false) }
                .invokeOnCompletion { cleanupScope.cancel() }
        } else {
            cleanupScope.cancel()
        }
    }

    override suspend fun getTokens(
        visitorData: String?,
        videoId: String?,
        apiKey: String?,
        region: String
    ): PoTokenBundle? {
        if (closed) return null
        if (shouldSkipForEnvironment(currentDeviceFingerprint())) {
            lastError = "Skipped headless WebView on virtual/emulator environment."
            return null
        }
        return sessionMutex.withLock {
            if (closed) return@withLock null
            val now = System.currentTimeMillis()
            val existing = cachedSession?.takeIf { it.isValid(visitorData, now) }
            if (existing != null) {
                val playerToken = if (!videoId.isNullOrBlank() && existing.hasMinter) {
                    mintBoundToken(existing.webView, videoId) ?: existing.streamingPoToken ?: existing.fallbackToken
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
                        source = "botguard-webview-cached"
                    )
                }
                val old = synchronized(closeLock) {
                    if (cachedSession === existing) {
                        cachedSession = null
                        existing.webView
                    } else {
                        null
                    }
                }
                if (old != null) {
                    withContext(NonCancellable + Dispatchers.Main.immediate) { destroyWebViewSafely(old) }
                }
            }

            if (closed || shouldSkipForCooldown(now, lastFailureAt, rendererCrashUntilMs)) {
                return@withLock null
            }

            return@withLock runCatching {
                val language = InnerTubeConstants.defaultLanguage()
                val created = createWarmSession(visitorData, apiKey, region, language)
                var oldToDestroy: WebView? = null
                val shouldAbort = synchronized(closeLock) {
                    if (closed) {
                        true
                    } else {
                        oldToDestroy = cachedSession?.webView
                        cachedSession = created
                        false
                    }
                }
                if (shouldAbort) {
                    withContext(NonCancellable + Dispatchers.Main.immediate) {
                        destroyWebViewSafely(created.webView)
                    }
                    return@runCatching null
                }
                oldToDestroy?.let { old ->
                    withContext(NonCancellable + Dispatchers.Main.immediate) { destroyWebViewSafely(old) }
                }
                val playerToken = if (!videoId.isNullOrBlank() && created.hasMinter) {
                    mintBoundToken(created.webView, videoId) ?: created.streamingPoToken ?: created.fallbackToken
                } else {
                    created.streamingPoToken ?: created.fallbackToken
                }
                val streamingToken = created.streamingPoToken ?: created.fallbackToken ?: playerToken
                if (playerToken.isNullOrBlank() && streamingToken.isNullOrBlank()) {
                    throw IllegalStateException("Headless WebView BotGuard generated no PO token.")
                }
                lastError = null
                lastFailureAt = 0L
                PoTokenBundle(
                    playerPoToken = playerToken,
                    streamingPoToken = streamingToken,
                    visitorData = created.visitorData,
                    source = "botguard-webview"
                )
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                lastError = err.message ?: "Headless WebView BotGuard failed."
                lastFailureAt = System.currentTimeMillis()
                Log.w(TAG, "WebView BotGuard PO token generation failed: $lastError")
                null
            }
        }
    }

    private suspend fun createWarmSession(
        visitorData: String?,
        apiKey: String?,
        region: String,
        language: String
    ): WarmWebViewSession {
        val challenge = BotGuardProtocol.fetchChallenge(
            httpClient = httpClient,
            visitorData = visitorData,
            apiKey = apiKey,
            waaApiKeyProvider = { resolveWaaApiKey(apiKey) },
            region = region,
            language = language
        )
        val interpreterJs = challenge.inlineInterpreterJs?.takeIf { it.isNotBlank() }
            ?: challenge.interpreterUrl?.let {
                BotGuardProtocol.fetchInterpreterScript(httpClient, it, language, region)
            }
            ?: throw IllegalStateException("BotGuard challenge missing interpreter script.")

        val webView = createAndLoadBlankWebView()
        return try {
            val snapshotJson = executeJsRequest(
                webView = webView,
                timeoutMs = SNAPSHOT_TIMEOUT_MS,
                scriptFactory = { reqId -> buildSnapshotScript(reqId, interpreterJs, challenge) }
            )
            val snapObj = JSONObject(snapshotJson)
            if (snapObj.optString("error").isNotBlank()) {
                throw IllegalStateException(snapObj.optString("error"))
            }
            val bgResponse = snapObj.optString("response")
            val hasSignalFn = snapObj.optBoolean("hasSignalFn", false)
            if (bgResponse.isBlank()) {
                throw IllegalStateException("WebView BotGuard returned an empty snapshot response.")
            }

            val waaKey = resolveWaaApiKey(apiKey)
            val integrity = BotGuardProtocol.requestIntegrityToken(
                httpClient = httpClient,
                botguardResponse = bgResponse,
                waaApiKey = waaKey
            )

            var streamingPoToken: String? = integrity.fallbackToken
            var minterReady = false
            if (hasSignalFn && !integrity.integrityToken.isNullOrBlank()) {
                minterReady = initializeMinter(webView, integrity.integrityToken)
                if (minterReady && !visitorData.isNullOrBlank()) {
                    mintBoundToken(webView, visitorData)?.let { minted ->
                        streamingPoToken = minted
                    }
                }
            }

            val ttlMs = integrity.estimatedTtlMs.coerceIn(60_000L, 12L * 60L * 60L * 1000L)
            WarmWebViewSession(
                webView = webView,
                visitorData = visitorData,
                expiresAtMs = System.currentTimeMillis() + ttlMs - 30_000L,
                fallbackToken = integrity.fallbackToken,
                hasMinter = minterReady,
                streamingPoToken = streamingPoToken
            )
        } catch (err: Throwable) {
            withContext(NonCancellable + Dispatchers.Main.immediate) { destroyWebViewSafely(webView) }
            throw err
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private suspend fun createAndLoadBlankWebView(): WebView {
        val loaded = CompletableDeferred<Unit>()
        val webView = withContext(Dispatchers.Main.immediate) {
            val wv = WebView(appContext)
            wv.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setSupportMultipleWindows(false)
                blockNetworkImage = true
                mediaPlaybackRequiresUserGesture = true
                cacheMode = WebSettings.LOAD_NO_CACHE
                userAgentString = InnerTubeConstants.WATCH_WEB_USER_AGENT
            }
            wv.addJavascriptInterface(BotGuardBridge(), JS_BRIDGE_NAME)
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    loaded.complete(Unit)
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean = true

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val uri = request?.url ?: return blockedResponse()
                    if (isAllowedBotGuardUri(uri)) {
                        return super.shouldInterceptRequest(view, request)
                    }
                    return blockedResponse()
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    val didCrash = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        detail?.didCrash() == true
                    } else {
                        true
                    }
                    val reason = if (didCrash) {
                        "WebView renderer crashed while running BotGuard."
                    } else {
                        "WebView renderer was terminated by the system."
                    }
                    Log.w(TAG, "$reason Falling back to Rhino PoToken generator.")
                    lastError = reason
                    lastFailureAt = System.currentTimeMillis()
                    rendererCrashUntilMs = lastFailureAt + RENDERER_CRASH_COOLDOWN_MS
                    synchronized(closeLock) {
                        if (cachedSession?.webView === view) {
                            cachedSession = null
                        }
                    }
                    val err = IllegalStateException(reason)
                    loaded.completeExceptionally(err)
                    failAllPending(err)
                    if (view != null) {
                        destroyWebViewSafely(view, rendererGone = true)
                    }
                    return true
                }
            }
            wv.loadDataWithBaseURL(
                "https://www.youtube.com/",
                "<!doctype html><html><head><meta charset=\"utf-8\"></head><body></body></html>",
                "text/html",
                "UTF-8",
                null
            )
            wv
        }
        try {
            withTimeout(PAGE_LOAD_TIMEOUT_MS) { loaded.await() }
        } catch (err: Exception) {
            withContext(NonCancellable + Dispatchers.Main.immediate) { destroyWebViewSafely(webView) }
            throw err
        }
        return webView
    }

    private suspend fun initializeMinter(webView: WebView, integrityToken: String): Boolean {
        return runCatching {
            val res = executeJsRequest(
                webView = webView,
                timeoutMs = MINTER_INIT_TIMEOUT_MS,
                scriptFactory = { reqId -> buildMinterInitScript(reqId, integrityToken) }
            )
            JSONObject(res).optBoolean("ready", false)
        }.onFailure { if (it is CancellationException) throw it }
            .getOrDefault(false)
    }

    private suspend fun mintBoundToken(webView: WebView, binding: String): String? {
        return runCatching {
            val res = executeJsRequest(
                webView = webView,
                timeoutMs = MINT_TIMEOUT_MS,
                scriptFactory = { reqId -> buildMintScript(reqId, binding) }
            )
            JSONObject(res).optString("token").takeIf { it.isNotBlank() && it != "null" }
        }.onFailure { if (it is CancellationException) throw it }
            .getOrNull()
    }

    private suspend fun executeJsRequest(
        webView: WebView,
        timeoutMs: Long,
        scriptFactory: (requestId: String) -> String
    ): String {
        val requestId = "bg_${reqSeq.getAndIncrement()}"
        val deferred = CompletableDeferred<String>()
        pending[requestId] = deferred
        return try {
            val script = scriptFactory(requestId)
            withContext(Dispatchers.Main.immediate) {
                webView.evaluateJavascript(script, null)
            }
            withTimeout(timeoutMs) { deferred.await() }
        } finally {
            pending.remove(requestId)
        }
    }

    private fun buildSnapshotScript(
        requestId: String,
        interpreterJs: String,
        challenge: BotGuardProtocol.BgChallenge
    ): String {
        val reqIdJs = JSONObject.quote(requestId)
        val globalNameJs = JSONObject.quote(challenge.globalName)
        val programJs = JSONObject.quote(challenge.program)
        val fArgJs = challenge.interpreterArgs.getOrNull(0)?.let(BotGuardProtocol::toJsLiteral) ?: "undefined"
        val qArgJs = challenge.interpreterArgs.getOrNull(1)?.let(BotGuardProtocol::toJsLiteral) ?: "undefined"
        return """
            (function() {
              function send(obj) {
                try { window.$JS_BRIDGE_NAME.onResult($reqIdJs, JSON.stringify(obj)); } catch (_) {}
              }
              var finished = false;
              function done(obj) {
                if (finished) return;
                finished = true;
                send(obj);
              }
              try {
                if (!window.__hampBgInterpLoaded) {
                  (0, eval)(${JSONObject.quote(interpreterJs)});
                  window.__hampBgInterpLoaded = true;
                }
                var globalName = $globalNameJs;
                var program = $programJs;
                var bgObj = window[globalName];
                if (!bgObj) {
                  done({ error: 'BotGuard global missing: ' + globalName });
                  return;
                }
                var runner = bgObj.a || bgObj.bg || (typeof bgObj === 'function' ? bgObj : null);
                if (typeof runner !== 'function') {
                  done({ error: 'BotGuard runner entrypoint missing' });
                  return;
                }
                var signals = [];
                window.__hampWebPoSignals = signals;
                runner.call(
                  bgObj,
                  program,
                  function(vmArg) {
                    try {
                      var snapshotFn = typeof vmArg === 'function'
                        ? vmArg
                        : (Array.isArray(vmArg) ? vmArg[0] : (vmArg && vmArg.a));
                      if (typeof snapshotFn !== 'function') {
                        done({ error: 'BotGuard asyncSnapshotFunction unavailable' });
                        return;
                      }
                      snapshotFn(
                        function(bgResponse) {
                          done({
                            response: bgResponse == null ? '' : String(bgResponse),
                            hasSignalFn: Array.isArray(signals) && typeof signals[0] === 'function'
                          });
                        },
                        [{}, undefined, signals, undefined]
                      );
                    } catch (innerErr) {
                      done({ error: String(innerErr) });
                    }
                  },
                  true,
                  undefined,
                  function() {},
                  [[], signals],
                  $fArgJs,
                  $qArgJs
                );
              } catch (outerErr) {
                done({ error: String(outerErr) });
              }
            })();
        """.trimIndent()
    }

    private fun buildMinterInitScript(requestId: String, integrityToken: String): String {
        val reqIdJs = JSONObject.quote(requestId)
        val tokenJs = JSONObject.quote(integrityToken)
        return """
            (function() {
              function send(obj) {
                try { window.$JS_BRIDGE_NAME.onResult($reqIdJs, JSON.stringify(obj)); } catch (_) {}
              }
              try {
                var signals = window.__hampWebPoSignals;
                if (!Array.isArray(signals) || typeof signals[0] !== 'function') {
                  send({ ready: false });
                  return;
                }
                var b64 = $tokenJs.replace(/-/g, '+').replace(/_/g, '/');
                while (b64.length % 4 !== 0) b64 += '=';
                var bin = atob(b64);
                var bytes = new Uint8Array(bin.length);
                for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                Promise.resolve(signals[0](bytes)).then(function(minter) {
                  window.__hampMinter = minter || null;
                  send({ ready: !!minter });
                }, function() {
                  send({ ready: false });
                });
              } catch (_) {
                send({ ready: false });
              }
            })();
        """.trimIndent()
    }

    private fun buildMintScript(requestId: String, binding: String): String {
        val reqIdJs = JSONObject.quote(requestId)
        val bindingJs = JSONObject.quote(binding)
        return """
            (function() {
              function send(obj) {
                try { window.$JS_BRIDGE_NAME.onResult($reqIdJs, JSON.stringify(obj)); } catch (_) {}
              }
              try {
                var minter = window.__hampMinter;
                if (!minter) { send({ token: null }); return; }
                var encoded = new TextEncoder().encode($bindingJs);
                var outP;
                if (typeof minter === 'function') {
                  outP = Promise.resolve(minter(encoded));
                } else if (typeof minter.mintAsWebsafeString === 'function') {
                  outP = Promise.resolve(minter.mintAsWebsafeString(encoded));
                } else if (typeof minter.a === 'function') {
                  outP = Promise.resolve(minter.a(encoded));
                } else {
                  send({ token: null });
                  return;
                }
                outP.then(function(raw) {
                  var tok = null;
                  if (typeof raw === 'string') {
                    tok = raw;
                  } else if (raw && typeof raw.length === 'number') {
                    var bin = '';
                    for (var i = 0; i < raw.length; i++) bin += String.fromCharCode(raw[i] & 0xFF);
                    tok = btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
                  }
                  send({ token: tok });
                }, function() {
                  send({ token: null });
                });
              } catch (_) {
                send({ token: null });
              }
            })();
        """.trimIndent()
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

    private fun cancelAllPending() {
        val entries = pending.values.toList()
        pending.clear()
        entries.forEach { it.cancel() }
    }

    private fun failAllPending(error: Throwable) {
        val entries = pending.values.toList()
        pending.clear()
        entries.forEach { it.completeExceptionally(error) }
    }

    private fun destroyWebViewSafely(webView: WebView, rendererGone: Boolean = false) {
        runCatching {
            if (!rendererGone) {
                webView.stopLoading()
            }
            webView.removeJavascriptInterface(JS_BRIDGE_NAME)
            if (!rendererGone) {
                webView.clearHistory()
            }
            webView.destroy()
        }
    }

    private fun blockedResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    companion object {
        private const val TAG = "HampWebViewBG"
        private const val JS_BRIDGE_NAME = "__hampBg"
        internal const val FAILURE_COOLDOWN_MS = 15_000L
        internal const val RENDERER_CRASH_COOLDOWN_MS = 5 * 60_000L
        private const val PAGE_LOAD_TIMEOUT_MS = 8_000L
        private const val SNAPSHOT_TIMEOUT_MS = 20_000L
        private const val MINTER_INIT_TIMEOUT_MS = 8_000L
        private const val MINT_TIMEOUT_MS = 5_000L

        private val GENERIC_EMULATOR_REGEX = Regex("""(?:^|[\s/])generic(?:_x86(?:_64)?|_arm(?:64)?|_phone(?:64)?|64)?(?:[\s/:]|$)""")
        private val STRICT_WEBVIEW_SKIP_MARKERS = listOf(
            "fydeos", "vmware", "vbox", "virtualbox", "qemu", "ranchu",
            "goldfish", "emulator", "chromium", "sdk_gphone"
        )

        internal fun shouldSkipForEnvironment(fingerprint: String): Boolean {
            val lower = fingerprint.lowercase(Locale.US)
            return STRICT_WEBVIEW_SKIP_MARKERS.any { it in lower } ||
                GENERIC_EMULATOR_REGEX.containsMatchIn(lower)
        }

        private fun currentDeviceFingerprint(): String = listOf(
            Build.FINGERPRINT,
            Build.MODEL,
            Build.MANUFACTURER,
            Build.BRAND,
            Build.BOARD,
            Build.HARDWARE,
            Build.DEVICE
        ).joinToString(" ")

        internal fun shouldSkipForCooldown(
            nowMs: Long,
            lastFailureAtMs: Long,
            rendererCrashUntilMs: Long
        ): Boolean {
            if (rendererCrashUntilMs > 0L && nowMs < rendererCrashUntilMs) return true
            if (lastFailureAtMs > 0L && nowMs - lastFailureAtMs < FAILURE_COOLDOWN_MS) return true
            return false
        }

        private val ALLOWED_BOTGUARD_HOSTS = setOf(
            "www.youtube.com",
            "m.youtube.com",
            "youtube.com",
            "jnn-pa.googleapis.com",
            "www.gstatic.com",
            "ssl.gstatic.com",
            "www.google.com",
            "google.com"
        )

        internal fun isAllowedBotGuardHost(host: String?): Boolean {
            val h = host?.lowercase(Locale.US)?.trim().orEmpty()
            return h in ALLOWED_BOTGUARD_HOSTS
        }

        private fun isAllowedBotGuardUri(uri: Uri): Boolean {
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
            if (scheme != "https") return false
            return isAllowedBotGuardHost(uri.host)
        }
    }
}
