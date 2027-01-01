package com.hamp.vid.data.innertube

import android.content.Context

/** Private persistence for extractor failover state (no account or cookie data). */
class ResiliencePreferences(context: Context) {
    private val prefs = context.getSharedPreferences("hampvid_extractor_resilience", Context.MODE_PRIVATE)

    fun loadTokenBreaker(): String? = prefs.getString(KEY_BREAKER, null)
    fun saveTokenBreaker(value: String) { prefs.edit().putString(KEY_BREAKER, value).apply() }

    fun loadClientCache(): String? = prefs.getString(KEY_CLIENTS, null)
    fun saveClientCache(value: String) { prefs.edit().putString(KEY_CLIENTS, value).apply() }

    private companion object {
        const val KEY_BREAKER = "token_breaker"
        const val KEY_CLIENTS = "client_cache"
    }
}
