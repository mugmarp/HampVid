package com.hamp.vid.data.innertube

import kotlinx.coroutines.CancellationException

/**
 * Tries the primary PoToken generator (headless Chromium WebView BotGuard) first, then the
 * secondary generator (in-process Rhino VM), and optionally a third integrity-token generator.
 * A persisted [TokenMintBreaker] prevents hammering a blocked mint path across relaunches.
 */
class HybridPoTokenProvider(
    private val primary: PoTokenProvider,
    private val fallback: PoTokenProvider,
    private val third: PoTokenProvider? = null,
    private val breaker: TokenMintBreaker? = null,
) : PoTokenProvider {

    @Volatile
    private var lastCombinedError: String? = null

    override suspend fun getTokens(
        visitorData: String?,
        videoId: String?,
        apiKey: String?,
        region: String
    ): PoTokenBundle? {
        val now = System.currentTimeMillis()
        if (breaker != null && !breaker.canMint(now)) {
            lastCombinedError = "breaker: mint cooldown until ${breaker.blockedUntilMs}"
            return null
        }
        val providers = listOfNotNull(primary, fallback, third)
        val errors = mutableListOf<String>()
        for ((index, provider) in providers.withIndex()) {
            val bundle = runCatching {
                provider.getTokens(visitorData, videoId, apiKey, region)
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            if (bundle != null &&
                (!bundle.playerPoToken.isNullOrBlank() || !bundle.streamingPoToken.isNullOrBlank())
            ) {
                lastCombinedError = null
                breaker?.recordSuccess()
                return bundle
            }
            val label = when (index) {
                0 -> "webview"
                1 -> "rhino"
                else -> "integrity"
            }
            provider.lastErrorMessage()?.takeIf { it.isNotBlank() }?.let { errors += "$label: $it" }
        }
        lastCombinedError = errors.joinToString(" | ").ifBlank { null }.also {
            if (it != null) breaker?.recordFailure(System.currentTimeMillis())
        }
        return null
    }

    override fun lastErrorMessage(): String? = lastCombinedError

    override fun invalidateSession() {
        lastCombinedError = null
        primary.invalidateSession()
        fallback.invalidateSession()
        third?.invalidateSession()
    }

    override fun updatePlayerIdHint(playerId: String?) {
        primary.updatePlayerIdHint(playerId)
        fallback.updatePlayerIdHint(playerId)
        third?.updatePlayerIdHint(playerId)
    }
}
