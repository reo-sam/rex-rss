package io.github.reosam.rex.listen

// The page's paragraphs (M7 Part 3.1). Listen starts at the first paragraph whose top is on screen. The
// reader runs no JavaScript, so Rex can't ask the page where its paragraphs are: it estimates which paragraph
// is at the top of the screen from how tall the page's paragraphs are ([PageLayout]), measured in characters
// of text by the speech script's own walk of the body, so its paragraphs are the script's.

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
        val total = header + paragraphs.sumOf { it.before + it.size + GAP } + trailing + END
        return paragraphAtChars(viewTop.coerceIn(0.0, 1.0) * total)
    }

    /** The same, with the top of the screen [target] characters of text down the page. */
    fun paragraphAtChars(target: Double): Int? {
        if (paragraphs.isEmpty()) return null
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
