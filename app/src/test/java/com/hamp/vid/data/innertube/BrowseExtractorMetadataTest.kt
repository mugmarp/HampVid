package com.hamp.vid.data.innertube

import org.json.JSONArray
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
class BrowseExtractorMetadataTest {

    @Test
    fun `parseBrowseResponse extracts lockupViewModel views, publishedAt, duration, and vertical Shorts`() {
        val lockupVideo = JSONObject()
            .put("contentType", "LOCKUP_CONTENT_TYPE_VIDEO")
            .put("contentId", "vidLockup1")
            .put(
                "contentImage",
                JSONObject().put(
                    "thumbnailViewModel",
                    JSONObject()
                        .put(
                            "image",
                            JSONObject().put(
                                "sources",
                                JSONArray().put(
                                    JSONObject()
                                        .put("url", "https://i.ytimg.com/vi/vidLockup1/hq720.jpg")
                                        .put("width", 1280)
                                        .put("height", 720)
                                )
                            )
                        )
                        .put(
                            "overlays",
                            JSONArray().put(
                                JSONObject().put(
                                    "thumbnailBottomOverlayViewModel",
                                    JSONObject().put(
                                        "badges",
                                        JSONArray().put(
                                            JSONObject().put(
                                                "thumbnailBadgeViewModel",
                                                JSONObject().put("text", "12:34")
                                            )
                                        )
                                    )
                                )
                            )
                        )
                )
            )
            .put(
                "metadata",
                JSONObject().put(
                    "lockupMetadataViewModel",
                    JSONObject()
                        .put("title", JSONObject().put("content", "Modern Lockup Documentary"))
                        .put(
                            "metadata",
                            JSONObject().put(
                                "contentMetadataViewModel",
                                JSONObject().put(
                                    "metadataRows",
                                    JSONArray()
                                        .put(
                                            JSONObject().put(
                                                "metadataParts",
                                                JSONArray().put(
                                                    JSONObject().put(
                                                        "text",
                                                        JSONObject().put("content", "Doc Studio")
                                                    )
                                                )
                                            )
                                        )
                                        .put(
                                            JSONObject().put(
                                                "metadataParts",
                                                JSONArray()
                                                    .put(
                                                        JSONObject().put(
                                                            "text",
                                                            JSONObject().put("content", "42K views")
                                                        )
                                                    )
                                                    .put(
                                                        JSONObject().put(
                                                            "text",
                                                            JSONObject().put("content", "3 days ago")
                                                        )
                                                    )
                                            )
                                        )
                                )
                            )
                        )
                )
            )

        val verticalShort = JSONObject()
            .put("videoId", "shortVert1")
            .put("title", JSONObject().put("simpleText", "Quick vertical clip"))
            .put(
                "thumbnail",
                JSONObject().put(
                    "thumbnails",
                    JSONArray().put(
                        JSONObject()
                            .put("url", "https://i.ytimg.com/vi/shortVert1/oar2.jpg")
                            .put("width", 405)
                            .put("height", 720)
                    )
                )
            )

        val mixedLandscape = JSONObject()
            .put("videoId", "landscapeMix1")
            .put("title", JSONObject().put("simpleText", "Regular Widescreen Video"))
            .put(
                "thumbnail",
                JSONObject().put(
                    "thumbnails",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("url", "https://i.ytimg.com/vi/landscapeMix1/vertical_prev.jpg")
                                .put("width", 180)
                                .put("height", 320)
                        )
                        .put(
                            JSONObject()
                                .put("url", "https://i.ytimg.com/vi/landscapeMix1/hq720.jpg")
                                .put("width", 1280)
                                .put("height", 720)
                        )
                )
            )

        val response = JSONObject().put(
            "contents",
            JSONObject().put(
                "itemSectionRenderer",
                JSONObject().put(
                    "contents",
                    JSONArray()
                        .put(JSONObject().put("lockupViewModel", lockupVideo))
                        .put(JSONObject().put("videoRenderer", verticalShort))
                        .put(JSONObject().put("videoRenderer", mixedLandscape))
                )
            )
        )

        val parsed = BrowseExtractor.parseBrowseResponse(response)
        assertEquals(3, parsed.size)

        val lockup = parsed[0]
        assertEquals("vidLockup1", lockup.id)
        assertEquals("Doc Studio", lockup.channel)
        assertEquals("42K views", lockup.views)
        assertEquals("3 days ago", lockup.publishedAt)
        assertEquals("12:34", lockup.duration)
        assertFalse(lockup.isShort)

        val vert = parsed[1]
        assertEquals("shortVert1", vert.id)
        assertTrue(vert.isShort)

        val mixed = parsed[2]
        assertEquals("landscapeMix1", mixed.id)
        assertFalse(mixed.isShort)
        assertEquals("https://i.ytimg.com/vi/landscapeMix1/hq720.jpg", mixed.thumbnail)
    }
}
