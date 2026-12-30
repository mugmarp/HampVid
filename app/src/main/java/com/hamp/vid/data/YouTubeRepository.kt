package com.hamp.vid.data

import com.hamp.vid.data.captions.CaptionsService
import com.hamp.vid.data.innertube.BrowseExtractor
import com.hamp.vid.data.innertube.InnerTubeClient
import com.hamp.vid.data.innertube.InnerTubeConstants
import com.hamp.vid.data.innertube.PlayerExtractor
import com.hamp.vid.data.innertube.PoTokenProvider
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.domain.CaptionCue
import com.hamp.vid.domain.CaptionTrack
import com.hamp.vid.domain.ChannelFeedResult
import com.hamp.vid.domain.ChannelProfile
import com.hamp.vid.domain.ChannelTab
import com.hamp.vid.domain.DiscoveryResult
import com.hamp.vid.domain.FeedPersonalizationProfile
import com.hamp.vid.domain.FeedPersonalizer
import com.hamp.vid.domain.LiveCommentsResponse
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.LiveVideoDetails
import com.hamp.vid.domain.ResolutionPurpose
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.LinkedHashMap

class YouTubeRepository(
    val innerTube: InnerTubeClient = InnerTubeClient(),
    val poTokenProvider: PoTokenProvider? = null
) {
    private data class CachedDiscovery(val expiresAt: Long, val result: DiscoveryResult)
    private data class CachedVideoDetails(val cachedAt: Long, val details: LiveVideoDetails)
    private data class CachedChannelFeed(val expiresAt: Long, val result: ChannelFeedResult)

    private val cacheMutex = Mutex()
    private val discoveryCache = object : LinkedHashMap<String, CachedDiscovery>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedDiscovery>?): Boolean = size > 24
    }
    private val detailsCache = object : LinkedHashMap<String, CachedVideoDetails>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedVideoDetails>?): Boolean = size > 8
    }
    private val channelCache = object : LinkedHashMap<String, CachedChannelFeed>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedChannelFeed>?): Boolean = size > 12
    }

    companion object {
        internal val HOME_TOPIC_POOLS: List<List<String>> = listOf(
            listOf("Technology", "Music live", "Science explained"),
            listOf("Gaming", "Documentary", "Nature 4K"),
            listOf("Cooking recipes", "Travel vlog", "Space exploration"),
            listOf("History documentary", "Product design", "Sports highlights"),
            listOf("Indie music", "Architecture", "Engineering"),
            listOf("Trending documentary", "World travel", "Acoustic session"),
            listOf("Tech review", "Short film", "Wildlife 4K"),
            listOf("Photography tips", "Live concert", "Aviation"),
            listOf("Astronomy", "Street food", "Motorsport")
        )

        internal fun normalizeSearchCacheKey(region: String, query: String): String =
            "search:${region.uppercase()}:${query.trim().lowercase()}"

        internal fun shouldCacheMix(successfulLists: Int, totalQueries: Int): Boolean {
            if (totalQueries <= 0) return false
            val required = minOf(2, totalQueries)
            return successfulLists >= required
        }

        internal fun mixDiscoveryResults(
            lists: List<List<LiveVideo>>,
            excludeShorts: Boolean = true,
            shuffleSeed: Long? = null
        ): List<LiveVideo> {
            val cleaned = lists.map { list ->
                if (excludeShorts) list.filterNot { it.isShort } else list
            }
            val interleaved = LinkedHashMap<String, LiveVideo>()
            val maxLen = cleaned.maxOfOrNull { it.size } ?: 0
            for (idx in 0 until maxLen) {
                for (list in cleaned) {
                    val item = list.getOrNull(idx)
                    if (item != null && !interleaved.containsKey(item.id)) {
                        interleaved[item.id] = item
                    }
                }
            }
            val combined = interleaved.values.toList()
            return if (shuffleSeed != null && combined.size > 1) {
                combined.shuffled(kotlin.random.Random(shuffleSeed))
            } else {
                combined
            }
        }
    }

    suspend fun fetchLiveFeed(
        region: String = InnerTubeConstants.defaultRegion(),
        forceRefresh: Boolean = false,
        refreshSeed: Int = 0,
        feedMode: FeedMode = FeedMode.EXPLORE,
        personalizationProfile: FeedPersonalizationProfile? = null
    ): DiscoveryResult {
        val country = region.uppercase()
        val safeSeed = refreshSeed.coerceAtLeast(0)
        val poolIdx = safeSeed % HOME_TOPIC_POOLS.size
        val profile = personalizationProfile
        val hasPersonalization = profile != null && profile.hasSignals && feedMode != FeedMode.EXPLORE
        val cacheSig = if (profile != null && feedMode != FeedMode.EXPLORE) profile.cacheSignature else "none"
        val key = "home_feed:$country:${feedMode.key}:$cacheSig:$poolIdx"
        if (!forceRefresh) {
            cacheMutex.withLock {
                discoveryCache[key]?.takeIf { it.expiresAt > System.currentTimeMillis() }?.let { return it.result }
            }
        }

        var firstError: Throwable? = null
        var homeShorts: List<LiveVideo> = emptyList()
        // When personalized queries are available, prioritize them directly so the feed visibly matches user interests.
        if (!hasPersonalization && safeSeed == 0) {
            val rawHomeItems = try {
                withTimeoutOrNull(6500L) {
                    BrowseExtractor.extractBrowse(innerTube, "FEwhat_to_watch", null, country)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                firstError = e
                null
            }

            val homeItems = rawHomeItems?.filterNot { it.isShort }
            homeShorts = rawHomeItems?.filter { it.isShort }.orEmpty()
            if (!homeItems.isNullOrEmpty()) {
                val rankedHome = if (profile != null) {
                    FeedPersonalizer.rankAndFilter(homeItems, profile, feedMode)
                } else {
                    homeItems
                }
                val shorts = homeShorts.ifEmpty {
                    try {
                        fetchShortsFeed(
                            region = country,
                            forceRefresh = forceRefresh,
                            feedMode = feedMode,
                            personalizationProfile = profile
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
                val result = DiscoveryResult(rankedHome, "innertube-direct", isDiscoveryMix = false, shorts = shorts)
                cacheResult(key, result)
                return result
            }
        }

        val personalQueries = if (hasPersonalization && profile != null) {
            FeedPersonalizer.buildQueries(profile, feedMode, seed = safeSeed)
        } else {
            emptyList()
        }
        val poolTopics = HOME_TOPIC_POOLS[poolIdx]
        val effectiveQueries = when {
            personalQueries.isEmpty() -> poolTopics
            feedMode == FeedMode.FOR_YOU -> personalQueries.take(3)
            else -> {
                val discoverySlots = (3 - personalQueries.size).coerceAtLeast(1)
                (personalQueries + poolTopics.take(discoverySlots)).distinctBy { it.lowercase() }.take(3)
            }
        }

        val (rawMixResult, okCount) = fetchTopicMix(
            queries = effectiveQueries,
            country = country,
            shuffleSeed = if (hasPersonalization) null else safeSeed * 31L + (System.currentTimeMillis() / 1_000L),
            fallbackError = firstError,
            seedShorts = homeShorts,
            feedMode = feedMode,
            personalizationProfile = profile
        )
        val mixResult = if (profile != null) {
            rawMixResult.copy(
                items = FeedPersonalizer.rankAndFilter(rawMixResult.items, profile, feedMode),
                shorts = FeedPersonalizer.rankAndFilter(rawMixResult.shorts, profile, feedMode),
                isDiscoveryMix = !hasPersonalization
            )
        } else {
            rawMixResult
        }
        if (mixResult.items.isNotEmpty() && shouldCacheMix(okCount, effectiveQueries.size)) {
            cacheResult(key, mixResult)
        }
        return mixResult
    }

    suspend fun fetchShortsFeed(
        region: String = InnerTubeConstants.defaultRegion(),
        forceRefresh: Boolean = false,
        feedMode: FeedMode = FeedMode.EXPLORE,
        personalizationProfile: FeedPersonalizationProfile? = null,
        refreshSeed: Int = 0
    ): List<LiveVideo> {
        val country = region.uppercase()
        val safeSeed = refreshSeed.coerceAtLeast(0)
        val profile = personalizationProfile
        val hasPersonalization = profile != null && profile.hasSignals && feedMode != FeedMode.EXPLORE
        val cacheSig = if (profile != null && feedMode != FeedMode.EXPLORE) profile.cacheSignature else "none"
        val key = "shorts_feed:$country:${feedMode.key}:$cacheSig:$safeSeed"
        if (!forceRefresh) {
            cacheMutex.withLock {
                discoveryCache[key]?.takeIf { it.expiresAt > System.currentTimeMillis() }?.let { return it.result.shorts }
            }
        }
        val genericQueries = listOf("#shorts", "trending shorts", "viral shorts", "funny shorts", "music shorts")
        val query = if (hasPersonalization && profile != null) {
            val interest = FeedPersonalizer.buildQueries(profile, feedMode, seed = safeSeed, maxQueries = 1).firstOrNull()
            if (!interest.isNullOrBlank()) "$interest #shorts" else genericQueries[safeSeed % genericQueries.size]
        } else {
            genericQueries[safeSeed % genericQueries.size]
        }
        val primaryItems = withTimeoutOrNull(6000L) {
            BrowseExtractor.extractSearch(innerTube, query, country)
        }.orEmpty()
        val items = if (primaryItems.size < 6 && query != "#shorts") {
            val fallbackItems = withTimeoutOrNull(6000L) {
                BrowseExtractor.extractSearch(innerTube, "#shorts", country)
            }.orEmpty()
            (primaryItems + fallbackItems).distinctBy { it.id }
        } else {
            primaryItems
        }
        val onlyShorts = items.filter { it.isShort }
        val rawShortsList = if (onlyShorts.size >= 4) {
            onlyShorts
        } else {
            val extra = items.filterNot { it.isShort }.map {
                it.copy(isShort = true, watchUrl = "https://www.youtube.com/shorts/${it.id}")
            }
            (onlyShorts + extra).distinctBy { it.id }.take(20)
        }
        val shortsList = if (profile != null) {
            FeedPersonalizer.rankAndFilter(rawShortsList, profile, feedMode)
        } else {
            rawShortsList
        }
        if (shortsList.isNotEmpty()) {
            cacheResult(key, DiscoveryResult(emptyList(), "innertube-direct", isDiscoveryMix = false, shorts = shortsList))
        }
        return shortsList
    }

    private suspend fun fetchTopicMix(
        queries: List<String>,
        country: String,
        shuffleSeed: Long?,
        fallbackError: Throwable?,
        seedShorts: List<LiveVideo> = emptyList(),
        feedMode: FeedMode = FeedMode.EXPLORE,
        personalizationProfile: FeedPersonalizationProfile? = null
    ): Pair<DiscoveryResult, Int> = coroutineScope {
        val jobs = queries.map { q ->
            async {
                try {
                    val items = withTimeoutOrNull(6000L) {
                        BrowseExtractor.extractSearch(innerTube, q, country)
                    }.orEmpty()
                    Result.success(items)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
        }
        val settled = jobs.map { it.await() }
        val nonEmptyLists = settled.mapNotNull { it.getOrNull()?.takeIf { list -> list.isNotEmpty() } }
        val collectedShorts = (seedShorts + nonEmptyLists.flatten().filter { it.isShort }).distinctBy { it.id }
        val mixed = mixDiscoveryResults(nonEmptyLists, excludeShorts = true, shuffleSeed = shuffleSeed)
            .ifEmpty { mixDiscoveryResults(nonEmptyLists, excludeShorts = false, shuffleSeed = shuffleSeed) }
        val shortsFinal = collectedShorts.ifEmpty {
            try {
                fetchShortsFeed(
                    region = country,
                    forceRefresh = false,
                    feedMode = feedMode,
                    personalizationProfile = personalizationProfile
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
        if (mixed.isNotEmpty()) {
            DiscoveryResult(mixed, "innertube-direct", isDiscoveryMix = true, shorts = shortsFinal) to nonEmptyLists.size
        } else {
            val failure = settled.firstNotNullOfOrNull { it.exceptionOrNull() } ?: fallbackError
            if (failure != null) throw failure
            DiscoveryResult(emptyList(), "innertube-direct", isDiscoveryMix = true, shorts = shortsFinal) to 0
        }
    }

    suspend fun searchYouTube(
        query: String,
        region: String = InnerTubeConstants.defaultRegion(),
        forceRefresh: Boolean = false
    ): DiscoveryResult {
        val normalized = query.trim()
        require(normalized.length >= 2) { "Search must be at least 2 characters." }
        val key = normalizeSearchCacheKey(region, normalized)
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
        forceRefresh: Boolean = false,
        excludeClients: Set<String> = emptySet()
    ): LiveVideoDetails {
        if (!forceRefresh && excludeClients.isEmpty()) {
            val now = System.currentTimeMillis()
            val cached = cacheMutex.withLock {
                detailsCache[id]?.takeIf { entry ->
                    (now - entry.cachedAt) <= 10 * 60_000L &&
                        entry.details.nativePlaybackCandidates.any {
                            com.hamp.vid.domain.MediaSelection.isFreshRemoteSource(it, now + 60_000L)
                        } &&
                        hasRichCachedOptionsForPurpose(entry.details.nativePlaybackCandidates, purpose)
                }?.details
            }
            if (cached != null) return cached
        }
        val details = PlayerExtractor.extractPlayer(
            client = innerTube,
            videoId = id,
            purpose = purpose,
            poTokenProvider = poTokenProvider,
            excludeClients = excludeClients
        )
        if (!details.livestream &&
            details.nativePlaybackCandidates.any { com.hamp.vid.domain.MediaSelection.isFreshRemoteSource(it) } &&
            !isDegradedLowResOnly(details.nativePlaybackCandidates)
        ) {
            cacheMutex.withLock {
                val existing = detailsCache[id]
                val shouldUpdate = purpose == ResolutionPurpose.PLAYBACK ||
                    existing == null ||
                    details.nativePlaybackCandidates.size >= existing.details.nativePlaybackCandidates.size
                if (shouldUpdate) {
                    detailsCache[id] = CachedVideoDetails(System.currentTimeMillis(), details)
                }
            }
        }
        return details
    }

    private fun hasRichCachedOptionsForPurpose(
        sources: List<com.hamp.vid.domain.PlaybackSource>,
        purpose: ResolutionPurpose
    ): Boolean = when (purpose) {
        ResolutionPurpose.PLAYBACK -> true
        ResolutionPurpose.DOWNLOAD_VIDEO -> {
            val opts = com.hamp.vid.domain.MediaSelection.buildDownloadFormatOptions(
                sources,
                com.hamp.vid.domain.DownloadFormat.MP4
            )
            opts.size >= 2 && opts.any { (it.height ?: 0) > 360 || it.requiresMux }
        }
        ResolutionPurpose.DOWNLOAD_AUDIO -> {
            val opts = com.hamp.vid.domain.MediaSelection.buildDownloadFormatOptions(
                sources,
                com.hamp.vid.domain.DownloadFormat.AUDIO
            )
            opts.size >= 2
        }
    }

    internal fun isDegradedLowResOnly(sources: List<com.hamp.vid.domain.PlaybackSource>): Boolean {
        if (sources.isEmpty()) return true
        val hasRichSource = sources.any {
            it.contentType == com.hamp.vid.domain.ContentType.HLS ||
                it.contentType == com.hamp.vid.domain.ContentType.DASH ||
                it.contentType == com.hamp.vid.domain.ContentType.ADAPTIVE_VIDEO ||
                it.contentType == com.hamp.vid.domain.ContentType.AUDIO ||
                (it.contentType == com.hamp.vid.domain.ContentType.PROGRESSIVE && (it.height ?: 0) > 360)
        }
        return !hasRichSource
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

    suspend fun fetchYouTubeCommentReplies(continuation: String): LiveCommentsResponse =
        PlayerExtractor.extractCommentReplies(innerTube, continuation)

    suspend fun loadCaptions(track: CaptionTrack): List<CaptionCue> =
        CaptionsService.loadCaptionTrack(innerTube.httpClient, track)

    suspend fun fetchSearchSuggestions(query: String): List<String> =
        com.hamp.vid.data.innertube.SearchSuggestionsClient.fetchSuggestions(query)

    suspend fun fetchLatestChannelVideo(
        channelId: String,
        region: String = InnerTubeConstants.defaultRegion()
    ): LiveVideo? {
        val clean = channelId.trim()
        if (!clean.startsWith("UC")) return null
        return withTimeout(4500L) {
            BrowseExtractor.extractBrowse(innerTube, clean, "EgZ2aWRlb3PyBgQKAjoA", region)
        }.firstOrNull()
    }

    suspend fun fetchChannelFeed(
        channelId: String,
        channelNameHint: String = "",
        channelAvatarHint: String = "",
        tab: ChannelTab = ChannelTab.VIDEOS,
        forceRefresh: Boolean = false,
        region: String = InnerTubeConstants.defaultRegion()
    ): ChannelFeedResult {
        val rawId = channelId.trim()
        val rawName = channelNameHint.trim()
        val resolvedId = if (rawId.startsWith("UC")) {
            rawId
        } else if (rawName.isNotBlank()) {
            val matches = runCatching {
                withTimeout(5000L) {
                    BrowseExtractor.extractSearch(innerTube, rawName, region)
                }
            }.getOrDefault(emptyList())
            val exact = matches.firstOrNull {
                it.channelId.startsWith("UC") && it.channel.equals(rawName, ignoreCase = true)
            } ?: matches.firstOrNull { it.channelId.startsWith("UC") }
            exact?.channelId ?: rawId
        } else {
            rawId
        }

        if (resolvedId.startsWith("UC")) {
            val cacheKey = "${region}:${resolvedId}:${tab.name}"
            if (!forceRefresh) {
                val cached = cacheMutex.withLock {
                    channelCache[cacheKey]?.takeIf { it.expiresAt > System.currentTimeMillis() }?.result
                }
                if (cached != null) return cached
            }
            val result = withTimeout(9000L) {
                BrowseExtractor.extractChannelPage(
                    client = innerTube,
                    channelId = resolvedId,
                    tab = tab,
                    fallbackTitle = rawName,
                    fallbackAvatar = channelAvatarHint,
                    region = region
                )
            }
            if (result.videos.isNotEmpty() || result.shorts.isNotEmpty()) {
                cacheMutex.withLock {
                    channelCache[cacheKey] = CachedChannelFeed(System.currentTimeMillis() + 10 * 60_000L, result)
                }
                return result
            }
        }

        // Fallback to channel-name search when browse returns no items or only a display name is available.
        val fallbackQuery = rawName.ifBlank { resolvedId }
        val searched = if (fallbackQuery.length >= 2) {
            runCatching {
                withTimeout(7000L) { BrowseExtractor.extractSearch(innerTube, fallbackQuery, region) }
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val filtered = if (rawName.isNotBlank()) {
            searched.filter { it.channel.equals(rawName, ignoreCase = true) }.ifEmpty { searched }
        } else {
            searched
        }
        return ChannelFeedResult(
            profile = ChannelProfile(
                channelId = resolvedId.ifBlank { rawName },
                title = rawName.ifBlank { resolvedId.ifBlank { "Channel" } },
                avatarUrl = channelAvatarHint
            ),
            videos = if (tab == ChannelTab.VIDEOS) filtered.filterNot { it.isShort }.ifEmpty { filtered } else emptyList(),
            shorts = if (tab == ChannelTab.SHORTS) filtered.filter { it.isShort }.ifEmpty { filtered.take(12).map { it.copy(isShort = true) } } else filtered.filter { it.isShort }
        )
    }

    suspend fun fetchSubscriptionsFeed(
        subscriptions: List<SubscriptionEntity>,
        region: String = InnerTubeConstants.defaultRegion()
    ): DiscoveryResult = coroutineScope {
        val canonical = subscriptions
            .filter { it.channelId.startsWith("UC") }
            .take(8)
        val perChannelDeferred = canonical.map { sub ->
            async {
                runCatching {
                    withTimeoutOrNull(4500L) {
                        BrowseExtractor.extractBrowse(innerTube, sub.channelId, "EgZ2aWRlb3PyBgQKAjoA", region)
                            .take(6)
                            .map { v ->
                                v.copy(
                                    channelId = v.channelId.ifBlank { sub.channelId },
                                    channel = v.channel.ifBlank { sub.name },
                                    channelAvatar = v.channelAvatar.ifBlank { sub.thumbnail }
                                )
                            }
                    }.orEmpty()
                }.getOrDefault(emptyList())
            }
        }
        val nameFallback = if (canonical.isEmpty()) {
            subscriptions.map { it.name.trim() }.filter { it.length >= 2 }.take(3).map { name ->
                async {
                    runCatching {
                        withTimeoutOrNull(4500L) {
                            BrowseExtractor.extractSearch(innerTube, name, region)
                                .filter { it.channel.equals(name, ignoreCase = true) }
                                .take(5)
                        }.orEmpty()
                    }.getOrDefault(emptyList())
                }
            }
        } else {
            emptyList()
        }
        val buckets = (perChannelDeferred + nameFallback).map { it.await() }.filter { it.isNotEmpty() }
        // Interleave videos across subscribed channels so one high-volume creator doesn't crowd out the feed.
        val merged = LinkedHashMap<String, LiveVideo>()
        var round = 0
        while (true) {
            var addedAny = false
            for (bucket in buckets) {
                val item = bucket.getOrNull(round) ?: continue
                addedAny = true
                if (!merged.containsKey(item.id)) merged[item.id] = item
            }
            if (!addedAny) break
            round++
        }
        val all = merged.values.toList()
        DiscoveryResult(
            items = all.filterNot { it.isShort }.ifEmpty { all },
            provider = "subscriptions",
            isDiscoveryMix = false,
            shorts = all.filter { it.isShort }
        )
    }

    private suspend fun cacheResult(key: String, result: DiscoveryResult) {
        cacheMutex.withLock {
            discoveryCache[key] = CachedDiscovery(System.currentTimeMillis() + 15 * 60_000L, result)
        }
    }
}
