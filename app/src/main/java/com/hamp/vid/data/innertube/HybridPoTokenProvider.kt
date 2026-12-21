package com.hamp.vid.data.innertube

import kotlinx.coroutines.CancellationException

/**
 * Tries the primary PoToken generator (headless Chromium WebView BotGuard) first and falls back
 * to the secondary generator (in-process Rhino VM) if the primary fails or returns no tokens.
 */
class HybridPoTokenProvider(
    private val primary: PoTokenProvider,
    private val fallback: PoTokenProvider
) : PoTokenProvider {

    @Volatile
    private var lastCombinedError: String? = null

    override suspend fun getTokens(
        visitorData: String?,
        videoId: String?,
        apiKey: String?,
        region: String
    ): PoTokenBundle? {
        val primaryBundle = runCatching {
            primary.getTokens(visitorData, videoId, apiKey, region)
        }.onFailure { if (it is CancellationException) throw it }
            .getOrNull()
        if (primaryBundle != null &&
            (!primaryBundle.playerPoToken.isNullOrBlank() || !primaryBundle.streamingPoToken.isNullOrBlank())
        ) {
            lastCombinedError = null
            return primaryBundle
        }

        val fallbackBundle = runCatching {
            fallback.getTokens(visitorData, videoId, apiKey, region)
        }.onFailure { if (it is CancellationException) throw it }
            .getOrNull()
        if (fallbackBundle != null &&
            (!fallbackBundle.playerPoToken.isNullOrBlank() || !fallbackBundle.streamingPoToken.isNullOrBlank())
        ) {
            lastCombinedError = null
            return fallbackBundle
        }

        val primaryErr = primary.lastErrorMessage()?.takeIf { it.isNotBlank() }
        val fallbackErr = fallback.lastErrorMessage()?.takeIf { it.isNotBlank() }
        lastCombinedError = listOfNotNull(
            primaryErr?.let { "webview: $it" },
            fallbackErr?.let { "rhino: $it" }
        ).joinToString(" | ").ifBlank { null }
        return null
    }

    override fun lastErrorMessage(): String? = lastCombinedError

    override fun invalidateSession() {
        lastCombinedError = null
        primary.invalidateSession()
        fallback.invalidateSession()
    }

    override fun updatePlayerIdHint(playerId: String?) {
        primary.updatePlayerIdHint(playerId)
        fallback.updatePlayerIdHint(playerId)
    }
}
