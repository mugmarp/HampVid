package com.hamp.vid.data

import com.hamp.vid.data.captions.CaptionsService
import com.hamp.vid.data.innertube.BrowseExtractor
import com.hamp.vid.data.innertube.InnerTubeClient
import com.hamp.vid.data.innertube.InnerTubeConstants
import com.hamp.vid.data.innertube.PlayerExtractor
import com.hamp.vid.data.innertube.PoTokenProvider
import com.hamp.vid.domain.CaptionCue
import com.hamp.vid.domain.CaptionTrack
import com.hamp.vid.domain.DiscoveryResult
import com.hamp.vid.domain.LiveCommentsResponse
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.LiveVideoDetails
import com.hamp.vid.domain.ResolutionPurpose
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.LinkedHashMap

class YouTubeRepository(
    val innerTube: InnerTubeClient = InnerTubeClient(),
    val poTokenProvider: PoTokenProvider? = null
) {
    private data class CachedDiscovery(val expiresAt: Long, val result: DiscoveryResult)
    private data class CachedVideoDetails(val cachedAt: Long, val details: LiveVideoDetails)

    private val cacheMutex = Mutex()
    private val discoveryCache = object : LinkedHashMap<String, CachedDiscovery>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedDiscovery>?): Boolean = size > 24
    }
    private val detailsCache = object : LinkedHashMap<String, CachedVideoDetails>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedVideoDetails>?): Boolean = size > 8
    }

    suspend fun fetchLiveFeed(
        region: String = InnerTubeConstants.defaultRegion(),
        forceRefresh: Boolean = false
    ): DiscoveryResult {
        val country = region.uppercase()
        val key = "feed:$country"
        if (!forceRefresh) {
            cacheMutex.withLock {
                discoveryCache[key]?.takeIf { it.expiresAt > System.currentTimeMillis() }?.let { return it.result }
            }
        }

        var firstError: Throwable? = null
        val homeItems = runCatching {
            withTimeoutOrNull(6500L) {
                BrowseExtractor.extractBrowse(innerTube, "FEwhat_to_watch", null, country)
            }
        }.onFailure { firstError = it }.getOrNull()

        if (!homeItems.isNullOrEmpty()) {
            val result = DiscoveryResult(homeItems, "innertube-direct", isDiscoveryMix = false)
            cacheResult(key, result)
            return result
        }

        val mixResult = coroutineScope {
            val queries = listOf("Music", "Gaming", "Science")
            val jobs = queries.map { q ->
                async {
                    runCatching {
                        withTimeoutOrNull(6000L) {
                            BrowseExtractor.extractSearch(innerTube, q, country)
                        }.orEmpty()
                    }
                }
            }
            val settled = jobs.map { it.await() }
            val lists = settled.mapNotNull { it.getOrNull() }
            val interleaved = LinkedHashMap<String, LiveVideo>()
            val maxLen = lists.maxOfOrNull { it.size } ?: 0
            for (idx in 0 until maxLen) {
                for (list in lists) {
                    val item = list.getOrNull(idx)
                    if (item != null && !interleaved.containsKey(item.id)) {
                        interleaved[item.id] = item
                    }
                }
            }
            if (interleaved.isNotEmpty()) {
                DiscoveryResult(interleaved.values.toList(), "innertube-direct", isDiscoveryMix = true)
            } else {
                val failure = settled.firstNotNullOfOrNull { it.exceptionOrNull() } ?: firstError
                if (failure != null) throw failure
                DiscoveryResult(emptyList(), "innertube-direct", isDiscoveryMix = true)
            }
        }

        if (mixResult.items.isNotEmpty()) {
            cacheResult(key, mixResult)
        }
        return mixResult
    }

    suspend fun searchYouTube(
        query: String,
        region: String = InnerTubeConstants.defaultRegion(),
        forceRefresh: Boolean = false
    ): DiscoveryResult {
        val normalized = query.trim()
        require(normalized.length >= 2) { "Search must be at least 2 characters." }
        val key = "search:${region.uppercase()}:$normalized"
        if (!forceRefresh) {
            cacheMutex.withLock {
                discoveryCache[key]?.takeIf { it.expiresAt > System.currentTimeMillis() }?.let { return it.result }
            }
        }
        val items = BrowseExtractor.extractSearch(innerTube, normalized, region.uppercase())
        val result = DiscoveryResult(items, "innertube-direct", isDiscoveryMix = false)
        if (items.isNotEmpty()) {
            cacheResult(key, result)
        }
        return result
    }

    suspend fun fetchYouTubeVideo(
        id: String,
        purpose: ResolutionPurpose = ResolutionPurpose.PLAYBACK,
        forceRefresh: Boolean = false
    ): LiveVideoDetails {
        if (purpose == ResolutionPurpose.PLAYBACK && !forceRefresh) {
            val now = System.currentTimeMillis()
            val cached = cacheMutex.withLock {
                detailsCache[id]?.takeIf { entry ->
                    (now - entry.cachedAt) <= 10 * 60_000L &&
                        entry.details.nativePlaybackCandidates.any {
                            com.hamp.vid.domain.MediaSelection.isFreshRemoteSource(it, now + 60_000L)
                        }
                }?.details
            }
            if (cached != null) return cached
        }
        val details = PlayerExtractor.extractPlayer(innerTube, id, purpose, poTokenProvider)
        if (purpose == ResolutionPurpose.PLAYBACK &&
            !details.livestream &&
            details.nativePlaybackCandidates.any { com.hamp.vid.domain.MediaSelection.isFreshRemoteSource(it) }
        ) {
            cacheMutex.withLock {
                detailsCache[id] = CachedVideoDetails(System.currentTimeMillis(), details)
            }
        }
        return details
    }

    suspend fun prefetchYouTubeVideo(id: String) {
        val now = System.currentTimeMillis()
        val alreadyFresh = cacheMutex.withLock {
            detailsCache[id]?.let { entry ->
                (now - entry.cachedAt) <= 10 * 60_000L &&
                    entry.details.nativePlaybackCandidates.any {
                        com.hamp.vid.domain.MediaSelection.isFreshRemoteSource(it, now + 60_000L)
                    }
            } ?: false
        }
        if (alreadyFresh) return
        runCatching { fetchYouTubeVideo(id, ResolutionPurpose.PLAYBACK, forceRefresh = true) }
    }

    suspend fun fetchYouTubeWatchNext(id: String): PlayerExtractor.WatchNextResult =
        PlayerExtractor.extractWatchNext(innerTube, id)

    suspend fun fetchYouTubeRelated(id: String): List<LiveVideo> =
        PlayerExtractor.extractRelatedVideos(innerTube, id)

    suspend fun fetchYouTubeComments(id: String, continuation: String? = null): LiveCommentsResponse =
        PlayerExtractor.extractComments(innerTube, id, continuation)

    suspend fun loadCaptions(track: CaptionTrack): List<CaptionCue> =
        CaptionsService.loadCaptionTrack(innerTube.httpClient, track)

    private suspend fun cacheResult(key: String, result: DiscoveryResult) {
        cacheMutex.withLock {
            discoveryCache[key] = CachedDiscovery(System.currentTimeMillis() + 5 * 60_000L, result)
        }
    }
}
