package com.hamp.vid.ui.player

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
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
import com.hamp.vid.data.DefaultScreenOrientation
import com.hamp.vid.data.InMemorySubscriptionBadgeTracker
import com.hamp.vid.data.SharedPrefsPlaybackPreferences
import com.hamp.vid.data.SharedPrefsSubscriptionBadgeTracker
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.GoogleAuthManager
import com.hamp.vid.data.account.YouTubeAccountApi
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.innertube.AndroidBotGuardPoTokenProvider
import com.hamp.vid.data.innertube.InnerTubeClient
import com.hamp.vid.data.innertube.SearchSuggestionsClient
import com.hamp.vid.domain.AudioTrackKind
import com.hamp.vid.domain.AudioTrackSupport
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.MediaContainer
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.PlaybackSource
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.profile.SubscriptionsModalSheet
import com.hamp.vid.ui.settings.SettingsPlaybackScreen
import com.hamp.vid.ui.theme.HampVidTheme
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
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Phase7FeaturesTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun audioTrackSupport_parsesLanguageAndDescriptiveFlags() {
        assertEquals("en-US", AudioTrackSupport.parseLanguageCode("en-US.4", null))
        assertEquals("es", AudioTrackSupport.parseLanguageCode("es.3", null))
        assertEquals("hi-IN", AudioTrackSupport.parseLanguageCode("hi-IN.original", null))
        assertEquals("fr", AudioTrackSupport.parseLanguageCode(null, "fr (Dubbed)"))
        assertNull(AudioTrackSupport.parseLanguageCode("bad_track_token", "No code here"))

        assertTrue(AudioTrackSupport.isDescriptiveTrack("en.descriptive", "English"))
        assertTrue(AudioTrackSupport.isDescriptiveTrack("en.1", "English (Audio Description)"))
        assertTrue(AudioTrackSupport.isDescriptiveTrack("en.ad", null))
        assertFalse(AudioTrackSupport.isDescriptiveTrack("en-US.4", "English (Original)"))
    }

    @Test
    fun audioTrackSupport_buildsFriendlyLabelsAndSortsWithOriginalAndDeviceLangFirst() {
        val prevLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            val englishOrig = PlaybackSource(
                uri = "https://example.com/en-orig",
                contentType = ContentType.AUDIO,
                qualityLabel = "128 kbps",
                formatId = "140-en",
                bitrate = 128_000L,
                isOriginalAudio = true,
                audioTrackId = "en-US.4",
                audioTrackDisplayName = "English (Original)",
                audioLanguage = "en-US",
                audioIsDefault = true
            )
            val frenchDubLow = PlaybackSource(
                uri = "https://example.com/fr-low",
                contentType = ContentType.AUDIO,
                qualityLabel = "64 kbps",
                formatId = "139-fr",
                bitrate = 64_000L,
                isOriginalAudio = false,
                audioTrackId = "fr.3",
                audioTrackDisplayName = "French (Dubbed)",
                audioLanguage = "fr"
            )
            val frenchDubHigh = frenchDubLow.copy(
                uri = "https://example.com/fr-high",
                formatId = "140-fr",
                bitrate = 128_000L
            )
            val spanishDub = PlaybackSource(
                uri = "https://example.com/es",
                contentType = ContentType.AUDIO,
                qualityLabel = "128 kbps",
                formatId = "140-es",
                bitrate = 128_000L,
                isOriginalAudio = false,
                audioTrackId = "es.2",
                audioTrackDisplayName = "Spanish (Dubbed)",
                audioLanguage = "es"
            )
            val spanishDesc = PlaybackSource(
                uri = "https://example.com/es-desc",
                contentType = ContentType.AUDIO,
                qualityLabel = "128 kbps",
                formatId = "140-es-desc",
                bitrate = 128_000L,
                isOriginalAudio = false,
                audioTrackId = "es.descriptive",
                audioTrackDisplayName = "Spanish (Descriptive)",
                audioLanguage = "es",
                isDescriptiveAudio = true
            )

            val options = AudioTrackSupport.extractAudioTrackOptions(
                sources = listOf(spanishDesc, frenchDubLow, frenchDubHigh, spanishDub, englishOrig),
                deviceLanguageTag = "es-MX"
            )

            assertEquals(4, options.size)
            assertEquals("en-us.4", options[0].id)
            assertEquals(AudioTrackKind.ORIGINAL, options[0].kind)
            assertTrue(options[0].label.contains("Original"))

            assertEquals("es.2", options[1].id)
            assertTrue(options[1].isDeviceLanguage)
            assertTrue(options[1].label.contains("Dubbed"))

            assertEquals("es.descriptive", options[2].id)
            assertEquals(AudioTrackKind.DESCRIPTIVE, options[2].kind)
            assertTrue(options[2].label.contains("Descriptive"))

            assertEquals("fr.3", options[3].id)
            assertEquals("140-fr", options[3].formatId)
            assertTrue(options[3].subtitle.contains("128 kbps"))
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun buildDashAdaptiveSource_preservesAlternateAudioTracksAndPromotesPreferredTrack() {
        val futureExpiry = System.currentTimeMillis() + 3_600_000L
        val v360 = PlaybackSource(
            uri = "https://example.com/v360.mp4",
            contentType = ContentType.ADAPTIVE_VIDEO,
            qualityLabel = "360p",
            formatId = "134",
            mimeType = "video/mp4; codecs=\"avc1.4d401e\"",
            codecs = listOf("avc1.4d401e"),
            container = MediaContainer.MP4,
            expiresAt = futureExpiry,
            bitrate = 500_000L,
            width = 640,
            height = 360,
            initRange = "0-700",
            indexRange = "701-1200",
            approxDurationMs = 60_000L
        )
        val v720 = v360.copy(
            uri = "https://example.com/v720.mp4",
            qualityLabel = "720p",
            formatId = "136",
            bitrate = 1_500_000L,
            width = 1280,
            height = 720
        )
        val origAudio = PlaybackSource(
            uri = "https://example.com/a-en.mp4",
            contentType = ContentType.AUDIO,
            qualityLabel = "128 kbps",
            formatId = "140-en",
            mimeType = "audio/mp4; codecs=\"mp4a.40.2\"",
            codecs = listOf("mp4a.40.2"),
            container = MediaContainer.MP4,
            expiresAt = futureExpiry,
            bitrate = 128_000L,
            initRange = "0-600",
            indexRange = "601-1000",
            approxDurationMs = 60_000L,
            isOriginalAudio = true,
            audioTrackId = "en.4",
            audioLanguage = "en",
            audioTrackDisplayName = "English (Original)"
        )
        val dubAudio = origAudio.copy(
            uri = "https://example.com/a-es.mp4",
            formatId = "140-es",
            isOriginalAudio = false,
            audioTrackId = "es.3",
            audioLanguage = "es",
            audioTrackDisplayName = "Spanish (Dubbed)"
        )
        val descAudio = origAudio.copy(
            uri = "https://example.com/a-en-desc.mp4",
            formatId = "140-desc",
            isOriginalAudio = false,
            isDescriptiveAudio = true,
            audioTrackId = "en.descriptive",
            audioLanguage = "en",
            audioTrackDisplayName = "English (Descriptive)"
        )

        val defaultDash = MediaSelection.buildDashAdaptiveSource(
            sources = listOf(v360, v720, origAudio, dubAudio, descAudio),
            durationSeconds = 60
        )
        assertNotNull(defaultDash)
        val defaultXml = defaultDash!!.dashManifestXml.orEmpty()
        assertTrue(defaultXml.contains("""value="main""""))
        assertTrue(defaultXml.contains("""value="dub""""))
        assertTrue(defaultXml.contains("""value="description""""))
        assertTrue(defaultXml.contains("""lang="en""""))
        assertTrue(defaultXml.contains("""lang="es""""))

        val spanishPreferred = MediaSelection.buildDashAdaptiveSource(
            sources = listOf(v360, v720, origAudio, dubAudio, descAudio),
            durationSeconds = 60,
            preferredAudioTrackKey = "es.3"
        )
        assertNotNull(spanishPreferred)
        val spanishXml = spanishPreferred!!.dashManifestXml.orEmpty()
        assertTrue(
            spanishXml.contains("""<AdaptationSet id="1" contentType="audio" mimeType="audio/mp4" lang="es"""")
        )
        assertEquals(1, Regex("""value="main"""").findAll(spanishXml).count())
        assertTrue(spanishXml.contains("""value="alternate""""))
    }

    @Test
    fun searchSuggestionsClient_parsesJsonJsonpDeduplicatesAndSkipsEcho() {
        val jsonPayload = """["lofi",[["lofi",0],["lofi hip hop",0],["Lofi Hip Hop",0],["lofi beats",0],["lofi jazz",0]]]"""
        assertEquals(
            listOf("lofi hip hop", "lofi beats"),
            SearchSuggestionsClient.parseSuggestionsPayload(jsonPayload, query = "lofi", limit = 2)
        )

        val jsonpPayload = """window.google.ac.h(["cats",["cats playing","cats funny","cats"],{"k":1}])"""
        assertEquals(
            listOf("cats playing", "cats funny"),
            SearchSuggestionsClient.parseSuggestionsPayload(jsonpPayload, query = "cats", limit = 8)
        )

        assertEquals(emptyList<String>(), SearchSuggestionsClient.parseSuggestionsPayload("", "test"))
        assertEquals(emptyList<String>(), SearchSuggestionsClient.parseSuggestionsPayload("{not valid", "test"))
    }

    @Test
    fun subscriptionBadgeTracker_baselinesTracksMarksAndPersists() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("test_sub_badges_${System.nanoTime()}", Context.MODE_PRIVATE)
        val tracker = SharedPrefsSubscriptionBadgeTracker(prefs)

        // First observation baselines without triggering a false badge
        tracker.recordObservedVideo("ch1", "vid1", "First Upload")
        assertFalse(tracker.statuses.value["ch1"]!!.hasNewVideo)
        assertEquals("vid1", tracker.statuses.value["ch1"]!!.lastSeenVideoId)

        // Different newer upload marks badge
        tracker.recordObservedVideo("ch1", "vid2", "New Upload")
        assertTrue(tracker.statuses.value["ch1"]!!.hasNewVideo)
        assertEquals("vid2", tracker.statuses.value["ch1"]!!.latestVideoId)

        // Re-instantiating keeps persisted state
        val reloaded = SharedPrefsSubscriptionBadgeTracker(prefs)
        assertTrue(reloaded.statuses.value["ch1"]!!.hasNewVideo)

        // Second channel also gets a new video, then markAllSeen clears both
        reloaded.recordObservedVideo("ch2", "a1", "Alpha 1")
        reloaded.recordObservedVideo("ch2", "a2", "Alpha 2")
        assertTrue(reloaded.statuses.value["ch2"]!!.hasNewVideo)

        reloaded.markChannelSeen("ch1")
        assertFalse(reloaded.statuses.value["ch1"]!!.hasNewVideo)
        assertEquals("vid2", reloaded.statuses.value["ch1"]!!.lastSeenVideoId)
        assertTrue(reloaded.statuses.value["ch2"]!!.hasNewVideo)

        reloaded.markAllSeen()
        assertFalse(reloaded.statuses.value["ch2"]!!.hasNewVideo)
        assertEquals("a2", reloaded.statuses.value["ch2"]!!.lastSeenVideoId)

        reloaded.removeChannel("ch1")
        assertNull(reloaded.statuses.value["ch1"])

        // markVideoWatched: older video must NOT overwrite or clear a newer unseen upload
        reloaded.recordObservedVideo("ch3", "old1", "Old Video")
        reloaded.recordObservedVideo("ch3", "new2", "New Video")
        assertTrue(reloaded.statuses.value["ch3"]!!.hasNewVideo)
        reloaded.markVideoWatched("ch3", "old1")
        assertTrue(reloaded.statuses.value["ch3"]!!.hasNewVideo)
        assertEquals("new2", reloaded.statuses.value["ch3"]!!.latestVideoId)
        reloaded.markVideoWatched("ch3", "new2")
        assertFalse(reloaded.statuses.value["ch3"]!!.hasNewVideo)
        assertEquals("new2", reloaded.statuses.value["ch3"]!!.lastSeenVideoId)

        val mem = InMemorySubscriptionBadgeTracker()
        mem.recordObservedVideo("ch9", "v1", "One")
        mem.recordObservedVideo("ch9", "v2", "Two")
        mem.markVideoWatched("ch9", "v1")
        assertTrue(mem.statuses.value["ch9"]!!.hasNewVideo)
        mem.markVideoWatched("ch9", "v2")
        assertFalse(mem.statuses.value["ch9"]!!.hasNewVideo)
    }

    @Test
    fun subscriptionsModalSheet_displaysAndClearsNewBadge() {
        val tracker = InMemorySubscriptionBadgeTracker()
        tracker.recordObservedVideo("ch_a", "v1", "Old")
        tracker.recordObservedVideo("ch_a", "v2", "Latest")
        val sub = SubscriptionEntity(
            channelId = "ch_a",
            name = "Creator A",
            thumbnail = "",
            subscribedAt = 1L
        )

        composeRule.setContent {
            val statuses by tracker.statuses.collectAsState()
            HampVidTheme {
                SubscriptionsModalSheet(
                    subscriptions = listOf(sub),
                    showBadges = true,
                    statuses = statuses,
                    onMarkChannelSeen = { tracker.markChannelSeen(it) },
                    onDismiss = {},
                    onUnsubscribe = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("subscription_new_badge_ch_a", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("subscription_row_ch_a").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertFalse("Expected badge to clear after row click, status=${tracker.statuses.value["ch_a"]}", tracker.statuses.value["ch_a"]!!.hasNewVideo)
    }

    @Test
    fun sharedPrefsPlaybackPreferences_persistsPhase7Preferences() {
        assertEquals(DefaultScreenOrientation.AUTO, DefaultScreenOrientation.fromKey(null))
        assertEquals(DefaultScreenOrientation.AUTO, DefaultScreenOrientation.fromKey("invalid"))
        assertEquals(DefaultScreenOrientation.PORTRAIT, DefaultScreenOrientation.fromKey("portrait"))
        assertEquals(DefaultScreenOrientation.LANDSCAPE, DefaultScreenOrientation.fromKey("LANDSCAPE"))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val sp = context.getSharedPreferences("test_phase7_prefs_${System.nanoTime()}", Context.MODE_PRIVATE)
        val writer = SharedPrefsPlaybackPreferences(sp)

        assertEquals(DefaultScreenOrientation.AUTO, writer.defaultOrientation.value)
        assertFalse(writer.autoFullscreen.value)
        assertTrue(writer.showSearchSuggestions.value)
        assertTrue(writer.showRelatedContent.value)
        assertTrue(writer.showSubscriptionBadges.value)

        writer.setDefaultOrientation(DefaultScreenOrientation.LANDSCAPE)
        writer.setAutoFullscreen(true)
        writer.setShowSearchSuggestions(false)
        writer.setShowRelatedContent(false)
        writer.setShowSubscriptionBadges(false)

        val reloaded = SharedPrefsPlaybackPreferences(sp)
        assertEquals(DefaultScreenOrientation.LANDSCAPE, reloaded.defaultOrientation.value)
        assertTrue(reloaded.autoFullscreen.value)
        assertFalse(reloaded.showSearchSuggestions.value)
        assertFalse(reloaded.showRelatedContent.value)
        assertFalse(reloaded.showSubscriptionBadges.value)
    }

    @Test
    fun playerUiState_nextQueueItemRespectsShowRelatedContentToggle() {
        val related = LiveVideo(
            id = "rel1",
            title = "Related Video",
            description = "",
            channel = "Creator",
            channelId = "ch1",
            publishedAt = "",
            thumbnail = "",
            watchUrl = "https://youtube.com/watch?v=rel1"
        )
        val hiddenRelatedState = PlayerUiState(
            videoId = "cur1",
            title = "Current",
            channel = "Creator",
            thumbnail = "",
            offlineOnly = false,
            relatedVideos = listOf(related),
            showRelatedContent = false
        )
        assertNull(hiddenRelatedState.nextQueueItem)

        val shownRelatedState = hiddenRelatedState.copy(showRelatedContent = true)
        assertEquals("rel1", shownRelatedState.nextQueueItem?.videoId)

        val explicitQueuedState = hiddenRelatedState.copy(
            queue = listOf(
                QueuedVideoItem(videoId = "cur1", title = "Current", channel = "C", thumbnail = ""),
                QueuedVideoItem(videoId = "q2", title = "Queued Next", channel = "C", thumbnail = "")
            ),
            queueIndex = 0
        )
        assertEquals("q2", explicitQueuedState.nextQueueItem?.videoId)
    }

    @Test
    fun settingsPlaybackScreen_updatesDisplayAndExperiencePreferences() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val sp = context.getSharedPreferences("ui_phase7_test_${System.nanoTime()}", Context.MODE_PRIVATE)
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
                    SettingsPlaybackScreen(viewModel = vm, onBack = {})
                }
            }

            composeRule.onNode(hasScrollAction())
                .performScrollToNode(hasTestTag("settings_default_orientation_row"))
            composeRule.onNodeWithTag("settings_default_orientation_row").assertIsDisplayed().performClick()
            composeRule.onNodeWithTag("settings_orientation_option_auto").assertIsSelected()
            composeRule.onNodeWithTag("settings_orientation_option_landscape").performClick()
            assertEquals(DefaultScreenOrientation.LANDSCAPE, vm.defaultOrientation.value)

            composeRule.onNode(hasScrollAction())
                .performScrollToNode(hasTestTag("settings_auto_fullscreen_switch"))
            composeRule.onNodeWithTag("settings_auto_fullscreen_switch").performClick()
            assertTrue(vm.autoFullscreen.value)

            composeRule.onNode(hasScrollAction())
                .performScrollToNode(hasTestTag("settings_search_suggestions_switch"))
            composeRule.onNodeWithTag("settings_search_suggestions_switch").performClick()
            assertFalse(vm.showSearchSuggestions.value)

            composeRule.onNode(hasScrollAction())
                .performScrollToNode(hasTestTag("settings_related_content_switch"))
            composeRule.onNodeWithTag("settings_related_content_switch").performClick()
            assertFalse(vm.showRelatedContent.value)

            composeRule.onNode(hasScrollAction())
                .performScrollToNode(hasTestTag("settings_subscription_badges_switch"))
            composeRule.onNodeWithTag("settings_subscription_badges_switch").performClick()
            assertFalse(vm.showSubscriptionBadges.value)
        } finally {
            db.close()
        }
    }
}
