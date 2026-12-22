package com.hamp.vid.ui.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.account.GoogleAuthManager
import com.hamp.vid.data.account.YouTubeAccountApi
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Batch3SyncUiTest {

    private lateinit var db: HampVidDatabase
    private lateinit var libraryRepository: LibraryRepository
    private lateinit var authManager: GoogleAuthManager

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        libraryRepository = LibraryRepository(db.hampVidDao())
        authManager = GoogleAuthManager(context, YouTubeAccountApi(OkHttpClient()))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `updatePlaylistWithSync updates remote YouTube playlist and local Room row`() = runBlocking {
        val seenRequests = mutableListOf<Pair<Request, String>>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val body = requestBody(req)
                seenRequests.add(req to body)
                when {
                    req.method == "PUT" && req.url.encodedPath == "/youtube/v3/playlists" -> okResponse(
                        req,
                        JSONObject()
                            .put("id", "PLedit1")
                            .put("snippet", JSONObject().put("title", "Updated Mix"))
                            .put("status", JSONObject().put("privacyStatus", "unlisted"))
                            .toString()
                    )
                    else -> okResponse(req, "{}", code = 404)
                }
            })
            .build()

        val api = YouTubeAccountApi(mockHttp)
        val syncRepo = YouTubeSyncRepository(authManager, api, libraryRepository)
        authManager.setSessionForTesting("tok-edit")

        val localId = libraryRepository.upsertSyncedPlaylist(
            remoteId = "PLedit1",
            name = "Old Mix",
            isPrivate = true
        )

        val blankRes = syncRepo.updatePlaylistWithSync(localId, "   ", isPrivate = false)
        assertTrue(blankRes.isFailure)

        val res = syncRepo.updatePlaylistWithSync(localId, "Updated Mix", isPrivate = false)
        assertTrue(res.isSuccess)
        assertEquals("Updated playlist on YouTube & device", res.getOrNull())

        val stored = libraryRepository.getPlaylist(localId)
        assertNotNull(stored)
        assertEquals("Updated Mix", stored?.name)
        assertFalse(stored?.isPrivate ?: true)
        assertEquals(1, seenRequests.size)
        val sentJson = JSONObject(seenRequests.first().second)
        assertEquals("PLedit1", sentJson.getString("id"))
        assertEquals("Updated Mix", sentJson.getJSONObject("snippet").getString("title"))
        assertEquals("unlisted", sentJson.getJSONObject("status").getString("privacyStatus"))
    }

    @Test
    fun `updatePlaylistWithSync updates local-only playlist without calling API`() = runBlocking {
        val localId = libraryRepository.createPlaylist("Device Mix")!!
        val syncRepo = YouTubeSyncRepository(authManager, YouTubeAccountApi(OkHttpClient()), libraryRepository)

        val res = syncRepo.updatePlaylistWithSync(localId, "Device Mix v2", isPrivate = false)
        assertTrue(res.isSuccess)
        assertEquals("Updated local playlist", res.getOrNull())

        val stored = libraryRepository.getPlaylist(localId)
        assertEquals("Device Mix v2", stored?.name)
        assertFalse(stored?.isPrivate ?: true)
    }

    @Test
    fun `rateVideoWithSync posts rating when authorized and fails when signed out`() = runBlocking {
        val seenRatings = mutableListOf<String>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                if (req.method == "POST" && req.url.encodedPath == "/youtube/v3/videos/rate") {
                    seenRatings.add(req.url.queryParameter("rating").orEmpty())
                    okResponse(req, "", code = 204)
                } else {
                    okResponse(req, "{}", code = 404)
                }
            })
            .build()

        val syncRepo = YouTubeSyncRepository(authManager, YouTubeAccountApi(mockHttp), libraryRepository)
        val signedOutRes = syncRepo.rateVideoWithSync("dQw4w9WgXcQ", "like")
        assertTrue(signedOutRes.isFailure)

        authManager.setSessionForTesting("tok-rate")
        assertEquals("Liked on YouTube", syncRepo.rateVideoWithSync("dQw4w9WgXcQ", "like").getOrThrow())
        assertEquals("Disliked on YouTube", syncRepo.rateVideoWithSync("dQw4w9WgXcQ", "dislike").getOrThrow())
        assertEquals("Rating removed on YouTube", syncRepo.rateVideoWithSync("dQw4w9WgXcQ", "none").getOrThrow())
        assertEquals(listOf("like", "dislike", "none"), seenRatings)
    }

    @Test
    fun `syncAll pulls Liked Videos LL playlist into Room when non-empty`() = runBlocking {
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                when {
                    req.url.encodedPath == "/youtube/v3/subscriptions" -> okResponse(
                        req,
                        JSONObject().put("items", JSONArray()).toString()
                    )
                    req.url.encodedPath == "/youtube/v3/playlists" -> okResponse(
                        req,
                        JSONObject().put("items", JSONArray()).toString()
                    )
                    req.url.encodedPath == "/youtube/v3/playlistItems" && req.url.queryParameter("playlistId") == "LL" -> okResponse(
                        req,
                        JSONObject().put(
                            "items",
                            JSONArray().put(
                                JSONObject()
                                    .put("id", "LI-LL-1")
                                    .put(
                                        "snippet",
                                        JSONObject()
                                            .put("title", "Liked Video 1")
                                            .put("videoOwnerChannelTitle", "Fav Channel")
                                            .put("position", 0)
                                    )
                                    .put("contentDetails", JSONObject().put("videoId", "dQw4w9WgXcQ"))
                            )
                        ).toString()
                    )
                    else -> okResponse(req, "{}", code = 404)
                }
            })
            .build()

        val syncRepo = YouTubeSyncRepository(authManager, YouTubeAccountApi(mockHttp), libraryRepository)
        authManager.setSessionForTesting("tok-ll")

        val summary = syncRepo.syncAll().getOrThrow()
        assertEquals(1, summary.playlistCount)
        assertEquals(1, summary.playlistItemCount)

        val likedPl = libraryRepository.getPlaylist("yt-LL")
        assertNotNull(likedPl)
        assertEquals("Liked Videos", likedPl?.name)
        assertEquals("LL", likedPl?.remoteId)
        assertEquals(1, libraryRepository.getPlaylistItems("yt-LL").size)
    }

    @Test
    fun `syncAll degrades gracefully when Liked Videos LL fails with HTTP 500`() = runBlocking {
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                when {
                    req.url.encodedPath == "/youtube/v3/subscriptions" -> okResponse(
                        req,
                        JSONObject().put(
                            "items",
                            JSONArray().put(
                                JSONObject()
                                    .put("id", "SUB1")
                                    .put(
                                        "snippet",
                                        JSONObject()
                                            .put("title", "Test Sub")
                                            .put("resourceId", JSONObject().put("channelId", "UC12345678901"))
                                    )
                            )
                        ).toString()
                    )
                    req.url.encodedPath == "/youtube/v3/playlists" -> okResponse(
                        req,
                        JSONObject().put("items", JSONArray()).toString()
                    )
                    req.url.encodedPath == "/youtube/v3/playlistItems" && req.url.queryParameter("playlistId") == "LL" -> okResponse(
                        req,
                        """{"error":{"message":"Internal error"}}""",
                        code = 500
                    )
                    else -> okResponse(req, "{}", code = 404)
                }
            })
            .build()

        val syncRepo = YouTubeSyncRepository(authManager, YouTubeAccountApi(mockHttp), libraryRepository)
        authManager.setSessionForTesting("tok-ll-500")

        val summary = syncRepo.syncAll().getOrThrow()
        assertEquals(1, summary.subscriptionCount)
        assertEquals(0, summary.playlistCount)
    }

    private fun requestBody(req: Request): String {
        val body = req.body ?: return ""
        val buffer = Buffer()
        body.writeTo(buffer)
        return buffer.readUtf8()
    }

    private fun okResponse(req: Request, body: String, code: Int = 200): Response =
        Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
}
