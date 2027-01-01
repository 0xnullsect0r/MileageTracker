package dev.nullsect0r.logbook.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The web app's tokens (src/app/globals.css, PLAN §3). The only place colours, fonts and radii
 * are defined; scripts/check-style.sh fails the build if app code defines its own.
 */
data class Palette(
    val paper: Color,
    val raised: Color,
    val ink: Color,
    val muted: Color,
    val rule: Color,
    /** Accent for text and outlines (AA on paper). */
    val signal: Color,
    /** Large fills only, never text. */
    val signalBright: Color,
    val onSignal: Color,
    val business: Color,
    val personal: Color,
    val gas: Color,
    val service: Color,
    val info: Color,
    val error: Color,
)

object Tokens {
    val Light = Palette(
        paper = Color(0xFFF7F5F0), raised = Color(0xFFFFFFFF), ink = Color(0xFF16191D), muted = Color(0xFF585349),
        rule = Color(0xFFD7D2C7), signal = Color(0xFFA0530A), signalBright = Color(0xFFE8920B), onSignal = Color(0xFFFFFFFF),
        business = Color(0xFF1F6FB2), personal = Color(0xFF2E7D4F), gas = Color(0xFFA0530A), service = Color(0xFF3E6E6E),
        info = Color(0xFF6B6558), error = Color(0xFFA3261B),
    )
    val Dark = Palette(
        paper = Color(0xFF15171A), raised = Color(0xFF1E2124), ink = Color(0xFFEDE9E0), muted = Color(0xFFB3AC9F),
        rule = Color(0xFF34373B), signal = Color(0xFFF2A93C), signalBright = Color(0xFFF2A93C), onSignal = Color(0xFF15171A),
        business = Color(0xFF6FA8DC), personal = Color(0xFF6DBE8C), gas = Color(0xFFF2A93C), service = Color(0xFF7FB0B0),
        info = Color(0xFFB3AC9F), error = Color(0xFFF08A7E),
    )

    /** Large text (the web's `data-text="large"`): secondary text moves closer to ink. */
    val LightLarge = Light.copy(muted = Color(0xFF45413A))
    val DarkLarge = Dark.copy(muted = Color(0xFFC4BCAE))

    val Radius = 2.dp
    val Gutter = 20.dp
    val RowGap = 12.dp
    /** Tap targets never below this; larger with large text. */
    val MinTouch: Dp @Composable get() = LocalMinTouch.current
    val MinTouchNormal = 48.dp
    val MinTouchLarge = 56.dp
}
