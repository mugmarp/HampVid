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
    fun `home and explore topic pools are distinct`() {
        assertTrue(YouTubeRepository.HOME_TOPIC_POOLS.size >= 3)
        assertTrue(YouTubeRepository.EXPLORE_TOPIC_POOLS.size >= 3)
        assertNotEquals(
            YouTubeRepository.HOME_TOPIC_POOLS.first(),
            YouTubeRepository.EXPLORE_TOPIC_POOLS.first()
        )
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
}
