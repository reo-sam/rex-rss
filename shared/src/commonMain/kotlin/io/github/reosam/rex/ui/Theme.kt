package io.github.reosam.rex.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/** The seven themes of the spec's Appearance section, in the order Settings and the `Aa` sheet list them. */
enum class ThemeChoice(val key: String, val label: String) {
    System("system", "Follow system"),
    Light("light", "Light"),
    Dark("dark", "Dark"),
    Black("black", "Black"),
    Sepia("sepia", "Sepia"),
    GruvboxLight("gruvbox-light", "Gruvbox Light"),
    GruvboxDark("gruvbox-dark", "Gruvbox Dark");

    /** The palette drawn: Follow system picks Light or Dark with the phone. */
    fun palette(systemDark: Boolean): RexPalette = when (this) {
        System -> if (systemDark) DarkPalette else LightPalette
        Light -> LightPalette
        Dark -> DarkPalette
        Black -> BlackPalette
        Sepia -> SepiaPalette
        GruvboxLight -> GruvboxLightPalette
        GruvboxDark -> GruvboxDarkPalette
    }

    companion object {
        fun decode(key: String?): ThemeChoice = entries.firstOrNull { it.key == key } ?: System
    }
}

/** One theme's colours: the app's screens (a Material colour scheme) and the reader page. */
class RexPalette(val name: String, val isDark: Boolean, val scheme: ColorScheme, val reader: ReaderColors) {
    val background: Color get() = scheme.background
}

/**
 * A Material scheme from a theme's few colours. Every surface Material draws (bars, sheets, menus,
 * cards) is the background shaded slightly toward the text, so no stock purple or grey shows through.
 */
private fun scheme(dark: Boolean, bg: Long, fg: Long, muted: Long, primary: Long, onPrimary: Long, error: Long): ColorScheme {
    val b = Color(bg); val f = Color(fg); val m = Color(muted); val p = Color(primary)
    fun shade(t: Float) = lerp(b, f, t)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = p, onPrimary = Color(onPrimary),
        primaryContainer = shade(0.14f), onPrimaryContainer = f,
        secondary = p, onSecondary = Color(onPrimary),
        secondaryContainer = shade(0.14f), onSecondaryContainer = f,
        tertiary = p, onTertiary = Color(onPrimary),
        background = b, onBackground = f,
        surface = b, onSurface = f,
        surfaceVariant = shade(0.08f), onSurfaceVariant = m,
        surfaceTint = p,
        inverseSurface = f, inverseOnSurface = b, inversePrimary = b,
        outline = shade(0.45f), outlineVariant = shade(0.18f),
        surfaceBright = shade(0.06f), surfaceDim = b,
        surfaceContainerLowest = b, surfaceContainerLow = shade(0.03f), surfaceContainer = shade(0.05f),
        surfaceContainerHigh = shade(0.08f), surfaceContainerHighest = shade(0.11f),
        error = Color(error), onError = b,
    )
}

private fun hex(c: Long): String = "#" + (c and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()

private fun palette(
    name: String, dark: Boolean, bg: Long, fg: Long, muted: Long, link: Long, rule: Long,
    primary: Long = link, onPrimary: Long = bg, error: Long, readerMuted: Long = muted,
) = RexPalette(
    name, dark,
    scheme(dark, bg, fg, muted, primary, onPrimary, error),
    ReaderColors(hex(bg), hex(fg), hex(readerMuted), hex(link), hex(rule)),
)

val LightPalette = palette("Light", false, bg = 0xFFFBFAF7, fg = 0xFF1B1B1A, muted = 0xFF4A4945,
    link = 0xFF2F5C93, rule = 0xFFE2DFD8, primary = 0xFF3B5F8A, onPrimary = 0xFFFFFFFF, error = 0xFFB3261E,
    readerMuted = 0xFF5F5E59)
val DarkPalette = palette("Dark", true, bg = 0xFF151514, fg = 0xFFE6E4DF, muted = 0xFFC4C2BC,
    link = 0xFFA9C7F0, rule = 0xFF33332F, onPrimary = 0xFF0D2A4A, error = 0xFFF2B8B5,
    readerMuted = 0xFFA8A6A0)
val BlackPalette = palette("Black", true, bg = 0xFF000000, fg = 0xFFDEDCD6, muted = 0xFFA8A6A0,
    link = 0xFF9DBFEC, rule = 0xFF2A2A28, error = 0xFFF2B8B5)
val SepiaPalette = palette("Sepia", false, bg = 0xFFF4ECD8, fg = 0xFF3B2F21, muted = 0xFF5E4F3B,
    link = 0xFF7A4510, rule = 0xFFE0D3B6, onPrimary = 0xFFFFF8EA, error = 0xFF9D2A1C)

// Gruvbox, by Pavel Pertsev (MIT licence): https://github.com/morhetz/gruvbox, its published palette.
// Light: bg0 #fbf1c7, fg1 #3c3836, fg3 #665c54, faded blue #076678, bg2 #d5c4a1, faded red #9d0006.
// Dark: bg0 #282828, fg1 #ebdbb2, fg3 #bdae93, bright blue #83a598, bg1 #3c3836. Errors use bright orange
// #fe8019: Gruvbox's bright red #fb4934 is 4.3:1 on bg0, under the 4.5:1 that small text needs.
val GruvboxLightPalette = palette("Gruvbox Light", false, bg = 0xFFFBF1C7, fg = 0xFF3C3836, muted = 0xFF665C54,
    link = 0xFF076678, rule = 0xFFD5C4A1, onPrimary = 0xFFFBF1C7, error = 0xFF9D0006)
val GruvboxDarkPalette = palette("Gruvbox Dark", true, bg = 0xFF282828, fg = 0xFFEBDBB2, muted = 0xFFBDAE93,
    link = 0xFF83A598, rule = 0xFF3C3836, onPrimary = 0xFF282828, error = 0xFFFE8019)

val RexLightColors: ColorScheme get() = LightPalette.scheme
val RexDarkColors: ColorScheme get() = DarkPalette.scheme

/** Follow system's two palettes; the window background before Compose draws uses the same colours. */
fun rexColorScheme(darkTheme: Boolean): ColorScheme = if (darkTheme) RexDarkColors else RexLightColors

/** The palette in use, for the reader page and the system bars. */
val LocalRexPalette = staticCompositionLocalOf { LightPalette }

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

/** The app's theme: the chosen palette for every screen, the reader and the system bars. */
@Composable
fun RexTheme(choice: ThemeChoice = ThemeChoice.System, content: @Composable () -> Unit) {
    val palette = choice.palette(isSystemInDarkTheme())
    RexTheme(palette, content)
}

@Composable
fun RexTheme(palette: RexPalette, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalRexPalette provides palette) {
        SystemBarsEffect(palette.background)
        MaterialTheme(colorScheme = palette.scheme, content = content)
    }
}

/** Light or dark system bar icons to suit [background]; the bars themselves are see-through. */
@Composable
expect fun SystemBarsEffect(background: Color)

/** The crown's colour in the wordmark: the icon's orange, or Gruvbox's own orange in its themes. */
fun crownColor(theme: ThemeChoice): Color = when (theme) {
    ThemeChoice.GruvboxLight -> Color(0xFFAF3A03)
    ThemeChoice.GruvboxDark -> Color(0xFFFE8019)
    else -> Color(0xFFC86B3C)
}
