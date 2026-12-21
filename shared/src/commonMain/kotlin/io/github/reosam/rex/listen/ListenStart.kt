package io.github.reosam.rex.listen

import io.github.reosam.rex.data.ListenPosition

// Where listening starts in a post (M7 Part 3). The reader's JavaScript is off, so Rex can't ask the page
// which paragraph is on screen; it estimates it from how far down the page the screen's top is, measured
// against the text: the script's page text laid end to end stands in for the page.

object ListenStart {
    /**
     * The sentence Listen starts at in the reader: where listening stopped in this version when the reader
     * is still showing that place ([followsListening]: it opened there or followed the highlight, and has
     * not been scrolled by hand since), otherwise the start of the paragraph at the top of the screen
     * ([viewTop] is the share of the page above it, 0 at the top), or the first sentence at the top.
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

    /**
     * The first sentence of the paragraph whose text lies [viewTop] of the way down the page; 0 when
     * [viewTop] is at the top. Rex's own words (the byline, "Table skipped.") are on no page and count nothing.
     */
    fun paragraphAt(script: SpeechScript, viewTop: Double): Int {
        if (script.size == 0 || viewTop <= TOP || viewTop.isNaN()) return 0
        val lengths = script.items.map { it.pageText?.length ?: 0 }
        val total = lengths.sum()
        if (total == 0) return 0
        val target = viewTop.coerceAtMost(1.0) * total
        var sum = 0
        var at = script.size - 1
        for ((i, n) in lengths.withIndex()) {
            sum += n
            if (n > 0 && sum > target) { at = i; break }
        }
        val paragraph = script.items[at].paragraph
        return script.items.indexOfFirst { it.paragraph == paragraph }
    }

    /** At or above this share of the page, the reader counts as at the top. */
    const val TOP = 0.005
}
