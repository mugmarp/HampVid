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
}
