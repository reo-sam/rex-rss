package io.github.reosam.rex.listen

import io.github.reosam.rex.article.PostNote
import io.github.reosam.rex.article.RewrittenPost
import io.github.reosam.rex.ui.TextOptions
import io.github.reosam.rex.ui.charsAbove
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageParagraphsTest {
    private val post = RewrittenPost(
        "<h2>A heading</h2><p>First sentence. Second one.</p><p><img src=\"a.png\"></p>" +
            "<p>After the <em>picture</em>.</p><table><tbody><tr><td>x</td></tr></tbody></table>" +
            "<p>Last<sup><a href=\"rex-note:n1\">1</a></sup> words.</p>",
        mapOf("n1" to PostNote("1", "<p>The note.</p>")),
    )

    private fun script(readNotes: Boolean) = speechScript("Title", "Ann", "Blog", post, readNotes)

    @Test
    fun theScriptNumbersTheParagraphsThePageShows() {
        for (readNotes in listOf(false, true)) {
            val s = script(readNotes)
            assertEquals(5, s.pageParagraphs, "footnotes read: $readNotes")
            assertEquals(listOf("A heading", "First sentence.", "After the picture.", null, "Last1 words."),
                (0 until 5).map { s.items[s.pageParagraphStart(it)!!].pageText })
        }
        assertEquals(listOf(null, null, 0, 1, 1, 2, 3, 4, null, null), script(true).items.map { it.onPage },
            "the title, the byline and the footnote read after its paragraph are on no page paragraph")
    }

    @Test
    fun theLayoutCountsPicturesAndHeadings() {
        val layout = script(false).layout!!
        assertEquals(
            listOf(
                PageParagraph(0, PageLayout.SHORT_PARAGRAPH), // the heading, as a short paragraph
                PageParagraph(0, 27),
                PageParagraph(PageLayout.PICTURE, 18), // the picture above it
                PageParagraph(0, PageLayout.SHORT_PARAGRAPH), // the table
                PageParagraph(0, 12),
            ),
            layout.paragraphs,
        )
        assertTrue(layout.header > 0, "the title and byline")
        val inline = speechScript("", "", "", RewrittenPost("<p>Text <img src=\"a.png\"> more.</p><p>Next.</p><p><img src=\"b.png\"></p>"), false)
        assertEquals(listOf(PageParagraph(0, 10 + PageLayout.PICTURE), PageParagraph(0, 5)), inline.layout!!.paragraphs)
        assertEquals(PageLayout.PICTURE, inline.layout!!.trailing)
    }

    @Test
    fun theEstimatePicksTheFirstParagraphThatBeginsBelowTheTop() {
        // Paragraphs begin at 100, 240, 1180 (after a picture) and 1320, of 1660 with the end of the page
        val layout = PageLayout(
            header = 100,
            paragraphs = listOf(PageParagraph(0, 100), PageParagraph(0, 500), PageParagraph(PageLayout.PICTURE, 100), PageParagraph(0, 100)),
        )
        assertEquals(0, layout.paragraphAt(0.05), "the title cut by the top: the first paragraph")
        assertEquals(2, layout.paragraphAt(250.0 / 1660), "just below paragraph 1's start: not it, the next")
        assertEquals(2, layout.paragraphAt(800.0 / 1660), "on the picture above paragraph 2")
        assertEquals(3, layout.paragraphAt(1200.0 / 1660))
        assertEquals(3, layout.paragraphAt(1400.0 / 1660), "below the last paragraph's start: the last")
        assertEquals(2, layout.paragraphAtChars(250.0), "by characters above the screen, the same")
        assertEquals(3, layout.paragraphAtChars(1200.0))
        assertNull(PageLayout(0, emptyList()).paragraphAt(0.5))
    }

    @Test
    fun theDistanceDownThePageWinsOverTheShareOfIt() {
        val s = script(false)
        // Pictures below not loaded yet make the page short, so the share of it says the end; the distance
        // down it says the second paragraph
        val byShare = ListenStart.fromScreen(s, viewTop = 0.9)
        assertEquals(4, byShare.pageParagraph)
        val byDistance = ListenStart.fromScreen(s, viewTop = 0.9, charsAbove = 400.0)
        assertEquals(ListenStart.ScreenStart(s.pageParagraphStart(2)!!, 2), byDistance)
        assertEquals("Start: paragraph 3", byDistance.note)
        assertEquals(ListenStart.ScreenStart(0, null), ListenStart.fromScreen(s, viewTop = 0.0, charsAbove = 250.0), "at the top: the title")
        assertEquals("Start: the top", ListenStart.ScreenStart(0, null).note)
    }

    @Test
    fun charactersAboveTheScreenFollowTheTextOptions() {
        val text = TextOptions()
        val line = text.sizePx * text.lineHeight.toDouble()
        assertEquals(0.0, charsAbove(0.0, 400.0, text))
        val tenLines = charsAbove(20 + 10 * line, 400.0, text)!!
        val wide = charsAbove(20 + 10 * line, 800.0, text)!!
        assertTrue(tenLines in 250.0..600.0, "ten lines on a phone: $tenLines characters")
        assertTrue(wide > tenLines, "a wider page holds more characters a line")
        assertEquals(wide, charsAbove(20 + 10 * line, 2000.0, text), "the text column stops at 40em")
        assertNull(charsAbove(100.0, 0.0, text))
    }
}
