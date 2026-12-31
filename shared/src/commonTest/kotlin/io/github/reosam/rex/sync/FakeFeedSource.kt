package io.github.reosam.rex.sync

import io.github.reosam.rex.source.EntryPage
import io.github.reosam.rex.source.EntryQuery
import io.github.reosam.rex.source.FeedSource
import io.github.reosam.rex.source.RemoteAccount
import io.github.reosam.rex.source.RemoteCategory
import io.github.reosam.rex.source.RemoteEntry
import io.github.reosam.rex.source.RemoteFeed
import io.github.reosam.rex.source.RemoteFoundFeed
import io.github.reosam.rex.source.SourceException

/** An in-memory Miniflux that behaves like the real API for what Rex uses. */
class FakeFeedSource : FeedSource {
    val feeds = mutableListOf<RemoteFeed>()
    val entries = mutableMapOf<Long, RemoteEntry>()
    val queries = mutableListOf<EntryQuery>()
    val statusCalls = mutableListOf<Pair<List<Long>, Boolean>>()
    var offline = false
    /** Full articles by post; a post missing here fails to load, as an unreachable page would. */
    val fullArticles = mutableMapOf<Long, String>()
    val fullArticleCalls = mutableListOf<Long>()
    var clockSeconds = 1_000_000L

    /** The posts in order of id, as Miniflux lists them. */
    private fun byId(): List<RemoteEntry> = entries.entries.sortedBy { it.key }.map { it.value }

    fun addFeed(
        id: Long, title: String = "Blog $id", feedUrl: String = "https://blog$id.example/feed",
        siteUrl: String = "https://blog$id.example", icon: String? = null,
    ) {
        feeds += RemoteFeed(id, title, siteUrl, feedUrl, 1, icon)
    }

    /** The pictures the server keeps, by key; and each key it was asked for. */
    val icons = mutableMapOf<String, ByteArray>()
    val iconCalls = mutableListOf<String>()
    var iconProblem: SourceException? = null

    override suspend fun icon(key: String): ByteArray? {
        check()
        iconCalls += key
        iconProblem?.let { throw it }
        return icons[key]
    }

    fun addEntry(
        id: Long, feedId: Long, published: Long, read: Boolean = false, starred: Boolean = false,
        tags: List<String> = emptyList(), title: String = "Post $id", content: String = "<p>Words in post $id</p>",
    ) {
        entries[id] = RemoteEntry(id, feedId, title, "https://blog$feedId.example/$id", "", published,
            clockSeconds * 1000, content, read, starred, tags)
    }

    private fun check() { if (offline) throw SourceException.Unreachable(null) }

    override suspend fun me() = check().let { RemoteAccount(1, "admin") }
    override suspend fun feeds(): List<RemoteFeed> {
        check()
        return feeds.toList().also { afterListing?.invoke() }
    }
    val serverCategories = mutableListOf(RemoteCategory(1, "All"))
    override suspend fun categories(): List<RemoteCategory> = check().let { serverCategories.toList() }

    override suspend fun entries(query: EntryQuery): EntryPage {
        check()
        queries += query
        val matching = byId().filter { e ->
            (query.afterEntryId == null || e.id > query.afterEntryId) &&
                (query.changedAfterEpochSeconds == null || e.changedAt / 1000 > query.changedAfterEpochSeconds)
        }
        return EntryPage(matching.size.toLong(), matching.drop(query.offset).take(query.limit)).also { afterPage?.invoke() }
    }

    override suspend fun setRead(entryIds: List<Long>, read: Boolean) {
        check()
        statusCalls += entryIds to read
        entryIds.forEach { id -> entries[id]?.let { entries[id] = it.copy(read = read, changedAt = clockSeconds * 1000) } }
    }

    val starToggles = mutableListOf<Long>()
    /** Simulates an answer lost after the server toggled: the next toggle succeeds but throws. */
    var loseNextToggleAnswer = false

