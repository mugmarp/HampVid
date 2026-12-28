package com.hamp.vid.ui.shorts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.FeedMode
import com.hamp.vid.data.SharedPrefsShortsMetadataStore
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.domain.FeedPersonalizer
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.playback.GlobalQueueManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Phase5EnhancementsTest {

    private fun sampleVideo(
        id: String,
        title: String = "Title $id",
        channel: String = "Channel $id"
    ) = LiveVideo(
        id = id,
        title = title,
        description = "",
        thumbnail = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
        channel = channel,
        channelId = "UC_$id",
        publishedAt = "",
        watchUrl = "https://www.youtube.com/watch?v=$id"
    )

    @Test
    fun pickBestThumbnailCandidate_preferVerticalPicksSharpVerticalOverHorizontal() {
        val chosen = MediaSelection.pickBestThumbnailCandidate(
            candidates = listOf(
                Triple("https://i.ytimg.com/vi/abc/hqdefault.jpg", 480, 360),
                Triple("https://i.ytimg.com/vi/abc/oar2.jpg", 405, 720)
            ),
            preferVertical = true
        )
        assertNotNull(chosen)
        assertEquals("https://i.ytimg.com/vi/abc/oar2.jpg", chosen?.first)
        assertEquals(405, chosen?.second)
        assertEquals(720, chosen?.third)
    }

    @Test
    fun shortsMetadataStore_lruRefreshKeepsRewatchedShortWithinCap() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SharedPrefsShortsMetadataStore.create(context)

        val initialIds = (0 until 500).map { "s$it" }
        store.markShorts(initialIds)
        assertTrue("s0" in store.knownShortIds.value)

        // Touch s0 again so it moves to the most-recent end of the LRU cap.
        store.markShorts(listOf("s0"))
        store.markShorts(listOf("s500"))

        val after = store.knownShortIds.value
        assertEquals(500, after.size)
        assertTrue("Re-watched s0 should remain in LRU cache", "s0" in after)
        assertFalse("Oldest untouched s1 should be evicted", "s1" in after)
        assertTrue("s500" in after)
    }

    @Test
    fun cleanDisplayTitle_stripsTrailingShortsHashtags() {
        assertEquals(
            "Top 5 Moments #viral",
            ShortsPlayerViewModel.cleanDisplayTitle("Top 5 Moments #shorts #viral")
        )
        assertEquals(
            "Unchanged Title",
            ShortsPlayerViewModel.cleanDisplayTitle("Unchanged Title")
        )
    }

    @Test
    fun globalQueueManager_supportsAddNextMoveClearAndConsume() {
        val qm = GlobalQueueManager()
        val a = sampleVideo("a")
        val b = sampleVideo("b")
        val c = sampleVideo("c")

        qm.addToQueue(a)
        qm.playLast(b)
        qm.playNext(c)
        assertEquals(listOf("c", "a", "b"), qm.pendingQueue.value.map { it.id })

        // Reorder c to index 2
        qm.moveItem(0, 2)
        assertEquals(listOf("a", "b", "c"), qm.pendingQueue.value.map { it.id })

        // Remove b
        qm.removeAt(1)
        assertEquals(listOf("a", "c"), qm.pendingQueue.value.map { it.id })

        // Consume excluding active video "a"
        val drained = qm.consumeIntoPlayer(activeVideoId = "a")
        assertEquals(listOf("c"), drained.map { it.id })
        assertTrue(qm.pendingQueue.value.isEmpty())

        qm.addToQueue(b)
        qm.clear()
        assertTrue(qm.pendingQueue.value.isEmpty())
    }

    @Test
    fun feedPersonalizer_scoresSignalsExcludesDislikesAndRespectsResetEpoch() {
        val now = 10_000_000_000L
        val oldWatch = HistoryEntity(
            videoId = "old1",
            title = "Retro Gaming Review",
            channel = "OldChannel",
            thumbnail = "",
            progress = 0.8f,
            lastWatchedAt = now - 5_000_000L
        )
        val recentFinished = HistoryEntity(
            videoId = "done1",
            title = "Kotlin Coroutines Deep Dive",
            channel = "AndroidDev",
            thumbnail = "",
            progress = 0.95f,
            lastWatchedAt = now - 10_000L
        )
        val liked = "like1"
        val sub = SubscriptionEntity(
            channelId = "UC_dev",
            name = "AndroidDev",
            thumbnail = "",
            subscribedAt = now - 20_000L
        )
        val profile = FeedPersonalizer.buildProfile(
            history = listOf(oldWatch, recentFinished),
            likedIds = listOf(liked),
            savedIds = emptyList(),
            subscriptions = listOf(sub),
            dislikedIds = setOf("bad1"),
            catalog = mapOf(
                liked to LocalVideoMetadata("Jetpack Compose Animations", "AndroidDev", "")
            ),
            recentSearches = listOf("kotlin flow"),
            resetEpochMs = 0L,
            nowMs = now
        )

        assertTrue(profile.hasSignals)
        assertTrue("AndroidDev" in profile.topChannels)

        val forYouQueries = FeedPersonalizer.buildQueries(profile, FeedMode.FOR_YOU, seed = 0)
        val balancedQueries = FeedPersonalizer.buildQueries(profile, FeedMode.BALANCED, seed = 0)
        val exploreQueries = FeedPersonalizer.buildQueries(profile, FeedMode.EXPLORE, seed = 0)
        assertTrue(forYouQueries.isNotEmpty())
        assertTrue(balancedQueries.size <= 2)
        assertTrue(exploreQueries.isEmpty())

        val candidates = listOf(
            sampleVideo("rand1", title = "Random Cooking Recipe", channel = "Chef"),
            sampleVideo("bad1", title = "Kotlin Compose Hack", channel = "AndroidDev"),
            sampleVideo("done1", title = "Kotlin Coroutines Deep Dive", channel = "AndroidDev"),
            sampleVideo("match1", title = "Kotlin Compose Performance", channel = "AndroidDev")
        )
        val ranked = FeedPersonalizer.rankAndFilter(candidates, profile, FeedMode.FOR_YOU)
        assertEquals("match1", ranked.first().id)
        assertFalse("Disliked video must be excluded", ranked.any { it.id == "bad1" })

        val resetProfile = FeedPersonalizer.buildProfile(
            history = listOf(oldWatch),
            likedIds = emptyList(),
            savedIds = emptyList(),
            subscriptions = emptyList(),
            dislikedIds = emptySet(),
            recentSearches = emptyList(),
            resetEpochMs = now,
            nowMs = now
        )
        assertFalse("History prior to resetEpochMs should be ignored", resetProfile.hasSignals)
    }
}
