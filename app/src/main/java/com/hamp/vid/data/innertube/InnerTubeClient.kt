package com.hamp.vid.data.innertube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class InnerTubeRequestException(
    val endpoint: String,
    val client: String,
    val httpStatus: Int
) : IOException("YouTube $endpoint request failed (HTTP $httpStatus, client $client).")

data class InnerTubeAttemptFailure(
    val client: String,
    val message: String,
    val httpStatus: Int? = null,
    val playabilityStatus: String? = null
)

class InnerTubeCascadeException(
    val endpoint: String,
    val attempts: List<InnerTubeAttemptFailure>
) : IOException(formatAttempts(endpoint, attempts)) {
    companion object {
        private fun formatAttempts(endpoint: String, attempts: List<InnerTubeAttemptFailure>): String {
            if (attempts.isEmpty()) return "All YouTube $endpoint requests failed."
            val distinctSummary = attempts.joinToString(" | ") { attempt ->
                val tag = attempt.playabilityStatus
                    ?: attempt.httpStatus?.let { "HTTP $it" }
                    ?: "FAILED"
                val detail = attempt.message
                    .removePrefix("Client ${attempt.client} returned unplayable data")
                    .trim()
                "${attempt.client} [$tag]${if (detail.isNotEmpty() && detail != "($tag): No usable stream formats were resolved.") " $detail" else ""}"
            }
            return "All $endpoint clients failed: $distinctSummary"
        }
    }
}

data class InnerTubeBootstrap(
    val apiKey: String? = null,
    val visitorData: String? = null,
    val playerId: String? = null,
    val sts: Int? = null,
    val fetchedAt: Long = 0L
)

