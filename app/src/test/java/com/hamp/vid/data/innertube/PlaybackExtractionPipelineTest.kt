package com.hamp.vid.data.innertube

import android.content.Context
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.GoogleAuthManager
import com.hamp.vid.data.account.YouTubeAccountApi
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.ResolutionPurpose
import com.hamp.vid.ui.player.PlayerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackExtractionPipelineTest {

    @Test
    fun `modern lookup table and KA_Cd cipher solve cleanly in Rhino ES6`() {
        val sampleBaseJs = """
            var _yt_player={};
            (function(g){
              var window=this;
              var dz={
                r1:/\{a\}/g,
                mix:function(a){return a.split("").reverse().join("");}
              };
              var ta;aa='{unshift{join{split{reverse{splice{undefined{set{n{signatureCipher{extra'.split('{');
              var btb=-1157912871;
              var Dd=function(a,b,c){
                if(typeof btb===aa[6])return c;
                if((a&8)==a){return b+':'+dz.mix(c);}
                return c;
              };
              var Cd=function(a,b,c){
                if(typeof btb===aa[6])return c;
                if((a&2)==a){return b+':'+c.split("").reverse().join("");}
                return c;
              };
              var Iw=function(a,b,c){return c;};
              var KA=function(a,b,c){
                a.set("alr","yes");
                c&&(c=Dd(8,7473,Iw(43,4635,c)),a[aa[7]](b,Iw(51,612,c)));
                return a;
              };
              var ry=function(c,d){
                var f=8153;
                var h=Cd(2,f^7606,c);
                d[aa[f^8158]](aa[f^8145],h);
              };
            })(_yt_player);
        """.trimIndent()

        // Note: In aa above: idx 7 == "set", idx 8 == "n".
        // 8153 xor 8158 = 7 -> "set"; 8153 xor 8145 = 8 -> "n"; 8153 xor 7606 = 623.
        val (sigOut, nOut) = CipherDecipherer.decipherForTest(sampleBaseJs, s = "abc123", n = "xyz789")
        assertEquals("7473:321cba", sigOut)
        assertEquals("623:987zyx", nOut)
    }

    @Test
    fun `classic sig ops and direct n challenge still resolve`() {
        val classicJs = """
            var Hx={
              rA:function(a){a.reverse()},
              sP:function(a,b){a.splice(0,b)},
              wA:function(a,b){var c=a[0];a[0]=a[b%a.length];a[b%a.length]=c}
            };
            var mySig=function(a){a=a.split("");Hx.wA(a,2);Hx.rA(a);Hx.sP(a,1);return a.join("")};
            var myN=function(a){
              try{var b=a.split("");b.reverse();return b.join("")}catch(e){return "enhanced_except_x_"+a}
            };
            function caller(x){var c;c=myN(c);return x.get("n")&&(b=myN(b));}
        """.trimIndent()

        val (sigOut, nOut) = CipherDecipherer.decipherForTest(classicJs, s = "abcdef", n = "12345")
        assertEquals("edabc", sigOut)
        assertEquals("54321", nOut)
    }

    @Test
    fun `live Rhino BotGuard, InnerTube bootstrap, and MWEB_ANDROID_VR stream byte range succeed`() = runBlocking {
        assumeTrue(
            "Live YouTube network test disabled by default; run with -Dhampvid.liveTests=true",
            System.getProperty("hampvid.liveTests") == "true"
        )
        val context = ApplicationProvider.getApplicationContext<Context>()
        val client = InnerTubeClient()
        val poProvider = AndroidBotGuardPoTokenProvider(context, client.httpClient)

        val bootstrap = client.ensureBootstrap("US")
        println("Bootstrap: apiKey=${bootstrap.apiKey?.take(10)} visitor=${bootstrap.visitorData?.take(12)} playerId=${bootstrap.playerId} sts=${bootstrap.sts}")
        assertNotNull("Bootstrap API key should be extracted", bootstrap.apiKey)
        assertNotNull("Bootstrap visitorData should be extracted", bootstrap.visitorData)
        assertNotNull("Bootstrap playerId should be extracted from iframe_api or watch", bootstrap.playerId)

        val poBundle = poProvider.getTokens(
            visitorData = bootstrap.visitorData,
            videoId = "dQw4w9WgXcQ",
            apiKey = bootstrap.apiKey,
            region = "US"
        )
        println("PO Bundle: source=${poBundle?.source} playerPot=${poBundle?.playerPoToken?.take(16)} err=${poProvider.lastErrorMessage()}")
        assertNotNull("Rhino BotGuard should yield integrity or fallback PO token (${poProvider.lastErrorMessage()})", poBundle)

        val details = PlayerExtractor.extractPlayer(
            client = client,
            videoId = "dQw4w9WgXcQ",
            purpose = ResolutionPurpose.PLAYBACK,
            poTokenProvider = poProvider
        )
        val hasVideoOrHls = details.nativePlaybackCandidates.any {
            it.contentType == ContentType.PROGRESSIVE ||
                it.contentType == ContentType.HLS ||
                it.contentType == ContentType.ADAPTIVE_VIDEO
        }
        assertTrue("Expected playable progressive, HLS, or adaptive streams", hasVideoOrHls)

        val selected = com.hamp.vid.domain.MediaSelection.selectPlaybackCandidates(details.nativePlaybackCandidates)
        assertTrue("Expected MediaSelection to yield playable candidates", selected.isNotEmpty())

        val probeCandidate = selected.first()
        val rangeReq = Request.Builder()
            .url(probeCandidate.uri)
            .apply {
                probeCandidate.headers.forEach { (k, v) -> header(k, v) }
                header("Range", "bytes=0-1023")
            }
            .build()

        client.httpClient.newCall(rangeReq).execute().use { resp ->
            assertTrue("Expected HTTP 200 or 206 from googlevideo, got ${resp.code}", resp.code == 200 || resp.code == 206)
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            assertTrue("Expected non-empty media chunk from googlevideo", bytes.size >= 512)
        }

        val pairedAudioUri = probeCandidate.audioUri
        if (!pairedAudioUri.isNullOrBlank()) {
            val audioReq = Request.Builder()
                .url(pairedAudioUri)
                .apply {
                    probeCandidate.audioHeaders.forEach { (k, v) -> header(k, v) }
                    header("Range", "bytes=0-1023")
                }
                .build()
            client.httpClient.newCall(audioReq).execute().use { resp ->
                assertTrue("Expected paired audio HTTP 200/206, got ${resp.code}", resp.code == 200 || resp.code == 206)
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                assertTrue("Expected non-empty paired audio chunk", bytes.size >= 512)
            }
        }
    }

    @Test
    fun `live MWEB client deciphers real base_js sig and n parameters to HTTP 206`() = runBlocking {
        assumeTrue(
            "Live YouTube network test disabled by default; run with -Dhampvid.liveTests=true",
            System.getProperty("hampvid.liveTests") == "true"
        )
        val context = ApplicationProvider.getApplicationContext<Context>()
        val client = InnerTubeClient()
        val poProvider = AndroidBotGuardPoTokenProvider(context, client.httpClient)
        val bootstrap = client.ensureBootstrap("US")
        val sts = bootstrap.sts ?: CipherDecipherer.getSignatureTimestamp(client.httpClient, bootstrap.playerId)
        assertNotNull("STS must be resolved for MWEB player request", sts)

        val poBundle = poProvider.getTokens(bootstrap.visitorData, "dQw4w9WgXcQ", bootstrap.apiKey, "US")
        val body = org.json.JSONObject().apply {
            put("videoId", "dQw4w9WgXcQ")
            put("cpn", InnerTubeConstants.generateCpn())
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            put(
                "playbackContext",
                org.json.JSONObject().put(
                    "contentPlaybackContext",
                    org.json.JSONObject()
                        .put("html5Preference", "HTML5_PREF_WANTS")
                        .put("signatureTimestamp", sts)
                )
            )
            poBundle?.playerPoToken?.let { pot ->
                put("serviceIntegrityDimensions", org.json.JSONObject().put("poToken", pot))
            }
        }
        val res = client.post("player", body, InnerTubeConstants.MWEB, region = "US", awaitVisitorBootstrap = true)
        val status = res.optJSONObject("playabilityStatus")?.optString("status")
        assertEquals("OK", status)

        val streaming = res.optJSONObject("streamingData")
        val rawFormats = streaming?.optJSONArray("formats")?.length() ?: 0
        val rawAdaptive = streaming?.optJSONArray("adaptiveFormats")?.length() ?: 0
        val candidates = CipherDecipherer.extractPlaybackCandidates(
            httpClient = client.httpClient,
            streamingData = streaming,
            playerResponse = res,
            playerIdHint = bootstrap.playerId,
            poToken = poBundle?.streamingPoToken ?: poBundle?.playerPoToken
        )
        assertTrue(
            "Expected MWEB ciphered streams to resolve (>0 candidates, pid=${bootstrap.playerId}, rawFormats=$rawFormats, rawAdaptive=$rawAdaptive)",
            candidates.isNotEmpty()
        )

        val candidate = candidates.firstOrNull { it.contentType == ContentType.PROGRESSIVE }
            ?: candidates.first()
        val req = Request.Builder()
            .url(candidate.uri)
            .header("User-Agent", InnerTubeConstants.MWEB.userAgent)
            .header("Origin", InnerTubeConstants.MWEB.originUrl!!)
            .header("Referer", InnerTubeConstants.MWEB.refererUrl!!)
            .header("Range", "bytes=0-1023")
            .build()
        client.httpClient.newCall(req).execute().use { resp ->
            assertTrue("Expected MWEB deciphered googlevideo URL to return 200/206, got ${resp.code}", resp.code == 200 || resp.code == 206)
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            assertTrue("Expected >= 512 bytes from MWEB deciphered stream", bytes.size >= 512)
        }
    }

    @Test
    fun `dual-XOR Od_KC modern n cipher resolves cleanly in Rhino ES6`() {
        val sampleDualXorJs = """
            var _yt_player={};
            (function(g){
              var window=this;
              var ba='undefined{split{reverse{join{signatureCipher{set{n{extra'.split('{');
              var btb=-1157912871;
              var KC=function(a,b,c){
                if(typeof btb===ba[0])return c;
                if((a&32)==a){return b+':'+c[ba[1]]("")[ba[2]]()[ba[3]]("");}
                return c;
              };
              var Od=function(a,b,c,d){
                var e=b^a;
                if((a-7&5)==1){
                  var f=KC(e^8776,e^12185,c);
                  d[ba[e^8813]](ba[e^8814],f);
                }
              };
            })(_yt_player);
        """.trimIndent()

        // ba[5] == "set", ba[6] == "n"
        // e = 5 ^ 8813 = 8808; 8808 ^ 8814 = 6 ("n"); 8808 ^ 8776 = 32; 8808 ^ 12185 = 3569
        val (_, nOut) = CipherDecipherer.decipherForTest(sampleDualXorJs, s = null, n = "abc789")
        assertEquals("3569:987cba", nOut)
    }

    private fun mockOkHttpResponse(request: Request, code: Int, body: String, contentType: String = "application/json"): Response {
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(body.toResponseBody(contentType.toMediaType()))
            .build()
    }

    private fun requestBodyString(request: Request): String {
        val buffer = Buffer()
        request.body?.writeTo(buffer)
        return buffer.readUtf8()
    }

    @Test
    fun `extractPlayer resolves ANDROID_VR without blocking on iframe_api or guide warmup`() = runBlocking {
        val swCount = AtomicInteger(0)
        val iframeCount = AtomicInteger(0)
        val guideCount = AtomicInteger(0)
        val playerCount = AtomicInteger(0)

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/sw.js_data") -> {
                        swCount.incrementAndGet()
                        mockOkHttpResponse(
                            req,
                            200,
                            """{"INNERTUBE_API_KEY":"AIzaSyFastVrMockKey1234567890123","visitorData":"CgtFastVrVisitor12345"}""",
                            "text/plain"
                        )
                    }
                    path.endsWith("/iframe_api") -> {
                        iframeCount.incrementAndGet()
                        mockOkHttpResponse(req, 500, "should not be called", "text/plain")
                    }
                    path.endsWith("/youtubei/v1/guide") -> {
                        guideCount.incrementAndGet()
                        mockOkHttpResponse(req, 500, "should not be called")
                    }
                    path.endsWith("/youtubei/v1/player") -> {
                        playerCount.incrementAndGet()
                        val bodyJson = JSONObject(requestBodyString(req))
                        val clientName = bodyJson.getJSONObject("context").getJSONObject("client").getString("clientName")
                        assertEquals("ANDROID_VR", clientName)
                        val respJson = JSONObject().apply {
                            put("playabilityStatus", JSONObject().put("status", "OK"))
                            put("videoDetails", JSONObject().apply {
                                put("title", "Fast VR Video")
                                put("author", "VR Channel")
                                put("channelId", "UCVR123")
                                put("lengthSeconds", "65")
                                put("isLiveContent", false)
                            })
                            put("streamingData", JSONObject().apply {
                                put("expiresInSeconds", "21540")
                                put("formats", JSONArray().put(JSONObject().apply {
                                    put("itag", 22)
                                    put("url", "https://rr1---sn.googlevideo.com/videoplayback?expire=4102444800")
                                    put("mimeType", """video/mp4; codecs="avc1.64001F, mp4a.40.2"""")
                                    put("width", 1280)
                                    put("height", 720)
                                    put("qualityLabel", "720p")
                                }))
                            })
                        }
                        mockOkHttpResponse(req, 200, respJson.toString())
                    }
                    else -> mockOkHttpResponse(req, 404, "{}")
                }
            })
            .build()

        val client = InnerTubeClient(mockHttp)
        val first = PlayerExtractor.extractPlayer(client, "dQw4w9WgXcQ", ResolutionPurpose.PLAYBACK, null)
        assertEquals("Fast VR Video", first.title)
        assertEquals(1, first.nativePlaybackCandidates.size)
        assertEquals(1, swCount.get())
        assertEquals(0, iframeCount.get())
        assertEquals(0, guideCount.get())
        assertEquals(1, playerCount.get())

        val second = PlayerExtractor.extractPlayer(client, "dQw4w9WgXcQ", ResolutionPurpose.PLAYBACK, null)
        assertEquals("Fast VR Video", second.title)
        assertEquals(1, swCount.get())
        assertEquals(0, iframeCount.get())
        assertEquals(0, guideCount.get())
        assertEquals(2, playerCount.get())
    }

    @Test
    fun `getSignatureTimestamp deduplicates concurrent base_js fetches without full AST parse`() = runBlocking {
        val baseJsFetches = AtomicInteger(0)
        val pid = "pid_fast_sts_phase3"
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                if (req.url.encodedPath.contains("/s/player/$pid/")) {
                    baseJsFetches.incrementAndGet()
                    // Minimal script without decipher functions: fast sts regex succeeds without full AST parse failure.
                    mockOkHttpResponse(
                        req,
                        200,
                        """var cfg={signatureTimestamp:20199};var h={"X-Goog-Api-Key":"mock"};h["X-Goog-Api-Key"]="AIzaSyWaaFastTest1234567890123456";""",
                        "application/javascript"
                    )
                } else {
                    mockOkHttpResponse(req, 404, "{}")
                }
            })
            .build()

        val (sts, waaKey) = coroutineScope {
            val stsDeferred = async { CipherDecipherer.getSignatureTimestamp(mockHttp, pid) }
            val waaDeferred = async { CipherDecipherer.extractWaaApiKey(mockHttp, pid) }
            stsDeferred.await() to waaDeferred.await()
        }

        assertEquals(20199, sts)
        assertEquals("AIzaSyWaaFastTest1234567890123456", waaKey)
        assertEquals(1, baseJsFetches.get())

        val cachedSts = CipherDecipherer.getSignatureTimestamp(mockHttp, pid)
        assertEquals(20199, cachedSts)
        assertEquals(1, baseJsFetches.get())
    }

    @Test
    fun `extractPlayer web fallback resolves sts and poToken and skips duplicate WEB alias`() = runBlocking {
        val attemptedClients = mutableListOf<String>()
        val baseJsFetches = AtomicInteger(0)
        val pid = "pid_mweb_fallback_p3"

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/sw.js_data") -> mockOkHttpResponse(
                        req,
                        200,
                        """{"INNERTUBE_API_KEY":"AIzaSyWebFallbackKey123456789012","visitorData":"CgtWebFallbackVisitor12"}""",
                        "text/plain"
                    )
                    path.endsWith("/iframe_api") -> mockOkHttpResponse(
                        req,
                        200,
                        """var url="https:\/\/www.youtube.com\/s\/player\/$pid\/player_ias.vflset\/en_US\/base.js";""",
                        "application/javascript"
                    )
                    path.contains("/s/player/$pid/") -> {
                        baseJsFetches.incrementAndGet()
                        mockOkHttpResponse(
                            req,
                            200,
                            """var cfg={signatureTimestamp:20245};var padding="${"x".repeat(1200)}";""",
                            "application/javascript"
                        )
                    }
                    path.endsWith("/youtubei/v1/player") -> {
                        val bodyJson = JSONObject(requestBodyString(req))
                        val clientName = bodyJson.getJSONObject("context").getJSONObject("client").getString("clientName")
                        attemptedClients.add(clientName)
                        if (clientName == "MWEB") {
                            val sts = bodyJson.optJSONObject("playbackContext")
                                ?.optJSONObject("contentPlaybackContext")
                                ?.optInt("signatureTimestamp")
                            val pot = bodyJson.optJSONObject("serviceIntegrityDimensions")?.optString("poToken")
                            assertEquals(20245, sts)
                            assertEquals("mock_player_pot", pot)
                            val okJson = JSONObject().apply {
                                put("playabilityStatus", JSONObject().put("status", "OK"))
                                put("videoDetails", JSONObject().apply {
                                    put("title", "MWEB Fallback Video")
                                    put("author", "Web Channel")
                                    put("channelId", "UCWEB1")
                                    put("lengthSeconds", "120")
                                    put("isLiveContent", false)
                                })
                                put("streamingData", JSONObject().apply {
                                    put("expiresInSeconds", "21540")
                                    put("formats", JSONArray().put(JSONObject().apply {
                                        put("itag", 22)
                                        put("url", "https://rr2---sn.googlevideo.com/videoplayback?expire=4102444800")
                                        put("mimeType", """video/mp4; codecs="avc1.64001F, mp4a.40.2"""")
                                        put("width", 1280)
                                        put("height", 720)
                                        put("qualityLabel", "720p")
                                    }))
                                })
                            }
                            mockOkHttpResponse(req, 200, okJson.toString())
                        } else {
                            mockOkHttpResponse(
                                req,
                                200,
                                """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"Sign in required"}}"""
                            )
                        }
                    }
                    else -> mockOkHttpResponse(req, 404, "{}")
                }
            })
            .build()

        val fakePoProvider = object : PoTokenProvider {
            override suspend fun getTokens(
                visitorData: String?,
                videoId: String?,
                apiKey: String?,
                region: String
            ): PoTokenBundle = PoTokenBundle(
                playerPoToken = "mock_player_pot",
                streamingPoToken = "mock_stream_pot",
                visitorData = visitorData,
                source = "mock-botguard"
            )

            override fun lastErrorMessage(): String? = null
        }

        val details = PlayerExtractor.extractPlayer(
            client = InnerTubeClient(mockHttp),
            videoId = "dQw4w9WgXcQ",
            purpose = ResolutionPurpose.PLAYBACK,
            poTokenProvider = fakePoProvider
        )

        assertEquals("MWEB Fallback Video", details.title)
        assertEquals(listOf("ANDROID_VR", "TVHTML5", "WEB_EMBEDDED_PLAYER", "MWEB"), attemptedClients)
        assertEquals(1, baseJsFetches.get())
        assertTrue(details.nativePlaybackCandidates.first().uri.contains("pot=mock_stream_pot"))
    }

    @Test
    fun `PlayerViewModel loads details and WatchNext in parallel without serializing next behind player`() {
        val nextArrivedLatch = CountDownLatch(1)
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/sw.js_data") -> mockOkHttpResponse(
                        req,
                        200,
                        """{"INNERTUBE_API_KEY":"AIzaSyParallelTestKey123456789012","visitorData":"CgtParallelVisitor123"}""",
                        "text/plain"
                    )
                    path.endsWith("/youtubei/v1/next") -> {
                        nextArrivedLatch.countDown()
                        val relatedVideo = JSONObject().apply {
                            put("videoId", "relVid12345")
                            put("title", JSONObject().put("simpleText", "Related Parallel Hit"))
                            put("shortBylineText", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "Related Channel"))))
                            put("lengthText", JSONObject().put("simpleText", "2:10"))
                        }
                        val nextJson = JSONObject().apply {
                            put("contents", JSONObject().put("twoColumnWatchNextResults", JSONObject().apply {
                                put("secondaryResults", JSONObject().put("secondaryResults", JSONObject().put(
                                    "results",
                                    JSONArray().put(JSONObject().put("compactVideoRenderer", relatedVideo))
                                )))
                                put("results", JSONObject().put("results", JSONObject().put(
                                    "contents",
                                    JSONArray().put(JSONObject().put(
                                        "itemSectionRenderer",
                                        JSONObject()
                                            .put("targetId", "comments-section")
                                            .put("contents", JSONArray().put(JSONObject().put(
                                                "messageRenderer",
                                                JSONObject().put("text", JSONObject().put("simpleText", "Comments are turned off."))
                                            )))
                                    ))
                                )))
                            }))
                        }
                        mockOkHttpResponse(req, 200, nextJson.toString())
                    }
                    path.endsWith("/youtubei/v1/player") -> {
                        // Only completes if /next started in parallel instead of waiting for /player to finish.
                        val ranConcurrently = nextArrivedLatch.await(2, TimeUnit.SECONDS)
                        assertTrue("WatchNext must run concurrently with Player extraction", ranConcurrently)
                        val playerJson = JSONObject().apply {
                            put("playabilityStatus", JSONObject().put("status", "OK"))
                            put("videoDetails", JSONObject().apply {
                                put("title", "Parallel Player Title")
                                put("author", "Parallel Author")
                                put("channelId", "UCPAR123")
                                put("lengthSeconds", "90")
                                put("isLiveContent", false)
                            })
                            put("streamingData", JSONObject().apply {
                                put("expiresInSeconds", "21540")
                                put("formats", JSONArray().put(JSONObject().apply {
                                    put("itag", 18)
                                    put("url", "https://rr3---sn.googlevideo.com/videoplayback?expire=4102444800")
                                    put("mimeType", """video/mp4; codecs="avc1.42001E, mp4a.40.2"""")
                                    put("width", 640)
                                    put("height", 360)
                                    put("qualityLabel", "360p")
                                }))
                            })
                        }
                        mockOkHttpResponse(req, 200, playerJson.toString())
                    }
                    else -> mockOkHttpResponse(req, 404, "{}")
                }
            })
            .build()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val innerTube = InnerTubeClient(mockHttp)
            val ytRepo = YouTubeRepository(innerTube)
            val libRepo = LibraryRepository(db.hampVidDao())
            val dlRepo = DownloadRepository(context, ytRepo)
            val authMgr = GoogleAuthManager(context, YouTubeAccountApi(mockHttp))
            val syncRepo = YouTubeSyncRepository(authMgr, YouTubeAccountApi(mockHttp), libRepo)

            val vm = PlayerViewModel(
                videoId = "dQw4w9WgXcQ",
                initialTitle = null,
                initialChannel = null,
                initialThumbnail = null,
                localUri = null,
                youTubeRepository = ytRepo,
                libraryRepository = libRepo,
                downloadRepository = dlRepo,
                youTubeSyncRepository = syncRepo
            )

            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val st = vm.uiState.value
                if (!st.detailsLoading && !st.relatedLoading) break
                Thread.sleep(15)
            }

            val finalState = vm.uiState.value
            assertEquals("Parallel Player Title", finalState.title)
            assertTrue(finalState.allCandidates.isNotEmpty())
            assertEquals(1, finalState.relatedVideos.size)
            assertEquals("Related Parallel Hit", finalState.relatedVideos.first().title)
            assertTrue(finalState.commentsDisabled)
        } finally {
            db.close()
        }
    }

    @Test
    fun `ANDROID_VR does not block behind concurrent warm-up iframe_api and refreshes after TTL expiry`() = runBlocking {
        val swCount = AtomicInteger(0)
        val iframeCount = AtomicInteger(0)
        val iframeEnteredLatch = CountDownLatch(1)
        val allowIframeLatch = CountDownLatch(1)

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/sw.js_data") -> {
                        val n = swCount.incrementAndGet()
                        mockOkHttpResponse(
                            req,
                            200,
                            """{"INNERTUBE_API_KEY":"AIzaSyDecoupledKey$n${"0".repeat(14)}","visitorData":"CgtDecoupledVisitor$n"}""",
                            "text/plain"
                        )
                    }
                    path.endsWith("/iframe_api") -> {
                        iframeCount.incrementAndGet()
                        iframeEnteredLatch.countDown()
                        val unblocked = allowIframeLatch.await(2, TimeUnit.SECONDS)
                        assertTrue("iframe_api should be released after ANDROID_VR player succeeds", unblocked)
                        mockOkHttpResponse(
                            req,
                            200,
                            """var url="https:\/\/www.youtube.com\/s\/player\/pid_decoupled_v1\/player_ias.vflset\/en_US\/base.js";""",
                            "application/javascript"
                        )
                    }
                    path.endsWith("/youtubei/v1/player") -> {
                        // Release iframe_api only once ANDROID_VR player request has actually fired.
                        allowIframeLatch.countDown()
                        val playerJson = JSONObject().apply {
                            put("playabilityStatus", JSONObject().put("status", "OK"))
                            put("videoDetails", JSONObject().apply {
                                put("title", "Unblocked VR")
                                put("author", "Fast Ch")
                                put("channelId", "UCFAST")
                                put("lengthSeconds", "45")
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
                        mockOkHttpResponse(req, 200, playerJson.toString())
                    }
                    else -> mockOkHttpResponse(req, 404, "{}")
                }
            })
            .build()

        val client = InnerTubeClient(mockHttp)
        val warmupJob = launch(Dispatchers.IO) {
            client.ensureBootstrap(includePlayerId = true)
        }
        assertTrue(iframeEnteredLatch.await(2, TimeUnit.SECONDS))

        val details = PlayerExtractor.extractPlayer(client, "dQw4w9WgXcQ", ResolutionPurpose.PLAYBACK, null)
        assertEquals("Unblocked VR", details.title)
        warmupJob.join()
        assertEquals("pid_decoupled_v1", client.cachedBootstrapSnapshot().playerId)
        assertEquals(1, swCount.get())
        assertEquals(1, iframeCount.get())

        // Simulate 6h TTL expiry: sw.js_data must refresh even though stale strings are non-blank.
        client.markBootstrapExpiredForTest()
        val refreshed = client.ensureBootstrap(includePlayerId = false)
        assertEquals(2, swCount.get())
        assertTrue(refreshed.apiKey?.contains("AIzaSyDecoupledKey2") == true)
    }

    @Test
    fun `AndroidBotGuardPoTokenProvider cancellation does not trigger 15s failure cooldown`() = runBlocking {
        val attCount = AtomicInteger(0)
        val attStartedLatch = CountDownLatch(1)
        val releaseFirstAttLatch = CountDownLatch(1)

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/youtubei/v1/att/get") -> {
                        val callNum = attCount.incrementAndGet()
                        if (callNum == 1) {
                            attStartedLatch.countDown()
                            releaseFirstAttLatch.await(2, TimeUnit.SECONDS)
                        }
                        mockOkHttpResponse(req, 404, "{}")
                    }
                    else -> mockOkHttpResponse(req, 404, "{}")
                }
            })
            .build()

        val provider = AndroidBotGuardPoTokenProvider(
            context = ApplicationProvider.getApplicationContext(),
            httpClient = mockHttp
        )

        val job = launch(Dispatchers.IO) {
            provider.getTokens(
                visitorData = "CgtCancelTestVisitor12",
                videoId = "dQw4w9WgXcQ",
                apiKey = "AIzaSyCancelTestKey1234567890123",
                region = "US"
            )
        }
        assertTrue(attStartedLatch.await(2, TimeUnit.SECONDS))
        job.cancel()
        releaseFirstAttLatch.countDown()
        job.join()

        assertNull("Cancellation must not record a BotGuard error", provider.lastErrorMessage())

        // Second call immediately afterward must actually execute /att/get rather than hitting 15s cooldown.
        provider.getTokens(
            visitorData = "CgtCancelTestVisitor12",
            videoId = "dQw4w9WgXcQ",
            apiKey = "AIzaSyCancelTestKey1234567890123",
            region = "US"
        )
        assertEquals(2, attCount.get())
    }

    @Test
    fun `PlayerViewModel retryDetails retries only failed related slice without wiping loaded comments`() {
        val allowRecovery = java.util.concurrent.atomic.AtomicBoolean(false)
        val nextAttempts = AtomicInteger(0)
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/sw.js_data") -> mockOkHttpResponse(
                        req,
                        200,
                        """{"INNERTUBE_API_KEY":"AIzaSyRetrySliceKey1234567890123","visitorData":"CgtRetrySliceVisitor12"}""",
                        "text/plain"
                    )
                    path.endsWith("/youtubei/v1/player") -> {
                        if (!allowRecovery.get()) {
                            mockOkHttpResponse(req, 500, "{}")
                        } else {
                            val playerJson = JSONObject().apply {
                                put("playabilityStatus", JSONObject().put("status", "OK"))
                                put("videoDetails", JSONObject().apply {
                                    put("title", "Recovered Video")
                                    put("author", "Recovered Ch")
                                    put("channelId", "UCREC1")
                                    put("lengthSeconds", "75")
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
                            mockOkHttpResponse(req, 200, playerJson.toString())
                        }
                    }
                    path.endsWith("/youtubei/v1/next") -> {
                        val attempt = nextAttempts.incrementAndGet()
                        val commentObj = JSONObject().put(
                            "commentThreadRenderer",
                            JSONObject().put(
                                "comment",
                                JSONObject().put(
                                    "commentRenderer",
                                    JSONObject().apply {
                                        put("commentId", "c_$attempt")
                                        put("authorText", JSONObject().put("simpleText", "User $attempt"))
                                        put("contentText", JSONObject().put("simpleText", "Comment $attempt"))
                                        put("publishedTimeText", JSONObject().put("simpleText", "1h ago"))
                                    }
                                )
                            )
                        )
                        val nextJson = JSONObject().apply {
                            put("contents", JSONObject().put("twoColumnWatchNextResults", JSONObject().apply {
                                if (allowRecovery.get()) {
                                    val relatedVideo = JSONObject().apply {
                                        put("videoId", "relAfter999")
                                        put("title", JSONObject().put("simpleText", "Recovered Related"))
                                        put("shortBylineText", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "Rel Ch"))))
                                        put("lengthText", JSONObject().put("simpleText", "1:45"))
                                    }
                                    put("secondaryResults", JSONObject().put("secondaryResults", JSONObject().put(
                                        "results",
                                        JSONArray().put(JSONObject().put("compactVideoRenderer", relatedVideo))
                                    )))
                                }
                                put("results", JSONObject().put("results", JSONObject().put(
                                    "contents",
                                    JSONArray().put(JSONObject().put(
                                        "itemSectionRenderer",
                                        JSONObject()
                                            .put("targetId", "comments-section")
                                            .put("contents", JSONArray().put(commentObj))
                                    ))
                                )))
                            }))
                        }
                        mockOkHttpResponse(req, 200, nextJson.toString())
                    }
                    else -> mockOkHttpResponse(req, 404, "{}")
                }
            })
            .build()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val innerTube = InnerTubeClient(mockHttp)
            val ytRepo = YouTubeRepository(innerTube)
            val libRepo = LibraryRepository(db.hampVidDao())
            val dlRepo = DownloadRepository(context, ytRepo)
            val authMgr = GoogleAuthManager(context, YouTubeAccountApi(mockHttp))
            val syncRepo = YouTubeSyncRepository(authMgr, YouTubeAccountApi(mockHttp), libRepo)

            val vm = PlayerViewModel(
                videoId = "dQw4w9WgXcQ",
                initialTitle = null,
                initialChannel = null,
                initialThumbnail = null,
                localUri = null,
                youTubeRepository = ytRepo,
                libraryRepository = libRepo,
                downloadRepository = dlRepo,
                youTubeSyncRepository = syncRepo
            )

            val deadline1 = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline1) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val st = vm.uiState.value
                if (!st.detailsLoading && !st.relatedLoading && !st.commentsLoading) break
                Thread.sleep(15)
            }

            // First pass: /player failed, /next loaded comment c_1, related videos failed.
            val midState = vm.uiState.value
            assertNotNull(midState.detailsError)
            assertNotNull(midState.relatedError)
            assertEquals(listOf("c_1"), midState.comments.map { it.id })

            // Retry details: loads recovered video and related videos while keeping c_1 untouched.
            allowRecovery.set(true)
            vm.retryDetails(force = true)
            val deadline2 = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline2) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val st = vm.uiState.value
                if (!st.detailsLoading && !st.relatedLoading) break
                Thread.sleep(15)
            }

            val finalState = vm.uiState.value
            assertEquals("Recovered Video", finalState.title)
            assertEquals("Recovered Related", finalState.relatedVideos.firstOrNull()?.title)
            assertEquals(listOf("c_1"), finalState.comments.map { it.id })
        } finally {
            db.close()
        }
    }

    @Test
    fun `isSabrOnlyStreamingData and hasUstreamerConfig classify responses accurately`() {
        val sabrOnly = JSONObject()
            .put("serverAbrStreamingUrl", "https://rr1---sn-test.googlevideo.com/videoplayback?sabr=1")
            .put("formats", JSONArray())
            .put("adaptiveFormats", JSONArray())
        assertTrue(PlayerExtractor.isSabrOnlyStreamingData(sabrOnly))

        val sabrWithAdaptive = JSONObject()
            .put("serverAbrStreamingUrl", "https://rr1---sn-test.googlevideo.com/videoplayback?sabr=1")
            .put("adaptiveFormats", JSONArray().put(JSONObject().put("itag", 140)))
        org.junit.Assert.assertFalse(PlayerExtractor.isSabrOnlyStreamingData(sabrWithAdaptive))

        val sabrWithHls = JSONObject()
            .put("serverAbrStreamingUrl", "https://rr1---sn-test.googlevideo.com/videoplayback?sabr=1")
            .put("hlsManifestUrl", "https://manifest.googlevideo.com/api/manifest/hls_variant/test.m3u8")
        org.junit.Assert.assertFalse(PlayerExtractor.isSabrOnlyStreamingData(sabrWithHls))

        val noSabr = JSONObject().put("formats", JSONArray())
        org.junit.Assert.assertFalse(PlayerExtractor.isSabrOnlyStreamingData(noSabr))
        org.junit.Assert.assertFalse(PlayerExtractor.isSabrOnlyStreamingData(null))

        val ustreamerInStreaming = JSONObject()
            .put("videoPlaybackUstreamerConfig", "cfg_token")
        assertTrue(PlayerExtractor.hasUstreamerConfig(JSONObject(), ustreamerInStreaming))

        val ustreamerInPlayerConfig = JSONObject().put(
            "playerConfig",
            JSONObject().put(
                "mediaCommonConfig",
                JSONObject().put(
                    "mediaUstreamerRequestConfig",
                    JSONObject().put("videoPlaybackUstreamerConfig", "nested_cfg")
                )
            )
        )
        assertTrue(PlayerExtractor.hasUstreamerConfig(ustreamerInPlayerConfig, sabrOnly))
        org.junit.Assert.assertFalse(PlayerExtractor.hasUstreamerConfig(JSONObject(), sabrOnly))
    }

    @Test
    fun `extractPlayer records SABR-only response and falls back to next playable client`() = runBlocking {
        PlayerExtractor.resetSabrOnlyDiagnostic()
        val seenClients = mutableListOf<String>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                if (url.contains("/youtubei/v1/player")) {
                    val bodyBuf = Buffer()
                    req.body?.writeTo(bodyBuf)
                    val clientName = JSONObject(bodyBuf.readUtf8())
                        .optJSONObject("context")
                        ?.optJSONObject("client")
                        ?.optString("clientName")
                        .orEmpty()
                    seenClients += clientName

                    val responseJson = if (clientName == InnerTubeConstants.ANDROID_VR.clientName) {
                        JSONObject()
                            .put("playabilityStatus", JSONObject().put("status", "OK"))
                            .put(
                                "streamingData",
                                JSONObject()
                                    .put("serverAbrStreamingUrl", "https://rr1---sn-test.googlevideo.com/videoplayback?sabr=1")
                                    .put("videoPlaybackUstreamerConfig", "cfg_present")
                            )
                    } else {
                        JSONObject()
                            .put("playabilityStatus", JSONObject().put("status", "OK"))
                            .put(
                                "videoDetails",
                                JSONObject()
                                    .put("videoId", "dQw4w9WgXcQ")
                                    .put("title", "Fallback Video")
                                    .put("lengthSeconds", "120")
                            )
                            .put(
                                "streamingData",
                                JSONObject().put(
                                    "formats",
                                    JSONArray().put(
                                        JSONObject()
                                            .put("itag", 18)
                                            .put("mimeType", "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"")
                                            .put("width", 640)
                                            .put("height", 360)
                                            .put("bitrate", 500000)
                                            .put("url", "https://rr2---sn-test.googlevideo.com/videoplayback?expire=4102444800&itag=18")
                                    )
                                )
                            )
                    }
                    mockOkHttpResponse(req, 200, responseJson.toString())
                } else {
                    mockOkHttpResponse(req, 404, "{}")
                }
            })
            .build()

        val innerTube = InnerTubeClient(mockHttp)
        val details = PlayerExtractor.extractPlayer(
            client = innerTube,
            videoId = "dQw4w9WgXcQ",
            purpose = ResolutionPurpose.PLAYBACK
        )

        assertEquals("Fallback Video", details.title)
        assertTrue(details.nativePlaybackCandidates.isNotEmpty())
        assertTrue(seenClients.contains(InnerTubeConstants.ANDROID_VR.clientName))

        val diag = PlayerExtractor.sabrOnlyDiagnostic()
        assertEquals(1, diag.detectionCount)
        assertEquals(setOf(InnerTubeConstants.ANDROID_VR.clientName), diag.clients)
        assertEquals(InnerTubeConstants.ANDROID_VR.clientName, diag.lastClient)
        assertTrue(diag.lastHasUstreamerConfig)

        PlayerExtractor.resetSabrOnlyDiagnostic()
    }
}
