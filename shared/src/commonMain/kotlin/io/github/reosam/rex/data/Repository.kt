package io.github.reosam.rex.data

import app.cash.sqldelight.coroutines.asFlow
import io.github.reosam.rex.db.Feed
import io.github.reosam.rex.db.RexDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlin.time.Clock

data class HomePost(val id: Long, val title: String, val published: Long, val read: Boolean)

data class HomeBlog(
    val feedId: Long,
    val title: String,
    val siteUrl: String,
    /** Newest post, including posts Miniflux has deleted; null when the blog has none. */
    val lastPublished: Long?,
    val posts: List<HomePost>,
)

data class BlogPost(
    val id: Long,
    val title: String,
    val published: Long,
    val read: Boolean,
    val serverGone: Boolean,
)

data class ReaderPost(
    val id: Long,
    val feedId: Long,
    val feedTitle: String,
    val title: String,
    val url: String,
    val author: String,
    val published: Long,
    val read: Boolean,
    val content: String,
)

/**
 * Everything the screens read and write, all from the local database. Nothing here waits on the network.
 */
class RexRepository(
    private val db: RexDatabase,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val q get() = db.rexQueries

    /** Home: blogs by when they last published, each with its latest [postsPerBlog] posts. Blogs with none go last. */
    fun home(postsPerBlog: Int): List<HomeBlog> {
        val feeds = q.homeFeeds().executeAsList()
        val byFeed = HashMap<Long, MutableList<HomePost>>(feeds.size * 2)
        q.homeEntries(postsPerBlog.toLong()) { id, feedId, title, published, read ->
            byFeed.getOrPut(feedId) { ArrayList(postsPerBlog) }.add(HomePost(id, title, published, read != 0L))
        }.executeAsList()
        return feeds.map { f ->
            val posts = byFeed[f.id].orEmpty().sortedWith(compareByDescending<HomePost> { it.published }.thenByDescending { it.id })
            HomeBlog(f.id, f.title, f.siteUrl, f.lastPublished, posts)
        }
    }

    /** Emits whenever feeds or posts change, so Home redraws after a sync or after reading. */
    fun homeChanges(postsPerBlog: Int): Flow<Unit> =
        combine(q.homeFeeds().asFlow(), q.homeEntries(postsPerBlog.toLong()).asFlow()) { _, _ -> }

    fun blogChanges(feedId: Long): Flow<Unit> =
        combine(q.feedById(feedId).asFlow(), q.blogEntries(feedId, 1, 0).asFlow()) { _, _ -> }

    fun feed(id: Long): Feed? = q.feedById(id).executeAsOneOrNull()

    fun blogPage(feedId: Long, limit: Int, offset: Int): List<BlogPost> =
        q.blogEntries(feedId, limit.toLong(), offset.toLong()) { id, _, title, published, read, gone ->
            BlogPost(id, title, published, read != 0L, gone != 0L)
        }.executeAsList()

    fun post(id: Long): ReaderPost? {
        val e = q.entryById(id).executeAsOneOrNull() ?: return null
        val feedTitle = q.feedById(e.feedId).executeAsOneOrNull()?.title.orEmpty()
        val content = q.contentById(id).executeAsOneOrNull().orEmpty()
        return ReaderPost(e.id, e.feedId, feedTitle, e.title, e.url, e.author, e.published, e.read != 0L, content)
    }

    /** Changes read status here at once and queues it for Miniflux; the next sync sends it. */
    fun setRead(entryId: Long, read: Boolean) {
        db.transaction {
            val current = q.entryById(entryId).executeAsOneOrNull() ?: return@transaction
            val pending = q.outboxFor(entryId).executeAsOneOrNull()
            if ((current.read != 0L) == read && pending == null) return@transaction
            q.setRead(if (read) 1 else 0, entryId)
            q.queueStatus(entryId, if (read) 1 else 0, now())
        }
    }

    fun pendingOutboxCount(): Int = q.pendingOutbox().executeAsList().size

    fun position(entryId: Long): Double? = q.positionFor(entryId).executeAsOneOrNull()

    fun savePosition(entryId: Long, fraction: Double) {
        q.savePosition(entryId, fraction.coerceIn(0.0, 1.0), now())
    }

    // Settings and bookkeeping kept in the database

    fun value(key: String): String? = q.getValue(key).executeAsOneOrNull()

    fun putValue(key: String, value: String) {
        q.putValue(key, value)
    }

    var postsPerBlog: Int
        get() = value(KEY_POSTS_PER_BLOG)?.toIntOrNull()?.takeIf { it in 2..3 } ?: 2
        set(v) = putValue(KEY_POSTS_PER_BLOG, v.coerceIn(2, 3).toString())

    val lastSyncEnd: Long? get() = value(KEY_LAST_SYNC_END)?.toLongOrNull()

    val lastSyncError: String? get() = value(KEY_LAST_SYNC_ERROR)?.takeIf { it.isNotEmpty() }

    /** Sign out: every local table emptied. */
    fun clearAll() {
        db.transaction {
            q.clearCategories(); q.clearFeeds(); q.clearEntries(); q.clearContent()
            q.clearPositions(); q.clearOutbox(); q.clearValues()
        }
    }

    companion object {
        const val KEY_POSTS_PER_BLOG = "postsPerBlog"
        const val KEY_SERVER_URL = "serverUrl"
        const val KEY_USERNAME = "username"
        const val KEY_LAST_SYNC_START = "lastSyncStart"
        const val KEY_LAST_SYNC_END = "lastSyncEnd"
        const val KEY_LAST_FULL_SYNC = "lastFullSync"
        const val KEY_LAST_SYNC_ERROR = "lastSyncError"
    }
}
