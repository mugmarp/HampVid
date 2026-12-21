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

        assertTrue(SponsorBlockLogic.shouldAutoSkip(seg, SponsorSkipBehavior.AUTO_SKIP, false, emptySet()))
        assertFalse(SponsorBlockLogic.shouldAutoSkip(seg, SponsorSkipBehavior.AUTO_SKIP, true, emptySet()))
        assertFalse(SponsorBlockLogic.shouldAutoSkip(seg, SponsorSkipBehavior.AUTO_SKIP, false, setOf("s1")))
        assertFalse(SponsorBlockLogic.shouldAutoSkip(seg, SponsorSkipBehavior.MANUAL, false, emptySet()))
        assertFalse(SponsorBlockLogic.shouldAutoSkip(seg, SponsorSkipBehavior.MARKERS_ONLY, false, emptySet()))

        assertEquals(20_000L, SponsorBlockLogic.skipTargetPositionMs(seg, 60_000L))
        assertEquals(19_800L, SponsorBlockLogic.skipTargetPositionMs(seg, 20_000L))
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
    fun playerViewModel_respectsDisabledDefaultAutoSkipUndoAndManualMode() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefs = InMemoryPlaybackPreferences()
            val segment = SponsorSegment(
                uuid = "seg-uuid-1",
                category = SponsorCategory.SPONSOR,
                startMs = 15_000L,
                endMs = 45_000L
            )
            val fakeApi = FakeSponsorBlockApi(listOf(segment))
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
            assertEquals(listOf(segment), vm.uiState.value.sponsorSegments)

            // Auto-skip fires once and populates Undo state
            val skipTarget = vm.onPlaybackPositionForSponsorBlock(16_000L, 120_000L, isScrubbing = false)
            assertEquals(45_000L, skipTarget)
            val undo = vm.uiState.value.sponsorSkipUndo
            assertNotNull(undo)
            assertEquals(16_000L, undo?.resumePositionMs)

            // Does not re-skip the same segment
            assertNull(vm.onPlaybackPositionForSponsorBlock(17_000L, 120_000L, isScrubbing = false))

            // Undo returns exact resume position and suppresses bounce-loop
            assertEquals(16_000L, vm.undoLastSponsorSkip())
            assertNull(vm.uiState.value.sponsorSkipUndo)
            assertNull(vm.onPlaybackPositionForSponsorBlock(16_500L, 120_000L, isScrubbing = false))

            // Switch to MANUAL on a fresh segment
            val seg2 = SponsorSegment(
                uuid = "seg-uuid-2",
                category = SponsorCategory.SELF_PROMO,
                startMs = 60_000L,
                endMs = 80_000L
            )
            fakeApi.segmentsToReturn = listOf(segment, seg2)
            prefs.setSponsorBlockBehavior(SponsorSkipBehavior.MANUAL)
            prefs.setSponsorBlockCategoryEnabled(SponsorCategory.INTRO, true)
            advanceUntilIdle()

            assertNull(vm.onPlaybackPositionForSponsorBlock(62_000L, 120_000L, isScrubbing = false))
            assertEquals(seg2, vm.uiState.value.activeSponsorSegment)

            val manualSkipTarget = vm.skipActiveSponsorSegment(62_000L, 120_000L)
            assertEquals(80_000L, manualSkipTarget)
            assertNull(vm.uiState.value.activeSponsorSegment)
            assertEquals(seg2, vm.uiState.value.sponsorSkipUndo?.segment)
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
