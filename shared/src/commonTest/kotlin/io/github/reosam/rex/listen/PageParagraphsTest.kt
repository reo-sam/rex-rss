package io.github.reosam.rex.listen

import com.fleeksoft.ksoup.Ksoup
import io.github.reosam.rex.article.PostNote
import io.github.reosam.rex.article.RewrittenPost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageParagraphsTest {
    private val m = PARAGRAPH_MARK_HTML

    private val post = RewrittenPost(
        "<h2>A heading</h2><p>First sentence. Second one.</p><p><img src=\"a.png\"></p>" +
            "<p>After the <em>picture</em>.</p><table><tbody><tr><td>x</td></tr></tbody></table>" +
            "<p>Last<sup><a href=\"rex-note:n1\">1</a></sup> words.</p>",
        mapOf("n1" to PostNote("1", "<p>The note.</p>")),
    )

    private fun script(readNotes: Boolean) = speechScript("Title", "Ann", "Blog", post, readNotes)

    @Test
    fun aMarkStartsEachParagraphOfTheBodyThatTheScriptCounts() {
        val marked = markParagraphs(post)
        assertEquals(5, marked.marks)
        assertEquals(
            "<h2>${m}A heading</h2><p>${m}First sentence. Second one.</p><p><img src=\"a.png\"></p>" +
                "<p>${m}After the <em>picture</em>.</p>$m<table><tbody><tr><td>x</td></tr></tbody></table>" +
                "<p>${m}Last<sup><a href=\"rex-note:n1\">1</a></sup> words.</p>",
            marked.html,
        )
        assertEquals(post.body, marked.html.replace(m, ""), "nothing else changes")
        for (readNotes in listOf(false, true)) {
            val s = script(readNotes)
            assertEquals(marked.marks, s.pageParagraphs, "as many marks as page paragraphs, footnotes read: $readNotes")
            assertEquals(listOf("A heading", "First sentence.", "After the picture.", null, "Last1 words."),
                (0 until 5).map { s.items[s.pageParagraphStart(it)!!].pageText })
        }
        val read = script(true)
        assertEquals(listOf(null, null, 0, 1, 1, 2, 3, 4, null, null), read.items.map { it.onPage },
            "the title, the byline and the footnote read after its paragraph are on no page paragraph")
    }

    @Test
    fun noMarkFallsInsideASentence() {
        val marked = markParagraphs(post)
        // The page's text as the web view's find sees it, marks and all
        val page = collapse(Ksoup.parseBodyFragment(marked.html).body().text())
        for (item in script(false).items) {
            val text = item.pageText ?: continue
            if (text == "Title") continue
            assertTrue(text in page, "\"$text\" is found on the marked page")
        }
    }

    @Test
    fun aBodyThatWouldChangeOrHoldsTheMarkStaysUnmarked() {
        // Read back, the table gains a tbody: the marked page would differ by more than the marks
        val changed = RewrittenPost("<p>One.</p><table><tr><td>x</td></tr></table>")
        assertEquals(MarkedBody(changed.body, 0), markParagraphs(changed))
        val holds = RewrittenPost("<p>A post about $PARAGRAPH_MARK.</p>")
        assertEquals(MarkedBody(holds.body, 0), markParagraphs(holds))
        assertEquals(MarkedBody("", 0), markParagraphs(RewrittenPost("")))
        val holdsTop = RewrittenPost("<p>A post about $TOP_MARK.</p>")
        assertEquals(MarkedBody(holdsTop.body, 0), markParagraphs(holdsTop))
        assertFalse(TOP_MARK.contains(PARAGRAPH_MARK) || PARAGRAPH_MARK.contains(TOP_MARK), "neither find matches the other mark")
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
        assertNull(PageLayout(0, emptyList()).paragraphAt(0.5))
    }

    @Test
    fun theMarksChooseTheStartWhenTheFindAnswered() {
        val s = script(false)
        val at = 0.3
        val byMarks = ListenStart.fromScreen(s, firstMark = 3, viewTop = at)
        assertEquals(ListenStart.ScreenStart(s.pageParagraphStart(3)!!, 3, byMarks = true), byMarks)
        assertEquals("Start: paragraph 4 (marks)", byMarks.note)
        val estimated = ListenStart.fromScreen(s, firstMark = null, viewTop = at)
        assertFalse(estimated.byMarks)
        assertEquals(s.pageParagraphStart(estimated.pageParagraph!!), estimated.sentence)
        assertTrue(estimated.note.endsWith("(estimate)"))
        assertFalse(ListenStart.fromScreen(s, firstMark = 9, viewTop = at).byMarks, "no such mark: the estimate")
        assertEquals(ListenStart.ScreenStart(0, null, false), ListenStart.fromScreen(s, firstMark = 3, viewTop = 0.0), "at the top: the title")
        // Near the end, a find that came round to the first mark means no mark was below the top
        val end = ListenStart.fromScreen(s, firstMark = 0, viewTop = 0.97)
        assertEquals(ListenStart.ScreenStart(s.pageParagraphStart(4)!!, 4, byMarks = false), end)
        // Well down a long post, an answer of the first paragraph or two means the find didn't start at the screen
        val long = speechScript("T", "", "", RewrittenPost((1..40).joinToString("") { "<p>Paragraph number $it.</p>" }), false)
        val far = ListenStart.fromScreen(long, firstMark = 1, viewTop = 0.5)
        assertFalse(far.byMarks)
        assertTrue(far.pageParagraph!! >= ListenStart.FAR_DOWN)
        assertEquals(ListenStart.ScreenStart(long.pageParagraphStart(1)!!, 1, byMarks = true), ListenStart.fromScreen(long, 1, 0.03))
    }
}
