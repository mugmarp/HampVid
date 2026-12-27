package com.hamp.vid.data.account

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PendingSyncMutationEntity
import com.hamp.vid.domain.ErrorContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Phase3SyncTest {

    private class FakeHttpClient(
        private val handler: (Request) -> Response
    ) : OkHttpClient() {
        override fun newCall(request: Request): Call = object : Call {
            private var executed = false
            private var canceled = false
            override fun request(): Request = request
            override fun execute(): Response {
                executed = true
                return handler(request)
            }
            override fun enqueue(responseCallback: Callback) {
                executed = true
                try {
                    val resp = handler(request)
                    if (!canceled) responseCallback.onResponse(this, resp)
                } catch (e: IOException) {
                    if (!canceled) responseCallback.onFailure(this, e)
                }
            }
            override fun cancel() { canceled = true }
            override fun isExecuted(): Boolean = executed
            override fun isCanceled(): Boolean = canceled
            override fun timeout(): Timeout = Timeout.NONE
            override fun clone(): Call = newCall(request)
        }
    }

    private fun jsonResponse(request: Request, code: Int, body: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()

    @Test
    fun `YouTubeApiException preserves rawBody and AppErrorMapper includes it in technical details`() {
        val rawBody = """{"error":{"code":403,"message":"The request cannot be completed because you have exceeded your quota.","errors":[{"reason":"quotaExceeded"}]}}"""
        val ex = YouTubeApiException(
            code = 403,
            reason = "quotaExceeded",
            message = "YouTube Data API daily quota exceeded.",
            rawBody = rawBody
        )
        val mapped = AppErrorMapper.from(ex, ErrorContext.YOUTUBE_SYNC, isDebug = false)
        assertEquals("YouTube sync limit reached", mapped.title)
        assertTrue(mapped.hasTechnicalDetails)
        assertTrue(mapped.technicalDetails.orEmpty().contains("quotaExceeded"))
        assertTrue(mapped.technicalDetails.orEmpty().contains("exceeded your quota"))
        assertTrue(mapped.rawCode.orEmpty().contains("403"))
    }

    @Test
    fun `MIGRATION_5_6 creates pending_sync_mutations table and preserves existing likes`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_mig_5_6_${System.nanoTime()}.db"
        val helper = object : SQLiteOpenHelper(context, dbName, null, 5) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `history` (`videoId` TEXT NOT NULL, `title` TEXT NOT NULL, `channel` TEXT NOT NULL, `thumbnail` TEXT NOT NULL, `progress` REAL NOT NULL, `lastWatchedAt` INTEGER NOT NULL, PRIMARY KEY(`videoId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `likes` (`videoId` TEXT NOT NULL, `title` TEXT NOT NULL, `channel` TEXT NOT NULL, `thumbnail` TEXT NOT NULL, `likedAt` INTEGER NOT NULL, PRIMARY KEY(`videoId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `dislikes` (`videoId` TEXT NOT NULL, `dislikedAt` INTEGER NOT NULL, PRIMARY KEY(`videoId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `saves` (`videoId` TEXT NOT NULL, `title` TEXT NOT NULL, `channel` TEXT NOT NULL, `thumbnail` TEXT NOT NULL, `savedAt` INTEGER NOT NULL, PRIMARY KEY(`videoId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `playlists` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `isPrivate` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `source` TEXT NOT NULL, `remoteId` TEXT, `syncedAt` INTEGER, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `playlist_items` (`playlistId` TEXT NOT NULL, `videoId` TEXT NOT NULL, `position` INTEGER NOT NULL, `remoteItemId` TEXT, PRIMARY KEY(`playlistId`, `videoId`), FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_items_playlistId` ON `playlist_items` (`playlistId`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `subscriptions` (`channelId` TEXT NOT NULL, `name` TEXT NOT NULL, `thumbnail` TEXT NOT NULL, `subscribedAt` INTEGER NOT NULL, `source` TEXT NOT NULL, `remoteSubscriptionId` TEXT, `isLocal` INTEGER NOT NULL, `isRemote` INTEGER NOT NULL, PRIMARY KEY(`channelId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `video_catalog` (`videoId` TEXT NOT NULL, `title` TEXT NOT NULL, `channel` TEXT NOT NULL, `thumbnail` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`videoId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `offline_video_extras` (`videoId` TEXT NOT NULL, `title` TEXT NOT NULL, `channel` TEXT NOT NULL, `channelId` TEXT NOT NULL, `thumbnail` TEXT NOT NULL, `description` TEXT NOT NULL, `publishedAt` TEXT NOT NULL, `views` TEXT NOT NULL, `likes` TEXT NOT NULL, `duration` TEXT, `durationSeconds` INTEGER NOT NULL, `commentsJson` TEXT NOT NULL, `commentCount` INTEGER, `commentsDisabled` INTEGER NOT NULL, `captionsJson` TEXT NOT NULL, `captionsLang` TEXT, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`videoId`))")
                db.execSQL("INSERT INTO likes (videoId, title, channel, thumbnail, likedAt) VALUES ('v1', 'Saved Like', 'Ch', '', 1000)")
            }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        helper.writableDatabase.close()
        helper.close()

        val db = Room.databaseBuilder(context, HampVidDatabase::class.java, dbName)
            .addMigrations(HampVidDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LibraryRepository(db.hampVidDao())
            assertTrue(repo.isVideoLiked("v1"))
            repo.enqueuePendingMutation(
                PendingSyncMutationEntity(
                    key = "rate:v2",
                    type = PendingSyncMutationEntity.TYPE_RATE_VIDEO,
                    targetId = "v2",
                    payload = "like"
                )
            )
            assertEquals(1, repo.getPendingMutations().size)
            repo.clearRemoteAccountCache()
            assertEquals(0, repo.getPendingMutations().size)
            assertTrue(repo.isVideoLiked("v1"))
            repo.clearRemoteAccountCache(clearSyncedLikes = true)
            assertFalse(repo.isVideoLiked("v1"))
        } finally {
            db.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `syncAll bridges liked videos to likes table and surfaces LL fetch warnings`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LibraryRepository(db.hampVidDao())
            val authManager = GoogleAuthManager(context, YouTubeAccountApi(OkHttpClient()))
            authManager.setSessionForTesting("tok-phase3")

            var failLikedFetch = false
            val http = FakeHttpClient { req ->
                val path = req.url.encodedPath
                when {
                    path.endsWith("/subscriptions") -> jsonResponse(req, 200, """{"items":[]}""")
                    path.endsWith("/playlists") -> jsonResponse(req, 200, """{"items":[]}""")
                    path.endsWith("/playlistItems") -> {
                        if (failLikedFetch) {
                            jsonResponse(req, 500, """{"error":{"code":500,"message":"backendError","errors":[{"reason":"backendError"}]}}""")
                        } else {
                            jsonResponse(
                                req,
                                200,
                                """{"items":[{"id":"li1","snippet":{"position":0,"title":"YT Liked Track","videoOwnerChannelTitle":"Artist","resourceId":{"videoId":"ytLikedVid1"},"thumbnails":{"default":{"url":"https://img.example/t.jpg"}}}}]}"""
                            )
                        }
                    }
                    else -> jsonResponse(req, 200, """{}""")
                }
            }
            val syncRepo = YouTubeSyncRepository(authManager, YouTubeAccountApi(http), repo)

            val summary1 = syncRepo.syncAll().getOrThrow()
            assertEquals(1, summary1.likedVideoCount)
            assertTrue(summary1.warnings.isEmpty())
            assertTrue(repo.isVideoLiked("ytLikedVid1"))

            failLikedFetch = true
            val summary2 = syncRepo.syncAll().getOrThrow()
            assertEquals(0, summary2.likedVideoCount)
            assertTrue(summary2.warnings.isNotEmpty())
            assertTrue(summary2.warnings.first().contains("Liked Videos", ignoreCase = true))
        } finally {
            db.close()
        }
    }

    @Test
    fun `transient rateVideo failure queues mutation locally and replays on next syncAll`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LibraryRepository(db.hampVidDao())
            val authManager = GoogleAuthManager(context, YouTubeAccountApi(OkHttpClient()))
            authManager.setSessionForTesting("tok-phase3-replay")

            var online = false
            val ratedRequests = mutableListOf<String>()
            val http = FakeHttpClient { req ->
                val path = req.url.encodedPath
                when {
                    path.endsWith("/videos/rate") -> {
                        if (!online) throw IOException("No network")
                        ratedRequests.add("${req.url.queryParameter("id")}:${req.url.queryParameter("rating")}")
                        jsonResponse(req, 204, "")
                    }
                    path.endsWith("/subscriptions") -> jsonResponse(req, 200, """{"items":[]}""")
                    path.endsWith("/playlists") -> jsonResponse(req, 200, """{"items":[]}""")
                    path.endsWith("/playlistItems") -> jsonResponse(req, 200, """{"items":[]}""")
                    else -> jsonResponse(req, 200, """{}""")
                }
            }
            val syncRepo = YouTubeSyncRepository(authManager, YouTubeAccountApi(http), repo)
            val meta = LocalVideoMetadata("Queued Like", "Channel", "https://img.example/q.jpg")

            val res = syncRepo.rateVideoWithSync("vidQueue1", "like", meta = meta)
            assertTrue(res.isSuccess)
            assertTrue(res.getOrThrow().contains("queued", ignoreCase = true))
            assertEquals(1, repo.getPendingMutations().size)
            assertTrue(repo.playlists.first().any { it.id == "yt-LL" && "vidQueue1" in it.videoIds })

            online = true
            val summary = syncRepo.syncAll().getOrThrow()
            assertEquals(1, summary.replayedMutationCount)
            assertEquals(listOf("vidQueue1:like"), ratedRequests)
            assertEquals(0, repo.getPendingMutations().size)

            // Sign-out clears pending queue cleanly
            repo.enqueuePendingMutation(
                PendingSyncMutationEntity(
                    key = "rate:stale",
                    type = PendingSyncMutationEntity.TYPE_RATE_VIDEO,
                    targetId = "stale",
                    payload = "like"
                )
            )
            syncRepo.signOutAndClearRemoteCache()
            assertEquals(0, repo.getPendingMutations().size)
            assertFalse(authManager.state.value.isSignedIn)
        } finally {
            db.close()
        }
    }

    @Test
    fun `audit fixes preserve local dislikes, reconcile remote unlikes, protect yt-LL, and retain queued edits on transient or 403 failures`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LibraryRepository(db.hampVidDao())
            val authManager = GoogleAuthManager(context, YouTubeAccountApi(OkHttpClient()))
            authManager.setSessionForTesting("tok-audit-fixes")

            // Seed a real local dislike for vDisliked, plus a local-only like for vLocalOnly
            repo.setDisliked("vDisliked", disliked = true)
            repo.toggleLike("vLocalOnly", LocalVideoMetadata("Local Like", "Ch", ""), currentlyLiked = false)

            var returnLiked = listOf("vDisliked", "vRemoteLiked")
            var rateCalls = 0
            var playlistItemInsertCalls = 0
            var failReplayWith403 = false
            var failReplayWithIO = false

            val http = FakeHttpClient { req ->
                val path = req.url.encodedPath
                when {
                    path.endsWith("/videos/rate") -> {
                        if (failReplayWithIO) throw IOException("offline")
                        if (failReplayWith403) {
                            return@FakeHttpClient jsonResponse(
                                req,
                                403,
                                """{"error":{"code":403,"message":"Forbidden","errors":[{"reason":"insufficientPermissions"}]}}"""
                            )
                        }
                        rateCalls++
                        jsonResponse(req, 204, "")
                    }
                    path.endsWith("/subscriptions") && req.method == "POST" -> {
                        if (failReplayWithIO) throw IOException("offline")
                        jsonResponse(req, 200, """{"id":"sub1","snippet":{"title":"Queued Sub","resourceId":{"channelId":"UCqueued1234567"}}}""")
                    }
                    path.endsWith("/subscriptions") -> jsonResponse(req, 200, """{"items":[]}""")
                    path.endsWith("/playlists") -> jsonResponse(
                        req,
                        200,
                        """{"items":[{"id":"PLcustom1","snippet":{"title":"My Custom"},"status":{"privacyStatus":"private"},"contentDetails":{"itemCount":0}}]}"""
                    )
                    path.endsWith("/playlistItems") && req.method == "POST" -> {
                        playlistItemInsertCalls++
                        if (failReplayWithIO) throw IOException("offline")
                        jsonResponse(req, 200, """{"id":"piNew"}""")
                    }
                    path.endsWith("/playlistItems") -> {
                        val plId = req.url.queryParameter("playlistId")
                        if (plId == "LL") {
                            val jsonItems = returnLiked.mapIndexed { i, id ->
                                """{"id":"li$i","snippet":{"position":$i,"title":"Video $id","videoOwnerChannelTitle":"Ch","resourceId":{"videoId":"$id"}}}"""
                            }.joinToString(",")
                            jsonResponse(req, 200, """{"items":[$jsonItems]}""")
                        } else {
                            jsonResponse(req, 200, """{"items":[]}""")
                        }
                    }
                    else -> jsonResponse(req, 200, """{}""")
                }
            }
            val syncRepo = YouTubeSyncRepository(authManager, YouTubeAccountApi(http), repo)

            // 1. Initial sync: local dislike MUST NOT be clobbered by YouTube LL synthetic timestamp
            syncRepo.syncAll().getOrThrow()
            assertTrue(repo.isVideoDisliked("vDisliked"))
            assertFalse(repo.isVideoLiked("vDisliked"))
            assertTrue(repo.isVideoLiked("vRemoteLiked"))
            assertTrue(repo.isVideoLiked("vLocalOnly"))

            // 2. Remote unlike removes vRemoteLiked from local likes, while keeping vLocalOnly
            returnLiked = listOf("vDisliked")
            syncRepo.syncAll().getOrThrow()
            assertFalse(repo.isVideoLiked("vRemoteLiked"))
            assertTrue(repo.isVideoLiked("vLocalOnly"))

            // 3. yt-LL guards: edit/delete rejected; add routes to videos.rate instead of playlistItems.insert
            assertTrue(syncRepo.deletePlaylistWithSync("yt-LL").isFailure)
            assertTrue(syncRepo.updatePlaylistWithSync("yt-LL", "Renamed", true).isFailure)
            syncRepo.addVideoToPlaylistWithSync("yt-LL", "vViaRate", LocalVideoMetadata("T", "C", "")).getOrThrow()
            assertEquals(1, rateCalls)
            assertEquals(0, playlistItemInsertCalls)

            // 4. Transient replay failure keeps pending playlist item & subscription in local state after syncAll
            failReplayWithIO = true
            syncRepo.addVideoToPlaylistWithSync("yt-PLcustom1", "vOfflinePl", LocalVideoMetadata("Off", "C", "")).getOrThrow()
            syncRepo.toggleSubscriptionWithSync("UCqueued1234567", "Queued Sub", "", false).getOrThrow()
            assertEquals(2, repo.getPendingMutations().size)
            syncRepo.syncAll().getOrThrow()
            assertTrue(repo.playlists.first().any { it.id == "yt-PLcustom1" && "vOfflinePl" in it.videoIds })
            assertTrue(repo.subscriptions.first().any { it.channelId == "UCqueued1234567" })

            // 5. 403 permission error retains queued rating instead of deleting it
            failReplayWithIO = false
            failReplayWith403 = true
            repo.enqueuePendingMutation(
                PendingSyncMutationEntity(
                    key = "rate:vKeep403",
                    type = PendingSyncMutationEntity.TYPE_RATE_VIDEO,
                    targetId = "vKeep403",
                    payload = "like"
                )
            )
            syncRepo.syncAll().getOrThrow()
            assertTrue(repo.getPendingMutations().any { it.key == "rate:vKeep403" })
            assertTrue(authManager.state.value.statusMessage.orEmpty().contains("sent 2 queued changes"))
        } finally {
            db.close()
        }
    }
}

