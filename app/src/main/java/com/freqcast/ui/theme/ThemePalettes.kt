package com.freqcast.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Hand-authored dark columns. [ThemePalette.light] stays null until a light theme is designed;
 * [resolveTheme] falls back to [ThemePalette.dark] in that case (ADR-0066).
 * Amber matches the previous always-dark palette exactly.
 */
object ThemePalettes {
    val amber = ThemePalette(ThemePaletteId.Amber, dark = amberDark())
    val night = ThemePalette(ThemePaletteId.Night, dark = nightDark(amber.dark))
    val sea = ThemePalette(ThemePaletteId.Sea, dark = seaDark())
    val pine = ThemePalette(ThemePaletteId.Pine, dark = pineDark())
    val violet = ThemePalette(ThemePaletteId.Violet, dark = violetDark())
    val rose = ThemePalette(ThemePaletteId.Rose, dark = roseDark())

    fun get(id: ThemePaletteId): ThemePalette = byId.getValue(id)

    private val byId = listOf(amber, night, sea, pine, violet, rose).associateBy { it.id }
}

private val sharedScrim = Color.Black.copy(alpha = 0.35f)

private fun amberDark(): FreqcastColors =
    paletteColors(
        primary = Color(0xFFFFB870),
        onPrimary = Color(0xFF4A2800),
        primaryContainer = Color(0xFF7B4811),
        onPrimaryContainer = Color(0xFFFFDDB3),
        secondary = Color(0xFFFFB4A0),
        onSecondary = Color(0xFF5C1A0D),
        secondaryContainer = Color(0xFF8C3521),
        onSecondaryContainer = Color(0xFFFFDAD1),
        tertiary = Color(0xFFFFD772),
        onTertiary = Color(0xFF3D2E00),
        tertiaryContainer = Color(0xFF6A5200),
        onTertiaryContainer = Color(0xFFFFE08C),
        surface = Color(0xFF241A15),
        onSurface = Color(0xFFECE0D4),
        surfaceVariant = Color(0xFF554637),
        onSurfaceVariant = Color(0xFFD4C4B0),
        accent = Color(0xFFFFAF5F),
        cardSurface = Color(0xE6291E17),
        cardSurfaceActive = Color(0xCC463124),
        cardBorder = Color(0x26FFEDDD),
        textPrimary = Color(0xFFFFF6EC),
        textSecondary = Color(0xE6FFF6EC),
        textHint = Color(0xB3FFDFBF),
        gradientStart = Color(0xFF291E17),
        gradientMid = Color(0xFF463124),
        gradientEnd = Color(0xFF6A4629),
    )

/** Same amber roles as [amberDark], pulled down to near-black surfaces. */
private fun nightDark(amber: FreqcastColors): FreqcastColors =
    amber.copy(
        scheme =
            amber.scheme.withPaletteSurface(
                surface = Color(0xFF100E0C),
                surfaceVariant = Color(0xFF3A322C),
            ),
        cardSurface = Color(0xE6120F0C),
        cardSurfaceActive = Color(0xCC241C16),
        gradientStart = Color(0xFF0C0A09),
        gradientMid = Color(0xFF161210),
        gradientEnd = Color(0xFF261C14),
    )

private fun seaDark(): FreqcastColors =
    paletteColors(
        primary = Color(0xFF9EC4FF),
        onPrimary = Color(0xFF062033),
        primaryContainer = Color(0xFF1B4F86),
        onPrimaryContainer = Color(0xFFD6E6FF),
        secondary = Color(0xFF8AD4EA),
        onSecondary = Color(0xFF00323D),
        secondaryContainer = Color(0xFF1A5566),
        onSecondaryContainer = Color(0xFFC5F1FF),
        tertiary = Color(0xFFA9C2FF),
        onTertiary = Color(0xFF0E2048),
        tertiaryContainer = Color(0xFF2C4578),
        onTertiaryContainer = Color(0xFFDEE7FF),
        surface = Color(0xFF141C26),
        onSurface = Color(0xFFE4EAF2),
        surfaceVariant = Color(0xFF3A4656),
        onSurfaceVariant = Color(0xFFC5D0DE),
        accent = Color(0xFF7EB6FF),
        cardSurface = Color(0xE6141C28),
        cardSurfaceActive = Color(0xCC243246),
        cardBorder = Color(0x26E4EEFF),
        textPrimary = Color(0xFFF3F7FB),
        textSecondary = Color(0xE6F3F7FB),
        textHint = Color(0xB3C5DFFF),
        gradientStart = Color(0xFF121820),
        gradientMid = Color(0xFF1A2C40),
        gradientEnd = Color(0xFF1E4468),
    )

