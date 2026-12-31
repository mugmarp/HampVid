package com.hamp.vid.ui.profile

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import com.hamp.vid.ui.navigation.ProfileRoute
import com.hamp.vid.ui.navigation.SettingsAppearanceRoute
import com.hamp.vid.ui.navigation.SettingsGraph
import com.hamp.vid.ui.navigation.SettingsPlaybackRoute
import com.hamp.vid.ui.navigation.SettingsRoute
import com.hamp.vid.ui.navigation.SettingsSponsorBlockRoute
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsGraphNavigationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `direct navigation from Profile to nested SettingsGraph children resolves parent back stack entry`() {
        var resolvedParentIds = mutableMapOf<String, String>()

        composeRule.setContent {
            val navController = rememberNavController()

            @Composable
            fun resolveParent(entry: NavBackStackEntry): NavBackStackEntry =
                remember(entry) { navController.getBackStackEntry<SettingsGraph>() }

            NavHost(navController = navController, startDestination = ProfileRoute) {
                composable<ProfileRoute> {
                    androidx.compose.foundation.layout.Column {
                        Button(
                            onClick = { navController.navigate(SettingsAppearanceRoute) },
                            modifier = Modifier.testTag("open_appearance")
                        ) { Text("Appearance") }
                        Button(
                            onClick = { navController.navigate(SettingsPlaybackRoute) },
                            modifier = Modifier.testTag("open_playback")
                        ) { Text("Playback") }
                        Button(
                            onClick = { navController.navigate(SettingsSponsorBlockRoute) },
                            modifier = Modifier.testTag("open_sponsorblock")
                        ) { Text("SponsorBlock") }
                    }
                }
                navigation<SettingsGraph>(startDestination = SettingsRoute) {
                    composable<SettingsRoute> { Text("Settings Root") }
                    composable<SettingsAppearanceRoute> { entry ->
                        resolvedParentIds["appearance"] = resolveParent(entry).id
                        Button(
                            onClick = { navController.popBackStack() },
                            modifier = Modifier.testTag("back_button")
                        ) { Text("Appearance Child") }
                    }
                    composable<SettingsPlaybackRoute> { entry ->
                        resolvedParentIds["playback"] = resolveParent(entry).id
                        Button(
                            onClick = { navController.popBackStack() },
                            modifier = Modifier.testTag("back_button")
                        ) { Text("Playback Child") }
                    }
                    composable<SettingsSponsorBlockRoute> { entry ->
                        resolvedParentIds["sponsorblock"] = resolveParent(entry).id
                        Button(
                            onClick = { navController.popBackStack() },
                            modifier = Modifier.testTag("back_button")
                        ) { Text("SponsorBlock Child") }
                    }
                }
            }
        }

        val targets = listOf(
            "open_appearance" to "appearance",
            "open_playback" to "playback",
            "open_sponsorblock" to "sponsorblock"
        )

        targets.forEach { (buttonTag, key) ->
            composeRule.onNodeWithTag(buttonTag).performClick()
            composeRule.waitForIdle()
            assertNotNull("Expected SettingsGraph parent entry for $key", resolvedParentIds[key])
            composeRule.onNodeWithTag("back_button").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("open_appearance").assertIsDisplayed()
        }
    }
}
