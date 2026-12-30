package com.hamp.vid.data.innertube

import com.hamp.vid.domain.ChannelFeedResult
import com.hamp.vid.domain.ChannelProfile
import com.hamp.vid.domain.ChannelTab
import com.hamp.vid.domain.LiveVideo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

object BrowseExtractor {

    fun extractText(value: Any?): String {
        val obj = value as? JSONObject ?: return (value as? String) ?: ""
        obj.optString("simpleText").takeIf { it.isNotEmpty() }?.let { return it }
        obj.optString("content").takeIf { it.isNotEmpty() }?.let { return it }
        val runs = obj.optJSONArray("runs") ?: return ""
        return buildString {
            for (i in 0 until runs.length()) {
                append(runs.optJSONObject(i)?.optString("text") ?: "")
            }
        }
    }

    fun parseBrowseResponse(response: JSONObject): List<LiveVideo> {
        val root = response.opt("contents")
        val pending = ArrayDeque<JSONObject>()
        val rootObj = root as? JSONObject
        val tabs = rootObj?.optJSONObject("twoColumnBrowseResultsRenderer")?.optJSONArray("tabs")
            ?: rootObj?.optJSONObject("singleColumnBrowseResultsRenderer")?.optJSONArray("tabs")

        if (tabs != null) {
            val selected = mutableListOf<JSONObject>()
            val fallback = mutableListOf<JSONObject>()
            for (i in 0 until tabs.length()) {
                val tabRenderer = tabs.optJSONObject(i)?.optJSONObject("tabRenderer") ?: continue
                val content = tabRenderer.optJSONObject("content") ?: continue
                if (tabRenderer.optBoolean("selected", false)) selected.add(content)
                if (fallback.isEmpty()) fallback.add(content)
            }
            (selected.ifEmpty { fallback }).forEach { pending.add(it) }
        } else if (rootObj != null) {
            pending.add(rootObj)
        }

        var recognized = false
        var unreadableCards = false
        var visited = 0
        val videos = LinkedHashMap<String, LiveVideo>()

        val containerKeys = listOf(
            "richGridRenderer" to "contents",
            "sectionListRenderer" to "contents",
            "itemSectionRenderer" to "contents",
            "gridRenderer" to "items",
            "expandedShelfContentsRenderer" to "items",
            "horizontalListRenderer" to "items",
            "reelShelfRenderer" to "items",
            "richShelfRenderer" to "contents"
        )

        while (pending.isNotEmpty()) {
            if (++visited >= 50_000) throw IllegalStateException("Browse response exceeds the parsing budget.")
            val entry = pending.removeFirst()

            entry.optJSONObject("richItemRenderer")?.optJSONObject("content")?.let { content ->
                if (!content.has("videoRenderer") && !content.has("gridVideoRenderer") &&
                    !content.has("lockupViewModel") && !content.has("reelItemRenderer") &&
                    !content.has("shortsLockupViewModel")
                ) {
                    unreadableCards = true
                }
                pending.add(content)
            }

            for (key in listOf("richSectionRenderer", "shelfRenderer")) {
                entry.optJSONObject(key)?.optJSONObject("content")?.let { pending.add(it) }
            }

            for ((key, childrenKey) in containerKeys) {
                val arr: JSONArray? = entry.optJSONObject(key)?.optJSONArray(childrenKey)
                if (arr != null) {
                    recognized = true
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { pending.add(it) }
                    }
                }
            }

            entry.optJSONObject("reelItemRenderer")?.let { reel ->
                recognized = true
                parseReelItem(reel)?.let { videos[it.id] = it }
                continue
            }

            entry.optJSONObject("shortsLockupViewModel")?.let { shortVm ->
                recognized = true
                parseShortsLockup(shortVm)?.let { videos[it.id] = it }
                continue
            }

            val video = entry.optJSONObject("videoRenderer")
                ?: entry.optJSONObject("gridVideoRenderer")
                ?: entry.optJSONObject("compactVideoRenderer")
            val lockup = entry.optJSONObject("lockupViewModel")
            val isLockupVideo = lockup?.optString("contentType") == "LOCKUP_CONTENT_TYPE_VIDEO"

            if (video == null && !isLockupVideo) continue
            recognized = true

            val id = video?.optString("videoId")?.takeIf { it.isNotBlank() }
                ?: lockup?.optString("contentId")?.takeIf { it.isNotBlank() }
                ?: continue
            val lockupMeta = lockup?.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
            val title = extractText(
                video?.opt("title")
                    ?: lockupMeta?.opt("title")
            )
            if (title.isBlank()) continue

            val byline = video?.optJSONObject("shortBylineText")
                ?: video?.optJSONObject("ownerText")
                ?: video?.optJSONObject("longBylineText")
            var channelName = extractText(byline)
            var channelId = ""
            val bylineRuns = byline?.optJSONArray("runs")
            if (bylineRuns != null) {
                for (i in 0 until bylineRuns.length()) {
                    val browseId = bylineRuns.optJSONObject(i)
                        ?.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("browseEndpoint")
                        ?.optString("browseId")
                    if (!browseId.isNullOrBlank()) {
                        channelId = browseId
                        break
                    }
                }
            }

            if (channelName.isBlank() && lockupMeta != null) {
                val metaRows = lockupMeta.optJSONObject("metadata")
                    ?.optJSONObject("contentMetadataViewModel")
                    ?.optJSONArray("metadataRows")
                val firstRowText = metaRows?.optJSONObject(0)?.optJSONArray("metadataParts")
                    ?.optJSONObject(0)?.optJSONObject("text")
                channelName = extractText(firstRowText)
            }

            val videoThumbList = mutableListOf<Triple<String, Int, Int>>()
            run {
                val arr = video?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val url = obj.optString("url")
                        val w = obj.optInt("width", 0)
                        val h = obj.optInt("height", 0)
                        if (url.isNotBlank()) videoThumbList.add(Triple(url, w, h))
                    }
                }
                val sources = lockup?.optJSONObject("contentImage")?.optJSONObject("thumbnailViewModel")
                    ?.optJSONObject("image")?.optJSONArray("sources")
                if (sources != null) {
                    for (i in 0 until sources.length()) {
                        val obj = sources.optJSONObject(i) ?: continue
                        val url = obj.optString("url")
                        val w = obj.optInt("width", 0)
                        val h = obj.optInt("height", 0)
                        if (url.isNotBlank()) videoThumbList.add(Triple(url, w, h))
                    }
                }
            }
            val bestThumbnail = com.hamp.vid.domain.MediaSelection.pickBestThumbnailCandidate(videoThumbList)
            val thumbnailUrl = bestThumbnail?.first ?: "https://i.ytimg.com/vi/$id/mqdefault.jpg"
            val hasVerticalThumb = bestThumbnail != null &&
                bestThumbnail.second > 0 && bestThumbnail.third > bestThumbnail.second

            val avatarCandidates = buildList {
                val rendererArr = video?.optJSONObject("channelThumbnailSupportedRenderers")
                    ?.optJSONObject("channelThumbnailWithLinkRenderer")
                    ?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                if (rendererArr != null) {
                    for (i in 0 until rendererArr.length()) {
                        val obj = rendererArr.optJSONObject(i) ?: continue
                        val url = obj.optString("url")
                        if (url.isNotBlank()) add(url to obj.optInt("width", 0))
                    }
                }
                val lockupArr = lockupMeta?.optJSONObject("image")
                    ?.optJSONObject("decoratedAvatarViewModel")
                    ?.optJSONObject("avatar")
                    ?.optJSONObject("avatarViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("sources")
                if (lockupArr != null) {
                    for (i in 0 until lockupArr.length()) {
                        val obj = lockupArr.optJSONObject(i) ?: continue
                        val url = obj.optString("url")
                        if (url.isNotBlank()) add(url to obj.optInt("width", 0))
                    }
                }
            }
            val channelAvatarUrl = com.hamp.vid.domain.MediaSelection.pickBestThumbnailUrl(avatarCandidates).orEmpty()

            val lockupOverlays = lockup?.optJSONObject("contentImage")
                ?.optJSONObject("thumbnailViewModel")
                ?.optJSONArray("overlays")
            var lockupDuration: String? = null
            var hasLockupShortsOverlay = false
            if (lockupOverlays != null) {
                for (i in 0 until lockupOverlays.length()) {
                    val badges = lockupOverlays.optJSONObject(i)
                        ?.optJSONObject("thumbnailBottomOverlayViewModel")
                        ?.optJSONArray("badges") ?: continue
                    for (j in 0 until badges.length()) {
                        val badgeVm = badges.optJSONObject(j)
                            ?.optJSONObject("thumbnailBadgeViewModel") ?: continue
                        val badgeText = badgeVm.optString("text").trim()
                        val badgeStyle = badgeVm.optString("badgeStyle")
                        if (badgeStyle.contains("SHORTS", ignoreCase = true) ||
                            badgeText.equals("SHORTS", ignoreCase = true)
                        ) {
                            hasLockupShortsOverlay = true
                        } else if (lockupDuration == null && badgeText.contains(':')) {
                            lockupDuration = badgeText
                        }
                    }
                }
            }

            val hasReelEndpoint = video?.optJSONObject("navigationEndpoint")?.has("reelWatchEndpoint") == true ||
                lockup?.optJSONObject("rendererContext")?.optJSONObject("commandContext")
                    ?.optJSONObject("onTap")?.optJSONObject("innertubeCommand")
                    ?.has("reelWatchEndpoint") == true
            val hasShortsOverlay = hasLockupShortsOverlay || video?.optJSONArray("thumbnailOverlays")?.let { overlays ->
                var found = false
                for (i in 0 until overlays.length()) {
                    val style = overlays.optJSONObject(i)
                        ?.optJSONObject("thumbnailOverlayTimeStatusRenderer")
                        ?.optString("style")
                    if (style.equals("SHORTS", ignoreCase = true)) {
                        found = true
                        break
                    }
                }
                found
            } == true
            val isShort = com.hamp.vid.domain.MediaSelection.isShortCandidate(
                title = title,
                explicitShort = hasReelEndpoint || hasShortsOverlay,
                isVerticalThumbnail = hasVerticalThumb
            )

            val lockupMetaRows = lockupMeta?.optJSONObject("metadata")
                ?.optJSONObject("contentMetadataViewModel")
                ?.optJSONArray("metadataRows")
            val lockupStatTexts = buildList {
                if (lockupMetaRows != null) {
                    for (rowIdx in 1 until lockupMetaRows.length()) {
                        val parts = lockupMetaRows.optJSONObject(rowIdx)?.optJSONArray("metadataParts") ?: continue
                        for (pIdx in 0 until parts.length()) {
                            val text = extractText(parts.optJSONObject(pIdx)?.optJSONObject("text"))
                            if (text.isNotBlank()) add(text)
                        }
                    }
                }
            }
            val (lockupViews, lockupPublished) = com.hamp.vid.domain.MediaSelection.parseLockupStats(lockupStatTexts)

            val views = extractText(video?.opt("viewCountText") ?: video?.opt("shortViewCountText"))
                .ifBlank { lockupViews.orEmpty() }
            val duration = extractText(video?.opt("lengthText")).takeIf { it.isNotBlank() }
                ?: lockupDuration
            val publishedAt = extractText(video?.opt("publishedTimeText"))
                .ifBlank { lockupPublished.orEmpty() }

            videos[id] = LiveVideo(
                id = id,
                title = title,
                description = "",
                channel = channelName,
                channelId = channelId,
                publishedAt = publishedAt,
                thumbnail = thumbnailUrl,
                watchUrl = if (isShort) {
                    "https://www.youtube.com/shorts/$id"
                } else {
                    "https://www.youtube.com/watch?v=$id"
                },
                views = views.takeIf { it.isNotBlank() },
                duration = duration,
                isShort = isShort,
                channelAvatar = channelAvatarUrl
            )
        }

        if (!recognized || (videos.isEmpty() && unreadableCards)) {
            throw IllegalStateException("The browse response format could not be read.")
        }
        return videos.values.toList()
    }

    private fun parseReelItem(reel: JSONObject): LiveVideo? {
        val id = reel.optString("videoId").takeIf { it.isNotBlank() }
            ?: reel.optJSONObject("navigationEndpoint")
                ?.optJSONObject("reelWatchEndpoint")
                ?.optString("videoId")
                ?.takeIf { it.isNotBlank() }
            ?: return null

        val title = extractText(reel.opt("headline"))
            .ifBlank { extractText(reel.opt("title")) }
            .ifBlank { reel.optJSONObject("accessibility")?.optJSONObject("accessibilityData")?.optString("label").orEmpty() }
            .trim()
        if (title.isBlank()) return null

        val views = extractText(reel.opt("viewCountText"))
        val channelName = extractText(
            reel.opt("shortBylineText")
                ?: reel.opt("ownerText")
                ?: reel.opt("longBylineText")
        )
        val thumbCandidates = mutableListOf<Triple<String, Int, Int>>()
        val thumbArr = reel.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        if (thumbArr != null) {
            for (i in 0 until thumbArr.length()) {
                val obj = thumbArr.optJSONObject(i) ?: continue
                val url = obj.optString("url")
                if (url.isNotBlank()) {
                    thumbCandidates.add(Triple(url, obj.optInt("width", 0), obj.optInt("height", 0)))
                }
            }
        }
        val bestThumb = com.hamp.vid.domain.MediaSelection.pickBestThumbnailCandidate(
            thumbCandidates,
            preferVertical = true
        )?.first
            ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"

        return LiveVideo(
            id = id,
            title = title,
            description = "",
            channel = channelName,
            channelId = "",
            publishedAt = "",
            thumbnail = bestThumb,
            watchUrl = "https://www.youtube.com/shorts/$id",
            views = views.takeIf { it.isNotBlank() },
            duration = null,
            isShort = true,
            channelAvatar = ""
        )
    }

    private fun parseShortsLockup(shortVm: JSONObject): LiveVideo? {
        val onTapReel = shortVm.optJSONObject("onTap")
            ?.optJSONObject("innertubeCommand")
            ?.optJSONObject("reelWatchEndpoint")
        val inlineReel = shortVm.optJSONObject("inlinePlayerData")
            ?.optJSONObject("onVisible")
            ?.optJSONObject("innertubeCommand")
            ?.optJSONObject("reelWatchEndpoint")
        val entityIdRaw = shortVm.optString("entityId").trim()
        val idFromEntity = entityIdRaw
            .removePrefix("shorts-shelf-item-")
            .takeIf { entityIdRaw.startsWith("shorts-shelf-item-") && it.isNotBlank() }

        val id = onTapReel?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: inlineReel?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: idFromEntity
            ?: return null

        val overlayMeta = shortVm.optJSONObject("overlayMetadata")
        val primaryText = extractText(overlayMeta?.opt("primaryText"))
        val secondaryText = extractText(overlayMeta?.opt("secondaryText"))
        val accessibilityText = shortVm.optString("accessibilityText")
        val title = primaryText.ifBlank {
            accessibilityText.substringBefore(",").trim()
        }
        if (title.isBlank()) return null

        val thumbCandidates = mutableListOf<Triple<String, Int, Int>>()
        val directSources = shortVm.optJSONObject("thumbnail")?.optJSONArray("sources")
        val vmSources = shortVm.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("image")
            ?.optJSONArray("sources")
            ?: shortVm.optJSONObject("thumbnailViewModel")
                ?.optJSONObject("image")
                ?.optJSONArray("sources")
        val reelThumbs = onTapReel?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        for (arr in listOfNotNull(directSources, vmSources, reelThumbs)) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val url = obj.optString("url")
                if (url.isNotBlank()) {
                    thumbCandidates.add(Triple(url, obj.optInt("width", 0), obj.optInt("height", 0)))
                }
            }
        }
        val bestThumb = com.hamp.vid.domain.MediaSelection.pickBestThumbnailCandidate(
            thumbCandidates,
            preferVertical = true
        )?.first
            ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"

        return LiveVideo(
            id = id,
            title = title,
            description = "",
            channel = "",
            channelId = "",
            publishedAt = "",
            thumbnail = bestThumb,
            watchUrl = "https://www.youtube.com/shorts/$id",
            views = secondaryText.takeIf { it.isNotBlank() },
            duration = null,
            isShort = true,
            channelAvatar = ""
        )
    }

    suspend fun extractBrowse(
        client: InnerTubeClient,
        browseId: String = "FEwhat_to_watch",
        params: String? = null,
        region: String = InnerTubeConstants.defaultRegion(),
        language: String = InnerTubeConstants.defaultLanguage()
    ): List<LiveVideo> {
        val payload = JSONObject().put("browseId", browseId)
        if (!params.isNullOrBlank()) payload.put("params", params)
        var parsed: List<LiveVideo> = emptyList()
        client.postWithCascade(
            endpoint = "browse",
            bodyBuilder = { payload },
            clientOrder = listOf(InnerTubeConstants.WEB, InnerTubeConstants.MWEB),
            region = region,
            language = language
        ) { response, _ ->
            val items = withContext(Dispatchers.Default) {
                runCatching { parseBrowseResponse(response) }.getOrNull()
            } ?: return@postWithCascade false
            if (items.isEmpty()) return@postWithCascade false
            parsed = items
            true
        }
        return parsed
    }

    suspend fun extractSearch(
        client: InnerTubeClient,
        query: String,
        region: String = InnerTubeConstants.defaultRegion(),
        language: String = InnerTubeConstants.defaultLanguage()
    ): List<LiveVideo> {
        val normalized = query.trim()
        if (normalized.length < 2) return emptyList()
        var parsed: List<LiveVideo> = emptyList()
        client.postWithCascade(
            endpoint = "search",
            bodyBuilder = { JSONObject().put("query", normalized) },
            clientOrder = listOf(InnerTubeConstants.ANDROID, InnerTubeConstants.WEB),
            region = region,
            language = language
        ) { response, _ ->
            val items = withContext(Dispatchers.Default) {
                val contents = response.optJSONObject("contents")
                val primary = contents?.optJSONObject("twoColumnSearchResultsRenderer")
                    ?.optJSONObject("primaryContents")
                    ?: contents
                runCatching {
                    parseBrowseResponse(JSONObject().put("contents", primary))
                }.getOrNull()
            } ?: return@postWithCascade false
            if (items.isEmpty()) return@postWithCascade false
            parsed = items
            true
        }
        return parsed
    }

    internal fun parseChannelProfile(
        response: JSONObject,
        fallbackChannelId: String,
        fallbackTitle: String = "",
        fallbackAvatar: String = ""
    ): ChannelProfile {
        val meta = response.optJSONObject("metadata")?.optJSONObject("channelMetadataRenderer")
        val header = response.optJSONObject("header")
        val c4 = header?.optJSONObject("c4TabbedHeaderRenderer")
        val pageHeader = header?.optJSONObject("pageHeaderRenderer")
        val pageVm = pageHeader?.optJSONObject("content")?.optJSONObject("pageHeaderViewModel")

        val resolvedId = meta?.optString("externalId")?.takeIf { it.isNotBlank() }
            ?: c4?.optString("channelId")?.takeIf { it.isNotBlank() }
            ?: fallbackChannelId
        val title = meta?.optString("title")?.takeIf { it.isNotBlank() }
            ?: extractText(c4?.opt("title")).takeIf { it.isNotBlank() }
            ?: extractText(pageHeader?.opt("pageTitle")).takeIf { it.isNotBlank() }
            ?: fallbackTitle.ifBlank { "Channel" }
        val description = meta?.optString("description")?.trim().orEmpty()
        val avatarUrl = pickLargestThumbnailUrl(meta?.optJSONObject("avatar")?.optJSONArray("thumbnails"))
            .ifBlank { pickLargestThumbnailUrl(c4?.optJSONObject("avatar")?.optJSONArray("thumbnails")) }
            .ifBlank {
                pickLargestThumbnailUrl(
                    pageVm?.optJSONObject("image")
                        ?.optJSONObject("decoratedAvatarViewModel")
                        ?.optJSONObject("avatar")
                        ?.optJSONObject("avatarViewModel")
                        ?.optJSONObject("image")
                        ?.optJSONArray("sources")
                )
            }
            .ifBlank { fallbackAvatar }
        val bannerUrl = pickLargestThumbnailUrl(c4?.optJSONObject("banner")?.optJSONArray("thumbnails"))
            .ifBlank {
                pickLargestThumbnailUrl(
                    pageVm?.optJSONObject("banner")
                        ?.optJSONObject("imageBannerViewModel")
                        ?.optJSONObject("image")
                        ?.optJSONArray("sources")
                )
            }
        val subscriberText = extractText(c4?.opt("subscriberCountText")).ifBlank {
            extractPageHeaderSubscriberText(pageVm)
        }
        return ChannelProfile(
            channelId = resolvedId,
            title = title,
            avatarUrl = normalizeThumbUrl(avatarUrl),
            bannerUrl = normalizeThumbUrl(bannerUrl),
            subscriberText = subscriberText,
            description = description
        )
    }

    private fun extractPageHeaderSubscriberText(pageVm: JSONObject?): String {
        val rows = pageVm?.optJSONObject("metadata")
            ?.optJSONObject("contentMetadataViewModel")
            ?.optJSONArray("metadataRows")
            ?: return ""
        for (i in 0 until rows.length()) {
            val parts = rows.optJSONObject(i)?.optJSONArray("metadataParts") ?: continue
            for (j in 0 until parts.length()) {
                val text = extractText(parts.optJSONObject(j)?.opt("text"))
                if (text.contains("subscriber", ignoreCase = true)) return text
            }
        }
        return ""
    }

    private fun pickLargestThumbnailUrl(arr: JSONArray?): String {
        if (arr == null || arr.length() == 0) return ""
        var bestUrl = ""
        var bestWidth = -1
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val url = item.optString("url").takeIf { it.isNotBlank() } ?: continue
            val width = item.optInt("width", 0)
            if (width >= bestWidth) {
                bestWidth = width
                bestUrl = url
            }
        }
        return bestUrl
    }

    private fun normalizeThumbUrl(url: String): String = when {
        url.startsWith("//") -> "https:$url"
        else -> url
    }

    suspend fun extractChannelPage(
        client: InnerTubeClient,
        channelId: String,
        tab: ChannelTab = ChannelTab.VIDEOS,
        fallbackTitle: String = "",
        fallbackAvatar: String = "",
        region: String = InnerTubeConstants.defaultRegion(),
        language: String = InnerTubeConstants.defaultLanguage()
    ): ChannelFeedResult {
        val cleanId = channelId.trim()
        require(cleanId.isNotBlank()) { "Channel ID is required." }
        var profile = ChannelProfile(
            channelId = cleanId,
            title = fallbackTitle.ifBlank { "Channel" },
            avatarUrl = fallbackAvatar
        )
        var parsedItems: List<LiveVideo> = emptyList()
        val payload = JSONObject()
            .put("browseId", cleanId)
            .put("params", tab.browseParams)

        client.postWithCascade(
            endpoint = "browse",
            bodyBuilder = { payload },
            clientOrder = listOf(InnerTubeConstants.WEB, InnerTubeConstants.MWEB),
            region = region,
            language = language
        ) { response, _ ->
            val result = withContext(Dispatchers.Default) {
                val p = runCatching {
                    parseChannelProfile(response, cleanId, fallbackTitle, fallbackAvatar)
                }.getOrNull() ?: profile
                val items = runCatching { parseBrowseResponse(response) }.getOrNull().orEmpty()
                p to items
            }
            profile = result.first
            parsedItems = result.second
            result.second.isNotEmpty() || result.first.title != "Channel"
        }

        val filledItems = parsedItems.map { item ->
            item.copy(
                channelId = item.channelId.ifBlank { profile.channelId },
                channel = item.channel.ifBlank { profile.title },
                channelAvatar = item.channelAvatar.ifBlank { profile.avatarUrl }
            )
        }
        val shortsList = if (tab == ChannelTab.SHORTS) {
            filledItems.map { it.copy(isShort = true) }
        } else {
            filledItems.filter { it.isShort }
        }
        val videosList = if (tab == ChannelTab.VIDEOS) {
            filledItems.filterNot { it.isShort }.ifEmpty { filledItems }
        } else {
            emptyList()
        }
        return ChannelFeedResult(
            profile = profile,
            videos = videosList,
            shorts = shortsList
        )
    }
}
