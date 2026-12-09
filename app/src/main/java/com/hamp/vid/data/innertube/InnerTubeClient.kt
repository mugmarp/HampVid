package com.hamp.vid.data.innertube

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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
) : IOException(attempts.lastOrNull()?.message ?: "All YouTube $endpoint requests failed.")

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
        @Volatile var pending: Boolean = false
    )

    private val visitorSessions = ConcurrentHashMap<String, VisitorSession>()
    private val warmupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        private const val VISITOR_DATA_TTL_MS = 6L * 60L * 60L * 1000L
        private const val VISITOR_RETRY_MS = 30_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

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
        }
    }

    private fun warmVisitorData(config: InnerTubeClientConfig, region: String, session: VisitorSession) {
        val now = System.currentTimeMillis()
        if (session.pending || (session.value != null && now - session.fetchedAt < VISITOR_DATA_TTL_MS) ||
            (session.attemptedAt > 0L && now - session.attemptedAt < VISITOR_RETRY_MS)
        ) {
            return
        }
        session.pending = true
        session.attemptedAt = now
        val generation = session.generation
        warmupScope.launch {
            try {
                val payload = JSONObject().put("context", InnerTubeConstants.buildContext(config, null, "en", region))
                val reqBuilder = Request.Builder()
                    .url("${InnerTubeConstants.INNERTUBE_BASE_URL}/guide")
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                InnerTubeConstants.buildHeaders(config).forEach { (k, v) -> reqBuilder.header(k, v) }
                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val bodyStr = resp.body?.string().orEmpty()
                        if (bodyStr.isNotEmpty() && generation == session.generation) {
                            learnVisitor(session, JSONObject(bodyStr))
                        }
                    }
                }
            } catch (_: Exception) {
                // Warmup is optional.
            } finally {
                session.pending = false
            }
        }
    }

    suspend fun post(
        endpoint: String,
        body: JSONObject,
        clientConfig: InnerTubeClientConfig = InnerTubeConstants.IOS,
        region: String = "US"
    ): JSONObject = withContext(Dispatchers.IO) {
        val session = sessionFor(clientConfig, region)
        warmVisitorData(clientConfig, region, session)
        val visitorData = if (System.currentTimeMillis() - session.fetchedAt < VISITOR_DATA_TTL_MS) session.value else null

        val payload = JSONObject(body.toString()).apply {
            put("context", InnerTubeConstants.buildContext(clientConfig, visitorData, "en", region))
        }

        val cleanEndpoint = endpoint.trimStart('/')
        val reqBuilder = Request.Builder()
            .url("${InnerTubeConstants.INNERTUBE_BASE_URL}/$cleanEndpoint")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
        InnerTubeConstants.buildHeaders(clientConfig).forEach { (k, v) -> reqBuilder.header(k, v) }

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
        bodyBuilder: (InnerTubeClientConfig) -> JSONObject,
        clientOrder: List<InnerTubeClientConfig> = listOf(
            InnerTubeConstants.IOS,
            InnerTubeConstants.ANDROID,
            InnerTubeConstants.TV_EMBEDDED,
            InnerTubeConstants.WEB
        ),
        region: String = "US",
        validator: suspend (JSONObject, InnerTubeClientConfig) -> Boolean
    ): CascadeResult {
        val attempts = mutableListOf<InnerTubeAttemptFailure>()
        for (config in clientOrder) {
            try {
                val data = post(endpoint, bodyBuilder(config), config, region)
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
