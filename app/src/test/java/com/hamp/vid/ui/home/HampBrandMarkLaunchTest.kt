package com.hamp.vid.ui.home

import androidx.compose.ui.test.junit4.createComposeRule
import com.hamp.vid.ui.theme.HampVidTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HampBrandMarkLaunchTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun hampBrandMark_rendersWithoutCrashing() {
        composeRule.setContent {
            HampVidTheme {
                HampBrandMark(size = 26)
            }
        }
        composeRule.waitForIdle()
    }
}
