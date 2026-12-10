package com.freqcast.ui.theme

import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable

/**
 * Checked track is [glass_accent] and the thumb is [text_primary]. Material's default track
 * uses `primary`, which sits too close to the accent and hides the thumb.
 */
@Composable
fun freqcastSwitchColors(): SwitchColors =
    SwitchDefaults.colors(
        checkedThumbColor = text_primary,
        checkedTrackColor = glass_accent,
        uncheckedThumbColor = text_hint,
        uncheckedTrackColor = card_surface,
        uncheckedBorderColor = card_border,
    )
