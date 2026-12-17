package io.github.reosam.rex.article

/**
 * A footnote, kept for the reader's note sheet: [label] is what the post shows at the reference ("1"),
 * [html] the note's text with its back-link taken out.
 */
data class PostNote(val label: String, val html: String)

/**
 * A post body made ready for the reader, whose WebView runs no script: footnote references point at
 * `rex-note:` addresses; links within the post become bare `#id` (in a note's copy, `rex-jump:`). [notes] holds each footnote by its id.
 */
data class RewrittenPost(val body: String, val notes: Map<String, PostNote> = emptyMap())

/** Footnote references: tapping one opens the note in a sheet. The rest is the note's id, encoded. */
const val NOTE_SCHEME = "rex-note:"

/** Links to another place in the same post (contents lists, "see above"), followed by a Back chip. */
const val JUMP_SCHEME = "rex-jump:"

/** An image to look at full screen: `rex-image:` and the encoded address of its largest version. */
const val IMAGE_SCHEME = "rex-image:"

/**
 * Rewrites a post's HTML for the reader, once per post. Never throws: on any error the post is shown as
 * it came, without footnote sheets.
 */
fun rewritePost(html: String, baseUrl: String): RewrittenPost =
    try {
        rewritePostHtml(html, baseUrl)
    } catch (e: Throwable) {
        RewrittenPost(html)
    }

/** The rewriting itself, with jsoup (shared by both JVM platforms). May throw; call [rewritePost]. */
internal expect fun rewritePostHtml(html: String, baseUrl: String): RewrittenPost

/** Percent-encodes [s] as UTF-8, leaving only letters, digits and `-._~`, for a `rex-…:` address. */
fun encodeRexPart(s: String): String = buildString {
    for (b in s.encodeToByteArray()) {
        val c = (b.toInt() and 0xff)
        val ch = c.toChar()
        if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch in "-._~") append(ch)
        else { append('%'); append(HEX[c shr 4]); append(HEX[c and 15]) }
    }
}

/** Undoes [encodeRexPart]; malformed escapes are kept as written. */
fun decodeRexPart(s: String): String {
    val out = ArrayList<Byte>(s.length)
    var i = 0
    while (i < s.length) {
        val ch = s[i]
        if (ch == '%' && i + 2 < s.length) {
            val hi = s[i + 1].digitToIntOrNull(16)
            val lo = s[i + 2].digitToIntOrNull(16)
            if (hi != null && lo != null) {
                out.add(((hi shl 4) or lo).toByte()); i += 3; continue
            }
        }
        // A character outside the escapes, kept whole (both halves of a surrogate pair)
        val end = if (ch.isHighSurrogate() && i + 1 < s.length) i + 2 else i + 1
        for (b in s.substring(i, end).encodeToByteArray()) out.add(b)
        i = end
    }
    return out.toByteArray().decodeToString()
}

private const val HEX = "0123456789ABCDEF"
