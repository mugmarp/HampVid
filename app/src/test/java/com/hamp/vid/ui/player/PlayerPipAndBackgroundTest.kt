package com.hamp.vid.ui.player

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.MainActivity
import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.SharedPrefsPlaybackPreferences
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.GoogleAuthManager
import com.hamp.vid.data.account.YouTubeAccountApi
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.innertube.InnerTubeClient
import com.hamp.vid.playback.HampVidPlaybackHost
import com.hamp.vid.playback.HampVidPlaybackService
import com.hamp.vid.playback.HampVidSessionPlayer
import com.hamp.vid.playback.isLikelyAudioOnlyUri
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayerPipAndBackgroundTest {

    private lateinit var context: Context
    private lateinit var database: HampVidDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        HampVidPlaybackHost.releaseAll()
        database.close()
    }

    @Test
    fun pipAspectRatioClampsWithinAndroidSafeBounds() {
        val minAllowed = 1f / 2.39f
        val maxAllowed = 2.39f

        val cases = listOf(
            0 to 0,
            1920 to 1080,
            1080 to 1920,
            1080 to 1080,
            3840 to 1080, // extreme ultrawide 3.55:1 -> must clamp <= 2.39
            900 to 3000,  // extreme tall 0.30:1 -> must clamp >= 1/2.39
            2560 to 1080  // 21:9 cinema
        )
        cases.forEach { (w, h) ->
            val rational = PlayerPipMath.clampPipAspectRatio(w, h)
            val ratio = rational.toFloat()
            assertTrue("Ratio $ratio for ${w}x${h} fell below $minAllowed", ratio >= minAllowed)
            assertTrue("Ratio $ratio for ${w}x${h} exceeded $maxAllowed", ratio <= maxAllowed)
        }

        // Standard 9:16 portrait video stays portrait
        val portrait = PlayerPipMath.clampPipAspectRatio(1080, 1920)
        assertTrue(portrait.toFloat() < 1.0f)

        // Unknown dimensions default to 16:9
        val fallback = PlayerPipMath.clampPipAspectRatio(0, 0)
        assertEquals(16, fallback.numerator)
        assertEquals(9, fallback.denominator)
    }

    @Test
    fun pipGatingRespectsSettingsPlaybackAndModalState() {
        assertTrue(
            PlayerPipMath.canAutoEnterPip(
                pipSupported = true,
                autoEnterPipEnabled = true,
                isPlaying = true,
                hasActivePlayer = true,
                hasActiveSource = true,
                hasPlaybackError = false,
                anyModalOpen = false
            )
        )
        assertFalse(
            PlayerPipMath.canAutoEnterPip(
                pipSupported = true,
                autoEnterPipEnabled = false,
                isPlaying = true,
                hasActivePlayer = true,
                hasActiveSource = true,
                hasPlaybackError = false,
                anyModalOpen = false
            )
        )
        assertFalse(
            PlayerPipMath.canAutoEnterPip(
                pipSupported = true,
                autoEnterPipEnabled = true,
                isPlaying = false,
                hasActivePlayer = true,
                hasActiveSource = true,
                hasPlaybackError = false,
                anyModalOpen = false
            )
        )
        assertFalse(
            PlayerPipMath.canAutoEnterPip(
                pipSupported = true,
                autoEnterPipEnabled = true,
                isPlaying = true,
                hasActivePlayer = true,
                hasActiveSource = true,
                hasPlaybackError = false,
                anyModalOpen = true
            )
        )
        // Manual PiP can still be triggered when paused or with auto-PiP off, as long as active source is healthy
        assertTrue(
            PlayerPipMath.canEnterPipManually(
                pipSupported = true,
                hasActivePlayer = true,
                hasActiveSource = true,
                hasPlaybackError = false
            )
        )
        assertFalse(
            PlayerPipMath.canEnterPipManually(
                pipSupported = false,
                hasActivePlayer = true,
                hasActiveSource = true,
                hasPlaybackError = false
            )
        )
    }

    @Test
    fun playbackPreferencesPersistBackgroundAndPipSettingsIntoViewModels() {
        val sp = context.getSharedPreferences("test_pip_bg_prefs_${System.nanoTime()}", Context.MODE_PRIVATE)
        val prefs = SharedPrefsPlaybackPreferences(sp)
        assertTrue(prefs.backgroundPlayback.value)
        assertTrue(prefs.autoEnterPip.value)

        prefs.setBackgroundPlayback(false)
        prefs.setAutoEnterPip(false)

        val reloaded = SharedPrefsPlaybackPreferences(sp)
        assertFalse(reloaded.backgroundPlayback.value)
        assertFalse(reloaded.autoEnterPip.value)

        val innerTube = InnerTubeClient()
        val ytRepo = YouTubeRepository(innerTube)
        val accountApi = YouTubeAccountApi(innerTube.httpClient)
        val authManager = GoogleAuthManager(context, accountApi)
        val libraryRepo = LibraryRepository(database.hampVidDao())
        val downloadRepo = DownloadRepository(context, ytRepo)
        val syncRepo = YouTubeSyncRepository(authManager, accountApi, libraryRepo)

        val memPrefs = InMemoryPlaybackPreferences(
            initialAutoplayNext = true,
            initialBackgroundPlayback = true,
            initialAutoEnterPip = true
        )
        val settingsVm = ProfileSettingsViewModel(libraryRepo, downloadRepo, syncRepo, memPrefs)
        val playerVm = PlayerViewModel(
            videoId = "v123456",
            initialTitle = "Phase 3 Video",
            initialChannel = "Channel",
            initialThumbnail = "",
            localUri = "file:///tmp/test.mp4",
            youTubeRepository = ytRepo,
            libraryRepository = libraryRepo,
            downloadRepository = downloadRepo,
            youTubeSyncRepository = syncRepo,
            playbackPreferences = memPrefs
        )

        assertTrue(playerVm.uiState.value.backgroundPlaybackEnabled)
        assertTrue(playerVm.uiState.value.autoEnterPipEnabled)

        settingsVm.setBackgroundPlayback(false)
        settingsVm.setAutoEnterPip(false)

        assertFalse(settingsVm.backgroundPlaybackEnabled.value)
        assertFalse(settingsVm.autoEnterPipEnabled.value)
        assertFalse(playerVm.uiState.value.backgroundPlaybackEnabled)
        assertFalse(playerVm.uiState.value.autoEnterPipEnabled)
    }

    @Test
    fun manifestDeclaresPipActivityAndMedia3ForegroundPlaybackService() {
        val pm = context.packageManager
        val pkgInfo = pm.getPackageInfo(
            context.packageName,
            PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_PERMISSIONS
        )
        val permissions = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(permissions.contains(android.Manifest.permission.FOREGROUND_SERVICE))
        assertTrue(permissions.contains("android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK"))

        val mainActivityInfo = pkgInfo.activities?.firstOrNull {
            it.name == MainActivity::class.java.name
        }
        assertNotNull(mainActivityInfo)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TOP, mainActivityInfo!!.launchMode)
        val supportsPip = (mainActivityInfo.flags and 0x00400000) != 0 // FLAG_SUPPORTS_PICTURE_IN_PICTURE
        assertTrue("MainActivity must declare supportsPictureInPicture=true", supportsPip)

        val playbackServiceInfo = pkgInfo.services?.firstOrNull {
            it.name == HampVidPlaybackService::class.java.name
        }
        assertNotNull(playbackServiceInfo)
        assertTrue(playbackServiceInfo!!.exported)
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            playbackServiceInfo.foregroundServiceType
        )

        val resolvedIntent = pm.queryIntentServices(
            Intent("androidx.media3.session.MediaSessionService").setPackage(context.packageName),
            0
        )
        assertTrue(resolvedIntent.any { it.serviceInfo.name == HampVidPlaybackService::class.java.name })
    }

    @Test
    fun playbackServiceCreatesMediaSessionWithNotificationTapTarget() {
        val serviceController = Robolectric.buildService(HampVidPlaybackService::class.java)
        val service = serviceController.create().get()
        assertNotNull(service)
        assertNotNull(HampVidPlaybackHost.sessionPlayer)
        serviceController.destroy()
    }

    @Test
    fun sessionPlayerAdvertisesAndPropagatesQueueSkipCommands() {
        val delegate = ExoPlayer.Builder(context).build()
        try {
            var hasPrev = false
            var hasNext = true
            var skippedPrevCount = 0
            var skippedNextCount = 0

            val sessionPlayer = HampVidSessionPlayer(
                delegatePlayer = delegate,
                canSkipPrevious = { hasPrev },
                canSkipNext = { hasNext },
                onSkipPrevious = { skippedPrevCount++ },
                onSkipNext = { skippedNextCount++ }
            )

            val receivedCommands = mutableListOf<Player.Commands>()
            val listener = object : Player.Listener {
                override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
                    receivedCommands.add(availableCommands)
                }
            }
            sessionPlayer.addListener(listener)

            // Initial state: Next is available, Prev is not
            assertTrue(sessionPlayer.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
            assertTrue(sessionPlayer.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
            assertTrue(sessionPlayer.availableCommands.contains(Player.COMMAND_SEEK_TO_NEXT))
            assertFalse(sessionPlayer.hasPreviousMediaItem())
            assertTrue(sessionPlayer.hasNextMediaItem())

            sessionPlayer.seekToNext()
            assertEquals(1, skippedNextCount)

            // Flip queue flags and broadcast command change
            hasPrev = true
            hasNext = false
            sessionPlayer.notifyCommandsChanged()

            assertTrue(receivedCommands.isNotEmpty())
            val latest = receivedCommands.last()
            assertFalse(latest.contains(Player.COMMAND_SEEK_TO_NEXT))
            assertTrue(latest.contains(Player.COMMAND_SEEK_TO_PREVIOUS))

            sessionPlayer.seekToPrevious()
            assertEquals(1, skippedPrevCount)

            sessionPlayer.removeListener(listener)
        } finally {
            delegate.release()
        }
    }

    @Test
    fun audioOnlyTracksStayInBackgroundAudioAndDoNotTriggerPip() {
        assertTrue(isLikelyAudioOnlyUri("file:///storage/emulated/0/Music/track.m4a"))
        assertTrue(isLikelyAudioOnlyUri("https://example.com/audio.opus?token=123"))
        assertTrue(isLikelyAudioOnlyUri("/cache/song.MP3#frag"))
        assertFalse(isLikelyAudioOnlyUri("file:///cache/video.mp4"))
        assertFalse(isLikelyAudioOnlyUri(null))

        assertFalse(
            PlayerPipMath.canAutoEnterPip(
                pipSupported = true,
                autoEnterPipEnabled = true,
                isPlaying = true,
                hasActivePlayer = true,
                hasActiveSource = true,
                hasVideoTrack = false,
                hasPlaybackError = false,
                anyModalOpen = false
            )
        )
        assertFalse(
            PlayerPipMath.canEnterPipManually(
                pipSupported = true,
                hasActivePlayer = true,
                hasActiveSource = true,
                hasVideoTrack = false,
                hasPlaybackError = false
            )
        )
        assertTrue(
            PlayerPipMath.canEnterPipManually(
                pipSupported = true,
                hasActivePlayer = true,
                hasActiveSource = true,
                hasVideoTrack = true,
                hasPlaybackError = false
            )
        )
    }

    @Test
    fun forcedStopClearsAutoPlaySoDismissedPipDoesNotAutoResume() {
        HampVidPlaybackHost.setShouldAutoPlay(true)
        HampVidPlaybackHost.pauseAndSuspendForStop(forceAutoPlayOff = true)
        assertFalse(HampVidPlaybackHost.shouldAutoPlay)
    }

    @Test
    fun livePreviewScrubResumesPlaybackAfterJumpAndKeepsPausedStateWhenPaused() {
        val serviceController = Robolectric.buildService(HampVidPlaybackService::class.java)
        serviceController.create()
        try {
            val player = HampVidPlaybackHost.exoPlayer
            assertNotNull(player)
            player!!

            // Case 1: Playing before scrub -> resumes automatically after finishUserScrub
            HampVidPlaybackHost.setShouldAutoPlay(true)
            player.playWhenReady = true
            ShadowLooper.idleMainLooper()

            HampVidPlaybackHost.beginUserScrub(pauseForLivePreview = true)
            ShadowLooper.idleMainLooper()
            assertFalse(player.playWhenReady)
            assertTrue("shouldAutoPlay must remain true during live-preview scrub pause", HampVidPlaybackHost.shouldAutoPlay)

            HampVidPlaybackHost.finishUserScrub(15_000L)
            ShadowLooper.idleMainLooper()
            assertTrue("Playback must resume after releasing seekbar", player.playWhenReady)
            assertTrue(HampVidPlaybackHost.shouldAutoPlay)

            // Case 2: Paused before scrub -> stays paused after finishUserScrub
            player.pause()
            ShadowLooper.idleMainLooper()
            assertFalse(player.playWhenReady)
            assertFalse(HampVidPlaybackHost.shouldAutoPlay)

            HampVidPlaybackHost.beginUserScrub(pauseForLivePreview = true)
            ShadowLooper.idleMainLooper()
            HampVidPlaybackHost.finishUserScrub(30_000L)
            ShadowLooper.idleMainLooper()
            assertFalse("Paused video must stay paused after seeking", player.playWhenReady)
        } finally {
            serviceController.destroy()
        }
    }
}
