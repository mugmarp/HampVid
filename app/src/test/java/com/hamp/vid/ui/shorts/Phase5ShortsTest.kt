package com.hamp.vid.ui.shorts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.InMemoryShortsMetadataStore
import com.hamp.vid.data.SharedPrefsShortsMetadataStore
import com.hamp.vid.data.ShortsSupport
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.innertube.BrowseExtractor
import com.hamp.vid.ui.library.HistoryFilterChip
import com.hamp.vid.ui.library.LibraryFilterHelpers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Phase5ShortsTest {

    @Test
    fun browseExtractor_parsesReelItemRendererInsideReelShelf() {
        val json = JSONObject(
            """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "richGridRenderer": {
                          "contents": [{
                            "reelShelfRenderer": {
                              "items": [{
                                "reelItemRenderer": {
                                  "videoId": "abc123def45",
                                  "headline": { "simpleText": "Quick tip #shorts" },
                                  "viewCountText": { "simpleText": "12K views" },
                                  "thumbnail": {
                                    "thumbnails": [{ "url": "https://i.ytimg.com/vi/abc123def45/hqdefault.jpg" }]
                                  }
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent()
        )

        val videos = BrowseExtractor.parseBrowseResponse(json)
        assertEquals(1, videos.size)
        val item = videos.single()
        assertEquals("abc123def45", item.id)
        assertTrue(item.isShort)
        assertEquals("https://www.youtube.com/shorts/abc123def45", item.watchUrl)
        assertEquals("Quick tip #shorts", item.title)
    }

    @Test
    fun browseExtractor_parsesShortsLockupViewModelInsideRichShelf() {
        val json = JSONObject(
            """
            {
              "contents": {
                "sectionListRenderer": {
                  "contents": [{
                    "richShelfRenderer": {
                      "contents": [{
                        "richItemRenderer": {
                          "content": {
                            "shortsLockupViewModel": {
                              "onTap": {
                                "innertubeCommand": {
                                  "reelWatchEndpoint": {
                                    "videoId": "xyz987uvw65"
                                  }
                                }
                              },
                              "overlayMetadata": {
                                "primaryText": { "content": "One minute build" },
                                "secondaryText": { "content": "45K views" }
                              },
                              "thumbnail": {
                                "sources": [{ "url": "https://i.ytimg.com/vi/xyz987uvw65/frame0.jpg" }]
                              }
                            }
                          }
                        }
                      }]
                    }
                  }]
                }
              }
            }
            """.trimIndent()
        )

        val videos = BrowseExtractor.parseBrowseResponse(json)
        assertEquals(1, videos.size)
        val item = videos.single()
        assertEquals("xyz987uvw65", item.id)
        assertTrue(item.isShort)
        assertEquals("https://www.youtube.com/shorts/xyz987uvw65", item.watchUrl)
        assertEquals("One minute build", item.title)
    }

    @Test
    fun shortsMetadataStore_persistsAndCapsKnownShortIds() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SharedPrefsShortsMetadataStore.create(context)
        val ids = (1..520).map { "short_$it" }
        store.markShorts(ids)

        val current = store.knownShortIds.value
        assertEquals(InMemoryShortsMetadataStore.MAX_STORED_IDS, current.size)
        assertFalse(store.isKnownShort("short_1"))
        assertTrue(store.isKnownShort("short_520"))

        val reloaded = SharedPrefsShortsMetadataStore.create(context)
        assertTrue(reloaded.isKnownShort("short_520"))
        assertFalse(reloaded.isKnownShort("short_1"))
    }

    @Test
    fun shortsSupport_and_historyFilter_identifyShortsByRegistryOrTitle() {
        assertTrue(ShortsSupport.isShortEntry("s1", "Normal title", setOf("s1")))
        assertTrue(ShortsSupport.isShortEntry("s2", "Cool trick #shorts", emptySet()))
        assertFalse(ShortsSupport.isShortEntry("v1", "Full documentary", setOf("s1")))

        val history = listOf(
            HistoryEntity("s1", "Saved short", "Chan A", "", 0.5f, 3000L),
            HistoryEntity("s2", "Build clip #Shorts", "Chan B", "", 1.0f, 2000L),
            HistoryEntity("v1", "Regular video", "Chan C", "", 0.4f, 1000L)
        )
        val filtered = LibraryFilterHelpers.filterHistory(
            history = history,
            catalog = mapOf("s1" to LocalVideoMetadata("Saved short", "Chan A", "")),
            query = "",
            filter = HistoryFilterChip.SHORTS,
            knownShortIds = setOf("s1")
        )
        assertEquals(listOf("s1", "s2"), filtered.map { it.videoId })
    }

    @Test
    fun playbackPreferences_shortsAutoAdvanceDefaultsFalseAndPersists() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = com.hamp.vid.data.SharedPrefsPlaybackPreferences.create(context)
        assertFalse(prefs.shortsAutoAdvance.value)

        prefs.setShortsAutoAdvance(true)
        assertTrue(prefs.shortsAutoAdvance.value)

        val reloaded = com.hamp.vid.data.SharedPrefsPlaybackPreferences.create(context)
        assertTrue(reloaded.shortsAutoAdvance.value)

        reloaded.setShortsAutoAdvance(false)
        assertFalse(com.hamp.vid.data.SharedPrefsPlaybackPreferences.create(context).shortsAutoAdvance.value)
    }
}
