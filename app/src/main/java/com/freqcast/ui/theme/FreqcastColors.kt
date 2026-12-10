package com.freqcast.ui.theme

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.freqcast.R
import com.freqcast.ui.playback.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Every color a screen is allowed to paint with. Names are roles, not "dark amber":
 * the same shape will hold a light column later (ADR-0066).
 */
data class FreqcastColors(
    val scheme: ColorScheme,
    val accent: Color,
    val cardSurface: Color,
    val cardSurfaceActive: Color,
    val cardBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textHint: Color,
    val gradientStart: Color,
    val gradientMid: Color,
    val gradientEnd: Color,
    val scrim: Color,
    val appearanceLightSystemBars: Boolean,
)

data class ThemePalette(
    val id: ThemePaletteId,
    val dark: FreqcastColors,
    val light: FreqcastColors? = null,
)

enum class ThemePaletteId(
    val storageKey: String,
    @StringRes val labelRes: Int,
) {
    Amber("amber", R.string.settings_theme_amber),
    Night("night", R.string.settings_theme_night),
    Sea("sea", R.string.settings_theme_sea),
    Pine("pine", R.string.settings_theme_pine),
    Violet("violet", R.string.settings_theme_violet),
    Rose("rose", R.string.settings_theme_rose),
    ;

    companion object {
        fun fromStorage(value: String?): ThemePaletteId = entries.firstOrNull { it.storageKey == value } ?: Amber
    }
}

enum class ThemeMode(
    val storageKey: String,
) {
    Dark("dark"),
    Light("light"),
    System("system"),
    ;

    companion object {
        fun fromStorage(value: String?): ThemeMode = entries.firstOrNull { it.storageKey == value } ?: Dark
    }
}

data class ThemePreference(
    val mode: ThemeMode = ThemeMode.Dark,
    val palette: ThemePaletteId = ThemePaletteId.Amber,
)

/**
 * What the user picked. [resolveTheme] turns this plus the system night flag into [FreqcastColors].
 * Screens never read the system flag themselves.
 */
object ThemePreferences {
    val preference = MutableStateFlow(ThemePreference())

    /**
     * Zero until the first [publish]. [FreqcastTheme] paints the value it just read from disk
     * while this is still zero, so the first frame does not flash the default amber.
     */
    val revision = MutableStateFlow(0)

    fun publish(value: ThemePreference) {
        preference.value = value
        revision.value = revision.value + 1
    }

    /** Test hook. Production code publishes; tests put the process back to "nothing published yet". */
    fun resetForTests() {
        preference.value = ThemePreference()
        revision.value = 0
    }
}

fun SettingsStore.themePreference(): ThemePreference =
    ThemePreference(
        mode = ThemeMode.fromStorage(themeModeKey),
        palette = ThemePaletteId.fromStorage(themePaletteKey),
    )

/** Same bit [androidx.compose.foundation.isSystemInDarkTheme] reads: only [Configuration.UI_MODE_NIGHT_YES] is dark. */
fun isNightMode(uiMode: Int): Boolean = (uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

val LocalFreqcastColors = staticCompositionLocalOf { ThemePalettes.amber.dark }

/**
 * [systemIsDark] is consulted only for [ThemeMode.System]. A palette with no light column
 * resolves to its dark column, so a stored `light` mode stays readable until that column exists.
 */
fun resolveTheme(
    preference: ThemePreference,
    systemIsDark: Boolean,
): FreqcastColors = resolveTheme(ThemePalettes.get(preference.palette), preference.mode, systemIsDark)

internal fun resolveTheme(
    palette: ThemePalette,
    mode: ThemeMode,
    systemIsDark: Boolean,
): FreqcastColors {
    val wantLight = prefersLightColumn(mode, systemIsDark)
    return if (wantLight) palette.light ?: palette.dark else palette.dark
}

internal fun prefersLightColumn(
    mode: ThemeMode,
    systemIsDark: Boolean,
): Boolean =
    when (mode) {
        ThemeMode.Dark -> false
        ThemeMode.Light -> true
        ThemeMode.System -> !systemIsDark
    }
