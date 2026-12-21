package com.hamp.vid.data

import com.hamp.vid.domain.SponsorBlockLogic
import com.hamp.vid.domain.SponsorCategory
import com.hamp.vid.domain.SponsorSegment
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import java.io.IOException
import java.util.LinkedHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

interface SponsorBlockApi {
    suspend fun fetchSegments(
        videoId: String,
        categories: Set<SponsorCategory>
    ): List<SponsorSegment>
}

class SponsorBlockClient(
    private val httpClient: OkHttpClient = defaultHttpClient
) : SponsorBlockApi {

    private data class CacheEntry(
        val expiresAtMs: Long,
        val fetchedCategories: Set<SponsorCategory>,
        val segments: List<SponsorSegment>
    )

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, CacheEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    override suspend fun fetchSegments(
        videoId: String,
        categories: Set<SponsorCategory>
    ): List<SponsorSegment> {
        val cleanId = videoId.trim()
        if (!VIDEO_ID_REGEX.matches(cleanId) || categories.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        synchronized(cacheLock) {
            cache[cleanId]?.takeIf {
                it.expiresAtMs > now && it.fetchedCategories.containsAll(categories)
            }?.let { cached ->
                return cached.segments.filter { it.category in categories }
            }
        }

        val prefix = SponsorBlockLogic.hashPrefix(cleanId)
        val categoriesJson = JSONArray().apply {
            SponsorCategory.entries.filter { it in categories }.forEach { put(it.key) }
        }.toString()

        val url = "https://sponsor.ajay.app/api/skipSegments/$prefix".toHttpUrl()
            .newBuilder()
            .addQueryParameter("categories", categoriesJson)
            .addQueryParameter("actionType", "skip")
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "HampVid-Android/1.0")
            .build()

        val call = httpClient.newCall(request)
        val result: Pair<Boolean, List<SponsorSegment>> = suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        if (res.code == 404) {
                            if (cont.isActive) cont.resume(true to emptyList())
                            return
                        }
                        if (!res.isSuccessful) {
                            // Do not cache transient 429 / 5xx responses as empty.
                            if (cont.isActive) cont.resume(false to emptyList())
                            return
                        }
                        val body = res.body?.string().orEmpty()
                        val parsed = parseHashPrefixResponse(body, cleanId, categories)
                        if (cont.isActive) cont.resume(true to parsed)
                    }
                }
            })
        }

        val (cacheable, segments) = result
        if (cacheable) {
            synchronized(cacheLock) {
                cache[cleanId] = CacheEntry(
                    expiresAtMs = System.currentTimeMillis() + CACHE_TTL_MS,
                    fetchedCategories = categories.toSet(),
                    segments = segments
                )
            }
        }
        return segments
    }

    companion object {
        private const val CACHE_TTL_MS = 10 * 60_000L
        private const val MAX_CACHE_ENTRIES = 40
        private val VIDEO_ID_REGEX = Regex("^[\\w-]{6,20}$")

        private val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(3000L, TimeUnit.MILLISECONDS)
                .readTimeout(3000L, TimeUnit.MILLISECONDS)
                .callTimeout(4500L, TimeUnit.MILLISECONDS)
                .build()
        }

        val shared: SponsorBlockClient by lazy { SponsorBlockClient() }

        /**
         * Parses a SponsorBlock `/api/skipSegments/{hashPrefix}` JSON array and filters
         * strictly on-device for [targetVideoId] so the raw video ID never leaves the client.
         */
        internal fun parseHashPrefixResponse(
            rawBody: String,
            targetVideoId: String,
            allowedCategories: Set<SponsorCategory>
        ): List<SponsorSegment> {
            val trimmed = rawBody.trim()
            if (!trimmed.startsWith("[")) return emptyList()
            val cleanTarget = targetVideoId.trim()
            if (cleanTarget.isEmpty() || allowedCategories.isEmpty()) return emptyList()

            return runCatching {
                val root = JSONArray(trimmed)
                val matched = mutableListOf<SponsorSegment>()
                for (i in 0 until root.length()) {
                    val videoEntry = root.optJSONObject(i) ?: continue
                    if (videoEntry.optString("videoID") != cleanTarget) continue
                    val segmentsJson = videoEntry.optJSONArray("segments") ?: continue
                    for (j in 0 until segmentsJson.length()) {
                        val seg = segmentsJson.optJSONObject(j) ?: continue
                        val actionType = seg.optString("actionType", "skip")
                        if (!actionType.equals("skip", ignoreCase = true)) continue
                        val uuid = seg.optString("UUID").trim()
                        if (uuid.isEmpty()) continue
                        val category = SponsorCategory.fromKey(seg.optString("category")) ?: continue
                        if (category !in allowedCategories) continue
                        val times = seg.optJSONArray("segment") ?: continue
                        if (times.length() < 2) continue
                        val startSec = times.optDouble(0, Double.NaN)
                        val endSec = times.optDouble(1, Double.NaN)
                        if (!startSec.isFinite() || !endSec.isFinite()) continue
                        if (startSec < 0.0 || endSec <= startSec) continue
                        val startMs = (startSec * 1000.0).toLong()
                        val endMs = (endSec * 1000.0).toLong()
                        if (endMs - startMs < 500L) continue
                        val videoDurSec = seg.optDouble("videoDuration", 0.0)
                        val videoDurMs = if (videoDurSec.isFinite() && videoDurSec > 0.0) {
                            (videoDurSec * 1000.0).toLong()
                        } else 0L
                        matched.add(
                            SponsorSegment(
                                uuid = uuid,
                                category = category,
                                startMs = startMs,
                                endMs = endMs,
                                videoDurationMs = videoDurMs
                            )
                        )
                    }
                }
                matched
                    .distinctBy { it.uuid }
                    .sortedBy { it.startMs }
            }.getOrDefault(emptyList())
        }
    }
}
