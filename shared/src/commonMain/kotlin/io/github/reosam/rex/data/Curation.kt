package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase
import io.github.reosam.rex.db.RexQueries

/**
 * A post's tags as Rex keeps them: trimmed, inner spaces collapsed, empty ones dropped, and each tag once,
 * whatever its case (the first spelling wins).
 */
fun cleanTags(tags: List<String>): List<String> {
    val seen = HashSet<String>()
    return tags.map { it.replace(spaces, " ").trim() }.filter { it.isNotEmpty() && seen.add(it.lowercase()) }
}

/** Replaces post [entryId]'s tags. Call inside a transaction. */
fun RexQueries.setTags(entryId: Long, tags: List<String>) {
    deleteTagsOf(entryId)
    cleanTags(tags).forEach { insertTag(entryId, it) }
}

private val spaces = Regex("\\s+")
private val dropped = Regex("(?is)<(script|style|svg|math)\\b.*?</\\1\\s*>")
private val markup = Regex("<[^>]*>")
private val entity = Regex("&(#[0-9]+|#[xX][0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]*);")
private val named = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
    "rsquo" to "\u2019", "lsquo" to "\u2018", "rdquo" to "\u201D", "ldquo" to "\u201C",
    "mdash" to "\u2014", "ndash" to "\u2013", "hellip" to "\u2026",
)

/** The words of an HTML body, for the search index: markup removed, entities decoded, spaces collapsed. */
fun plainText(html: String): String {
    if (html.isEmpty()) return ""
    val text = html.replace(dropped, " ").replace(markup, " ").replace(entity) { m ->
        val name = m.groupValues[1]
        when {
            name.startsWith("#x") || name.startsWith("#X") -> name.drop(2).toIntOrNull(16)?.let(::codePointText)
            name.startsWith("#") -> name.drop(1).toIntOrNull()?.let(::codePointText)
            else -> named[name]
        } ?: " "
    }
    return text.replace(spaces, " ").trim()
}

private fun codePointText(cp: Int): String? = when {
    cp in 0..0xFFFF -> cp.toChar().toString()
    cp in 0x10000..0x10FFFF -> {
        val v = cp - 0x10000
        charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
    }
    else -> null
}

/**
 * The search index: each post's title and text, and its full article's text once fetched. Posts stored
 * before the index existed are added a batch at a time by [backfill].
 */
object SearchIndex {
    /** (Re)indexes one post. Call inside a transaction. */
    fun index(q: RexQueries, entryId: Long, title: String, content: String, fullContent: String? = null) {
        q.unindexEntry(entryId)
        val body = if (fullContent.isNullOrEmpty()) plainText(content) else plainText(content) + "\n" + plainText(fullContent)
        q.indexEntry(entryId, title, body)
    }

    /** Re-reads post [entryId] and indexes it again, e.g. after its full article arrives. */
    fun reindex(q: RexQueries, entryId: Long) {
        val e = q.entryById(entryId).executeAsOneOrNull() ?: return
        index(q, entryId, e.title, q.contentById(entryId).executeAsOneOrNull().orEmpty(),
            q.fullContentFor(entryId).executeAsOneOrNull()?.content)
    }

    /** Whether posts stored before the index existed are still being added. */
    fun backfillPending(db: RexDatabase): Boolean =
        db.rexQueries.getValue(KEY_SEARCH_BACKFILL).executeAsOneOrNull() != null

    /**
     * Indexes up to [batch] posts that aren't in the index yet. Returns how many; 0 means every post is
     * in, and the backfill is over.
     */
    fun backfill(db: RexDatabase, batch: Int = 200): Int {
        val q = db.rexQueries
        return db.transactionWithResult {
            val rows = q.unindexedEntries(batch.toLong()).executeAsList()
            rows.forEach { index(q, it.id, it.title, it.content, it.fullContent) }
            if (rows.isEmpty()) q.deleteValue(KEY_SEARCH_BACKFILL)
            rows.size
        }
    }

    const val KEY_SEARCH_BACKFILL = "searchBackfill"
    const val KEY_TAGS_BACKFILL = "tagsBackfill"
}
