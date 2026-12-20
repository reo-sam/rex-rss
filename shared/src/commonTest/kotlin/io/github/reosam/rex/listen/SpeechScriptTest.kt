package io.github.reosam.rex.listen

import io.github.reosam.rex.article.rewritePost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpeechScriptTest {
    private val url = "https://blog.example/post"

    /** The script for [html] as the reader shows it, with a fixed title, author and blog. */
    private fun script(html: String, readFootnotes: Boolean = false, title: String = "A title", author: String = "Ann Author", blog: String = "The Blog") =
        speechScript(title, author, blog, rewritePost(html, url), readFootnotes)

    private fun body(html: String, readFootnotes: Boolean = false) = script(html, readFootnotes).items.drop(2)
    private fun spokenBody(html: String, readFootnotes: Boolean = false) = body(html, readFootnotes).map { it.spoken }

    @Test
    fun titleThenAuthorAndBlogThenTheBody() {
        val s = script("<p>First sentence. Second one.</p>")
        assertEquals(listOf("A title", "by Ann Author, The Blog", "First sentence.", "Second one."), s.items.map { it.spoken })
        assertEquals(listOf(0, 1, 2, 2), s.items.map { it.paragraph })
        assertEquals("A title", s.items[0].pageText)
        assertNull(s.items[1].pageText, "the byline is Rex's own words")
        assertEquals("First sentence.", s.items[2].pageText)
    }

    @Test
    fun aMissingAuthorOrTitleIsLeftOut() {
        assertEquals(listOf("by The Blog", "Text."), script("<p>Text.</p>", title = " ", author = "").items.map { it.spoken })
        assertEquals(listOf("A title", "by Same", "Text."), script("<p>Text.</p>", author = "Same", blog = "same").items.map { it.spoken })
    }

    @Test
    fun paragraphsHeadingsListItemsQuotesAndCaptionsAreSpoken() {
        val html = """
            <h2>A heading</h2>
            <p>A paragraph with <a href="https://x.example/">a link</a> and <em>emphasis</em>.</p>
            <ul><li>One item</li><li>Two item</li></ul>
            <blockquote><p>A quote.</p></blockquote>
            <figure><img src="https://x.example/a.png" alt="alt text"><figcaption>The caption.</figcaption></figure>
            <p><img src="https://x.example/b.png" alt="never said"></p>
        """.trimIndent()
        val items = body(html)
        assertEquals(
            listOf("A heading", "A paragraph with a link and emphasis.", "One item", "Two item", "A quote.", "The caption."),
            items.map { it.spoken },
        )
        // Each block its own paragraph, numbered on from the title and byline
        assertEquals(listOf(2, 3, 4, 5, 6, 7), items.map { it.paragraph })
    }

    @Test
    fun tablesCodeAndDisplayedFormulasAreSkippedWithANote() {
        val html = """
            <p>Before.</p>
            <table><tr><td>cell text</td></tr></table>
            <pre><code>val x = 1</code></pre>
            <p><math display="block"><mi>x</mi><mo>=</mo><mn>2</mn></math></p>
            <p>After.</p>
        """.trimIndent()
        val items = body(html)
        assertEquals(listOf("Before.", TABLE_SKIPPED, CODE_SKIPPED, FORMULA_SKIPPED, "After."), items.map { it.spoken })
        assertEquals(listOf(null, null, null), items.subList(1, 4).map { it.pageText })
        assertEquals(5, items.map { it.paragraph }.distinct().size, "each its own paragraph")
    }

    @Test
    fun anInlineFormulaIsCalledAFormula() {
        val items = body("<p>Where <math><mi>r</mi></math> is the radius.</p>")
        assertEquals(listOf("Where formula is the radius."), items.map { it.spoken })
        assertEquals("Where r is the radius.", items.single().pageText)
    }

    @Test
    fun inlineCodeIsSpokenAsText() {
        assertEquals(listOf("Call print now."), spokenBody("<p>Call <code>print</code> now.</p>"))
    }

    @Test
    fun expandableBoxesAreReadAsTheyStand() {
        val html = "<details><summary>More</summary><p>Hidden text.</p></details>"
        assertEquals(listOf("More", "Hidden text."), spokenBody(html))
    }

    @Test
    fun embedCardsAreReadByTheirLabel() {
        val html = """<p>Watch:</p><iframe src="https://www.youtube.com/embed/abcdefghijk"></iframe>"""
        assertEquals(listOf("Watch:", "Video on YouTube"), spokenBody(html))
    }

    @Test
    fun aLineBreakIsASpace() {
        assertEquals(listOf("Line one line two."), spokenBody("<p>Line one<br>line two.</p>"))
    }

    @Test
    fun punctuationAloneIsNotSpoken() {
        assertEquals(listOf("Text."), spokenBody("<p>* * *</p><p>—</p><p>Text.</p>"))
    }

    @Test
    fun spacesAndInvisibleCharactersAreTidied() {
        val items = body("<p>A\u00A0no-break   space and a soft\u00ADhyphen.</p>")
        assertEquals(listOf("A no-break space and a softhyphen."), items.map { it.spoken })
        assertEquals("A no-break space and a soft\u00ADhyphen.", items.single().pageText)
    }

    private val jekyll = """
        <p>Claim one.<sup id="fnref:1"><a href="#fn:1" class="footnote">1</a></sup> Claim two.</p>
        <p>Next paragraph.</p>
        <div class="footnotes"><ol>
        <li id="fn:1"><p>The note's text. <a href="#fnref:1" class="reversefootnote">↩</a></p></li>
        </ol></div>
    """.trimIndent()

    @Test
    fun footnoteMarkersAreNeverSpokenButStayInThePageText() {
        val items = body(jekyll)
        assertEquals(listOf("Claim one.", "Claim two.", "Next paragraph."), items.map { it.spoken })
        assertEquals("Claim one.1", items[0].pageText, "the marker belongs to the sentence it ends")
        assertEquals("Claim two.", items[1].pageText)
    }

    @Test
    fun footnotesAreSkippedUnlessChosen() {
        assertTrue(spokenBody(jekyll).none { "note" in it })
    }

    @Test
    fun chosenFootnotesAreReadAfterTheParagraphThatCitesThem() {
        val items = body(jekyll, readFootnotes = true)
        assertEquals(listOf("Claim one.", "Claim two.", FOOTNOTE_INTRO, "The note's text.", "Next paragraph."), items.map { it.spoken })
        // The note is a paragraph of its own, its introduction included
        assertEquals(listOf(2, 2, 3, 3, 4), items.map { it.paragraph })
        assertNull(items[2].pageText)
        assertEquals("The note's text.", items[3].pageText)
    }

    @Test
    fun aNoteCitedTwiceIsReadOnce() {
        val html = """
            <p>A.<sup id="fnref:1"><a href="#fn:1">1</a></sup></p>
            <p>B.<sup id="fnref:1b"><a href="#fn:1">1</a></sup></p>
            <ol><li id="fn:1"><p>Only once.</p></li></ol>
        """.trimIndent()
        assertEquals(listOf("A.", FOOTNOTE_INTRO, "Only once.", "B."), spokenBody(html, readFootnotes = true))
    }

    @Test
    fun substackFootnotesWithoutTheirBoxes() {
        // As Miniflux keeps them: the number links stay, the divs round them are gone
        val html = """
            <p>Said here.<a class="footnote-anchor" id="footnote-anchor-1" href="#footnote-1">1</a></p>
            <p>More text.</p>
            <a id="footnote-1" href="#footnote-anchor-1" class="footnote-number">1</a><p>The Substack note.</p>
        """.trimIndent()
        assertEquals(listOf("Said here.", "More text."), spokenBody(html))
        assertEquals(
            listOf("Said here.", FOOTNOTE_INTRO, "The Substack note.", "More text."),
            spokenBody(html, readFootnotes = true),
        )
    }

    @Test
    fun aParagraphLikeANoteBeforeTheNotesIsStillSpoken() {
        val html = """
            <p>Same words.<sup id="fnref:1"><a href="#fn:1">1</a></sup></p>
            <ol><li id="fn:1"><p>Same words.</p></li></ol>
        """.trimIndent()
        assertEquals(listOf("Same words."), spokenBody(html))
    }

    @Test
    fun hindiAndUrduSentencesGetTheirOwnVoices() {
        val html = """
            <p>An English line. राम घर गया। Back to English.</p>
            <p>یہ کتاب اچھی ہے۔</p>
        """.trimIndent()
        val items = body(html)
        assertEquals(
            listOf(SpeechLanguage.Default, SpeechLanguage.Hindi, SpeechLanguage.Default, SpeechLanguage.Urdu),
            items.map { it.language },
        )
    }

    @Test
    fun itemsStayWithinTheLimitAndEachIsFoundInThePage() {
        val long = "word ".repeat(150) + "end."
        val html = "<p>$long</p><p>Short, with <a href=\"https://x.example/\">a link</a>.</p>"
        val items = body(html)
        assertTrue(items.size >= 4)
        assertTrue(items.all { it.spoken.isNotBlank() && it.spoken.length <= SPEECH_LIMIT })
        val page = collapse(long + " Short, with a link.")
        assertTrue(items.all { it.pageText == null || it.pageText in page })
    }

    @Test
    fun anEmptyBodyGivesTheTitleAndByline() {
        val s = speechScript("T", "", "B", io.github.reosam.rex.article.RewrittenPost(""), readFootnotes = false)
        assertEquals(listOf("T", "by B"), s.items.map { it.spoken })
    }

    @Test
    fun backAndForwardByParagraph() {
        val s = script("<p>One. Two.</p><p>Three.</p>")
        // title 0, byline 1, "One." 2, "Two." 3, "Three." 4
        assertEquals(4, s.nextParagraphStart(2))
        assertEquals(4, s.nextParagraphStart(3))
        assertNull(s.nextParagraphStart(4))
        assertEquals(2, s.previousParagraphStart(3), "back to the start of its own paragraph")
        assertEquals(1, s.previousParagraphStart(2), "already there: the paragraph before")
        assertEquals(0, s.previousParagraphStart(0))
        assertEquals(4, s.paragraphs)
    }
}
