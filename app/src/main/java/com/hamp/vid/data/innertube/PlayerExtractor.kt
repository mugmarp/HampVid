package com.hamp.vid.data.innertube

import android.util.Log
import com.hamp.vid.data.captions.CaptionsService
import com.hamp.vid.domain.CommentSort
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.DownloadFormat
import com.hamp.vid.domain.LiveComment
import com.hamp.vid.domain.LiveCommentsResponse
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.LiveVideoDetails
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.PlaybackSource
import com.hamp.vid.domain.ResolutionPurpose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

object PlayerExtractor {

    private const val TAG = "PlayerExtractor"
    private val VIDEO_ID_REGEX = Regex("""^[\w-]{6,20}$""")

    data class SabrOnlyDiagnostic(
        val detectionCount: Int = 0,
        val clients: Set<String> = emptySet(),
        val lastClient: String? = null,
        val lastHasUstreamerConfig: Boolean = false
    )

    private val sabrOnlyLock = Any()
    private var sabrOnlyCount: Int = 0
    private val sabrOnlyClients: LinkedHashSet<String> = linkedSetOf()
    private var sabrOnlyLastClient: String? = null
    private var sabrOnlyLastHasUstreamerConfig: Boolean = false

    fun sabrOnlyDiagnostic(): SabrOnlyDiagnostic = synchronized(sabrOnlyLock) {
        SabrOnlyDiagnostic(
            detectionCount = sabrOnlyCount,
            clients = sabrOnlyClients.toSet(),
            lastClient = sabrOnlyLastClient,
            lastHasUstreamerConfig = sabrOnlyLastHasUstreamerConfig
        )
    }

    internal fun resetSabrOnlyDiagnostic() = synchronized(sabrOnlyLock) {
        sabrOnlyCount = 0
        sabrOnlyClients.clear()
        sabrOnlyLastClient = null
        sabrOnlyLastHasUstreamerConfig = false
    }

    internal fun isSabrOnlyStreamingData(streaming: JSONObject?): Boolean {
        if (streaming == null) return false
        if (streaming.optString("serverAbrStreamingUrl").isBlank()) return false
        val hasStandardStreams = streaming.optString("hlsManifestUrl").isNotBlank() ||
            (streaming.optJSONArray("formats")?.length() ?: 0) > 0 ||
            (streaming.optJSONArray("adaptiveFormats")?.length() ?: 0) > 0
        return !hasStandardStreams
    }

    private fun hasCipherOrNParamFormat(streaming: JSONObject): Boolean {
        val arrays = listOfNotNull(
            streaming.optJSONArray("formats"),
            streaming.optJSONArray("adaptiveFormats")
        )
        for (arr in arrays) {
            for (i in 0 until arr.length()) {
                val fmt = arr.optJSONObject(i) ?: continue
                if (fmt.optString("signatureCipher").isNotBlank() ||
                    fmt.optString("cipher").isNotBlank()
                ) {
                    return true
                }
                val directUrl = fmt.optString("url")
                if (directUrl.contains("?n=") || directUrl.contains("&n=")) {
                    return true
                }
            }
        }
        return false
    }

    internal fun hasUstreamerConfig(response: JSONObject, streaming: JSONObject?): Boolean {
        if (!streaming?.optString("videoPlaybackUstreamerConfig").isNullOrBlank()) return true
        return !response.optJSONObject("playerConfig")
            ?.optJSONObject("mediaCommonConfig")
            ?.optJSONObject("mediaUstreamerRequestConfig")
            ?.optString("videoPlaybackUstreamerConfig")
            .isNullOrBlank()
    }

    internal fun recordSabrOnlyDetection(
        clientName: String,
        hasUstreamerConfig: Boolean
    ): SabrOnlyDiagnostic {
        val snapshot = synchronized(sabrOnlyLock) {
            sabrOnlyCount += 1
            sabrOnlyClients.add(clientName)
            sabrOnlyLastClient = clientName
            sabrOnlyLastHasUstreamerConfig = hasUstreamerConfig
            SabrOnlyDiagnostic(
                detectionCount = sabrOnlyCount,
                clients = sabrOnlyClients.toSet(),
                lastClient = sabrOnlyLastClient,
                lastHasUstreamerConfig = sabrOnlyLastHasUstreamerConfig
            )
        }
        Log.w(
            TAG,
            "SABR-only streamingData detected (client=$clientName, ustreamerConfig=$hasUstreamerConfig, count=${snapshot.detectionCount})"
        )
        return snapshot
    }

    fun classifyLiveState(response: JSONObject): LiveState {
        val details = response.optJSONObject("videoDetails")
        val broadcast = response.optJSONObject("microformat")
            ?.optJSONObject("playerMicroformatRenderer")
            ?.optJSONObject("liveBroadcastDetails")

        if (broadcast?.optBoolean("isLiveNow", false) == true || details?.optBoolean("isLive", false) == true) {
            return LiveState.LIVE
        }
        if (details?.optBoolean("isUpcoming", false) == true) return LiveState.UPCOMING
        if (details?.optBoolean("isPostLiveDvr", false) == true) return LiveState.ENDED
        val endTs = broadcast?.optString("endTimestamp")
        if (!endTs.isNullOrBlank()) return LiveState.ENDED
        if (details?.optBoolean("isLiveContent", false) == true) return LiveState.UNKNOWN
        return if (details != null && details.has("isLiveContent") && !details.optBoolean("isLiveContent")) {
            LiveState.VOD
        } else {
            LiveState.UNKNOWN
        }
    }

    internal val defaultPlayerClientOrder: List<InnerTubeClientConfig> = listOf(
        InnerTubeConstants.ANDROID_VR,
        InnerTubeConstants.VISIONOS,
        InnerTubeConstants.MWEB,
        InnerTubeConstants.TVHTML5,
        InnerTubeConstants.IOS,
        InnerTubeConstants.ANDROID,
        InnerTubeConstants.WEB_SAFARI,
        InnerTubeConstants.WEB
    )

    internal fun selectClientOrder(excludeClients: Set<String>): List<InnerTubeClientConfig> {
        if (excludeClients.isEmpty()) return defaultPlayerClientOrder
        val normalized = excludeClients.map { it.trim().uppercase() }.toSet()
        return defaultPlayerClientOrder
            .filterNot {
                it.clientName.uppercase() in normalized ||
                    it.diagnosticName.uppercase() in normalized
            }
            .ifEmpty { defaultPlayerClientOrder }
    }

    internal fun selectLoginRetryClientOrder(excludeClients: Set<String>): List<InnerTubeClientConfig> {
        val base = selectClientOrder(excludeClients)
        return base
            .filter { it.isWebLike }
            .distinctBy { it.clientName }
            .ifEmpty { base.distinctBy { it.clientName } }
    }

