package com.hamp.vid.data.innertube

import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.MediaContainer
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.NetworkPlaybackProfile
import com.hamp.vid.domain.PlaybackSource
import com.hamp.vid.ui.player.PlayerTrackAndRecoveryController
import com.hamp.vid.ui.player.PlayerUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackReliabilityFixesTest {

    private fun response(req: Request, body: String, code: Int = 200, contentType: String = "application/json"): Response =
        Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(body.toResponseBody(contentType.toMediaType()))
            .build()

    @Test
    fun `onPlaybackFailed accumulates excluded client names on 403 and 410 and clears on full reset`() {
        var nowMs = 100_000L
        val retries = mutableListOf<Triple<Boolean, Boolean, Set<String>>>()
        val futureExpiry = nowMs + 3_600_000L
        val state = MutableStateFlow(
            PlayerUiState(
                videoId = "abc123def45",
                title = "Sample",
                channel = "Creator",
                thumbnail = "",
                offlineOnly = false,
                allCandidates = listOf(
                    PlaybackSource(
                        uri = "https://rr1.googlevideo.com/videoplayback?itag=18",
                        contentType = ContentType.PROGRESSIVE,
                        qualityLabel = "360p",
                        container = MediaContainer.MP4,
                        expiresAt = futureExpiry,
                        height = 360,
                        clientName = "ANDROID_VR"
                    )
                ),
                candidateIndex = 0
            )
        )
        val controller = PlayerTrackAndRecoveryController(
            initialNetworkProfile = NetworkPlaybackProfile(
                initialMaxVideoHeight = 1080,
                maxAudioBitrateBps = 192_000L,
                estimatedBitrateBps = 3_000_000L,
                isMetered = false,
                isConstrained = false,
                transportLabel = "wifi"
            ),
            playbackPreferences = InMemoryPlaybackPreferences(),
            clockMs = { nowMs },
            uiState = state,
            activeLocalUriProvider = { null },
            isOfflineOnlyProvider = { false },
            latestPlaybackPosMsProvider = { 25_000L },
            onRetryDetails = { force, preserveQuality, excluded ->
                retries.add(Triple(force, preserveQuality, excluded))
            }
        )

        assertTrue(controller.onPlaybackFailed("HTTP 403 Forbidden"))
        assertEquals(listOf(Triple(true, true, setOf("ANDROID_VR"))), retries)

        // Advance past expiry cooldown and fail on a second client
        nowMs += 31_000L
        state.value = state.value.copy(
            allCandidates = listOf(
                state.value.allCandidates.first().copy(clientName = "IOS")
            )
        )
        assertTrue(controller.onPlaybackFailed("HTTP 410 Gone"))
        assertEquals(Triple(true, true, setOf("ANDROID_VR", "IOS")), retries.last())

        // Resetting session clears excluded clients so a later error reports only the new client
        controller.resetSessionState(resetExpiryCooldown = true)
        nowMs += 31_000L
        state.value = state.value.copy(
            allCandidates = listOf(
                state.value.allCandidates.first().copy(clientName = "WEB_SAFARI")
            )
        )
        assertTrue(controller.onPlaybackFailed("HTTP 403 Forbidden"))
        assertEquals(Triple(true, true, setOf("WEB_SAFARI")), retries.last())

        // Non-expiry error with no alternate candidate triggers refresh with empty exclusions
        controller.resetSessionState(resetExpiryCooldown = true)
        nowMs += 31_000L
        assertTrue(controller.onPlaybackFailed("Codec initialization failed"))
        assertEquals(Triple(true, false, emptySet<String>()), retries.last())

        // Rapid cross-client 403 failover within the 30s cooldown advances up to MAX_CROSS_CLIENT_RETRIES (4)
        controller.resetSessionState(resetExpiryCooldown = true)
        retries.clear()
        val rapidClients = listOf("ANDROID_VR", "VISIONOS", "MWEB", "TVHTML5", "IOS")
        for (idx in 0 until 4) {
            nowMs += 2_000L // well inside 30_000L cooldown
            state.value = state.value.copy(
                allCandidates = listOf(state.value.allCandidates.first().copy(clientName = rapidClients[idx]))
            )
            assertTrue("Expected rapid failover on ${rapidClients[idx]}", controller.onPlaybackFailed("HTTP 403 Forbidden"))
        }
        assertEquals(4, retries.size)
        assertEquals(setOf("ANDROID_VR", "VISIONOS", "MWEB", "TVHTML5"), retries.last().third)

        // 5th rapid 403 inside 30s respects the cooldown cap and does not retry yet
        nowMs += 2_000L
        state.value = state.value.copy(
            allCandidates = listOf(state.value.allCandidates.first().copy(clientName = rapidClients[4]))
        )
        assertFalse(controller.onPlaybackFailed("HTTP 403 Forbidden"))
        assertEquals(4, retries.size)
    }

    @Test
    fun `buildDashAdaptiveSource preserves originating clientName`() {
        val futureExpiry = System.currentTimeMillis() + 3_600_000L
        val dash = MediaSelection.buildDashAdaptiveSource(
            sources = listOf(
                PlaybackSource(
                    uri = "https://rr1.googlevideo.com/videoplayback?itag=137",
                    contentType = ContentType.ADAPTIVE_VIDEO,
                    qualityLabel = "1080p",
                    formatId = "137",
                    mimeType = "video/mp4",
                    codecs = listOf("avc1.640028"),
                    container = MediaContainer.MP4,
                    expiresAt = futureExpiry,
                    bitrate = 2_000_000L,
                    width = 1920,
                    height = 1080,
                    initRange = "0-740",
                    indexRange = "741-1200",
                    clientName = "WEB_EMBEDDED_PLAYER"
                ),
                PlaybackSource(
                    uri = "https://rr1.googlevideo.com/videoplayback?itag=136",
                    contentType = ContentType.ADAPTIVE_VIDEO,
                    qualityLabel = "720p",
                    formatId = "136",
                    mimeType = "video/mp4",
                    codecs = listOf("avc1.4d401f"),
                    container = MediaContainer.MP4,
                    expiresAt = futureExpiry,
                    bitrate = 1_000_000L,
                    width = 1280,
                    height = 720,
                    initRange = "0-740",
                    indexRange = "741-1200",
                    clientName = "WEB_EMBEDDED_PLAYER"
                ),
                PlaybackSource(
                    uri = "https://rr1.googlevideo.com/videoplayback?itag=140",
                    contentType = ContentType.AUDIO,
                    qualityLabel = "Audio",
                    formatId = "140",
                    mimeType = "audio/mp4",
                    codecs = listOf("mp4a.40.2"),
                    container = MediaContainer.MP4,
                    expiresAt = futureExpiry,
                    bitrate = 128_000L,
                    initRange = "0-630",
                    indexRange = "631-980",
                    clientName = "WEB_EMBEDDED_PLAYER"
                )
            ),
            durationSeconds = 120
        )
        assertEquals("WEB_EMBEDDED_PLAYER", dash?.clientName)
    }

    @Test
    fun `CipherDecipherer drops unciphered n-param URL when player js fails to load`() = runBlocking {
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                response(chain.request(), "Not Found", code = 404, contentType = "text/plain")
            })
            .build()

        val futureEpochSec = (System.currentTimeMillis() / 1000L) + 3600L
        val streamingData = JSONObject().put(
            "formats",
            JSONArray()
                .put(
                    JSONObject()
                        .put("itag", 18)
                        .put("url", "https://rr1.googlevideo.com/videoplayback?expire=$futureEpochSec&n=throttled123&itag=18")
                        .put("mimeType", "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"")
                        .put("height", 360)
                )
                .put(
                    JSONObject()
                        .put("itag", 22)
                        .put("url", "https://rr1.googlevideo.com/videoplayback?expire=$futureEpochSec&itag=22")
                        .put("mimeType", "video/mp4; codecs=\"avc1.64001F, mp4a.40.2\"")
                        .put("height", 720)
                )
        )

        val candidates = CipherDecipherer.extractPlaybackCandidates(
            httpClient = mockHttp,
            streamingData = streamingData,
            playerResponse = JSONObject(),
            playerIdHint = "deadbeef_missing_player_id"
        )

        assertFalse(
            "Expected unsolved n-param URL to be dropped when player.js fails to load",
            candidates.any { it.uri.contains("n=throttled123") }
        )
        assertTrue(
            "Expected clean URL without n-param to be preserved",
            candidates.any { it.formatId == "22" }
        )
    }

    @Test
    fun `postWithVisitorCascade refreshes WEB_FAMILY visitorData immediately on LOGIN_REQUIRED`() = runBlocking {
        val swCalls = AtomicInteger(0)
        val seenPlayerVisitors = mutableListOf<Pair<String, String?>>()

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url.contains("sw.js_data") -> {
                        val callNum = swCalls.incrementAndGet()
                        val vis = if (callNum == 1) {
                            "CgtInitialVisitor123456789"
                        } else {
                            "CgtRefreshedVisitor987654321"
                        }
                        response(
                            req,
                            """{"INNERTUBE_API_KEY":"AIzaSyDummyKeyForUnitTest00001","visitorData":"$vis"}"""
                        )
                    }
                    url.contains("/youtubei/v1/player") -> {
                        val visitorHeader = req.header("X-Goog-Visitor-Id")
                        val clientIdx = seenPlayerVisitors.size
                        seenPlayerVisitors.add("attempt_$clientIdx" to visitorHeader)
                        if (clientIdx == 0) {
                            response(
                                req,
                                JSONObject()
                                    .put(
                                        "responseContext",
                                        JSONObject().put("visitorData", "CgtFlaggedVisitor123456789")
                                    )
                                    .put(
                                        "playabilityStatus",
                                        JSONObject()
                                            .put("status", "LOGIN_REQUIRED")
                                            .put("reason", "Sign in to confirm you're not a bot")
                                    )
                                    .toString()
                            )
                        } else {
                            response(
                                req,
                                JSONObject()
                                    .put("playabilityStatus", JSONObject().put("status", "OK"))
                                    .toString()
                            )
                        }
                    }
                    else -> response(req, "{}", code = 404)
                }
            })
            .build()

        var invalidatedCallbackCount = 0
        val client = InnerTubeClient(httpClient = mockHttp)
        val result = client.postWithVisitorCascade(
            endpoint = "player",
            bodyBuilder = { _, _ -> JSONObject().put("videoId", "abc123def45") },
            clientOrder = listOf(InnerTubeConstants.WEB_SAFARI, InnerTubeConstants.MWEB),
            region = "US",
            awaitVisitorBootstrap = true,
            onWebSessionInvalidated = { invalidatedCallbackCount++ },
            validator = { data, _, _ ->
                data.optJSONObject("playabilityStatus")?.optString("status") == "OK"
            }
        )

        assertEquals(InnerTubeConstants.MWEB.diagnosticName, result.successfulClient.diagnosticName)
        assertEquals(2, seenPlayerVisitors.size)
        assertEquals("CgtInitialVisitor123456789", seenPlayerVisitors[0].second)
        assertEquals("CgtRefreshedVisitor987654321", seenPlayerVisitors[1].second)
        assertEquals(1, invalidatedCallbackCount)
        assertTrue("Expected sw.js_data refresh after LOGIN_REQUIRED", swCalls.get() >= 2)
    }

    @Test
    fun `InnerTubeClient does not poison cached visitorData from LOGIN_REQUIRED response`() = runBlocking {
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url.contains("sw.js_data") -> response(
                        req,
                        """{"INNERTUBE_API_KEY":"AIzaSyDummyKeyForUnitTest00001","visitorData":"CgtCleanVisitor1234567890"}"""
                    )
                    url.contains("/youtubei/v1/player") -> response(
                        req,
                        JSONObject()
                            .put(
                                "responseContext",
                                JSONObject().put("visitorData", "CgtPoisonedVisitor999999")
                            )
                            .put(
                                "playabilityStatus",
                                JSONObject()
                                    .put("status", "LOGIN_REQUIRED")
                                    .put("reason", "Sign in to confirm you're not a bot")
                            )
                            .toString()
                    )
                    else -> response(req, "{}", code = 404)
                }
            })
            .build()

        val client = InnerTubeClient(httpClient = mockHttp)
        client.post(
            endpoint = "player",
            body = JSONObject().put("videoId", "abc123def45"),
            clientConfig = InnerTubeConstants.WEB,
            region = "US",
            awaitVisitorBootstrap = true
        )

        assertEquals("CgtCleanVisitor1234567890", client.currentWebVisitorData())
    }

    @Test
    fun `CipherDecipherer drops signatureCipher format and PlayerExtractor emits PLAYER_JS diagnostic`() = runBlocking {
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                val futureEpochSec = (System.currentTimeMillis() / 1000L) + 3600L
                when {
                    url.contains("sw.js_data") -> response(
                        req,
                        """{"INNERTUBE_API_KEY":"AIzaSyDummyKeyForUnitTest00001","visitorData":"CgtTestVisitor1234567890"}"""
                    )
                    url.contains("/youtubei/v1/player") -> response(
                        req,
                        JSONObject()
                            .put("playabilityStatus", JSONObject().put("status", "OK"))
                            .put(
                                "streamingData",
                                JSONObject().put(
                                    "formats",
                                    JSONArray().put(
                                        JSONObject()
                                            .put("itag", 18)
                                            .put(
                                                "signatureCipher",
                                                "s=abcd&sp=sig&url=https%3A%2F%2Frr1.googlevideo.com%2Fvideoplayback%3Fexpire%3D$futureEpochSec%26n%3Dabc"
                                            )
                                            .put("mimeType", "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"")
                                            .put("height", 360)
                                    )
                                )
                            )
                            .toString()
                    )
                    else -> response(req, "Not Found", code = 404, contentType = "text/plain")
                }
            })
            .build()

        val client = InnerTubeClient(httpClient = mockHttp)
        val failure = runCatching {
            PlayerExtractor.extractPlayer(
                client = client,
                videoId = "abc123def45",
                region = "US"
            )
        }.exceptionOrNull() as? InnerTubeCascadeException

        assertTrue("Expected InnerTubeCascadeException when player.js fails", failure != null)
        assertTrue(
            "Expected PLAYER_JS diagnostic in cascade exception, got: ${failure?.message}",
            failure!!.attempts.any { it.client == "PLAYER_JS" }
        )
    }
}
