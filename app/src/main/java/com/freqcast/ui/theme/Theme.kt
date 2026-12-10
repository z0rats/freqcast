package com.freqcast.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.freqcast.ui.playback.SettingsStore

@Composable
fun FreqcastTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore(context.applicationContext) }
    val stored = remember(store) { store.themePreference() }
    val revision by ThemePreferences.revision.collectAsState()
    val published by ThemePreferences.preference.collectAsState()
    val preference = if (revision == 0) stored else published
    val systemDark = isNightMode(LocalConfiguration.current.uiMode)
    val colors = remember(preference, systemDark) { resolveTheme(preference, systemDark) }

    val view = LocalView.current
    if (!view.isInEditMode) {
        @Suppress("DEPRECATION")
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = colors.scheme.surface.toArgb()
            window.navigationBarColor = colors.scheme.surface.toArgb()
            val insets = WindowCompat.getInsetsController(window, view)
            insets.isAppearanceLightStatusBars = colors.appearanceLightSystemBars
            insets.isAppearanceLightNavigationBars = colors.appearanceLightSystemBars
        }
    }

    CompositionLocalProvider(LocalFreqcastColors provides colors) {
        MaterialTheme(
            colorScheme = colors.scheme,
            typography = Typography,
            shapes = AppShapes,
            content = content,
        )
    }
}
