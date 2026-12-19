package com.hamp.vid.data.cache

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.PlaybackSource
import java.io.File

@OptIn(UnstableApi::class)
object MediaPlaybackCache {
    private const val CACHE_DIR_NAME = "media_playback_cache"
    private const val MAX_CACHE_BYTES = 150L * 1024L * 1024L
    private const val CACHE_FRAGMENT_BYTES = 2L * 1024L * 1024L

    private val lock = Any()
    private val bandwidthLock = Any()

    @Volatile
    private var simpleCache: SimpleCache? = null

    @Volatile
    private var sharedBandwidthMeter: DefaultBandwidthMeter? = null

    fun getBandwidthMeter(
        context: Context,
        initialBitrateEstimateBps: Long
    ): DefaultBandwidthMeter {
        sharedBandwidthMeter?.let { return it }
        return synchronized(bandwidthLock) {
            sharedBandwidthMeter ?: DefaultBandwidthMeter.Builder(context.applicationContext)
                .setInitialBitrateEstimate(initialBitrateEstimateBps.coerceAtLeast(100_000L))
                .setResetOnNetworkTypeChange(true)
                .build()
                .also { created ->
                    sharedBandwidthMeter = created
                }
        }
    }

    fun getCache(context: Context): SimpleCache? {
        simpleCache?.let { return it }
        return synchronized(lock) {
            simpleCache ?: runCatching {
                val appContext = context.applicationContext
                val dir = File(appContext.cacheDir, CACHE_DIR_NAME)
                if (!dir.exists()) {
                    dir.mkdirs()
                }
                SimpleCache(
                    dir,
                    LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES),
                    StandaloneDatabaseProvider(appContext)
                )
            }.getOrNull()?.also { created ->
                simpleCache = created
            }
        }
    }

    fun isCacheableSource(
        source: PlaybackSource,
        offlineOnly: Boolean,
        isLiveStream: Boolean
    ): Boolean {
        if (offlineOnly || isLiveStream) return false
        if (source.contentType == ContentType.HLS) return false
        if (source.uri.startsWith("file:///", ignoreCase = true) || source.uri.startsWith("content://", ignoreCase = true)) {
            return false
        }
        return true
    }

    fun wrapDataSourceFactory(
        upstreamFactory: DataSource.Factory,
        videoId: String,
        cache: SimpleCache?
    ): DataSource.Factory {
        if (cache == null) return upstreamFactory
        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setCacheWriteDataSinkFactory(
                CacheDataSink.Factory()
                    .setCache(cache)
                    .setFragmentSize(CACHE_FRAGMENT_BYTES)
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setCacheKeyFactory { dataSpec -> buildCacheKey(videoId, dataSpec) }
    }

    fun buildCacheKey(videoId: String, dataSpec: DataSpec): String {
        val explicitKey = dataSpec.key
        if (!explicitKey.isNullOrBlank()) return explicitKey

        val uri = dataSpec.uri
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return CacheKeyFactory.DEFAULT.buildCacheKey(dataSpec)
        }

        val path = uri.path.orEmpty()
        val lastSegment = uri.lastPathSegment.orEmpty().lowercase()
        val isLiveOrPlaylist = lastSegment.endsWith(".m3u8") ||
            lastSegment.endsWith(".mpd") ||
            "/sq/" in path ||
            uri.getQueryParameter("source")?.equals("yt_live_broadcast", ignoreCase = true) == true ||
            !uri.getQueryParameter("range").isNullOrBlank()
        if (isLiveOrPlaylist) {
            return CacheKeyFactory.DEFAULT.buildCacheKey(dataSpec)
        }

        val host = uri.host.orEmpty().lowercase()
        val itag = uri.getQueryParameter("itag")?.takeIf { it.isNotBlank() }
        if (itag != null && ("googlevideo.com" in host || path.contains("videoplayback", ignoreCase = true))) {
            val lmt = uri.getQueryParameter("lmt").orEmpty()
            val clen = uri.getQueryParameter("clen").orEmpty()
            if (lmt.isNotEmpty() || clen.isNotEmpty()) {
                val xtags = uri.getQueryParameter("xtags").orEmpty()
                val xtagsSuffix = if (xtags.isNotEmpty()) ":xtags=$xtags" else ""
                return "yt:$videoId:itag=$itag:lmt=$lmt:clen=$clen$xtagsSuffix"
            }
        }

        return CacheKeyFactory.DEFAULT.buildCacheKey(dataSpec)
    }

    /**
     * Returns merged normalized [0f..1f] ranges representing bytes already stored in [cache]
     * for [videoId]. When [preferredItag] is provided, matches `yt:<videoId>:itag=<preferredItag>:`
     * first so resolution switches reflect the active stream accurately; otherwise falls back to
     * the largest cached `clen` stream for that video.
     */
    fun getCachedRangesForVideo(
        cache: SimpleCache?,
        videoId: String,
        preferredItag: String? = null
    ): List<Pair<Float, Float>> {
        if (cache == null || videoId.isBlank()) return emptyList()
        val prefix = "yt:$videoId:"
        val preferredPrefix = preferredItag?.takeIf { it.isNotBlank() }?.let { "${prefix}itag=$it:" }
        return runCatching {
            val keys = cache.keys
            var preferredKey: String? = null
            var preferredClen = 0L
            var fallbackKey: String? = null
            var fallbackClen = 0L
            for (key in keys) {
                if (!key.startsWith(prefix)) continue
                val clen = parseClenFromKey(key) ?: continue
                if (preferredPrefix != null && key.startsWith(preferredPrefix)) {
                    if (clen > preferredClen) {
                        preferredClen = clen
                        preferredKey = key
                    }
                }
                if (clen > fallbackClen) {
                    fallbackClen = clen
                    fallbackKey = key
                }
            }
            val bestKey = preferredKey ?: fallbackKey
            val bestClen = if (preferredKey != null) preferredClen else fallbackClen
            if (bestKey == null || bestClen <= 0L) return emptyList()
            val spans = cache.getCachedSpans(bestKey)
            val raw = spans.mapNotNull { span ->
                if (!span.isCached || span.length <= 0L) null
                else {
                    val start = span.position.toFloat() / bestClen.toFloat()
                    val end = (span.position + span.length).toFloat() / bestClen.toFloat()
                    start to end
                }
            }
            mergeNormalizedRanges(raw)
        }.getOrDefault(emptyList())
    }

    internal fun parseClenFromKey(key: String): Long? {
        val marker = ":clen="
        val start = key.indexOf(marker)
        if (start < 0) return null
        val valueStart = start + marker.length
        val end = key.indexOf(':', startIndex = valueStart).let { if (it < 0) key.length else it }
        return key.substring(valueStart, end).toLongOrNull()?.takeIf { it > 0L }
    }

    /**
     * Clamps, filters invalid/zero-length segments, sorts, merges overlapping/touching
     * intervals within 0.002f, and caps the result to keep seekbar rendering lightweight.
     */
    internal fun mergeNormalizedRanges(
        raw: List<Pair<Float, Float>>,
        mergeEpsilon: Float = 0.002f,
        maxSegments: Int = 32
    ): List<Pair<Float, Float>> {
        if (raw.isEmpty()) return emptyList()
        val cleaned = raw.mapNotNull { (s, e) ->
            if (!s.isFinite() || !e.isFinite()) return@mapNotNull null
            val start = s.coerceIn(0f, 1f)
            val end = e.coerceIn(0f, 1f)
            if (end - start <= 0.001f) null else start to end
        }.sortedBy { it.first }
        if (cleaned.isEmpty()) return emptyList()

        val merged = mutableListOf<Pair<Float, Float>>()
        var curStart = cleaned[0].first
        var curEnd = cleaned[0].second
        for (i in 1 until cleaned.size) {
            val (nextStart, nextEnd) = cleaned[i]
            if (nextStart <= curEnd + mergeEpsilon) {
                if (nextEnd > curEnd) curEnd = nextEnd
            } else {
                merged.add(curStart to curEnd)
                curStart = nextStart
                curEnd = nextEnd
            }
        }
        merged.add(curStart to curEnd)
        return if (merged.size > maxSegments) {
            merged.sortedByDescending { it.second - it.first }.take(maxSegments).sortedBy { it.first }
        } else {
            merged
        }
    }
}
