package com.freqcast.ui.theme

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.freqcast.testing.composeHostRuleChain
import com.freqcast.ui.playback.SettingsStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class FreqcastThemeTest {
    private val composeTestRule = createComposeRule()

    @get:Rule
    val ruleChain = composeHostRuleChain(composeTestRule)

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val painted = mutableListOf<Color>()

    @Before
    fun setUp() {
        painted.clear()
        SettingsStore(context).apply {
            themePaletteKey = ThemePaletteId.Sea.storageKey
            themeModeKey = ThemeMode.Dark.storageKey
        }
        ThemePreferences.resetForTests()
    }

    @After
    fun tearDown() {
        SettingsStore(context).apply {
            themePaletteKey = ThemePaletteId.Amber.storageKey
            themeModeKey = ThemeMode.Dark.storageKey
        }
        ThemePreferences.resetForTests()
    }

    @Test
    fun `a cold start paints the stored palette and a later publish repaints the open tree`() {
        composeTestRule.setContent {
            FreqcastTheme {
                AccentProbe { painted += it }
            }
        }
        composeTestRule.onNodeWithTag("accent-probe").assertExists()
        composeTestRule.waitForIdle()
        assertEquals(ThemePalettes.sea.dark.accent, painted.last())

        ThemePreferences.publish(ThemePreference(palette = ThemePaletteId.Amber))
        composeTestRule.waitForIdle()
        assertEquals(ThemePalettes.amber.dark.accent, painted.last())
    }
}

@Composable
private fun AccentProbe(onAccent: (Color) -> Unit) {
    val accent = glass_accent
    SideEffect { onAccent(accent) }
    Box(Modifier.testTag("accent-probe"))
}
