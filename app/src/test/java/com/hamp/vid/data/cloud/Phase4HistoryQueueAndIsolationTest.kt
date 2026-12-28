package com.hamp.vid.data.cloud

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.firestore.FirebaseFirestoreException
import com.hamp.vid.data.db.DislikedVideoEntity
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LikedVideoEntity
import com.hamp.vid.data.db.PendingSyncMutationEntity
import com.hamp.vid.data.db.PlaylistEntity
import com.hamp.vid.data.db.SavedVideoEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Phase4HistoryQueueAndIsolationTest {

    @Test
    fun `mutationKey coalesces by videoId prefix`() {
        assertEquals("cloud_hist:abc123", CloudHistoryQueueLogic.mutationKey("abc123"))
    }

    @Test
    fun `computeBackoffDelayMs grows exponentially and caps at 5 minutes`() {
        assertEquals(2_000L, CloudHistoryQueueLogic.computeBackoffDelayMs(0))
        assertEquals(4_000L, CloudHistoryQueueLogic.computeBackoffDelayMs(1))
        assertEquals(8_000L, CloudHistoryQueueLogic.computeBackoffDelayMs(2))
        assertEquals(16_000L, CloudHistoryQueueLogic.computeBackoffDelayMs(3))
        assertEquals(256_000L, CloudHistoryQueueLogic.computeBackoffDelayMs(7))
        assertEquals(CloudHistoryQueueLogic.MAX_BACKOFF_MS, CloudHistoryQueueLogic.computeBackoffDelayMs(8))
        assertEquals(CloudHistoryQueueLogic.MAX_BACKOFF_MS, CloudHistoryQueueLogic.computeBackoffDelayMs(20))
    }

    @Test
    fun `isRetryableError distinguishes transient vs permanent Firestore errors`() {
        val unavailable = FirebaseFirestoreException("offline", FirebaseFirestoreException.Code.UNAVAILABLE)
        val deadline = FirebaseFirestoreException("timeout", FirebaseFirestoreException.Code.DEADLINE_EXCEEDED)
        val denied = FirebaseFirestoreException("denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)
        val invalid = FirebaseFirestoreException("bad data", FirebaseFirestoreException.Code.INVALID_ARGUMENT)

        assertTrue(CloudHistoryQueueLogic.isRetryableError(unavailable))
        assertTrue(CloudHistoryQueueLogic.isRetryableError(deadline))
        assertTrue(CloudHistoryQueueLogic.isRetryableError(null))
        assertFalse(CloudHistoryQueueLogic.isRetryableError(denied))
        assertFalse(CloudHistoryQueueLogic.isRetryableError(invalid))
    }

    @Test
    fun `shouldPromptBeforeCloudMerge triggers only on different uid with local data`() {
        assertFalse(CloudHistoryQueueLogic.shouldPromptBeforeCloudMerge(null, "uidB", true))
        assertFalse(CloudHistoryQueueLogic.shouldPromptBeforeCloudMerge("uidA", "uidA", true))
        assertFalse(CloudHistoryQueueLogic.shouldPromptBeforeCloudMerge("uidA", "uidB", false))
        assertTrue(CloudHistoryQueueLogic.shouldPromptBeforeCloudMerge("uidA", "uidB", true))
    }

    @Test
    fun `clearRemoteAccountCache honors independent history and dislike clear flags`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.hampVidDao()
            val repo = LibraryRepository(dao)
            dao.upsertHistory(HistoryEntity("v1", "Video 1", "Ch", "", 0.4f, 100L))
            dao.upsertLike(LikedVideoEntity("v1", "Video 1", "Ch", "", 100L))
            dao.upsertDislike(DislikedVideoEntity("v2", 100L))
            dao.upsertSave(SavedVideoEntity("v3", "Video 3", "Ch", "", 100L))
            dao.insertPlaylist(PlaylistEntity("local-1", "Islamphobia", true, 100L, PlaylistEntity.SOURCE_LOCAL))

            // Clearing only history & dislikes keeps likes, saves, and local playlists intact.
            repo.clearRemoteAccountCache(clearSyncedLikes = false, clearHistory = true, clearDislikes = true)

            assertTrue(dao.getHistoryOnce().isEmpty())
            assertTrue(dao.getDislikesOnce().isEmpty())
            assertEquals(listOf("v1"), dao.getLikesOnce().map { it.videoId })
            assertEquals(listOf("v3"), dao.getSavesOnce().map { it.videoId })
            assertEquals(listOf("Islamphobia"), dao.getPlaylistsOnce().map { it.name })
        } finally {
            db.close()
        }
    }

    @Test
    fun `clearLocalPersonalLibraryForAccountSwitch clears personal tables while keeping local playlists and non-cloud mutations`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.hampVidDao()
            val repo = LibraryRepository(dao)
            dao.upsertHistory(HistoryEntity("v1", "Video 1", "Ch", "", 0.5f, 100L))
            dao.upsertLike(LikedVideoEntity("v1", "Video 1", "Ch", "", 100L))
            dao.upsertDislike(DislikedVideoEntity("v2", 100L))
            dao.upsertSave(SavedVideoEntity("v3", "Video 3", "Ch", "", 100L))
            dao.insertPlaylist(PlaylistEntity("local-1", "Islamphobia", true, 100L, PlaylistEntity.SOURCE_LOCAL))
            dao.upsertPendingMutation(
                PendingSyncMutationEntity(
                    key = CloudHistoryQueueLogic.mutationKey("v1"),
                    type = PendingSyncMutationEntity.TYPE_CLOUD_HISTORY_PROGRESS,
                    targetId = "v1",
                    secondaryId = "uidA",
                    payload = "0.5"
                )
            )
            dao.upsertPendingMutation(
                PendingSyncMutationEntity(
                    key = "sub:ch1",
                    type = PendingSyncMutationEntity.TYPE_SUBSCRIBE,
                    targetId = "ch1"
                )
            )

            repo.clearLocalPersonalLibraryForAccountSwitch()

            assertTrue(dao.getHistoryOnce().isEmpty())
            assertTrue(dao.getLikesOnce().isEmpty())
            assertTrue(dao.getDislikesOnce().isEmpty())
            assertTrue(dao.getSavesOnce().isEmpty())
            assertEquals(listOf("Islamphobia"), repo.playlists.first().map { it.name })
            assertEquals(listOf("sub:ch1"), dao.getAllPendingMutationsOnce().map { it.key })
        } finally {
            db.close()
        }
    }
}
