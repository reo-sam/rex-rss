package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.ReaderPost
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TextOptionsTest {
    private val post = ReaderPost(1, 2, "Blog", "Title", "https://blog.example/p", "", 0, false, false, "<p>x</p>")

    @Test
    fun optionsSetTheBodyTextOfEveryPost() {
        val plain = readerHtml(post, LightReaderColors, "")
        assertTrue(plain.contains("font: 18px/1.6 Literata, Georgia"), "Literata at M1's size and spacing is the default")
        val chosen = readerHtml(post.copy(id = 9), LightReaderColors, "", TextOptions(size = 4, font = ReaderFont.PhoneSans, spacing = 2))
        assertTrue(chosen.contains("font: 23px/1.85 system-ui"))
        ReaderFont.entries.forEach { font ->
            assertEquals(TextOptions(4, font, 2), TextOptions.decode(TextOptions(4, font, 2).encode()))
        }
        assertEquals(TextOptions(), TextOptions.decode("nonsense"))
        assertEquals(TextOptions(), TextOptions.decode(null))
    }

    @Test
    fun m1TextOptionsCarryOver() {
        // M1 stored size, serif or sans, and spacing: size and spacing stay, and each kind keeps its kind
        assertEquals(TextOptions(3, ReaderFont.SourceSans, 2), TextOptions.decode("3,sans,2"))
        assertEquals(TextOptions(0, ReaderFont.Literata, 0), TextOptions.decode("0,serif,0"))
    }

    @Test
    fun bundledFontsAreServedFromTheAssetHostAndCodeUsesSourceCodePro() {
        val html = readerHtml(post.copy(content = "<pre><code>x = 1</code></pre>"), LightReaderColors, "",
            TextOptions(font = ReaderFont.SourceSans))
        BUNDLED_FONT_FILES.forEach {
            assertTrue(html.contains("url(\"https://appassets.androidplatform.net/assets/fonts/$it\") format(\"woff2\")"), it)
        }
        assertTrue(html.contains("font-family: \"Atkinson Hyperlegible Next\""))
        assertTrue(html.contains("font: 18px/1.6 \"Source Sans 3\""))
        assertTrue(html.contains("pre, code, kbd, samp, tt { font-family: \"Source Code Pro\""))
        assertTrue(!html.contains("file://"))
    }

    @Test
    fun everyBundledFontAndLicenceIsInTheAppAssets() {
        val fonts = java.io.File("../androidApp/src/main/assets/fonts")
        BUNDLED_FONT_FILES.forEach { assertTrue(fonts.resolve(it).length() > 5_000, it) }
        // Literata and Source Sans carry Greek, so Greek letters in a statistics post match the text
        listOf("literata-greek-wght-normal.woff2", "literata-greek-wght-italic.woff2", "source-sans-3-greek-wght-normal.woff2")
            .forEach { assertTrue(it in BUNDLED_FONT_FILES, it) }
        // Compressed and cut to the scripts Rex needs: well under 1 MB in all
        val total = fonts.listFiles { f -> f.name.endsWith(".woff2") }!!.sumOf { it.length() }
        assertTrue(total < 1_000_000, "bundled fonts total $total bytes")
        assertTrue(fonts.listFiles { f -> f.name.endsWith(".ttf") }!!.isEmpty(), "no uncompressed .ttf left")
        BUNDLED_FONTS.forEach { font ->
            val licence = java.io.File("../androidApp/src/main/assets", font.licenceFile)
            assertTrue(licence.readText().contains("SIL OPEN FONT LICENSE Version 1.1"), font.licenceFile)
        }
    }

    @Test
    fun choicesInTheSheetAreSavedAndSurviveARestart() = runComposeUiTest {
        val file = Files.createTempFile("rex", ".db").toFile().also { it.delete(); it.deleteOnExit() }
        val server = FakeFeedSource().apply { addFeed(1, "Blog"); addEntry(5, 1, published = 1_800_000_000_000L - 3_600_000L) }
        val secrets = MemorySecretStore()
        val rex = RexApp(jvmDatabase(file.path), secrets, { 1_800_000_000_000L }) { _, _ -> server }
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("post-5").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-5").performClick()
        onNodeWithTag("textOptionsButton").performClick()
        waitUntil { onAllNodesWithTag("font-phone-sans").fetchSemanticsNodes().isNotEmpty() }
        // Pressed through their semantics rather than by screen position: the sheet opens half-way, and
        // with five fonts the lower controls sit below its visible part in the test window
        onNodeWithTag("font-phone-sans").performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithTag("spacing-Loose").performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithTag("textSize").performSemanticsAction(SemanticsActions.SetProgress) { it(4f) }
        onNodeWithTag("theme-sepia").performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        val chosen = TextOptions(size = 4, font = ReaderFont.PhoneSans, spacing = 2)
        assertEquals(chosen, rex.repo.textOptions)
        assertEquals(ThemeChoice.Sepia, rex.theme.value)

        // A restart: a new app on the same database file
        val again = RexApp(jvmDatabase(file.path), secrets, { 1_800_000_000_000L }) { _, _ -> server }
        assertEquals(chosen, again.repo.textOptions)
        assertEquals(ThemeChoice.Sepia, again.theme.value)
    }

    /**
     * The owner found the full-height sheet hid the post he was judging. The panel stays short, keeps the
     * top of the post in view, and gives each choice one line, at normal and at large text.
     */
    @Test
    fun thePanelLeavesThePostInViewWithOneLinePerChoice() {
        for (fontScale in listOf(1.0f, 1.3f)) runComposeUiTest {
            val server = FakeFeedSource().apply { addFeed(1, "Blog"); addEntry(5, 1, published = 1_800_000_000_000L - 3_600_000L) }
            val rex = testApp(server, now = { 1_800_000_000_000L })
            runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = fontScale)) {
                    Box(Modifier.requiredWidth(360.dp).height(780.dp)) { App(rex, RecordingPlatform()) }
                }
            }
            waitUntil { onAllNodesWithTag("post-5").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("post-5").performClick()
            onNodeWithTag("textOptionsButton").performClick()
            waitForIdle()
            val panel = onNodeWithTag("textOptions").getBoundsInRoot()
            val limit = if (fontScale > 1f) 0.55f else 0.45f
            assertTrue(panel.top.value > 780 * (1 - limit), "panel top at ${panel.top} with font scale $fontScale")
            // Seven themes on one line, five fonts on one line
            // Measured unclipped: a chip scrolled out of its row reads as an empty box if clipped
            val themeTops = ThemeChoice.entries.map { onNodeWithTag("theme-${it.key}").fetchSemanticsNode().positionInRoot.y }.toSet()
            assertEquals(1, themeTops.size, "themes on one line")
            val fontTops = ReaderFont.entries.map { onNodeWithTag("font-${it.key}").fetchSemanticsNode().positionInRoot.y }.toSet()
            assertEquals(1, fontTops.size, "fonts on one line")
            // Short names on the chips; Done and Aa both close it
            assertEquals(listOf("Literata", "Source Sans", "Atkinson", "Serif", "Sans"), ReaderFont.entries.map { it.label })
            onNodeWithTag("closeTextOptions").performClick()
            onNodeWithTag("textOptions").assertDoesNotExist()
            onNodeWithTag("textOptionsButton").performClick()
            onNodeWithTag("textOptions").assertExists()
            onNodeWithTag("textOptionsButton").performClick()
            onNodeWithTag("textOptions").assertDoesNotExist()
        }
    }
}
