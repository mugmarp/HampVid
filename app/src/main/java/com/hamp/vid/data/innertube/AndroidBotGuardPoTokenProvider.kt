package com.hamp.vid.data.innertube

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

/**
 * Generates BotGuard / WebPO Proof-of-Origin tokens using an in-process Mozilla Rhino VM
 * with zero WebView / Chromium renderer dependency.
 */
class AndroidBotGuardPoTokenProvider(
    @Suppress("UNUSED_PARAMETER") context: Context? = null,
    private val httpClient: OkHttpClient
) : PoTokenProvider {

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

    private class WarmBotGuardSession(
        val visitorData: String?,
        val expiresAtMs: Long,
        val runtime: BotGuardRhinoRuntime.RhinoRuntime,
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
        private const val FAILURE_COOLDOWN_MS = 15_000L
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
                    BotGuardRhinoRuntime.mintBoundToken(existing.runtime, videoId)
                        ?: existing.streamingPoToken
                        ?: existing.fallbackToken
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
                    BotGuardRhinoRuntime.mintBoundToken(created.runtime, videoId)
                        ?: created.streamingPoToken
                        ?: created.fallbackToken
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

        val runtime = BotGuardRhinoRuntime.createRuntime(interpreterJs, language, region)
        val (bgResponse, signalReady) = BotGuardRhinoRuntime.runSnapshot(runtime, challenge)
        val waaKey = resolveWaaApiKey(apiKey)
        val integrity = BotGuardProtocol.requestIntegrityToken(
            httpClient = httpClient,
            botguardResponse = bgResponse,
            waaApiKey = waaKey
        )

        var streamingPoToken: String? = integrity.fallbackToken
        var minterReady = false
        if (signalReady && !integrity.integrityToken.isNullOrBlank()) {
            minterReady = BotGuardRhinoRuntime.initializeMinter(runtime, integrity.integrityToken)
            if (minterReady && !visitorData.isNullOrBlank()) {
                BotGuardRhinoRuntime.mintBoundToken(runtime, visitorData)?.let { minted ->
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

    private suspend fun resolveWaaApiKey(fallbackApiKey: String? = null): String? {
        cachedWaaApiKey?.let { return it }
        val discovered = CipherDecipherer.extractWaaApiKey(httpClient, playerIdHint)
        val resolved = discovered ?: fallbackApiKey?.takeIf { it.isNotBlank() }
        if (!resolved.isNullOrBlank()) {
            cachedWaaApiKey = resolved
        }
        return resolved
    }
}
