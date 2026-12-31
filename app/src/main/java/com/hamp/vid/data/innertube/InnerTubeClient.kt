package com.hamp.vid.data.innertube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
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
                    .removePrefix("($tag):")
                    .removePrefix("($tag)")
                    .trim()
                "${attempt.client} [$tag]${if (detail.isNotEmpty() && detail != "No usable stream formats were resolved.") ": $detail" else ""}"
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
        .dispatcher(
            Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 12
            }
        )
        .connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
) {
    val streamingHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
    private data class VisitorSession(
        @Volatile var value: String? = null,
        @Volatile var fetchedAt: Long = 0L,
        @Volatile var attemptedAt: Long = 0L,
        @Volatile var generation: Int = 0,
        val mutex: Mutex = Mutex()
    )

    private val visitorSessions = ConcurrentHashMap<String, VisitorSession>()
    private val baseBootstrapMutex = Mutex()
    private val playerIdMutex = Mutex()

    @Volatile
    private var latestVisitorData: String? = null

    @Volatile
    private var latestWebVisitorData: String? = null

    @Volatile
    private var cachedBootstrap: InnerTubeBootstrap = InnerTubeBootstrap()

    @Volatile
    private var bootstrapAttemptedAt: Long = 0L

    @Volatile
    private var playerIdAttemptedAt: Long = 0L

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

    @androidx.annotation.VisibleForTesting
    internal fun markBootstrapExpiredForTest() {
        cachedBootstrap = cachedBootstrap.copy(fetchedAt = 1L)
        bootstrapAttemptedAt = 0L
        playerIdAttemptedAt = 0L
    }

    fun currentWebVisitorData(): String? = latestWebVisitorData ?: cachedBootstrap.visitorData

    suspend fun invalidateWebSession(region: String = InnerTubeConstants.defaultRegion()) {
        latestWebVisitorData = null
        val key = "WEB_FAMILY:${region.uppercase()}"
        visitorSessions[key]?.let { session ->
            session.mutex.withLock {
                session.value = null
                session.fetchedAt = 0L
                session.attemptedAt = 0L
                session.generation++
            }
        }
        baseBootstrapMutex.withLock {
            cachedBootstrap = cachedBootstrap.copy(visitorData = null, fetchedAt = 0L)
            bootstrapAttemptedAt = 0L
        }
    }

    private fun sessionFor(config: InnerTubeClientConfig, region: String): VisitorSession {
        val key = if (config.isWebLike) {
            "WEB_FAMILY:${region.uppercase()}"
        } else {
            "${config.clientName}:${config.clientVersion}:${region.uppercase()}"
        }
        return visitorSessions.getOrPut(key) { VisitorSession() }
    }

    private fun learnVisitor(config: InnerTubeClientConfig, session: VisitorSession, response: JSONObject) {
        val value = response.optJSONObject("responseContext")?.optString("visitorData")?.takeIf { it.isNotBlank() }
        if (value != null) {
            session.value = value
            session.fetchedAt = System.currentTimeMillis()
            session.generation++
            if (config.isWebLike) {
                latestWebVisitorData = value
            } else {
                latestVisitorData = value
            }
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
        val rawSts = STS_REGEX.find(text)?.groupValues?.get(1)
        val sts = rawSts?.let { if (it.length == 8) it.take(5) else it }?.toIntOrNull() ?: base.sts
        return InnerTubeBootstrap(
            apiKey = apiKey,
            visitorData = visitor,
            playerId = playerId,
            sts = sts,
            fetchedAt = System.currentTimeMillis()
        )
    }

    private fun fetchWebText(
        url: String,
        userAgent: String = InnerTubeConstants.WATCH_WEB_USER_AGENT,
        language: String = InnerTubeConstants.defaultLanguage(),
        region: String = InnerTubeConstants.defaultRegion()
    ): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept-Language", InnerTubeConstants.buildAcceptLanguage(language, region))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        }.getOrNull()
    }

    private suspend fun ensureBaseBootstrap(
        region: String,
        language: String
    ): InnerTubeBootstrap = baseBootstrapMutex.withLock {
        val now = System.currentTimeMillis()
        val latest = cachedBootstrap
        val baseValid = now - latest.fetchedAt < VISITOR_DATA_TTL_MS &&
            !latest.apiKey.isNullOrBlank() &&
            !latest.visitorData.isNullOrBlank()
        if (baseValid) {
            return@withLock latest
        }
        if (bootstrapAttemptedAt > 0L && now - bootstrapAttemptedAt < VISITOR_RETRY_MS) {
            return@withLock latest
        }
        bootstrapAttemptedAt = now
        withContext(Dispatchers.IO) {
            var updated = latest
            var swSucceeded = false
            fetchWebText(
                "https://www.youtube.com/sw.js_data",
                language = language,
                region = region
            )?.let { sw ->
                val parsed = parseBootstrapFromText(sw, updated)
                updated = parsed
                swSucceeded = !parsed.apiKey.isNullOrBlank() && !parsed.visitorData.isNullOrBlank()
            }
            if (!swSucceeded) {
                fetchWebText(
                    "https://www.youtube.com/?hl=${language.lowercase()}&gl=${region.uppercase()}",
                    language = language,
                    region = region
                )?.let { html ->
                    updated = parseBootstrapFromText(html, updated)
                }
            }
            val currentSnap = cachedBootstrap
            val merged = updated.copy(
                playerId = updated.playerId ?: currentSnap.playerId,
                sts = updated.sts ?: currentSnap.sts
            )
            if (!merged.visitorData.isNullOrBlank() &&
                (latestWebVisitorData.isNullOrBlank() || now - latest.fetchedAt >= VISITOR_DATA_TTL_MS)
            ) {
                latestWebVisitorData = merged.visitorData
            }
            cachedBootstrap = merged
            merged
        }
    }

    private suspend fun ensurePlayerIdBootstrap(
        region: String,
        language: String
    ): String? = playerIdMutex.withLock {
        val now = System.currentTimeMillis()
        val current = cachedBootstrap
        current.playerId?.takeIf { it.isNotBlank() }?.let { return@withLock it }
        if (playerIdAttemptedAt > 0L && now - playerIdAttemptedAt < VISITOR_RETRY_MS) {
            return@withLock current.playerId
        }
        playerIdAttemptedAt = now
        withContext(Dispatchers.IO) {
            val iframeJs = fetchWebText(
                "https://www.youtube.com/iframe_api",
                language = language,
                region = region
            ) ?: return@withContext cachedBootstrap.playerId
            val currentSnap = cachedBootstrap
            val parsed = parseBootstrapFromText(iframeJs, currentSnap)
            val merged = currentSnap.copy(
                playerId = parsed.playerId ?: currentSnap.playerId,
                sts = parsed.sts ?: currentSnap.sts,
                apiKey = currentSnap.apiKey ?: parsed.apiKey,
                visitorData = currentSnap.visitorData ?: parsed.visitorData
            )
            cachedBootstrap = merged
            merged.playerId
        }
    }

    suspend fun ensureBootstrap(
        region: String = InnerTubeConstants.defaultRegion(),
        language: String = InnerTubeConstants.defaultLanguage(),
        includePlayerId: Boolean = true
    ): InnerTubeBootstrap {
        val now = System.currentTimeMillis()
        val current = cachedBootstrap
        val hasBase = now - current.fetchedAt < VISITOR_DATA_TTL_MS &&
            !current.apiKey.isNullOrBlank() &&
            !current.visitorData.isNullOrBlank()
        if (hasBase && (!includePlayerId || !current.playerId.isNullOrBlank())) {
            return current
        }
        if (!includePlayerId) {
            return ensureBaseBootstrap(region, language)
        }
        if (hasBase) {
            ensurePlayerIdBootstrap(region, language)
            return cachedBootstrap
        }
        return coroutineScope {
            val baseDeferred = async { ensureBaseBootstrap(region, language) }
            val pidDeferred = async { ensurePlayerIdBootstrap(region, language) }
            val base = baseDeferred.await()
            val pid = pidDeferred.await()
            val snap = cachedBootstrap
            if (!snap.apiKey.isNullOrBlank() && (!pid.isNullOrBlank() || !snap.playerId.isNullOrBlank())) {
                snap
            } else {
                base.copy(playerId = base.playerId ?: pid)
            }
        }
    }

    private suspend fun ensureVisitorData(
        config: InnerTubeClientConfig,
        region: String,
        language: String,
        session: VisitorSession,
        awaitWarmup: Boolean
    ): String? {
        val now = System.currentTimeMillis()
        val existing = session.value?.takeIf { now - session.fetchedAt < VISITOR_DATA_TTL_MS }
        if (existing != null) return existing
        if (!awaitWarmup) {
            return if (config.isWebLike) {
                latestWebVisitorData ?: cachedBootstrap.visitorData
            } else {
                latestVisitorData ?: cachedBootstrap.visitorData
            }
        }

        val bootstrap = ensureBootstrap(region, language, includePlayerId = false)
        if (config.isWebLike) {
            val webSeed = latestWebVisitorData ?: bootstrap.visitorData
            if (!webSeed.isNullOrBlank()) {
                session.value = webSeed
                session.fetchedAt = System.currentTimeMillis()
                if (latestWebVisitorData.isNullOrBlank()) {
                    latestWebVisitorData = webSeed
                }
                return webSeed
            }
        } else {
            val fastSeed = latestVisitorData ?: bootstrap.visitorData
            if (!fastSeed.isNullOrBlank()) {
                return fastSeed
            }
        }

        return session.mutex.withLock {
            val recheckNow = System.currentTimeMillis()
            session.value?.takeIf { recheckNow - session.fetchedAt < VISITOR_DATA_TTL_MS }?.let { return@withLock it }
            if (session.attemptedAt > 0L && recheckNow - session.attemptedAt < VISITOR_RETRY_MS) {
                return@withLock if (config.isWebLike) {
                    latestWebVisitorData ?: bootstrap.visitorData
                } else {
                    latestVisitorData ?: bootstrap.visitorData
                }
            }
            session.attemptedAt = recheckNow
            val generation = session.generation
            withContext(Dispatchers.IO) {
                try {
                    val seedVisitor = if (config.isWebLike) latestWebVisitorData ?: bootstrap.visitorData else null
                    val payload = JSONObject().put(
                        "context",
                        InnerTubeConstants.buildContext(config, seedVisitor, language, region)
                    )
                    val guideUrl = buildEndpointUrl("guide", bootstrap.apiKey)
                    val guideReqBuilder = Request.Builder()
                        .url(guideUrl)
                        .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    InnerTubeConstants.buildHeaders(config, seedVisitor, language, region).forEach { (k, v) ->
                        guideReqBuilder.header(k, v)
                    }
                    httpClient.newCall(guideReqBuilder.build()).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val bodyStr = resp.body?.string().orEmpty()
                            if (bodyStr.isNotEmpty() && generation == session.generation) {
                                learnVisitor(config, session, JSONObject(bodyStr))
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    // Fallback to latestVisitorData / bootstrap visitorData.
                }
            }
            session.value ?: if (config.isWebLike) {
                latestWebVisitorData ?: bootstrap.visitorData
            } else {
                latestVisitorData ?: bootstrap.visitorData
            }
        }
    }

    suspend fun resolveAttemptVisitorData(
        config: InnerTubeClientConfig,
        region: String = InnerTubeConstants.defaultRegion(),
        language: String = InnerTubeConstants.defaultLanguage(),
        awaitVisitorBootstrap: Boolean = true
    ): String? {
        val bootstrap = if (awaitVisitorBootstrap || cachedBootstrap.apiKey == null) {
            ensureBootstrap(region, language, includePlayerId = false)
        } else {
            cachedBootstrap
        }
        val session = sessionFor(config, region)
        return ensureVisitorData(config, region, language, session, awaitVisitorBootstrap)
            ?: if (config.isWebLike) latestWebVisitorData ?: bootstrap.visitorData else bootstrap.visitorData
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
        region: String = InnerTubeConstants.defaultRegion(),
        awaitVisitorBootstrap: Boolean = false,
        language: String = InnerTubeConstants.defaultLanguage(),
        visitorDataOverride: String? = null
    ): JSONObject = withContext(Dispatchers.IO) {
        val bootstrap = if (awaitVisitorBootstrap || cachedBootstrap.apiKey == null) {
            ensureBootstrap(region, language, includePlayerId = false)
        } else {
            cachedBootstrap
        }
        val session = sessionFor(clientConfig, region)
        val visitorData = visitorDataOverride?.takeIf { it.isNotBlank() }
            ?: ensureVisitorData(clientConfig, region, language, session, awaitVisitorBootstrap)
            ?: if (clientConfig.isWebLike) latestWebVisitorData ?: bootstrap.visitorData else bootstrap.visitorData
        val embedVideoId = body.optString("videoId").takeIf { it.isNotBlank() }

        val payload = JSONObject(body.toString()).apply {
            put(
                "context",
                InnerTubeConstants.buildContext(
                    config = clientConfig,
                    visitorData = visitorData,
                    hl = language,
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
        InnerTubeConstants.buildHeaders(clientConfig, visitorData, language, region)
            .forEach { (k, v) -> reqBuilder.header(k, v) }

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw InnerTubeRequestException(cleanEndpoint, clientConfig.diagnosticName, response.code)
            }
            val raw = response.body?.string() ?: throw IOException("Empty response from InnerTube $cleanEndpoint")
            val json = JSONObject(raw)
            val playabilityStatus = json.optJSONObject("playabilityStatus")?.optString("status")
            if (playabilityStatus != "LOGIN_REQUIRED" && playabilityStatus != "AGE_CHECK_REQUIRED") {
                learnVisitor(clientConfig, session, json)
            }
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
        clientOrder: List<InnerTubeClientConfig> = PlayerExtractor.defaultPlayerClientOrder,
        region: String = InnerTubeConstants.defaultRegion(),
        awaitVisitorBootstrap: Boolean = false,
        language: String = InnerTubeConstants.defaultLanguage(),
        validator: suspend (JSONObject, InnerTubeClientConfig) -> Boolean
    ): CascadeResult = postWithVisitorCascade(
        endpoint = endpoint,
        bodyBuilder = { config, _ -> bodyBuilder(config) },
        clientOrder = clientOrder,
        region = region,
        awaitVisitorBootstrap = awaitVisitorBootstrap,
        language = language,
        validator = { data, config, _ -> validator(data, config) }
    )

    suspend fun postWithVisitorCascade(
        endpoint: String,
        bodyBuilder: suspend (InnerTubeClientConfig, String?) -> JSONObject,
        clientOrder: List<InnerTubeClientConfig> = PlayerExtractor.defaultPlayerClientOrder,
        region: String = InnerTubeConstants.defaultRegion(),
        awaitVisitorBootstrap: Boolean = false,
        language: String = InnerTubeConstants.defaultLanguage(),
        awaitVisitorForClient: (InnerTubeClientConfig) -> Boolean = { awaitVisitorBootstrap },
        onWebSessionInvalidated: suspend () -> Unit = {},
        validator: suspend (JSONObject, InnerTubeClientConfig, String?) -> Boolean
    ): CascadeResult {
        val attempts = mutableListOf<InnerTubeAttemptFailure>()
        var refreshedWebSessionOnLoginRequired = false
        for (config in clientOrder) {
            try {
                val awaitClientVisitor = awaitVisitorForClient(config)
                val attemptVisitor = resolveAttemptVisitorData(
                    config = config,
                    region = region,
                    language = language,
                    awaitVisitorBootstrap = awaitClientVisitor
                )
                val data = post(
                    endpoint = endpoint,
                    body = bodyBuilder(config, attemptVisitor),
                    clientConfig = config,
                    region = region,
                    awaitVisitorBootstrap = awaitClientVisitor,
                    language = language,
                    visitorDataOverride = attemptVisitor
                )
                if (validator(data, config, attemptVisitor)) {
                    return CascadeResult(data, config)
                }
                val statusObj = data.optJSONObject("playabilityStatus")
                val providerStatus = statusObj?.optString("status")?.takeIf { it.isNotBlank() }
                val reason = statusObj?.optString("reason")?.takeIf { it.isNotBlank() }
                    ?: "No usable stream formats were resolved."
                attempts.add(
                    InnerTubeAttemptFailure(
                        client = config.diagnosticName,
                        playabilityStatus = providerStatus,
                        message = "Client ${config.diagnosticName} returned unplayable data${providerStatus?.let { " ($it)" } ?: ""}: $reason"
                    )
                )
                if (config.isWebLike && providerStatus == "LOGIN_REQUIRED" && !refreshedWebSessionOnLoginRequired) {
                    refreshedWebSessionOnLoginRequired = true
                    invalidateWebSession(region)
                    onWebSessionInvalidated()
                }
            } catch (e: InnerTubeRequestException) {
                attempts.add(
                    InnerTubeAttemptFailure(
                        client = config.diagnosticName,
                        message = e.message ?: "Client ${config.diagnosticName} request failed.",
                        httpStatus = e.httpStatus
                    )
                )
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                attempts.add(
                    InnerTubeAttemptFailure(
                        client = config.diagnosticName,
                        message = e.message ?: "Client ${config.diagnosticName} request failed."
                    )
                )
            }
        }
        throw InnerTubeCascadeException(endpoint, attempts)
    }
}
