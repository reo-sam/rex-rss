package io.github.reosam.rex.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import io.github.reosam.rex.article.ReaderBlock
import io.github.reosam.rex.article.readerBlocks
import org.jetbrains.skia.FontMgr
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** How the desktop lays a post's blocks out as lines, and how its text engine sets Hindi and Urdu. */
class ReaderLinesTest {
    private fun lines(html: String, above: Float = 0f) = readerLines(readerBlocks(html, "https://blog.example/p"), above)

    private val ReaderLine.words get() = listOf(block).let { b -> (b[0] as? ReaderBlock.Paragraph)?.text?.plain }

    @Test
    fun quotesAndListsBecomeLinesOfTheirOwnInTheirFrames() {
        val l = lines("<p>a</p><blockquote><p>b</p><ul><li>c</li><li><p>d</p><p>e</p></li></ul></blockquote><p>f</p>")
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), l.map { it.words })
        assertEquals(listOf(0, 1, 2, 2, 2, 0), l.map { it.frames.size })
        // One bar down the whole quote, one indent for each item
        assertSame(l[1].frames[0], l[4].frames[0])
        assertSame(l[3].frames[1], l[4].frames[1])
        assertTrue(l[2].frames[1] !== l[3].frames[1])
        // The bullet stands on the item's first line only
        assertEquals(listOf(0, 0, 1, 1, 0, 0), l.map { it.markers.size })
    }

    @Test
    fun anItemThatBeginsWithAListShowsBothMarkersOnOneLine() {
        val l = lines("<ol><li><ul><li>x</li></ul></li><li></li></ol>")
        assertEquals(listOf("1.", "•"), l[0].frames.map { l[0].markers[it] })
        assertEquals(listOf("2."), l[1].markers.values.toList(), "an empty item keeps its number")
    }

    @Test
    fun neighboursMarginsOverlapAsInABrowser() {
        val l = lines("<p>a</p><p>b</p><blockquote>c</blockquote><hr><ul><li>d</li><li>e</li></ul>", above = 1.6f)
        assertEquals(listOf(1.6f, 1f, 1.2f, 2f, 2f, 0f), l.map { it.gap })
    }

    @Test
    fun placesAreFoundOnTheirLineEvenInsideATableOrAtTheVeryEnd() {
        val l = lines("<p id=\"a\">a</p><table><tr><td>x</td><td><p id=\"b\">y</p></td></tr></table><p>z</p><a name=\"c\"></a>")
        assertEquals(listOf(listOf("a"), listOf("b"), listOf("c")), l.map { it.places() })
    }

    @Test
    fun cellsKeepTheirColumnsAroundSpans() {
        val t = readerBlocks("<table><tr><td rowspan=2>a</td><td colspan=2>b</td></tr><tr><td>c</td><td>d</td></tr></table>", "").single()
        val grid = TableGrid(t as ReaderBlock.Table)
        assertEquals(3, grid.columns)
        assertEquals(listOf(listOf(0, 1), listOf(1, 2)), grid.rows.map { r -> r.map { it.first } })
    }

    /** [check] with a function that lays [String]s out in the reader's body text, 600 pixels wide at most. */
    private fun measuring(font: ReaderFont = ReaderFont.Literata, check: ((String) -> TextLayoutResult) -> Unit) {
        val scene = ImageComposeScene(10, 10, Density(1f)) {
            val measurer = rememberTextMeasurer()
            val style = ReaderLook(LightReaderColors, TextOptions(font = font)).body
            check { measurer.measure(AnnotatedString(it), style, constraints = Constraints(maxWidth = 600)) }
        }
        try { scene.render() } finally { scene.close() }
    }

    @Test
    fun everyReaderFontLoads() {
        val widths = mutableMapOf<ReaderFont, Int>()
        for (f in ReaderFont.entries) measuring(f) { lay -> widths[f] = lay("The quick brown fox jumps over the lazy dog").size.width }
        val bundled = listOf(ReaderFont.Literata, ReaderFont.SourceSans, ReaderFont.Atkinson).map { widths.getValue(it) }
        assertEquals(3, bundled.toSet().size, "each bundled font sets the line in its own width: $widths")
        for (font in BUNDLED_FONTS) assertTrue(assertNotNull(desktopLicenceText(font.licenceFile)).contains("OPEN FONT LICENSE", ignoreCase = true))
        assertEquals(null, desktopLicenceText("../rex.db"))
    }

    /**
     * Neither script is in the reader's own fonts, so the computer's draw them. A computer without any such
     * font shows boxes whatever Rex does: there the test has nothing to say, except in CI, which installs them.
     */
    private fun fontsFor(sample: String): Boolean {
        val missing = sample.codePoints().filter { !Character.isWhitespace(it) }.toArray().filter { cp ->
            FontMgr.default.matchFamilyStyleCharacter(null, org.jetbrains.skia.FontStyle.NORMAL, null, cp) == null
        }
        if (missing.isNotEmpty() && System.getenv("CI") == null) { println("No font here for $missing"); return false }
        assertEquals(emptyList(), missing, "characters no font on this computer has")
        return true
    }

    @Test
    fun hindiIsShaped() {
        val sample = "हिन्दी में एक वाक्य क्षत्रिय विद्या श्रीमती"
        if (!fontsFor(sample)) return
        measuring { lay ->
            fun w(s: String) = lay(s).multiParagraph.getLineWidth(0)
            // Letters join into conjuncts, and vowel signs sit on their letters: narrower than side by side, as boxes would be
            assertTrue(w("क्ष") < w("क") + w("ष"), "क्ष is one letter")
            assertTrue(w("श्र") < w("श") + w("र"), "श्र is one letter")
            assertTrue(w("कु") < w("क") * 1.3f, "the vowel sign is under its letter")
            assertEquals(ResolvedTextDirection.Ltr, lay(sample).getParagraphDirection(0))
        }
    }

    @Test
    fun urduIsJoinedAndRunsFromTheRight() {
        val sample = "اردو میں ایک جملہ یہ متن دائیں سے بائیں ہے"
        if (!fontsFor(sample)) return
        measuring { lay ->
            fun w(s: String) = lay(s).multiParagraph.getLineWidth(0)
            // Joined letters take their short forms; apart (a zero-width non-joiner between) they are full ones
            assertTrue(w("ببب") < w("ب\u200Cب\u200Cب"), "the letters join")
            assertTrue(w("لا") < w("ل") + w("ا"), "lam and alef are one shape")
            val p = lay("$sample $sample $sample $sample")
            assertEquals(ResolvedTextDirection.Rtl, p.getParagraphDirection(0))
            assertEquals(600f, p.getLineRight(p.lineCount - 1), 1f, "its last line starts at the right")
        }
    }
}
