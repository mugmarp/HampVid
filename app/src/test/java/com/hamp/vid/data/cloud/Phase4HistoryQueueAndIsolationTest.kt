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
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PendingSyncMutationEntity
import com.hamp.vid.data.db.PlaylistEntity
import com.hamp.vid.data.db.SavedVideoEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Phase4HistoryQueueAndIsolationTest {

    @Test
    fun `mutationKey coalesces by uid and videoId`() {
        assertEquals("cloud_hist:uidA:abc123", CloudHistoryQueueLogic.mutationKey("uidA", "abc123"))
        assertEquals("cloud_hist:uidB:abc123", CloudHistoryQueueLogic.mutationKey("uidB", "abc123"))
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
    fun `isRetryableError distinguishes transient vs permanent errors`() {
        val unavailable = FirebaseFirestoreException("offline", FirebaseFirestoreException.Code.UNAVAILABLE)
        val deadline = FirebaseFirestoreException("timeout", FirebaseFirestoreException.Code.DEADLINE_EXCEEDED)
        val denied = FirebaseFirestoreException("denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)
        val invalid = FirebaseFirestoreException("bad data", FirebaseFirestoreException.Code.INVALID_ARGUMENT)

        assertTrue(CloudHistoryQueueLogic.isRetryableError(unavailable))
        assertTrue(CloudHistoryQueueLogic.isRetryableError(deadline))
        assertTrue(CloudHistoryQueueLogic.isRetryableError(null))
        assertFalse(CloudHistoryQueueLogic.isRetryableError(denied))
        assertFalse(CloudHistoryQueueLogic.isRetryableError(invalid))
        assertFalse(CloudHistoryQueueLogic.isRetryableError(IllegalArgumentException("blank videoId")))
        assertFalse(CloudHistoryQueueLogic.isRetryableError(IllegalStateException("signed out")))
        assertFalse(CloudHistoryQueueLogic.isRetryableError(RuntimeException(IllegalArgumentException("wrapped"))))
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
                    key = CloudHistoryQueueLogic.mutationKey("uidA", "v1"),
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

    @Test
    fun `recordHistory skips network when offline, coalesces updates, and isolates users by uid`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.hampVidDao()
            val offline = AtomicBoolean(true)
            val currentUid = arrayOf("uidA")
            val clock = AtomicLong(1_000L)
            val writerCalls = AtomicInteger(0)

            val repo = LibraryRepository(
                dao = dao,
                isCloudSyncActive = { true },
                activeCloudUid = { currentUid[0] },
                isOffline = { offline.get() },
                cloudHistoryWriter = { _, _, _, _, _, _ ->
                    writerCalls.incrementAndGet()
                    Result.success(Unit)
                },
                clockMs = { clock.get() }
            )

            val meta = LocalVideoMetadata("Title", "Channel", "thumb")
            repo.recordHistory("v1", meta, progress = 0.25f)
            clock.set(2_000L)
            repo.recordHistory("v1", meta, progress = 0.75f)
            assertEquals(0, writerCalls.get())

            // Separate UID keeps its own coalesced row instead of overwriting uidA.
            currentUid[0] = "uidB"
            clock.set(3_000L)
            repo.recordHistory("v1", meta, progress = 0.4f)

            val allPending = dao.getAllPendingMutationsOnce().associateBy { it.key }
            assertEquals(2, allPending.size)
            assertEquals("0.75", allPending[CloudHistoryQueueLogic.mutationKey("uidA", "v1")]?.payload)
            assertEquals(0, allPending[CloudHistoryQueueLogic.mutationKey("uidA", "v1")]?.attempts)
            assertEquals("0.4", allPending[CloudHistoryQueueLogic.mutationKey("uidB", "v1")]?.payload)

            // Flushing as uidB ignores uidA's row.
            offline.set(false)
            val flushed = repo.flushPendingCloudHistoryMutations(activeUid = "uidB", ignoreBackoff = true)
            assertEquals(1, flushed)
            assertEquals(listOf(CloudHistoryQueueLogic.mutationKey("uidA", "v1")), dao.getAllPendingMutationsOnce().map { it.key })
        } finally {
            db.close()
        }
    }

    @Test
    fun `flushPendingCloudHistoryMutations respects backoff, uses latest attempts, and surfaces drop error`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.hampVidDao()
            val clock = AtomicLong(10_000L)
            var nextResult: Result<Unit> = Result.failure(
                FirebaseFirestoreException("unavailable", FirebaseFirestoreException.Code.UNAVAILABLE)
            )
            val writerCalls = AtomicInteger(0)

            val repo = LibraryRepository(
                dao = dao,
                isCloudSyncActive = { true },
                activeCloudUid = { "uidA" },
                isOffline = { false },
                cloudHistoryWriter = { _, _, _, _, _, _ ->
                    writerCalls.incrementAndGet()
                    nextResult
                },
                clockMs = { clock.get() }
            )

            // First online failure queues at attempts = 0 (2s backoff).
            repo.recordHistory("v1", LocalVideoMetadata("T", "C", ""), progress = 0.5f)
            val key = CloudHistoryQueueLogic.mutationKey("uidA", "v1")
            assertEquals(0, dao.getPendingMutationByKey(key)?.attempts)
            assertEquals(1, writerCalls.get())

            // Backoff blocks immediate retry.
            assertEquals(0, repo.flushPendingCloudHistoryMutations("uidA", ignoreBackoff = false))
            assertEquals(1, writerCalls.get())

            // Advance past 2s backoff -> retry increments attempts to 1.
            clock.set(12_500L)
            repo.flushPendingCloudHistoryMutations("uidA", ignoreBackoff = false)
            assertEquals(2, writerCalls.get())
            assertEquals(1, dao.getPendingMutationByKey(key)?.attempts)

            // Non-retryable error drops immediately and sets user-visible error message.
            nextResult = Result.failure(IllegalArgumentException("bad videoId"))
            repo.flushPendingCloudHistoryMutations("uidA", ignoreBackoff = true)
            assertNull(dao.getPendingMutationByKey(key))
            assertNotNull(repo.cloudHistorySyncError.value)
        } finally {
            db.close()
        }
    }

    @Test
    fun `split pending mutation counts separate YouTube vs cloud history queues`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.hampVidDao()
            val repo = LibraryRepository(dao)
            dao.upsertPendingMutation(
                PendingSyncMutationEntity(
                    key = CloudHistoryQueueLogic.mutationKey("uidA", "v1"),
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
            dao.upsertPendingMutation(
                PendingSyncMutationEntity(
                    key = "rate:v2",
                    type = PendingSyncMutationEntity.TYPE_RATE_VIDEO,
                    targetId = "v2"
                )
            )

            assertEquals(3, repo.pendingMutationCount.first())
            assertEquals(1, repo.pendingCloudHistoryCount.first())
            assertEquals(2, repo.pendingYouTubeMutationCount.first())
        } finally {
            db.close()
        }
    }
}
