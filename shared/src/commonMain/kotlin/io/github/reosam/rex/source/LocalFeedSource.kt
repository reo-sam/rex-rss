package io.github.reosam.rex.source

import io.github.reosam.rex.db.RexDatabase
import io.github.reosam.rex.local.FetchReport
import io.github.reosam.rex.local.LocalFetch

/**
 * Phone-only mode: the phone is its own feed server. [refresh] fetches the blogs' feeds into the local
 * database (see [LocalFetch]); the rest of [FeedSource] then reads that database back, so the sync
 * engine, repository and screens work exactly as with Miniflux.
 *
 * What the server-shaped parts mean here:
 * - **Paging by entry id:** posts get stable local ids in the order they were first seen, so paging by id
 *   and by change time works as it does with Miniflux.
 * - **The outbox:** read status and stars live only on this device, so sending them always succeeds at
 *   once and changes nothing.
 * - **Full article:** there is no server to ask; Rex extracts it on the device.
 */
class LocalFeedSource(
    private val db: RexDatabase,
    private val fetch: LocalFetch,
    /** False when fetching isn't allowed now ("Fetch on mobile data" is off and the phone is on mobile data). */
    private val mayFetch: () -> Boolean = { true },
) : FeedSource {
    private val q get() = db.rexQueries

    override suspend fun refresh(): FetchReport? {
        if (!mayFetch()) throw SourceException.WaitingForWifi()
        return fetch.fetch()
    }

    override suspend fun me(): RemoteAccount = RemoteAccount(0, "")

    override suspend fun feeds(): List<RemoteFeed> = q.localFeeds().executeAsList().map {
        RemoteFeed(it.id, it.title, it.siteUrl, it.feedUrl, categoryId = null, icon = it.icon)
    }

    override suspend fun categories(): List<RemoteCategory> = emptyList()

    override suspend fun entries(query: EntryQuery): EntryPage {
        val after = query.afterEntryId ?: 0L
        val changedAfter = query.changedAfterEpochSeconds?.let { it * 1000 } ?: Long.MIN_VALUE
        val rows = q.localSourceEntries(after, changedAfter, query.limit.toLong(), query.offset.toLong()).executeAsList()
        val total = q.localSourceEntryCount(after, changedAfter).executeAsOne()
        return EntryPage(total, rows.map {
            RemoteEntry(it.id, it.feedId, it.title, it.url, it.author, it.published, it.changedAt, it.content,
                read = it.read != 0L, starred = it.starred != 0L)
        })
    }

    override suspend fun setRead(entryIds: List<Long>, read: Boolean) = Unit

    override suspend fun isStarred(entryId: Long): Boolean? =
        q.entryById(entryId).executeAsOneOrNull()?.let { it.starred != 0L }

    override suspend fun toggleStarred(entryId: Long) {
        val e = q.entryById(entryId).executeAsOneOrNull() ?: return
        q.setStarred(if (e.starred != 0L) 0 else 1, entryId)
    }

    override suspend fun fullArticle(entryId: Long): String =
        throw UnsupportedOperationException("Phone-only mode extracts full articles on the device")
}
