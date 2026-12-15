package io.github.reosam.rex.data

import app.cash.sqldelight.coroutines.asFlow
import io.github.reosam.rex.db.Feed
import io.github.reosam.rex.ui.TextOptions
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
    val starred: Boolean,
    val content: String,
)

/** The list the reader was opened from, which its Next button walks. */
sealed interface ReaderOrigin {
    /** Home, in Home's order: blogs by last post, each with its latest titles. */
    data object Home : ReaderOrigin

    /** One blog's page: newest first, so Next is the next older post. */
    data class Blog(val feedId: Long) : ReaderOrigin
}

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
        val limit = postsPerBlog.toLong()
        return db.transactionWithResult {
            q.homeFeeds().executeAsList().map { f ->
                val posts = q.latestPosts(f.id, limit) { id, title, published, read ->
                    HomePost(id, title, published, read != 0L)
                }.executeAsList()
                HomeBlog(f.id, f.title, f.siteUrl, f.lastPublished, posts)
            }
        }
    }

    /** Emits whenever feeds or posts change, so Home redraws after a sync or after reading. */
    fun homeChanges(): Flow<Unit> =
        combine(q.homeFeeds().asFlow(), q.entryChangeMarker().asFlow()) { _, _ -> }

    fun blogChanges(feedId: Long): Flow<Unit> =
        combine(q.feedById(feedId).asFlow(), q.entryChangeMarker().asFlow()) { _, _ -> }

    fun feed(id: Long): Feed? = q.feedById(id).executeAsOneOrNull()

    fun blogPage(feedId: Long, limit: Int, offset: Int): List<BlogPost> =
        q.blogEntries(feedId, limit.toLong(), offset.toLong()) { id, _, title, published, read, gone ->
            BlogPost(id, title, published, read != 0L, gone != 0L)
        }.executeAsList()

    fun post(id: Long): ReaderPost? {
        val e = q.entryById(id).executeAsOneOrNull() ?: return null
        val feedTitle = q.feedById(e.feedId).executeAsOneOrNull()?.title.orEmpty()
        val content = q.contentById(id).executeAsOneOrNull().orEmpty()
        return ReaderPost(e.id, e.feedId, feedTitle, e.title, e.url, e.author, e.published, e.read != 0L,
            e.starred != 0L, content)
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

    /** The post after [entryId] in the list the reader was opened from, or null at the end of it. */
    fun nextPost(entryId: Long, origin: ReaderOrigin, postsPerBlog: Int = this.postsPerBlog): Long? = when (origin) {
        ReaderOrigin.Home -> {
            val order = home(postsPerBlog).flatMap { blog -> blog.posts.map { it.id } }
            val at = order.indexOf(entryId)
            if (at < 0) null else order.getOrNull(at + 1)
        }
        is ReaderOrigin.Blog -> {
            val e = q.entryById(entryId).executeAsOneOrNull()
            if (e == null || e.feedId != origin.feedId) null
            else q.nextInBlog(origin.feedId, e.published, e.id).executeAsOneOrNull()
        }
    }

    /** Stars or unstars here at once. */
    fun setStarred(entryId: Long, starred: Boolean) {
        q.setStarred(if (starred) 1 else 0, entryId)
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

    /** The reader's text size, typeface and line spacing, for every post. */
    var textOptions: TextOptions
        get() = TextOptions.decode(value(KEY_TEXT_OPTIONS))
        set(v) = putValue(KEY_TEXT_OPTIONS, v.encode())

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
        const val KEY_TEXT_OPTIONS = "textOptions"
        const val KEY_SERVER_URL = "serverUrl"
        const val KEY_USERNAME = "username"
        const val KEY_LAST_SYNC_START = "lastSyncStart"
        const val KEY_LAST_SYNC_END = "lastSyncEnd"
        const val KEY_LAST_FULL_SYNC = "lastFullSync"
        const val KEY_LAST_SYNC_ERROR = "lastSyncError"
    }
}