class InnerTubeClient(
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {
    private data class VisitorSession(
        @Volatile var value: String? = null,
        @Volatile var fetchedAt: Long = 0L,
        @Volatile var attemptedAt: Long = 0L,
        @Volatile var generation: Int = 0,
        val mutex: Mutex = Mutex()
    )

    private val visitorSessions = ConcurrentHashMap<String, VisitorSession>()
    private val bootstrapMutex = Mutex()

    @Volatile
    private var latestVisitorData: String? = null

    @Volatile
    private var cachedBootstrap: InnerTubeBootstrap = InnerTubeBootstrap()

    @Volatile
    private var bootstrapAttemptedAt: Long = 0L

    companion object {
        private const val VISITOR_DATA_TTL_MS = 6L * 60L * 60L * 1000L
        private const val VISITOR_RETRY_MS = 30_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val API_KEY_REGEX = Regex(""""INNERTUBE_API_KEY"\s*:\s*"(AIza[0-9A-Za-z_-]{20,})"""")
        private val VISITOR_DATA_REGEX = Regex(""""(?:VISITOR_DATA|visitorData)"\s*:\s*"([^"]{10,})"""")
        private val SW_VISITOR_DATA_REGEX = Regex(""""(Cg[st][A-Za-z0-9_%=-]{10,})"""")
        private val PLAYER_ID_REGEX = Regex("""(?:\\/|/)s(?:\\/|/)player(?:\\/|/)([a-zA-Z0-9_-]+)(?:\\/|/)""")
        private val STS_REGEX = Regex(""""(?:STS|signatureTimestamp)"\s*:\s*(\d{5,9})""")
    }

    fun cachedBootstrapSnapshot(): InnerTubeBootstrap = cachedBootstrap

    fun currentWebVisitorData(): String? = cachedBootstrap.visitorData ?: latestVisitorData

    private fun sessionFor(config: InnerTubeClientConfig, region: String): VisitorSession {
        val key = "${config.clientName}:${config.clientVersion}:$region"
        return visitorSessions.getOrPut(key) { VisitorSession() }
    }

    private fun learnVisitor(session: VisitorSession, response: JSONObject) {
        val value = response.optJSONObject("responseContext")?.optString("visitorData")?.takeIf { it.isNotBlank() }
        if (value != null) {
            session.value = value
            session.fetchedAt = System.currentTimeMillis()
            session.generation++
            latestVisitorData = value
        }
    }

    private fun normalizeVisitorData(raw: String?): String? {
        val cleaned = raw?.trim()?.takeIf { it.length >= 10 } ?: return null
        val unescaped = cleaned
            .replace("\\u003d", "=", ignoreCase = true)
            .replace("\\u0026", "&", ignoreCase = true)
        return if ('%' in unescaped) {
            runCatching { java.net.URLDecoder.decode(unescaped, "UTF-8") }.getOrDefault(unescaped)
        } else {
            unescaped
        }
    }

    private fun parseBootstrapFromText(text: String, base: InnerTubeBootstrap): InnerTubeBootstrap {
        val apiKey = API_KEY_REGEX.find(text)?.groupValues?.get(1) ?: base.apiKey
        val parsedVisitor = VISITOR_DATA_REGEX.find(text)?.groupValues?.get(1)
            ?: SW_VISITOR_DATA_REGEX.find(text)?.groupValues?.get(1)
        val visitor = normalizeVisitorData(parsedVisitor) ?: base.visitorData
        val playerId = PLAYER_ID_REGEX.find(text)?.groupValues?.get(1) ?: base.playerId
        val sts = STS_REGEX.find(text)?.groupValues?.get(1)?.take(5)?.toIntOrNull() ?: base.sts
        return InnerTubeBootstrap(
            apiKey = apiKey,
            visitorData = visitor,
            playerId = playerId,
            sts = sts,
            fetchedAt = System.currentTimeMillis()
        )
    }

    private fun fetchWebText(url: String, userAgent: String = InnerTubeConstants.WATCH_WEB_USER_AGENT): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        }.getOrNull()
    }

    suspend fun ensureBootstrap(region: String = "US"): InnerTubeBootstrap {
        val now = System.currentTimeMillis()
        val current = cachedBootstrap
        if (now - current.fetchedAt < VISITOR_DATA_TTL_MS &&
            !current.apiKey.isNullOrBlank() &&
            !current.visitorData.isNullOrBlank()
        ) {
            return current
        }
        return bootstrapMutex.withLock {
            val recheckNow = System.currentTimeMillis()
            val latest = cachedBootstrap
            if (recheckNow - latest.fetchedAt < VISITOR_DATA_TTL_MS &&
                !latest.apiKey.isNullOrBlank() &&
                !latest.visitorData.isNullOrBlank()
            ) {
                return@withLock latest
            }
            if (bootstrapAttemptedAt > 0L && recheckNow - bootstrapAttemptedAt < VISITOR_RETRY_MS) {
                return@withLock latest
            }
            bootstrapAttemptedAt = recheckNow
            withContext(Dispatchers.IO) {
                var updated = latest
                fetchWebText("https://www.youtube.com/sw.js_data")?.let { sw ->
                    updated = parseBootstrapFromText(sw, updated)
                }
                if (updated.apiKey.isNullOrBlank() || updated.visitorData.isNullOrBlank()) {
                    fetchWebText("https://www.youtube.com/?hl=en&gl=${region.uppercase()}")?.let { html ->
                        updated = parseBootstrapFromText(html, updated)
                    }
                }
                if (updated.playerId.isNullOrBlank()) {
                    fetchWebText("https://www.youtube.com/iframe_api")?.let { iframeJs ->
                        updated = parseBootstrapFromText(iframeJs, updated)
                    }
                }
                if (!updated.visitorData.isNullOrBlank() && latestVisitorData.isNullOrBlank()) {
                    latestVisitorData = updated.visitorData
                }
                cachedBootstrap = updated
                updated
            }
        }
    }

    private suspend fun ensureVisitorData(
        config: InnerTubeClientConfig,
        region: String,
        session: VisitorSession,
        awaitWarmup: Boolean
    ): String? {
        val now = System.currentTimeMillis()
        val existing = session.value?.takeIf { now - session.fetchedAt < VISITOR_DATA_TTL_MS }
        if (existing != null) return existing
        if (!awaitWarmup) return latestVisitorData ?: cachedBootstrap.visitorData

        val bootstrap = ensureBootstrap(region)
        if (!bootstrap.visitorData.isNullOrBlank() && config.isWebLike) {
            session.value = bootstrap.visitorData
            session.fetchedAt = System.currentTimeMillis()
            latestVisitorData = bootstrap.visitorData
            return bootstrap.visitorData
        }

        return session.mutex.withLock {
            val recheckNow = System.currentTimeMillis()
            session.value?.takeIf { recheckNow - session.fetchedAt < VISITOR_DATA_TTL_MS }?.let { return@withLock it }
            if (session.attemptedAt > 0L && recheckNow - session.attemptedAt < VISITOR_RETRY_MS) {
                return@withLock latestVisitorData ?: bootstrap.visitorData
            }
            session.attemptedAt = recheckNow
            val generation = session.generation
            withContext(Dispatchers.IO) {
                try {
                    val payload = JSONObject().put(
                        "context",
                        InnerTubeConstants.buildContext(config, bootstrap.visitorData, "en", region)
                    )
                    val guideUrl = buildEndpointUrl("guide", bootstrap.apiKey)
                    val guideReqBuilder = Request.Builder()
                        .url(guideUrl)
                        .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    InnerTubeConstants.buildHeaders(config, bootstrap.visitorData).forEach { (k, v) ->
                        guideReqBuilder.header(k, v)
                    }
                    httpClient.newCall(guideReqBuilder.build()).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val bodyStr = resp.body?.string().orEmpty()
                            if (bodyStr.isNotEmpty() && generation == session.generation) {
                                learnVisitor(session, JSONObject(bodyStr))
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Fallback to latestVisitorData / bootstrap visitorData.
                }
            }
            session.value ?: latestVisitorData ?: bootstrap.visitorData
        }
    }

    private fun buildEndpointUrl(endpoint: String, apiKey: String?): String {
        val cleanEndpoint = endpoint.trimStart('/')
        val base = "${InnerTubeConstants.INNERTUBE_BASE_URL}/$cleanEndpoint"
        if (apiKey.isNullOrBlank()) return base
        val sep = if ('?' in base) '&' else '?'
        return "$base${sep}key=$apiKey&prettyPrint=false"
    }

    suspend fun post(
        endpoint: String,
        body: JSONObject,
        clientConfig: InnerTubeClientConfig = InnerTubeConstants.IOS,
        region: String = "US",
        awaitVisitorBootstrap: Boolean = false
    ): JSONObject = withContext(Dispatchers.IO) {
        val bootstrap = if (awaitVisitorBootstrap || cachedBootstrap.apiKey == null) {
            ensureBootstrap(region)
        } else {
            cachedBootstrap
        }
        val session = sessionFor(clientConfig, region)
        val visitorData = ensureVisitorData(clientConfig, region, session, awaitVisitorBootstrap)
            ?: bootstrap.visitorData
        val embedVideoId = body.optString("videoId").takeIf { it.isNotBlank() }

        val payload = JSONObject(body.toString()).apply {
            put(
                "context",
                InnerTubeConstants.buildContext(
                    config = clientConfig,
                    visitorData = visitorData,
                    hl = "en",
                    gl = region,
                    embedVideoId = embedVideoId
                )
            )
        }

        val cleanEndpoint = endpoint.trimStart('/')
        val url = buildEndpointUrl(cleanEndpoint, bootstrap.apiKey)
        val reqBuilder = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
        InnerTubeConstants.buildHeaders(clientConfig, visitorData).forEach { (k, v) -> reqBuilder.header(k, v) }

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw InnerTubeRequestException(cleanEndpoint, clientConfig.clientName, response.code)
            }
            val raw = response.body?.string() ?: throw IOException("Empty response from InnerTube $cleanEndpoint")
            val json = JSONObject(raw)
            learnVisitor(session, json)
            json
        }
    }

    data class CascadeResult(
        val data: JSONObject,
        val successfulClient: InnerTubeClientConfig
    )

    suspend fun postWithCascade(
        endpoint: String,
        bodyBuilder: suspend (InnerTubeClientConfig) -> JSONObject,
        clientOrder: List<InnerTubeClientConfig> = listOf(
            InnerTubeConstants.ANDROID_VR,
            InnerTubeConstants.MWEB,
            InnerTubeConstants.TVHTML5,
            InnerTubeConstants.IOS,
            InnerTubeConstants.ANDROID,
            InnerTubeConstants.WEB
        ),
        region: String = "US",
        awaitVisitorBootstrap: Boolean = false,
        validator: suspend (JSONObject, InnerTubeClientConfig) -> Boolean
    ): CascadeResult {
        val attempts = mutableListOf<InnerTubeAttemptFailure>()
        for (config in clientOrder) {
            try {
                val data = post(
                    endpoint = endpoint,
                    body = bodyBuilder(config),
                    clientConfig = config,
                    region = region,
                    awaitVisitorBootstrap = awaitVisitorBootstrap
                )
                if (validator(data, config)) {
                    return CascadeResult(data, config)
                }
                val statusObj = data.optJSONObject("playabilityStatus")
                val providerStatus = statusObj?.optString("status")?.takeIf { it.isNotBlank() }
                val reason = statusObj?.optString("reason")?.takeIf { it.isNotBlank() }
                    ?: "No usable stream formats were resolved."
                attempts.add(
                    InnerTubeAttemptFailure(
                        client = config.clientName,
                        playabilityStatus = providerStatus,
                        message = "Client ${config.clientName} returned unplayable data${providerStatus?.let { " ($it)" } ?: ""}: $reason"
                    )
                )
            } catch (e: InnerTubeRequestException) {
                attempts.add(
                    InnerTubeAttemptFailure(
                        client = config.clientName,
                        message = e.message ?: "Client ${config.clientName} request failed.",
                        httpStatus = e.httpStatus
                    )
                )
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                attempts.add(
                    InnerTubeAttemptFailure(
                        client = config.clientName,
                        message = e.message ?: "Client ${config.clientName} request failed."
                    )
                )
            }
        }
        throw InnerTubeCascadeException(endpoint, attempts)
    }
}
