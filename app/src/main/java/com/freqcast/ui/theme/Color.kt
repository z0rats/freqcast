package com.freqcast.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

/**
 * Role tokens for the current [FreqcastColors]. Call sites stay in composable code and
 * follow [LocalFreqcastColors], so a palette change repaints without each screen knowing the id.
 */
val glass_accent: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalFreqcastColors.current.accent

val card_surface: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalFreqcastColors.current.cardSurface

val card_surface_active: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalFreqcastColors.current.cardSurfaceActive

val card_border: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalFreqcastColors.current.cardBorder

val text_primary: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalFreqcastColors.current.textPrimary

val text_secondary: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalFreqcastColors.current.textSecondary

val text_hint: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalFreqcastColors.current.textHint

val background_gradient_start: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalFreqcastColors.current.gradientStart

val background_gradient_mid: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalFreqcastColors.current.gradientMid

val background_gradient_end: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalFreqcastColors.current.gradientEnd

val screen_scrim: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalFreqcastColors.current.scrim
