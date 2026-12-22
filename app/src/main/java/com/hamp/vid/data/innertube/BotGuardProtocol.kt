package com.hamp.vid.data.innertube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/**
 * Shared BotGuard / WAA HTTP protocol helper used by [WebViewBotGuardPoTokenProvider]
 * and [AndroidBotGuardPoTokenProvider].
 */
internal object BotGuardProtocol {

    private const val WAA_REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
    private val PROTOBUF_JSON_MEDIA_TYPE = "application/json+protobuf; charset=utf-8".toMediaType()
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    data class BgChallenge(
        val program: String,
        val globalName: String,
        val interpreterUrl: String? = null,
        val inlineInterpreterJs: String? = null,
        val interpreterArgs: List<Any?> = emptyList()
    )

    data class IntegrityTokenResult(
        val integrityToken: String?,
        val estimatedTtlMs: Long,
        val fallbackToken: String?
    )

    suspend fun fetchChallenge(
        httpClient: OkHttpClient,
        visitorData: String?,
        apiKey: String?,
        waaApiKeyProvider: suspend () -> String?,
        region: String,
        language: String
    ): BgChallenge = withContext(Dispatchers.IO) {
        coroutineContext.ensureActive()
        val attChallenge = runCatching {
            fetchChallengeViaInnerTubeAtt(httpClient, visitorData, apiKey, region, language)
        }.onFailure { if (it is CancellationException) throw it }
            .getOrNull()
        if (attChallenge != null) return@withContext attChallenge

        coroutineContext.ensureActive()
        val waaKey = waaApiKeyProvider() ?: apiKey
        val waaChallenge = runCatching {
            fetchChallengeViaWaaCreate(httpClient, waaKey)
        }.onFailure { if (it is CancellationException) throw it }
            .getOrNull()
        if (waaChallenge != null) return@withContext waaChallenge

        coroutineContext.ensureActive()
        throw IllegalStateException("Could not acquire BotGuard challenge from /att/get or Waa/Create.")
    }

    private fun fetchChallengeViaInnerTubeAtt(
        httpClient: OkHttpClient,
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

    private suspend fun fetchChallengeViaWaaCreate(
        httpClient: OkHttpClient,
        waaKey: String?
    ): BgChallenge? {
        val endpoints = listOf(
            "https://jnn-pa.googleapis.com/\$rpc/google.internal.waa.v1.Waa/Create",
            "https://www.youtube.com/api/jnn/v1/Create"
        )
        val payload = JSONArray().put(WAA_REQUEST_KEY).toString()
        for (url in endpoints) {
            coroutineContext.ensureActive()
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
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    suspend fun fetchInterpreterScript(
        httpClient: OkHttpClient,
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

    suspend fun requestIntegrityToken(
        httpClient: OkHttpClient,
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
            coroutineContext.ensureActive()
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

    fun decodeShiftedWaaChallenge(encoded: String): BgChallenge? {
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

    fun parseWaaCreatePayload(raw: String): BgChallenge? {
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

    fun parseIntegrityTokenResponse(raw: String): IntegrityTokenResult? {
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

    fun toJsLiteral(value: Any?): String = when (value) {
        null -> "null"
        is JSONArray -> value.toString()
        is JSONObject -> value.toString()
        is Number, is Boolean -> value.toString()
        else -> JSONObject.quote(value.toString())
    }

    fun normalizeUrl(url: String): String = when {
        url.startsWith("//") -> "https:$url"
        url.startsWith("/") -> "https://www.youtube.com$url"
        else -> url
    }
}
