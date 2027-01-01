package com.hamp.vid.data.innertube

import com.hamp.vid.data.account.YouTubeAccountApi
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Batch2PoTokenAndSyncTest {

    @Test
    fun `HybridPoTokenProvider prefers primary and falls back cleanly when primary fails`() = runBlocking {
        val primaryCalls = AtomicInteger(0)
        val fallbackCalls = AtomicInteger(0)
        val primaryInvalidations = AtomicInteger(0)
        val fallbackInvalidations = AtomicInteger(0)
        val primaryHints = mutableListOf<String?>()
        val fallbackHints = mutableListOf<String?>()

        var primaryResult: PoTokenBundle? = PoTokenBundle("p_wv", "s_wv", "vis1", "botguard-webview")
        var primaryError: String? = null
        var fallbackResult: PoTokenBundle? = PoTokenBundle("p_rh", "s_rh", "vis1", "botguard-rhino")
        var fallbackError: String? = null

        val primary = object : PoTokenProvider {
            override suspend fun getTokens(
                visitorData: String?,
                videoId: String?,
                apiKey: String?,
                region: String
            ): PoTokenBundle? {
                primaryCalls.incrementAndGet()
                return primaryResult
            }
            override fun lastErrorMessage(): String? = primaryError
            override fun invalidateSession() { primaryInvalidations.incrementAndGet() }
            override fun updatePlayerIdHint(playerId: String?) { primaryHints.add(playerId) }
        }
        val fallback = object : PoTokenProvider {
            override suspend fun getTokens(
                visitorData: String?,
                videoId: String?,
                apiKey: String?,
                region: String
            ): PoTokenBundle? {
                fallbackCalls.incrementAndGet()
                return fallbackResult
            }
            override fun lastErrorMessage(): String? = fallbackError
            override fun invalidateSession() { fallbackInvalidations.incrementAndGet() }
            override fun updatePlayerIdHint(playerId: String?) { fallbackHints.add(playerId) }
        }

        val hybrid = HybridPoTokenProvider(primary, fallback)
        hybrid.updatePlayerIdHint("pid_abc")
        assertEquals(listOf("pid_abc"), primaryHints)
        assertEquals(listOf("pid_abc"), fallbackHints)

        val first = hybrid.getTokens("vis1", "vid1", "key", "US")
        assertEquals("botguard-webview", first?.source)
        assertEquals(1, primaryCalls.get())
        assertEquals(0, fallbackCalls.get())
        assertNull(hybrid.lastErrorMessage())

        primaryResult = null
        primaryError = "webview unavailable"
        val second = hybrid.getTokens("vis1", "vid1", "key", "US")
        assertEquals("botguard-rhino", second?.source)
        assertEquals(2, primaryCalls.get())
        assertEquals(1, fallbackCalls.get())
        assertNull(hybrid.lastErrorMessage())

        fallbackResult = null
        fallbackError = "rhino timeout"
        val third = hybrid.getTokens("vis1", "vid1", "key", "US")
        assertNull(third)
        val err = hybrid.lastErrorMessage().orEmpty()
        assertTrue(err.contains("webview: webview unavailable"))
        assertTrue(err.contains("rhino: rhino timeout"))

        hybrid.invalidateSession()
        assertEquals(1, primaryInvalidations.get())
        assertEquals(1, fallbackInvalidations.get())
        assertNull(hybrid.lastErrorMessage())
    }

    @Test
    fun `WebViewBotGuardPoTokenProvider host allowlist restricts origins strictly`() {
        assertTrue(WebViewBotGuardPoTokenProvider.isAllowedBotGuardHost("www.youtube.com"))
        assertTrue(WebViewBotGuardPoTokenProvider.isAllowedBotGuardHost("m.youtube.com"))
        assertTrue(WebViewBotGuardPoTokenProvider.isAllowedBotGuardHost("jnn-pa.googleapis.com"))
        assertTrue(WebViewBotGuardPoTokenProvider.isAllowedBotGuardHost("www.gstatic.com"))
        assertTrue(WebViewBotGuardPoTokenProvider.isAllowedBotGuardHost("www.google.com"))

        assertFalse(WebViewBotGuardPoTokenProvider.isAllowedBotGuardHost("evil.example.com"))
        assertFalse(WebViewBotGuardPoTokenProvider.isAllowedBotGuardHost("youtube.com.evil.com"))
        assertFalse(WebViewBotGuardPoTokenProvider.isAllowedBotGuardHost("notyoutube.com"))
        assertFalse(WebViewBotGuardPoTokenProvider.isAllowedBotGuardHost(""))
        assertFalse(WebViewBotGuardPoTokenProvider.isAllowedBotGuardHost(null))
    }

    @Test
    fun `WebViewBotGuardPoTokenProvider cooldown backs off after renderer crash`() {
        val now = 1_000_000L
        assertFalse(WebViewBotGuardPoTokenProvider.shouldSkipForCooldown(now, 0L, 0L))
        assertTrue(WebViewBotGuardPoTokenProvider.shouldSkipForCooldown(now, now - 5_000L, 0L))
        assertFalse(
            WebViewBotGuardPoTokenProvider.shouldSkipForCooldown(
                now,
                now - WebViewBotGuardPoTokenProvider.FAILURE_COOLDOWN_MS - 1L,
                0L
            )
        )
        assertTrue(
            WebViewBotGuardPoTokenProvider.shouldSkipForCooldown(
                now,
                0L,
                now + WebViewBotGuardPoTokenProvider.RENDERER_CRASH_COOLDOWN_MS
            )
        )
        assertFalse(
            WebViewBotGuardPoTokenProvider.shouldSkipForCooldown(
                now,
                0L,
                now - 1L
            )
        )
        assertTrue(WebViewBotGuardPoTokenProvider.shouldSkipForEnvironment("google/sdk_gphone64_arm64/ranchu"))
        assertTrue(WebViewBotGuardPoTokenProvider.shouldSkipForEnvironment("android emulator goldfish"))
        assertTrue(WebViewBotGuardPoTokenProvider.shouldSkipForEnvironment("generic_x86_64/sdk_phone"))
        assertFalse(WebViewBotGuardPoTokenProvider.shouldSkipForEnvironment("google/husky/pixel 8 pro march"))
        assertFalse(WebViewBotGuardPoTokenProvider.shouldSkipForEnvironment("samsung/sm-a546b/generic-camera-hal"))
        assertFalse(WebViewBotGuardPoTokenProvider.shouldSkipForEnvironment("intel arc laptop"))
    }

    @Test
    fun `PlayerExtractor distinguishes WEB_SAFARI and scopes LOGIN_REQUIRED retry to distinct web clients`() {
        val withoutSafari = PlayerExtractor.selectClientOrder(setOf("WEB_SAFARI"))
        assertFalse(withoutSafari.any { it.diagnosticName == "WEB_SAFARI" })
        assertTrue(withoutSafari.any { it.diagnosticName == "WEB" })

        val withoutWebFamily = PlayerExtractor.selectClientOrder(setOf("WEB"))
        assertFalse(withoutWebFamily.any { it.clientName == "WEB" })

        val retryClients = PlayerExtractor.selectLoginRetryClientOrder(emptySet())
        assertTrue(retryClients.all { it.isWebLike })
        assertEquals(retryClients.map { it.diagnosticName }.distinct(), retryClients.map { it.diagnosticName })
        assertTrue(retryClients.any { it.diagnosticName == "WEB" })
        assertTrue(retryClients.any { it.diagnosticName == "WEB_SAFARI" })
        assertFalse(retryClients.any { it.clientName == "ANDROID_VR" || it.clientName == "IOS" || it.clientName == "ANDROID" })
        assertTrue(retryClients.size < PlayerExtractor.defaultPlayerClientOrder.size)
    }

    @Test
    fun `BotGuardProtocol parses Waa Create and GenerateIT payloads`() {
        val createJson = JSONObject()
            .put("program", "prog_abc")
            .put("globalName", "bgGlobal")
            .put("interpreterUrl", "//www.gstatic.com/bg/interp.js")
            .toString()
        val parsedChallenge = BotGuardProtocol.parseWaaCreatePayload(createJson)
        assertNotNull(parsedChallenge)
        assertEquals("prog_abc", parsedChallenge?.program)
        assertEquals("bgGlobal", parsedChallenge?.globalName)
        assertEquals("https://www.gstatic.com/bg/interp.js", parsedChallenge?.interpreterUrl)

        val itArr = JSONArray()
            .put("int_tok_1")
            .put(3600)
            .put(JSONObject.NULL)
            .put("fallback_tok_1")
            .toString()
        val parsedIt = BotGuardProtocol.parseIntegrityTokenResponse(itArr)
        assertNotNull(parsedIt)
        assertEquals("int_tok_1", parsedIt?.integrityToken)
        assertEquals("fallback_tok_1", parsedIt?.fallbackToken)
        assertEquals(3_600_000L, parsedIt?.estimatedTtlMs)
    }

    @Test
    fun `BotGuardProtocol resolves waaApiKey lazily only on Waa Create fallback`() = runBlocking {
        val keyLookups = AtomicInteger(0)
        var attShouldSucceed = true
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/att/get") && attShouldSucceed -> okResponse(
                        req,
                        JSONObject().put(
                            "bgChallenge",
                            JSONObject()
                                .put("program", "prog_att")
                                .put("globalName", "bgAtt")
                                .put("interpreterUrl", "//www.gstatic.com/bg/att.js")
                        ).toString()
                    )
                    path.endsWith("/att/get") -> okResponse(req, "{}", code = 404)
                    path.endsWith("Waa/Create") -> {
                        assertEquals("waa_lazy_key", req.header("X-Goog-Api-Key"))
                        okResponse(
                            req,
                            JSONObject()
                                .put("program", "prog_waa")
                                .put("globalName", "bgWaa")
                                .put("interpreterUrl", "//www.gstatic.com/bg/waa.js")
                                .toString()
                        )
                    }
                    else -> okResponse(req, "{}", code = 404)
                }
            })
            .build()

        val attChallenge = BotGuardProtocol.fetchChallenge(
            httpClient = mockHttp,
            visitorData = "vis1",
            apiKey = "api1",
            waaApiKeyProvider = {
                keyLookups.incrementAndGet()
                "waa_lazy_key"
            },
            region = "US",
            language = "en"
        )
        assertEquals("prog_att", attChallenge.program)
        assertEquals(0, keyLookups.get())

        attShouldSucceed = false
        val waaChallenge = BotGuardProtocol.fetchChallenge(
            httpClient = mockHttp,
            visitorData = "vis1",
            apiKey = "api1",
            waaApiKeyProvider = {
                keyLookups.incrementAndGet()
                "waa_lazy_key"
            },
            region = "US",
            language = "en"
        )
        assertEquals("prog_waa", waaChallenge.program)
        assertEquals(1, keyLookups.get())
    }

    @Test
    fun `YouTubeAccountApi updatePlaylist, fetchLikedVideos, and rateVideo send expected requests`() = runBlocking {
        val seenRequests = mutableListOf<Pair<Request, String>>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val body = requestBody(req)
                seenRequests.add(req to body)
                when {
                    req.method == "PUT" && req.url.encodedPath == "/youtube/v3/playlists" -> {
                        okResponse(
                            req,
                            JSONObject()
                                .put("id", "PL123")
                                .put("snippet", JSONObject().put("title", "Renamed Mix"))
                                .put("status", JSONObject().put("privacyStatus", "unlisted"))
                                .toString()
                        )
                    }
                    req.method == "GET" && req.url.encodedPath == "/youtube/v3/playlistItems" -> {
                        assertEquals("LL", req.url.queryParameter("playlistId"))
                        okResponse(
                            req,
                            JSONObject().put(
                                "items",
                                JSONArray().put(
                                    JSONObject()
                                        .put("id", "LI1")
                                        .put(
                                            "snippet",
                                            JSONObject()
                                                .put("title", "Liked Track")
                                                .put("videoOwnerChannelTitle", "Artist")
                                                .put("position", 0)
                                        )
                                        .put("contentDetails", JSONObject().put("videoId", "dQw4w9WgXcQ"))
                                )
                            ).toString()
                        )
                    }
                    req.method == "POST" && req.url.encodedPath == "/youtube/v3/videos/rate" -> {
                        assertEquals("dQw4w9WgXcQ", req.url.queryParameter("id"))
                        assertEquals("like", req.url.queryParameter("rating"))
                        okResponse(req, "", code = 204)
                    }
                    else -> okResponse(req, "{}", code = 404)
                }
            })
            .build()

        val api = YouTubeAccountApi(mockHttp)
        val updated = api.updatePlaylist("tok-1", "PL123", "Renamed Mix", isPrivate = false)
        assertEquals("PL123", updated.playlistId)
        assertEquals("Renamed Mix", updated.title)
        assertFalse(updated.isPrivate)

        val liked = api.fetchLikedVideos("tok-1")
        assertEquals(1, liked.size)
        assertEquals("dQw4w9WgXcQ", liked.first().videoId)

        api.rateVideo("tok-1", "dQw4w9WgXcQ", "like")
        assertEquals(3, seenRequests.size)
        val putBody = JSONObject(seenRequests[0].second)
        assertEquals("PL123", putBody.getString("id"))
        assertEquals("unlisted", putBody.getJSONObject("status").getString("privacyStatus"))
    }

    private fun requestBody(req: Request): String {
        val body = req.body ?: return ""
        val buffer = Buffer()
        body.writeTo(buffer)
        return buffer.readUtf8()
    }

    private fun okResponse(req: Request, body: String, code: Int = 200): Response =
        Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
}