    override suspend fun isStarred(entryId: Long): Boolean? = check().let { entries[entryId]?.starred }

    /** Toggles, like Miniflux's bookmark endpoint. */
    override suspend fun toggleStarred(entryId: Long) {
        check()
        starToggles += entryId
        val e = entries[entryId] ?: throw SourceException.Server(500, "nothing has been updated")
        entries[entryId] = e.copy(starred = !e.starred, changedAt = clockSeconds * 1000)
        if (loseNextToggleAnswer) { loseNextToggleAnswer = false; throw SourceException.Unreachable(null) }
    }

    override suspend fun fullArticle(entryId: Long): String {
        check()
        fullArticleCalls += entryId
        return fullArticles[entryId] ?: throw SourceException.Server(500, "couldn't fetch the page")
    }

    val searches = mutableListOf<String>()

    /** Like Miniflux's search, roughly: posts holding every word of [text] in their title or text, newest first. */
    override suspend fun search(text: String, limit: Int): List<RemoteEntry> {
        check()
        searches += text
        val words = text.lowercase().split(Regex("\\W+")).filter { it.isNotEmpty() }
        return byId().filter { e -> words.all { w -> (e.title + " " + e.content).lowercase().contains(w) } }
            .sortedByDescending { it.published }.take(limit)
    }

    /** The feeds discovery finds, by the address asked for; an address missing here can't be opened. */
    val discoverable = mutableMapOf<String, List<RemoteFoundFeed>>()
    val discoveries = mutableListOf<String>()
    val created = mutableListOf<Pair<String, Long?>>()
    /** The network goes right after the server has subscribed. */
    var offlineAfterCreating = false

    override suspend fun discover(address: String): List<RemoteFoundFeed> {
        check()
        discoveries += address
        return discoverable[address] ?: throw SourceException.Server(500, "unable to open the page (Status Code = 404)")
    }

    /** Subscribes with one post, as Miniflux does before it answers; refuses a feed it has. */
    override suspend fun createFeed(feedUrl: String, categoryId: Long?): Long {
        check()
        if (feeds.any { it.feedUrl == feedUrl }) throw SourceException.Server(400, "This feed already exists.")
        created += feedUrl to categoryId
        val id = (feeds.maxOfOrNull { it.id } ?: 0) + 1
        addFeed(id, title = discoverable.values.flatten().firstOrNull { it.url == feedUrl }?.title ?: feedUrl, feedUrl = feedUrl)
        addEntry((entries.keys.maxOrNull() ?: 0) + 1, id, published = 1_799_000_000_000L)
        if (offlineAfterCreating) offline = true
        return id
    }

    /** The feeds deleted through Rex, and what the server says instead of deleting, if anything. */
    val deletions = mutableListOf<Long>()
    var refusal: SourceException? = null
    /** These run as the server answers a request for its feeds, or for posts, after the answer was made up. */
    var afterListing: (suspend () -> Unit)? = null
    var afterPage: (suspend () -> Unit)? = null

    override suspend fun starredCount(feedId: Long): Int {
        check()
        return entries.values.count { it.feedId == feedId && it.starred }
    }

    /** The answer to the next deletion is lost on its way, after the server did it. */
    var loseNextDeletionAnswer = false

    /** Deletes the feed with all its posts, as Miniflux's database does; one it doesn't have is no error. */
    override suspend fun deleteFeed(feedId: Long) {
        check()
        refusal?.let { throw it }
        deletions += feedId
        feeds.removeAll { it.id == feedId }
        entries.values.filter { it.feedId == feedId }.forEach { entries.remove(it.id) }
        if (loseNextDeletionAnswer) { loseNextDeletionAnswer = false; throw SourceException.Unreachable(null) }
    }

    /** A change made in the Miniflux web interface. */
    fun changeOnServer(id: Long, read: Boolean) {
        entries[id] = entries.getValue(id).copy(read = read, changedAt = clockSeconds * 1000)
    }
}
