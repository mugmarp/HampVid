package com.hamp.vid.ui.theme

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.data.AppThemeMode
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
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.settings.SettingsAppearanceScreen
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Phase6ThemeModeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveDarkTheme_honorsSystemLightAndDarkModes() {
        assertTrue(resolveDarkTheme(AppThemeMode.SYSTEM, systemInDarkTheme = true))
        assertFalse(resolveDarkTheme(AppThemeMode.SYSTEM, systemInDarkTheme = false))
        assertFalse(resolveDarkTheme(AppThemeMode.LIGHT, systemInDarkTheme = true))
        assertTrue(resolveDarkTheme(AppThemeMode.DARK, systemInDarkTheme = false))
    }

    @Test
    fun appThemeMode_fromKeyFallsBackToSystem() {
        assertEquals(AppThemeMode.SYSTEM, AppThemeMode.fromKey(null))
        assertEquals(AppThemeMode.SYSTEM, AppThemeMode.fromKey("unknown"))
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.fromKey("light"))
        assertEquals(AppThemeMode.DARK, AppThemeMode.fromKey("DARK"))
    }

    @Test
    fun sharedPrefsPlaybackPreferences_persistsThemeMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefsName = "test_theme_prefs_${System.nanoTime()}"
        val sp = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val writer = SharedPrefsPlaybackPreferences(sp)
        assertEquals(AppThemeMode.SYSTEM, writer.themeMode.value)

        writer.setThemeMode(AppThemeMode.LIGHT)
        val reloaded = SharedPrefsPlaybackPreferences(sp)
        assertEquals(AppThemeMode.LIGHT, reloaded.themeMode.value)
    }

    @Test
    fun settingsAppearanceScreen_switchesThemeModeAndUpdatesPreview() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, HampVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val sp = context.getSharedPreferences("ui_theme_test_${System.nanoTime()}", Context.MODE_PRIVATE)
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
                val mode by vm.themeMode.collectAsState()
                HampVidTheme(themeMode = mode, darkTheme = resolveDarkTheme(mode, systemInDarkTheme = true)) {
                    SettingsAppearanceScreen(viewModel = vm, onBack = {})
                }
            }

            composeRule.onNodeWithTag("settings_theme_option_system").assertIsDisplayed().assertIsSelected()
            composeRule.onNodeWithText("Currently showing dark surfaces").assertIsDisplayed()
            composeRule.onNode(androidx.compose.ui.test.hasScrollAction())
                .performScrollToNode(androidx.compose.ui.test.hasTestTag("settings_theme_option_light"))
            composeRule.onNodeWithTag("settings_theme_option_light").performClick()
            assertEquals(AppThemeMode.LIGHT, vm.themeMode.value)
            composeRule.onNodeWithTag("settings_theme_option_light").assertIsSelected()
            composeRule.onNodeWithText("Currently showing light surfaces").assertIsDisplayed()
            composeRule.onNode(androidx.compose.ui.test.hasScrollAction())
                .performScrollToNode(androidx.compose.ui.test.hasTestTag("settings_theme_option_dark"))
            composeRule.onNodeWithTag("settings_theme_option_dark").performClick()
            assertEquals(AppThemeMode.DARK, vm.themeMode.value)
            composeRule.onNodeWithTag("settings_theme_option_dark").assertIsSelected()
            composeRule.onNodeWithText("Currently showing dark surfaces").assertIsDisplayed()
        } finally {
            db.close()
        }
    }
}
