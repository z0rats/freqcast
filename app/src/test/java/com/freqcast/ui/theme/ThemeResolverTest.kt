package com.freqcast.ui.theme

import android.content.res.Configuration
import androidx.compose.ui.graphics.Color
import com.freqcast.ui.playback.SettingsStore
import com.freqcast.widget.widgetColors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ThemeResolverTest {
    @After
    fun resetStoredTheme() {
        val store = SettingsStore(RuntimeEnvironment.getApplication())
        store.themePaletteKey = ThemePaletteId.Amber.storageKey
        store.themeModeKey = ThemeMode.Dark.storageKey
        ThemePreferences.resetForTests()
    }

    @Test
    fun `amber dark matches the original always-dark palette`() {
        val colors = resolveTheme(ThemePreference(), systemIsDark = true)
        assertEquals(Color(0xFFFFAF5F), colors.accent)
        assertEquals(Color(0xFFFFB870), colors.scheme.primary)
        assertEquals(Color(0xFF4A2800), colors.scheme.onPrimary)
        assertEquals(Color(0xFF291E17), colors.gradientStart)
        assertEquals(Color(0xFF463124), colors.gradientMid)
        assertEquals(Color(0xFF6A4629), colors.gradientEnd)
        assertEquals(Color(0xFFFFF6EC), colors.textPrimary)
        assertEquals(Color(0xB3FFDFBF), colors.textHint)
        assertEquals(Color(0xE6291E17), colors.cardSurface)
        assertEquals(Color(0xFF241A15), colors.scheme.surface)
        assertEquals(colors.scheme.surface, colors.scheme.surfaceContainer)
        assertEquals(Color.Black.copy(alpha = 0.35f), colors.scrim)
        assertEquals(false, colors.appearanceLightSystemBars)
    }

    @Test
    fun `night keeps the amber accent and darkens the surfaces`() {
        val amber = ThemePalettes.amber.dark
        val night = ThemePalettes.night.dark
        assertEquals(amber.accent, night.accent)
        assertNotEquals(amber.gradientStart, night.gradientStart)
        assertNotEquals(amber.scheme.surface, night.scheme.surface)
        assertEquals(night.scheme.surface, night.scheme.surfaceContainer)
        assertNotEquals(amber.scheme.surfaceContainer, night.scheme.surfaceContainer)
    }

    @Test
    fun `every dark palette keeps accent text and the switch thumb readable`() {
        ThemePaletteId.entries.forEach { id ->
            val colors = ThemePalettes.get(id).dark
            assertNotEquals(colors.accent, colors.scheme.primary)
            assertNotEquals(colors.accent, colors.textPrimary)
            assertTrue(
                "$id accent on card",
                contrast(colors.accent, colors.cardSurface.copy(alpha = 1f)) >= 4.5,
            )
            assertTrue(
                "$id text on card",
                contrast(colors.textPrimary, colors.cardSurface.copy(alpha = 1f)) >= 4.5,
            )
            assertTrue(
                "$id thumb on track",
                contrast(colors.textPrimary, colors.accent) >= 1.5,
            )
            assertTrue("$id thumb lighter than track", luminance(colors.textPrimary) > luminance(colors.accent))
        }
    }

    @Test
    fun `a missing light column resolves to that palette's dark column`() {
        ThemePaletteId.entries.forEach { id ->
            val preference = ThemePreference(mode = ThemeMode.Light, palette = id)
            assertEquals(ThemePalettes.get(id).dark, resolveTheme(preference, systemIsDark = true))
            assertEquals(ThemePalettes.get(id).dark, resolveTheme(preference, systemIsDark = false))
        }
        val system = ThemePreference(mode = ThemeMode.System, palette = ThemePaletteId.Sea)
        assertEquals(ThemePalettes.sea.dark, resolveTheme(system, systemIsDark = false))
        assertEquals(ThemePalettes.sea.dark, resolveTheme(system, systemIsDark = true))
    }

    @Test
    fun `system mode follows the night flag once a light column exists`() {
        val dark = ThemePalettes.amber.dark
        val light = ThemePalettes.sea.dark.copy(appearanceLightSystemBars = true)
        val palette = ThemePalette(ThemePaletteId.Sea, dark = dark, light = light)

        assertEquals(false, prefersLightColumn(ThemeMode.Dark, systemIsDark = false))
        assertEquals(true, prefersLightColumn(ThemeMode.Light, systemIsDark = true))
        assertEquals(false, prefersLightColumn(ThemeMode.System, systemIsDark = true))
        assertEquals(true, prefersLightColumn(ThemeMode.System, systemIsDark = false))

        assertEquals(dark, resolveTheme(palette, ThemeMode.System, systemIsDark = true))
        assertEquals(light, resolveTheme(palette, ThemeMode.System, systemIsDark = false))
        assertEquals(dark, resolveTheme(palette, ThemeMode.Dark, systemIsDark = false))
        assertEquals(light, resolveTheme(palette, ThemeMode.Light, systemIsDark = true))
    }

    @Test
    fun `night mode bit matches Compose and the widget reads the stored palette`() {
        assertEquals(true, isNightMode(Configuration.UI_MODE_NIGHT_YES))
        assertEquals(false, isNightMode(Configuration.UI_MODE_NIGHT_NO))
        assertEquals(false, isNightMode(Configuration.UI_MODE_NIGHT_UNDEFINED))

        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        store.themePaletteKey = ThemePaletteId.Pine.storageKey
        store.themeModeKey = ThemeMode.Dark.storageKey
        assertEquals(ThemePaletteId.Pine, store.themePreference().palette)
        assertEquals(ThemePalettes.pine.dark.gradientStart, widgetColors(context).gradientStart)
        assertEquals(ThemePalettes.pine.dark.textPrimary, widgetColors(context).textPrimary)
        assertEquals(ThemePalettes.pine.dark.textHint, widgetColors(context).textHint)
    }

    @Test
    fun `unknown stored keys fall back to dark amber`() {
        assertEquals(ThemePaletteId.Amber, ThemePaletteId.fromStorage(null))
        assertEquals(ThemePaletteId.Amber, ThemePaletteId.fromStorage("nope"))
        assertEquals(ThemeMode.Dark, ThemeMode.fromStorage(null))
        assertEquals(ThemeMode.Dark, ThemeMode.fromStorage("sepia"))
        val colors = resolveTheme(ThemePreference(ThemeMode.Dark, ThemePaletteId.Amber), systemIsDark = false)
        assertEquals(ThemePalettes.amber.dark, colors)
    }

    @Test
    fun `settings store roundtrips palette and mode keys`() {
        val store = SettingsStore(RuntimeEnvironment.getApplication())
        store.themePaletteKey = ThemePaletteId.Pine.storageKey
        store.themeModeKey = ThemeMode.System.storageKey
        val reread = SettingsStore(RuntimeEnvironment.getApplication())
        assertEquals("pine", reread.themePaletteKey)
        assertEquals("system", reread.themeModeKey)
        assertEquals(ThemePaletteId.Pine, ThemePaletteId.fromStorage(reread.themePaletteKey))
        assertEquals(ThemeMode.System, ThemeMode.fromStorage(reread.themeModeKey))
    }
}

private fun contrast(
    foreground: Color,
    background: Color,
): Double {
    val lighter = max(luminance(foreground), luminance(background))
    val darker = min(luminance(foreground), luminance(background))
    return (lighter + 0.05) / (darker + 0.05)
}

private fun luminance(color: Color): Double {
    fun channel(value: Float): Double {
        val s = value.toDouble()
        return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
}
