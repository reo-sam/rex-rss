package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase
import io.github.reosam.rex.source.FeedSource
import io.github.reosam.rex.source.RemoteEntry

/** A blog in search results. */
data class BlogRef(val feedId: Long, val title: String, val siteUrl: String, val feedUrl: String = "")

/**
 * The blogs matching [query] as it is typed, by title or address: titles that start with it, then titles
 * with a word that starts with it and addresses that start with it, then titles or addresses that contain it,
 * then titles that hold its letters in order. Alphabetical within each group.
 */
fun matchBlogs(blogs: List<BlogRef>, query: String): List<BlogRef> {
    val want = fold(query.trim())
    if (want.isEmpty()) return emptyList()
    return blogs.mapNotNull { b -> blogRank(b, want)?.let { it to b } }
        .sortedWith(compareBy({ it.first }, { fold(it.second.title) }))
        .map { it.second }
}

private fun blogRank(b: BlogRef, want: String): Int? {
    val title = fold(b.title)
    val addresses = listOf(b.siteUrl, b.feedUrl).filter { it.isNotEmpty() }.map { addressOf(it) }
    return when {
        title.startsWith(want) -> 0
        titleTokens(title).any { it.startsWith(want) } || addresses.any { it.startsWith(want) } -> 1
        title.contains(want) || addresses.any { it.contains(want) } -> 2
        want.length >= 3 && inOrder(title.filter { it.isLetterOrDigit() }, want.filter { it.isLetterOrDigit() }) -> 3
        else -> null
    }
}

/** An address without its scheme and "www.", lowercased: what someone would type to find it. */
private fun addressOf(url: String): String =
    url.lowercase().substringAfter("://").removePrefix("www.")

private fun inOrder(text: String, letters: String): Boolean {
    if (letters.isEmpty()) return false
    var i = 0
    for (c in text) if (i < letters.length && c == letters[i]) i++
    return i == letters.length
}

/**
 * The words of a search as the index splits text: runs of letters and digits, lowercased, diacritics left
 * for the index to fold. Everything else, quotes and minus signs included, separates words: search has no
 * operators of its own.
 */
fun searchWords(query: String): List<String> {
    val out = mutableListOf<String>()
    val word = StringBuilder()
    for (c in query) {
        if (c.isLetterOrDigit()) word.append(c.lowercaseChar())
        else if (word.isNotEmpty()) { out += word.toString(); word.clear() }
    }
    if (word.isNotEmpty()) out += word.toString()
    return out
}

/**
 * The FTS4 match expressions for [query]: every word must appear, and the last one may be the start of a
 * word while it is still being typed (not when the query ends in a space). Null when there are no words.
 * The words are lowercase, so none can be read as AND, OR, NOT or NEAR.
 */
fun searchExpression(query: String): SearchExpression? {
    val words = searchWords(query)
    if (words.isEmpty()) return null
    val typing = query.isNotEmpty() && query.last().isLetterOrDigit()
    val terms = words.mapIndexed { i, w -> if (typing && i == words.lastIndex) "$w*" else w }
    return SearchExpression(anywhere = terms.joinToString(" "), inTitle = terms.joinToString(" ") { "title:$it" })
}

data class SearchExpression(val anywhere: String, val inTitle: String)

/** A post in search results or the Everything view. */
data class FoundPost(
    val id: Long,
    val feedId: Long,
    val blogTitle: String,
    val title: String,
    val published: Long,
    val read: Boolean,
    /** The rule hiding the post, or null when Home shows it. */
    val rule: Rule?,
    /** One line of the post's text, around the match when the text matches. */
    val snippet: String,
    val inTitle: Boolean = false,
    /** In words; see [RexRepository.postLength]. */
    val length: Long = 0,
)

/**
 * A line of [text] around the first word starting with one of [words] (ignoring case and accents), or its
 * opening when none does. About [length] characters, cut at spaces, with an ellipsis where it was cut.
 */
