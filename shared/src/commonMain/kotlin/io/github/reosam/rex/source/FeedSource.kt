package io.github.reosam.rex.source

import io.github.reosam.rex.local.FetchReport

/**
 * Everything Rex needs from a feed server: Miniflux ([MinifluxSource]) or the phone itself
 * ([LocalFeedSource]). The screens never need to know which.
 */
interface FeedSource {
    /**
     * Brings the source itself up to date before a sync reads it. Miniflux fetches feeds on its own
     * schedule, so this does nothing there; phone-only mode fetches the blogs' feeds here.
     */
    suspend fun refresh(): FetchReport? = null

    /** The signed-in account. Also how a server address and key are checked. */
    suspend fun me(): RemoteAccount

    suspend fun feeds(): List<RemoteFeed>

    suspend fun categories(): List<RemoteCategory>

    /**
     * The picture under a [RemoteFeed.icon], as the server keeps it; null when it has none by that key, or one
     * over [io.github.reosam.rex.data.MAX_ICON_BYTES]. Phone-only mode finds icons itself.
     */
    suspend fun icon(key: String): ByteArray? = null

    /** One page of posts, ordered by id, oldest first. */
    suspend fun entries(query: EntryQuery): EntryPage

    /** Marks posts read or unread on the server. */
    suspend fun setRead(entryIds: List<Long>, read: Boolean)

    /** Whether the post is starred on the server now; null when the server no longer has it. */
    suspend fun isStarred(entryId: Long): Boolean?

    /** Flips the post's star on the server (Miniflux's endpoint toggles; there is no "set"). */
    suspend fun toggleStarred(entryId: Long)

    /**
     * The whole article from the post's own web page, for feeds that send only a summary. The server
     * fetches it; its own copy of the post is left unchanged.
     */
    suspend fun fullArticle(entryId: Long): String

    /**
     * The server's own search: up to [limit] posts matching [text], newest first, which may include posts
     * Rex no longer keeps. Null when the source has no search of its own, as in phone-only mode.
     */
    suspend fun search(text: String, limit: Int): List<RemoteEntry>? = null

    /**
     * The feeds the server finds at [address], a page's or a feed's; empty when it finds none. Phone-only
     * mode looks for feeds itself ([io.github.reosam.rex.local.FeedDiscovery]).
     */
    suspend fun discover(address: String): List<RemoteFoundFeed> = throw UnsupportedOperationException("No server")

    /** Subscribes to a feed in [categoryId], or in the server's first category, and returns its id. */
    suspend fun createFeed(feedUrl: String, categoryId: Long?): Long = throw UnsupportedOperationException("No server")

    /**
     * Unsubscribes: the server deletes the feed with all its posts, starred ones too, and can't bring them back.
     * A feed it no longer has counts as deleted.
     */
    suspend fun deleteFeed(feedId: Long): Unit = throw UnsupportedOperationException("No server")

    /** How many of the feed's posts are starred on the server now. */
    suspend fun starredCount(feedId: Long): Int = throw UnsupportedOperationException("No server")
}

/** A feed the server found at an address. */
data class RemoteFoundFeed(val url: String, val title: String)

data class RemoteAccount(val id: Long, val username: String)

data class RemoteCategory(val id: Long, val title: String)

data class RemoteFeed(
    val id: Long,
    val title: String,
    val siteUrl: String,
    val feedUrl: String,
    val categoryId: Long?,
    /** Which picture is its icon: the same key for the same picture, whichever blogs have it. Null: none. */
    val icon: String? = null,
)

data class RemoteEntry(
    val id: Long,
    val feedId: Long,
    val title: String,
    val url: String,
    val author: String,
    /** Epoch milliseconds. */
    val published: Long,
    /** Epoch milliseconds; Miniflux moves it on every status or content change. */
    val changedAt: Long,
    val content: String,
    val read: Boolean,
    val starred: Boolean,
    /**
     * The post's tags as the server reports them (Miniflux takes them from the feed's categories).
     * Null when the source keeps its own tags apart, as phone-only mode does, so a sync leaves them be.
     */
    val tags: List<String>? = null,
)

/**
 * @param afterEntryId only posts with a larger id
 * @param changedAfterEpochSeconds only posts changed after this time (Miniflux `changed_after`)
 */
data class EntryQuery(
    val afterEntryId: Long? = null,
    val changedAfterEpochSeconds: Long? = null,
    val limit: Int = MAX_PAGE,
    val offset: Int = 0,
) {
    companion object {
        /** Miniflux refuses more than 1,000 posts in one request. */
        const val MAX_PAGE = 1000
    }
}

data class EntryPage(val total: Long, val entries: List<RemoteEntry>)

/** Why a request to the server failed, in terms the sign-in screen can explain. */
sealed class SourceException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /**
     * Whether Miniflux itself said no, and would again: a wrong key, or a request it won't take. Anything else can
     * pass by itself: no answer, a server in trouble (5xx) or too busy, or something else answering in its
     * place, as a Wi-Fi's sign-in page or a proxy does.
     */
    val isRefusal: Boolean
        get() = this is Unauthorized || this is Server && status in 400..499 && status !in setOf(408, 425, 429)

    /** The server answered 401 or 403: wrong or revoked API key. */
    class Unauthorized : SourceException("The server refused the API key.")

    /** No answer: wrong address, no network, Tailscale off, or the server is down. */
    class Unreachable(cause: Throwable?) : SourceException("Couldn't reach the server.", cause)

    /** Something answered, but not like Miniflux does. */
    class NotMiniflux(detail: String) : SourceException("That address doesn't look like a Miniflux server ($detail).")

    /** Miniflux answered with an error. */
    class Server(val status: Int, val detail: String) : SourceException("The server answered $status: $detail")

    /** Phone-only mode on mobile data with "Fetch on mobile data" off. */
    class WaitingForWifi : SourceException("Fetching waits for Wi-Fi: Fetch on mobile data is off in Settings.")
}
