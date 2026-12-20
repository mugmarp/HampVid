package com.hamp.vid.data.innertube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.Locale
import java.util.concurrent.TimeUnit

object SearchSuggestionsClient {
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(2500L, TimeUnit.MILLISECONDS)
            .readTimeout(2500L, TimeUnit.MILLISECONDS)
            .callTimeout(3000L, TimeUnit.MILLISECONDS)
            .build()
    }

    suspend fun fetchSuggestions(
        query: String,
        languageTag: String = Locale.getDefault().language.ifBlank { "en" },
        limit: Int = 8
    ): List<String> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()
        val url = "https://suggestqueries-clients6.youtube.com/complete/search".toHttpUrl()
            .newBuilder()
            .addQueryParameter("client", "youtube")
            .addQueryParameter("ds", "yt")
            .addQueryParameter("hl", languageTag.ifBlank { "en" })
            .addQueryParameter("q", trimmed)
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json, text/javascript;q=0.9, */*;q=0.8")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36")
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext emptyList()
            val body = response.body?.string().orEmpty()
            parseSuggestionsPayload(body, trimmed, limit)
        }
    }

    internal fun parseSuggestionsPayload(
        rawBody: String,
        query: String,
        limit: Int = 8
    ): List<String> {
        val trimmedBody = rawBody.trim()
        if (trimmedBody.isEmpty()) return emptyList()
        val jsonArrayText = when {
            trimmedBody.startsWith("[") -> trimmedBody
            else -> {
                val start = trimmedBody.indexOf('(')
                val end = trimmedBody.lastIndexOf(')')
                if (start in 0 until end) trimmedBody.substring(start + 1, end).trim() else return emptyList()
            }
        }
        return runCatching {
            val root = JSONArray(jsonArrayText)
            val entries = root.optJSONArray(1) ?: return@runCatching emptyList()
            val results = mutableListOf<String>()
            val seenLower = HashSet<String>()
            val queryLower = query.trim().lowercase(Locale.getDefault())
            for (i in 0 until entries.length()) {
                val item = entries.opt(i)
                val text = when (item) {
                    is JSONArray -> item.optString(0)
                    is String -> item
                    else -> ""
                }.trim()
                val textLower = text.lowercase(Locale.getDefault())
                if (text.isNotEmpty() && textLower != queryLower && seenLower.add(textLower)) {
                    results.add(text)
                }
                if (results.size >= limit) break
            }
            results
        }.getOrDefault(emptyList())
    }
}
