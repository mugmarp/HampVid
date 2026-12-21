package com.hamp.vid.ui.player

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.SharedPrefsPlaybackPreferences
import com.hamp.vid.data.SponsorBlockApi
import com.hamp.vid.data.SponsorBlockClient
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.GoogleAuthManager
import com.hamp.vid.data.account.YouTubeAccountApi
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.innertube.AndroidBotGuardPoTokenProvider
import com.hamp.vid.data.innertube.InnerTubeClient
import com.hamp.vid.domain.SponsorBlockLogic
import com.hamp.vid.domain.SponsorCategory
import com.hamp.vid.domain.SponsorSegment
import com.hamp.vid.domain.SponsorSkipBehavior
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.settings.SettingsSponsorBlockScreen
import com.hamp.vid.ui.theme.HampVidTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Phase8SponsorBlockTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeSponsorBlockApi(
        var segmentsToReturn: List<SponsorSegment> = emptyList()
    ) : SponsorBlockApi {
        val requestedVideoIds = mutableListOf<String>()
        val requestedCategories = mutableListOf<Set<SponsorCategory>>()

        override suspend fun fetchSegments(
            videoId: String,
            categories: Set<SponsorCategory>
        ): List<SponsorSegment> {
            requestedVideoIds.add(videoId)
            requestedCategories.add(categories)
            return segmentsToReturn.filter { it.category in categories }
        }
    }

    @Test
    fun hashPrefix_returnsFourCharLowercaseSha256Prefix() {
        // SHA-256("dQw4w9WgXcQ") starts with "8f10..." (verify against full sha256Hex)
        val full = SponsorBlockLogic.sha256Hex("dQw4w9WgXcQ")
        assertEquals(64, full.length)
        assertTrue(full.all { it in '0'..'9' || it in 'a'..'f' })

        val prefix = SponsorBlockLogic.hashPrefix("dQw4w9WgXcQ")
        assertEquals(4, prefix.length)
        assertEquals(full.take(4), prefix)
        assertEquals(prefix, SponsorBlockLogic.hashPrefix("  dQw4w9WgXcQ  "))
        // Known SHA-256("abc") = ba7816bf...
        assertEquals("ba78", SponsorBlockLogic.hashPrefix("abc"))
    }

    @Test
    fun parseHashPrefixResponse_filtersStrictlyByVideoIdCategoryAndAction() {
        val targetId = "abcDEF12345"
        val raw = """
            [
              {
                "videoID": "otherVideo99",
                "segments": [
                  { "UUID": "u-other", "category": "sponsor", "actionType": "skip", "segment": [10.0, 25.0] }
                ]
              },
              {
                "videoID": "$targetId",
                "segments": [
                  { "UUID": "u-valid-1", "category": "sponsor", "actionType": "skip", "segment": [30.0, 60.0], "videoDuration": 300.0 },
                  { "UUID": "u-valid-1", "category": "sponsor", "actionType": "skip", "segment": [30.0, 60.0] },
                  { "UUID": "u-valid-0", "category": "selfpromo", "actionType": "skip", "segment": [5.0, 12.5] },
                  { "UUID": "u-disallowed", "category": "intro", "actionType": "skip", "segment": [0.0, 4.0] },
                  { "UUID": "u-mute", "category": "sponsor", "actionType": "mute", "segment": [70.0, 90.0] },
                  { "UUID": "u-poi", "category": "sponsor", "actionType": "poi", "segment": [95.0, 95.0] },
                  { "UUID": "u-short", "category": "sponsor", "actionType": "skip", "segment": [100.0, 100.3] },
                  { "UUID": "u-reverse", "category": "sponsor", "actionType": "skip", "segment": [120.0, 110.0] },
                  { "UUID": "u-neg", "category": "sponsor", "actionType": "skip", "segment": [-2.0, 5.0] },
                  { "UUID": "   ", "category": "sponsor", "actionType": "skip", "segment": [130.0, 140.0] }
                ]
              }
            ]
        """.trimIndent()

        val parsed = SponsorBlockClient.parseHashPrefixResponse(
            rawBody = raw,
            targetVideoId = targetId,
            allowedCategories = setOf(SponsorCategory.SPONSOR, SponsorCategory.SELF_PROMO)
        )

        assertEquals(2, parsed.size)
        assertEquals("u-valid-0", parsed[0].uuid)
        assertEquals(SponsorCategory.SELF_PROMO, parsed[0].category)
        assertEquals(5_000L, parsed[0].startMs)
        assertEquals(12_500L, parsed[0].endMs)

        assertEquals("u-valid-1", parsed[1].uuid)
        assertEquals(SponsorCategory.SPONSOR, parsed[1].category)
        assertEquals(30_000L, parsed[1].startMs)
        assertEquals(60_000L, parsed[1].endMs)
        assertEquals(300_000L, parsed[1].videoDurationMs)

        assertTrue(SponsorBlockClient.parseHashPrefixResponse("not-json", targetId, SponsorCategory.defaultCategories).isEmpty())
        assertTrue(SponsorBlockClient.parseHashPrefixResponse("{}", targetId, SponsorCategory.defaultCategories).isEmpty())
        assertTrue(SponsorBlockClient.parseHashPrefixResponse(raw, targetId, emptySet()).isEmpty())
    }

    @Test
    fun sponsorBlockLogic_handlesTailGuardScrubbingDismissedAndClamping() {
        val seg = SponsorSegment(
            uuid = "s1",
            category = SponsorCategory.SPONSOR,
            startMs = 10_000L,
            endMs = 20_000L
        )
        val cats = setOf(SponsorCategory.SPONSOR)

        assertNull(SponsorBlockLogic.activeSegmentAt(listOf(seg), 9_999L, cats))
        assertEquals(seg, SponsorBlockLogic.activeSegmentAt(listOf(seg), 10_000L, cats))
        assertEquals(seg, SponsorBlockLogic.activeSegmentAt(listOf(seg), 19_699L, cats))
        // Within 300ms tail guard
        assertNull(SponsorBlockLogic.activeSegmentAt(listOf(seg), 19_700L, cats))
        // Dismissed or disabled category
        assertNull(SponsorBlockLogic.activeSegmentAt(listOf(seg), 12_000L, cats, setOf("s1")))
        assertNull(SponsorBlockLogic.activeSegmentAt(listOf(seg), 12_000L, setOf(SponsorCategory.INTRO)))

        assertTrue(SponsorBlockLogic.shouldAutoSkip(seg, SponsorSkipBehavior.AUTO_SKIP, false, emptySet(), isPlaying = true))
        assertFalse(SponsorBlockLogic.shouldAutoSkip(seg, SponsorSkipBehavior.AUTO_SKIP, false, emptySet(), isPlaying = false))
        assertFalse(SponsorBlockLogic.shouldAutoSkip(seg, SponsorSkipBehavior.AUTO_SKIP, true, emptySet()))
        assertFalse(SponsorBlockLogic.shouldAutoSkip(seg, SponsorSkipBehavior.AUTO_SKIP, false, setOf("s1")))
        assertFalse(SponsorBlockLogic.shouldAutoSkip(seg, SponsorSkipBehavior.MANUAL, false, emptySet()))
        assertFalse(SponsorBlockLogic.shouldAutoSkip(seg, SponsorSkipBehavior.MARKERS_ONLY, false, emptySet()))

        assertEquals(20_000L, SponsorBlockLogic.skipTargetPositionMs(seg, 60_000L))
        assertEquals(19_800L, SponsorBlockLogic.skipTargetPositionMs(seg, 20_000L))
    }

    @Test
    fun resolveSkipCluster_mergesOverlappingAndContiguousEnabledSegments() {
        val segA = SponsorSegment("a", SponsorCategory.SPONSOR, 10_000L, 30_000L)
        val segB = SponsorSegment("b", SponsorCategory.SELF_PROMO, 15_000L, 40_000L)
        val segC = SponsorSegment("c", SponsorCategory.INTERACTION, 40_000L, 45_000L)
        val segDisabled = SponsorSegment("d", SponsorCategory.INTRO, 44_000L, 55_000L)
        val segLater = SponsorSegment("e", SponsorCategory.SPONSOR, 60_000L, 70_000L)

        val cluster = SponsorBlockLogic.resolveSkipCluster(
            segments = listOf(segA, segB, segC, segDisabled, segLater),
            seed = segA,
            enabledCategories = SponsorCategory.defaultCategories,
            durationMs = 120_000L
        )

        assertEquals(setOf("a", "b", "c"), cluster.uuids)
        assertEquals(10_000L, cluster.startMs)
        assertEquals(45_000L, cluster.endMs)
    }

    @Test
    fun sponsorBlockClient_doesNotCacheTransientErrorsAndReusesSupersetCache() = runTest {
        var callCount = 0
        var respondCode = 503
        val videoId = "abcDEF12345"
        val body200 = """
            [
              {
                "videoID": "$videoId",
                "segments": [
                  { "UUID": "u1", "category": "sponsor", "actionType": "skip", "segment": [10.0, 20.0] },
                  { "UUID": "u2", "category": "selfpromo", "actionType": "skip", "segment": [30.0, 40.0] }
                ]
              }
            ]
        """.trimIndent()
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                callCount++
                val body = if (respondCode == 200) body200 else "error"
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(respondCode)
                    .message(if (respondCode == 200) "OK" else "Service Unavailable")
                    .body(body.toResponseBody(null))
                    .build()
            }
            .build()

        val client = SponsorBlockClient(okHttp)
        val superset = setOf(SponsorCategory.SPONSOR, SponsorCategory.SELF_PROMO)

        // First call returns 503 -> empty, NOT cached
        assertTrue(client.fetchSegments(videoId, superset).isEmpty())
        assertEquals(1, callCount)

        // Second call retries and gets 200 -> cached
        respondCode = 200
        val fetched = client.fetchSegments(videoId, superset)
        assertEquals(2, fetched.size)
        assertEquals(2, callCount)

        // Subset request is served from cache with ZERO additional network call
        val subset = client.fetchSegments(videoId, setOf(SponsorCategory.SPONSOR))
        assertEquals(1, subset.size)
        assertEquals("u1", subset[0].uuid)
        assertEquals(2, callCount)
    }

    @Test
    fun categoryAndBehaviorSerialization_roundTripsAndFallsBackSafely() {
        assertEquals(SponsorCategory.defaultCategories, SponsorCategory.parseKeySet(null))
        assertEquals(emptySet<SponsorCategory>(), SponsorCategory.parseKeySet(""))
        val selected = setOf(SponsorCategory.SPONSOR, SponsorCategory.INTRO, SponsorCategory.FILLER)
        val serialized = SponsorCategory.serializeKeySet(selected)
        assertEquals(selected, SponsorCategory.parseKeySet(serialized))
        assertEquals(setOf(SponsorCategory.OUTRO), SponsorCategory.parseKeySet("outro,unknown_cat"))

        assertEquals(SponsorSkipBehavior.AUTO_SKIP, SponsorSkipBehavior.fromKey(null))
        assertEquals(SponsorSkipBehavior.AUTO_SKIP, SponsorSkipBehavior.fromKey("bogus"))
        assertEquals(SponsorSkipBehavior.MANUAL, SponsorSkipBehavior.fromKey("manual"))
        assertEquals(SponsorSkipBehavior.MARKERS_ONLY, SponsorSkipBehavior.fromKey("MARKERS"))
    }

    @Test
    fun sharedPrefsPlaybackPreferences_persistsSponsorBlockDefaultsAndChanges() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sp = context.getSharedPreferences("test_phase8_sb_${System.nanoTime()}", Context.MODE_PRIVATE)
        val writer = SharedPrefsPlaybackPreferences(sp)

        // Default OFF for privacy
        assertFalse(writer.sponsorBlockEnabled.value)
        assertEquals(SponsorSkipBehavior.AUTO_SKIP, writer.sponsorBlockBehavior.value)
        assertEquals(SponsorCategory.defaultCategories, writer.sponsorBlockCategories.value)

        writer.setSponsorBlockEnabled(true)
        writer.setSponsorBlockBehavior(SponsorSkipBehavior.MANUAL)
        writer.setSponsorBlockCategoryEnabled(SponsorCategory.INTRO, true)
        writer.setSponsorBlockCategoryEnabled(SponsorCategory.INTERACTION, false)

        val reloaded = SharedPrefsPlaybackPreferences(sp)
        assertTrue(reloaded.sponsorBlockEnabled.value)
        assertEquals(SponsorSkipBehavior.MANUAL, reloaded.sponsorBlockBehavior.value)
        assertTrue(SponsorCategory.INTRO in reloaded.sponsorBlockCategories.value)
        assertFalse(SponsorCategory.INTERACTION in reloaded.sponsorBlockCategories.value)
    }

    @Test
    fun playerViewModel_respectsDisabledDefaultPauseGuardClusterUndoAndManualMode() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefs = InMemoryPlaybackPreferences()
            val segmentA = SponsorSegment(
                uuid = "seg-uuid-1",
                category = SponsorCategory.SPONSOR,
                startMs = 15_000L,
                endMs = 30_000L
            )
            val segmentB = SponsorSegment(
                uuid = "seg-uuid-overlap",
                category = SponsorCategory.SELF_PROMO,
                startMs = 20_000L,
                endMs = 45_000L
            )
            val fakeApi = FakeSponsorBlockApi(listOf(segmentA, segmentB))
            val libraryRepo = LibraryRepository(db.hampVidDao())
            val innerTube = InnerTubeClient()
            val ytRepo = YouTubeRepository(innerTube, AndroidBotGuardPoTokenProvider(context, innerTube.httpClient))
            val downloadRepo = DownloadRepository(context, ytRepo)
            val api = YouTubeAccountApi(OkHttpClient())
            val authManager = GoogleAuthManager(context, api)
            val syncRepo = YouTubeSyncRepository(authManager, api, libraryRepo)

            val vm = PlayerViewModel(
                videoId = "abcDEF12345",
                initialTitle = "Test Video",
                initialChannel = "Creator",
                initialThumbnail = "",
                localUri = null,
                youTubeRepository = ytRepo,
                libraryRepository = libraryRepo,
                downloadRepository = downloadRepo,
                youTubeSyncRepository = syncRepo,
                playbackPreferences = prefs,
                sponsorBlockApi = fakeApi
            )
            advanceUntilIdle()

            // Zero network lookups when disabled (default)
            assertTrue(fakeApi.requestedVideoIds.isEmpty())
            assertTrue(vm.uiState.value.sponsorSegments.isEmpty())

            // Enable SponsorBlock -> fetches segments
            prefs.setSponsorBlockEnabled(true)
            advanceUntilIdle()
            assertEquals(listOf("abcDEF12345"), fakeApi.requestedVideoIds)
            assertEquals(listOf(segmentA, segmentB), vm.uiState.value.sponsorSegments)

            // Paused inside sponsor segment -> does NOT auto-skip
            assertNull(vm.onPlaybackPositionForSponsorBlock(16_000L, 120_000L, isScrubbing = false, isPlaying = false))
            assertNull(vm.uiState.value.sponsorSkipUndo)

            // Playing -> single cluster skip jumps past BOTH overlapping segments (45s) and saves 16s
            val skipTarget = vm.onPlaybackPositionForSponsorBlock(16_000L, 120_000L, isScrubbing = false, isPlaying = true)
            assertEquals(45_000L, skipTarget)
            val undo = vm.uiState.value.sponsorSkipUndo
            assertNotNull(undo)
            assertEquals(16_000L, undo?.resumePositionMs)
            assertEquals(setOf("seg-uuid-1", "seg-uuid-overlap"), undo?.skippedUuids)

            // Does not re-skip either segment in the cluster
            assertNull(vm.onPlaybackPositionForSponsorBlock(17_000L, 120_000L, isScrubbing = false, isPlaying = true))
            assertNull(vm.onPlaybackPositionForSponsorBlock(32_000L, 120_000L, isScrubbing = false, isPlaying = true))

            // Undo returns exact resume position and suppresses bounce-loop across the full cluster
            assertEquals(16_000L, vm.undoLastSponsorSkip())
            assertNull(vm.uiState.value.sponsorSkipUndo)
            assertNull(vm.onPlaybackPositionForSponsorBlock(16_500L, 120_000L, isScrubbing = false, isPlaying = true))
            assertNull(vm.onPlaybackPositionForSponsorBlock(35_000L, 120_000L, isScrubbing = false, isPlaying = true))

            // Switch to MANUAL on a fresh segment
            val seg2 = SponsorSegment(
                uuid = "seg-uuid-2",
                category = SponsorCategory.SELF_PROMO,
                startMs = 60_000L,
                endMs = 80_000L
            )
            fakeApi.segmentsToReturn = listOf(segmentA, segmentB, seg2)
            prefs.setSponsorBlockBehavior(SponsorSkipBehavior.MANUAL)
            prefs.setSponsorBlockCategoryEnabled(SponsorCategory.INTRO, true)
            advanceUntilIdle()

            assertNull(vm.onPlaybackPositionForSponsorBlock(62_000L, 120_000L, isScrubbing = false, isPlaying = true))
            assertEquals(seg2, vm.uiState.value.activeSponsorSegment)

            val manualSkipTarget = vm.skipActiveSponsorSegment(62_000L, 120_000L)
            assertEquals(80_000L, manualSkipTarget)
            assertNull(vm.uiState.value.activeSponsorSegment)
            assertEquals(seg2, vm.uiState.value.sponsorSkipUndo?.segment)

            // Switching to MARKERS_ONLY clears visible Undo toast immediately
            prefs.setSponsorBlockBehavior(SponsorSkipBehavior.MARKERS_ONLY)
            advanceUntilIdle()
            assertNull(vm.uiState.value.sponsorSkipUndo)
            assertNull(vm.uiState.value.activeSponsorSegment)
        } finally {
            Dispatchers.resetMain()
            db.close()
        }
    }

    @Test
    fun settingsSponsorBlockScreen_startsDisabledAndEnablesBehaviorAndCategories() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val sp = context.getSharedPreferences("ui_phase8_sb_${System.nanoTime()}", Context.MODE_PRIVATE)
            val prefs = SharedPrefsPlaybackPreferences(sp)
            val libraryRepo = LibraryRepository(db.hampVidDao())
            val innerTube = InnerTubeClient()
            val ytRepo = YouTubeRepository(innerTube, AndroidBotGuardPoTokenProvider(context, innerTube.httpClient))
            val downloadRepo = DownloadRepository(context, ytRepo)
            val api = YouTubeAccountApi(OkHttpClient())
            val authManager = GoogleAuthManager(context, api)
            val syncRepo = YouTubeSyncRepository(authManager, api, libraryRepo)
            val vm = ProfileSettingsViewModel(libraryRepo, downloadRepo, syncRepo, prefs)

            composeRule.setContent {
                HampVidTheme {
                    SettingsSponsorBlockScreen(viewModel = vm, onBack = {})
                }
            }

            // Disabled by default: behavior radio rows are not enabled
            composeRule.onNodeWithTag("settings_sponsorblock_behavior_manual").assertIsNotEnabled()

            // Enable SponsorBlock
            composeRule.onNodeWithTag("settings_sponsorblock_enabled_switch")
                .performSemanticsAction(SemanticsActions.OnClick)
            assertTrue(vm.sponsorBlockEnabled.value)

            // Select manual behavior
            composeRule.onNode(hasScrollAction())
                .performScrollToNode(hasTestTag("settings_sponsorblock_behavior_manual"))
            composeRule.onNodeWithTag("settings_sponsorblock_behavior_manual")
                .assertIsDisplayed()
                .performClick()
            composeRule.onNodeWithTag("settings_sponsorblock_behavior_manual").assertIsSelected()
            assertEquals(SponsorSkipBehavior.MANUAL, vm.sponsorBlockBehavior.value)

            // Scroll down and toggle Intro category on
            composeRule.onNode(hasScrollAction())
                .performScrollToNode(hasTestTag("settings_sponsorblock_cat_intro"))
            composeRule.onNodeWithTag("settings_sponsorblock_cat_intro")
                .assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.OnClick)
            assertTrue(SponsorCategory.INTRO in vm.sponsorBlockCategories.value)
        } finally {
            db.close()
        }
    }
}
