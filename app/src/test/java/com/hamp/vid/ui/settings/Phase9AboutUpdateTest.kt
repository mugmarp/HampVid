package com.hamp.vid.ui.settings

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.GitHubReleaseApi
import com.hamp.vid.data.GitHubReleaseClient
import com.hamp.vid.data.GitHubReleaseFetchResult
import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.SharedPrefsPlaybackPreferences
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.GoogleAuthManager
import com.hamp.vid.data.account.YouTubeAccountApi
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.innertube.AndroidBotGuardPoTokenProvider
import com.hamp.vid.data.innertube.InnerTubeClient
import com.hamp.vid.domain.AppReleaseInfo
import com.hamp.vid.domain.AppUpdateLogic
import com.hamp.vid.domain.AppUpdateState
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.theme.HampVidTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class Phase9AboutUpdateTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeReleaseApi(
        var result: GitHubReleaseFetchResult
    ) : GitHubReleaseApi {
        var callCount = 0
        override suspend fun fetchLatestRelease(): GitHubReleaseFetchResult {
            callCount++
            return result
        }
    }

    @Test
    fun semVerCompare_handlesCorePreReleaseAndInvalidTags() {
        assertTrue(AppUpdateLogic.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(AppUpdateLogic.isNewerVersion("1.2", "1.1.9"))
        assertFalse(AppUpdateLogic.isNewerVersion("1.2", "1.2.0"))
        assertFalse(AppUpdateLogic.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(AppUpdateLogic.isNewerVersion("0.9.9", "1.0.0"))

        // Prerelease precedence
        assertTrue(AppUpdateLogic.isNewerVersion("1.2.0", "1.2.0-rc.1"))
        assertFalse(AppUpdateLogic.isNewerVersion("1.2.0-rc.1", "1.2.0"))
        assertTrue(AppUpdateLogic.isNewerVersion("1.2.0-alpha.10", "1.2.0-alpha.2"))
        assertTrue(AppUpdateLogic.isNewerVersion("1.2.0-beta.1", "1.2.0-alpha.9"))

        // Build metadata ignored & invalid strings return false
        assertFalse(AppUpdateLogic.isNewerVersion("1.0.0+build.42", "1.0.0"))
        assertFalse(AppUpdateLogic.isNewerVersion("nightly", "1.0.0"))
        assertFalse(AppUpdateLogic.isNewerVersion("", "1.0.0"))
    }

    @Test
    fun sanitizeGitHubUrl_allowsOnlyRepoHttpsLinks() {
        assertEquals(
            "https://github.com/mugmarp/HampVid",
            AppUpdateLogic.sanitizeGitHubUrl("https://github.com/mugmarp/HampVid")
        )
        assertEquals(
            "https://github.com/mugmarp/HampVid/releases/tag/v1.1.0",
            AppUpdateLogic.sanitizeGitHubUrl("https://github.com/mugmarp/HampVid/releases/tag/v1.1.0")
        )

        // Rejected schemes, hosts, paths, userinfo, and custom ports
        val fallback = AppUpdateLogic.GITHUB_RELEASES_URL
        assertEquals(fallback, AppUpdateLogic.sanitizeGitHubUrl("http://github.com/mugmarp/HampVid/releases"))
        assertEquals(fallback, AppUpdateLogic.sanitizeGitHubUrl("javascript:alert(1)"))
        assertEquals(fallback, AppUpdateLogic.sanitizeGitHubUrl("intent://github.com/mugmarp/HampVid"))
        assertEquals(fallback, AppUpdateLogic.sanitizeGitHubUrl("https://github.com.evil.example/mugmarp/HampVid"))
        assertEquals(fallback, AppUpdateLogic.sanitizeGitHubUrl("https://github.com/other/repo/releases"))
        assertEquals(fallback, AppUpdateLogic.sanitizeGitHubUrl("https://user@github.com/mugmarp/HampVid/releases"))
        assertEquals(fallback, AppUpdateLogic.sanitizeGitHubUrl("https://github.com:8443/mugmarp/HampVid/releases"))
        assertEquals(fallback, AppUpdateLogic.sanitizeGitHubUrl("https://github.com/mugmarp/HampVid/../other/repo"))
        assertEquals(fallback, AppUpdateLogic.sanitizeGitHubUrl("https://github.com/mugmarp/HampVid/%2e%2e/other/repo"))
        assertEquals(fallback, AppUpdateLogic.sanitizeGitHubUrl("https://github.com/mugmarp/HampVid\\evil"))
        assertEquals(
            "https://github.com/mugmarp/HampVid/releases/tag/v1.1.0",
            AppUpdateLogic.sanitizeGitHubUrl("https://github.com/mugmarp/HampVid/releases/tag/v1.1.0?ref=fake#x")
        )
        assertEquals(fallback, AppUpdateLogic.sanitizeGitHubUrl(""))
        assertEquals(fallback, AppUpdateLogic.sanitizeGitHubUrl(null))

        val cleaned = AppUpdateLogic.formatReleaseNotesPlainText(
            """
            ### What's New
            - **SponsorBlock** support
            * Fixed [player bug](https://evil.example)
            """.trimIndent()
        )
        assertEquals("What's New\n• SponsorBlock support\n• Fixed player bug", cleaned)
    }

    @Test
    fun cooldownAndDateFormatting_behaveCorrectly() {
        val dayMs = AppUpdateLogic.UPDATE_CHECK_COOLDOWN_MS
        assertTrue(AppUpdateLogic.canCheckAutomatically(0L, 1_000_000L))
        assertFalse(AppUpdateLogic.canCheckAutomatically(10_000L, 10_000L + dayMs - 1L))
        assertTrue(AppUpdateLogic.canCheckAutomatically(10_000L, 10_000L + dayMs))
        // Clock rollback safety
        assertTrue(AppUpdateLogic.canCheckAutomatically(50_000L, 10_000L))

        assertEquals("Dec 1, 2026", AppUpdateLogic.formatPublishedDate("2026-12-01T12:34:56Z"))
        assertNull(AppUpdateLogic.formatPublishedDate("not-a-date"))
        assertEquals("Not checked yet", AppUpdateLogic.formatRelativeLastChecked(0L, 50_000L))
        assertEquals("Checked just now", AppUpdateLogic.formatRelativeLastChecked(50_000L, 60_000L))
        assertEquals("Checked 5m ago", AppUpdateLogic.formatRelativeLastChecked(0L + 1L, 300_001L))
    }

    @Test
    fun gitHubReleaseClient_parsesValidDraftAndSanitizesLinksAndHandlesHttpErrors() = runTest {
        val validJson = """
            {
              "tag_name": "v1.2.0",
              "name": "HampVid 1.2.0",
              "body": "Bug fixes and SponsorBlock.",
              "html_url": "https://evil.example/fake.apk",
              "published_at": "2026-12-10T08:00:00Z",
              "draft": false,
              "prerelease": false
            }
        """.trimIndent()
        val parsed = GitHubReleaseClient.parseLatestReleaseJson(validJson)
        assertTrue(parsed is GitHubReleaseFetchResult.Found)
        val rel = (parsed as GitHubReleaseFetchResult.Found).release
        assertEquals("1.2.0", rel.versionName)
        assertEquals(AppUpdateLogic.GITHUB_RELEASES_URL, rel.htmlUrl)

        val draftJson = """{ "tag_name": "v2.0.0", "draft": true }"""
        assertTrue(GitHubReleaseClient.parseLatestReleaseJson(draftJson) is GitHubReleaseFetchResult.NoReleases)

        val nonSemVerJson = """{ "tag_name": "nightly", "name": "Nightly" }"""
        assertTrue(GitHubReleaseClient.parseLatestReleaseJson(nonSemVerJson) is GitHubReleaseFetchResult.Failed)

        var code = 404
        var customPayload: String? = null
        val client = GitHubReleaseClient(
            OkHttpClient.Builder().addInterceptor { chain ->
                val payload = customPayload ?: if (code == 200) validJson else "{}"
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("test")
                    .body(payload.toResponseBody(null))
                    .build()
            }.build()
        )
        assertTrue(client.fetchLatestRelease() is GitHubReleaseFetchResult.NoReleases)
        code = 403
        assertTrue(client.fetchLatestRelease() is GitHubReleaseFetchResult.Failed)
        code = 200
        assertTrue(client.fetchLatestRelease() is GitHubReleaseFetchResult.Found)
        customPayload = "a".repeat((GitHubReleaseClient.MAX_RESPONSE_BYTES + 10L).toInt())
        assertTrue(client.fetchLatestRelease() is GitHubReleaseFetchResult.Failed)
    }

    @Test
    fun sharedPrefsPlaybackPreferences_persistsUpdateCheckPreferences() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sp = context.getSharedPreferences("test_phase9_upd_${System.nanoTime()}", Context.MODE_PRIVATE)
        val writer = SharedPrefsPlaybackPreferences(sp)

        assertTrue(writer.autoCheckUpdates.value)
        assertEquals(0L, writer.lastUpdateCheckAtMs.value)
        assertNull(writer.lastKnownLatestVersion.value)

        writer.setAutoCheckUpdates(false)
        writer.setLastUpdateCheck(123_456_789L, "1.3.0")

        val reloaded = SharedPrefsPlaybackPreferences(sp)
        assertFalse(reloaded.autoCheckUpdates.value)
        assertEquals(123_456_789L, reloaded.lastUpdateCheckAtMs.value)
        assertEquals("1.3.0", reloaded.lastKnownLatestVersion.value)
    }

    @Test
    fun profileSettingsViewModel_respectsCooldownForceAndDoesNotAdvanceOnError() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            var now = 1_000_000_000L
            val prefs = InMemoryPlaybackPreferences()
            val release = AppReleaseInfo(
                tagName = "v1.4.0",
                versionName = "1.4.0",
                title = "HampVid 1.4.0",
                releaseNotes = "Added About refresh.",
                htmlUrl = "https://github.com/mugmarp/HampVid/releases/tag/v1.4.0"
            )
            val fakeApi = FakeReleaseApi(GitHubReleaseFetchResult.Failed("Offline"))
            val libraryRepo = LibraryRepository(db.hampVidDao())
            val innerTube = InnerTubeClient()
            val ytRepo = YouTubeRepository(innerTube, AndroidBotGuardPoTokenProvider(context, innerTube.httpClient))
            val downloadRepo = DownloadRepository(context, ytRepo)
            val api = YouTubeAccountApi(OkHttpClient())
            val authManager = GoogleAuthManager(context, api)
            val syncRepo = YouTubeSyncRepository(authManager, api, libraryRepo)

            val vm = ProfileSettingsViewModel(
                libraryRepository = libraryRepo,
                downloadRepository = downloadRepo,
                youTubeSyncRepository = syncRepo,
                playbackPreferences = prefs,
                releaseApi = fakeApi,
                currentVersionProvider = { "1.0.0" },
                clockMs = { now }
            )

            // Transient error does NOT advance cooldown
            vm.checkForUpdates(force = false)
            advanceUntilIdle()
            assertEquals(1, fakeApi.callCount)
            assertTrue(vm.updateState.value is AppUpdateState.Error)
            assertEquals(0L, prefs.lastUpdateCheckAtMs.value)

            // Succeeds with UpdateAvailable and records cooldown
            fakeApi.result = GitHubReleaseFetchResult.Found(release)
            vm.checkForUpdates(force = false)
            advanceUntilIdle()
            assertEquals(2, fakeApi.callCount)
            assertTrue(vm.updateState.value is AppUpdateState.UpdateAvailable)
            assertEquals(now, prefs.lastUpdateCheckAtMs.value)

            // Within 24h cooldown, auto-check is skipped
            now += 60_000L
            vm.checkForUpdates(force = false)
            advanceUntilIdle()
            assertEquals(2, fakeApi.callCount)

            // Manual force bypasses cooldown
            fakeApi.result = GitHubReleaseFetchResult.NoReleases
            vm.checkForUpdates(force = true)
            advanceUntilIdle()
            assertEquals(3, fakeApi.callCount)
            assertTrue(vm.updateState.value is AppUpdateState.UpToDate)
        } finally {
            Dispatchers.resetMain()
            db.close()
        }
    }

    @Test
    fun settingsAboutScreen_showsReleaseNotesSheetWhenUpdateAvailable() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefs = InMemoryPlaybackPreferences(initialSponsorBlockEnabled = true)
            val release = AppReleaseInfo(
                tagName = "v2.0.0",
                versionName = "2.0.0",
                title = "HampVid 2.0",
                releaseNotes = "Major reliability improvements.",
                htmlUrl = "https://github.com/mugmarp/HampVid/releases/tag/v2.0.0",
                publishedAt = "2026-12-15T10:00:00Z"
            )
            val fakeApi = FakeReleaseApi(GitHubReleaseFetchResult.Found(release))
            val libraryRepo = LibraryRepository(db.hampVidDao())
            val innerTube = InnerTubeClient()
            val ytRepo = YouTubeRepository(innerTube, AndroidBotGuardPoTokenProvider(context, innerTube.httpClient))
            val downloadRepo = DownloadRepository(context, ytRepo)
            val api = YouTubeAccountApi(OkHttpClient())
            val authManager = GoogleAuthManager(context, api)
            val syncRepo = YouTubeSyncRepository(authManager, api, libraryRepo)

            val vm = ProfileSettingsViewModel(
                libraryRepository = libraryRepo,
                downloadRepository = downloadRepo,
                youTubeSyncRepository = syncRepo,
                playbackPreferences = prefs,
                releaseApi = fakeApi,
                currentVersionProvider = { "1.0.0" }
            )

            composeRule.setContent {
                HampVidTheme {
                    SettingsAboutScreen(viewModel = vm, onBack = {})
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                vm.updateState.value is AppUpdateState.UpdateAvailable
            }

            composeRule.onNodeWithTag("settings_about_check_updates_row")
                .assertIsDisplayed()
                .performClick()

            composeRule.onNodeWithTag("about_release_notes_sheet").assertIsDisplayed()
            composeRule.onNodeWithText("Major reliability improvements.").assertIsDisplayed()
            composeRule.onNodeWithTag("about_release_recheck_button").assertIsDisplayed()
            composeRule.onNodeWithTag("about_open_release_button").assertIsDisplayed()
            composeRule.onNodeWithTag("about_release_close_button")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasTestTag("about_release_notes_sheet")).fetchSemanticsNodes().isEmpty()
            }

            // Toggle auto-check off
            composeRule.onNode(hasScrollAction())
                .performScrollToNode(hasTestTag("settings_about_auto_check_switch"))
            composeRule.onNodeWithTag("settings_about_auto_check_switch")
                .performSemanticsAction(SemanticsActions.OnClick)
            assertFalse(vm.autoCheckUpdates.value)
        } finally {
            db.close()
        }
    }
}
