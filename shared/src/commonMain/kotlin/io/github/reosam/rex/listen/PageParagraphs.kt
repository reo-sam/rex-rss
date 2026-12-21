package io.github.reosam.rex.listen

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element
import io.github.reosam.rex.article.RewrittenPost

// The page's paragraphs (M7 Part 3.1). Listen starts at the first paragraph whose top is on screen. The
// reader runs no JavaScript, so Rex can't ask the page where its paragraphs are. On Android each paragraph
// carries an invisible mark that the web view's find can count; elsewhere, and when the find doesn't answer,
// the paragraph is estimated from how tall the page's paragraphs are ([PageLayout]).

/** The text of a paragraph mark: a string no post contains, for the web view's find. */
const val PARAGRAPH_MARK = "\u2042rx\u2042"

/** A paragraph mark as the reader's page holds it. The stylesheet makes it take no room (class rex-pm). */
const val PARAGRAPH_MARK_HTML = """<span class="rex-pm" aria-hidden="true">$PARAGRAPH_MARK</span>"""

/**
 * The text of the mark at the top of the post's body, found just before the paragraph marks. The web view's
 * find starts from its last match: after the match it left when that match is on screen, at the top of the
 * screen when it isn't. On the owner's phone the sentence just read, still on screen, made the find skip
 * its paragraph. Finding this mark first leaves the last match at the top of the body: off screen, so the
 * paragraph marks' find starts at the top of the screen; on screen, so it starts at the first paragraph.
 */
const val TOP_MARK = "\u2042rt\u2042"

/** The top mark as the reader's page holds it, before the body's first paragraph mark. */
const val TOP_MARK_HTML = """<span class="rex-pm" aria-hidden="true">$TOP_MARK</span>"""

/** The body the reader shows, with [marks] paragraph marks in it (0 when it has none). */
data class MarkedBody(val html: String, val marks: Int)

/**
 * [shown]'s body with a mark at the start of each paragraph of the page that the speech script counts
 * ([SpeechItem.onPage]): the same walk numbers both. Never throws and never changes the body otherwise:
 * when the marked body without its marks isn't [shown]'s body exactly, or the post holds the mark's text
 * itself, the body comes back unmarked.
 */
fun markParagraphs(shown: RewrittenPost): MarkedBody {
    val unmarked = MarkedBody(shown.body, 0)
    if (shown.body.contains(PARAGRAPH_MARK) || shown.body.contains(TOP_MARK)) return unmarked
    return try {
        val doc = Ksoup.parseBodyFragment(shown.body)
        doc.outputSettings().prettyPrint(false)
        val body = doc.body()
        val walk = ScriptBuilder(shown, readFootnotes = false, limit = SPEECH_LIMIT, marking = true)
        walk.walkBody(body)
        if (walk.starts.isEmpty()) return unmarked
        for (start in walk.starts) start.before(markElement())
        val html = body.html()
        if (html.replace(PARAGRAPH_MARK_HTML, "") != shown.body) unmarked else MarkedBody(html, walk.starts.size)
    } catch (e: Throwable) {
        unmarked
    }
}

private fun markElement(): Element =
    Element("span").attr("class", "rex-pm").attr("aria-hidden", "true").appendText(PARAGRAPH_MARK)

/**
 * One paragraph of the page's body: [before] is the room pictures take between the paragraph before and
 * this one, [size] the paragraph's own (its pictures included). Both in characters of text.
 */
data class PageParagraph(val before: Int, val size: Int)

/**
 * How tall the page is, measured in characters of text: [header] for the title and byline, the body's
 * [paragraphs], and [trailing] pictures after the last paragraph. A rough model of the page, good enough to
 * tell which paragraph is near the top of the screen.
 */
data class PageLayout(val header: Int, val paragraphs: List<PageParagraph>, val trailing: Int = 0) {
    /**
     * The first paragraph that begins at or below [viewTop] of the way down the page (0 at the top, 1 at
     * the end), not the one cut by the top of the screen; the last paragraph when none begins below it.
     * Null when the page has no paragraphs.
     */
    fun paragraphAt(viewTop: Double): Int? {
        if (paragraphs.isEmpty()) return null
        val total = header + paragraphs.sumOf { it.before + it.size + GAP } + trailing + END
        val target = viewTop.coerceIn(0.0, 1.0) * total
        var at = header.toDouble()
        for ((i, p) in paragraphs.withIndex()) {
            if (at + p.before >= target) return i
            at += p.before + p.size + GAP
        }
        return paragraphs.size - 1
    }

    companion object {
        /** A picture or a player: about as tall as this many characters of text. */
        const val PICTURE = 400

        /** A heading counts as at least a short paragraph: larger type and space around it. */
        const val SHORT_PARAGRAPH = 100

        /** The space between two paragraphs. */
        const val GAP = 40

        /** The end of the page: thumbs-down, the blog's link and the space under the reader's bar. */
        const val END = 200

        /** A heading [length] characters long. */
        fun heading(length: Int): Int = maxOf(length * 3 / 2, SHORT_PARAGRAPH)
    }
}

/** The layout of a script made by hand: each page paragraph as tall as its text, no pictures. */
internal fun SpeechScript.layoutFromText(): PageLayout {
    val sizes = IntArray(pageParagraphs)
    for (item in items) item.onPage?.let { sizes[it] += item.pageText?.length ?: 0 }
    return PageLayout(0, sizes.map { PageParagraph(0, it) })
}
