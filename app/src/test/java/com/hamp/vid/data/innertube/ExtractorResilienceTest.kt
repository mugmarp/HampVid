package com.hamp.vid.data.innertube

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExtractorResilienceTest {

    @Test fun `token breaker persists escalation ladder`() {
        var saved: String? = null
        val b = TokenMintBreaker(onPersist = { saved = it })
        val t0 = 1_000_000L
        repeat(3) { b.recordFailure(t0) }
        assertFalse(b.canMint(t0))
        assertEquals(5 * 60_000L, b.blockedUntilMs - t0)
        assertEquals(saved, b.serialize())
        val restored = TokenMintBreaker(initial = saved)
        assertEquals(b.blockedUntilMs, restored.blockedUntilMs)
        assertTrue(restored.canMint(t0 + 5 * 60_000L))
        restored.recordFailure(t0 + 5 * 60_000L)
        restored.recordFailure(t0 + 5 * 60_000L)
        restored.recordFailure(t0 + 5 * 60_000L)
        assertEquals(30 * 60_000L, restored.blockedUntilMs - (t0 + 5 * 60_000L))
    }

    @Test fun `client selection cache promotes remembered winner and evicts LRU`() {
        var saved: String? = null
        val c = ClientSelectionCache(maxEntries = 2, onPersist = { saved = it })
        val base = listOf(InnerTubeConstants.ANDROID_VR, InnerTubeConstants.TV_SAMSUNG, InnerTubeConstants.VISIONOS)
        assertEquals(base, c.ordered("v1", base))
        c.remember("v1", "TV_SAMSUNG")
        assertEquals(InnerTubeConstants.TV_SAMSUNG, c.ordered("v1", base).first())
        c.remember("v2", "MWEB")
        c.remember("v3", "WEB")
        assertNull(c.remembered("v1"))
        assertEquals("MWEB|WEB", saved)
        assertEquals(listOf("MWEB", "WEB"), ClientSelectionCache(initial = saved).serialize().split("|"))
    }

    @Test fun `decipher guard blocks after five failures in five minutes`() {
        val g = DecipherFailureGuard()
        val t0 = 100_000L
        repeat(4) { g.recordFailure(t0 + it * 1000L) }
        assertFalse(g.isBlocked(t0 + 4000L))
        g.recordFailure(t0 + 4000L)
        assertTrue(g.isBlocked(t0 + 4000L))
        assertTrue(g.isBlocked(t0 + 4000L + 5 * 60_000L))
        assertFalse(g.isBlocked(t0 + 4000L + 30 * 60_000L + 1L))
    }

    @Test fun `web signer uses space delimited sha1 in seconds`() {
        assertEquals(
            "SAPISIDHASH 1700000000_0829d63663057c1cd8af48de8d1fe8deec152aa6",
            WebRequestSigner.authorization(1700000000L, "dummy", "https://www.youtube.com")
        )
    }

    @Test fun `expanded client order keeps web and web safari distinct on login retry`() {
        val order = PlayerExtractor.defaultPlayerClientOrder.map { it.diagnosticName }
        assertTrue(order.indexOf("TV_SAMSUNG") < order.indexOf("VISIONOS"))
        assertTrue(order.contains("WEB_EMBEDDED_PLAYER"))
        assertEquals("7", InnerTubeConstants.clientCode("TVHTML5"))
        assertEquals("56", InnerTubeConstants.clientCode("WEB_EMBEDDED_PLAYER"))
        val retry = PlayerExtractor.selectLoginRetryClientOrder(emptySet()).map { it.diagnosticName }
        assertEquals(retry.distinct(), retry)
        assertTrue(retry.contains("WEB") && retry.contains("WEB_SAFARI"))
    }

    @Test fun `integrity replay provider is disabled by default`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = IntegrityTokenReplayProvider(context, InnerTubeClient().httpClient)
        assertNull(provider.getTokens("visitor", "dQw4w9WgXcQ", null, "US"))
        assertEquals("integrity replay disabled", provider.lastErrorMessage())
    }
}
