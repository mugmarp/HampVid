package com.hamp.vid.data.account

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class GoogleUserInfo(
    val sub: String,
    val email: String?,
    val name: String?,
    val pictureUrl: String?
)

data class RemoteSubscription(
    val subscriptionId: String,
    val channelId: String,
    val title: String,
    val thumbnail: String
)

data class RemotePlaylistItem(
    val playlistItemId: String,
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnail: String,
    val position: Long
)

data class RemotePlaylist(
    val playlistId: String,
    val title: String,
    val isPrivate: Boolean,
    val itemCount: Int,
    val items: List<RemotePlaylistItem>
)

class YouTubeAuthExpiredException(message: String) : IOException(message)

class YouTubeApiException(
    val code: Int,
    val reason: String?,
    message: String,
    val rawBody: String? = null
) : IOException(message)

class YouTubeAccountApi(
    private val httpClient: OkHttpClient,
    private val youtubeBaseUrl: String = DEFAULT_YOUTUBE_BASE_URL,
    private val userInfoUrl: String = DEFAULT_USER_INFO_URL
) {

    suspend fun fetchUserInfo(accessToken: String): GoogleUserInfo = withContext(Dispatchers.IO) {
        requireToken(accessToken)
        val url = userInfoUrl.toHttpUrl()
        val json = executeJson(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
        )
        GoogleUserInfo(
            sub = json.optString("sub"),
            email = json.optString("email").takeIf { it.isNotBlank() },
            name = json.optString("name").takeIf { it.isNotBlank() },
            pictureUrl = json.optString("picture").takeIf { it.isNotBlank() }
        )
    }

    suspend fun fetchSubscriptions(
        accessToken: String,
        maxPages: Int = 40
    ): List<RemoteSubscription> = withContext(Dispatchers.IO) {
        requireToken(accessToken)
        val collected = mutableListOf<RemoteSubscription>()
        val seenTokens = HashSet<String>()
        var pageToken: String? = null
        var pages = 0

        while (pages < maxPages) {
            val urlBuilder = "$youtubeBaseUrl/subscriptions".toHttpUrl().newBuilder()
                .addQueryParameter("part", "snippet")
                .addQueryParameter("mine", "true")
                .addQueryParameter("maxResults", "50")
                .addQueryParameter("order", "alphabetical")
            if (!pageToken.isNullOrBlank()) {
                urlBuilder.addQueryParameter("pageToken", pageToken)
            }
            val json = executeJson(
                Request.Builder()
                    .url(urlBuilder.build())
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()
            )
            val items = json.optJSONArray("items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val obj = items.optJSONObject(i) ?: continue
                    val subId = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val snippet = obj.optJSONObject("snippet") ?: continue
                    val resource = snippet.optJSONObject("resourceId") ?: continue
                    val channelId = resource.optString("channelId").takeIf { it.isNotBlank() } ?: continue
                    val title = snippet.optString("title").ifBlank { channelId }
                    val thumb = extractThumbnail(snippet)
                    collected.add(
                        RemoteSubscription(
                            subscriptionId = subId,
                            channelId = channelId,
                            title = title,
                            thumbnail = thumb
                        )
                    )
                }
            }
            val nextToken = json.optString("nextPageToken").takeIf { it.isNotBlank() }
            pages++
            if (nextToken == null || !seenTokens.add(nextToken)) break
            pageToken = nextToken
        }
        collected.distinctBy { it.channelId }
    }

    suspend fun resolveChannelId(
        accessToken: String,
        rawChannelIdOrHandle: String
    ): String? = withContext(Dispatchers.IO) {
        val trimmed = rawChannelIdOrHandle.trim()
        extractCanonicalChannelIdOrNull(trimmed)?.let { return@withContext it }

        val handle = when {
            trimmed.startsWith("@") -> trimmed.substringBefore('/').substringBefore('?').substringBefore('#')
            trimmed.contains("/@") -> "@" + trimmed.substringAfter("/@").substringBefore('/').substringBefore('?').substringBefore('#')
            else -> null
        } ?: return@withContext null

        requireToken(accessToken)
        val url = "$youtubeBaseUrl/channels".toHttpUrl().newBuilder()
            .addQueryParameter("part", "id")
            .addQueryParameter("forHandle", handle)
            .build()
        val json = executeJson(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
        )
        json.optJSONArray("items")
            ?.optJSONObject(0)
            ?.optString("id")
            ?.takeIf { CANONICAL_CHANNEL_ID.matches(it) }
    }

    suspend fun subscribe(
        accessToken: String,
        channelId: String
    ): RemoteSubscription = withContext(Dispatchers.IO) {
        requireToken(accessToken)
        require(CANONICAL_CHANNEL_ID.matches(channelId)) { "Invalid YouTube channel ID." }
        val payload = JSONObject().put(
            "snippet",
            JSONObject().put(
                "resourceId",
                JSONObject()
                    .put("kind", "youtube#channel")
                    .put("channelId", channelId)
            )
        )
        val url = "$youtubeBaseUrl/subscriptions".toHttpUrl().newBuilder()
            .addQueryParameter("part", "snippet")
            .build()
        val json = executeJson(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
        )
        val subId = json.optString("id")
        val snippet = json.optJSONObject("snippet")
        val title = snippet?.optString("title")?.takeIf { it.isNotBlank() } ?: channelId
        RemoteSubscription(
            subscriptionId = subId,
            channelId = snippet?.optJSONObject("resourceId")?.optString("channelId")?.takeIf { it.isNotBlank() }
                ?: channelId,
            title = title,
            thumbnail = extractThumbnail(snippet)
        )
    }

    suspend fun unsubscribe(
        accessToken: String,
        subscriptionId: String? = null,
        channelId: String? = null
    ) = withContext(Dispatchers.IO) {
        requireToken(accessToken)
        var targetId = subscriptionId?.takeIf { it.isNotBlank() }
        if (targetId == null && !channelId.isNullOrBlank()) {
            targetId = findSubscriptionIdForChannel(accessToken, channelId)
        }
        val resolvedId = targetId ?: return@withContext
        val url = "$youtubeBaseUrl/subscriptions".toHttpUrl().newBuilder()
            .addQueryParameter("id", resolvedId)
            .build()
        executeEmpty(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .delete()
                .build()
        )
    }

    suspend fun findSubscriptionIdForChannel(accessToken: String, channelId: String): String? =
        withContext(Dispatchers.IO) {
            requireToken(accessToken)
            val url = "$youtubeBaseUrl/subscriptions".toHttpUrl().newBuilder()
                .addQueryParameter("part", "id")
                .addQueryParameter("mine", "true")
                .addQueryParameter("forChannelId", channelId)
                .build()
            val json = executeJson(
                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()
            )
            json.optJSONArray("items")?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
        }

    private data class RemotePlaylistHeader(
        val playlistId: String,
        val title: String,
        val isPrivate: Boolean,
        val itemCount: Int
    )

    suspend fun fetchPlaylistsWithItems(
        accessToken: String,
        maxPlaylistPages: Int = 20
    ): List<RemotePlaylist> = withContext(Dispatchers.IO) {
        requireToken(accessToken)
        val headers = mutableListOf<RemotePlaylistHeader>()
        val seenTokens = HashSet<String>()
        var pageToken: String? = null
        var pages = 0

        while (pages < maxPlaylistPages) {
            val urlBuilder = "$youtubeBaseUrl/playlists".toHttpUrl().newBuilder()
                .addQueryParameter("part", "snippet,contentDetails,status")
                .addQueryParameter("mine", "true")
                .addQueryParameter("maxResults", "50")
            if (!pageToken.isNullOrBlank()) {
                urlBuilder.addQueryParameter("pageToken", pageToken)
            }
            val json = executeJson(
                Request.Builder()
                    .url(urlBuilder.build())
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()
            )
            val items = json.optJSONArray("items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val obj = items.optJSONObject(i) ?: continue
                    val playlistId = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val snippet = obj.optJSONObject("snippet")
                    val title = snippet?.optString("title")?.takeIf { it.isNotBlank() } ?: "Untitled Playlist"
                    val privacy = obj.optJSONObject("status")?.optString("privacyStatus") ?: "private"
                    val count = obj.optJSONObject("contentDetails")?.optInt("itemCount", 0) ?: 0
                    headers.add(
                        RemotePlaylistHeader(
                            playlistId = playlistId,
                            title = title,
                            isPrivate = privacy == "private",
                            itemCount = count
                        )
                    )
                }
            }
            val nextToken = json.optString("nextPageToken").takeIf { it.isNotBlank() }
            pages++
            if (nextToken == null || !seenTokens.add(nextToken)) break
            pageToken = nextToken
        }

        val uniqueHeaders = headers.distinctBy { it.playlistId }
        val semaphore = Semaphore(4)
        coroutineScope {
            uniqueHeaders.map { header ->
                async {
                    val playlistItems = try {
                        semaphore.withPermit {
                            fetchPlaylistItems(accessToken, header.playlistId)
                        }
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (expired: YouTubeAuthExpiredException) {
                        throw expired
                    } catch (apiErr: YouTubeApiException) {
                        if (apiErr.code == 403 || apiErr.code == 404) emptyList() else throw apiErr
                    }
                    RemotePlaylist(
                        playlistId = header.playlistId,
                        title = header.title,
                        isPrivate = header.isPrivate,
                        itemCount = header.itemCount,
                        items = playlistItems
                    )
                }
            }.awaitAll()
        }
    }

    suspend fun fetchPlaylistItems(
        accessToken: String,
        playlistId: String,
        maxPages: Int = 20
    ): List<RemotePlaylistItem> = withContext(Dispatchers.IO) {
        requireToken(accessToken)
        val collected = mutableListOf<RemotePlaylistItem>()
        val seenTokens = HashSet<String>()
        var pageToken: String? = null
        var pages = 0

        while (pages < maxPages) {
            val urlBuilder = "$youtubeBaseUrl/playlistItems".toHttpUrl().newBuilder()
                .addQueryParameter("part", "snippet,contentDetails")
                .addQueryParameter("playlistId", playlistId)
                .addQueryParameter("maxResults", "50")
            if (!pageToken.isNullOrBlank()) {
                urlBuilder.addQueryParameter("pageToken", pageToken)
            }
            val json = executeJson(
                Request.Builder()
                    .url(urlBuilder.build())
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()
            )
            val items = json.optJSONArray("items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val obj = items.optJSONObject(i) ?: continue
                    val itemId = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val snippet = obj.optJSONObject("snippet")
                    val contentDetails = obj.optJSONObject("contentDetails")
                    val videoId = contentDetails?.optString("videoId")?.takeIf { it.isNotBlank() }
                        ?: snippet?.optJSONObject("resourceId")?.optString("videoId")?.takeIf { it.isNotBlank() }
                        ?: continue
                    val title = snippet?.optString("title").orEmpty()
                    if (title == "Deleted video" || title == "Private video") continue
                    val channel = snippet?.optString("videoOwnerChannelTitle")
                        ?.takeIf { it.isNotBlank() }
                        ?: snippet?.optString("channelTitle").orEmpty()
                    val pos = snippet?.optLong("position", collected.size.toLong()) ?: collected.size.toLong()
                    collected.add(
                        RemotePlaylistItem(
                            playlistItemId = itemId,
                            videoId = videoId,
                            title = title.ifBlank { "Video $videoId" },
                            channel = channel,
                            thumbnail = extractThumbnail(snippet)
                                .ifBlank { "https://i.ytimg.com/vi/$videoId/mqdefault.jpg" },
                            position = pos
                        )
                    )
                }
            }
            val nextToken = json.optString("nextPageToken").takeIf { it.isNotBlank() }
            pages++
            if (nextToken == null || !seenTokens.add(nextToken)) break
            pageToken = nextToken
        }
        collected.distinctBy { it.videoId }
    }

    suspend fun createPlaylist(
        accessToken: String,
        title: String,
        isPrivate: Boolean = true
    ): RemotePlaylist = withContext(Dispatchers.IO) {
        requireToken(accessToken)
        val cleanTitle = title.trim()
        require(cleanTitle.isNotEmpty()) { "Playlist name cannot be empty." }
        val payload = JSONObject()
            .put("snippet", JSONObject().put("title", cleanTitle))
            .put(
                "status",
                JSONObject().put("privacyStatus", if (isPrivate) "private" else "unlisted")
            )
        val url = "$youtubeBaseUrl/playlists".toHttpUrl().newBuilder()
            .addQueryParameter("part", "snippet,status")
            .build()
        val json = executeJson(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
        )
        val id = json.optString("id").takeIf { it.isNotBlank() }
            ?: throw IOException("YouTube did not return a playlist ID.")
        val snippet = json.optJSONObject("snippet")
        val privacy = json.optJSONObject("status")?.optString("privacyStatus") ?: "private"
        RemotePlaylist(
            playlistId = id,
            title = snippet?.optString("title")?.takeIf { it.isNotBlank() } ?: cleanTitle,
            isPrivate = privacy == "private",
            itemCount = 0,
            items = emptyList()
        )
    }

    suspend fun deletePlaylist(
        accessToken: String,
        playlistId: String
    ) = withContext(Dispatchers.IO) {
        requireToken(accessToken)
        require(playlistId.isNotBlank()) { "Playlist ID is required." }
        val url = "$youtubeBaseUrl/playlists".toHttpUrl().newBuilder()
            .addQueryParameter("id", playlistId)
            .build()
        executeEmpty(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .delete()
                .build()
        )
    }

    suspend fun updatePlaylist(
        accessToken: String,
        playlistId: String,
        title: String,
        isPrivate: Boolean
    ): RemotePlaylist = withContext(Dispatchers.IO) {
        requireToken(accessToken)
        require(playlistId.isNotBlank()) { "Playlist ID is required." }
        val cleanTitle = title.trim()
        require(cleanTitle.isNotEmpty()) { "Playlist name cannot be empty." }
        val payload = JSONObject()
            .put("id", playlistId)
            .put("snippet", JSONObject().put("title", cleanTitle))
            .put(
                "status",
                JSONObject().put("privacyStatus", if (isPrivate) "private" else "unlisted")
            )
        val url = "$youtubeBaseUrl/playlists".toHttpUrl().newBuilder()
            .addQueryParameter("part", "snippet,status")
            .build()
        val json = executeJson(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .put(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
        )
        val snippet = json.optJSONObject("snippet")
        val privacy = json.optJSONObject("status")?.optString("privacyStatus")
            ?: if (isPrivate) "private" else "unlisted"
        RemotePlaylist(
            playlistId = json.optString("id").ifBlank { playlistId },
            title = snippet?.optString("title")?.takeIf { it.isNotBlank() } ?: cleanTitle,
            isPrivate = privacy == "private",
            itemCount = json.optJSONObject("contentDetails")?.optInt("itemCount", 0) ?: 0,
            items = emptyList()
        )
    }

    suspend fun fetchLikedVideos(
        accessToken: String,
        maxPages: Int = 10
    ): List<RemotePlaylistItem> = withContext(Dispatchers.IO) {
        fetchPlaylistItems(accessToken, LIKED_VIDEOS_PLAYLIST_ID, maxPages = maxPages)
    }

    suspend fun rateVideo(
        accessToken: String,
        videoId: String,
        rating: String
    ) = withContext(Dispatchers.IO) {
        requireToken(accessToken)
        require(VALID_VIDEO_ID.matches(videoId)) { "Invalid video identifier." }
        val normalizedRating = rating.lowercase(java.util.Locale.US)
        require(normalizedRating in setOf("like", "dislike", "none")) {
            "Rating must be 'like', 'dislike', or 'none'."
        }
        val url = "$youtubeBaseUrl/videos/rate".toHttpUrl().newBuilder()
            .addQueryParameter("id", videoId)
            .addQueryParameter("rating", normalizedRating)
            .build()
        executeEmpty(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .post("".toRequestBody(JSON_MEDIA_TYPE))
                .build()
        )
    }

    suspend fun addVideoToPlaylist(
        accessToken: String,
        playlistId: String,
        videoId: String
    ): RemotePlaylistItem = withContext(Dispatchers.IO) {
        requireToken(accessToken)
        require(playlistId.isNotBlank() && VALID_VIDEO_ID.matches(videoId)) {
            "Invalid playlist or video identifier."
        }
        val payload = JSONObject().put(
            "snippet",
            JSONObject()
                .put("playlistId", playlistId)
                .put(
                    "resourceId",
                    JSONObject()
                        .put("kind", "youtube#video")
                        .put("videoId", videoId)
                )
        )
        val url = "$youtubeBaseUrl/playlistItems".toHttpUrl().newBuilder()
            .addQueryParameter("part", "snippet")
            .build()
        val json = executeJson(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
        )
        val itemId = json.optString("id").takeIf { it.isNotBlank() }
            ?: throw IOException("YouTube did not return a playlist item ID.")
        val snippet = json.optJSONObject("snippet")
        RemotePlaylistItem(
            playlistItemId = itemId,
            videoId = videoId,
            title = snippet?.optString("title")?.takeIf { it.isNotBlank() } ?: "Video $videoId",
            channel = snippet?.optString("videoOwnerChannelTitle").orEmpty(),
            thumbnail = extractThumbnail(snippet)
                .ifBlank { "https://i.ytimg.com/vi/$videoId/mqdefault.jpg" },
            position = snippet?.optLong("position", 0L) ?: 0L
        )
    }

    suspend fun removeVideoFromPlaylist(
        accessToken: String,
        playlistId: String,
        videoId: String,
        playlistItemId: String? = null
    ) = withContext(Dispatchers.IO) {
        requireToken(accessToken)
        var targetItemId = playlistItemId?.takeIf { it.isNotBlank() }
        if (targetItemId == null) {
            targetItemId = findPlaylistItemId(accessToken, playlistId, videoId)
        }
        val resolvedId = targetItemId ?: return@withContext
        val url = "$youtubeBaseUrl/playlistItems".toHttpUrl().newBuilder()
            .addQueryParameter("id", resolvedId)
            .build()
        executeEmpty(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .delete()
                .build()
        )
    }

    private suspend fun findPlaylistItemId(accessToken: String, playlistId: String, videoId: String): String? {
        val url = "$youtubeBaseUrl/playlistItems".toHttpUrl().newBuilder()
            .addQueryParameter("part", "id")
            .addQueryParameter("playlistId", playlistId)
            .addQueryParameter("videoId", videoId)
            .addQueryParameter("maxResults", "1")
            .build()
        val json = executeJson(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
        )
        return json.optJSONArray("items")?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
    }

    private suspend fun executeJson(request: Request): JSONObject =
        suspendCancellableCoroutine { cont ->
            val call = httpClient.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val json = response.use { resp ->
                            val raw = resp.body?.string().orEmpty()
                            if (!resp.isSuccessful) {
                                throw parseError(resp.code, raw)
                            }
                            if (raw.isBlank()) JSONObject() else JSONObject(raw)
                        }
                        if (cont.isActive) cont.resume(json)
                    } catch (err: Throwable) {
                        if (cont.isActive) cont.resumeWithException(err)
                    }
                }
            })
        }

    private suspend fun executeEmpty(request: Request) =
        suspendCancellableCoroutine<Unit> { cont ->
            val call = httpClient.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { resp ->
                            val raw = resp.body?.string().orEmpty()
                            if (!resp.isSuccessful) {
                                throw parseError(resp.code, raw)
                            }
                        }
                        if (cont.isActive) cont.resume(Unit)
                    } catch (err: Throwable) {
                        if (cont.isActive) cont.resumeWithException(err)
                    }
                }
            })
        }

    private fun parseError(code: Int, raw: String): IOException {
        val errorObj = runCatching { JSONObject(raw).optJSONObject("error") }.getOrNull()
        val reason = errorObj?.optJSONArray("errors")?.optJSONObject(0)?.optString("reason")
            ?.takeIf { it.isNotBlank() }
        val apiMsg = errorObj?.optString("message")?.takeIf { it.isNotBlank() }
        if (code == 401) {
            return YouTubeAuthExpiredException("Google session expired. Re-authorize YouTube access to continue syncing.")
        }
        val friendly = when (reason) {
            "insufficientPermissions" -> "YouTube read/write permission was not granted. Tap Authorize YouTube sync."
            "youtubeSignupRequired" -> "This Google Account has no YouTube channel yet."
            "quotaExceeded" -> "YouTube Data API daily quota exceeded. Try syncing again later."
            "subscriptionDuplicate" -> "Already subscribed to this channel on YouTube."
            else -> apiMsg ?: "YouTube API request failed (HTTP $code)."
        }
        val safeRaw = raw.trim().take(1024).takeIf { it.isNotEmpty() }
        return YouTubeApiException(code, reason, friendly, rawBody = safeRaw)
    }

    private fun extractThumbnail(snippet: JSONObject?): String {
        val thumbs = snippet?.optJSONObject("thumbnails") ?: return ""
        for (key in listOf("medium", "high", "default")) {
            val url = thumbs.optJSONObject(key)?.optString("url")?.takeIf { it.isNotBlank() }
            if (url != null) return url
        }
        return ""
    }

    private fun requireToken(token: String) {
        require(token.isNotBlank()) { "Google OAuth access token is required." }
    }

    companion object {
        const val DEFAULT_YOUTUBE_BASE_URL = "https://www.googleapis.com/youtube/v3"
        const val DEFAULT_USER_INFO_URL = "https://www.googleapis.com/oauth2/v3/userinfo"
        const val LIKED_VIDEOS_PLAYLIST_ID = "LL"

        private val CANONICAL_CHANNEL_ID = Regex("""^UC[\w-]{10,}$""")
        private val VALID_VIDEO_ID = Regex("""^[\w-]{6,20}$""")
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun extractCanonicalChannelIdOrNull(raw: String): String? {
            val trimmed = raw.trim()
            if (CANONICAL_CHANNEL_ID.matches(trimmed)) return trimmed
            if (trimmed.contains("/channel/")) {
                val id = trimmed.substringAfter("/channel/")
                    .substringBefore('/')
                    .substringBefore('?')
                    .substringBefore('#')
                    .trim()
                if (CANONICAL_CHANNEL_ID.matches(id)) return id
            }
            return null
        }
    }
}
