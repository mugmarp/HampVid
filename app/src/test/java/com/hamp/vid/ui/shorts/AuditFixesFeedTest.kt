package com.hamp.vid.ui.shorts

import com.hamp.vid.data.FeedMode
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.domain.FeedPersonalizer
import com.hamp.vid.domain.LiveVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditFixesFeedTest {

    private fun sampleVideo(id: String, title: String, channel: String) = LiveVideo(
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
    fun feedPersonalizer_resetEpochSkipsPreResetLikesSavesAndCompletedIds() {
        val resetAt = 5_000_000_000L
        val oldWatch = HistoryEntity(
            videoId = "old_liked",
            title = "Retro Console Modding",
            channel = "OldLikesChannel",
            thumbnail = "",
            progress = 0.96f,
            lastWatchedAt = resetAt - 100_000L
        )
        val profile = FeedPersonalizer.buildProfile(
            history = listOf(oldWatch),
            likedIds = listOf("old_liked", "unwatched_like"),
            savedIds = listOf("old_liked", "unwatched_save"),
            subscriptions = emptyList(),
            dislikedIds = emptySet(),
            catalog = mapOf(
                "old_liked" to LocalVideoMetadata("Retro Console Modding", "OldLikesChannel", ""),
                "unwatched_like" to LocalVideoMetadata("Old Cooking Tips", "OldChef", ""),
                "unwatched_save" to LocalVideoMetadata("Old Gardening Guide", "OldGarden", "")
            ),
            recentSearches = emptyList(),
            resetEpochMs = resetAt,
            nowMs = resetAt + 1_000L
        )

        assertFalse("Pre-reset likes/saves must not carry over", profile.hasSignals)
        assertTrue("Pre-reset completed video must not stay excluded", profile.completedVideoIds.isEmpty())
    }

    @Test
    fun feedPersonalizer_resetEpochKeepsPostResetLikeAndSaveSignals() {
        val resetAt = 5_000_000_000L
        val newWatch = HistoryEntity(
            videoId = "new_liked",
            title = "Jetpack Compose Layout",
            channel = "ModernAndroid",
            thumbnail = "",
            progress = 0.95f,
            lastWatchedAt = resetAt + 50_000L
        )
        val profile = FeedPersonalizer.buildProfile(
            history = listOf(newWatch),
            likedIds = listOf("new_liked"),
            savedIds = listOf("new_liked"),
            subscriptions = emptyList(),
            dislikedIds = emptySet(),
            catalog = mapOf(
                "new_liked" to LocalVideoMetadata("Jetpack Compose Layout", "ModernAndroid", "")
            ),
            recentSearches = emptyList(),
            resetEpochMs = resetAt,
            nowMs = resetAt + 60_000L
        )

        assertTrue(profile.hasSignals)
        assertTrue("ModernAndroid" in profile.topChannels)
        assertTrue("new_liked" in profile.completedVideoIds)

        val ranked = FeedPersonalizer.rankAndFilter(
            candidates = listOf(
                sampleVideo("other", "Daily Vlog", "RandomVlogs"),
                sampleVideo("match", "Jetpack Compose Tips", "ModernAndroid")
            ),
            profile = profile,
            feedMode = FeedMode.FOR_YOU
        )
        assertEquals("match", ranked.first().id)
    }
}
