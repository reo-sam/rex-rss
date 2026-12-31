package io.github.reosam.rex.local

import io.github.reosam.rex.data.RuleEngine
import io.github.reosam.rex.data.SearchIndex
import io.github.reosam.rex.data.SharedKind
import io.github.reosam.rex.data.changeTime
import io.github.reosam.rex.data.feedKey
import io.github.reosam.rex.data.forgetRemoved
import io.github.reosam.rex.data.removedAt
import io.github.reosam.rex.data.setTags
import io.github.reosam.rex.data.wordCount
import io.github.reosam.rex.db.RexDatabase
import kotlin.time.Clock

/** What one stored feed changed. */
data class StoreResult(val added: Int, val updated: Int, val unchanged: Int)

/**
 * Phone-only mode's own record of blogs and posts. Posts go straight into the same Entry and EntryContent
 * rows a Miniflux sync writes, so every screen reads them unchanged; this class decides which rows.
 *
 * Each post gets a stable local id the first time its key is seen (see [ParsedEntry.key]). The same key
 * again with the same text changes nothing; with new text, the post is updated in place, keeping its id,
 * read status, star and reading position. A post pruned for age is never added back.
 */
class LocalStore(
    private val db: RexDatabase,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val q get() = db.rexQueries

    /** Adds a blog by its feed address, or returns the id it already has. */
    fun subscribe(feedUrl: String, title: String, siteUrl: String = ""): Long = db.transactionWithResult {
        // Later than its removal, here or on a device sharing with this one
        val at = changeTime(now(), q.removedAt(SharedKind.Blog, feedKey(feedUrl)))
        q.forgetRemoved(SharedKind.Blog, feedKey(feedUrl))
        q.localFeedByUrl(feedUrl).executeAsOneOrNull()?.let { existing ->
            // Unsubscribed but not yet deleted (Undo still offered): subscribing again brings it back
            if (existing.removedAt != null) {
                q.setLocalFeedRemoved(null, existing.id)
                q.setFeedRemoved(0, existing.id)
                q.setLocalFeedAdded(at, "", existing.id)
            }
            existing.id
        } ?: run {
            q.insertLocalFeed(feedUrl, title, siteUrl, at)
            q.lastInsertedId().executeAsOne()
        }
    }

    /** Stores what [feed] says now for blog [feedId]. Its title and site address are kept up to date too. */
    fun store(feedId: Long, feed: ParsedFeed): StoreResult {
        var added = 0
        var updated = 0
        var unchanged = 0
        val n = now()
        db.transaction {
            val rules = RuleEngine.rules(q)
            q.localFeedById(feedId).executeAsOneOrNull()?.let { row ->
                val title = feed.title.ifEmpty { row.title }
                val site = feed.siteUrl.ifEmpty { row.siteUrl }
                if (title != row.title || site != row.siteUrl) q.updateLocalFeedInfo(title, site, feedId)
                if (feed.icon != row.feedIcon) q.setLocalFeedsOwnIcon(feed.icon, feedId)
            }
            // Oldest first, so ids grow with the order the blog published in
            for (e in feed.entries.asReversed()) {
                val hash = stableHash(listOf(e.title, e.url, e.author, e.published?.toString().orEmpty(), e.content).joinToString("\u0000"))
                val known = q.localEntryByKey(feedId, e.key).executeAsOneOrNull()
                when {
                    known == null -> {
                        q.insertLocalEntry(feedId, e.key, hash, n)
                        val id = q.lastInsertedId().executeAsOne()
                        q.upsertEntry(id, feedId, e.title, e.url, e.author, e.published ?: n, n,
                            wordCount(e.content).toLong(), 0, 0)
                        q.upsertContent(id, e.content)
                        q.setTags(id, e.tags)
                        SearchIndex.index(q, id, e.title, e.content)
                        RuleEngine.refresh(q, rules, id, feedId, e.title, wordCount(e.content).toLong(), e.tags)
                        added++
                    }
                    known.pruned != 0L -> unchanged++
                    known.hash == hash -> {
                        // Tags aren't part of the hash: posts stored before Rex kept tags get theirs here
                        q.setTags(known.entryId, e.tags)
                        if (rules.any { it.kind == io.github.reosam.rex.data.RuleKind.Tagged }) {
                            val stored = q.entryById(known.entryId).executeAsOneOrNull()
                            if (stored != null) RuleEngine.refresh(q, rules, known.entryId, feedId, stored.title, stored.wordCount, e.tags)
                        }
                        unchanged++
                    }
                    else -> {
                        val published = e.published ?: q.entryById(known.entryId).executeAsOneOrNull()?.published ?: known.firstSeen
                        q.updateEntryText(e.title, e.url, e.author, published, n, wordCount(e.content).toLong(), known.entryId)
                        q.upsertContent(known.entryId, e.content)
                        q.setLocalEntryHash(hash, known.entryId)
                        q.setTags(known.entryId, e.tags)
                        SearchIndex.reindex(q, known.entryId)
                        RuleEngine.refresh(q, rules, known.entryId, feedId, e.title, wordCount(e.content).toLong(), e.tags)
                        updated++
                    }
                }
            }
        }
        return StoreResult(added, updated, unchanged)
    }
}
