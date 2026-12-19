package io.github.reosam.rex.ui

import io.github.reosam.rex.article.PostNote
import io.github.reosam.rex.data.ReaderPost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InlineFontsTest {
    private val post = ReaderPost(1, 2, "Blog", "Title", "https://blog.example/p", "", 0, false, false,
        "<p>Literata is named in this post, which must not pull in its files.</p>")
    private val bytes = byteArrayOf(1, 2, 3)

    @Test
    fun theBodyFontAndTheCodeFontGoIntoThePageAndNothingPointsAtTheAssetHost() {
        val html = withInlineFonts(readerHtml(post, LightReaderColors, "", TextOptions(font = ReaderFont.Literata))) { bytes }
        assertFalse(FONT_BASE_URL in html)
        // Literata: Latin, Latin Extended and Greek, upright and italic; Source Code Pro: three upright files
        assertEquals(6, Regex("font-family: \"Literata\"; src").findAll(html).count())
        assertEquals(3, Regex("font-family: \"Source Code Pro\"; src").findAll(html).count())
        assertFalse("font-family: \"Source Sans 3\"" in html)
        assertFalse("font-family: \"Atkinson Hyperlegible Next\"" in html)
        assertTrue("data:font/woff2;base64,AQID" in html)
        // The rest of the stylesheet and the post are as they were
        val plain = readerHtml(post, LightReaderColors, "")
        assertTrue(html.endsWith(plain.substring(plain.indexOf("html { -webkit-text-size-adjust"))))
    }

    @Test
    fun thePhonesOwnFontsNeedOnlyTheCodeFontWhateverThePostSays() {
        val html = withInlineFonts(readerHtml(post, DarkReaderColors, "", TextOptions(font = ReaderFont.PhoneSans))) { bytes }
        assertEquals(3, Regex("@font-face").findAll(html).count())
        assertTrue("font-family: \"Source Code Pro\"; src" in html)
    }

    @Test
    fun aMissingFileIsLeftOutAndNotesWorkToo() {
        val note = PostNote("1", "<p>Note</p>")
        val html = withInlineFonts(noteHtml(note, LightReaderColors, TextOptions(font = ReaderFont.Atkinson))) { file ->
            if (file.startsWith("atkinson")) bytes else null
        }
        assertFalse(FONT_BASE_URL in html)
        assertEquals(4, Regex("@font-face").findAll(html).count())
        assertTrue(html.contains("<p>Note</p>"))
    }

    @Test
    fun aPageWithoutTheStylesheetIsLeftAlone() {
        assertEquals("<p>x</p>", withInlineFonts("<p>x</p>") { bytes })
    }
}