private fun pineDark(): FreqcastColors =
    paletteColors(
        primary = Color(0xFFA6E39A),
        onPrimary = Color(0xFF0C2810),
        primaryContainer = Color(0xFF1E5A28),
        onPrimaryContainer = Color(0xFFD8F5D4),
        secondary = Color(0xFF9AD8C4),
        onSecondary = Color(0xFF053028),
        secondaryContainer = Color(0xFF1A5548),
        onSecondaryContainer = Color(0xFFD2F5EA),
        tertiary = Color(0xFFC6E08A),
        onTertiary = Color(0xFF243000),
        tertiaryContainer = Color(0xFF4A5C14),
        onTertiaryContainer = Color(0xFFE8F5C4),
        surface = Color(0xFF121A14),
        onSurface = Color(0xFFE4F0E6),
        surfaceVariant = Color(0xFF3A4A3C),
        onSurfaceVariant = Color(0xFFC6D8C8),
        accent = Color(0xFF8FDB7A),
        cardSurface = Color(0xE6141C16),
        cardSurfaceActive = Color(0xCC243428),
        cardBorder = Color(0x26E8FFE8),
        textPrimary = Color(0xFFF4FBF4),
        textSecondary = Color(0xE6F4FBF4),
        textHint = Color(0xB3D4F0C4),
        gradientStart = Color(0xFF101812),
        gradientMid = Color(0xFF1A3020),
        gradientEnd = Color(0xFF245C32),
    )

private fun violetDark(): FreqcastColors =
    paletteColors(
        primary = Color(0xFFD0B4FF),
        onPrimary = Color(0xFF2A1050),
        primaryContainer = Color(0xFF5A2E90),
        onPrimaryContainer = Color(0xFFE8D8FF),
        secondary = Color(0xFFE0B4E8),
        onSecondary = Color(0xFF3A1844),
        secondaryContainer = Color(0xFF6A3878),
        onSecondaryContainer = Color(0xFFF8DFFF),
        tertiary = Color(0xFFC4C2FF),
        onTertiary = Color(0xFF1A1848),
        tertiaryContainer = Color(0xFF3A3890),
        onTertiaryContainer = Color(0xFFE0E0FF),
        surface = Color(0xFF16141E),
        onSurface = Color(0xFFEAE6F2),
        surfaceVariant = Color(0xFF423E52),
        onSurfaceVariant = Color(0xFFD0C8DE),
        accent = Color(0xFFC4A6FF),
        cardSurface = Color(0xE6181622),
        cardSurfaceActive = Color(0xCC2E2844),
        cardBorder = Color(0x26F0E8FF),
        textPrimary = Color(0xFFF7F4FC),
        textSecondary = Color(0xE6F7F4FC),
        textHint = Color(0xB3DDD0FF),
        gradientStart = Color(0xFF14121C),
        gradientMid = Color(0xFF2A2040),
        gradientEnd = Color(0xFF432E6A),
    )

private fun roseDark(): FreqcastColors =
    paletteColors(
        primary = Color(0xFFFFB0C4),
        onPrimary = Color(0xFF4A1020),
        primaryContainer = Color(0xFF8A3050),
        onPrimaryContainer = Color(0xFFFFD8E2),
        secondary = Color(0xFFFFC0A8),
        onSecondary = Color(0xFF4A2010),
        secondaryContainer = Color(0xFF8A4030),
        onSecondaryContainer = Color(0xFFFFE4D8),
        tertiary = Color(0xFFF0C0E0),
        onTertiary = Color(0xFF401830),
        tertiaryContainer = Color(0xFF783058),
        onTertiaryContainer = Color(0xFFFFD8F0),
        surface = Color(0xFF1C1418),
        onSurface = Color(0xFFF4E6EA),
        surfaceVariant = Color(0xFF524048),
        onSurfaceVariant = Color(0xFFE0C8D0),
        accent = Color(0xFFFF8FB0),
        cardSurface = Color(0xE620161C),
        cardSurfaceActive = Color(0xCC3A2430),
        cardBorder = Color(0x26FFE4EC),
        textPrimary = Color(0xFFFFF5F7),
        textSecondary = Color(0xE6FFF5F7),
        textHint = Color(0xB3FFD0DC),
        gradientStart = Color(0xFF1A1216),
        gradientMid = Color(0xFF3A2030),
        gradientEnd = Color(0xFF5C2844),
    )

