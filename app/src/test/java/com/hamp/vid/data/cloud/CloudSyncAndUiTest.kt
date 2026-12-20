package com.hamp.vid.data.cloud

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.account.GoogleAuthManager
import com.hamp.vid.data.account.YouTubeAccountApi
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.innertube.AndroidBotGuardPoTokenProvider
import com.hamp.vid.data.innertube.InnerTubeClient
import com.hamp.vid.ui.profile.ProfileScreen
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.settings.SettingsScreen
import com.hamp.vid.ui.theme.HampVidTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CloudSyncAndUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `FirestoreDocIds safeDocId enforces rule regex and hashes handles deterministically`() {
        val validRegex = Regex("^[a-zA-Z0-9_\\-]+$")
        assertEquals("dQw4w9WgXcQ", FirestoreDocIds.safeDocId("dQw4w9WgXcQ"))
        assertEquals("local-1700000000-abc123", FirestoreDocIds.safeDocId("local-1700000000-abc123"))

        val hashedHandle = FirestoreDocIds.safeDocId("@creator_handle")
        assertTrue(hashedHandle.startsWith("doc_"))
        assertTrue(validRegex.matches(hashedHandle))
        assertEquals(hashedHandle, FirestoreDocIds.safeDocId("@creator_handle"))

        val hashedSlash = FirestoreDocIds.safeDocId("channel/with/slashes")
        assertTrue(validRegex.matches(hashedSlash))

        val tooLong = "a".repeat(200)
        val hashedLong = FirestoreDocIds.safeDocId(tooLong)
        assertTrue(hashedLong.length <= 128)
        assertTrue(validRegex.matches(hashedLong))
    }

    @Test
    fun `LibraryRepository merges cloud snapshots idempotently and respects history freshness`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LibraryRepository(db.hampVidDao())

            // Existing newer watch progress locally should not be overwritten by older cloud progress
            repo.recordHistory(
                videoId = "vidNewLocal",
                meta = com.hamp.vid.data.db.LocalVideoMetadata("Local Title", "Local Ch", "https://img/1.jpg"),
                progress = 0.8f
            )
            val snapshotTime = repo.history.first().first { it.videoId == "vidNewLocal" }.lastWatchedAt

            repo.mergeLibraryItemsFromCloud(
                listOf(
                    CloudLibraryItem(
                        id = "vidNewLocal",
                        videoId = "vidNewLocal",
                        title = "Older Cloud Title",
                        channel = "Cloud Ch",
                        thumbnail = "https://img/1.jpg",
                        liked = true,
                        saved = false,
                        watchProgress = 0.2,
                        lastWatchedAtMs = (snapshotTime - 5_000L).coerceAtLeast(1L)
                    ),
                    CloudLibraryItem(
                        id = "vidCloudOnly",
                        videoId = "vidCloudOnly",
                        title = "Cloud Only Video",
                        channel = "Creator Cloud",
                        thumbnail = "https://img/2.jpg",
                        liked = false,
                        saved = true,
                        watchProgress = 0.45,
                        lastWatchedAtMs = 9_999L
                    )
                )
            )
            repo.mergePlaylistsFromCloud(
                listOf(
                    CloudPlaylistRecord(
                        id = "local-cloud-1",
                        name = "Synced Watch Mix",
                        privateOnly = true,
                        source = "local",
                        videoIds = listOf("vidCloudOnly", "vidNewLocal"),
                        createdAtMs = 5_000L
                    )
                )
            )
            repo.mergeSubscriptionsFromCloud(
                listOf(
                    CloudSubscriptionRecord(
                        id = "UCcloud123",
                        channelId = "UCcloud123",
                        name = "Cloud Sub Channel",
                        thumbnail = "https://img/ch.jpg",
                        source = "local",
                        localFlag = true,
                        remoteFlag = false,
                        subscribedAtMs = 4_000L
                    )
                )
            )

            val historyById = repo.history.first().associateBy { it.videoId }
            assertEquals(0.8f, historyById.getValue("vidNewLocal").progress, 0.001f)
            assertEquals("Cloud Only Video", historyById.getValue("vidCloudOnly").title)

            assertTrue("vidNewLocal" in repo.likedVideoIds.first())
            assertTrue("vidCloudOnly" in repo.savedVideoIds.first())

            val pls = repo.playlists.first()
            assertEquals(1, pls.size)
            assertEquals(listOf("vidCloudOnly", "vidNewLocal"), pls[0].videoIds)

            val subs = repo.subscriptions.first()
            assertEquals(1, subs.size)
            assertEquals("UCcloud123", subs[0].channelId)
        } finally {
            db.close()
        }
    }

    @Test
    fun `ProfileScreen displays local anonymous and Google Sign-In controls`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val libraryRepo = LibraryRepository(db.hampVidDao())
            val innerTube = InnerTubeClient()
            val ytRepo = YouTubeRepository(innerTube, AndroidBotGuardPoTokenProvider(context, innerTube.httpClient))
            val downloadRepo = DownloadRepository(context, ytRepo)
            val api = YouTubeAccountApi(OkHttpClient())
            val authManager = GoogleAuthManager(context, api)
            val syncRepo = YouTubeSyncRepository(authManager, api, libraryRepo)
            val vm = ProfileSettingsViewModel(libraryRepo, downloadRepo, syncRepo)

            composeRule.setContent {
                HampVidTheme {
                    ProfileScreen(
                        viewModel = vm,
                        onOpenSettings = {},
                        onOpenLibraryTab = {}
                    )
                }
            }
            composeRule.onNodeWithTag("profile_google_signin_button").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Sign in with Google").assertIsDisplayed()
            composeRule.onNodeWithText("Local Library").assertIsDisplayed()
        } finally {
            db.close()
        }
    }

    @Test
    fun `SettingsScreen displays storage privacy and clear data controls`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val libraryRepo = LibraryRepository(db.hampVidDao())
            val innerTube = InnerTubeClient()
            val ytRepo = YouTubeRepository(innerTube, AndroidBotGuardPoTokenProvider(context, innerTube.httpClient))
            val downloadRepo = DownloadRepository(context, ytRepo)
            val api = YouTubeAccountApi(OkHttpClient())
            val authManager = GoogleAuthManager(context, api)
            val syncRepo = YouTubeSyncRepository(authManager, api, libraryRepo)
            val vm = ProfileSettingsViewModel(libraryRepo, downloadRepo, syncRepo)

            composeRule.setContent {
                HampVidTheme {
                    SettingsScreen(
                        viewModel = vm,
                        onBack = {},
                        onOpenAccount = {},
                        onOpenPlayback = {},
                        onOpenStorage = {},
                        onOpenSubscriptions = {},
                        onOpenAbout = {}
                    )
                }
            }
            composeRule.onNodeWithTag("settings_category_account").assertIsDisplayed()
            composeRule.onNodeWithTag("settings_category_playback").assertIsDisplayed()
            composeRule.onNodeWithTag("settings_category_storage").assertIsDisplayed()
            composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("settings_category_subscriptions"))
            composeRule.onNodeWithTag("settings_category_subscriptions").assertIsDisplayed()
            composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("settings_category_appearance"))
            composeRule.onNodeWithTag("settings_category_appearance").assertIsDisplayed()
            composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("settings_category_about"))
            composeRule.onNodeWithTag("settings_category_about").assertIsDisplayed()
        } finally {
            db.close()
        }
    }

    @Test
    fun `Settings sub-screens display playback toggles and storage controls`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val libraryRepo = LibraryRepository(db.hampVidDao())
            val innerTube = InnerTubeClient()
            val ytRepo = YouTubeRepository(innerTube, AndroidBotGuardPoTokenProvider(context, innerTube.httpClient))
            val downloadRepo = DownloadRepository(context, ytRepo)
            val api = YouTubeAccountApi(OkHttpClient())
            val authManager = GoogleAuthManager(context, api)
            val syncRepo = YouTubeSyncRepository(authManager, api, libraryRepo)
            val vm = ProfileSettingsViewModel(libraryRepo, downloadRepo, syncRepo)

            val showStorage = androidx.compose.runtime.mutableStateOf(false)
            composeRule.setContent {
                HampVidTheme {
                    if (showStorage.value) {
                        com.hamp.vid.ui.settings.SettingsStorageScreen(viewModel = vm, onBack = {})
                    } else {
                        com.hamp.vid.ui.settings.SettingsPlaybackScreen(viewModel = vm, onBack = {})
                    }
                }
            }
            composeRule.onNodeWithTag("settings_background_playback_switch").assertIsDisplayed()
            composeRule.onNodeWithTag("settings_pip_switch").assertIsDisplayed()
            composeRule.runOnUiThread { showStorage.value = true }
            listOf(
                "settings_max_downloads_row",
                "settings_speed_limit_row",
                "settings_mobile_data_downloads_toggle",
                "settings_data_saver_toggle",
                "settings_export_backup_row",
                "settings_import_backup_row",
                "settings_clear_history_row",
                "settings_clear_all_row"
            ).forEach { tag ->
                composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(tag))
                composeRule.onNodeWithTag(tag).assertIsDisplayed()
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `LibraryRepository getSnapshotForCloudUpload includes metadata for liked-only and saved-only videos`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LibraryRepository(db.hampVidDao())

            repo.toggleLike(
                videoId = "likedOnlyVid",
                meta = com.hamp.vid.data.db.LocalVideoMetadata(
                    title = "Liked Only Title",
                    channel = "Liked Channel",
                    thumbnail = "https://img/liked.jpg"
                ),
                currentlyLiked = false
            )
            repo.toggleSave(
                videoId = "savedOnlyVid",
                meta = com.hamp.vid.data.db.LocalVideoMetadata(
                    title = "Saved Only Title",
                    channel = "Saved Channel",
                    thumbnail = "https://img/saved.jpg"
                ),
                currentlySaved = false
            )

            val snapshot = repo.getSnapshotForCloudUpload()
            assertTrue("likedOnlyVid" in snapshot.likedIds)
            assertTrue("savedOnlyVid" in snapshot.savedIds)
            assertEquals("Liked Only Title", snapshot.catalog["likedOnlyVid"]?.title)
            assertEquals("Liked Channel", snapshot.catalog["likedOnlyVid"]?.channel)
            assertEquals("Saved Only Title", snapshot.catalog["savedOnlyVid"]?.title)
            assertEquals("Saved Channel", snapshot.catalog["savedOnlyVid"]?.channel)
        } finally {
            db.close()
        }
    }

    @Test
    fun `LibraryRepository recordHistory preserves existing progress when progress is null`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LibraryRepository(db.hampVidDao())
            repo.recordHistory(
                videoId = "vidResume",
                meta = com.hamp.vid.data.db.LocalVideoMetadata("Initial Title", "Ch", "https://img/1.jpg"),
                progress = 0.65f
            )

            // Reopening the video passes progress = null
            repo.recordHistory(
                videoId = "vidResume",
                meta = com.hamp.vid.data.db.LocalVideoMetadata("Updated Title", "Ch", "https://img/1.jpg"),
                progress = null
            )

            val saved = repo.history.first().first { it.videoId == "vidResume" }
            assertEquals(0.65f, saved.progress, 0.001f)
            assertEquals("Updated Title", saved.title)
        } finally {
            db.close()
        }
    }

    @Test
    fun `LibraryRepository mergePlaylistsFromCloud updates metadata without wiping items and mergeSubscriptionsFromCloud updates provenance`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LibraryRepository(db.hampVidDao())
            val plId = repo.createPlaylist("Old Name")!!
            repo.addVideoToPlaylist(
                playlistId = plId,
                videoId = "vidLocalKeep",
                meta = com.hamp.vid.data.db.LocalVideoMetadata("Kept Video", "Ch", "")
            )

            repo.mergePlaylistsFromCloud(
                listOf(
                    CloudPlaylistRecord(
                        id = plId,
                        name = "Renamed From Cloud",
                        privateOnly = false,
                        source = "youtube",
                        remoteId = "PLremoteUpdated",
                        videoIds = listOf("vidCloudAdded"),
                        createdAtMs = 1_000L,
                        syncedAtMs = 9_000L
                    )
                )
            )

            val pl = repo.playlists.first().first { it.id == plId }
            assertEquals("Renamed From Cloud", pl.name)
            assertFalse(pl.isPrivate)
            assertEquals("PLremoteUpdated", pl.remoteId)
            assertTrue("vidLocalKeep" in pl.videoIds)
            assertTrue("vidCloudAdded" in pl.videoIds)

            repo.toggleSubscription(
                channelId = "UCmerge12345678",
                name = "UCmerge12345678",
                thumbnail = "",
                currentlySubscribed = false
            )
            repo.mergeSubscriptionsFromCloud(
                listOf(
                    CloudSubscriptionRecord(
                        id = "UCmerge12345678",
                        channelId = "UCmerge12345678",
                        name = "Rich Channel Name",
                        thumbnail = "https://img/rich.jpg",
                        source = "youtube",
                        remoteSubscriptionId = "sub-rich-1",
                        localFlag = false,
                        remoteFlag = true,
                        subscribedAtMs = 12_000L
                    )
                )
            )

            val sub = repo.subscriptions.first().first { it.channelId == "UCmerge12345678" }
            assertEquals("Rich Channel Name", sub.name)
            assertEquals("https://img/rich.jpg", sub.thumbnail)
            assertTrue(sub.isLocal)
            assertTrue(sub.isRemote)
            assertEquals("sub-rich-1", sub.remoteSubscriptionId)
        } finally {
            db.close()
        }
    }
}
