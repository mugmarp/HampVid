package com.hamp.vid.data.innertube

data class PoTokenBundle(
    val playerPoToken: String?,
    val streamingPoToken: String?,
    val visitorData: String?,
    val source: String = "botguard"
)

interface PoTokenProvider {
    suspend fun getTokens(
        visitorData: String?,
        videoId: String?,
        apiKey: String?,
        region: String
    ): PoTokenBundle?

    fun lastErrorMessage(): String? = null

    fun invalidateSession() {}

    fun updatePlayerIdHint(playerId: String?) {}
}
