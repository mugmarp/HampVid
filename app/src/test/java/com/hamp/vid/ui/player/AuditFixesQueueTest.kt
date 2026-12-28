package com.hamp.vid.ui.player

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.innertube.InnerTubeClient
import com.hamp.vid.domain.LiveVideo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AuditFixesQueueTest {

    private fun qItem(id: String, title: String = "Title $id") = QueuedVideoItem(
        videoId = id,
        title = title,
        channel = "Channel $id",
        thumbnail = ""
    )

    private fun liveVideo(id: String, title: String = "Title $id") = LiveVideo(
        id = id,
        title = title,
        description = "",
        thumbnail = "",
        channel = "Channel $id",
        channelId = "UC_$id",
        publishedAt = "",
        watchUrl = "https://www.youtube.com/watch?v=$id"
    )

    private fun createController(
        db: HampVidDatabase,
        initialState: PlayerUiState
    ): Pair<PlayerQueueController, MutableStateFlow<PlayerUiState>> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val libRepo = LibraryRepository(db.hampVidDao())
        val dlRepo = DownloadRepository(context, YouTubeRepository(InnerTubeClient()))
        val state = MutableStateFlow(initialState)
        return PlayerQueueController(
            libraryRepository = libRepo,
            downloadRepository = dlRepo,
            uiState = state,
            activeLocalUriProvider = { null }
        ) to state
    }

    private fun baseUiState(
        videoId: String,
        queue: List<QueuedVideoItem>,
        queueIndex: Int
    ) = PlayerUiState(
        videoId = videoId,
        title = "Title $videoId",
        channel = "Channel $videoId",
        thumbnail = "",
        offlineOnly = false,
        queue = queue,
        queueIndex = queueIndex
    )

    @Test
    fun playerQueueController_moveItemReordersAndTracksActiveIndex() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val (controller, state) = createController(
                db = db,
                initialState = baseUiState(
                    videoId = "b",
                    queue = listOf(qItem("a"), qItem("b"), qItem("c")),
                    queueIndex = 1
                )
            )

            assertTrue(controller.moveItem(fromIndex = 2, toIndex = 0))
            assertEquals(listOf("c", "a", "b"), state.value.queue.map { it.videoId })
            assertEquals(2, state.value.queueIndex)

            assertTrue(controller.moveItem(fromIndex = 2, toIndex = 1))
            assertEquals(listOf("c", "b", "a"), state.value.queue.map { it.videoId })
            assertEquals(1, state.value.queueIndex)
        } finally {
            db.close()
        }
    }

    @Test
    fun playerQueueController_clearUpcomingKeepsOnlyActiveItem() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val (controller, state) = createController(
                db = db,
                initialState = baseUiState(
                    videoId = "b",
                    queue = listOf(qItem("a"), qItem("b"), qItem("c")),
                    queueIndex = 1
                )
            )

            assertTrue(controller.clearUpcoming())
            assertEquals(listOf("b"), state.value.queue.map { it.videoId })
            assertEquals(0, state.value.queueIndex)
        } finally {
            db.close()
        }
    }

    @Test
    fun playerQueueController_appendAllSkipsActiveAndDuplicates() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val (controller, state) = createController(
                db = db,
                initialState = baseUiState(
                    videoId = "a",
                    queue = listOf(qItem("a"), qItem("b")),
                    queueIndex = 0
                )
            )

            val added = controller.appendAll(listOf(liveVideo("a"), liveVideo("b"), liveVideo("c"), liveVideo("c"), liveVideo("d")))
            assertEquals(2, added)
            assertEquals(listOf("a", "b", "c", "d"), state.value.queue.map { it.videoId })
        } finally {
            db.close()
        }
    }

    @Test
    fun playerQueueController_hydratePlaylistQueuePreservesExtraQueuedItems() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val libRepo = LibraryRepository(db.hampVidDao())
            val playlistId = libRepo.createPlaylist("Mix")!!
            libRepo.addVideoToPlaylist(playlistId, "p1", LocalVideoMetadata("One", "Ch1", ""))
            libRepo.addVideoToPlaylist(playlistId, "p2", LocalVideoMetadata("Two", "Ch2", ""))

            val (controller, state) = createController(
                db = db,
                initialState = baseUiState(
                    videoId = "p1",
                    queue = listOf(qItem("p1", "One"), qItem("extra1", "Extra One")),
                    queueIndex = 0
                )
            )

            controller.hydratePlaylistQueue(
                targetPlaylistId = playlistId,
                requestedIndex = 0,
                initialId = "p1"
            )

            assertEquals(listOf("p1", "p2", "extra1"), state.value.queue.map { it.videoId })
            assertEquals(0, state.value.queueIndex)
            assertEquals("Mix", state.value.playlistName)
        } finally {
            db.close()
        }
    }
}
