package com.hamp.vid.data.download

import android.app.job.JobInfo
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.data.db.BackupPlaylistEntry
import com.hamp.vid.data.db.BackupSubscriptionEntry
import com.hamp.vid.data.db.BackupVideoEntry
import com.hamp.vid.data.db.HampVidBackupPayload
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalBackupCodec
import com.hamp.vid.data.db.LocalVideoMetadata
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Phase5ControlsAndBackupTest {

    @Test
    fun concurrencyPolicy_enforcesMobileDataAndSlotCaps() {
        assertEquals(JobInfo.NETWORK_TYPE_ANY, DownloadConcurrencyPolicy.requiredJobNetworkType(true))
        assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, DownloadConcurrencyPolicy.requiredJobNetworkType(false))

        assertEquals(
            DownloadGateDecision.WAIT_UNMETERED,
            DownloadConcurrencyPolicy.canStartDownload(
                isMetered = true,
                allowMobileData = false,
                activeCount = 0,
                maxWifi = 2,
                maxCellular = 1
            )
        )
        assertEquals(
            DownloadGateDecision.ALLOW,
            DownloadConcurrencyPolicy.canStartDownload(
                isMetered = true,
                allowMobileData = true,
                activeCount = 0,
                maxWifi = 3,
                maxCellular = 1
            )
        )
        assertEquals(
            DownloadGateDecision.WAIT_SLOT,
            DownloadConcurrencyPolicy.canStartDownload(
                isMetered = true,
                allowMobileData = true,
                activeCount = 1,
                maxWifi = 3,
                maxCellular = 1
            )
        )
        assertEquals(
            DownloadGateDecision.ALLOW,
            DownloadConcurrencyPolicy.canStartDownload(
                isMetered = false,
                allowMobileData = false,
                activeCount = 1,
                maxWifi = 2,
                maxCellular = 1
            )
        )
        assertEquals(
            DownloadGateDecision.WAIT_SLOT,
            DownloadConcurrencyPolicy.canStartDownload(
                isMetered = false,
                allowMobileData = true,
                activeCount = 2,
                maxWifi = 2,
                maxCellular = 1
            )
        )
    }

    @Test
    fun tokenBucketRateLimiter_unlimitedSkipsSleepAndLimitThrottlesProportionally() {
        var sleptMs = 0L
        var nowNanos = 0L
        val unlimited = TokenBucketRateLimiter(
            bytesPerSecondProvider = { 0L },
            clockNanos = { nowNanos },
            sleeper = { sleptMs += it }
        )
        unlimited.acquire(1024 * 1024) { true }
        assertEquals(0L, sleptMs)

        val limited = TokenBucketRateLimiter(
            bytesPerSecondProvider = { 100_000L },
            clockNanos = { nowNanos },
            sleeper = { sleptMs += it }
        )
        // Consume initial 1-second burst capacity (100,000 bytes).
        limited.acquire(100_000) { true }
        assertEquals(0L, sleptMs)

        // Requesting another 50,000 bytes at 100,000 B/s must sleep ~500 ms.
        limited.acquire(50_000) { true }
        assertEquals(500L, sleptMs)
    }

    @Test(expected = TransferStopped::class)
    fun tokenBucketRateLimiter_abortsImmediatelyWhenInactive() {
        var nowNanos = 0L
        val limiter = TokenBucketRateLimiter(
            bytesPerSecondProvider = { 64_000L },
            clockNanos = { nowNanos },
            sleeper = { }
        )
        limiter.acquire(64_000) { true }
        limiter.acquire(64_000) { false }
    }

    @Test
    fun playbackPreferences_sanitizesConcurrencyAndSpeedLimits() {
        val prefs = InMemoryPlaybackPreferences()
        prefs.setMaxWifiDownloads(99)
        prefs.setMaxCellularDownloads(0)
        prefs.setDownloadSpeedLimitKbps(1234)
        assertEquals(4, prefs.maxWifiDownloads.value)
        assertEquals(1, prefs.maxCellularDownloads.value)
        assertEquals(0, prefs.downloadSpeedLimitKbps.value)
        assertEquals("Unlimited", PlaybackPreferences.speedLimitLabel(0))
        assertEquals("1 MB/s", PlaybackPreferences.speedLimitLabel(1024))
    }

    @Test
    fun localBackupCodec_roundTripsAndRejectsBadOrFuturePayloads() {
        val payload = HampVidBackupPayload(
            schemaVersion = 1,
            exportedAtMs = 1_700_000_000_000L,
            playlists = listOf(BackupPlaylistEntry("pl1", "Favorites", true, 1000L, listOf("vid1", "vid2", "vid1"))),
            subscriptions = listOf(BackupSubscriptionEntry("UC1", "Tech Lab", "https://img/u.jpg", 2000L)),
            likes = listOf(BackupVideoEntry("vid1", "Title 1", "Tech Lab", "", 3000L)),
            saves = listOf(BackupVideoEntry("vid2", "Title 2", "Tech Lab", "", 4000L)),
            history = listOf(BackupVideoEntry("vid1", "Title 1", "Tech Lab", "", 5000L, 0.45f)),
            dislikes = listOf(BackupVideoEntry("vid_bad", "", "", "", 6000L))
        )
        val encoded = LocalBackupCodec.encodeBackup(payload)
        val decoded = LocalBackupCodec.decodeBackup(encoded).getOrThrow()
        assertEquals(listOf("vid1", "vid2"), decoded.playlists.single().videoIds)
        assertEquals("Tech Lab", decoded.subscriptions.single().name)
        assertEquals(0.45f, decoded.history.single().progress, 0.001f)
        assertEquals(listOf("vid_bad"), decoded.dislikes.map { it.videoId })

        assertTrue(LocalBackupCodec.decodeBackup("not-json").isFailure)
        assertTrue(LocalBackupCodec.decodeBackup("""{"app":"HampVid","schemaVersion":99}""").isFailure)
        assertTrue(LocalBackupCodec.decodeBackup("""{"schemaVersion":1}""").isFailure)
        assertTrue(LocalBackupCodec.decodeBackup("""{"app":"OtherApp","schemaVersion":1}""").isFailure)
        assertTrue(LocalBackupCodec.decodeBackup("").isFailure)
    }

    @Test
    fun localBackupCodec_stripsNonHttpsThumbnailsAndRejectsOversizedJson() {
        val payload = HampVidBackupPayload(
            schemaVersion = 1,
            exportedAtMs = 1_700_000_000_000L,
            playlists = emptyList(),
            subscriptions = listOf(
                BackupSubscriptionEntry("UC1", "Bad Sub", "file:///etc/passwd", 100L),
                BackupSubscriptionEntry("UC2", "Good Sub", "https://yt3.ggpht.com/a.jpg", 200L)
            ),
            likes = listOf(BackupVideoEntry("v1", "T", "C", "content://media/external/1", 300L)),
            saves = listOf(BackupVideoEntry("v2", "T", "C", "http://insecure.example/t.jpg", 400L)),
            history = emptyList()
        )
        val encoded = LocalBackupCodec.encodeBackup(payload)
        val decoded = LocalBackupCodec.decodeBackup(encoded).getOrThrow()
        assertEquals("", decoded.subscriptions[0].thumbnail)
        assertEquals("https://yt3.ggpht.com/a.jpg", decoded.subscriptions[1].thumbnail)
        assertEquals("", decoded.likes[0].thumbnail)
        assertEquals("", decoded.saves[0].thumbnail)

        val oversized = "x".repeat(LocalBackupCodec.MAX_BACKUP_BYTES + 16)
        assertTrue(LocalBackupCodec.decodeBackup(oversized).isFailure)
    }

    @Test
    fun tokenBucketRateLimiter_exitsSleepPromptlyWhenSwitchedToUnlimited() {
        var rate = 100_000L
        var sleepCalls = 0
        val limiter = TokenBucketRateLimiter(
            bytesPerSecondProvider = { rate },
            clockNanos = { 0L },
            sleeper = {
                sleepCalls++
                rate = 0L
            }
        )
        limiter.acquire(100_000) { true }
        limiter.acquire(100_000) { true }
        assertEquals(1, sleepCalls)
    }

    @Test
    fun libraryRepository_importBackupMerge_preservesExistingItemsAndMergesNew() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LibraryRepository(db.hampVidDao())
            repo.toggleLike("existing_vid", LocalVideoMetadata("Keep Me", "Chan A", ""), currentlyLiked = false)

            val backup = HampVidBackupPayload(
                schemaVersion = 1,
                exportedAtMs = 9999L,
                playlists = listOf(BackupPlaylistEntry("local-backup-1", "Travel", true, 100L, listOf("v1", "v2"))),
                subscriptions = listOf(BackupSubscriptionEntry("UCabc", "Maker", "", 200L)),
                likes = listOf(BackupVideoEntry("new_like", "New Like", "Maker", "", 300L)),
                saves = listOf(BackupVideoEntry("new_save", "New Save", "Maker", "", 400L)),
                history = listOf(BackupVideoEntry("hist_1", "Watched", "Maker", "", 500L, 0.7f)),
                dislikes = listOf(BackupVideoEntry("new_dislike", "", "", "", 600L))
            )
            val summary = repo.importBackupMerge(backup)
            assertEquals(1, summary.playlistsMerged)
            assertEquals(1, summary.subscriptionsMerged)
            assertEquals(1, summary.likesMerged)
            assertEquals(1, summary.dislikesMerged)
            assertEquals(1, summary.savesMerged)
            assertEquals(1, summary.historyMerged)

            // Re-importing the same backup must be idempotent.
            val repeatSummary = repo.importBackupMerge(backup)
            assertEquals(0, repeatSummary.playlistsMerged)
            assertEquals(0, repeatSummary.subscriptionsMerged)
            assertEquals(0, repeatSummary.likesMerged)
            assertEquals(0, repeatSummary.dislikesMerged)
            assertEquals(0, repeatSummary.savesMerged)
            assertEquals(0, repeatSummary.historyMerged)

            // Importing >100 older history entries only reports entries that survived pruning.
            val bulkHistory = (1..105).map { idx ->
                BackupVideoEntry("bulk_$idx", "Bulk $idx", "Maker", "", idx.toLong(), 0.2f)
            }
            val prunedSummary = repo.importBackupMerge(
                HampVidBackupPayload(1, 10_000L, emptyList(), emptyList(), emptyList(), emptyList(), bulkHistory)
            )
            assertEquals(99, prunedSummary.historyMerged)
            assertEquals(100, repo.history.first().size)

            val likedIds = repo.likedVideoIds.first().toSet()
            assertTrue("existing_vid" in likedIds)
            assertTrue("new_like" in likedIds)
            assertEquals(1, repo.playlists.first().size)
            assertEquals(listOf("v1", "v2"), repo.playlists.first().single().videoIds)
            assertEquals("Maker", repo.subscriptions.first().single().name)
        } finally {
            db.close()
        }
    }
}
