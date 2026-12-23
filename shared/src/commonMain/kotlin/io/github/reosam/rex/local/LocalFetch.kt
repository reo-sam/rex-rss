package io.github.reosam.rex.local

import io.github.reosam.rex.data.SharedKind
import io.github.reosam.rex.data.changeTime
import io.github.reosam.rex.data.feedKey
import io.github.reosam.rex.data.forgetRemoved
import io.github.reosam.rex.data.rememberRemoved
import io.github.reosam.rex.data.removedAt
import io.github.reosam.rex.db.RexDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/** What a blog's server answered to one feed request. */
sealed class FeedResponse {
    /**
     * @param url the address the feed came from, after any redirects (relative links resolve against it)
     * @param movedTo where permanent redirects (301, 308) point; the stored address moves there
     */
    class Fetched(
        val url: String,
        val movedTo: String?,
        val etag: String?,
        val lastModified: String?,
        val body: ByteArray,
    ) : FeedResponse()

    /** 304: nothing new since the validators sent. */
    class NotModified(val movedTo: String?, val etag: String?, val lastModified: String?) : FeedResponse()
}

/**
 * Why a feed couldn't be fetched, in the plain words the blog's page shows after "Couldn't fetch since
 * 12 Dec:". [noNetwork] is set when nothing answered at all, which may be the phone's connection.
 */
class FeedFetchException(val reason: String, val noNetwork: Boolean = false, cause: Throwable? = null) :
    Exception(reason, cause)

/** Downloads one feed. Conditional: sends the validators from the last answer. */
fun interface FeedFetcher {
    suspend fun fetch(url: String, etag: String?, lastModified: String?): FeedResponse
}

/** The User-Agent phone-only mode sends to every blog: says plainly what is asking and where to find it. */
fun feedUserAgent(version: String) = "Rex/$version (+https://github.com/reo-sam/rex-rss)"

data class FetchReport(
    /** Blogs asked for their feed this time; the others are waiting out a backoff. */
    val asked: Int,
    val changed: Int,
    val notModified: Int,
    val failed: Int,
    val added: Int,
    val updated: Int,
    val pruned: Int,
)

/**
 * Phone-only mode's fetching: every blog whose backoff has run out, at most [MAX_CONCURRENT] at a time.
 * Posts go through [LocalStore]; each blog then keeps its [KEEP_POSTS] newest posts plus every starred
 * post and every post Rex opened.
 *
 * A blog that fails waits 1 hour, then 6, then 24 before it is asked again, and keeps the reason for its
 * page. Rex never drops a subscription by itself. When every blog fails without any answer at all, the
 * phone is probably offline: nothing is counted against the blogs.
 */
