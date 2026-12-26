package com.hamp.vid.data.account

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PlaylistEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class YouTubeAccountSyncTest {

    private data class RecordedHttpRequest(
        val method: String,
        val path: String,
        val query: String,
        val authorization: String?,
        val body: String
    )

    private class MockHttpServer(
        private val handler: (RecordedHttpRequest) -> Pair<Int, String>
    ) : AutoCloseable {
        private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val requests = mutableListOf<RecordedHttpRequest>()
        val baseUrl: String get() = "http://127.0.0.1:${server.localPort}"

        private val worker = thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                socket.use { s ->
                    val input = s.getInputStream()
                    val headerBuf = StringBuilder()
                    var prev4 = 0
                    while (true) {
                        val b = input.read()
                        if (b == -1) break
                        headerBuf.append(b.toChar())
                        prev4 = (prev4 shl 8) or (b and 0xFF)
                        if (prev4 == 0x0D0A0D0A) break
                    }
                    val headerLines = headerBuf.toString().split("\r\n")
                    val requestLine = headerLines.firstOrNull().orEmpty()
                    val parts = requestLine.split(" ")
                    val method = parts.getOrElse(0) { "GET" }
                    val rawTarget = parts.getOrElse(1) { "/" }
                    val path = rawTarget.substringBefore('?')
                    val query = rawTarget.substringAfter('?', "")
                    val headers = mutableMapOf<String, String>()
                    for (line in headerLines.drop(1)) {
                        val colon = line.indexOf(':')
                        if (colon > 0) {
                            headers[line.substring(0, colon).trim().lowercase()] =
                                line.substring(colon + 1).trim()
                        }
                    }
                    val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                    val bodyBytes = ByteArray(contentLength)
                    var read = 0
                    while (read < contentLength) {
                        val n = input.read(bodyBytes, read, contentLength - read)
                        if (n <= 0) break
                        read += n
                    }
                    val req = RecordedHttpRequest(
                        method = method,
                        path = path,
                        query = query,
                        authorization = headers["authorization"],
                        body = String(bodyBytes, 0, read, Charsets.UTF_8)
                    )
                    synchronized(requests) { requests.add(req) }

                    val (status, jsonBody) = try {
                        handler(req)
                    } catch (err: Exception) {
                        500 to JSONObject().put(
                            "error",
                            JSONObject().put("message", err.message ?: "Mock server error")
                        ).toString()
                    }
                    val statusText = when (status) {
                        200 -> "OK"
                        204 -> "No Content"
                        401 -> "Unauthorized"
                        403 -> "Forbidden"
                        404 -> "Not Found"
                        else -> "Error"
                    }
                    val bodyBytesOut = jsonBody.toByteArray(Charsets.UTF_8)
                    val responseHeader = buildString {
                        append("HTTP/1.1 $status $statusText\r\n")
                        append("Content-Type: application/json; charset=utf-8\r\n")
                        append("Content-Length: ${bodyBytesOut.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }.toByteArray(Charsets.US_ASCII)
                    val out = s.getOutputStream()
                    out.write(responseHeader)
                    out.write(bodyBytesOut)
                    out.flush()
                }
            }
        }

        override fun close() {
            server.close()
            worker.join(1000)
        }
    }

    @Test
    fun `YouTubeAccountApi handles userInfo, pagination, handle resolution, playlists CRUD, and API errors`() =
        runBlocking {
            val deletedTargets = mutableListOf<String>()
            var forceErrorCode: Int? = null
            var forceErrorReason: String? = null

            MockHttpServer { req ->
                forceErrorCode?.let { code ->
                    val err = JSONObject().put(
                        "error",
                        JSONObject()
                            .put("code", code)
                            .put("message", "Forced error $code")
                            .put(
                                "errors",
                                JSONArray().put(
                                    JSONObject().put("reason", forceErrorReason ?: "genericError")
                                )
                            )
                    )
                    return@MockHttpServer code to err.toString()
                }

                when {
                    req.method == "GET" && req.path == "/userinfo" -> {
                        200 to JSONObject()
                            .put("sub", "google-user-123")
                            .put("email", "hamp@example.com")
                            .put("name", "Hamp User")
                            .put("picture", "https://example.com/avatar.png")
                            .toString()
                    }
                    req.method == "GET" && req.path == "/youtube/v3/subscriptions" -> {
                        val isPage2 = req.query.contains("pageToken=page2")
                        val resp = JSONObject().apply {
                            if (!isPage2) put("nextPageToken", "page2")
                            put(
                                "items",
                                JSONArray().apply {
                                    if (!isPage2) {
                                        put(
                                            JSONObject()
                                                .put("id", "sub-1")
                                                .put(
                                                    "snippet",
                                                    JSONObject()
                                                        .put("title", "Channel One")
                                                        .put(
                                                            "resourceId",
                                                            JSONObject().put("channelId", "UC1234567890123")
                                                        )
                                                        .put(
                                                            "thumbnails",
                                                            JSONObject().put(
                                                                "medium",
                                                                JSONObject().put("url", "https://img/c1.jpg")
                                                            )
                                                        )
                                                )
                                        )
                                    } else {
                                        put(
                                            JSONObject()
                                                .put("id", "sub-2")
                                                .put(
                                                    "snippet",
                                                    JSONObject()
                                                        .put("title", "Channel Two")
                                                        .put(
                                                            "resourceId",
                                                            JSONObject().put("channelId", "UC9876543210987")
                                                        )
                                                )
                                        )
                                    }
                                }
                            )
                        }
                        200 to resp.toString()
                    }
                    req.method == "GET" && req.path == "/youtube/v3/channels" -> {
                        200 to JSONObject()
                            .put("items", JSONArray().put(JSONObject().put("id", "UCresolvedChannel123")))
                            .toString()
                    }
                    req.method == "POST" && req.path == "/youtube/v3/subscriptions" -> {
                        val payload = JSONObject(req.body)
                        val chId = payload.getJSONObject("snippet").getJSONObject("resourceId").getString("channelId")
                        200 to JSONObject()
                            .put("id", "sub-new-$chId")
                            .put(
                                "snippet",
                                JSONObject()
                                    .put("title", "Resolved Title")
                                    .put("resourceId", JSONObject().put("channelId", chId))
                            )
                            .toString()
                    }
                    req.method == "DELETE" && req.path == "/youtube/v3/subscriptions" -> {
                        deletedTargets.add(req.query)
                        204 to ""
                    }
                    req.method == "GET" && req.path == "/youtube/v3/playlists" -> {
                        200 to JSONObject().put(
                            "items",
                            JSONArray().put(
                                JSONObject()
                                    .put("id", "PLremote1")
                                    .put("snippet", JSONObject().put("title", "Watch Later Custom"))
                                    .put("status", JSONObject().put("privacyStatus", "private"))
                                    .put("contentDetails", JSONObject().put("itemCount", 2))
                            )
                        ).toString()
                    }
                    req.method == "GET" && req.path == "/youtube/v3/playlistItems" -> {
                        200 to JSONObject().put(
                            "items",
                            JSONArray()
                                .put(
                                    JSONObject()
                                        .put("id", "PLI-valid")
                                        .put(
                                            "snippet",
                                            JSONObject()
                                                .put("title", "Real Video")
                                                .put("videoOwnerChannelTitle", "Creator X")
                                                .put("position", 0)
                                        )
                                        .put("contentDetails", JSONObject().put("videoId", "dQw4w9WgXcQ"))
                                )
                                .put(
                                    JSONObject()
                                        .put("id", "PLI-deleted")
                                        .put("snippet", JSONObject().put("title", "Deleted video").put("position", 1))
                                        .put("contentDetails", JSONObject().put("videoId", "deleted12345"))
                                )
                        ).toString()
                    }
                    req.method == "POST" && req.path == "/youtube/v3/playlists" -> {
                        val payload = JSONObject(req.body)
                        val title = payload.getJSONObject("snippet").getString("title")
                        200 to JSONObject()
                            .put("id", "PLcreated1")
                            .put("snippet", JSONObject().put("title", title))
                            .put("status", JSONObject().put("privacyStatus", "private"))
                            .toString()
                    }
                    req.method == "POST" && req.path == "/youtube/v3/playlistItems" -> {
                        val payload = JSONObject(req.body)
                        val vid = payload.getJSONObject("snippet").getJSONObject("resourceId").getString("videoId")
                        200 to JSONObject()
                            .put("id", "PLI-added-$vid")
                            .put("snippet", JSONObject().put("title", "Added $vid").put("position", 0))
                            .toString()
                    }
                    req.method == "DELETE" && req.path == "/youtube/v3/playlistItems" -> {
                        deletedTargets.add(req.query)
                        204 to ""
                    }
                    req.method == "DELETE" && req.path == "/youtube/v3/playlists" -> {
                        deletedTargets.add(req.query)
                        204 to ""
                    }
                    else -> 404 to JSONObject().put("error", JSONObject().put("message", "Unknown route")).toString()
                }
            }.use { server ->
                val api = YouTubeAccountApi(
                    httpClient = OkHttpClient(),
                    youtubeBaseUrl = "${server.baseUrl}/youtube/v3",
                    userInfoUrl = "${server.baseUrl}/userinfo"
                )

                val userInfo = api.fetchUserInfo("tok-123")
                assertEquals("hamp@example.com", userInfo.email)
                assertEquals("Hamp User", userInfo.name)

                val subs = api.fetchSubscriptions("tok-123")
                assertEquals(2, subs.size)
                assertEquals("UC1234567890123", subs[0].channelId)
                assertEquals("UC9876543210987", subs[1].channelId)

                val resolvedCanonical = api.resolveChannelId("tok-123", "UC1234567890123")
                assertEquals("UC1234567890123", resolvedCanonical)
                val resolvedHandle = api.resolveChannelId("tok-123", "https://youtube.com/@mkbhd")
                assertEquals("UCresolvedChannel123", resolvedHandle)

                val subscribed = api.subscribe("tok-123", "UCresolvedChannel123")
                assertEquals("sub-new-UCresolvedChannel123", subscribed.subscriptionId)
                api.unsubscribe("tok-123", subscriptionId = subscribed.subscriptionId)
                assertTrue(deletedTargets.any { it.contains("id=sub-new-UCresolvedChannel123") })

                val playlists = api.fetchPlaylistsWithItems("tok-123")
                assertEquals(1, playlists.size)
                assertEquals(1, playlists[0].items.size)
                assertEquals("dQw4w9WgXcQ", playlists[0].items[0].videoId)

                val createdPl = api.createPlaylist("tok-123", "Roadtrip")
                assertEquals("PLcreated1", createdPl.playlistId)
                val addedItem = api.addVideoToPlaylist("tok-123", createdPl.playlistId, "abcDEF12345")
                assertEquals("PLI-added-abcDEF12345", addedItem.playlistItemId)
                api.removeVideoFromPlaylist("tok-123", createdPl.playlistId, "abcDEF12345", addedItem.playlistItemId)
                api.deletePlaylist("tok-123", createdPl.playlistId)
                assertTrue(deletedTargets.any { it.contains("id=PLI-added-abcDEF12345") })
                assertTrue(deletedTargets.any { it.contains("id=PLcreated1") })

                forceErrorCode = 401
                var authExpiredCaught = false
                try {
                    api.fetchSubscriptions("expired-tok")
                } catch (_: YouTubeAuthExpiredException) {
                    authExpiredCaught = true
                }
                assertTrue(authExpiredCaught)

                forceErrorCode = 403
                forceErrorReason = "insufficientPermissions"
                var permReason: String? = null
                try {
                    api.fetchPlaylistsWithItems("tok-no-scope")
                } catch (e: YouTubeApiException) {
                    permReason = e.reason
                    assertTrue(e.message!!.contains("permission", ignoreCase = true))
                }
                assertEquals("insufficientPermissions", permReason)
            }
        }

    @Test
    fun `HampVidDatabase MIGRATION_1_2 preserves existing local data with source local defaults`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val dbName = "hampvid_migration_1_2_test.db"
            context.deleteDatabase(dbName)

            val v1Helper = object : SQLiteOpenHelper(context, dbName, null, 1) {
                override fun onCreate(db: SQLiteDatabase) {
                    db.execSQL(
                        """CREATE TABLE history(
                            videoId TEXT NOT NULL PRIMARY KEY,
                            title TEXT NOT NULL,
                            channel TEXT NOT NULL,
                            thumbnail TEXT NOT NULL,
                            progress REAL NOT NULL,
                            lastWatchedAt INTEGER NOT NULL
                        )"""
                    )
                    db.execSQL(
                        """CREATE TABLE likes(
                            videoId TEXT NOT NULL PRIMARY KEY,
                            title TEXT NOT NULL,
                            channel TEXT NOT NULL,
                            thumbnail TEXT NOT NULL,
                            likedAt INTEGER NOT NULL
                        )"""
                    )
                    db.execSQL(
                        """CREATE TABLE saves(
                            videoId TEXT NOT NULL PRIMARY KEY,
                            title TEXT NOT NULL,
                            channel TEXT NOT NULL,
                            thumbnail TEXT NOT NULL,
                            savedAt INTEGER NOT NULL
                        )"""
                    )
                    db.execSQL(
                        """CREATE TABLE playlists(
                            id TEXT NOT NULL PRIMARY KEY,
                            name TEXT NOT NULL,
                            isPrivate INTEGER NOT NULL,
                            createdAt INTEGER NOT NULL
                        )"""
                    )
                    db.execSQL(
                        """CREATE TABLE playlist_items(
                            playlistId TEXT NOT NULL,
                            videoId TEXT NOT NULL,
                            position INTEGER NOT NULL,
                            PRIMARY KEY(playlistId, videoId),
                            FOREIGN KEY(playlistId) REFERENCES playlists(id) ON DELETE CASCADE
                        )"""
                    )
                    db.execSQL("CREATE INDEX index_playlist_items_playlistId ON playlist_items(playlistId)")
                    db.execSQL(
                        """CREATE TABLE subscriptions(
                            channelId TEXT NOT NULL PRIMARY KEY,
                            name TEXT NOT NULL,
                            thumbnail TEXT NOT NULL,
                            subscribedAt INTEGER NOT NULL
                        )"""
                    )
                    db.execSQL(
                        """CREATE TABLE video_catalog(
                            videoId TEXT NOT NULL PRIMARY KEY,
                            title TEXT NOT NULL,
                            channel TEXT NOT NULL,
                            thumbnail TEXT NOT NULL,
                            updatedAt INTEGER NOT NULL
                        )"""
                    )

                    db.execSQL(
                        "INSERT INTO playlists(id, name, isPrivate, createdAt) VALUES('local-1', 'My Local Mix', 1, 1000)"
                    )
                    db.execSQL(
                        "INSERT INTO playlist_items(playlistId, videoId, position) VALUES('local-1', 'dQw4w9WgXcQ', 0)"
                    )
                    db.execSQL(
                        "INSERT INTO subscriptions(channelId, name, thumbnail, subscribedAt) VALUES('UC_LOCAL_ONLY', 'Local Sub', '', 2000)"
                    )
                    db.execSQL(
                        "INSERT INTO history(videoId, title, channel, thumbnail, progress, lastWatchedAt) VALUES('dQw4w9WgXcQ', 'Old Watch', 'Ch', '', 0.5, 3000)"
                    )
                }

                override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }
            v1Helper.writableDatabase.close()
            v1Helper.close()

            val db = Room.databaseBuilder(context, HampVidDatabase::class.java, dbName)
                .addMigrations(
                    HampVidDatabase.MIGRATION_1_2,
                    HampVidDatabase.MIGRATION_2_3,
                    HampVidDatabase.MIGRATION_3_4,
                    HampVidDatabase.MIGRATION_4_5,
                    HampVidDatabase.MIGRATION_5_6
                )
                .allowMainThreadQueries()
                .build()
            try {
                val repo = LibraryRepository(db.hampVidDao())
                val playlists = repo.playlists.first()
                assertEquals(1, playlists.size)
                assertEquals("My Local Mix", playlists[0].name)
                assertEquals(PlaylistEntity.SOURCE_LOCAL, playlists[0].source)
                assertNull(playlists[0].remoteId)
                assertFalse(playlists[0].isSyncedWithYouTube)
                assertEquals(listOf("dQw4w9WgXcQ"), playlists[0].videoIds)

                val subs = repo.subscriptions.first()
                assertEquals(1, subs.size)
                assertEquals("UC_LOCAL_ONLY", subs[0].channelId)
                assertEquals(PlaylistEntity.SOURCE_LOCAL, subs[0].source)
                assertTrue(subs[0].isLocal)
                assertFalse(subs[0].isRemote)
                assertNull(subs[0].remoteSubscriptionId)

                val history = repo.history.first()
                assertEquals(1, history.size)
            } finally {
                db.close()
                context.deleteDatabase(dbName)
            }
        }

    @Test
    fun `HampVidDatabase MIGRATION_2_3 backfills isLocal and isRemote provenance flags from source`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val dbName = "hampvid_migration_2_3_test.db"
            context.deleteDatabase(dbName)

            val v2Helper = object : SQLiteOpenHelper(context, dbName, null, 2) {
                override fun onCreate(db: SQLiteDatabase) {
                    db.execSQL(
                        """CREATE TABLE history(
                            videoId TEXT NOT NULL PRIMARY KEY,
                            title TEXT NOT NULL,
                            channel TEXT NOT NULL,
                            thumbnail TEXT NOT NULL,
                            progress REAL NOT NULL,
                            lastWatchedAt INTEGER NOT NULL
                        )"""
                    )
                    db.execSQL(
                        """CREATE TABLE likes(
                            videoId TEXT NOT NULL PRIMARY KEY,
                            title TEXT NOT NULL,
                            channel TEXT NOT NULL,
                            thumbnail TEXT NOT NULL,
                            likedAt INTEGER NOT NULL
                        )"""
                    )
                    db.execSQL(
                        """CREATE TABLE saves(
                            videoId TEXT NOT NULL PRIMARY KEY,
                            title TEXT NOT NULL,
                            channel TEXT NOT NULL,
                            thumbnail TEXT NOT NULL,
                            savedAt INTEGER NOT NULL
                        )"""
                    )
                    db.execSQL(
                        """CREATE TABLE playlists(
                            id TEXT NOT NULL PRIMARY KEY,
                            name TEXT NOT NULL,
                            isPrivate INTEGER NOT NULL,
                            createdAt INTEGER NOT NULL,
                            source TEXT NOT NULL DEFAULT 'local',
                            remoteId TEXT,
                            syncedAt INTEGER
                        )"""
                    )
                    db.execSQL(
                        """CREATE TABLE playlist_items(
                            playlistId TEXT NOT NULL,
                            videoId TEXT NOT NULL,
                            position INTEGER NOT NULL,
                            remoteItemId TEXT,
                            PRIMARY KEY(playlistId, videoId),
                            FOREIGN KEY(playlistId) REFERENCES playlists(id) ON DELETE CASCADE
                        )"""
                    )
                    db.execSQL("CREATE INDEX index_playlist_items_playlistId ON playlist_items(playlistId)")
                    db.execSQL(
                        """CREATE TABLE subscriptions(
                            channelId TEXT NOT NULL PRIMARY KEY,
                            name TEXT NOT NULL,
                            thumbnail TEXT NOT NULL,
                            subscribedAt INTEGER NOT NULL,
                            source TEXT NOT NULL DEFAULT 'local',
                            remoteSubscriptionId TEXT
                        )"""
                    )
                    db.execSQL(
                        """CREATE TABLE video_catalog(
                            videoId TEXT NOT NULL PRIMARY KEY,
                            title TEXT NOT NULL,
                            channel TEXT NOT NULL,
                            thumbnail TEXT NOT NULL,
                            updatedAt INTEGER NOT NULL
                        )"""
                    )

                    db.execSQL(
                        "INSERT INTO subscriptions(channelId, name, thumbnail, subscribedAt, source, remoteSubscriptionId) VALUES('UClocal2', 'Local V2', '', 1000, 'local', NULL)"
                    )
                    db.execSQL(
                        "INSERT INTO subscriptions(channelId, name, thumbnail, subscribedAt, source, remoteSubscriptionId) VALUES('UCremote2', 'Remote V2', '', 2000, 'youtube', 'sub-v2')"
                    )
                }

                override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }
            v2Helper.writableDatabase.close()
            v2Helper.close()

            val db = Room.databaseBuilder(context, HampVidDatabase::class.java, dbName)
                .addMigrations(
                    HampVidDatabase.MIGRATION_2_3,
                    HampVidDatabase.MIGRATION_3_4,
                    HampVidDatabase.MIGRATION_4_5,
                    HampVidDatabase.MIGRATION_5_6
                )
                .allowMainThreadQueries()
                .build()
            try {
                val repo = LibraryRepository(db.hampVidDao())
                val subs = repo.subscriptions.first().associateBy { it.channelId }
                val local = subs.getValue("UClocal2")
                assertTrue(local.isLocal)
                assertFalse(local.isRemote)
                assertFalse(local.isSyncedWithYouTube)

                val remote = subs.getValue("UCremote2")
                assertFalse(remote.isLocal)
                assertTrue(remote.isRemote)
                assertTrue(remote.isSyncedWithYouTube)
            } finally {
                db.close()
                context.deleteDatabase(dbName)
            }
        }

    @Test
    fun `YouTubeSyncRepository preserves anonymous local mode and performs dual-mode read-write sync and clean sign-out`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
                .allowMainThreadQueries()
                .build()

            val remotePlaylists = linkedMapOf(
                "PLremoteA" to ("YouTube Favorites" to mutableListOf("vid11111111" to "PLI-vid1"))
            )
            val remoteSubs = linkedMapOf(
                "UC1111111111111" to ("sub-remote-1" to "Synced Creator")
            )

            MockHttpServer { req ->
                when {
                    req.method == "GET" && req.path == "/youtube/v3/subscriptions" -> {
                        val arr = JSONArray()
                        remoteSubs.forEach { (chId, pair) ->
                            arr.put(
                                JSONObject()
                                    .put("id", pair.first)
                                    .put(
                                        "snippet",
                                        JSONObject()
                                            .put("title", pair.second)
                                            .put("resourceId", JSONObject().put("channelId", chId))
                                    )
                            )
                        }
                        200 to JSONObject().put("items", arr).toString()
                    }
                    req.method == "POST" && req.path == "/youtube/v3/subscriptions" -> {
                        val chId = JSONObject(req.body).getJSONObject("snippet")
                            .getJSONObject("resourceId").getString("channelId")
                        val subId = "sub-created-$chId"
                        remoteSubs[chId] = subId to "Remote $chId"
                        200 to JSONObject()
                            .put("id", subId)
                            .put(
                                "snippet",
                                JSONObject()
                                    .put("title", "Remote $chId")
                                    .put("resourceId", JSONObject().put("channelId", chId))
                            )
                            .toString()
                    }
                    req.method == "DELETE" && req.path == "/youtube/v3/subscriptions" -> {
                        val id = req.query.substringAfter("id=").substringBefore("&")
                        remoteSubs.entries.removeIf { it.value.first == id }
                        204 to ""
                    }
                    req.method == "GET" && req.path == "/youtube/v3/playlists" -> {
                        val arr = JSONArray()
                        remotePlaylists.forEach { (plId, pair) ->
                            arr.put(
                                JSONObject()
                                    .put("id", plId)
                                    .put("snippet", JSONObject().put("title", pair.first))
                                    .put("status", JSONObject().put("privacyStatus", "private"))
                                    .put("contentDetails", JSONObject().put("itemCount", pair.second.size))
                            )
                        }
                        200 to JSONObject().put("items", arr).toString()
                    }
                    req.method == "GET" && req.path == "/youtube/v3/playlistItems" -> {
                        val plId = req.query.substringAfter("playlistId=").substringBefore("&")
                        val list = remotePlaylists[plId]?.second.orEmpty()
                        val arr = JSONArray()
                        list.forEachIndexed { idx, (vid, itemId) ->
                            arr.put(
                                JSONObject()
                                    .put("id", itemId)
                                    .put(
                                        "snippet",
                                        JSONObject()
                                            .put("title", "Title $vid")
                                            .put("videoOwnerChannelTitle", "Channel $vid")
                                            .put("position", idx)
                                    )
                                    .put("contentDetails", JSONObject().put("videoId", vid))
                            )
                        }
                        200 to JSONObject().put("items", arr).toString()
                    }
                    req.method == "POST" && req.path == "/youtube/v3/playlists" -> {
                        val title = JSONObject(req.body).getJSONObject("snippet").getString("title")
                        val newId = "PLpushed1"
                        remotePlaylists[newId] = title to mutableListOf()
                        200 to JSONObject()
                            .put("id", newId)
                            .put("snippet", JSONObject().put("title", title))
                            .put("status", JSONObject().put("privacyStatus", "private"))
                            .toString()
                    }
                    req.method == "POST" && req.path == "/youtube/v3/playlistItems" -> {
                        val snippet = JSONObject(req.body).getJSONObject("snippet")
                        val plId = snippet.getString("playlistId")
                        val vid = snippet.getJSONObject("resourceId").getString("videoId")
                        val itemId = "PLI-$plId-$vid"
                        remotePlaylists[plId]?.second?.add(vid to itemId)
                        200 to JSONObject()
                            .put("id", itemId)
                            .put("snippet", JSONObject().put("title", "Video $vid").put("position", 0))
                            .toString()
                    }
                    req.method == "DELETE" && req.path == "/youtube/v3/playlistItems" -> {
                        val itemId = req.query.substringAfter("id=").substringBefore("&")
                        remotePlaylists.values.forEach { (_, items) -> items.removeIf { it.second == itemId } }
                        204 to ""
                    }
                    req.method == "DELETE" && req.path == "/youtube/v3/playlists" -> {
                        val plId = req.query.substringAfter("id=").substringBefore("&")
                        remotePlaylists.remove(plId)
                        204 to ""
                    }
                    else -> 404 to "{}"
                }
            }.use { server ->
                try {
                    val dao = db.hampVidDao()
                    val libraryRepo = LibraryRepository(dao)
                    val api = YouTubeAccountApi(
                        httpClient = OkHttpClient(),
                        youtubeBaseUrl = "${server.baseUrl}/youtube/v3",
                        userInfoUrl = "${server.baseUrl}/userinfo"
                    )
                    val authManager = GoogleAuthManager(context, api)
                    authManager.signOut()
                    val syncRepo = YouTubeSyncRepository(authManager, api, libraryRepo)

                    // 1. Anonymous local mode works cleanly without sign-in
                    val localPlId = syncRepo.createPlaylist("Offline Mix", syncToYouTube = false).getOrThrow()
                    syncRepo.addVideoToPlaylistWithSync(
                        localPlId,
                        "localVid123",
                        LocalVideoMetadata("Offline Track", "Local Channel", "")
                    ).getOrThrow()
                    syncRepo.toggleSubscriptionWithSync("UClocalChan99999", "Local Creator", "", false).getOrThrow()

                    assertEquals(1, libraryRepo.playlists.first().size)
                    assertEquals(1, libraryRepo.subscriptions.first().size)
                    assertEquals(0, server.requests.size)

                    // 2. Sync imports remote items while preserving pre-existing local records
                    authManager.setSessionForTesting("valid-token")
                    val summary = syncRepo.syncAll().getOrThrow()
                    assertEquals(1, summary.subscriptionCount)
                    assertEquals(1, summary.playlistCount)
                    assertEquals(1, summary.playlistItemCount)

                    val mergedPlaylists = libraryRepo.playlists.first()
                    assertEquals(2, mergedPlaylists.size)
                    val ytPlaylist = mergedPlaylists.first { it.isSyncedWithYouTube }
                    val localPlaylist = mergedPlaylists.first { !it.isSyncedWithYouTube }
                    assertEquals("YouTube Favorites", ytPlaylist.name)
                    assertEquals(listOf("vid11111111"), ytPlaylist.videoIds)
                    assertEquals("Offline Mix", localPlaylist.name)

                    val mergedSubs = libraryRepo.subscriptions.first()
                    assertEquals(2, mergedSubs.size)
                    assertTrue(mergedSubs.any { it.channelId == "UClocalChan99999" && !it.isSyncedWithYouTube })
                    assertTrue(mergedSubs.any { it.channelId == "UC1111111111111" && it.isSyncedWithYouTube })

                    // 3. Playlist item add/remove syncs directly to YouTube
                    syncRepo.addVideoToPlaylistWithSync(
                        ytPlaylist.id,
                        "vid22222222",
                        LocalVideoMetadata("Second Remote", "Ch", "")
                    ).getOrThrow()
                    assertTrue(remotePlaylists["PLremoteA"]!!.second.any { it.first == "vid22222222" })

                    syncRepo.removeVideoFromPlaylistWithSync(ytPlaylist.id, "vid22222222").getOrThrow()
                    assertFalse(remotePlaylists["PLremoteA"]!!.second.any { it.first == "vid22222222" })

                    // 4. Promote local playlist to YouTube, subscribe remotely, and delete synced playlist
                    val promotedId = syncRepo.pushLocalPlaylistToYouTube(localPlId).getOrThrow()
                    val promoted = libraryRepo.playlists.first().first { it.id == promotedId }
                    assertTrue(promoted.isSyncedWithYouTube)
                    assertEquals("PLpushed1", promoted.remoteId)
                    assertEquals(listOf("localVid123"), promoted.videoIds)
                    assertEquals(listOf("localVid123"), remotePlaylists["PLpushed1"]!!.second.map { it.first })

                    syncRepo.toggleSubscriptionWithSync("UC2222222222222", "New Synced", "", false).getOrThrow()
                    assertTrue(remoteSubs.containsKey("UC2222222222222"))

                    syncRepo.deletePlaylistWithSync(promotedId).getOrThrow()
                    assertFalse(remotePlaylists.containsKey("PLpushed1"))

                    // 5. Sign out clears only YouTube-synced cache and preserves local records
                    val secondLocalId = syncRepo.createPlaylist("Device Only Vault", syncToYouTube = false).getOrThrow()
                    syncRepo.signOutAndClearRemoteCache()
                    val postSignOutPlaylists = libraryRepo.playlists.first()
                    assertEquals(listOf(secondLocalId), postSignOutPlaylists.map { it.id })
                    val postSignOutSubs = libraryRepo.subscriptions.first()
                    assertEquals(listOf("UClocalChan99999"), postSignOutSubs.map { it.channelId })
                    assertNull(authManager.currentAccessToken())
                    assertFalse(authManager.state.value.isSignedIn)
                } finally {
                    db.close()
                }
            }
        }

    @Test
    fun `Phase 4 preserves dual-provenance subscriptions across sync and sign-out and normalizes channel handles`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
                .allowMainThreadQueries()
                .build()

            var returnRemoteOverlap = true
            var subscribeCalls = 0
            MockHttpServer { req ->
                when {
                    req.method == "GET" && req.path == "/youtube/v3/subscriptions" -> {
                        val arr = JSONArray()
                        if (returnRemoteOverlap) {
                            arr.put(
                                JSONObject()
                                    .put("id", "sub-overlap-1")
                                    .put(
                                        "snippet",
                                        JSONObject()
                                            .put("title", "Overlap Channel Remote")
                                            .put("resourceId", JSONObject().put("channelId", "UCoverlap123456"))
                                    )
                            )
                        }
                        if (req.query.contains("forChannelId=UCdupChannel1234")) {
                            arr.clearCompat()
                            arr.put(JSONObject().put("id", "sub-existing-dup"))
                        }
                        200 to JSONObject().put("items", arr).toString()
                    }
                    req.method == "GET" && req.path == "/youtube/v3/playlists" -> {
                        200 to JSONObject().put("items", JSONArray()).toString()
                    }
                    req.method == "GET" && req.path == "/youtube/v3/channels" -> {
                        val handle = req.query.substringAfter("forHandle=").substringBefore("&")
                        val id = if (handle.contains("dup")) "UCdupChannel1234" else "UChandleResolved1"
                        200 to JSONObject()
                            .put("items", JSONArray().put(JSONObject().put("id", id)))
                            .toString()
                    }
                    req.method == "POST" && req.path == "/youtube/v3/subscriptions" -> {
                        subscribeCalls++
                        val chId = JSONObject(req.body).getJSONObject("snippet")
                            .getJSONObject("resourceId").getString("channelId")
                        if (chId == "UCdupChannel1234") {
                            400 to JSONObject().put(
                                "error",
                                JSONObject()
                                    .put("code", 400)
                                    .put("errors", JSONArray().put(JSONObject().put("reason", "subscriptionDuplicate")))
                            ).toString()
                        } else {
                            200 to JSONObject()
                                .put("id", "sub-$chId")
                                .put(
                                    "snippet",
                                    JSONObject()
                                        .put("title", "Handle Creator")
                                        .put("resourceId", JSONObject().put("channelId", chId))
                                )
                                .toString()
                        }
                    }
                    else -> 404 to "{}"
                }
            }.use { server ->
                try {
                    val libraryRepo = LibraryRepository(db.hampVidDao())
                    val api = YouTubeAccountApi(
                        httpClient = OkHttpClient(),
                        youtubeBaseUrl = "${server.baseUrl}/youtube/v3",
                        userInfoUrl = "${server.baseUrl}/userinfo"
                    )
                    val authManager = GoogleAuthManager(context, api)
                    authManager.signOut()
                    val syncRepo = YouTubeSyncRepository(authManager, api, libraryRepo)

                    // Subscribe locally using raw channel URL -> normalized to UCoverlap123456
                    syncRepo.toggleSubscriptionWithSync(
                        channelId = "https://www.youtube.com/channel/UCoverlap123456?sub_confirmation=1",
                        name = "Overlap Local",
                        thumbnail = "",
                        currentlySubscribed = false
                    ).getOrThrow()

                    // Subscribe locally using @handle before sign-in
                    syncRepo.toggleSubscriptionWithSync("@mycreator", "Creator", "", false).getOrThrow()

                    authManager.setSessionForTesting("tok-phase4")
                    syncRepo.syncAll().getOrThrow()

                    val afterSync = libraryRepo.subscriptions.first().associateBy { it.channelId }
                    val overlap = afterSync.getValue("UCoverlap123456")
                    assertTrue(overlap.isLocal)
                    assertTrue(overlap.isRemote)
                    assertTrue(overlap.isSyncedWithYouTube)

                    // Remote unfollows UCoverlap123456 -> keeps local bookmark, clears remote provenance
                    returnRemoteOverlap = false
                    syncRepo.syncAll().getOrThrow()
                    val afterRemoteRemove = libraryRepo.subscriptions.first().associateBy { it.channelId }
                    val demoted = afterRemoteRemove.getValue("UCoverlap123456")
                    assertTrue(demoted.isLocal)
                    assertFalse(demoted.isRemote)
                    assertFalse(demoted.isSyncedWithYouTube)
                    assertNull(demoted.remoteSubscriptionId)

                    // Handle resolves & migrates @mycreator -> UChandleResolved1 without leaving a duplicate row
                    syncRepo.toggleSubscriptionWithSync("@mycreator", "Creator", "", false).getOrThrow()
                    val afterHandleSync = libraryRepo.subscriptions.first()
                    assertFalse(afterHandleSync.any { it.channelId == "@mycreator" })
                    assertTrue(afterHandleSync.any { it.channelId == "UChandleResolved1" && it.isSyncedWithYouTube })

                    // subscriptionDuplicate resolves cleanly and records remoteSubscriptionId
                    syncRepo.toggleSubscriptionWithSync("@dupcreator", "Dup", "", false).getOrThrow()
                    val dup = libraryRepo.getSubscription("UCdupChannel1234")!!
                    assertTrue(dup.isSyncedWithYouTube)
                    assertEquals("sub-existing-dup", dup.remoteSubscriptionId)

                    // Sign-out detaches remote overlap while preserving local subs
                    returnRemoteOverlap = true
                    syncRepo.syncAll().getOrThrow()
                    syncRepo.signOutAndClearRemoteCache()
                    val afterSignOut = libraryRepo.subscriptions.first().associateBy { it.channelId }
                    assertTrue(afterSignOut.containsKey("UCoverlap123456"))
                    assertFalse(afterSignOut.getValue("UCoverlap123456").isRemote)
                    assertTrue(afterSignOut.getValue("UCoverlap123456").isLocal)
                    assertFalse(afterSignOut.containsKey("UCdupChannel1234"))
                } finally {
                    db.close()
                }
            }
        }

    @Test
    fun `pushLocalPlaylistToYouTube resumes partial failure idempotently without duplicating remote playlist`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
                .allowMainThreadQueries()
                .build()

            var createPlaylistCount = 0
            val uploadedVideos = mutableListOf<String>()
            var failOnSecondVideo = true

            MockHttpServer { req ->
                when {
                    req.method == "POST" && req.path == "/youtube/v3/playlists" -> {
                        createPlaylistCount++
                        200 to JSONObject()
                            .put("id", "PLidemp$createPlaylistCount")
                            .put("snippet", JSONObject().put("title", "Roadtrip"))
                            .put("status", JSONObject().put("privacyStatus", "private"))
                            .toString()
                    }
                    req.method == "POST" && req.path == "/youtube/v3/playlistItems" -> {
                        val vid = JSONObject(req.body).getJSONObject("snippet")
                            .getJSONObject("resourceId").getString("videoId")
                        if (failOnSecondVideo && vid == "vidTwo22222") {
                            500 to JSONObject().put("error", JSONObject().put("message", "Transient outage")).toString()
                        } else {
                            uploadedVideos.add(vid)
                            200 to JSONObject()
                                .put("id", "PLI-$vid")
                                .put("snippet", JSONObject().put("title", vid).put("position", 0))
                                .toString()
                        }
                    }
                    else -> 404 to "{}"
                }
            }.use { server ->
                try {
                    val libraryRepo = LibraryRepository(db.hampVidDao())
                    val api = YouTubeAccountApi(
                        httpClient = OkHttpClient(),
                        youtubeBaseUrl = "${server.baseUrl}/youtube/v3",
                        userInfoUrl = "${server.baseUrl}/userinfo"
                    )
                    val authManager = GoogleAuthManager(context, api)
                    authManager.setSessionForTesting("tok-idemp")
                    val syncRepo = YouTubeSyncRepository(authManager, api, libraryRepo)

                    val localId = syncRepo.createPlaylist("Roadtrip", syncToYouTube = false).getOrThrow()
                    libraryRepo.addVideoToPlaylist(localId, "vidOne11111", LocalVideoMetadata("One", "C1", ""))
                    libraryRepo.addVideoToPlaylist(localId, "vidTwo22222", LocalVideoMetadata("Two", "C2", ""))

                    // First attempt fails on 2nd video after creating playlist & uploading 1st video
                    val firstTry = syncRepo.pushLocalPlaylistToYouTube(localId)
                    assertTrue(firstTry.isFailure)
                    assertEquals(1, createPlaylistCount)
                    assertEquals(listOf("vidOne11111"), uploadedVideos)
                    assertEquals("PLidemp1", libraryRepo.getPlaylist(localId)?.remoteId)
                    assertEquals("PLI-vidOne11111", libraryRepo.getPlaylistItem(localId, "vidOne11111")?.remoteItemId)

                    // Second attempt reuses PLidemp1 and skips vidOne11111
                    failOnSecondVideo = false
                    val promotedId = syncRepo.pushLocalPlaylistToYouTube(localId).getOrThrow()
                    assertEquals("yt-PLidemp1", promotedId)
                    assertEquals(1, createPlaylistCount)
                    assertEquals(listOf("vidOne11111", "vidTwo22222"), uploadedVideos)
                    val promoted = libraryRepo.playlists.first().single { it.id == promotedId }
                    assertTrue(promoted.isSyncedWithYouTube)
                    assertEquals(listOf("vidOne11111", "vidTwo22222"), promoted.videoIds)
                } finally {
                    db.close()
                }
            }
        }

    @Test
    fun `YouTubeAccountApi guards repeated pagination tokens and fetches playlist items across multiple playlists`() =
        runBlocking {
            var playlistItemCalls = 0
            MockHttpServer { req ->
                when {
                    req.method == "GET" && req.path == "/youtube/v3/subscriptions" -> {
                        // Server mistakenly loops the exact same nextPageToken forever
                        200 to JSONObject()
                            .put("nextPageToken", "stuck-token")
                            .put(
                                "items",
                                JSONArray().put(
                                    JSONObject()
                                        .put("id", "sub-loop")
                                        .put(
                                            "snippet",
                                            JSONObject()
                                                .put("title", "Looping Channel")
                                                .put("resourceId", JSONObject().put("channelId", "UCloop12345678"))
                                        )
                                )
                            )
                            .toString()
                    }
                    req.method == "GET" && req.path == "/youtube/v3/playlists" -> {
                        val arr = JSONArray()
                        for (i in 1..6) {
                            arr.put(
                                JSONObject()
                                    .put("id", "PL-$i")
                                    .put("snippet", JSONObject().put("title", "Playlist $i"))
                                    .put("status", JSONObject().put("privacyStatus", "private"))
                                    .put("contentDetails", JSONObject().put("itemCount", 1))
                            )
                        }
                        200 to JSONObject().put("items", arr).toString()
                    }
                    req.method == "GET" && req.path == "/youtube/v3/playlistItems" -> {
                        playlistItemCalls++
                        val plId = req.query.substringAfter("playlistId=").substringBefore("&")
                        val vid = "vid${plId.replace("-", "")}0000"
                        200 to JSONObject().put(
                            "items",
                            JSONArray().put(
                                JSONObject()
                                    .put("id", "PLI-$plId")
                                    .put("snippet", JSONObject().put("title", "Video $plId").put("position", 0))
                                    .put("contentDetails", JSONObject().put("videoId", vid))
                            )
                        ).toString()
                    }
                    else -> 404 to "{}"
                }
            }.use { server ->
                val api = YouTubeAccountApi(
                    httpClient = OkHttpClient(),
                    youtubeBaseUrl = "${server.baseUrl}/youtube/v3",
                    userInfoUrl = "${server.baseUrl}/userinfo"
                )
                val subs = api.fetchSubscriptions("tok-loop", maxPages = 10)
                assertEquals(1, subs.size)
                assertEquals(2, server.requests.count { it.path == "/youtube/v3/subscriptions" })

                val playlists = api.fetchPlaylistsWithItems("tok-loop")
                assertEquals(6, playlists.size)
                assertEquals(6, playlistItemCalls)
                assertEquals((1..6).map { "PL-$it" }, playlists.map { it.playlistId })
            }
        }

    @Test
    fun `LibraryRepository prunes history to 100 and video_catalog while retaining liked and saved references`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            try {
                val dao = db.hampVidDao()
                val repo = LibraryRepository(dao)

                repo.toggleLike("likedRefVid1", LocalVideoMetadata("Liked Keep", "Ch", ""), currentlyLiked = false)
                for (i in 1..115) {
                    repo.recordHistory(
                        "histVid$i",
                        LocalVideoMetadata("Title $i", "Channel", ""),
                        progress = 0.25f
                    )
                }
                assertEquals(100, repo.history.first().size)

                // Insert 520 unreferenced catalog rows directly and prune
                val extraCatalog = (1..520).map { idx ->
                    com.hamp.vid.data.db.VideoCatalogEntity(
                        videoId = "extraCat$idx",
                        title = "Extra $idx",
                        channel = "Ch",
                        thumbnail = "",
                        updatedAt = idx.toLong()
                    )
                }
                dao.upsertVideoCatalogList(extraCatalog)
                dao.pruneVideoCatalog(keepLimit = 500)

                val catalog = repo.videoCatalog.first()
                assertTrue(catalog.containsKey("likedRefVid1"))
                assertTrue(catalog.containsKey("histVid115"))
                assertFalse(catalog.containsKey("extraCat1"))

                // clearHistory purges unreferenced history metadata while retaining liked entries
                repo.clearHistory()
                assertTrue(repo.history.first().isEmpty())
                val catalogAfterClear = repo.videoCatalog.first()
                assertTrue(catalogAfterClear.containsKey("likedRefVid1"))
                assertFalse(catalogAfterClear.containsKey("histVid115"))
            } finally {
                db.close()
            }
        }

    @Test
    fun `signOutAndClearRemoteCache prevents stale in-flight syncAll from repopulating Room or auth state`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
                .allowMainThreadQueries()
                .build()

            val playlistsHit = CountDownLatch(1)
            val allowPlaylistsContinue = CountDownLatch(1)

            MockHttpServer { req ->
                when {
                    req.method == "GET" && req.path == "/youtube/v3/subscriptions" -> {
                        200 to JSONObject().put(
                            "items",
                            JSONArray().put(
                                JSONObject()
                                    .put("id", "sub-race-1")
                                    .put(
                                        "snippet",
                                        JSONObject()
                                            .put("title", "Race Channel")
                                            .put("resourceId", JSONObject().put("channelId", "UCrace12345678"))
                                    )
                            )
                        ).toString()
                    }
                    req.method == "GET" && req.path == "/youtube/v3/playlists" -> {
                        playlistsHit.countDown()
                        allowPlaylistsContinue.await(5, TimeUnit.SECONDS)
                        200 to JSONObject().put(
                            "items",
                            JSONArray().put(
                                JSONObject()
                                    .put("id", "PLrace1")
                                    .put("snippet", JSONObject().put("title", "Should Not Leak"))
                                    .put("status", JSONObject().put("privacyStatus", "private"))
                                    .put("contentDetails", JSONObject().put("itemCount", 0))
                            )
                        ).toString()
                    }
                    else -> 404 to "{}"
                }
            }.use { server ->
                try {
                    val libraryRepo = LibraryRepository(db.hampVidDao())
                    val api = YouTubeAccountApi(
                        httpClient = OkHttpClient(),
                        youtubeBaseUrl = "${server.baseUrl}/youtube/v3",
                        userInfoUrl = "${server.baseUrl}/userinfo"
                    )
                    val authManager = GoogleAuthManager(context, api)
                    authManager.setSessionForTesting("tok-race")
                    val syncRepo = YouTubeSyncRepository(authManager, api, libraryRepo)

                    val syncJob = async(Dispatchers.IO) { syncRepo.syncAll() }
                    assertTrue(playlistsHit.await(5, TimeUnit.SECONDS))

                    // Sign out while syncAll HTTP request is suspended mid-flight
                    syncRepo.signOutAndClearRemoteCache()
                    allowPlaylistsContinue.countDown()

                    val syncResult = syncJob.await()
                    assertTrue(syncResult.isFailure)
                    assertTrue(libraryRepo.subscriptions.first().isEmpty())
                    assertTrue(libraryRepo.playlists.first().isEmpty())
                    assertFalse(authManager.state.value.isSignedIn)
                    assertFalse(authManager.state.value.hasYouTubeScope)
                    assertNull(authManager.currentAccessToken())
                } finally {
                    allowPlaylistsContinue.countDown()
                    db.close()
                }
            }
        }

    @Test
    fun `promoteLocalPlaylistToSynced fails cleanly without creating a ghost playlist when deleted`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            try {
                val repo = LibraryRepository(db.hampVidDao())
                val localId = repo.createPlaylist("Ephemeral", ).orEmpty()
                repo.deletePlaylist(localId)

                var failed = false
                try {
                    repo.promoteLocalPlaylistToSynced(localId, "PLghost999", emptyMap())
                } catch (_: IllegalStateException) {
                    failed = true
                }
                assertTrue(failed)
                assertTrue(repo.playlists.first().isEmpty())
            } finally {
                db.close()
            }
        }

    @Test
    fun `YouTubeAccountApi fetchPlaylistsWithItems isolates single playlist 403 error without aborting sync`() =
        runBlocking {
            MockHttpServer { req ->
                when {
                    req.method == "GET" && req.path == "/youtube/v3/playlists" -> {
                        200 to JSONObject().put(
                            "items",
                            JSONArray()
                                .put(
                                    JSONObject()
                                        .put("id", "PLforbidden")
                                        .put("snippet", JSONObject().put("title", "Restricted Mix"))
                                        .put("status", JSONObject().put("privacyStatus", "private"))
                                        .put("contentDetails", JSONObject().put("itemCount", 2))
                                )
                                .put(
                                    JSONObject()
                                        .put("id", "PLaccessible")
                                        .put("snippet", JSONObject().put("title", "Accessible Mix"))
                                        .put("status", JSONObject().put("privacyStatus", "private"))
                                        .put("contentDetails", JSONObject().put("itemCount", 1))
                                )
                        ).toString()
                    }
                    req.method == "GET" && req.path == "/youtube/v3/playlistItems" && req.query.contains("playlistId=PLforbidden") -> {
                        403 to JSONObject().put(
                            "error",
                            JSONObject()
                                .put("code", 403)
                                .put("message", "Playlist forbidden")
                                .put("errors", JSONArray().put(JSONObject().put("reason", "channelClosed")))
                        ).toString()
                    }
                    req.method == "GET" && req.path == "/youtube/v3/playlistItems" && req.query.contains("playlistId=PLaccessible") -> {
                        200 to JSONObject().put(
                            "items",
                            JSONArray().put(
                                JSONObject()
                                    .put("id", "PLI-ok-1")
                                    .put("snippet", JSONObject().put("title", "Working Video").put("position", 0))
                                    .put("contentDetails", JSONObject().put("videoId", "dQw4w9WgXcQ"))
                            )
                        ).toString()
                    }
                    else -> 404 to "{}"
                }
            }.use { server ->
                val api = YouTubeAccountApi(
                    httpClient = OkHttpClient(),
                    youtubeBaseUrl = "${server.baseUrl}/youtube/v3",
                    userInfoUrl = "${server.baseUrl}/userinfo"
                )
                val playlists = api.fetchPlaylistsWithItems("tok-partial")
                assertEquals(2, playlists.size)
                val forbidden = playlists.first { it.playlistId == "PLforbidden" }
                val accessible = playlists.first { it.playlistId == "PLaccessible" }
                assertTrue(forbidden.items.isEmpty())
                assertEquals(listOf("dQw4w9WgXcQ"), accessible.items.map { it.videoId })
            }
        }

    @Test
    fun `GoogleAuthManager handles legacy null-intent cancellation cleanly without error`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val api = YouTubeAccountApi(OkHttpClient())
            val authManager = GoogleAuthManager(context, api)
            authManager.signOut()

            val result = authManager.handleLegacyGoogleSignInResult(
                activity = null,
                resultCode = android.app.Activity.RESULT_CANCELED,
                data = null,
                onResolutionNeeded = {}
            )
            assertFalse(result)
            assertFalse(authManager.state.value.isAuthorizing)
            assertNull(authManager.state.value.errorMessage)
            assertTrue(authManager.state.value.statusMessage?.contains("cancelled", ignoreCase = true) == true)
        }

    @Test
    fun `GoogleAuthManager handles consent null-intent cancellation, cooldown fallback heuristic, and silent startup sync errors`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            MockHttpServer { _ ->
                503 to JSONObject().put("error", JSONObject().put("message", "Temporary outage")).toString()
            }.use { server ->
                try {
                    val libraryRepo = LibraryRepository(db.hampVidDao())
                    val api = YouTubeAccountApi(
                        httpClient = OkHttpClient(),
                        youtubeBaseUrl = "${server.baseUrl}/youtube/v3",
                        userInfoUrl = "${server.baseUrl}/userinfo"
                    )
                    val authManager = GoogleAuthManager(context, api)
                    authManager.signOut()

                    // Fast abort or GMS/CredMan errors trigger legacy fallback; slow user dismissal stays cancelled
                    assertTrue(authManager.shouldFallbackOnCredentialCancel(150L, null))
                    assertTrue(authManager.shouldFallbackOnCredentialCancel(850L, "No credentials available"))
                    assertTrue(authManager.shouldFallbackOnCredentialCancel(1200L, "16: Caller has been temporarily blocked"))
                    assertTrue(authManager.shouldFallbackOnCredentialCancel(1200L, "Internal error"))
                    assertFalse(authManager.shouldFallbackOnCredentialCancel(1200L, "User cancelled the selector"))

                    // Null-intent consent cancel clears isAuthorizing cleanly without throwing GMS code 8
                    val consentRes = authManager.handleAuthorizationIntentResult(
                        data = null,
                        resultCode = android.app.Activity.RESULT_CANCELED
                    )
                    assertFalse(consentRes)
                    assertFalse(authManager.state.value.isAuthorizing)
                    assertTrue(authManager.state.value.errorMessage?.contains("cancelled", ignoreCase = true) == true)

                    // Background startup sync (silentErrors = true) does not surface red errorMessage on transient outage
                    authManager.clearMessages()
                    authManager.setSessionForTesting("tok-silent")
                    val syncRepo = YouTubeSyncRepository(authManager, api, libraryRepo)
                    val syncRes = syncRepo.syncAll(silentErrors = true)
                    assertTrue(syncRes.isFailure)
                    assertFalse(authManager.state.value.isSyncing)
                    assertNull(authManager.state.value.errorMessage)
                } finally {
                    db.close()
                }
            }
        }

    @Test
    fun `GoogleAuthManager hydrates persisted session off constructor and validates startup token path`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val prefs = context.getSharedPreferences("hampvid_google_account_prefs", Context.MODE_PRIVATE)
            prefs.edit()
                .putBoolean("signed_in", true)
                .putString("email", "persisted@example.com")
                .putString("display_name", "Persisted User")
                .putLong("last_synced_at", 1_700_000_000_000L)
                .commit()

            try {
                val api = YouTubeAccountApi(OkHttpClient())
                val authManager = GoogleAuthManager(context, api)
                // Constructor does not block reading persisted SharedPreferences synchronously
                assertFalse(authManager.state.value.isSignedIn)

                authManager.hydratePersistedState()
                assertTrue(authManager.state.value.isSignedIn)
                assertEquals("persisted@example.com", authManager.state.value.email)
                assertEquals("Persisted User", authManager.state.value.displayName)
                assertEquals(1_700_000_000_000L, authManager.state.value.lastSyncedAt)

                authManager.setSessionForTesting("tok-startup")
                assertTrue(authManager.ensureSilentSessionOnStartup())
            } finally {
                prefs.edit().clear().commit()
            }
        }

    private fun JSONArray.clearCompat() {
        while (length() > 0) remove(length() - 1)
    }
}
