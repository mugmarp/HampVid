package com.hamp.vid.data

import com.hamp.vid.domain.LiveVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeRepositoryDiscoveryTest {

    private fun video(id: String, isShort: Boolean = false) = LiveVideo(
        id = id,
        title = if (isShort) "Clip $id #shorts" else "Video $id",
        description = "",
        channel = "Channel",
        channelId = "UC1",
        publishedAt = "1 day ago",
        thumbnail = "https://i.ytimg.com/vi/$id/hq720.jpg",
        watchUrl = "https://www.youtube.com/watch?v=$id",
        views = "12,345 views",
        duration = if (isShort) "0:16" else "8:42",
        isShort = isShort
    )

    @Test
    fun `home topic pools cover diverse distinct topics`() {
        assertTrue(YouTubeRepository.HOME_TOPIC_POOLS.size >= 8)
        assertEquals(
            YouTubeRepository.HOME_TOPIC_POOLS.size,
            YouTubeRepository.HOME_TOPIC_POOLS.toSet().size
        )
        assertTrue(YouTubeRepository.HOME_TOPIC_POOLS.all { it.size >= 3 })
    }

    @Test
    fun `mixDiscoveryResults interleaves, deduplicates, and filters Shorts cleanly`() {
        val listA = listOf(video("a1"), video("short1", isShort = true), video("a2"))
        val listB = listOf(video("b1"), video("a1"), video("b2"))

        val mixed = YouTubeRepository.mixDiscoveryResults(
            lists = listOf(listA, listB),
            excludeShorts = true,
            shuffleSeed = null
        )
        assertEquals(listOf("a1", "b1", "a2", "b2"), mixed.map { it.id })

        val withShorts = YouTubeRepository.mixDiscoveryResults(
            lists = listOf(listA, listB),
            excludeShorts = false,
            shuffleSeed = null
        )
        assertTrue(withShorts.any { it.id == "short1" })
    }

    @Test
    fun `mixDiscoveryResults shuffleSeed produces varied ordering`() {
        val items = listOf((1..12).map { video("v$it") })
        val orderA = YouTubeRepository.mixDiscoveryResults(items, shuffleSeed = 11L).map { it.id }
        val orderB = YouTubeRepository.mixDiscoveryResults(items, shuffleSeed = 99L).map { it.id }
        assertEquals(orderA.toSet(), orderB.toSet())
        assertNotEquals(orderA, orderB)
    }

    @Test
    fun `normalizeSearchCacheKey is case-insensitive and trimmed`() {
        val keyA = YouTubeRepository.normalizeSearchCacheKey("us", "  Music  ")
        val keyB = YouTubeRepository.normalizeSearchCacheKey("US", "music")
        assertEquals("search:US:music", keyA)
        assertEquals(keyA, keyB)
    }

    @Test
    fun `shouldCacheMix rejects degraded single-topic results for multi-topic pools`() {
        assertEquals(false, YouTubeRepository.shouldCacheMix(successfulLists = 0, totalQueries = 3))
        assertEquals(false, YouTubeRepository.shouldCacheMix(successfulLists = 1, totalQueries = 3))
        assertEquals(true, YouTubeRepository.shouldCacheMix(successfulLists = 2, totalQueries = 3))
        assertEquals(true, YouTubeRepository.shouldCacheMix(successfulLists = 3, totalQueries = 3))
        assertEquals(true, YouTubeRepository.shouldCacheMix(successfulLists = 1, totalQueries = 1))
        assertEquals(false, YouTubeRepository.shouldCacheMix(successfulLists = 0, totalQueries = 0))
    }
}
