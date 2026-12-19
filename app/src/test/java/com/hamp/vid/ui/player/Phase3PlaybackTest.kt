package com.hamp.vid.ui.player

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.GoogleAuthManager
import com.hamp.vid.data.account.YouTubeAccountApi
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.innertube.InnerTubeClient
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.NetworkPlaybackProfile
import com.hamp.vid.domain.PlaybackSource
import com.hamp.vid.ui.theme.HampVidTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Phase3PlaybackTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createVm(
        db: HampVidDatabase,
        videoId: String = "vid_p3_01",
        localUri: String? = null,
        prefs: InMemoryPlaybackPreferences = InMemoryPlaybackPreferences(true),
        networkProfile: NetworkPlaybackProfile = NetworkPlaybackProfile.UNCONSTRAINED_DEFAULT
    ): PlayerViewModel {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val innerTube = InnerTubeClient()
        val ytRepo = YouTubeRepository(innerTube)
        val libRepo = LibraryRepository(db.hampVidDao())
        val dlRepo = DownloadRepository(context, ytRepo)
        val authMgr = GoogleAuthManager(context, YouTubeAccountApi(innerTube.httpClient))
        val syncRepo = YouTubeSyncRepository(authMgr, YouTubeAccountApi(innerTube.httpClient), libRepo)
        return PlayerViewModel(
            videoId = videoId,
            initialTitle = "Phase 3 Test Video",
            initialChannel = "Hamp Channel",
            initialThumbnail = "",
            localUri = localUri,
            youTubeRepository = ytRepo,
            libraryRepository = libRepo,
            downloadRepository = dlRepo,
            youTubeSyncRepository = syncRepo,
            initialNetworkProfile = networkProfile,
            playbackPreferences = prefs
        )
    }

    @Test
    fun `audioOnlySavesData is true only for separated or adaptive stream formats`() {
        val dashSource = PlaybackSource(
            uri = "https://example.com/manifest.mpd",
            contentType = ContentType.DASH,
            qualityLabel = "Auto",
            isAdaptive = true
        )
        val hlsSource = PlaybackSource(
            uri = "https://example.com/master.m3u8",
            contentType = ContentType.HLS,
            qualityLabel = "Auto",
            isAdaptive = true
        )
        val pairedProgressive = PlaybackSource(
            uri = "https://example.com/video.mp4",
            audioUri = "https://example.com/audio.m4a",
            contentType = ContentType.PROGRESSIVE,
            qualityLabel = "720p"
        )
        val muxedProgressive = PlaybackSource(
            uri = "https://example.com/muxed.mp4",
            contentType = ContentType.PROGRESSIVE,
            qualityLabel = "360p"
        )

        fun stateWith(sources: List<PlaybackSource>) = PlayerUiState(
            videoId = "v1",
            title = "Title",
            channel = "Channel",
            thumbnail = "",
            offlineOnly = false,
            allCandidates = sources
        )

        assertTrue(stateWith(listOf(dashSource)).audioOnlySavesData)
        assertTrue(stateWith(listOf(hlsSource)).audioOnlySavesData)
        assertTrue(stateWith(listOf(pairedProgressive)).audioOnlySavesData)
        assertFalse(stateWith(listOf(muxedProgressive)).audioOnlySavesData)
        assertFalse(stateWith(emptyList()).audioOnlySavesData)
    }

    @Test
    fun `toggleAudioOnlyMode updates state and shows honest data saving feedback`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val vm = createVm(db)
            val enabled = vm.toggleAudioOnlyMode()
            assertTrue(enabled)
            assertTrue(vm.uiState.value.audioOnlyMode)
            // No activeSource yet => honest "same data for this format" message
            assertEquals("Audio only · same data for this format", vm.uiState.value.feedbackMessage)

            val disabled = vm.toggleAudioOnlyMode()
            assertFalse(disabled)
            assertFalse(vm.uiState.value.audioOnlyMode)
            assertEquals("Switched back to video", vm.uiState.value.feedbackMessage)
        } finally {
            db.close()
        }
    }

    @Test
    fun `openExternalVideo is a no-op for the same video and switches cleanly for a new video`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val vm = createVm(db, videoId = "same_vid_1", localUri = null)
            vm.setAudioOnlyMode(true)
            val initialNonce = vm.uiState.value.playbackSessionNonce

            // Same video => must not reload or reset audio-only mode
            vm.openExternalVideo(
                newVideoId = "same_vid_1",
                newTitle = "Phase 3 Test Video",
                newChannel = "Hamp Channel",
                newThumbnail = "",
                newLocalUri = null
            )
            assertEquals(initialNonce, vm.uiState.value.playbackSessionNonce)
            assertTrue(vm.uiState.value.audioOnlyMode)
            assertEquals("same_vid_1", vm.uiState.value.videoId)

            // Different video => increments nonce, swaps videoId, resets audioOnlyMode
            vm.openExternalVideo(
                newVideoId = "other_vid_2",
                newTitle = "Other Video",
                newChannel = "Other Channel",
                newThumbnail = "",
                newLocalUri = null
            )
            assertEquals(initialNonce + 1, vm.uiState.value.playbackSessionNonce)
            assertFalse(vm.uiState.value.audioOnlyMode)
            assertEquals("other_vid_2", vm.uiState.value.videoId)
            assertEquals("Other Video", vm.uiState.value.title)
        } finally {
            db.close()
        }
    }

    @Test
    fun `switchToSafeAvcFallback respects user maxAutoQualityHeight ceiling`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefs = InMemoryPlaybackPreferences(true)
            prefs.setMaxAutoQualityHeight(360)
            val vm = createVm(
                db = db,
                prefs = prefs,
                networkProfile = NetworkPlaybackProfile.UNCONSTRAINED_DEFAULT
            )
            val prog720 = PlaybackSource(
                uri = "https://example.com/720.mp4",
                contentType = ContentType.PROGRESSIVE,
                qualityLabel = "720p",
                height = 720,
                codecs = listOf("avc1.64001f", "mp4a.40.2")
            )
            val prog360 = PlaybackSource(
                uri = "https://example.com/360.mp4",
                contentType = ContentType.PROGRESSIVE,
                qualityLabel = "360p",
                height = 360,
                codecs = listOf("avc1.42001e", "mp4a.40.2")
            )
            vm.switchToSafeAvcFallback()
            assertEquals(360, vm.uiState.value.autoMaxHeightCeiling)
            val selected = MediaSelection.selectPlaybackCandidates(
                sources = listOf(prog720, prog360),
                preferSafeAvc = true,
                durationSeconds = 120,
                networkMaxVideoHeight = minOf(720, vm.uiState.value.autoMaxHeightCeiling ?: 720),
                maxAudioBitrateBps = vm.uiState.value.maxAudioBitrateBps
            )
            assertEquals(360, selected.firstOrNull()?.height)
        } finally {
            db.close()
        }
    }

    @Test
    fun `miniPlayerBar displays audio-only subtitle and fires expand playPause and close callbacks`() {
        var expanded = false
        var toggled = false
        var closed = false

        composeRule.setContent {
            HampVidTheme {
                MiniPlayerBar(
                    title = "Midnight Jazz Live",
                    channel = "Blue Note",
                    thumbnailUrl = "",
                    isPlaying = true,
                    audioOnlyMode = true,
                    positionMs = 30_000L,
                    bufferedPositionMs = 90_000L,
                    durationMs = 180_000L,
                    onExpand = { expanded = true },
                    onTogglePlayPause = { toggled = true },
                    onClose = { closed = true }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mini_player_bar").assertIsDisplayed()
        composeRule.onNodeWithText("Midnight Jazz Live").assertIsDisplayed()
        composeRule.onNodeWithText("Audio only · Blue Note").assertIsDisplayed()

        composeRule.onNodeWithTag("mini_player_play_pause").performClick()
        assertTrue(toggled)

        composeRule.onNodeWithTag("mini_player_close").performClick()
        assertTrue(closed)

        composeRule.onNodeWithText("Midnight Jazz Live").performClick()
        assertTrue(expanded)
    }
}