    suspend fun extractPlayer(
        client: InnerTubeClient,
        videoId: String,
        purpose: ResolutionPurpose = ResolutionPurpose.PLAYBACK,
        poTokenProvider: PoTokenProvider? = null,
        region: String = InnerTubeConstants.defaultRegion(),
        language: String = InnerTubeConstants.defaultLanguage(),
        excludeClients: Set<String> = emptySet()
    ): LiveVideoDetails {
        require(VIDEO_ID_REGEX.matches(videoId)) { "Invalid YouTube video ID format." }

        var candidates: List<PlaybackSource> = emptyList()
        var partialResponse: JSONObject? = null
        var partialCandidates: List<PlaybackSource> = emptyList()
        var partialScore = 0
        var partialHeaders: Map<String, String> = emptyMap()
        var captionHeaders: Map<String, String> = emptyMap()
        var fallbackCaptionTracks: List<com.hamp.vid.domain.CaptionTrack> = emptyList()
        var hadUnresolvedCipherOrN = false

        var bootstrap = client.cachedBootstrapSnapshot()
        if (!bootstrap.playerId.isNullOrBlank()) {
            poTokenProvider?.updatePlayerIdHint(bootstrap.playerId)
        }
        val cpn = InnerTubeConstants.generateCpn()
        val poTokensByVisitor = mutableMapOf<String, PoTokenBundle?>()
        val poTokensByClient = mutableMapOf<String, PoTokenBundle?>()

        suspend fun ensureWebBootstrap(): InnerTubeBootstrap {
            val current = client.cachedBootstrapSnapshot()
            val resolved = if (
                !current.apiKey.isNullOrBlank() &&
                !current.visitorData.isNullOrBlank() &&
                !current.playerId.isNullOrBlank()
            ) {
                current
            } else {
                client.ensureBootstrap(region = region, language = language, includePlayerId = true)
            }
            bootstrap = resolved
            if (!resolved.playerId.isNullOrBlank()) {
                poTokenProvider?.updatePlayerIdHint(resolved.playerId)
            }
            return resolved
        }

        suspend fun resolvePoTokensForVisitor(attemptVisitor: String?): PoTokenBundle? {
            if (poTokenProvider == null) return null
            val webBoot = ensureWebBootstrap()
            val resolvedVisitor = attemptVisitor?.takeIf { it.isNotBlank() }
                ?: client.currentWebVisitorData()
                ?: webBoot.visitorData
            val key = resolvedVisitor.orEmpty()
            if (poTokensByVisitor.containsKey(key)) {
                return poTokensByVisitor[key]
            }
            val bundle = poTokenProvider.getTokens(
                visitorData = resolvedVisitor,
                videoId = videoId,
                apiKey = webBoot.apiKey,
                region = region
            )
            poTokensByVisitor[key] = bundle
            return bundle
        }

        suspend fun runCascadeAttempt(clientOrder: List<InnerTubeClientConfig>): JSONObject = client.postWithVisitorCascade(
            endpoint = "player",
            bodyBuilder = { config, attemptVisitor ->
                val (sts, tokens) = if (config.isWebLike) {
                    val webBoot = ensureWebBootstrap()
                    coroutineScope {
                        val stsDeferred = async {
                            webBoot.sts ?: CipherDecipherer.getSignatureTimestamp(client.httpClient, webBoot.playerId)
                        }
                        val tokensDeferred = async {
                            resolvePoTokensForVisitor(attemptVisitor)
                        }
                        stsDeferred.await() to tokensDeferred.await()
                    }
                } else {
                    null to null
                }
                if (config.isWebLike) {
                    poTokensByClient[config.diagnosticName] = tokens
                }
                JSONObject().apply {
                    put("videoId", videoId)
                    put("cpn", cpn)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                    if (config.isWebLike || sts != null) {
                        val cpc = JSONObject().apply {
                            if (config.isWebLike) put("html5Preference", "HTML5_PREF_WANTS")
                            if (sts != null) put("signatureTimestamp", sts)
                        }
                        put("playbackContext", JSONObject().put("contentPlaybackContext", cpc))
                    }
                    val playerPot = tokens?.playerPoToken?.takeIf { it.isNotBlank() }
                    if (config.isWebLike && playerPot != null) {
                        put(
                            "serviceIntegrityDimensions",
                            JSONObject().put("poToken", playerPot)
                        )
                    }
                }
            },
            clientOrder = clientOrder,
            region = region,
            awaitVisitorBootstrap = false,
            awaitVisitorForClient = { it.isWebLike },
            onWebSessionInvalidated = {
                poTokenProvider?.invalidateSession()
                poTokensByVisitor.clear()
                poTokensByClient.clear()
            },
            language = language
        ) { res, clientConfig, attemptVisitor ->
            val status = res.optJSONObject("playabilityStatus")?.optString("status")
            val activePoToken = if (clientConfig.isWebLike) {
                val bundle = poTokensByClient[clientConfig.diagnosticName]
                bundle?.streamingPoToken ?: bundle?.playerPoToken
            } else {
                null
            }
            val streamHeaders = buildMap {
                put("User-Agent", clientConfig.userAgent)
                put("Accept-Language", InnerTubeConstants.buildAcceptLanguage(language, region))
                val resolvedVis = attemptVisitor?.takeIf { it.isNotBlank() }
                    ?: if (clientConfig.isWebLike) client.currentWebVisitorData() else null
                if (!resolvedVis.isNullOrBlank()) {
                    put("X-Goog-Visitor-Id", resolvedVis)
                }
                if (clientConfig.isWebLike) {
                    clientConfig.originUrl?.let { put("Origin", it) }
                    clientConfig.refererUrl?.let { put("Referer", it) }
                }
            }
            val localCaptionHeaders = if (!activePoToken.isNullOrBlank()) {
                streamHeaders + (CaptionsService.HEADER_PO_TOKEN to activePoToken)
            } else {
                streamHeaders
            }
            if (status == "OK" && fallbackCaptionTracks.isEmpty()) {
                val attemptCaptions = res.optJSONObject("captions")
                    ?.optJSONObject("playerCaptionsTracklistRenderer")
                    ?.optJSONArray("captionTracks")
                val normalizedAttemptCaptions = CaptionsService.normalizeCaptionTracks(attemptCaptions, localCaptionHeaders)
                if (normalizedAttemptCaptions.isNotEmpty()) {
                    fallbackCaptionTracks = normalizedAttemptCaptions
                }
            }

            val streaming = res.optJSONObject("streamingData")
            val hasStreams = streaming != null && (
                streaming.optString("hlsManifestUrl").isNotBlank() ||
                    (streaming.optJSONArray("formats")?.length() ?: 0) > 0 ||
                    (streaming.optJSONArray("adaptiveFormats")?.length() ?: 0) > 0
                )
            if (!hasStreams && isSabrOnlyStreamingData(streaming)) {
                recordSabrOnlyDetection(
                    clientName = clientConfig.diagnosticName,
                    hasUstreamerConfig = hasUstreamerConfig(res, streaming)
                )
            }
            if (status != "OK" || !hasStreams) return@postWithVisitorCascade false

            val resolved = CipherDecipherer.extractPlaybackCandidates(
                httpClient = client.httpClient,
                streamingData = streaming,
                playerResponse = res,
                playerIdHint = bootstrap.playerId,
                poToken = activePoToken
            )
            val sources = resolved.map { src ->
                src.copy(
                    headers = streamHeaders + src.headers,
                    clientName = clientConfig.diagnosticName
                )
            }.filter { MediaSelection.isFreshRemoteSource(it) }
            if (sources.isEmpty() && hasCipherOrNParamFormat(streaming)) {
                hadUnresolvedCipherOrN = true
            }

            val hasPairedAdaptive = sources.any { it.contentType == ContentType.ADAPTIVE_VIDEO } &&
                sources.any { it.contentType == ContentType.AUDIO }
            val hasHls = sources.any { it.contentType == ContentType.HLS }
            val hasHdProgressive = sources.any {
                it.contentType == ContentType.PROGRESSIVE && (it.height ?: 0) > 360
            }
            val mp4Options = if (purpose == ResolutionPurpose.DOWNLOAD_VIDEO) {
                MediaSelection.buildDownloadFormatOptions(sources, DownloadFormat.MP4)
            } else {
                emptyList()
            }
            val audioOptions = if (purpose == ResolutionPurpose.DOWNLOAD_AUDIO) {
                MediaSelection.buildDownloadFormatOptions(sources, DownloadFormat.AUDIO)
            } else {
                emptyList()
            }
            val hasRichMp4Downloads = mp4Options.size >= 2 && mp4Options.any { (it.height ?: 0) > 360 || it.requiresMux }
            val hasRichAudioDownloads = audioOptions.size >= 2
            val satisfiesPurpose = when (purpose) {
                // Keep searching past degraded <=360p progressive-only (e.g. itag=18) so other clients can supply HD/DASH/captions.
                ResolutionPurpose.PLAYBACK -> hasHls || hasPairedAdaptive || hasHdProgressive
                ResolutionPurpose.DOWNLOAD_AUDIO -> hasRichAudioDownloads
                ResolutionPurpose.DOWNLOAD_VIDEO -> hasRichMp4Downloads
            }

            if (satisfiesPurpose) {
                captionHeaders = localCaptionHeaders
                candidates = sources
                true
            } else {
                val score = when (purpose) {
                    ResolutionPurpose.DOWNLOAD_VIDEO -> {
                        val maxHeight = mp4Options.maxOfOrNull { it.height ?: 0 } ?: 0
                        val hasMuxable = if (mp4Options.any { it.requiresMux }) 10 else 0
                        val audioCount = MediaSelection.buildDownloadFormatOptions(sources, DownloadFormat.AUDIO).size
                        mp4Options.size * 20 + hasMuxable + (maxHeight / 100) + audioCount
                    }
                    ResolutionPurpose.DOWNLOAD_AUDIO -> {
                        val containerCount = audioOptions.map { it.extension }.distinct().size
                        val mp4Count = MediaSelection.buildDownloadFormatOptions(sources, DownloadFormat.MP4).size
                        audioOptions.size * 20 + containerCount * 8 + mp4Count
                    }
                    ResolutionPurpose.PLAYBACK -> {
                        (if (hasHls || hasPairedAdaptive || hasHdProgressive) 6 else 0) +
                            (if (sources.any { it.contentType == ContentType.PROGRESSIVE }) 4 else 0) +
                            (if (sources.any { it.contentType == ContentType.ADAPTIVE_VIDEO }) 2 else 0) +
                            (if (sources.any { it.contentType == ContentType.AUDIO }) 1 else 0)
                    }
                }
                if (score > partialScore) {
                    partialResponse = res
                    partialCandidates = sources
                    partialScore = score
                    partialHeaders = localCaptionHeaders
                }
                false
            }
        }.data

        val response: JSONObject = try {
            runCascadeAttempt(selectClientOrder(excludeClients))
        } catch (error: InnerTubeCascadeException) {
            val saved = partialResponse
            if (saved != null) {
                candidates = partialCandidates
                captionHeaders = partialHeaders
                saved
            } else {
                val activeClients = selectClientOrder(excludeClients)
                val webLikeNames = activeClients
                    .filter { it.isWebLike }
                    .flatMap { listOf(it.clientName, it.diagnosticName) }
                    .toSet()
                val hadWebLoginRequired = error.attempts.any {
                    it.playabilityStatus == "LOGIN_REQUIRED" && it.client in webLikeNames
                }
                if (hadWebLoginRequired) {
                    client.invalidateWebSession(region)
                    poTokenProvider?.invalidateSession()
                    poTokensByVisitor.clear()
                    poTokensByClient.clear()
                    try {
                        // Only web-like clients use invalidated visitorData/PoTokens; avoid re-hitting native clients.
                        runCascadeAttempt(selectLoginRetryClientOrder(excludeClients))
                    } catch (retryError: InnerTubeCascadeException) {
                        val retrySaved = partialResponse
                        if (retrySaved != null) {
                            candidates = partialCandidates
                            captionHeaders = partialHeaders
                            retrySaved
                        } else {
                            val extra = buildList {
                                if (hadUnresolvedCipherOrN) {
                                    add(
                                        InnerTubeAttemptFailure(
                                            client = "PLAYER_JS",
                                            message = "Stream formats required signature or n-param solving, but player.js failed to resolve them."
                                        )
                                    )
                                }
                                poTokenProvider?.lastErrorMessage()?.takeIf { it.isNotBlank() }?.let { bgErr ->
                                    add(InnerTubeAttemptFailure(client = "BOTGUARD", message = bgErr))
                                }
                            }
                            if (extra.isNotEmpty()) {
                                throw InnerTubeCascadeException(
                                    endpoint = retryError.endpoint,
                                    attempts = retryError.attempts + extra
                                )
                            }
                            throw retryError
                        }
                    }
                } else {
                    val extra = buildList {
                        if (hadUnresolvedCipherOrN) {
                            add(
                                InnerTubeAttemptFailure(
                                    client = "PLAYER_JS",
                                    message = "Stream formats required signature or n-param solving, but player.js failed to resolve them."
                                )
                            )
                        }
                        poTokenProvider?.lastErrorMessage()?.takeIf { it.isNotBlank() }?.let { bgErr ->
                            add(InnerTubeAttemptFailure(client = "BOTGUARD", message = bgErr))
                        }
                    }
                    if (extra.isNotEmpty()) {
                        throw InnerTubeCascadeException(
                            endpoint = error.endpoint,
                            attempts = error.attempts + extra
                        )
                    }
                    throw error
                }
            }
        }

        val details = response.optJSONObject("videoDetails") ?: JSONObject()
        val microformat = response.optJSONObject("microformat")?.optJSONObject("playerMicroformatRenderer")
        val lengthSec = (details.optString("lengthSeconds").takeIf { it.isNotBlank() }
            ?: microformat?.optString("lengthSeconds"))?.toIntOrNull() ?: 0
        val title = details.optString("title").takeIf { it.isNotBlank() }
            ?: microformat?.optJSONObject("title")?.optString("simpleText")?.takeIf { it.isNotBlank() }
            ?: "YouTube Video"
        val channel = details.optString("author").takeIf { it.isNotBlank() }
            ?: microformat?.optString("ownerChannelName")
            ?: ""
        val channelId = details.optString("channelId").takeIf { it.isNotBlank() }
            ?: microformat?.optString("ownerProfileUrl")
            ?: ""
        val description = CipherDecipherer.cleanText(
            details.optString("shortDescription").takeIf { it.isNotBlank() }
                ?: microformat?.optJSONObject("description")?.optString("simpleText")
        )
        val views = details.optString("viewCount").takeIf { it.isNotBlank() }
            ?: microformat?.optString("viewCount")?.takeIf { it.isNotBlank() }
            ?: "0"
        val publishedAt = microformat?.optString("publishDate")?.takeIf { it.isNotBlank() }
            ?: microformat?.optString("uploadDate")
            ?: ""
        val liveState = classifyLiveState(response)
        val rawCaptions = response.optJSONObject("captions")
            ?.optJSONObject("playerCaptionsTracklistRenderer")
            ?.optJSONArray("captionTracks")
        val rawStoryboardSpec = response.optJSONObject("storyboards")
            ?.let { sb ->
                sb.optJSONObject("playerStoryboardSpecRenderer")?.optString("spec")
                    ?.takeIf { it.isNotBlank() }
                    ?: sb.optJSONObject("playerLiveStoryboardSpecRenderer")?.optString("spec")
                        ?.takeIf { it.isNotBlank() }
            }
        val durationMs = lengthSec.toLong().coerceAtLeast(0L) * 1000L
        val storyboardSpec = MediaSelection.parseStoryboardSpec(rawStoryboardSpec, durationMs)
        val chapters = if (liveState != LiveState.LIVE) {
            MediaSelection.parseChaptersFromDescription(description, durationMs)
        } else {
            emptyList()
        }

        val thumbnailCandidates = buildList {
            val arr = details.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val url = obj.optString("url")
                    if (url.isNotBlank()) add(url to obj.optInt("width", 0))
                }
            }
            val mfArr = microformat?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            if (mfArr != null) {
                for (i in 0 until mfArr.length()) {
                    val obj = mfArr.optJSONObject(i) ?: continue
                    val url = obj.optString("url")
                    if (url.isNotBlank()) add(url to obj.optInt("width", 0))
                }
            }
        }
        val bestThumb = MediaSelection.pickBestThumbnailUrl(thumbnailCandidates)
            ?: "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"

        return LiveVideoDetails(
            id = videoId,
            title = title,
            description = description,
            channel = channel,
            channelId = channelId,
            publishedAt = publishedAt,
            thumbnail = bestThumb,
            watchUrl = "https://www.youtube.com/watch?v=$videoId",
            views = views,
            likes = "",
            duration = if (lengthSec > 0) CipherDecipherer.formatDuration(lengthSec) else null,
            durationSeconds = lengthSec,
            nativePlaybackCandidates = candidates,
            captionTracks = CaptionsService.normalizeCaptionTracks(rawCaptions, captionHeaders)
                .ifEmpty { fallbackCaptionTracks },
            livestream = liveState == LiveState.LIVE,
            liveState = liveState,
            provider = "innertube-direct",
            storyboardSpec = storyboardSpec,
            chapters = chapters
        )
    }

    data class WatchNextMetadata(
        val description: String = "",
        val likes: String = "",
        val relativeDateText: String = "",
        val dateText: String = "",
        val viewCountText: String = ""
    ) {
        val hasAny: Boolean
            get() = description.isNotBlank() ||
                likes.isNotBlank() ||
                relativeDateText.isNotBlank() ||
                dateText.isNotBlank() ||
                viewCountText.isNotBlank()
    }

    data class WatchNextResult(
        val relatedVideos: List<LiveVideo>,
        val comments: LiveCommentsResponse?,
        val commentsError: String? = null,
        val metadata: WatchNextMetadata? = null
    )

    suspend fun extractWatchNext(
        client: InnerTubeClient,
        videoId: String,
        region: String = InnerTubeConstants.defaultRegion(),
        language: String = InnerTubeConstants.defaultLanguage()
    ): WatchNextResult {
        require(VIDEO_ID_REGEX.matches(videoId)) { "Invalid YouTube video ID format." }
        var related: List<LiveVideo> = emptyList()
        var comments: LiveCommentsResponse? = null
        var metadata: WatchNextMetadata? = null

        runCatching {
            client.postWithCascade(
                endpoint = "next",
                bodyBuilder = { JSONObject().put("videoId", videoId) },
                clientOrder = listOf(InnerTubeConstants.WEB, InnerTubeConstants.MWEB),
                region = region,
                language = language
            ) { response, clientConfig ->
                val (rel, rawPage, parsedMeta) = withContext(Dispatchers.Default) {
                    Triple(
                        parseRelatedVideos(response).orEmpty(),
                        runCatching { parseCommentsPage(response) }.getOrNull(),
                        runCatching { parseWatchNextMetadata(response) }.getOrNull()
                    )
                }
                val resolvedComments = if (rawPage != null && rawPage.items.isEmpty() && rawPage.nextPage != null && !rawPage.disabled) {
                    val continued = runCatching {
                        client.post(
                            endpoint = "next",
                            body = JSONObject().put("continuation", rawPage.nextPage),
                            clientConfig = clientConfig,
                            region = region,
                            language = language
                        )
                    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                        .getOrNull()
                    val initial = continued?.let {
                        withContext(Dispatchers.Default) { runCatching { parseCommentsPage(it) }.getOrNull() }
                    }
                    initial?.copy(commentCount = initial.commentCount ?: rawPage.commentCount) ?: rawPage
                } else {
                    rawPage
                }
                if (parsedMeta != null && parsedMeta.hasAny) {
                    metadata = mergeWatchNextMetadata(metadata, parsedMeta)
                }
                if (rel.isEmpty() && resolvedComments == null && metadata == null) {
                    return@postWithCascade false
                }
                if (rel.isNotEmpty()) related = rel
                if (resolvedComments != null) comments = resolvedComments
                true
            }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

        if (related.isEmpty()) {
            related = runCatching { extractRelatedVideos(client, videoId, region, language) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                .getOrDefault(emptyList())
        }
        val commentsErr = if (comments == null) "Comments could not be loaded." else null
        return WatchNextResult(
            relatedVideos = related,
            comments = comments,
            commentsError = commentsErr,
            metadata = metadata
        )
    }

    private fun mergeWatchNextMetadata(
        existing: WatchNextMetadata?,
        incoming: WatchNextMetadata
    ): WatchNextMetadata = WatchNextMetadata(
        description = existing?.description?.takeIf { it.isNotBlank() } ?: incoming.description,
        likes = existing?.likes?.takeIf { it.isNotBlank() } ?: incoming.likes,
        relativeDateText = existing?.relativeDateText?.takeIf { it.isNotBlank() } ?: incoming.relativeDateText,
        dateText = existing?.dateText?.takeIf { it.isNotBlank() } ?: incoming.dateText,
        viewCountText = existing?.viewCountText?.takeIf { it.isNotBlank() } ?: incoming.viewCountText
    )

    internal fun parseWatchNextMetadata(response: JSONObject): WatchNextMetadata? {
        var description = ""
        var likes = ""
        var relativeDateText = ""
        var dateText = ""
        var viewCountText = ""

        val likeCountRegex = Regex("""(?i)\b(\d[\d,.\s]*[KMB]?)\s+other\s+people|\blike\s+this\s+video\s+along\s+with\s+(\d[\d,.\s]*[KMB]?)""")

        val pending = ArrayDeque<Any>()
        response.optJSONObject("contents")?.let { pending.add(it) }
        response.optJSONArray("engagementPanels")?.let { pending.add(it) }
        var visited = 0
        while (pending.isNotEmpty() && visited <= 40_000) {
            visited++
            when (val node = pending.removeLast()) {
                is JSONObject -> {
                    node.optJSONObject("videoPrimaryInfoRenderer")?.let { primary ->
                        if (dateText.isBlank()) {
                            dateText = BrowseExtractor.extractText(primary.opt("dateText")).trim()
                        }
                        if (relativeDateText.isBlank()) {
                            relativeDateText = BrowseExtractor.extractText(primary.opt("relativeDateText")).trim()
                        }
                        if (viewCountText.isBlank()) {
                            val vc = primary.optJSONObject("viewCount")?.optJSONObject("videoViewCountRenderer")
                            viewCountText = BrowseExtractor.extractText(vc?.opt("viewCount"))
                                .ifBlank { BrowseExtractor.extractText(vc?.opt("shortViewCount")) }
                                .trim()
                        }
                        if (likes.isBlank()) {
                            val buttons = primary.optJSONObject("videoActions")
                                ?.optJSONObject("menuRenderer")
                                ?.optJSONArray("topLevelButtons")
                            if (buttons != null) {
                                for (i in 0 until buttons.length()) {
                                    val btn = buttons.optJSONObject(i) ?: continue
                                    val segVm = btn.optJSONObject("segmentedLikeDislikeButtonViewModel")
                                        ?: btn.optJSONObject("segmentedLikeDislikeButtonRenderer")
                                    val defaultBtn = segVm?.optJSONObject("likeButtonViewModel")
                                        ?.optJSONObject("likeButtonViewModel")
                                        ?.optJSONObject("toggleButtonViewModel")
                                        ?.optJSONObject("toggleButtonViewModel")
                                        ?.optJSONObject("defaultButtonViewModel")
                                        ?.optJSONObject("buttonViewModel")
                                    val vmTitle = defaultBtn?.optString("title")?.trim().orEmpty()
                                    if (MediaSelection.formatCompactLikeCount(vmTitle) != null) {
                                        likes = vmTitle
                                        break
                                    }
                                    val vmA11y = defaultBtn?.optString("accessibilityText").orEmpty()
                                    if (vmA11y.isNotBlank()) {
                                        val match = likeCountRegex.find(vmA11y)
                                        val token = match?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.trim()
                                        if (MediaSelection.formatCompactLikeCount(token) != null) {
                                            likes = token!!
                                            break
                                        }
                                    }
                                    val legacyToggle = segVm?.optJSONObject("likeButton")?.optJSONObject("toggleButtonRenderer")
                                        ?: btn.optJSONObject("toggleButtonRenderer")
                                    val legacyTitle = BrowseExtractor.extractText(legacyToggle?.opt("defaultText")).trim()
                                    if (MediaSelection.formatCompactLikeCount(legacyTitle) != null) {
                                        likes = legacyTitle
                                        break
                                    }
                                }
                            }
                        }
                    }

                    node.optJSONObject("videoSecondaryInfoRenderer")?.let { secondary ->
                        if (description.isBlank()) {
                            description = secondary.optJSONObject("attributedDescription")
                                ?.optString("content")
                                ?.takeIf { it.isNotBlank() }
                                ?.let(CipherDecipherer::cleanText)
                                .orEmpty()
                                .ifBlank {
                                    CipherDecipherer.cleanText(BrowseExtractor.extractText(secondary.opt("description")))
                                }
                        }
                    }

                    node.optJSONObject("expandableVideoDescriptionBodyRenderer")?.let { expandable ->
                        if (description.isBlank()) {
                            description = expandable.optJSONObject("attributedDescriptionBodyText")
                                ?.optString("content")
                                ?.takeIf { it.isNotBlank() }
                                ?.let(CipherDecipherer::cleanText)
                                .orEmpty()
                        }
                    }

                    node.optJSONObject("videoDescriptionHeaderRenderer")?.let { header ->
                        if (dateText.isBlank()) {
                            dateText = BrowseExtractor.extractText(header.opt("publishDate")).trim()
                        }
                        if (viewCountText.isBlank()) {
                            viewCountText = BrowseExtractor.extractText(header.opt("views")).trim()
                        }
                        if (likes.isBlank()) {
                            val factoids = header.optJSONArray("factoid")
                            if (factoids != null) {
                                for (i in 0 until factoids.length()) {
                                    val factoid = factoids.optJSONObject(i)?.optJSONObject("factoidRenderer") ?: continue
                                    val label = BrowseExtractor.extractText(factoid.opt("label")).trim()
                                    val value = BrowseExtractor.extractText(factoid.opt("value")).trim()
                                    if (label.contains("like", ignoreCase = true) &&
                                        MediaSelection.formatCompactLikeCount(value) != null
                                    ) {
                                        likes = value
                                    } else if (dateText.isBlank() && value.isNotBlank() && Regex("""\d{4}""").containsMatchIn("$value $label")) {
                                        dateText = listOf(value, label).filter { it.isNotBlank() }.joinToString(" ")
                                    }
                                }
                            }
                        }
                    }

                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (key == "commentEntityPayload" || key == "frameworkUpdates" || key == "secondaryResults") continue
                        pending.add(node.get(key))
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        pending.add(node.get(i))
                    }
                }
            }
        }

        val result = WatchNextMetadata(
            description = description,
            likes = likes,
            relativeDateText = relativeDateText,
            dateText = dateText,
            viewCountText = viewCountText
        )
        return result.takeIf { it.hasAny }
    }

    private fun parseRelatedVideos(response: JSONObject): List<LiveVideo>? {
        val contents = response.optJSONObject("contents")
        var results: JSONArray? = contents
            ?.optJSONObject("twoColumnWatchNextResults")
            ?.optJSONObject("secondaryResults")
            ?.optJSONObject("secondaryResults")
            ?.optJSONArray("results")
            ?: contents?.optJSONObject("singleColumnWatchNextResults")
                ?.optJSONObject("pivot")
                ?.optJSONObject("pivot")
                ?.optJSONArray("contents")

        if (results == null) {
            val pending = ArrayDeque<Any>()
            contents?.optJSONObject("singleColumnWatchNextResults")?.let { pending.add(it) }
            var visited = 0
            while (pending.isNotEmpty() && visited <= 50_000) {
                visited++
                when (val node = pending.removeLast()) {
                    is JSONObject -> {
                        val isr = node.optJSONObject("itemSectionRenderer")
                        if (isr?.optString("sectionIdentifier") == "related-items") {
                            results = isr.optJSONArray("contents")
                            break
                        }
                        val keys = node.keys()
                        while (keys.hasNext()) {
                            pending.add(node.get(keys.next()))
                        }
                    }
                    is JSONArray -> {
                        for (i in 0 until node.length()) {
                            pending.add(node.get(i))
                        }
                    }
                }
            }
        }

        val nonNullResults = results ?: return null
        val cards = JSONArray()
        for (i in 0 until nonNullResults.length()) {
            val entry = nonNullResults.optJSONObject(i) ?: continue
            val elem = entry.optJSONObject("elementRenderer")
            if (elem == null) {
                cards.put(entry)
                continue
            }
            val videoData = elem.optJSONObject("newElement")
                ?.optJSONObject("type")
                ?.optJSONObject("componentType")
                ?.optJSONObject("model")
                ?.optJSONObject("videoWithContextModel")
                ?.optJSONObject("videoWithContextData")
                ?.optJSONObject("videoData")
            val dragUrl = videoData?.optString("dragAndDropUrl")?.toHttpUrlOrNull()
            val vId = if (dragUrl != null && dragUrl.host in listOf("youtube.com", "www.youtube.com", "m.youtube.com") &&
                dragUrl.encodedPath == "/watch"
            ) {
                dragUrl.queryParameter("v")
            } else null

            if (vId == null || !VIDEO_ID_REGEX.matches(vId)) {
                cards.put(JSONObject().put("richItemRenderer", JSONObject().put("content", entry)))
            } else {
                val lockupMeta = videoData?.optJSONObject("lockupMetadata")
                    ?.optJSONObject("lockupMetadataViewModel")
                val metaRows = lockupMeta?.optJSONObject("metadata")
                    ?.optJSONObject("contentMetadataViewModel")
                    ?.optJSONArray("metadataRows")
                val bylineText = metaRows?.optJSONObject(0)?.optJSONArray("metadataParts")
                    ?.optJSONObject(0)?.optJSONObject("text")
                val statsTexts = buildList {
                    if (metaRows != null) {
                        for (rowIdx in 1 until metaRows.length()) {
                            val parts = metaRows.optJSONObject(rowIdx)?.optJSONArray("metadataParts") ?: continue
                            for (pIdx in 0 until parts.length()) {
                                val text = BrowseExtractor.extractText(parts.optJSONObject(pIdx)?.optJSONObject("text"))
                                if (text.isNotBlank()) add(text)
                            }
                        }
                    }
                }
                val (parsedViews, parsedPublished) = MediaSelection.parseLockupStats(statsTexts)
                val avatarSources = lockupMeta?.optJSONObject("image")
                    ?.optJSONObject("decoratedAvatarViewModel")
                    ?.optJSONObject("avatar")
                    ?.optJSONObject("avatarViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("sources")
                    ?: videoData?.optJSONObject("avatar")
                        ?.optJSONObject("decoratedAvatarViewModel")
                        ?.optJSONObject("avatar")
                        ?.optJSONObject("avatarViewModel")
                        ?.optJSONObject("image")
                        ?.optJSONArray("sources")
                val videoRenderer = JSONObject().apply {
                    put("videoId", vId)
                    put("title", lockupMeta?.opt("title"))
                    bylineText?.let { put("shortBylineText", it) }
                    parsedViews?.let { put("shortViewCountText", JSONObject().put("simpleText", it)) }
                    parsedPublished?.let { put("publishedTimeText", JSONObject().put("simpleText", it)) }
                    avatarSources?.let {
                        put(
                            "channelThumbnailSupportedRenderers",
                            JSONObject().put(
                                "channelThumbnailWithLinkRenderer",
                                JSONObject().put("thumbnail", JSONObject().put("thumbnails", it))
                            )
                        )
                    }
                    put(
                        "thumbnail",
                        JSONObject().put(
                            "thumbnails",
                            videoData?.optJSONObject("thumbnail")?.optJSONObject("image")?.optJSONArray("sources")
                        )
                    )
                    put(
                        "lengthText",
                        JSONObject().put(
                            "simpleText",
                            videoData?.optJSONObject("thumbnail")?.optString("timestampText") ?: ""
                        )
                    )
                }
                cards.put(JSONObject().put("richItemRenderer", JSONObject().put("content", JSONObject().put("videoRenderer", videoRenderer))))
            }
        }

        val synthetic = JSONObject().put(
            "contents",
            JSONObject().put("itemSectionRenderer", JSONObject().put("contents", cards))
        )
        return runCatching { BrowseExtractor.parseBrowseResponse(synthetic).take(20) }.getOrNull()
            ?.takeIf { it.isNotEmpty() }
    }

    suspend fun extractRelatedVideos(
        client: InnerTubeClient,
        videoId: String,
        region: String = InnerTubeConstants.defaultRegion(),
        language: String = InnerTubeConstants.defaultLanguage()
    ): List<LiveVideo> {
        var parsedRelated: List<LiveVideo> = emptyList()
        client.postWithCascade(
            endpoint = "next",
            bodyBuilder = { JSONObject().put("videoId", videoId) },
            clientOrder = listOf(
                InnerTubeConstants.IOS,
                InnerTubeConstants.ANDROID,
                InnerTubeConstants.WEB,
                InnerTubeConstants.MWEB
            ),
            region = region,
            language = language
        ) { response, _ ->
            val candidateList = withContext(Dispatchers.Default) { parseRelatedVideos(response) }
                ?: return@postWithCascade false
            parsedRelated = candidateList
            true
        }
        return parsedRelated
    }

    suspend fun extractComments(
        client: InnerTubeClient,
        videoId: String,
        continuation: String? = null,
        region: String = InnerTubeConstants.defaultRegion(),
        language: String = InnerTubeConstants.defaultLanguage()
    ): LiveCommentsResponse {
        val body = if (continuation != null) JSONObject().put("continuation", continuation)
        else JSONObject().put("videoId", videoId)
        var resolvedPage: LiveCommentsResponse? = null
        client.postWithCascade(
            endpoint = "next",
            bodyBuilder = { body },
            clientOrder = listOf(InnerTubeConstants.WEB, InnerTubeConstants.MWEB),
            region = region,
            language = language
        ) { response, clientConfig ->
            val page = withContext(Dispatchers.Default) { runCatching { parseCommentsPage(response) }.getOrNull() }
                ?: return@postWithCascade false
            if (continuation == null && page.items.isEmpty() && page.nextPage != null && !page.disabled) {
                val continued = runCatching {
                    client.post(
                        endpoint = "next",
                        body = JSONObject().put("continuation", page.nextPage),
                        clientConfig = clientConfig,
                        region = region,
                        language = language
                    )
                }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                    .getOrNull() ?: return@postWithCascade false
                val initial = withContext(Dispatchers.Default) { runCatching { parseCommentsPage(continued) }.getOrNull() }
                    ?: return@postWithCascade false
                resolvedPage = initial.copy(
                    commentCount = initial.commentCount ?: page.commentCount,
                    sortOptions = initial.sortOptions.ifEmpty { page.sortOptions }
                )
            } else {
                resolvedPage = page
            }
            true
        }
        return resolvedPage ?: throw IllegalStateException("The comments response format could not be read.")
    }

    suspend fun extractCommentReplies(
        client: InnerTubeClient,
        continuation: String,
        region: String = InnerTubeConstants.defaultRegion(),
        language: String = InnerTubeConstants.defaultLanguage()
    ): LiveCommentsResponse {
        var resolvedPage: LiveCommentsResponse? = null
        client.postWithCascade(
            endpoint = "next",
            bodyBuilder = { JSONObject().put("continuation", continuation) },
            clientOrder = listOf(InnerTubeConstants.WEB, InnerTubeConstants.MWEB),
            region = region,
            language = language
        ) { response, _ ->
            val page = withContext(Dispatchers.Default) {
                runCatching { parseCommentsPage(response) }.getOrNull()
            } ?: return@postWithCascade false
            resolvedPage = page
            true
        }
        return resolvedPage ?: throw IllegalStateException("The replies response format could not be read.")
    }

    private fun parseCount(value: Any?): Long? {
        if (value is Number) return value.toLong()
        val raw = BrowseExtractor.extractText(value).trim().replace(",", "")
        val match = Regex("""^(\d+(?:\.\d+)?)\s*([KMB])?(?:\s|$)""", RegexOption.IGNORE_CASE).find(raw)
            ?: return null
        val num = match.groupValues[1].toDoubleOrNull() ?: return null
        val mult = when (match.groupValues[2].uppercase()) {
            "K" -> 1_000.0
            "M" -> 1_000_000.0
            "B" -> 1_000_000_000.0
            else -> 1.0
        }
        return kotlin.math.round(num * mult).toLong()
    }

    internal fun parseReplyCountText(viewText: String): Long {
        val token = Regex("""(\d+(?:,\d+)*(?:\.\d+)?\s*[KMB]?)""", RegexOption.IGNORE_CASE)
            .find(viewText)
            ?.groupValues?.get(1)
            ?: return 0L
        return parseCount(token) ?: 0L
    }

    private fun continuationToken(item: JSONObject): String? {
        val renderer = item.optJSONObject("continuationItemRenderer") ?: return null
        val token = renderer.optJSONObject("continuationEndpoint")
            ?.optJSONObject("continuationCommand")
            ?.optString("token")
            ?.takeIf { it.isNotEmpty() }
            ?: renderer.optJSONObject("button")
                ?.optJSONObject("buttonRenderer")
                ?.optJSONObject("command")
                ?.optJSONObject("continuationCommand")
                ?.optString("token")
                ?.takeIf { it.isNotEmpty() }
        return token
    }

    private fun parseCommentsPage(response: JSONObject): LiveCommentsResponse {
        val entries = mutableListOf<JSONObject>()
        var recognized = false

        val pending = ArrayDeque<Any>()
        response.optJSONObject("contents")?.let { pending.add(it) }
        var visited = 0
        while (pending.isNotEmpty()) {
            if (++visited > 100_000) throw IllegalStateException("Comments response exceeds the parsing budget.")
            when (val node = pending.removeLast()) {
                is JSONObject -> {
                    val section = node.optJSONObject("itemSectionRenderer")
                    if (section != null && (section.optString("targetId") == "comments-section" ||
                            section.optString("sectionIdentifier") == "comment-item-section")
                    ) {
                        recognized = true
                        section.optJSONObject("header")?.optJSONObject("commentsHeaderRenderer")?.let {
                            entries.add(JSONObject().put("commentsHeaderRenderer", it))
                        }
                        section.optJSONArray("contents")?.let { arr ->
                            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { entries.add(it) }
                        }
                    }
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        pending.add(node.get(keys.next()))
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        pending.add(node.get(i))
                    }
                }
            }
        }

        for (key in listOf("onResponseReceivedEndpoints", "onResponseReceivedActions")) {
            val arr = response.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val cmd = arr.optJSONObject(i) ?: continue
                val action = cmd.optJSONObject("reloadContinuationItemsCommand")
                    ?: cmd.optJSONObject("appendContinuationItemsAction")
                    ?: continue
                val itemsArr = action.optJSONArray("continuationItems") ?: continue
                val targetId = action.optString("targetId")
                if (targetId == "comments-section" ||
                    targetId == "comment-item-section" ||
                    targetId.startsWith("comment-replies-item-")
                ) {
                    recognized = true
                }
                for (j in 0 until itemsArr.length()) {
                    itemsArr.optJSONObject(j)?.let { entries.add(it) }
                }
            }
        }

        val entities = mutableMapOf<String, JSONObject>()
        response.optJSONObject("frameworkUpdates")
            ?.optJSONObject("entityBatchUpdate")
            ?.optJSONArray("mutations")
            ?.let { mutations ->
                for (i in 0 until mutations.length()) {
                    val m = mutations.optJSONObject(i) ?: continue
                    val key = m.optString("entityKey").takeIf { it.isNotEmpty() } ?: continue
                    m.optJSONObject("payload")?.let { entities[key] = it }
                }
            }

        val items = LinkedHashMap<String, LiveComment>()
        val sortOptions = LinkedHashMap<CommentSort, String>()
        var commentCount: Long? = null
        var nextPage: String? = null
        var disabled = false

        fun extractRepliesInfo(threadObj: JSONObject?): Pair<String?, Long> {
            val repliesRenderer = threadObj
                ?.optJSONObject("replies")
                ?.optJSONObject("commentRepliesRenderer")
                ?: return null to 0L
            var cont: String? = null
            val contents = repliesRenderer.optJSONArray("contents")
            if (contents != null) {
                for (k in 0 until contents.length()) {
                    val item = contents.optJSONObject(k) ?: continue
                    continuationToken(item)?.let {
                        cont = it
                        break
                    }
                }
            }
            if (cont == null) {
                cont = repliesRenderer.optJSONObject("continuations")
                    ?.optJSONObject("nextContinuationData")
                    ?.optString("continuation")
                    ?.takeIf { it.isNotEmpty() }
            }
            if (cont == null) {
                cont = repliesRenderer.optJSONObject("viewReplies")
                    ?.optJSONObject("buttonRenderer")
                    ?.optJSONObject("command")
                    ?.optJSONObject("continuationCommand")
                    ?.optString("token")
                    ?.takeIf { it.isNotEmpty() }
            }
            val viewText = BrowseExtractor.extractText(
                repliesRenderer.optJSONObject("viewReplies")?.optJSONObject("buttonRenderer")?.opt("text")
            )
            val parsedCount = parseReplyCountText(viewText)
            return cont to parsedCount
        }

        for (entry in entries) {
            entry.optJSONObject("commentsHeaderRenderer")?.let { header ->
                recognized = true
                commentCount = parseCount(header.opt("countText") ?: header.opt("commentsCount"))
                val subMenuItems = header.optJSONObject("sortMenu")
                    ?.optJSONObject("sortFilterSubMenuRenderer")
                    ?.optJSONArray("subMenuItems")
                if (subMenuItems != null) {
                    for (k in 0 until subMenuItems.length()) {
                        val sub = subMenuItems.optJSONObject(k) ?: continue
                        val label = sub.optString("title").trim().lowercase()
                        val token = sub.optJSONObject("serviceEndpoint")
                            ?.optJSONObject("continuationCommand")
                            ?.optString("token")
                            ?.takeIf { it.isNotBlank() }
                            ?: continue
                        when {
                            label.contains("top") -> sortOptions[CommentSort.TOP] = token
                            label.contains("new") || label.contains("recent") -> sortOptions[CommentSort.NEWEST] = token
                        }
                    }
                }
            }
            entry.optJSONObject("messageRenderer")?.let { msgObj ->
                val message = BrowseExtractor.extractText(msgObj.opt("text"))
                if (Regex("""comments (?:are |have been )?(?:turned off|disabled)""", RegexOption.IGNORE_CASE).containsMatchIn(message)) {
                    recognized = true
                    disabled = true
                }
            }
            continuationToken(entry)?.let {
                nextPage = it
                recognized = true
            }

            val thread = entry.optJSONObject("commentThreadRenderer")
            val renderer = thread?.optJSONObject("comment")?.optJSONObject("commentRenderer")
                ?: entry.optJSONObject("commentRenderer")
            val viewModel = thread?.optJSONObject("commentViewModel")?.optJSONObject("commentViewModel")
                ?: thread?.optJSONObject("commentViewModel")
                ?: entry.optJSONObject("commentViewModel")
            val (repliesCont, repliesFromBtn) = extractRepliesInfo(thread)

            if (renderer != null) {
                recognized = true
                val id = renderer.optString("commentId").takeIf { it.isNotBlank() } ?: continue
                val authorBrowse = renderer.optJSONObject("authorEndpoint")
                    ?.optJSONObject("browseEndpoint")
                    ?.optString("browseId")
                    ?.takeIf { it.isNotBlank() }
                val thumb = renderer.optJSONObject("authorThumbnail")
                    ?.optJSONArray("thumbnails")
                    ?.optJSONObject(0)?.optString("url") ?: ""
                val replyCount = (parseCount(renderer.opt("replyCount")) ?: 0L).coerceAtLeast(repliesFromBtn)
                val isCreator = renderer.optBoolean("authorIsChannelOwner", false)
                val isPinned = renderer.optJSONObject("pinnedCommentBadge") != null
                items[id] = LiveComment(
                    id = id,
                    author = BrowseExtractor.extractText(renderer.opt("authorText")),
                    authorUrl = authorBrowse?.let { "https://www.youtube.com/channel/$it" } ?: "",
                    text = BrowseExtractor.extractText(renderer.opt("contentText")),
                    published = BrowseExtractor.extractText(renderer.opt("publishedTimeText")),
                    likes = parseCount(renderer.opt("likeCount") ?: renderer.opt("voteCount")) ?: 0L,
                    thumbnail = thumb,
                    replyCount = replyCount,
                    repliesContinuation = repliesCont,
                    isCreator = isCreator,
                    isPinned = isPinned
                )
            } else if (viewModel != null) {
                recognized = true
                val entity = entities[viewModel.optString("commentKey")]?.optJSONObject("commentEntityPayload")
                val properties = entity?.optJSONObject("properties")
                val id = properties?.optString("commentId")?.takeIf { it.isNotBlank() }
                    ?: viewModel.optString("commentId").takeIf { it.isNotBlank() }
                if (entity == null || id == null || properties == null || !properties.has("content")) {
                    continue
                }
                val author = entity.optJSONObject("author") ?: JSONObject()
                val channel = author.optString("channelId").takeIf { it.isNotBlank() }
                    ?: author.optJSONObject("channelCommand")
                        ?.optJSONObject("innertubeCommand")
                        ?.optJSONObject("browseEndpoint")
                        ?.optString("browseId")
                        ?.takeIf { it.isNotBlank() }
                val thumb = author.optString("avatarThumbnailUrl").takeIf { it.isNotBlank() }
                    ?: author.optJSONObject("avatar")
                        ?.optJSONObject("image")
                        ?.optJSONArray("sources")
                        ?.optJSONObject(0)?.optString("url") ?: ""
                val toolbar = entity.optJSONObject("toolbar")
                val replyCount = (parseCount(toolbar?.opt("replyCount")) ?: 0L).coerceAtLeast(repliesFromBtn)
                val isCreator = author.optBoolean("isCreator", false)
                val isPinned = viewModel.optString("pinnedText").isNotBlank() ||
                    properties.optString("pinnedText").isNotBlank() ||
                    entity.optJSONObject("pinnedCommentBadge") != null
                items[id] = LiveComment(
                    id = id,
                    author = BrowseExtractor.extractText(author.opt("displayName")),
                    authorUrl = channel?.let { "https://www.youtube.com/channel/$it" } ?: "",
                    text = BrowseExtractor.extractText(properties.opt("content")),
                    published = BrowseExtractor.extractText(properties.opt("publishedTime")),
                    likes = parseCount(toolbar?.opt("likeCountNotliked")) ?: 0L,
                    thumbnail = thumb,
                    replyCount = replyCount,
                    repliesContinuation = repliesCont,
                    isCreator = isCreator,
                    isPinned = isPinned
                )
            }
        }

        if (!recognized) throw IllegalStateException("The comments response format could not be read.")
        val effectiveDisabled = disabled && items.isEmpty()

        return LiveCommentsResponse(
            commentCount = commentCount,
            items = items.values.toList(),
            nextPage = if (effectiveDisabled) null else nextPage,
            disabled = effectiveDisabled,
            sortOptions = sortOptions
        )
    }
}
