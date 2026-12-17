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
    fun `playRelatedVideo exits playlist mode and toggleAutoplayNext persists preference`() {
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
            assertNull(state.playlistId)
            assertNull(state.playlistName)
            assertEquals(1, state.queueIndex)
            assertEquals(listOf("p1", "rel_pick"), state.queue.map { it.videoId })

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
}
