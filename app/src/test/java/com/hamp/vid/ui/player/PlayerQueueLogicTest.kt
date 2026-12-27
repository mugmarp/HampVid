package com.hamp.vid.ui.player

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.GoogleAuthManager
import com.hamp.vid.data.account.YouTubeAccountApi
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.innertube.InnerTubeClient
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.playback.isLikelyAudioOnlyUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayerQueueLogicTest {

    private fun createHarness(
        db: HampVidDatabase,
        videoId: String = "bad_id_01",
        initialTitle: String? = "Initial Video",
        localUri: String? = null,
        prefs: InMemoryPlaybackPreferences = InMemoryPlaybackPreferences(true)
    ): Pair<PlayerViewModel, LibraryRepository> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val innerTube = InnerTubeClient()
        val ytRepo = YouTubeRepository(innerTube)
        val libRepo = LibraryRepository(db.hampVidDao())
        val dlRepo = DownloadRepository(context, ytRepo)
        val authMgr = GoogleAuthManager(context, YouTubeAccountApi(innerTube.httpClient))
        val syncRepo = YouTubeSyncRepository(authMgr, YouTubeAccountApi(innerTube.httpClient), libRepo)
        val vm = PlayerViewModel(
            videoId = videoId,
            initialTitle = initialTitle,
            initialChannel = "Channel A",
            initialThumbnail = "https://img.example.com/a.jpg",
            localUri = localUri,
            youTubeRepository = ytRepo,
            libraryRepository = libRepo,
            downloadRepository = dlRepo,
            youTubeSyncRepository = syncRepo,
            playbackPreferences = prefs
        )
        return vm to libRepo
    }

    private fun sampleRelated(id: String, title: String) = LiveVideo(
        id = id,
        title = title,
        description = "",
        channel = "Channel $id",
        channelId = "UC$id",
        publishedAt = "",
        thumbnail = "https://img.example.com/$id.jpg",
        watchUrl = "https://www.youtube.com/watch?v=$id",
        duration = "4:20"
    )

    @Test
    fun `hasAnyAdjacentTrack reflects standalone offline vs single online with related videos vs queue`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val (offlineVm, _) = createHarness(db, videoId = "off_1", localUri = "file:///storage/emulated/0/off.mp4")
            assertFalse(offlineVm.uiState.value.hasAnyAdjacentTrack)
            assertNull(offlineVm.uiState.value.nextQueueItem)

            val (onlineVm, _) = createHarness(db, videoId = "bad_online")
            assertFalse(onlineVm.uiState.value.hasAnyAdjacentTrack)

            onlineVm.seedRelatedVideosForTest(listOf(sampleRelated("rel_1", "Next Related")))
            assertTrue(onlineVm.uiState.value.hasAnyAdjacentTrack)
            assertEquals("rel_1", onlineVm.uiState.value.nextQueueItem?.videoId)
        } finally {
            db.close()
        }
    }

    @Test
    fun `playNext and playPrevious navigate single online video through related recommendations`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val (vm, _) = createHarness(db, videoId = "bad_v1")
            vm.seedRelatedVideosForTest(
                listOf(
                    sampleRelated("bad_v2", "Second Track"),
                    sampleRelated("bad_v3", "Third Track")
                )
            )

            assertTrue(vm.playNext())
            val afterNext = vm.uiState.value
            assertEquals("bad_v2", afterNext.videoId)
            assertEquals(1, afterNext.queueIndex)
            assertEquals(2, afterNext.queue.size)
            assertTrue(afterNext.hasPrevious)
            assertTrue("bad_v2" in afterNext.playedSessionVideoIds)

            assertTrue(vm.playPrevious())
            val afterPrev = vm.uiState.value
            assertEquals("bad_v1", afterPrev.videoId)
            assertEquals(0, afterPrev.queueIndex)
            assertEquals(2, afterPrev.queue.size)
            assertFalse(afterPrev.hasPrevious)
            assertEquals("bad_v2", afterPrev.nextQueueItem?.videoId)
        } finally {
            db.close()
        }
    }

    @Test
    fun `playlist queue respects end bounds, loop toggle, and queue removal`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val (vm, _) = createHarness(db, videoId = "p1")
            vm.seedQueueForTest(
                items = listOf(
                    QueuedVideoItem("p1", "Track 1", "Ch", ""),
                    QueuedVideoItem("p2", "Track 2", "Ch", ""),
                    QueuedVideoItem("p3", "Track 3", "Ch", "")
                ),
                index = 0,
                playlistId = "pl_123",
                playlistName = "Favorites"
            )
            // Also seed related videos to ensure playlist mode does not fall back outside the playlist at the end
            vm.seedRelatedVideosForTest(listOf(sampleRelated("rel_outside", "Outside")))

            assertTrue(vm.playQueueIndex(2))
            assertEquals("p3", vm.uiState.value.videoId)
            assertNull(vm.uiState.value.nextQueueItem)
            assertFalse(vm.playNext())

            assertTrue(vm.toggleLoopQueue())
            assertEquals("p1", vm.uiState.value.nextQueueItem?.videoId)
            assertTrue(vm.playNext())
            assertEquals("p1", vm.uiState.value.videoId)
            assertEquals(0, vm.uiState.value.queueIndex)

            // Move to index 2 and remove index 0 -> active index shifts down to 1
            assertTrue(vm.playQueueIndex(2))
            vm.removeFromQueue(0)
            assertEquals(2, vm.uiState.value.queue.size)
            assertEquals(1, vm.uiState.value.queueIndex)
            assertEquals("p3", vm.uiState.value.videoId)
        } finally {
            db.close()
        }
    }

    @Test
    fun `playRelatedVideo preserves playlist and upcoming queue while toggleAutoplayNext persists preference`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefs = InMemoryPlaybackPreferences(initialAutoplayNext = true)
            val (vm, _) = createHarness(db, videoId = "p1", prefs = prefs)
            vm.seedQueueForTest(
                items = listOf(
                    QueuedVideoItem("p1", "Track 1", "Ch", ""),
                    QueuedVideoItem("p2", "Track 2", "Ch", "")
                ),
                index = 0,
                playlistId = "pl_123",
                playlistName = "Favorites"
            )

            vm.playRelatedVideo(sampleRelated("rel_pick", "Picked Related"))
            val state = vm.uiState.value
            assertEquals("rel_pick", state.videoId)
            assertEquals("pl_123", state.playlistId)
            assertEquals("Favorites", state.playlistName)
            assertEquals(1, state.queueIndex)
            assertEquals(listOf("p1", "rel_pick", "p2"), state.queue.map { it.videoId })

            // Picking an already-queued item jumps cleanly without duplicating it
            vm.playRelatedVideo(sampleRelated("p2", "Track 2"))
            val jumped = vm.uiState.value
            assertEquals("p2", jumped.videoId)
            assertEquals(2, jumped.queueIndex)
            assertEquals(listOf("p1", "rel_pick", "p2"), jumped.queue.map { it.videoId })

            assertFalse(vm.toggleAutoplayNext())
            assertFalse(prefs.autoplayNext.value)
            assertFalse(vm.uiState.value.autoplayNextEnabled)
        } finally {
            db.close()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `isLiked updates reactively on in-place video switch and playCurrentOnline exits offline mode`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefs = InMemoryPlaybackPreferences(true)
            val (vm, libRepo) = createHarness(
                db = db,
                videoId = "bad_liked_1",
                localUri = "file:///storage/emulated/0/v1.mp4",
                prefs = prefs
            )
            libRepo.toggleLike("bad_liked_1", LocalVideoMetadata("One", "Ch", ""), currentlyLiked = false)

            vm.seedQueueForTest(
                items = listOf(
                    QueuedVideoItem("bad_liked_1", "One", "Ch", "", localUri = "file:///storage/emulated/0/v1.mp4"),
                    QueuedVideoItem("bad_unliked_2", "Two", "Ch", "", localUri = "file:///storage/emulated/0/v2.mp4")
                ),
                index = 0
            )

            val likedCollector = kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
                vm.isLiked.collect {}
            }
            try {
                withTimeout(2_000L) {
                    while (!vm.isLiked.value) {
                        ShadowLooper.idleMainLooper()
                        kotlinx.coroutines.delay(20L)
                    }
                }
                assertTrue(vm.isLiked.value)

                assertTrue(vm.playNext())
                assertEquals("bad_unliked_2", vm.uiState.value.videoId)
                withTimeout(2_000L) {
                    while (vm.isLiked.value) {
                        ShadowLooper.idleMainLooper()
                        kotlinx.coroutines.delay(20L)
                    }
                }
                assertFalse(vm.isLiked.value)
            } finally {
                likedCollector.cancel()
            }

            val beforeOnlineNonce = vm.uiState.value.playbackSessionNonce
            vm.playCurrentOnline()
            assertFalse(vm.uiState.value.offlineOnly)
            assertNull(vm.uiState.value.localUri)
            assertTrue(vm.uiState.value.playbackSessionNonce > beforeOnlineNonce)
        } finally {
            db.close()
        }
    }

    @Test
    fun `same-videoId format switches bump session nonce and placeholder titles skip history`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val (vm, libRepo) = createHarness(
                db = db,
                videoId = "same_id_1",
                initialTitle = null,
                localUri = "file:///storage/emulated/0/same_id_1.mp4"
            )
            vm.seedQueueForTest(
                items = listOf(
                    QueuedVideoItem("same_id_1", "Video same_id_1", "Ch", "", localUri = "file:///storage/emulated/0/same_id_1.mp4"),
                    QueuedVideoItem("same_id_1", "Video same_id_1_audio", "Ch", "", localUri = "file:///storage/emulated/0/same_id_1.m4a")
                ),
                index = 0
            )
            val nonce0 = vm.uiState.value.playbackSessionNonce
            assertTrue(vm.playNext())
            val nonce1 = vm.uiState.value.playbackSessionNonce
            assertEquals("same_id_1", vm.uiState.value.videoId)
            assertEquals("file:///storage/emulated/0/same_id_1.m4a", vm.uiState.value.localUri)
            assertTrue(nonce1 > nonce0)

            vm.toggleAutoplayNext()
            assertEquals(nonce1, vm.uiState.value.playbackSessionNonce)

            ShadowLooper.idleMainLooper()
            val historyEntries = libRepo.history.first()
            assertTrue(historyEntries.none { it.title.startsWith("Video ") })
        } finally {
            db.close()
        }
    }

    @Test
    fun `watch history flush and auto-resume compute safe mid-video target and clear on explicit restart`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val libRepo = LibraryRepository(db.hampVidDao())
            // Seed 45% progress on vid_hist_1
            libRepo.recordHistory(
                "vid_hist_1",
                LocalVideoMetadata("Deep Dive Podcast", "Ch", ""),
                progress = 0.45f
            )

            val innerTube = InnerTubeClient()
            val ytRepo = YouTubeRepository(innerTube)
            val dlRepo = DownloadRepository(context, ytRepo)
            val authMgr = GoogleAuthManager(context, YouTubeAccountApi(innerTube.httpClient))
            val syncRepo = YouTubeSyncRepository(authMgr, YouTubeAccountApi(innerTube.httpClient), libRepo)
            val vm = PlayerViewModel(
                videoId = "vid_hist_1",
                initialTitle = "Deep Dive Podcast",
                initialChannel = "Ch",
                initialThumbnail = "",
                localUri = "file:///storage/emulated/0/podcast.mp4",
                youTubeRepository = ytRepo,
                libraryRepository = libRepo,
                downloadRepository = dlRepo,
                youTubeSyncRepository = syncRepo
            )
            // Wait briefly for initial historyLookupJob
            withTimeout(2_000L) {
                while (vm.resolveHistoryResumePositionMs(120_000L) == null) {
                    ShadowLooper.idleMainLooper()
                    kotlinx.coroutines.delay(15L)
                }
            }
            // Short < 20s videos never auto-resume
            assertNull(vm.resolveHistoryResumePositionMs(15_000L))
            // 120s * 0.45 = 54_000ms
            assertEquals(54_000L, vm.resolveHistoryResumePositionMs(120_000L))

            vm.markHistoryResumed(54_000L)
            assertEquals(54_000L, vm.uiState.value.historyResumedFromMs)
            // Subsequent STATE_READY never re-jumps once resumed
            assertNull(vm.resolveHistoryResumePositionMs(120_000L))

            vm.prepareExplicitRestart()
            assertNull(vm.uiState.value.historyResumedFromMs)

            // flushProgress persists sub-10s progress updates directly (e.g. seek/pause)
            vm.flushProgress(84_000L, 120_000L)
            val updated = withTimeout(2_000L) {
                var entry = libRepo.getHistoryEntry("vid_hist_1")
                while (entry == null || kotlin.math.abs(entry.progress - 0.70f) > 0.01f) {
                    ShadowLooper.idleMainLooper()
                    kotlinx.coroutines.delay(15L)
                    entry = libRepo.getHistoryEntry("vid_hist_1")
                }
                entry
            }
            assertEquals(0.70f, updated.progress, 0.01f)
        } finally {
            db.close()
        }
    }

    @Test
    fun `mid-video HTTP 403 triggers expiry refresh instead of degrading to lower candidate`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val (vm, _) = createHarness(db, videoId = "bad_mid_403")
            val future = System.currentTimeMillis() + 600_000L
            val v1080 = com.hamp.vid.domain.PlaybackSource(
                uri = "https://cdn.example.com/v1080.mp4",
                contentType = com.hamp.vid.domain.ContentType.ADAPTIVE_VIDEO,
                qualityLabel = "1080p",
                formatId = "137",
                mimeType = "video/mp4",
                codecs = listOf("avc1.640028"),
                container = com.hamp.vid.domain.MediaContainer.MP4,
                expiresAt = future,
                bitrate = 2_800_000L,
                width = 1920,
                height = 1080
            )
            val prog360 = v1080.copy(
                uri = "https://cdn.example.com/prog360.mp4",
                contentType = com.hamp.vid.domain.ContentType.PROGRESSIVE,
                qualityLabel = "360p",
                formatId = "18",
                bitrate = 500_000L,
                width = 640,
                height = 360
            )
            val a128 = com.hamp.vid.domain.PlaybackSource(
                uri = "https://cdn.example.com/a128.m4a",
                contentType = com.hamp.vid.domain.ContentType.AUDIO,
                qualityLabel = "AUDIO",
                formatId = "140",
                mimeType = "audio/mp4",
                codecs = listOf("mp4a.40.2"),
                container = com.hamp.vid.domain.MediaContainer.MP4,
                expiresAt = future,
                bitrate = 128_000L
            )
            vm.seedDetailsForTest(
                com.hamp.vid.domain.LiveVideoDetails(
                    id = "bad_mid_403",
                    title = "Mid Video Test",
                    description = "",
                    channel = "Ch",
                    channelId = "UC1",
                    publishedAt = "",
                    thumbnail = "",
                    watchUrl = "https://www.youtube.com/watch?v=bad_mid_403",
                    views = "10",
                    likes = "1",
                    duration = "10:00",
                    durationSeconds = 600,
                    nativePlaybackCandidates = listOf(v1080, prog360, a128),
                    captionTracks = emptyList(),
                    livestream = false,
                    liveState = com.hamp.vid.domain.LiveState.VOD
                )
            )
            // Simulate user having watched past 15s into playback
            vm.recordProgress(45_000L, 600_000L)
            assertTrue(vm.onPlaybackFailed("HTTP 403 Forbidden"))
            // Triggers details refresh (candidateIndex stays 0 / detailsLoading becomes true) rather than stepping to prog360
            assertTrue(vm.uiState.value.detailsLoading)
            assertEquals(0, vm.uiState.value.candidateIndex)
        } finally {
            db.close()
        }
    }

    @Test
    fun `playNextInQueue and playLastInQueue handle empty queue, moves, and active item safely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefs = InMemoryPlaybackPreferences(initialGestureTutorialSeen = false)
            val (vm, _) = createHarness(db, videoId = "q_cur", prefs = prefs)

            // Ignoring currently playing video
            assertFalse(vm.playNextInQueue(sampleRelated("q_cur", "Current")))
            assertFalse(vm.playLastInQueue(sampleRelated("q_cur", "Current")))

            // Empty queue seeds current video at index 0 and inserts next at index 1
            assertTrue(vm.playNextInQueue(sampleRelated("q_next", "Next Up")))
            assertEquals(listOf("q_cur", "q_next"), vm.uiState.value.queue.map { it.videoId })
            assertEquals(0, vm.uiState.value.queueIndex)

            // Append last adds to end without changing active index
            assertTrue(vm.playLastInQueue(sampleRelated("q_last", "Last Item")))
            assertEquals(listOf("q_cur", "q_next", "q_last"), vm.uiState.value.queue.map { it.videoId })
            assertEquals(0, vm.uiState.value.queueIndex)

            // Moving an existing item to "Play next" relocates without duplicating
            assertTrue(vm.playNextInQueue(sampleRelated("q_last", "Last Item")))
            assertEquals(listOf("q_cur", "q_last", "q_next"), vm.uiState.value.queue.map { it.videoId })
            assertEquals(0, vm.uiState.value.queueIndex)

            // Jump to index 2 ("q_next"), then move index 0 ("q_cur") to last -> active index shifts down to 1
            assertTrue(vm.playQueueIndex(2))
            assertEquals("q_next", vm.uiState.value.videoId)
            assertTrue(vm.playLastInQueue(sampleRelated("q_cur", "Current")))
            assertEquals(listOf("q_last", "q_next", "q_cur"), vm.uiState.value.queue.map { it.videoId })
            assertEquals(1, vm.uiState.value.queueIndex)

            // Gesture guide preference flips to seen and resets cleanly
            assertFalse(vm.gestureTutorialSeen.value)
            vm.markGestureTutorialSeen()
            assertTrue(vm.gestureTutorialSeen.value)
            prefs.setGestureTutorialSeen(false)
            assertFalse(vm.gestureTutorialSeen.value)
        } finally {
            db.close()
        }
    }

    @Test
    fun `MiniPlayerRouting uses docked audio bar for audio-only mode or audio-only URIs`() {
        assertTrue(MiniPlayerRouting.shouldUseDockedAudioBar(audioOnlyMode = false, isAudioOnlyUri = true))
        assertTrue(MiniPlayerRouting.shouldUseDockedAudioBar(audioOnlyMode = true, isAudioOnlyUri = false))
        assertTrue(MiniPlayerRouting.shouldUseDockedAudioBar(audioOnlyMode = true, isAudioOnlyUri = true))
        assertFalse(MiniPlayerRouting.shouldUseDockedAudioBar(audioOnlyMode = false, isAudioOnlyUri = false))

        assertTrue(
            MiniPlayerRouting.shouldUseDockedAudioBar(
                audioOnlyMode = false,
                isAudioOnlyUri = isLikelyAudioOnlyUri("file:///storage/emulated/0/Music/track.m4a")
            )
        )
        assertTrue(
            MiniPlayerRouting.shouldUseDockedAudioBar(
                audioOnlyMode = false,
                isAudioOnlyUri = isLikelyAudioOnlyUri("file:///storage/emulated/0/Music/track.mp3")
            )
        )
        assertTrue(
            MiniPlayerRouting.shouldUseDockedAudioBar(
                audioOnlyMode = false,
                isAudioOnlyUri = isLikelyAudioOnlyUri("file:///storage/emulated/0/Music/track.opus")
            )
        )
        assertFalse(
            MiniPlayerRouting.shouldUseDockedAudioBar(
                audioOnlyMode = false,
                isAudioOnlyUri = isLikelyAudioOnlyUri("file:///storage/emulated/0/Movies/clip.mp4")
            )
        )
    }
}
