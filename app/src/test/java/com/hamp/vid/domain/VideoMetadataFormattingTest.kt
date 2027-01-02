package com.hamp.vid.domain

import com.hamp.vid.data.innertube.PlayerExtractor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VideoMetadataFormattingTest {

    @Test
    fun `formatCompactViewCount compacts raw numbers and preserves units`() {
        assertEquals("46K views", MediaSelection.formatCompactViewCount("46123"))
        assertEquals("1.2M views", MediaSelection.formatCompactViewCount("1,234,567"))
        assertEquals("999 views", MediaSelection.formatCompactViewCount("999"))
        assertEquals("1 view", MediaSelection.formatCompactViewCount("1"))
        assertEquals("No views", MediaSelection.formatCompactViewCount("0"))
        assertEquals("46K views", MediaSelection.formatCompactViewCount("46K views"))
        assertEquals("1.5K watching", MediaSelection.formatCompactViewCount("1500 watching"))
        assertNull(MediaSelection.formatCompactViewCount(""))
    }

    @Test
    fun `formatCompactLikeCount compacts numeric and textual counts`() {
        assertEquals("1.2K", MediaSelection.formatCompactLikeCount("1234"))
        assertEquals("45K", MediaSelection.formatCompactLikeCount("45,010"))
        assertEquals("1.2M", MediaSelection.formatCompactLikeCount("1.2M likes"))
        assertNull(MediaSelection.formatCompactLikeCount("0"))
        assertNull(MediaSelection.formatCompactLikeCount(""))
        assertNull(MediaSelection.formatCompactLikeCount("N/A"))
        assertNull(MediaSelection.formatCompactLikeCount("--"))
        assertNull(MediaSelection.formatCompactLikeCount("-"))
        assertNull(MediaSelection.formatCompactLikeCount("Like"))
    }

    @Test
    fun `formatPublishedDate parses iso datetime and flags recent uploads`() {
        val now = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            set(2027, Calendar.JANUARY, 2, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val sixHoursAgo = MediaSelection.formatPublishedDate("2027-01-02T06:00:00Z", nowMs = now)
        assertNotNull(sixHoursAgo)
        assertEquals("6h ago", sixHoursAgo!!.relative)
        assertEquals("Jan 2, 2027", sixHoursAgo.exact)
        assertTrue(sixHoursAgo.isRecent)

        val fourMonthsAgo = MediaSelection.formatPublishedDate("2026-08-14", nowMs = now)
        assertNotNull(fourMonthsAgo)
        assertEquals("Aug 14, 2026", fourMonthsAgo!!.exact)
        assertFalse(fourMonthsAgo.isRecent)
        assertTrue(fourMonthsAgo.relative.endsWith("ago"))
    }

    @Test
    fun `formatPublishedDate detects recency and compacts relative strings`() {
        assertTrue(MediaSelection.isRecentPublishedText("3 hours ago"))
        assertTrue(MediaSelection.isRecentPublishedText("1 day ago"))
        assertTrue(MediaSelection.isRecentPublishedText("Yesterday"))
        assertFalse(MediaSelection.isRecentPublishedText("4 days ago"))
        assertFalse(MediaSelection.isRecentPublishedText("2 months ago"))
        assertFalse(MediaSelection.isRecentPublishedText("Streamed 3 weeks ago"))

        assertEquals("1d ago", MediaSelection.formatPublishedDate("1 day ago")?.relative)
        assertEquals("22h ago", MediaSelection.formatPublishedDate("22 hours ago")?.relative)
        assertEquals("Streamed 3w ago", MediaSelection.formatPublishedDate("Streamed 3 weeks ago")?.relative)
    }

    @Test
    fun `extractHashtags and parseTimestampSeconds handle real description tokens`() {
        val tags = MediaSelection.extractHashtags("Great talk #Kotlin #android #kotlin #123 #ComposeUI", limit = 3)
        assertEquals(listOf("#Kotlin", "#android", "#ComposeUI"), tags)
        assertEquals(83L, MediaSelection.parseTimestampSeconds("1:23"))
        assertEquals(3723L, MediaSelection.parseTimestampSeconds("1:02:03"))
        assertNull(MediaSelection.parseTimestampSeconds("1:99"))
    }

    @Test
    fun `isLiveMetadataHint matches live badges and watching counts`() {
        assertTrue(MediaSelection.isLiveMetadataHint("Live", "120 views"))
        assertTrue(MediaSelection.isLiveMetadataHint("", "420 watching"))
        assertFalse(MediaSelection.isLiveMetadataHint("2d ago", "12K views"))
    }

    @Test
    fun `parseWatchNextMetadata extracts description likes dates and views`() {
        val response = JSONObject().put(
            "contents",
            JSONObject().put(
                "twoColumnWatchNextResults",
                JSONObject().put(
                    "results",
                    JSONObject().put(
                        "results",
                        JSONObject().put(
                            "contents",
                            JSONArray()
                                .put(
                                    JSONObject().put(
                                        "videoPrimaryInfoRenderer",
                                        JSONObject()
                                            .put("dateText", JSONObject().put("simpleText", "Jan 1, 2027"))
                                            .put("relativeDateText", JSONObject().put("simpleText", "1 day ago"))
                                            .put(
                                                "viewCount",
                                                JSONObject().put(
                                                    "videoViewCountRenderer",
                                                    JSONObject().put(
                                                        "viewCount",
                                                        JSONObject().put("simpleText", "46,123 views")
                                                    )
                                                )
                                            )
                                            .put(
                                                "videoActions",
                                                JSONObject().put(
                                                    "menuRenderer",
                                                    JSONObject().put(
                                                        "topLevelButtons",
                                                        JSONArray().put(
                                                            JSONObject().put(
                                                                "segmentedLikeDislikeButtonViewModel",
                                                                JSONObject().put(
                                                                    "likeButtonViewModel",
                                                                    JSONObject().put(
                                                                        "likeButtonViewModel",
                                                                        JSONObject().put(
                                                                            "toggleButtonViewModel",
                                                                            JSONObject().put(
                                                                                "toggleButtonViewModel",
                                                                                JSONObject().put(
                                                                                    "defaultButtonViewModel",
                                                                                    JSONObject().put(
                                                                                        "buttonViewModel",
                                                                                        JSONObject().put("title", "1.2K")
                                                                                    )
                                                                                )
                                                                            )
                                                                        )
                                                                    )
                                                                )
                                                            )
                                                        )
                                                    )
                                                )
                                            )
                                    )
                                )
                                .put(
                                    JSONObject().put(
                                        "videoSecondaryInfoRenderer",
                                        JSONObject().put(
                                            "attributedDescription",
                                            JSONObject().put("content", "Full desc #Android 01:30 https://example.com")
                                        )
                                    )
                                )
                        )
                    )
                )
            )
        )

        val meta = PlayerExtractor.parseWatchNextMetadata(response)
        assertNotNull(meta)
        assertEquals("Full desc #Android 01:30 https://example.com", meta!!.description)
        assertEquals("1.2K", meta.likes)
        assertEquals("1 day ago", meta.relativeDateText)
        assertEquals("Jan 1, 2027", meta.dateText)
        assertEquals("46,123 views", meta.viewCountText)
    }

    @Test
    fun `parseWatchNextMetadata rejects NA likes in button and factoid`() {
        val response = JSONObject()
            .put(
                "contents",
                JSONObject().put(
                    "twoColumnWatchNextResults",
                    JSONObject().put(
                        "results",
                        JSONObject().put(
                            "results",
                            JSONObject().put(
                                "contents",
                                JSONArray().put(
                                    JSONObject().put(
                                        "videoPrimaryInfoRenderer",
                                        JSONObject()
                                            .put("dateText", JSONObject().put("simpleText", "Dec 31, 2026"))
                                            .put(
                                                "videoActions",
                                                JSONObject().put(
                                                    "menuRenderer",
                                                    JSONObject().put(
                                                        "topLevelButtons",
                                                        JSONArray().put(
                                                            JSONObject().put(
                                                                "segmentedLikeDislikeButtonViewModel",
                                                                JSONObject().put(
                                                                    "likeButtonViewModel",
                                                                    JSONObject().put(
                                                                        "likeButtonViewModel",
                                                                        JSONObject().put(
                                                                            "toggleButtonViewModel",
                                                                            JSONObject().put(
                                                                                "toggleButtonViewModel",
                                                                                JSONObject().put(
                                                                                    "defaultButtonViewModel",
                                                                                    JSONObject().put(
                                                                                        "buttonViewModel",
                                                                                        JSONObject().put("title", "N/A")
                                                                                    )
                                                                                )
                                                                            )
                                                                        )
                                                                    )
                                                                )
                                                            )
                                                        )
                                                    )
                                                )
                                            )
                                    )
                                )
                            )
                        )
                    )
                )
            )
            .put(
                "engagementPanels",
                JSONArray().put(
                    JSONObject().put(
                        "videoDescriptionHeaderRenderer",
                        JSONObject().put(
                            "factoid",
                            JSONArray().put(
                                JSONObject().put(
                                    "factoidRenderer",
                                    JSONObject()
                                        .put("label", JSONObject().put("simpleText", "Likes"))
                                        .put("value", JSONObject().put("simpleText", "N/A"))
                                )
                            )
                        )
                    )
                )
            )

        val meta = PlayerExtractor.parseWatchNextMetadata(response)
        assertNotNull(meta)
        assertEquals("", meta!!.likes)
        assertEquals("Dec 31, 2026", meta.dateText)
    }
}
