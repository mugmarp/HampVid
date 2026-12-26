package com.hamp.vid.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.GoogleAuthManager
import com.hamp.vid.data.account.YouTubeAccountApi
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.innertube.InnerTubeClient
import com.hamp.vid.ui.player.PlayerViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DislikePersistenceTest {

    private fun createPlayerVm(
        context: Context,
        libRepo: LibraryRepository,
        videoId: String
    ): PlayerViewModel {
        val innerTube = InnerTubeClient()
        val ytRepo = YouTubeRepository(innerTube)
        val dlRepo = DownloadRepository(context, ytRepo)
        val authMgr = GoogleAuthManager(context, YouTubeAccountApi(innerTube.httpClient))
        val syncRepo = YouTubeSyncRepository(authMgr, YouTubeAccountApi(innerTube.httpClient), libRepo)
        return PlayerViewModel(
            videoId = videoId,
            initialTitle = "Sample Video",
            initialChannel = "Sample Channel",
            initialThumbnail = "https://img.example.com/t.jpg",
            localUri = "file:///storage/emulated/0/offline.mp4",
            youTubeRepository = ytRepo,
            libraryRepository = libRepo,
            downloadRepository = dlRepo,
            youTubeSyncRepository = syncRepo,
            playbackPreferences = InMemoryPlaybackPreferences(true)
        )
    }

    @Test
    fun `MIGRATION_4_5 creates dislikes table and preserves existing likes and history`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_4_5_${System.nanoTime()}.db"
        try {
            val v4Helper = object : SQLiteOpenHelper(context, dbName, null, 4) {
                override fun onCreate(db: SQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE `history` (`videoId` TEXT NOT NULL, `title` TEXT NOT NULL, `channel` TEXT NOT NULL, `thumbnail` TEXT NOT NULL, `progress` REAL NOT NULL, `lastWatchedAt` INTEGER NOT NULL, PRIMARY KEY(`videoId`))"
                    )
                    db.execSQL(
                        "CREATE TABLE `likes` (`videoId` TEXT NOT NULL, `title` TEXT NOT NULL, `channel` TEXT NOT NULL, `thumbnail` TEXT NOT NULL, `likedAt` INTEGER NOT NULL, PRIMARY KEY(`videoId`))"
                    )
                    db.execSQL(
                        "CREATE TABLE `saves` (`videoId` TEXT NOT NULL, `title` TEXT NOT NULL, `channel` TEXT NOT NULL, `thumbnail` TEXT NOT NULL, `savedAt` INTEGER NOT NULL, PRIMARY KEY(`videoId`))"
                    )
                    db.execSQL(
                        "CREATE TABLE `playlists` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `isPrivate` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `source` TEXT NOT NULL, `remoteId` TEXT, `syncedAt` INTEGER, PRIMARY KEY(`id`))"
                    )
                    db.execSQL(
                        "CREATE TABLE `playlist_items` (`playlistId` TEXT NOT NULL, `videoId` TEXT NOT NULL, `position` INTEGER NOT NULL, `remoteItemId` TEXT, PRIMARY KEY(`playlistId`, `videoId`), FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                    )
                    db.execSQL("CREATE INDEX `index_playlist_items_playlistId` ON `playlist_items` (`playlistId`)")
                    db.execSQL(
                        "CREATE TABLE `subscriptions` (`channelId` TEXT NOT NULL, `name` TEXT NOT NULL, `thumbnail` TEXT NOT NULL, `subscribedAt` INTEGER NOT NULL, `source` TEXT NOT NULL, `remoteSubscriptionId` TEXT, `isLocal` INTEGER NOT NULL, `isRemote` INTEGER NOT NULL, PRIMARY KEY(`channelId`))"
                    )
                    db.execSQL(
                        "CREATE TABLE `video_catalog` (`videoId` TEXT NOT NULL, `title` TEXT NOT NULL, `channel` TEXT NOT NULL, `thumbnail` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`videoId`))"
                    )
                    db.execSQL(
                        "CREATE TABLE `offline_video_extras` (`videoId` TEXT NOT NULL, `title` TEXT NOT NULL, `channel` TEXT NOT NULL, `channelId` TEXT NOT NULL, `thumbnail` TEXT NOT NULL, `description` TEXT NOT NULL, `publishedAt` TEXT NOT NULL, `views` TEXT NOT NULL, `likes` TEXT NOT NULL, `duration` TEXT, `durationSeconds` INTEGER NOT NULL, `commentsJson` TEXT NOT NULL, `commentCount` INTEGER, `commentsDisabled` INTEGER NOT NULL, `captionsJson` TEXT NOT NULL, `captionsLang` TEXT, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`videoId`))"
                    )
                    db.execSQL(
                        "INSERT INTO likes(videoId, title, channel, thumbnail, likedAt) VALUES('liked_v4', 'Liked Title', 'Ch', '', 1000)"
                    )
                    db.execSQL(
                        "INSERT INTO history(videoId, title, channel, thumbnail, progress, lastWatchedAt) VALUES('hist_v4', 'Hist Title', 'Ch', '', 0.4, 2000)"
                    )
                }

                override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }
            v4Helper.writableDatabase.close()
            v4Helper.close()

            val db = Room.databaseBuilder(context, HampVidDatabase::class.java, dbName)
                .addMigrations(
                    HampVidDatabase.MIGRATION_4_5,
                    HampVidDatabase.MIGRATION_5_6
                )
                .allowMainThreadQueries()
                .build()
            try {
                val repo = LibraryRepository(db.hampVidDao())
                assertEquals(listOf("liked_v4"), repo.likedVideoIds.first())
                assertEquals(listOf("hist_v4"), repo.history.first().map { it.videoId })
                assertTrue(repo.dislikedVideoIds.first().isEmpty())

                repo.setDisliked("disliked_after_migration", disliked = true)
                assertTrue(repo.isVideoDisliked("disliked_after_migration"))
                assertEquals(setOf("disliked_after_migration"), repo.dislikedVideoIds.first())
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `LibraryRepository persists dislikes and resetAllLocalData clears them`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LibraryRepository(db.hampVidDao())
            assertFalse(repo.isVideoDisliked("vid_1"))

            repo.setDisliked("vid_1", disliked = true)
            repo.setDisliked("vid_2", disliked = true)
            assertTrue(repo.isVideoDisliked("vid_1"))
            assertEquals(setOf("vid_1", "vid_2"), repo.dislikedVideoIds.first())

            repo.setDisliked("vid_1", disliked = false)
            assertFalse(repo.isVideoDisliked("vid_1"))
            assertEquals(setOf("vid_2"), repo.dislikedVideoIds.first())

            repo.resetAllLocalData()
            assertTrue(repo.dislikedVideoIds.first().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `PlayerViewModel persists dislike across recreation and clears it on like`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LibraryRepository(db.hampVidDao())
            val firstVm = createPlayerVm(context, repo, "vid_dislike_persist")

            firstVm.toggleDislike()
            withTimeout(2_000L) {
                while (!repo.isVideoDisliked("vid_dislike_persist")) {
                    ShadowLooper.idleMainLooper()
                    kotlinx.coroutines.delay(15L)
                }
            }
            assertTrue(repo.isVideoDisliked("vid_dislike_persist"))

            // Recreate PlayerViewModel against the same Room database and observe isDisliked
            val secondVm = createPlayerVm(context, repo, "vid_dislike_persist")
            val collectorJob = launch { secondVm.isDisliked.collect { } }
            try {
                withTimeout(2_000L) {
                    while (!secondVm.isDisliked.value) {
                        ShadowLooper.idleMainLooper()
                        kotlinx.coroutines.delay(15L)
                    }
                }
                assertTrue(secondVm.isDisliked.value)

                secondVm.toggleLike()
                withTimeout(2_000L) {
                    while (repo.isVideoDisliked("vid_dislike_persist") || "vid_dislike_persist" !in repo.likedVideoIds.first()) {
                        ShadowLooper.idleMainLooper()
                        kotlinx.coroutines.delay(15L)
                    }
                }
                assertFalse(repo.isVideoDisliked("vid_dislike_persist"))
                assertTrue("vid_dislike_persist" in repo.likedVideoIds.first())
            } finally {
                collectorJob.cancel()
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `like and dislike conflict resolution enforces mutual exclusivity by timestamp`() = runBlocking {
        // Pure Firestore helper checks
        assertEquals(
            false to true,
            com.hamp.vid.data.cloud.FirestoreLibraryRepository.resolveLikeDislike(
                liked = true, likedAtMs = 100L, disliked = true, dislikedAtMs = 200L
            )
        )
        assertEquals(
            true to false,
            com.hamp.vid.data.cloud.FirestoreLibraryRepository.resolveLikeDislike(
                liked = true, likedAtMs = 300L, disliked = true, dislikedAtMs = 200L
            )
        )
        assertEquals(
            false to true,
            com.hamp.vid.data.cloud.FirestoreLibraryRepository.mergeLikeDislikeFlags(
                existingLiked = true, existingLikedAtMs = 100L,
                existingDisliked = false, existingDislikedAtMs = 0L,
                localLiked = false, localLikedAtMs = 0L,
                localDisliked = true, localDislikedAtMs = 250L
            )
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LibraryRepository(db.hampVidDao())

            // Cloud item with both liked and disliked -> newer dislike wins
            repo.mergeLibraryItemsFromCloud(
                listOf(
                    com.hamp.vid.data.cloud.CloudLibraryItem(
                        id = "vid_conflict_cloud",
                        videoId = "vid_conflict_cloud",
                        title = "Conflict",
                        channel = "Ch",
                        thumbnail = "",
                        liked = true,
                        likedAtMs = 1_000L,
                        disliked = true,
                        dislikedAtMs = 2_000L
                    )
                )
            )
            assertFalse(repo.isVideoLiked("vid_conflict_cloud"))
            assertTrue(repo.isVideoDisliked("vid_conflict_cloud"))

            // Backup import with both liked and disliked -> newer like wins, older dislike is cleared
            val payload = HampVidBackupPayload(
                schemaVersion = HampVidBackupPayload.CURRENT_SCHEMA_VERSION,
                exportedAtMs = 5_000L,
                playlists = emptyList(),
                subscriptions = emptyList(),
                likes = listOf(BackupVideoEntry("vid_conflict_backup", "Title", "Ch", "", 3_000L)),
                saves = emptyList(),
                history = emptyList(),
                dislikes = listOf(BackupVideoEntry("vid_conflict_backup", "", "", "", 1_500L))
            )
            repo.importBackupMerge(payload)
            assertTrue(repo.isVideoLiked("vid_conflict_backup"))
            assertFalse(repo.isVideoDisliked("vid_conflict_backup"))

            // setDisliked clears existing like locally and keeps mutual exclusivity
            repo.setDisliked("vid_conflict_backup", disliked = true, meta = LocalVideoMetadata("Title", "Ch", ""))
            assertFalse(repo.isVideoLiked("vid_conflict_backup"))
            assertTrue(repo.isVideoDisliked("vid_conflict_backup"))
        } finally {
            db.close()
        }
    }
}