class LocalFetch(
    private val db: RexDatabase,
    private val fetcher: FeedFetcher,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val q get() = db.rexQueries
    private val store = LocalStore(db, now)
    private val writing = Mutex()

    private sealed class Outcome {
        class Parsed(val feedId: Long, val response: FeedResponse.Fetched, val feed: ParsedFeed) : Outcome()
        class Unchanged(val feedId: Long, val response: FeedResponse.NotModified) : Outcome()
        class Failed(val feedId: Long, val error: FeedFetchException) : Outcome()
    }

    /** Fetches every blog that is due; [feedIds] limits it to those blogs (due or not). */
    suspend fun fetch(feedIds: Collection<Long>? = null): FetchReport {
        val due = if (feedIds == null) q.localFeedsDue(now()).executeAsList()
        else q.localFeeds().executeAsList().filter { it.id in feedIds }
        if (due.isEmpty()) return FetchReport(0, 0, 0, 0, 0, 0, 0)

        val limit = Semaphore(MAX_CONCURRENT)
        val outcomes = coroutineScope {
            due.map { feed ->
                async {
                    limit.withPermit {
                        try {
                            when (val r = fetcher.fetch(feed.feedUrl, feed.etag, feed.lastModified)) {
                                is FeedResponse.NotModified -> Outcome.Unchanged(feed.id, r)
                                is FeedResponse.Fetched -> {
                                    val parsed = withContext(Dispatchers.Default) {
                                        try {
                                            parseFeed(r.body, r.url)
                                        } catch (e: NotAFeedException) {
                                            throw FeedFetchException("not a feed", cause = e)
                                        }
                                    }
                                    Outcome.Parsed(feed.id, r, parsed)
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: FeedFetchException) {
                            Outcome.Failed(feed.id, e)
                        } catch (e: Exception) {
                            Outcome.Failed(feed.id, FeedFetchException("couldn't read the feed", cause = e))
                        }
                    }
                }
            }.awaitAll()
        }

        val offline = outcomes.all { it is Outcome.Failed && it.error.noNetwork }
        var added = 0
        var updated = 0
        var pruned = 0
        writing.withLock {
            val at = now()
            for (o in outcomes) when (o) {
                is Outcome.Parsed -> {
                    val result = store.store(o.feedId, o.feed)
                    added += result.added
                    updated += result.updated
                    pruned += prune(o.feedId)
                    move(o.feedId, o.response.movedTo)
                    q.localFetchWorked(o.response.etag, o.response.lastModified, at, o.feedId)
                }
                is Outcome.Unchanged -> {
                    move(o.feedId, o.response.movedTo)
                    val old = q.localFeedById(o.feedId).executeAsOneOrNull()
                    q.localFetchWorked(o.response.etag ?: old?.etag, o.response.lastModified ?: old?.lastModified, at, o.feedId)
                }
                is Outcome.Failed -> if (!offline) {
                    val failures = (q.localFeedById(o.feedId).executeAsOneOrNull()?.failures ?: 0) + 1
                    q.localFetchFailed(at, o.error.reason, at + backoffAfter(failures), o.feedId)
                }
            }
        }
        if (offline) throw FeedFetchException("Couldn't reach any blog. Is the device online?", noNetwork = true)
        return FetchReport(
            asked = due.size,
            changed = outcomes.count { it is Outcome.Parsed },
            notModified = outcomes.count { it is Outcome.Unchanged },
            failed = outcomes.count { it is Outcome.Failed },
            added = added,
            updated = updated,
            pruned = pruned,
        )
    }

    /** Removes a blog's posts beyond its newest [KEEP_POSTS], keeping starred posts and those Rex opened. */
    fun prune(feedId: Long): Int {
        val ids = q.prunable(feedId, KEEP_POSTS.toLong()).executeAsList()
        if (ids.isEmpty()) return 0
        db.transaction {
            ids.chunked(500).forEach { chunk ->
                q.deleteEntries(chunk)
                q.deleteContents(chunk)
                q.deletePositions(chunk)
                q.deleteFullContents(chunk)
                q.deleteOutboxRows(chunk)
                q.deleteStarOutboxRows(chunk)
                q.deleteTagsIn(chunk)
                q.unindexEntries(chunk)
                q.deleteHiddenIn(chunk)
                q.deleteDislikesIn(chunk)
                q.markLocalEntriesPruned(chunk)
            }
        }
        return ids.size
    }

    private fun move(feedId: Long, to: String?) {
        if (to == null) return
        val current = q.localFeedById(feedId).executeAsOneOrNull() ?: return
        // Moving onto a blog already subscribed under the new address would make two of one; keep the old address
        if (to == current.feedUrl || q.localFeedByUrl(to).executeAsOneOrNull() != null) return
        db.transaction {
            q.moveLocalFeed(to, feedId)
            // The devices sharing with this one know blogs by address: they are told that this one moved
            val from = feedKey(current.feedUrl)
            if (from == feedKey(to)) return@transaction
            val at = changeTime(now(), current.addedAt, q.removedAt(SharedKind.Blog, feedKey(to)))
            q.rememberRemoved(SharedKind.Blog, from, "", at, movedTo = to)
            q.forgetRemoved(SharedKind.Blog, feedKey(to))
            q.setLocalFeedAdded(at, "", feedId)
        }
    }

    companion object {
        const val MAX_CONCURRENT = 6
        const val KEEP_POSTS = 200
        private const val HOUR = 60L * 60 * 1000

        /** 1 hour after the first failure, 6 after the second, then 24. */
        fun backoffAfter(failures: Long): Long = when {
            failures <= 1 -> HOUR
            failures == 2L -> 6 * HOUR
            else -> 24 * HOUR
        }
    }
}
