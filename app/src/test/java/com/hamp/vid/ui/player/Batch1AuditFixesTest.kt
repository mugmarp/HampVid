package com.hamp.vid.ui.player

import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.captions.CaptionsService
import com.hamp.vid.data.innertube.InnerTubeClient
import com.hamp.vid.data.innertube.PlayerExtractor
import com.hamp.vid.data.innertube.PoTokenBundle
import com.hamp.vid.data.innertube.PoTokenProvider
import com.hamp.vid.domain.CaptionTrack
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.PlaybackSource
import com.hamp.vid.domain.ResolutionPurpose
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Batch1AuditFixesTest {

    @Test
    fun `matchesVirtualFingerprint avoids false positives on substrings containing arc`() {
        assertFalse(MediaSelection.matchesVirtualFingerprint("motorola march edge 50"))
        assertFalse(MediaSelection.matchesVirtualFingerprint("samsung monarch research build"))
        assertFalse(MediaSelection.matchesVirtualFingerprint("pixel arcade edition"))
        assertTrue(MediaSelection.matchesVirtualFingerprint("intel arc graphics device"))
        assertTrue(MediaSelection.matchesVirtualFingerprint("google sdk_gphone64_arm64 ranchu"))
        assertTrue(MediaSelection.matchesVirtualFingerprint("android emulator"))
    }

    @Test
    fun `isDegradedLowResOnly flags empty or 360p progressive only sources`() {
        val repo = YouTubeRepository()
        assertTrue(repo.isDegradedLowResOnly(emptyList()))
        assertTrue(
            repo.isDegradedLowResOnly(
                listOf(
                    PlaybackSource(
                        uri = "https://example.com/360.mp4",
                        contentType = ContentType.PROGRESSIVE,
                        qualityLabel = "360p",
                        height = 360
                    )
                )
            )
        )
        assertFalse(
            repo.isDegradedLowResOnly(
                listOf(
                    PlaybackSource(
                        uri = "https://example.com/720.mp4",
                        contentType = ContentType.PROGRESSIVE,
                        qualityLabel = "720p",
                        height = 720
                    )
                )
            )
        )
        assertFalse(
            repo.isDegradedLowResOnly(
                listOf(
                    PlaybackSource(
                        uri = "https://example.com/manifest.m3u8",
                        contentType = ContentType.HLS,
                        qualityLabel = "Auto"
                    )
                )
            )
        )
        assertFalse(
            repo.isDegradedLowResOnly(
                listOf(
                    PlaybackSource(
                        uri = "https://example.com/video.mp4",
                        contentType = ContentType.ADAPTIVE_VIDEO,
                        qualityLabel = "1080p",
                        height = 1080
                    )
                )
            )
        )
    }

    @Test
    fun `CaptionsService parses srv3, classic xml, and json3 formats`() {
        val srv3 = """
            <?xml version="1.0" encoding="utf-8" ?>
            <timedtext format="3">
              <body>
                <p t="1500" d="2500">Hello &amp; welcome</p>
                <p t="4000" d="1000"><s>Second</s> <s>line</s></p>
              </body>
            </timedtext>
        """.trimIndent()
        val srv3Cues = CaptionsService.parseAnyCaptionBody(srv3)
        assertEquals(2, srv3Cues.size)
        assertEquals(1.5, srv3Cues[0].startSeconds, 0.001)
        assertEquals(4.0, srv3Cues[0].endSeconds, 0.001)
        assertEquals("Hello & welcome", srv3Cues[0].text)
        assertEquals("Second line", srv3Cues[1].text)

        val classicXml = """
            <transcript>
              <text start="0.5" dur="1.5">Classic line</text>
            </transcript>
        """.trimIndent()
        val xmlCues = CaptionsService.parseSrv3Xml(classicXml)
        assertEquals(1, xmlCues.size)
        assertEquals(0.5, xmlCues[0].startSeconds, 0.001)
        assertEquals(2.0, xmlCues[0].endSeconds, 0.001)
        assertEquals("Classic line", xmlCues[0].text)

        val json3 = """
            {
              "events": [
                { "tStartMs": 2000, "dDurationMs": 3000, "segs": [ { "utf8": "Json " }, { "utf8": "cue" } ] }
              ]
            }
        """.trimIndent()
        val jsonCues = CaptionsService.parseAnyCaptionBody(json3)
        assertEquals(1, jsonCues.size)
        assertEquals(2.0, jsonCues[0].startSeconds, 0.001)
        assertEquals(5.0, jsonCues[0].endSeconds, 0.001)
        assertEquals("Json cue", jsonCues[0].text)
    }

    @Test
    fun `loadCaptionTrack strips internal poToken header, adds pot query param, and falls back to json3`() = runBlocking {
        val seenRequests = mutableListOf<Request>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                seenRequests.add(req)
                val fmt = req.url.queryParameter("fmt")
                if (fmt == "json3") {
                    okResponse(
                        req,
                        """{"events":[{"tStartMs":1000,"dDurationMs":2000,"segs":[{"utf8":"Fallback works"}]}]}""",
                        "application/json"
                    )
                } else {
                    okResponse(req, "", "text/vtt")
                }
            })
            .build()

        val track = CaptionTrack(
            id = "en:manual",
            languageCode = "en",
            label = "English",
            autoGenerated = false,
            uri = "https://www.youtube.com/api/timedtext?v=dQw4w9WgXcQ&lang=en&expire=4102444800",
            headers = mapOf(
                CaptionsService.HEADER_PO_TOKEN to "test_pot_123",
                "User-Agent" to "HampVidTest/1.0"
            )
        )

        val cues = CaptionsService.loadCaptionTrack(mockHttp, track)
        assertEquals(1, cues.size)
        assertEquals("Fallback works", cues.first().text)
        assertTrue(seenRequests.isNotEmpty())
        assertTrue(seenRequests.all { it.header(CaptionsService.HEADER_PO_TOKEN) == null })
        assertTrue(seenRequests.all { it.url.queryParameter("pot") == "test_pot_123" })
        assertTrue(seenRequests.any { it.url.queryParameter("fmt") == "vtt" })
        assertTrue(seenRequests.any { it.url.queryParameter("fmt") == "json3" })
        assertNull(seenRequests.first().header(CaptionsService.HEADER_PO_TOKEN))
    }

    @Test
    fun `extractPlayer skips degraded 360p to find adaptive HD and preserves fallback captions`() = runBlocking {
        val attemptedClients = mutableListOf<String>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/sw.js_data") -> okResponse(
                        req,
                        """{"INNERTUBE_API_KEY":"AIzaSyBatch1Key1234567890123456","visitorData":"CgtBatch1Visitor12345"}""",
                        "text/plain"
                    )
                    path.endsWith("/iframe_api") -> okResponse(
                        req,
                        """var url="https:\/\/www.youtube.com\/s\/player\/pid_batch1\/player_ias.vflset\/en_US\/base.js";""",
                        "application/javascript"
                    )
                    path.contains("/s/player/pid_batch1/") -> okResponse(
                        req,
                        """var cfg={signatureTimestamp:20250};""",
                        "application/javascript"
                    )
                    path.endsWith("/youtubei/v1/player") -> {
                        val clientName = JSONObject(requestBody(req))
                            .getJSONObject("context")
                            .getJSONObject("client")
                            .getString("clientName")
                        attemptedClients.add(clientName)
                        if (clientName == "ANDROID_VR") {
                            val degradedWithCaptions = JSONObject().apply {
                                put("playabilityStatus", JSONObject().put("status", "OK"))
                                put("videoDetails", JSONObject().apply {
                                    put("title", "Degraded VR")
                                    put("author", "Channel")
                                    put("channelId", "UC1")
                                    put("lengthSeconds", "120")
                                    put("isLiveContent", false)
                                })
                                put("streamingData", JSONObject().apply {
                                    put("expiresInSeconds", "21540")
                                    put("formats", JSONArray().put(JSONObject().apply {
                                        put("itag", 18)
                                        put("url", "https://rr1---sn.googlevideo.com/videoplayback?expire=4102444800")
                                        put("mimeType", """video/mp4; codecs="avc1.42001E, mp4a.40.2"""")
                                        put("width", 640)
                                        put("height", 360)
                                        put("qualityLabel", "360p")
                                    }))
                                })
                                put("captions", JSONObject().put(
                                    "playerCaptionsTracklistRenderer",
                                    JSONObject().put("captionTracks", JSONArray().put(JSONObject().apply {
                                        put("baseUrl", "https://www.youtube.com/api/timedtext?v=dQw4w9WgXcQ&lang=en")
                                        put("languageCode", "en")
                                        put("name", JSONObject().put("simpleText", "English"))
                                    }))
                                ))
                            }
                            okResponse(req, degradedWithCaptions.toString())
                        } else {
                            val hdAdaptiveNoCaptions = JSONObject().apply {
                                put("playabilityStatus", JSONObject().put("status", "OK"))
                                put("videoDetails", JSONObject().apply {
                                    put("title", "HD Adaptive")
                                    put("author", "Channel")
                                    put("channelId", "UC1")
                                    put("lengthSeconds", "120")
                                    put("isLiveContent", false)
                                })
                                put("streamingData", JSONObject().apply {
                                    put("expiresInSeconds", "21540")
                                    put("adaptiveFormats", JSONArray()
                                        .put(JSONObject().apply {
                                            put("itag", 137)
                                            put("url", "https://rr2---sn.googlevideo.com/videoplayback?expire=4102444800&type=v")
                                            put("mimeType", """video/mp4; codecs="avc1.640028"""")
                                            put("width", 1920)
                                            put("height", 1080)
                                            put("qualityLabel", "1080p")
                                            put("bitrate", 4_000_000)
                                        })
                                        .put(JSONObject().apply {
                                            put("itag", 140)
                                            put("url", "https://rr2---sn.googlevideo.com/videoplayback?expire=4102444800&type=a")
                                            put("mimeType", """audio/mp4; codecs="mp4a.40.2"""")
                                            put("bitrate", 128_000)
                                        })
                                    )
                                })
                            }
                            okResponse(req, hdAdaptiveNoCaptions.toString())
                        }
                    }
                    else -> okResponse(req, "{}", code = 404)
                }
            })
            .build()

        val details = PlayerExtractor.extractPlayer(
            client = InnerTubeClient(mockHttp),
            videoId = "dQw4w9WgXcQ",
            purpose = ResolutionPurpose.PLAYBACK,
            poTokenProvider = null
        )

        assertEquals(listOf("ANDROID_VR", "VISIONOS"), attemptedClients)
        assertEquals("HD Adaptive", details.title)
        assertTrue(details.nativePlaybackCandidates.any { it.height == 1080 })
        assertEquals(1, details.captionTracks.size)
        assertEquals("en", details.captionTracks.first().languageCode)
    }

    @Test
    fun `extractPlayer invalidates poToken session and retries once on LOGIN_REQUIRED`() = runBlocking {
        val invalidated = AtomicInteger(0)
        val shouldSucceed = AtomicBoolean(false)
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/sw.js_data") -> okResponse(
                        req,
                        """{"INNERTUBE_API_KEY":"AIzaSyLoginRetryKey123456789012","visitorData":"CgtRetryVisitor12345"}""",
                        "text/plain"
                    )
                    path.endsWith("/iframe_api") -> okResponse(
                        req,
                        """var url="https:\/\/www.youtube.com\/s\/player\/pid_retry1\/player_ias.vflset\/en_US\/base.js";""",
                        "application/javascript"
                    )
                    path.contains("/s/player/pid_retry1/") -> okResponse(
                        req,
                        """var cfg={signatureTimestamp:20251};""",
                        "application/javascript"
                    )
                    path.endsWith("/youtubei/v1/player") -> {
                        if (shouldSucceed.get()) {
                            val okJson = JSONObject().apply {
                                put("playabilityStatus", JSONObject().put("status", "OK"))
                                put("videoDetails", JSONObject().apply {
                                    put("title", "Recovered After Reset")
                                    put("author", "Channel")
                                    put("channelId", "UC1")
                                    put("lengthSeconds", "60")
                                    put("isLiveContent", false)
                                })
                                put("streamingData", JSONObject().apply {
                                    put("expiresInSeconds", "21540")
                                    put("formats", JSONArray().put(JSONObject().apply {
                                        put("itag", 22)
                                        put("url", "https://rr3---sn.googlevideo.com/videoplayback?expire=4102444800")
                                        put("mimeType", """video/mp4; codecs="avc1.64001F, mp4a.40.2"""")
                                        put("width", 1280)
                                        put("height", 720)
                                        put("qualityLabel", "720p")
                                    }))
                                })
                            }
                            okResponse(req, okJson.toString())
                        } else {
                            okResponse(
                                req,
                                """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm you're not a bot"}}"""
                            )
                        }
                    }
                    else -> okResponse(req, "{}", code = 404)
                }
            })
            .build()

        val fakePoProvider = object : PoTokenProvider {
            override suspend fun getTokens(
                visitorData: String?,
                videoId: String?,
                apiKey: String?,
                region: String
            ): PoTokenBundle = PoTokenBundle("p_pot", "s_pot", visitorData, "fake")

            override fun lastErrorMessage(): String? = null

            override fun invalidateSession() {
                invalidated.incrementAndGet()
                shouldSucceed.set(true)
            }
        }

        val details = PlayerExtractor.extractPlayer(
            client = InnerTubeClient(mockHttp),
            videoId = "dQw4w9WgXcQ",
            purpose = ResolutionPurpose.PLAYBACK,
            poTokenProvider = fakePoProvider
        )

        assertEquals(1, invalidated.get())
        assertEquals("Recovered After Reset", details.title)
        assertTrue(details.nativePlaybackCandidates.any { it.height == 720 })
    }

    @Test
    fun `formatSpeedLabel formats preset and fractional speeds up to 3x`() {
        assertEquals("0.25×", formatSpeedLabel(0.25f))
        assertEquals("0.5×", formatSpeedLabel(0.5f))
        assertEquals("1×", formatSpeedLabel(1.0f))
        assertEquals("1.25×", formatSpeedLabel(1.25f))
        assertEquals("1.5×", formatSpeedLabel(1.5f))
        assertEquals("2×", formatSpeedLabel(2.0f))
        assertEquals("2.75×", formatSpeedLabel(2.75f))
        assertEquals("3×", formatSpeedLabel(3.0f))
    }

    @Test
    fun `extractPlayer DOWNLOAD_VIDEO skips single 360p client to find multi-quality HD options`() = runBlocking {
        val attemptedClients = mutableListOf<String>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/youtubei/v1/player") -> {
                        val clientName = JSONObject(requestBody(req))
                            .getJSONObject("context")
                            .getJSONObject("client")
                            .getString("clientName")
                        attemptedClients.add(clientName)
                        if (clientName == "ANDROID_VR") {
                            val single360 = JSONObject().apply {
                                put("playabilityStatus", JSONObject().put("status", "OK"))
                                put("videoDetails", JSONObject().apply {
                                    put("title", "Single 360p")
                                    put("author", "Channel")
                                    put("channelId", "UC1")
                                    put("lengthSeconds", "120")
                                    put("isLiveContent", false)
                                })
                                put("streamingData", JSONObject().apply {
                                    put("expiresInSeconds", "21540")
                                    put("formats", JSONArray().put(JSONObject().apply {
                                        put("itag", 18)
                                        put("url", "https://rr1---sn.googlevideo.com/videoplayback?expire=4102444800")
                                        put("mimeType", """video/mp4; codecs="avc1.42001E, mp4a.40.2"""")
                                        put("width", 640)
                                        put("height", 360)
                                        put("qualityLabel", "360p")
                                    }))
                                })
                            }
                            okResponse(req, single360.toString())
                        } else {
                            val rich = JSONObject().apply {
                                put("playabilityStatus", JSONObject().put("status", "OK"))
                                put("videoDetails", JSONObject().apply {
                                    put("title", "Multi Quality Video")
                                    put("author", "Channel")
                                    put("channelId", "UC1")
                                    put("lengthSeconds", "120")
                                    put("isLiveContent", false)
                                })
                                put("streamingData", JSONObject().apply {
                                    put("expiresInSeconds", "21540")
                                    put("adaptiveFormats", JSONArray()
                                        .put(JSONObject().apply {
                                            put("itag", 137)
                                            put("url", "https://rr2---sn.googlevideo.com/videoplayback?expire=4102444800&itag=137")
                                            put("mimeType", """video/mp4; codecs="avc1.640028"""")
                                            put("width", 1920)
                                            put("height", 1080)
                                            put("qualityLabel", "1080p")
                                            put("bitrate", 4_000_000)
                                        })
                                        .put(JSONObject().apply {
                                            put("itag", 136)
                                            put("url", "https://rr2---sn.googlevideo.com/videoplayback?expire=4102444800&itag=136")
                                            put("mimeType", """video/mp4; codecs="avc1.4d401f"""")
                                            put("width", 1280)
                                            put("height", 720)
                                            put("qualityLabel", "720p")
                                            put("bitrate", 2_000_000)
                                        })
                                        .put(JSONObject().apply {
                                            put("itag", 140)
                                            put("url", "https://rr2---sn.googlevideo.com/videoplayback?expire=4102444800&itag=140")
                                            put("mimeType", """audio/mp4; codecs="mp4a.40.2"""")
                                            put("bitrate", 128_000)
                                        })
                                    )
                                })
                            }
                            okResponse(req, rich.toString())
                        }
                    }
                    else -> okResponse(req, "{}", code = 404)
                }
            })
            .build()

        val details = PlayerExtractor.extractPlayer(
            client = InnerTubeClient(mockHttp),
            videoId = "dQw4w9WgXcQ",
            purpose = ResolutionPurpose.DOWNLOAD_VIDEO,
            poTokenProvider = null
        )

        assertEquals(listOf("ANDROID_VR", "VISIONOS"), attemptedClients)
        assertEquals("Multi Quality Video", details.title)
        val heights = com.hamp.vid.domain.MediaSelection.buildDownloadFormatOptions(
            details.nativePlaybackCandidates,
            com.hamp.vid.domain.DownloadFormat.MP4
        ).mapNotNull { it.height }
        assertTrue(heights.containsAll(listOf(1080, 720)))
    }

    @Test
    fun `extractPlayer DOWNLOAD_AUDIO skips single audio stream to find multiple bitrates`() = runBlocking {
        val attemptedClients = mutableListOf<String>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/youtubei/v1/player") -> {
                        val clientName = JSONObject(requestBody(req))
                            .getJSONObject("context")
                            .getJSONObject("client")
                            .getString("clientName")
                        attemptedClients.add(clientName)
                        if (clientName == "ANDROID_VR") {
                            val singleAudio = JSONObject().apply {
                                put("playabilityStatus", JSONObject().put("status", "OK"))
                                put("videoDetails", JSONObject().apply {
                                    put("title", "Single Audio")
                                    put("author", "Channel")
                                    put("channelId", "UC1")
                                    put("lengthSeconds", "120")
                                    put("isLiveContent", false)
                                })
                                put("streamingData", JSONObject().apply {
                                    put("expiresInSeconds", "21540")
                                    put("adaptiveFormats", JSONArray().put(JSONObject().apply {
                                        put("itag", 140)
                                        put("url", "https://rr1---sn.googlevideo.com/videoplayback?expire=4102444800&itag=140")
                                        put("mimeType", """audio/mp4; codecs="mp4a.40.2"""")
                                        put("bitrate", 128_000)
                                    }))
                                })
                            }
                            okResponse(req, singleAudio.toString())
                        } else {
                            val multiAudio = JSONObject().apply {
                                put("playabilityStatus", JSONObject().put("status", "OK"))
                                put("videoDetails", JSONObject().apply {
                                    put("title", "Multi Audio")
                                    put("author", "Channel")
                                    put("channelId", "UC1")
                                    put("lengthSeconds", "120")
                                    put("isLiveContent", false)
                                })
                                put("streamingData", JSONObject().apply {
                                    put("expiresInSeconds", "21540")
                                    put("adaptiveFormats", JSONArray()
                                        .put(JSONObject().apply {
                                            put("itag", 140)
                                            put("url", "https://rr2---sn.googlevideo.com/videoplayback?expire=4102444800&itag=140")
                                            put("mimeType", """audio/mp4; codecs="mp4a.40.2"""")
                                            put("bitrate", 128_000)
                                        })
                                        .put(JSONObject().apply {
                                            put("itag", 251)
                                            put("url", "https://rr2---sn.googlevideo.com/videoplayback?expire=4102444800&itag=251")
                                            put("mimeType", """audio/webm; codecs="opus"""")
                                            put("bitrate", 160_000)
                                        })
                                    )
                                })
                            }
                            okResponse(req, multiAudio.toString())
                        }
                    }
                    else -> okResponse(req, "{}", code = 404)
                }
            })
            .build()

        val details = PlayerExtractor.extractPlayer(
            client = InnerTubeClient(mockHttp),
            videoId = "dQw4w9WgXcQ",
            purpose = ResolutionPurpose.DOWNLOAD_AUDIO,
            poTokenProvider = null
        )

        assertEquals(listOf("ANDROID_VR", "VISIONOS"), attemptedClients)
        assertEquals("Multi Audio", details.title)
        val audioOpts = com.hamp.vid.domain.MediaSelection.buildDownloadFormatOptions(
            details.nativePlaybackCandidates,
            com.hamp.vid.domain.DownloadFormat.AUDIO
        )
        assertEquals(2, audioOpts.size)
    }

    private fun requestBody(req: Request): String {
        val buffer = Buffer()
        req.body?.writeTo(buffer)
        return buffer.readUtf8()
    }

    private fun okResponse(
        req: Request,
        body: String,
        contentType: String = "application/json",
        code: Int = 200
    ): Response = Response.Builder()
        .request(req)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(if (code == 200) "OK" else "Error")
        .body(body.toResponseBody(contentType.toMediaType()))
        .build()
}
