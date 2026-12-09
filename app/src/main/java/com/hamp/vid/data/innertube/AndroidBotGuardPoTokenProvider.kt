package com.hamp.vid.data.innertube

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class AndroidBotGuardPoTokenProvider(
    context: Context,
    private val httpClient: OkHttpClient
) : PoTokenProvider {

    private val appContext = context.applicationContext
    private val sessionMutex = Mutex()

    @Volatile
    private var cachedSession: WarmBotGuardSession? = null

    @Volatile
    private var lastError: String? = null

    @Volatile
    private var lastFailureAt: Long = 0L

    private data class BgChallenge(
        val program: String,
        val globalName: String,
        val interpreterUrl: String
    )

    private data class IntegrityTokenResult(
        val integrityToken: String,
        val estimatedTtlMs: Long,
        val fallbackToken: String?
    )

    private class WarmBotGuardSession(
        val visitorData: String?,
        val expiresAtMs: Long,
        val webView: WebView,
        val bridge: BgJsBridge,
        val fallbackToken: String?,
        var streamingPoToken: String?
    ) {
        fun isValid(requestedVisitorData: String?, now: Long): Boolean {
            if (now >= expiresAtMs) return false
            if (!requestedVisitorData.isNullOrBlank() && visitorData != requestedVisitorData) return false
            return !bridge.rendererDead
        }
    }

    private class BgJsBridge {
        @Volatile
        var rendererDead: Boolean = false

        @Volatile
        var snapshotDeferred: CompletableDeferred<Pair<String, Boolean>>? = null

        @Volatile
        var minterReadyDeferred: CompletableDeferred<Boolean>? = null

        val mintDeferreds = ConcurrentHashMap<String, CompletableDeferred<String>>()

        @JavascriptInterface
        fun onSnapshotReady(bgResponse: String?, hasMinter: Boolean) {
            val res = bgResponse.orEmpty()
            val d = snapshotDeferred
            if (res.isBlank()) {
                d?.completeExceptionally(IllegalStateException("BotGuard VM returned an empty response."))
            } else {
                d?.complete(res to hasMinter)
            }
        }

        @JavascriptInterface
        fun onSnapshotError(error: String?) {
            snapshotDeferred?.completeExceptionally(
                IllegalStateException(error?.takeIf { it.isNotBlank() } ?: "BotGuard VM execution failed.")
            )
        }

        @JavascriptInterface
        fun onMinterReady(ok: Boolean, error: String?) {
            val d = minterReadyDeferred
            if (ok) {
                d?.complete(true)
            } else {
                d?.completeExceptionally(
                    IllegalStateException(error?.takeIf { it.isNotBlank() } ?: "WebPO minter initialization failed.")
                )
            }
        }

        @JavascriptInterface
        fun onTokenMinted(requestId: String?, token: String?, error: String?) {
            val id = requestId ?: return
            val d = mintDeferreds.remove(id) ?: return
            if (!token.isNullOrBlank()) {
                d.complete(token)
            } else {
                d.completeExceptionally(
                    IllegalStateException(error?.takeIf { it.isNotBlank() } ?: "PO token minting failed.")
                )
            }
        }

        fun failAll(reason: String) {
            rendererDead = true
            val ex = IllegalStateException(reason)
            snapshotDeferred?.completeExceptionally(ex)
            minterReadyDeferred?.completeExceptionally(ex)
            mintDeferreds.values.forEach { it.completeExceptionally(ex) }
            mintDeferreds.clear()
        }
    }

    companion object {
        private const val TAG = "HampBotGuard"
        private const val WAA_REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
        private const val VIRTUAL_HTML_URL = "https://www.youtube.com/__hampvid_bg.html"
        private const val VIRTUAL_JS_URL = "https://www.youtube.com/__hampvid_bg.js"
        private const val FAILURE_COOLDOWN_MS = 15_000L
        private val PROTOBUF_JSON_MEDIA_TYPE = "application/json+protobuf; charset=utf-8".toMediaType()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    override fun lastErrorMessage(): String? = lastError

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
                val playerToken = if (!videoId.isNullOrBlank()) {
                    mintBoundToken(existing, videoId) ?: existing.streamingPoToken ?: existing.fallbackToken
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
                        source = "botguard-cached"
                    )
                }
                destroySession(existing)
                cachedSession = null
            }

            if (lastFailureAt > 0L && now - lastFailureAt < FAILURE_COOLDOWN_MS) {
                return@withLock null
            }

            return@withLock runCatching {
                val created = createWarmSession(visitorData, apiKey, region)
                cachedSession = created
                val playerToken = if (!videoId.isNullOrBlank()) {
                    mintBoundToken(created, videoId) ?: created.streamingPoToken ?: created.fallbackToken
                } else {
                    created.streamingPoToken ?: created.fallbackToken
                }
                val streamingToken = created.streamingPoToken ?: created.fallbackToken ?: playerToken
                lastError = null
                lastFailureAt = 0L
                PoTokenBundle(
                    playerPoToken = playerToken,
                    streamingPoToken = streamingToken,
                    visitorData = created.visitorData,
                    source = "botguard-live"
                )
            }.getOrElse { err ->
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
        region: String
    ): WarmBotGuardSession {
        val challenge = fetchChallenge(visitorData, apiKey, region)
        val interpreterJs = fetchInterpreterScript(challenge.interpreterUrl)

        val bridge = BgJsBridge()
        val webView = createHeadlessWebView(bridge, interpreterJs)
        try {
            val (bgResponse, hasMinter) = runSnapshotInWebView(webView, bridge, challenge)
            val integrity = requestIntegrityToken(bgResponse)

            var streamingPoToken: String? = integrity.fallbackToken
            if (hasMinter) {
                val minterOk = initializeMinterInWebView(webView, bridge, integrity.integrityToken)
                if (minterOk && !visitorData.isNullOrBlank()) {
                    mintInWebView(webView, bridge, visitorData)?.let {
                        streamingPoToken = it
                    }
                }
            }

            val ttlMs = integrity.estimatedTtlMs.coerceIn(60_000L, 12L * 60L * 60L * 1000L)
            return WarmBotGuardSession(
                visitorData = visitorData,
                expiresAtMs = System.currentTimeMillis() + ttlMs - 30_000L,
                webView = webView,
                bridge = bridge,
                fallbackToken = integrity.fallbackToken,
                streamingPoToken = streamingPoToken
            )
        } catch (t: Throwable) {
            withContext(Dispatchers.Main) {
                runCatching { webView.destroy() }
            }
            throw t
        }
    }

    private suspend fun mintBoundToken(
        session: WarmBotGuardSession,
        binding: String
    ): String? {
        if (session.bridge.rendererDead) return null
        return runCatching {
            mintInWebView(session.webView, session.bridge, binding)
        }.getOrNull()
    }

    private suspend fun destroySession(session: WarmBotGuardSession) {
        session.bridge.failAll("Session replaced")
        withContext(Dispatchers.Main) {
            runCatching {
                session.webView.stopLoading()
                session.webView.destroy()
            }
        }
    }

    private suspend fun fetchChallenge(
        visitorData: String?,
        apiKey: String?,
        region: String
    ): BgChallenge = withContext(Dispatchers.IO) {
        val attChallenge = runCatching { fetchChallengeViaInnerTubeAtt(visitorData, apiKey, region) }.getOrNull()
        if (attChallenge != null) return@withContext attChallenge

        val waaChallenge = runCatching { fetchChallengeViaWaaCreate() }.getOrNull()
        if (waaChallenge != null) return@withContext waaChallenge

        throw IllegalStateException("Could not acquire BotGuard challenge from /att/get or Waa/Create.")
    }

    private fun fetchChallengeViaInnerTubeAtt(
        visitorData: String?,
        apiKey: String?,
        region: String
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
        val config = InnerTubeConstants.MWEB
        val body = JSONObject().apply {
            put("context", InnerTubeConstants.buildContext(config, visitorData, "en", region))
            put("engagementType", "ENGAGEMENT_TYPE_UNBOUND")
        }
        val reqBuilder = Request.Builder()
            .url(cleanUrl)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
        InnerTubeConstants.buildHeaders(config, visitorData).forEach { (k, v) ->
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

    private fun fetchChallengeViaWaaCreate(): BgChallenge? {
        val endpoints = listOf(
            "https://www.youtube.com/api/jnn/v1/Create",
            "https://jnn-pa.googleapis.com/\$rpc/google.internal.waa.v1.Waa/Create"
        )
        val payload = JSONArray().put(WAA_REQUEST_KEY).toString()
        for (url in endpoints) {
            val parsed = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", InnerTubeConstants.WATCH_WEB_USER_AGENT)
                    .header("Origin", "https://www.youtube.com")
                    .header("Referer", "https://www.youtube.com/")
                    .header("Content-Type", "application/json+protobuf")
                    .post(payload.toRequestBody(PROTOBUF_JSON_MEDIA_TYPE))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val raw = resp.body?.string()?.trim() ?: return@use null
                    parseWaaCreatePayload(raw)
                }
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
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
            return BgChallenge(program, globalName, normalizeUrl(interp))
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
            val interp = strings.firstOrNull { it.contains("botguard") || it.contains("/_/js/") || it.startsWith("https://") || it.startsWith("//") }
                ?: return null
            val program = strings.filter { it != interp }.maxByOrNull { it.length } ?: return null
            val globalName = strings.firstOrNull {
                it != interp && it != program && it.length in 2..48 && !it.contains('/') && !it.contains(' ')
            } ?: return null
            return BgChallenge(program, globalName, normalizeUrl(interp))
        }
        return null
    }

    private suspend fun fetchInterpreterScript(url: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", InnerTubeConstants.WATCH_WEB_USER_AGENT)
            .header("Referer", "https://www.youtube.com/")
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

    private suspend fun requestIntegrityToken(botguardResponse: String): IntegrityTokenResult =
        withContext(Dispatchers.IO) {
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
                        .post(payload.toRequestBody(PROTOBUF_JSON_MEDIA_TYPE))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException("GenerateIT failed (HTTP ${resp.code})")
                        }
                        val raw = resp.body?.string()?.trim().orEmpty()
                        parseIntegrityTokenResponse(raw)
                            ?: throw IllegalStateException("GenerateIT response missing integrityToken")
                    }
                }
                result.getOrNull()?.let { return@withContext it }
                lastErr = result.exceptionOrNull()
            }
            throw (lastErr ?: IllegalStateException("All GenerateIT endpoints failed."))
        }

    private fun parseIntegrityTokenResponse(raw: String): IntegrityTokenResult? {
        if (raw.startsWith("{")) {
            val obj = JSONObject(raw)
            val token = obj.optString("integrityToken").takeIf { it.isNotBlank() } ?: return null
            val ttlSecs = obj.optLong("estimatedTtlSecs", 21_600L).takeIf { it > 0L } ?: 21_600L
            val fallback = obj.optString("websafeFallbackToken").takeIf { it.isNotBlank() }
            return IntegrityTokenResult(token, ttlSecs * 1000L, fallback)
        }
        if (raw.startsWith("[")) {
            val arr = JSONArray(raw)
            val token = arr.optString(0).takeIf { it.isNotBlank() } ?: return null
            val ttlSecs = arr.optLong(1, 21_600L).takeIf { it > 0L } ?: 21_600L
            val fallback = arr.optString(3).takeIf { it.isNotBlank() }
            return IntegrityTokenResult(token, ttlSecs * 1000L, fallback)
        }
        return null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun createHeadlessWebView(
        bridge: BgJsBridge,
        interpreterJs: String
    ): WebView = withContext(Dispatchers.Main) {
        val pageLoaded = CompletableDeferred<Boolean>()
        val wv = WebView(appContext).apply {
            // Avoid hardware GPU rendernode allocation on headless cloud emulators.
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            layout(0, 0, 1, 1)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                cacheMode = WebSettings.LOAD_NO_CACHE
                userAgentString = InnerTubeConstants.WATCH_WEB_USER_AGENT
                mediaPlaybackRequiresUserGesture = true
            }
            runCatching { CookieManager.getInstance().setAcceptCookie(true) }
            addJavascriptInterface(bridge, "HampBgBridge")
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                    if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        Log.w(TAG, "WebView JS error: ${consoleMessage.message()}")
                    }
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString().orEmpty()
                    return when {
                        reqUrl == VIRTUAL_JS_URL -> WebResourceResponse(
                            "application/javascript",
                            "utf-8",
                            200,
                            "OK",
                            mapOf("Cache-Control" to "no-store"),
                            ByteArrayInputStream(interpreterJs.toByteArray(Charsets.UTF_8))
                        )
                        reqUrl == VIRTUAL_HTML_URL -> {
                            val html = """
                                <!doctype html>
                                <html>
                                  <head><meta charset="utf-8"></head>
                                  <body>
                                    <script src="$VIRTUAL_JS_URL"></script>
                                  </body>
                                </html>
                            """.trimIndent()
                            WebResourceResponse(
                                "text/html",
                                "utf-8",
                                200,
                                "OK",
                                mapOf("Cache-Control" to "no-store"),
                                ByteArrayInputStream(html.toByteArray(Charsets.UTF_8))
                            )
                        }
                        else -> super.shouldInterceptRequest(view, request)
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (!pageLoaded.isCompleted) pageLoaded.complete(true)
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    val reason = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && detail?.didCrash() == true) {
                        "WebView renderer crashed during BotGuard execution"
                    } else {
                        "WebView renderer terminated"
                    }
                    bridge.failAll(reason)
                    if (!pageLoaded.isCompleted) {
                        pageLoaded.completeExceptionally(IllegalStateException(reason))
                    }
                    return true
                }
            }
            loadUrl(VIRTUAL_HTML_URL)
        }

        val loaded = withTimeoutOrNull(10_000L) { pageLoaded.await() }
        if (loaded != true) {
            runCatching { wv.destroy() }
            throw IllegalStateException("Timed out loading BotGuard interpreter in headless WebView.")
        }
        wv
    }

    private suspend fun runSnapshotInWebView(
        webView: WebView,
        bridge: BgJsBridge,
        challenge: BgChallenge
    ): Pair<String, Boolean> {
        val deferred = CompletableDeferred<Pair<String, Boolean>>()
        bridge.snapshotDeferred = deferred
        val js = """
            (function() {
              try {
                var globalName = ${JSONObject.quote(challenge.globalName)};
                var program = ${JSONObject.quote(challenge.program)};
                var bgObj = window[globalName];
                if (!bgObj) {
                  HampBgBridge.onSnapshotError('BotGuard global not initialized: ' + globalName);
                  return;
                }
                var runner = bgObj.a || bgObj.bg || (typeof bgObj === 'function' ? bgObj : null);
                if (typeof runner !== 'function') {
                  HampBgBridge.onSnapshotError('BotGuard runner entrypoint missing');
                  return;
                }
                var webPoSignalOutput = [];
                window.__hampWebPoSignals = webPoSignalOutput;
                var sent = false;
                runner.call(
                  bgObj,
                  program,
                  function(vmArg) {
                    try {
                      var snapshotFn = typeof vmArg === 'function'
                        ? vmArg
                        : (Array.isArray(vmArg) ? vmArg[0] : (vmArg && vmArg.a));
                      if (typeof snapshotFn !== 'function') {
                        if (!sent) {
                          sent = true;
                          HampBgBridge.onSnapshotError('BotGuard asyncSnapshotFunction unavailable');
                        }
                        return;
                      }
                      snapshotFn(function(bgResponse) {
                        if (sent) return;
                        sent = true;
                        var hasMinter = Array.isArray(window.__hampWebPoSignals) &&
                          typeof window.__hampWebPoSignals[0] === 'function';
                        HampBgBridge.onSnapshotReady(String(bgResponse || ''), hasMinter);
                      }, [undefined, undefined, undefined, webPoSignalOutput]);
                    } catch (err) {
                      if (!sent) {
                        sent = true;
                        HampBgBridge.onSnapshotError(String(err));
                      }
                    }
                  },
                  true,
                  undefined,
                  function() {},
                  [[], webPoSignalOutput]
                );
              } catch (outerErr) {
                HampBgBridge.onSnapshotError(String(outerErr));
              }
            })();
        """.trimIndent()

        withContext(Dispatchers.Main) {
            webView.evaluateJavascript(js, null)
        }
        return withTimeoutOrNull(12_000L) { deferred.await() }
            ?: throw IllegalStateException("Timed out executing BotGuard VM snapshot.")
    }

    private suspend fun initializeMinterInWebView(
        webView: WebView,
        bridge: BgJsBridge,
        integrityToken: String
    ): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        bridge.minterReadyDeferred = deferred
        val js = """
            (async function() {
              try {
                var signals = window.__hampWebPoSignals;
                if (!Array.isArray(signals) || typeof signals[0] !== 'function') {
                  HampBgBridge.onMinterReady(false, 'webPoSignalOutput[0] missing');
                  return;
                }
                var tokenStr = ${JSONObject.quote(integrityToken)};
                var b64 = tokenStr.replace(/-/g, '+').replace(/_/g, '/');
                while (b64.length % 4 !== 0) b64 += '=';
                var bin = atob(b64);
                var bytes = new Uint8Array(bin.length);
                for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                var minter = await Promise.resolve(signals[0](bytes));
                if (!minter) {
                  HampBgBridge.onMinterReady(false, 'Minter factory returned empty');
                  return;
                }
                window.__hampMinter = minter;
                HampBgBridge.onMinterReady(true, null);
              } catch (err) {
                HampBgBridge.onMinterReady(false, String(err));
              }
            })();
        """.trimIndent()

        withContext(Dispatchers.Main) {
            webView.evaluateJavascript(js, null)
        }
        return withTimeoutOrNull(8_000L) {
            runCatching { deferred.await() }.getOrDefault(false)
        } ?: false
    }

    private suspend fun mintInWebView(
        webView: WebView,
        bridge: BgJsBridge,
        binding: String
    ): String? {
        val reqId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<String>()
        bridge.mintDeferreds[reqId] = deferred
        val js = """
            (async function() {
              var reqId = ${JSONObject.quote(reqId)};
              try {
                var minter = window.__hampMinter;
                if (!minter) {
                  HampBgBridge.onTokenMinted(reqId, null, 'Minter not initialized');
                  return;
                }
                var encoded = new TextEncoder().encode(${JSONObject.quote(binding)});
                var raw;
                if (typeof minter === 'function') {
                  raw = await Promise.resolve(minter(encoded));
                } else if (typeof minter.mintAsWebsafeString === 'function') {
                  raw = await Promise.resolve(minter.mintAsWebsafeString(encoded));
                } else if (typeof minter.a === 'function') {
                  raw = await Promise.resolve(minter.a(encoded));
                } else {
                  HampBgBridge.onTokenMinted(reqId, null, 'No callable mint method');
                  return;
                }
                if (typeof raw === 'string') {
                  HampBgBridge.onTokenMinted(reqId, raw, null);
                  return;
                }
                if (raw && (raw instanceof Uint8Array || ArrayBuffer.isView(raw))) {
                  var u8 = new Uint8Array(raw.buffer, raw.byteOffset, raw.byteLength);
                  var bin = '';
                  for (var i = 0; i < u8.length; i++) bin += String.fromCharCode(u8[i]);
                  var token = btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
                  HampBgBridge.onTokenMinted(reqId, token, null);
                  return;
                }
                HampBgBridge.onTokenMinted(reqId, null, 'Unsupported token output');
              } catch (err) {
                HampBgBridge.onTokenMinted(reqId, null, String(err));
              }
            })();
        """.trimIndent()

        withContext(Dispatchers.Main) {
            webView.evaluateJavascript(js, null)
        }
        return try {
            withTimeoutOrNull(5_000L) {
                runCatching { deferred.await() }.getOrNull()
            }
        } finally {
            bridge.mintDeferreds.remove(reqId)
        }
    }

    private fun normalizeUrl(url: String): String = when {
        url.startsWith("//") -> "https:$url"
        url.startsWith("/") -> "https://www.youtube.com$url"
        else -> Uri.parse(url).toString()
    }
}
