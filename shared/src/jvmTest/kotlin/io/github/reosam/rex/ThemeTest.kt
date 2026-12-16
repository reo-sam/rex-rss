package io.github.reosam.rex

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.ui.DarkPalette
import io.github.reosam.rex.ui.LightPalette
import io.github.reosam.rex.ui.LocalRexPalette
import io.github.reosam.rex.ui.RexPalette
import io.github.reosam.rex.ui.RexTheme
import io.github.reosam.rex.ui.ThemeChoice
import io.github.reosam.rex.ui.contrastRatio
import io.github.reosam.rex.ui.useDarkSystemBarIcons
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ThemeTest {
    // Android draws system bar icons in one of these two colours
    private val darkIcon = Color(0xFF000000)
    private val lightIcon = Color(0xFFFFFFFF)

    private fun barIconColour(background: Color) = if (useDarkSystemBarIcons(background)) darkIcon else lightIcon

    /** Every palette a person can end up with: the six fixed themes, and Follow system's two. */
    private val palettes: List<RexPalette> =
        ThemeChoice.entries.flatMap { listOf(it.palette(systemDark = false), it.palette(systemDark = true)) }.distinct()

    private fun css(hex: String) = Color(("FF" + hex.removePrefix("#")).toLong(16))

    private fun assertAA(palette: RexPalette, what: String, fg: Color, bg: Color) {
        val ratio = contrastRatio(fg, bg)
        assertTrue(ratio >= 4.5f, "${palette.name}: $what at $ratio:1, below WCAG AA 4.5:1")
    }

    @Test
    fun thereAreSevenThemesAndSevenDistinctLooks() {
        assertEquals(7, ThemeChoice.entries.size)
        assertEquals(6, palettes.size, "Follow system reuses Light and Dark")
        assertEquals(ThemeChoice.System, ThemeChoice.decode(null))
    }

    @Test
    fun everyThemeKeepsReaderTextAndLinksAtWcagAA() {
        palettes.forEach { p ->
            val bg = css(p.reader.background)
            assertEquals(p.background, bg, "${p.name}: reader and app share a background")
            assertAA(p, "reader body text", css(p.reader.text), bg)
            assertAA(p, "reader links", css(p.reader.link), bg)
            assertAA(p, "reader byline and captions", css(p.reader.muted), bg)
            // Code blocks sit on the rule colour
            assertAA(p, "code text on its block", css(p.reader.text), css(p.reader.rule))
        }
    }

    @Test
    fun everyThemeKeepsAppTextAtWcagAA() {
        palettes.forEach { p ->
            val s = p.scheme
            assertAA(p, "body text", s.onBackground, s.background)
            assertAA(p, "text on surfaces", s.onSurface, s.surface)
            assertAA(p, "secondary text", s.onSurfaceVariant, s.background)
            assertAA(p, "secondary text on cards", s.onSurfaceVariant, s.surfaceVariant)
            assertAA(p, "accent text and links", s.primary, s.background)
            assertAA(p, "text on accent buttons", s.onPrimary, s.primary)
            assertAA(p, "text on sheets and menus", s.onSurface, s.surfaceContainerHigh)
            assertAA(p, "error text", s.error, s.background)
        }
    }

    @Test
    fun everyThemesBarIconsAreReadable() {
        palettes.forEach { p ->
            assertEquals(p.isDark, !useDarkSystemBarIcons(p.background), "${p.name}: bar icons suit a ${if (p.isDark) "dark" else "light"} theme")
            val ratio = contrastRatio(barIconColour(p.background), p.background)
            assertTrue(ratio >= 7f, "${p.name}: bar icons at $ratio:1")
        }
    }

    @Test
    fun gruvboxUsesThePublishedPalette() {
        // bg0, fg1 and blue from https://github.com/morhetz/gruvbox
        val light = ThemeChoice.GruvboxLight.palette(false).reader
        assertEquals(listOf("#FBF1C7", "#3C3836", "#076678"), listOf(light.background, light.text, light.link))
        val dark = ThemeChoice.GruvboxDark.palette(false).reader
        assertEquals(listOf("#282828", "#EBDBB2", "#83A598"), listOf(dark.background, dark.text, dark.link))
        assertEquals("#000000", ThemeChoice.Black.palette(false).reader.background)
    }

    @Test
    fun followSystemTracksTheSystemSettingAndOthersDoNot() = runComposeUiTest {
        val seen = mutableMapOf<String, Color>()
        setContent {
            RexTheme(ThemeChoice.System.palette(systemDark = false)) { seen["system-light"] = MaterialTheme.colorScheme.background }
            RexTheme(ThemeChoice.System.palette(systemDark = true)) { seen["system-dark"] = MaterialTheme.colorScheme.background }
            RexTheme(ThemeChoice.Sepia) { seen["sepia"] = LocalRexPalette.current.background }
        }
        waitForIdle()
        assertEquals(LightPalette.background, seen["system-light"])
        assertEquals(DarkPalette.background, seen["system-dark"])
        assertEquals(ThemeChoice.Sepia.palette(true).background, seen["sepia"])
    }

    @Test
    fun themeChosenInSettingsAppliesAtOnceAndSurvivesARestart() = runComposeUiTest {
        val file = Files.createTempFile("rex", ".db").toFile().also { it.delete(); it.deleteOnExit() }
        val server = FakeFeedSource().apply { addFeed(1, "Blog"); addEntry(5, 1, published = 1_800_000_000_000L - 3_600_000L) }
        val secrets = MemorySecretStore()
        val rex = RexApp(jvmDatabase(file.path), secrets, { 1_800_000_000_000L }) { _, _ -> server }
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        var background: Color? = null
        setContent {
            App(rex, RecordingPlatform())
            RexTheme(rex.theme.collectAsStateValue()) { background = MaterialTheme.colorScheme.background }
        }
        waitUntil { onAllNodesWithTag("settings").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("settings").performClick()
        onNodeWithTag("theme-gruvbox-dark").performScrollTo().performClick()
        waitForIdle()
        assertEquals(ThemeChoice.GruvboxDark, rex.theme.value)
        assertEquals(ThemeChoice.GruvboxDark.palette(false).background, background)

        val again = RexApp(jvmDatabase(file.path), secrets, { 1_800_000_000_000L }) { _, _ -> server }
        assertEquals(ThemeChoice.GruvboxDark, again.theme.value)
    }
}

@androidx.compose.runtime.Composable
private fun <T> kotlinx.coroutines.flow.StateFlow<T>.collectAsStateValue(): T =
    this.collectAsState().value
