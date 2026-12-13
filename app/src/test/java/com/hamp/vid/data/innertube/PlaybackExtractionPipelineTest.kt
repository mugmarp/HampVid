package com.hamp.vid.data.innertube

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.ResolutionPurpose
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
}
