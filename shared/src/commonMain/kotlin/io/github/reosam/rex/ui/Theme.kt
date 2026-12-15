package io.github.reosam.rex.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

val RexLightColors: ColorScheme = lightColorScheme(
    primary = Color(0xFF3B5F8A),
    onPrimary = Color.White,
    background = Color(0xFFFBFAF7),
    onBackground = Color(0xFF1B1B1A),
    surface = Color(0xFFFBFAF7),
    onSurface = Color(0xFF1B1B1A),
    surfaceVariant = Color(0xFFEDEBE6),
    onSurfaceVariant = Color(0xFF4A4945),
)

val RexDarkColors: ColorScheme = darkColorScheme(
    primary = Color(0xFFA9C7F0),
    onPrimary = Color(0xFF0D2A4A),
    background = Color(0xFF151514),
    onBackground = Color(0xFFE6E4DF),
    surface = Color(0xFF151514),
    onSurface = Color(0xFFE6E4DF),
    surfaceVariant = Color(0xFF2A2A28),
    onSurfaceVariant = Color(0xFFC4C2BC),
)

fun rexColorScheme(darkTheme: Boolean): ColorScheme = if (darkTheme) RexDarkColors else RexLightColors

/**
 * Whether the status and navigation bar icons should be dark (true) or light (false)
 * over [background]. Android draws the bar icons in either near-black or white; this picks
 * whichever contrasts with the app's own background, so the clock and battery stay readable.
 */
fun useDarkSystemBarIcons(background: Color): Boolean = background.luminance() > 0.5f

/** Contrast ratio between two colours, as defined by WCAG (1 to 21). */
fun contrastRatio(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    val hi = maxOf(la, lb)
    val lo = minOf(la, lb)
    return (hi + 0.05f) / (lo + 0.05f)
}

/** The app's theme. Follows the system's light or dark setting unless told otherwise. */
@Composable
fun RexTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = rexColorScheme(darkTheme), content = content)
}
