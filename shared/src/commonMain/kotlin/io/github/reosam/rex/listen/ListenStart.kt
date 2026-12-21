package io.github.reosam.rex.listen

import io.github.reosam.rex.data.ListenPosition

// Where listening starts in a post (M7 Parts 3 and 3.1): where it stopped, when the reader still shows that
// place, or the first paragraph whose top is on screen. The reader's JavaScript is off, so Rex can't ask the
// page where its paragraphs are; the paragraph is estimated from the page's layout (PageLayout). Part 3.1 also
// tried marks at each paragraph's start counted with the web view's find; on the owner's phone the find
// started after its last match, not at the screen, so the marks were taken out again.

object ListenStart {
    /**
     * The sentence Listen starts at in the reader: where listening stopped in this version when the reader
     * is still showing that place ([followsListening]: it opened there or followed the highlight, and has
     * not been scrolled by hand since), otherwise [fromScreen]'s, by estimate.
     */
    fun inReader(post: ListenPost, saved: ListenPosition?, followsListening: Boolean, viewTop: Double): Int {
        if (followsListening) resumable(saved, post)?.let { return it }
        return paragraphAt(post.script, viewTop)
    }

    /** [saved]'s sentence when it is for [post]'s version and not its last sentence; null otherwise. */
    fun resumable(saved: ListenPosition?, post: ListenPost): Int? {
        if (saved == null || saved.entryId != post.entryId || saved.full != post.full) return null
        return saved.sentence.takeIf { it in 0 until post.script.size - 1 }
    }

    /** Where Listen starts from the screen. */
    data class ScreenStart(
        /** The sentence to start at. */
        val sentence: Int,
        /** The page paragraph it starts ([SpeechItem.onPage]); null at the top of the post. */
        val pageParagraph: Int?,
    ) {
        /** For debug builds, above the reader's bar: "Start: paragraph 12", counting from 1. */
        val note: String get() = if (pageParagraph == null) "Start: the top" else "Start: paragraph ${pageParagraph + 1}"
    }

    /**
     * The start of the first paragraph that begins at or below the top of the screen, by estimate from the
     * page's layout. [charsAbove] is how much text, in characters, stands above the screen (from how far
     * down the page it is); without it, [viewTop], the share of the page above the screen (0 at the top),
     * which pictures further down that haven't loaded yet make too large. At the top of the page: the title.
     */
    fun fromScreen(script: SpeechScript, viewTop: Double, charsAbove: Double? = null): ScreenStart {
        if (script.size == 0 || viewTop <= TOP || viewTop.isNaN()) return ScreenStart(0, null)
        val layout = script.layout ?: script.layoutFromText()
        val estimate = (if (charsAbove != null && !charsAbove.isNaN()) layout.paragraphAtChars(charsAbove) else layout.paragraphAt(viewTop))
            ?: return ScreenStart(0, null)
        val start = script.pageParagraphStart(estimate) ?: return ScreenStart(0, null)
        return ScreenStart(start, estimate)
    }

    /** The first sentence of the first paragraph that begins at or below [viewTop], by estimate; 0 at the top. */
    fun paragraphAt(script: SpeechScript, viewTop: Double): Int = fromScreen(script, viewTop).sentence

    /** At or above this share of the page, the reader counts as at the top. */
    const val TOP = 0.005
}