fun snippet(text: String, words: List<String>, length: Int = 140): String {
    if (text.isEmpty()) return ""
    val folded = fold(text)
    val wanted = words.map { fold(it) }.filter { it.isNotEmpty() }
    var at = -1
    if (wanted.isNotEmpty()) {
        var i = 0
        while (i < folded.length && at < 0) {
            if (folded[i].isLetterOrDigit() && (i == 0 || !folded[i - 1].isLetterOrDigit()) &&
                wanted.any { folded.startsWith(it, i) }) at = i
            i++
        }
    }
    if (at < 0 || at < length / 3) {
        if (text.length <= length) return text
        val end = text.lastIndexOf(' ', length).takeIf { it > length / 2 } ?: length
        return text.substring(0, end).trimEnd() + "\u2026"
    }
    var start = at - length / 3
    start = text.indexOf(' ', start).takeIf { it in start until at }?.plus(1) ?: start
    var end = start + length
    if (end >= text.length) end = text.length
    else end = text.lastIndexOf(' ', end).takeIf { it > at } ?: end
    return "\u2026" + text.substring(start, end).trim() + if (end < text.length) "\u2026" else ""
}

/** Lowercase with the common Latin accents removed, one character for one, so positions still line up. */
internal fun fold(s: String): String {
    val sb = StringBuilder(s.length)
    for (c in s) {
        val l = c.lowercaseChar()
        val i = ACCENTED.indexOf(l)
        sb.append(if (i >= 0) PLAIN[i] else l)
    }
    return sb.toString()
}

private const val ACCENTED = "àáâãäåāăąçćĉċčďđèéêëēĕėęěĝğġģĥħìíîïĩīĭįıĵķĺļľŀłñńņňòóôõöøōŏőŕŗřśŝşšţťŧùúûüũūŭůűųŵýÿŷźżž"
private const val PLAIN = "aaaaaaaaacccccddeeeeeeeeegggghhiiiiiiiiijklllllnnnnoooooooooorrrssssttttuuuuuuuuuuwyyyzzz"

/** Post search over the stored posts. */
object PostSearch {
    /**
     * Posts matching [query], title matches first, then text matches, each newest first, a page at a time.
     * Hidden posts come too, with the rule that hides them.
     */
    fun find(db: RexDatabase, query: String, limit: Int, offset: Int = 0): List<FoundPost> {
        val expr = searchExpression(query) ?: return emptyList()
        val q = db.rexQueries
        val rules = RuleEngine.rules(q).associateBy { it.id }
        val words = searchWords(query)
        return q.searchPosts(expr.inTitle, expr.anywhere, limit.toLong(), offset.toLong()).executeAsList().map { r ->
            val text = q.searchText(r.id).executeAsOneOrNull()?.body.orEmpty()
            FoundPost(r.id, r.feedId, r.blogTitle, r.title, r.published, r.read != 0L, r.ruleId?.let { rules[it] },
                snippet(text, words), inTitle = r.inTitle == 1L, length = r.length ?: 0)
        }
    }

    /** Every stored post, newest first, a page at a time: the Everything view. */
    fun everything(db: RexDatabase, limit: Int, offset: Int = 0): List<FoundPost> {
        val q = db.rexQueries
        val rules = RuleEngine.rules(q).associateBy { it.id }
        return q.everything(limit.toLong(), offset.toLong()).executeAsList().map { r ->
            val text = q.searchText(r.id).executeAsOneOrNull()?.body.orEmpty()
            FoundPost(r.id, r.feedId, r.blogTitle, r.title, r.published, r.read != 0L, r.ruleId?.let { rules[it] },
                snippet(text, emptyList()), length = r.length ?: 0)
        }
    }

    /** The blogs Rex follows, for [matchBlogs]. */
    fun blogs(db: RexDatabase): List<BlogRef> =
        db.rexQueries.allFeeds().executeAsList().filter { it.removed == 0L }
            .map { BlogRef(it.id, it.title, it.siteUrl, it.feedUrl) }
}

/** A post the server found that Rex doesn't have, from a blog Rex follows. */
data class ServerPost(val entry: RemoteEntry, val blogTitle: String) {
    val snippet: String get() = snippet(plainText(entry.content), emptyList())
}

/**
 * Asks the server's own search for [query], passed as typed (Miniflux reads it with PostgreSQL's
 * websearch_to_tsquery), and keeps the posts Rex doesn't already have, from blogs it follows.
 * Null when the source has no search of its own (phone-only mode).
 */
suspend fun serverSearch(db: RexDatabase, source: FeedSource, query: String, limit: Int = 50): List<ServerPost>? {
    if (query.isBlank()) return emptyList()
    val found = source.search(query.trim(), limit) ?: return null
    val q = db.rexQueries
    val blogs = q.allFeeds().executeAsList().filter { it.removed == 0L }.associateBy { it.id }
    return found.filter { e -> blogs.containsKey(e.feedId) && q.entryById(e.id).executeAsOneOrNull() == null }
        .map { ServerPost(it, blogs.getValue(it.feedId).title) }
}