private fun paletteColors(
    primary: Color,
    onPrimary: Color,
    primaryContainer: Color,
    onPrimaryContainer: Color,
    secondary: Color,
    onSecondary: Color,
    secondaryContainer: Color,
    onSecondaryContainer: Color,
    tertiary: Color,
    onTertiary: Color,
    tertiaryContainer: Color,
    onTertiaryContainer: Color,
    surface: Color,
    onSurface: Color,
    surfaceVariant: Color,
    onSurfaceVariant: Color,
    accent: Color,
    cardSurface: Color,
    cardSurfaceActive: Color,
    cardBorder: Color,
    textPrimary: Color,
    textSecondary: Color,
    textHint: Color,
    gradientStart: Color,
    gradientMid: Color,
    gradientEnd: Color,
    dark: Boolean = true,
): FreqcastColors {
    val scheme =
        if (dark) {
            darkColorScheme(
                primary = primary,
                onPrimary = onPrimary,
                primaryContainer = primaryContainer,
                onPrimaryContainer = onPrimaryContainer,
                secondary = secondary,
                onSecondary = onSecondary,
                secondaryContainer = secondaryContainer,
                onSecondaryContainer = onSecondaryContainer,
                tertiary = tertiary,
                onTertiary = onTertiary,
                tertiaryContainer = tertiaryContainer,
                onTertiaryContainer = onTertiaryContainer,
                error = Color(0xFFFFB4AB),
                onError = Color(0xFF690005),
                errorContainer = Color(0xFF93000A),
                onErrorContainer = Color(0xFFFFDAD6),
                surface = surface,
                onSurface = onSurface,
                surfaceVariant = surfaceVariant,
                onSurfaceVariant = onSurfaceVariant,
            ).withPaletteSurface(surface, surfaceVariant)
        } else {
            lightColorScheme(
                primary = primary,
                onPrimary = onPrimary,
                primaryContainer = primaryContainer,
                onPrimaryContainer = onPrimaryContainer,
                secondary = secondary,
                onSecondary = onSecondary,
                secondaryContainer = secondaryContainer,
                onSecondaryContainer = onSecondaryContainer,
                tertiary = tertiary,
                onTertiary = onTertiary,
                tertiaryContainer = tertiaryContainer,
                onTertiaryContainer = onTertiaryContainer,
                error = Color(0xFFBA1A1A),
                onError = Color(0xFFFFFFFF),
                errorContainer = Color(0xFFFFDAD6),
                onErrorContainer = Color(0xFF410002),
                surface = surface,
                onSurface = onSurface,
                surfaceVariant = surfaceVariant,
                onSurfaceVariant = onSurfaceVariant,
            ).withPaletteSurface(surface, surfaceVariant)
        }
    return FreqcastColors(
        scheme = scheme,
        accent = accent,
        cardSurface = cardSurface,
        cardSurfaceActive = cardSurfaceActive,
        cardBorder = cardBorder,
        textPrimary = textPrimary,
        textSecondary = textSecondary,
        textHint = textHint,
        gradientStart = gradientStart,
        gradientMid = gradientMid,
        gradientEnd = gradientEnd,
        scrim = sharedScrim,
        appearanceLightSystemBars = !dark,
    )
}

/**
 * Menus and other Material surfaces read `surfaceContainer`, which [darkColorScheme] leaves on the
 * stock neutral unless it is set. Keep every container step on this palette's solid surface.
 */
private fun ColorScheme.withPaletteSurface(
    surface: Color,
    surfaceVariant: Color,
) = copy(
    surface = surface,
    surfaceVariant = surfaceVariant,
    surfaceContainerLowest = surface,
    surfaceContainerLow = surface,
    surfaceContainer = surface,
    surfaceContainerHigh = surface,
    surfaceContainerHighest = surface,
)
