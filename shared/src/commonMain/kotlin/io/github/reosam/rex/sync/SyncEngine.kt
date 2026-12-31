package io.github.reosam.rex.sync

import io.github.reosam.rex.data.Level
import io.github.reosam.rex.data.RexRepository
import io.github.reosam.rex.data.RexRepository.Companion.KEY_LAST_FULL_SYNC
import io.github.reosam.rex.data.RexRepository.Companion.KEY_LAST_SYNC_END
import io.github.reosam.rex.data.RexRepository.Companion.KEY_LAST_SYNC_ERROR
import io.github.reosam.rex.data.RexRepository.Companion.KEY_LAST_SYNC_START
import io.github.reosam.rex.data.RuleEngine
import io.github.reosam.rex.data.SearchIndex
import io.github.reosam.rex.data.SearchIndex.KEY_TAGS_BACKFILL
import io.github.reosam.rex.data.setTags
import io.github.reosam.rex.data.toDelete
import io.github.reosam.rex.data.unsubscribing
import io.github.reosam.rex.data.wordCount
import io.github.reosam.rex.db.RexDatabase
import io.github.reosam.rex.source.EntryQuery
import io.github.reosam.rex.source.FeedSource
import io.github.reosam.rex.source.RemoteCategory
import io.github.reosam.rex.source.RemoteEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

data class SyncReport(
    val full: Boolean,
    val pushed: Int,
    val fetched: Int,
    val markedGone: Int,
)

/**
 * Brings the local database in line with the server, and the server in line with what was read in Rex.
 *
 * 1. Sends queued read status and star changes (the outboxes). A change stays queued until the server
 *    accepts it.
 * 2. Refreshes categories and feeds.
 * 3. Posts. The first sync, and one sync a day, pages through every post on the server; a post that is
 *    no longer there is marked `serverGone`, never deleted. Other syncs fetch posts newer than the
 *    newest one here, then posts whose status or content changed since the last sync, using Miniflux's
 *    `changed_after` (every status change moves an entry's `changed_at`), so changes made in the
 *    Miniflux web interface show up.
 *
 * A post with a change still queued keeps its local read status and star.
 */
