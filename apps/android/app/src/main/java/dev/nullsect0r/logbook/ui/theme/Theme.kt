package dev.nullsect0r.logbook.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.nullsect0r.logbook.R

val PlexSans = FontFamily(
    Font(R.font.ibm_plex_sans_400, FontWeight.Normal),
    Font(R.font.ibm_plex_sans_500, FontWeight.Medium),
    Font(R.font.ibm_plex_sans_600, FontWeight.SemiBold),
)
/** Readings and numbers: tabular by design. */
val PlexMono = FontFamily(
    Font(R.font.ibm_plex_mono_400, FontWeight.Normal),
    Font(R.font.ibm_plex_mono_500, FontWeight.Medium),
)

val LocalPalette = staticCompositionLocalOf { Tokens.Light }
val LocalMinTouch = staticCompositionLocalOf { Tokens.MinTouchNormal }
val LocalLargeText = staticCompositionLocalOf { false }

/** The web's large text is 125% (src/app/globals.css `data-text="large"`). */
const val LARGE_TEXT_SCALE = 1.25f

/** Type scale from the web app: 12 label · 14 meta · 16 body · 20 · 24 · 32 · 56 odometer hero. */
private fun typography(scale: Float) = Typography(
    displayLarge = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.Medium, fontSize = (56 * scale).sp, lineHeight = (60 * scale).sp, letterSpacing = (-0.02).em),
    headlineMedium = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = (24 * scale).sp, lineHeight = (30 * scale).sp, letterSpacing = (-0.01).em),
    titleLarge = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = (20 * scale).sp, lineHeight = (26 * scale).sp),
    titleMedium = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.Medium, fontSize = (16 * scale).sp, lineHeight = (22 * scale).sp),
    bodyLarge = TextStyle(fontFamily = PlexSans, fontSize = (16 * scale).sp, lineHeight = (25 * scale).sp),
    bodyMedium = TextStyle(fontFamily = PlexSans, fontSize = (14 * scale).sp, lineHeight = (21 * scale).sp),
    labelLarge = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.Medium, fontSize = (15 * scale).sp, lineHeight = (20 * scale).sp),
    labelSmall = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.Medium, fontSize = (12 * scale).sp, lineHeight = (16 * scale).sp, letterSpacing = 0.06.em),
)

object Type {
    @Composable fun reading(): TextStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = PlexMono, fontWeight = FontWeight.Medium)
    @Composable fun readingSmall(): TextStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = PlexMono)
}

val Square = RoundedCornerShape(Tokens.Radius)

@Composable
fun LogbookTheme(largeText: Boolean = false, dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val p = when {
        dark && largeText -> Tokens.DarkLarge
        dark -> Tokens.Dark
        largeText -> Tokens.LightLarge
        else -> Tokens.Light
    }
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = p.signal, onPrimary = p.onSignal, secondary = p.ink, onSecondary = p.paper,
        background = p.paper, onBackground = p.ink, surface = p.paper, onSurface = p.ink,
        surfaceVariant = p.raised, onSurfaceVariant = p.muted, surfaceContainer = p.raised,
        surfaceContainerHigh = p.raised, surfaceContainerLow = p.paper, surfaceContainerHighest = p.raised,
        outline = p.rule, outlineVariant = p.rule, error = p.error, tertiary = p.signal,
        primaryContainer = p.raised, onPrimaryContainer = p.ink, secondaryContainer = p.rule, onSecondaryContainer = p.ink,
    )
    CompositionLocalProvider(
        LocalPalette provides p, LocalLargeText provides largeText,
        LocalMinTouch provides if (largeText) Tokens.MinTouchLarge else Tokens.MinTouchNormal,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = typography(if (largeText) LARGE_TEXT_SCALE else 1f),
            shapes = Shapes(Square, Square, Square, Square, Square),
            content = content,
        )
    }
}
