package io.github.reosam.rex.listen

import io.github.reosam.rex.data.ListenPosition

// Where listening starts in a post (M7 Parts 3 and 3.1): where it stopped, when the reader still shows that
// place, or the first paragraph whose top is on screen. The reader's JavaScript is off, so Rex can't ask the
// page where its paragraphs are: on Android the web view's find counts the paragraph marks above the screen
// (markParagraphs); otherwise, and as the fallback, the paragraph is estimated from the page's layout.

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

    /** Where Listen starts from the screen, and how it was chosen. */
    data class ScreenStart(
        /** The sentence to start at. */
        val sentence: Int,
        /** The page paragraph it starts ([SpeechItem.onPage]); null at the top of the post. */
        val pageParagraph: Int?,
        /** Chosen by the web view's find of the paragraph marks, not estimated. */
        val byMarks: Boolean,
    ) {
        /** For debug builds, above the reader's bar: "Start: paragraph 12 (marks)", counting from 1. */
        val note: String get() = if (pageParagraph == null) "Start: the top" else
            "Start: paragraph ${pageParagraph + 1} (${if (byMarks) "marks" else "estimate"})"
    }

    /**
     * The start of the first paragraph whose top is on screen. [firstMark] is the first paragraph mark at
     * or below the top of the screen, as the web view's find reported it (counted from 0), or null when the
     * find wasn't made or didn't answer; [viewTop] is the share of the page above the screen (0 at the top),
     * for the estimate. At the top of the page: the title.
     */
    fun fromScreen(script: SpeechScript, firstMark: Int?, viewTop: Double): ScreenStart {
        if (script.size == 0 || viewTop <= TOP || viewTop.isNaN()) return ScreenStart(0, null, false)
        val layout = script.layout ?: script.layoutFromText()
        val estimate = layout.paragraphAt(viewTop)
        if (firstMark != null && firstMark in 0 until script.pageParagraphs) {
            // With no mark below the top of the screen (the last paragraph begins above it), the find comes
            // round to the first mark again; the estimate, near the end of the post, knows better
            val wrapped = firstMark == 0 && estimate != null && estimate > layout.paragraphs.size / 2
            // A web view that starts its find from the last match, not from the screen (the emulator's does),
            // answers the first paragraph or two wherever the screen is; well down the post, that's wrong
            val fromTheTop = firstMark <= 1 && estimate != null && estimate >= FAR_DOWN
            if (!wrapped && !fromTheTop) script.pageParagraphStart(firstMark)?.let { return ScreenStart(it, firstMark, true) }
        }
        val start = estimate?.let(script::pageParagraphStart) ?: return ScreenStart(0, null, false)
        return ScreenStart(start, estimate, false)
    }

    /** The first sentence of the first paragraph that begins at or below [viewTop], by estimate; 0 at the top. */
    fun paragraphAt(script: SpeechScript, viewTop: Double): Int = fromScreen(script, null, viewTop).sentence

    /** The estimated page paragraph past which an answer of the first paragraph or two can't be right. */
    const val FAR_DOWN = 6

    /** At or above this share of the page, the reader counts as at the top. */
    const val TOP = 0.005
}