class SyncEngine(
    private val db: RexDatabase,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val q get() = db.rexQueries
    private val lock = Mutex()

    /**
     * The blogs the server deleted for Rex since it was started, in order. What was asked of the server before one
     * of them went, and is written here after, must not bring it back.
     */
    private val deleted = MutableStateFlow<List<Long>>(emptyList())

    /** Has the server delete a blog; throws when it couldn't be asked or refused. */
    suspend fun deleteFeed(source: FeedSource, feedId: Long) {
        source.deleteFeed(feedId)
        deleted.update { it + feedId }
    }

    /** [first] runs before anything else, as part of the sync: what it throws is why the sync failed. */
    suspend fun sync(source: FeedSource, forceFull: Boolean = false, first: suspend () -> Unit = {}): SyncReport = lock.withLock {
        val start = now()
        try {
            first()
            val report = doSync(source, start, forceFull)
            q.putValue(KEY_LAST_SYNC_START, start.toString())
            q.putValue(KEY_LAST_SYNC_END, now().toString())
            q.putValue(KEY_LAST_SYNC_ERROR, "")
            report
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            q.putValue(KEY_LAST_SYNC_ERROR, e.message ?: e::class.simpleName.orEmpty())
            throw e
        }
    }

    /** Stores one post the server's search found, as a sync would, so it opens like any other. */
    suspend fun keep(entry: RemoteEntry) = lock.withLock {
        store(listOf(entry))
        q.refreshLastPublished()
    }

    /** Sends only the outboxes; used right after a post is opened, read or starred. */
    suspend fun pushOutbox(source: FeedSource): Int = lock.withLock { push(source) }

    private suspend fun doSync(source: FeedSource, start: Long, forceFull: Boolean): SyncReport {
        val asked = deleted.value.size
        val pushed = push(source)
        // Phone-only mode fetches the blogs' feeds here; Miniflux has done it already. When fetching
        // fails (offline, or waiting for Wi-Fi) the rest still runs, so blogs just added show up, and the
        // error is reported at the end.
        val refreshError = try {
            source.refresh()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e
        }

        refreshFeeds(source)

        val lastFull = q.getValue(KEY_LAST_FULL_SYNC).executeAsOneOrNull()?.toLongOrNull()
        val lastStart = q.getValue(KEY_LAST_SYNC_START).executeAsOneOrNull()?.toLongOrNull()
        val empty = q.entryCount().executeAsOne() == 0L
        // Posts stored before Rex kept tags get theirs from one walk through every post
        val tagsBackfill = q.getValue(KEY_TAGS_BACKFILL).executeAsOneOrNull() != null
        val full = forceFull || empty || tagsBackfill || lastFull == null || lastStart == null ||
            start - lastFull > FULL_SYNC_EVERY_MS

        var fetched = 0
        var gone = 0
        if (full) {
            val seen = HashSet<Long>()
            var after = 0L
            while (true) {
                val page = source.entries(EntryQuery(afterEntryId = after))
                store(page.entries, tagsBackfill, asked)
                page.entries.forEach { seen += it.id }
                fetched += page.entries.size
                if (page.entries.size < EntryQuery.MAX_PAGE) break
                after = page.entries.last().id
            }
            db.transaction {
                q.allEntryIds().executeAsList().forEach { id ->
                    if (id !in seen) { q.markServerGone(id); gone++ }
                }
            }
            q.putValue(KEY_LAST_FULL_SYNC, start.toString())
            if (tagsBackfill) q.deleteValue(KEY_TAGS_BACKFILL)
        } else {
            // New posts
            var after = q.maxEntryId().executeAsOne().maxId ?: 0L
            while (true) {
                val page = source.entries(EntryQuery(afterEntryId = after))
                store(page.entries, asked = asked)
                fetched += page.entries.size
                if (page.entries.size < EntryQuery.MAX_PAGE) break
                after = page.entries.last().id
            }
            // Status and content changed since the last sync began, with a margin for clock skew
            val since = (lastStart!! - CHANGED_MARGIN_MS) / 1000
            after = 0L
            while (true) {
                val page = source.entries(EntryQuery(afterEntryId = after, changedAfterEpochSeconds = since))
                store(page.entries, asked = asked)
                fetched += page.entries.size
                if (page.entries.size < EntryQuery.MAX_PAGE) break
                after = page.entries.last().id
            }
        }
        q.refreshLastPublished()
        if (refreshError != null) throw refreshError
        return SyncReport(full, pushed, fetched, gone)
    }

    /**
     * Brings the categories and the list of blogs in line with the source, without their posts, and returns
     * the categories in the source's order. One transaction, so it may run beside a sync ("Add a blog" asks
     * which blogs the server has now while the first sync is still bringing posts).
     */
    suspend fun refreshFeeds(source: FeedSource): List<RemoteCategory> {
        val asked = deleted.value.size
        val categories = source.categories()
        val listed = source.feeds()
        db.transaction {
            val gone = deleted.value.drop(asked)
            val feeds = listed.filter { it.id !in gone }
            // Unsubscribed from in Rex, and still on the server until it has been told: they stay hidden
            val leaving = q.unsubscribing() + q.toDelete()
            categories.forEach { q.upsertCategory(it.id, it.title) }
            // Blogs never seen before start on the chosen level for new blogs (Shelf unless changed)
            val before = q.allFeeds().executeAsList().associateBy { it.id }
            val known = before.keys
            val startLevel = q.getValue(RexRepository.KEY_NEW_BLOG_LEVEL).executeAsOneOrNull()?.toLongOrNull()
                ?.let { Level.fromCode(it) } ?: Level.Shelf
            feeds.forEach { q.upsertFeed(it.id, it.title, it.siteUrl, it.feedUrl, it.categoryId, it.id) }
            // When each was first here, for the devices sharing with this one. The blogs of a first sync have been
            // on the server for who knows how long, so they count as older than anything said about them
            for (f in feeds) {
                val old = before[f.id]
                val added = if (old != null && (old.removed == 0L || old.id in leaving)) old.addedAt else if (before.isEmpty()) 0L else now()
                if (added != 0L) q.setFeedAddedAt(added, f.id)
                if (f.icon != null) q.setFeedIcon(f.icon, f.id)
            }
            if (startLevel != Level.Shelf) {
                var front = q.maxFrontOrder().executeAsOne().maxOrder ?: -1L
                for (f in feeds) {
                    if (f.id in known || q.levelFor(f.id).executeAsOneOrNull() != null) continue
                    val order = if (startLevel == Level.Front) ++front else 0L
                    // Nobody chose it, so it has no time and gives way to a choice made on another device
                    q.setLevel(f.id, startLevel.code, 0, order, 0, "", 0, "")
                }
            }
            q.markFeedsRemovedExcept(feeds.map { it.id })
            leaving.forEach { q.setFeedRemoved(2, it) }
        }
        return categories
    }

    private suspend fun push(source: FeedSource): Int = pushRead(source) + pushStars(source)

    /**
     * Sends queued stars. Miniflux only toggles a star, so each post's server state is read first and
     * toggled only when it differs from the wanted state; a retry after a lost answer, or a double tap,
     * therefore never flips it the wrong way. A post the server no longer has is dropped from the queue.
     */
    private suspend fun pushStars(source: FeedSource): Int {
        var sent = 0
        for (row in q.pendingStars().executeAsList()) {
            val wanted = row.starred != 0L
            try {
                val current = source.isStarred(row.entryId)
                if (current != null && current != wanted) {
                    source.toggleStarred(row.entryId)
                    // Confirm: a toggle racing another client's must not leave the star the wrong way round
                    if (source.isStarred(row.entryId) != wanted) throw IllegalStateException("star didn't take")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                q.starOutboxFailed(e.message ?: "failed", row.entryId)
                throw e
            }
            q.removeStarFromOutbox(row.entryId, row.queuedAt)
            sent++
        }
        return sent
    }

    private suspend fun pushRead(source: FeedSource): Int {
        val pending = q.pendingOutbox().executeAsList()
        if (pending.isEmpty()) return 0
        var sent = 0
        for ((read, rows) in pending.groupBy { it.read != 0L }) {
            try {
                source.setRead(rows.map { it.entryId }, read)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                db.transaction { rows.forEach { q.outboxFailed(e.message ?: "failed", it.entryId) } }
                throw e
            }
            // A row queued again while sending has a newer queuedAt and stays for the next sync
            db.transaction { rows.forEach { q.removeFromOutbox(it.entryId, it.queuedAt) } }
            sent += rows.size
        }
        return sent
    }

    /**
     * Writes posts, their tags (when the source reports them) and their search index entries.
     * [allTags]: rewrite the tags even of posts that haven't changed, to fill in tags for posts stored
     * before Rex kept them. [asked]: how many blogs were [deleted] when the server was asked for these.
     */
    private fun store(entries: List<RemoteEntry>, allTags: Boolean = false, asked: Int = deleted.value.size) {
        if (entries.isEmpty()) return
        db.transaction {
            val rules = RuleEngine.rules(q)
            val gone = deleted.value.drop(asked)
            for (e in entries) {
                if (e.feedId in gone) continue
                // Already here as it is (changed_after's margin, or phone-only mode reading its own posts back)
                val have = q.entryChangedAt(e.id).executeAsOneOrNull()
                if (have != null && have.changedAt == e.changedAt && have.serverGone == 0L) {
                    if (allTags && e.tags != null) {
                        q.setTags(e.id, e.tags)
                        if (rules.any { it.kind == io.github.reosam.rex.data.RuleKind.Tagged }) {
                            RuleEngine.refresh(q, rules, e.id, e.feedId, e.title, wordCount(e.content).toLong(), e.tags)
                        }
                    }
                    continue
                }
                val queued = q.outboxFor(e.id).executeAsOneOrNull()
                val read = queued?.read ?: if (e.read) 1L else 0L
                val starred = q.starOutboxFor(e.id).executeAsOneOrNull()?.starred ?: if (e.starred) 1L else 0L
                val words = wordCount(e.content).toLong()
                q.upsertEntry(
                    e.id, e.feedId, e.title, e.url, e.author, e.published, e.changedAt,
                    words, read, starred,
                )
                q.upsertContent(e.id, e.content)
                if (e.tags != null) q.setTags(e.id, e.tags)
                SearchIndex.index(q, e.id, e.title, e.content, q.fullContentFor(e.id).executeAsOneOrNull()?.content)
                RuleEngine.refresh(q, rules, e.id, e.feedId, e.title, words, e.tags)
            }
        }
    }

    companion object {
        /** How often a sync walks every post to find the ones Miniflux deleted. */
        const val FULL_SYNC_EVERY_MS = 24L * 60 * 60 * 1000
        const val CHANGED_MARGIN_MS = 5L * 60 * 1000
    }
}
