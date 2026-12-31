package io.github.reosam.rex

import app.cash.sqldelight.coroutines.asFlow
import io.github.reosam.rex.data.SearchIndex
import io.github.reosam.rex.data.ServerPost
import io.github.reosam.rex.data.serverSearch
import io.github.reosam.rex.data.SettingsTransfer
import io.github.reosam.rex.data.SharedKind
import io.github.reosam.rex.data.changeTime
import io.github.reosam.rex.data.feedKey
import io.github.reosam.rex.data.forgetRemoved
import io.github.reosam.rex.data.rememberRemoved
import io.github.reosam.rex.data.removedAt
import io.github.reosam.rex.data.idsIn
import io.github.reosam.rex.data.notDeleted
import io.github.reosam.rex.data.refusalsIn
import io.github.reosam.rex.data.setNotDeleted
import io.github.reosam.rex.data.setToDelete
import io.github.reosam.rex.data.setUnsubscribing
import io.github.reosam.rex.data.toDelete
import io.github.reosam.rex.data.unsubscribing
import io.github.reosam.rex.data.ImportPreview
import io.github.reosam.rex.data.ImportResult
import io.github.reosam.rex.data.Level
import io.github.reosam.rex.data.localDate
import io.github.reosam.rex.article.loadFullArticle
import io.github.reosam.rex.article.rewritePost
import io.github.reosam.rex.listen.ListenPost
import io.github.reosam.rex.listen.ListenStart
import io.github.reosam.rex.data.QueuedPost
import io.github.reosam.rex.data.ReaderOrigin
import io.github.reosam.rex.listen.ListenState
import io.github.reosam.rex.listen.SAMPLE_ENTRY
import io.github.reosam.rex.listen.speechScript
import io.github.reosam.rex.data.CopyFolders
import io.github.reosam.rex.data.NoCopyFolders
import io.github.reosam.rex.data.WeeklyCopy
import io.github.reosam.rex.data.CrashReports
import io.github.reosam.rex.data.NoCrashReports
import io.github.reosam.rex.data.RexRepository
import io.github.reosam.rex.data.RexRepository.Companion.KEY_SERVER_URL
import io.github.reosam.rex.data.RexRepository.Companion.KEY_SHARED_ADDRESS
import io.github.reosam.rex.data.RexRepository.Companion.KEY_NOT_DELETED
import io.github.reosam.rex.data.RexRepository.Companion.KEY_UNSUBSCRIBING
import io.github.reosam.rex.data.RexRepository.Companion.KEY_USERNAME
import io.github.reosam.rex.data.SecretStore
import io.github.reosam.rex.db.RexDatabase
import io.github.reosam.rex.data.RexRepository.Companion.KEY_MODE
import io.github.reosam.rex.data.RexRepository.Companion.MODE_LOCAL
import io.github.reosam.rex.local.FeedDiscovery
import io.github.reosam.rex.local.FeedFetcher
import io.github.reosam.rex.local.FoundFeed
import io.github.reosam.rex.local.LocalStore
import io.github.reosam.rex.local.DiscoveryException
import io.github.reosam.rex.local.FeedLink
import io.github.reosam.rex.local.OpmlBlog
import io.github.reosam.rex.local.isCommentsFeed
import io.github.reosam.rex.local.addressInSharedText
import io.github.reosam.rex.local.addressKey
import io.github.reosam.rex.local.parseOpml
import io.github.reosam.rex.local.writeOpml
import io.github.reosam.rex.local.LocalFetch
import io.github.reosam.rex.local.feedUserAgent
import io.github.reosam.rex.local.httpFeedFetcher
import io.github.reosam.rex.local.httpIconFetcher
import io.github.reosam.rex.local.IconFinder
import io.github.reosam.rex.source.FeedSource
import io.github.reosam.rex.source.LocalFeedSource
import io.github.reosam.rex.source.HttpPageFetcher
import io.github.reosam.rex.source.MinifluxSource
import io.github.reosam.rex.source.PageFetcher
import io.github.reosam.rex.source.RemoteCategory
import io.github.reosam.rex.source.SourceException
import io.github.reosam.rex.source.normalizeServerUrl
import io.github.reosam.rex.sync.IconSync
import io.github.reosam.rex.sync.SyncEngine
import io.github.reosam.rex.sync.SyncReport
import io.github.reosam.rex.ui.ThemeChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock

/** What the sync is doing, for the pull-to-refresh spinner and Settings. */
data class SyncStatus(
    val running: Boolean = false,
    val lastError: String? = null,
    /** How many syncs have ended. A quick one can end before anyone following this saw it [running]. */
    val ended: Int = 0,
)

/** What one [RexApp.backgroundSync] did. */
enum class BackgroundSync {
    /** Nobody signed in, or Rex not set up: nothing to do, and nothing to schedule. */
    NotSignedIn,

    /** Phone-only mode on mobile data with "Fetch on mobile data" off: nothing fetched. */
    WaitingForWifi,

    /** Read status sent and posts fetched. */
    Synced,

    /** The server or the blogs couldn't be reached, or refused; Settings shows the error. */
    Failed,
}

/**
 * The app's parts wired together: database, key store, server and sync. One per process.
 *
 * @param pageFetcher downloads a post's own page for the full-article fallback; tests use saved pages
 * @param crashReports the crash log the platform's crash handler writes to
 * @param sourceFactory builds the server client; tests swap in a fake
 * @param appVersion goes into the User-Agent phone-only mode sends to blogs
 * @param onMobileData true while the device's connection is metered (mobile data)
 * @param feedFetcher phone-only mode's feed downloads; tests use a local server or a fake
 * @param iconFetcher phone-only mode's downloads of blogs' icons; with a [feedFetcher] and none of these, none are fetched
 */
class RexApp(
    val db: RexDatabase,
    private val secrets: SecretStore,
    val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val pageFetcher: PageFetcher = HttpPageFetcher(),
    /** Crashes saved on this device, for Settings → Crash reports. */
    val crashReports: CrashReports = NoCrashReports,
    val appVersion: String = "dev",
    private val onMobileData: () -> Boolean = { false },
    feedFetcher: FeedFetcher? = null,
    iconFetcher: FeedFetcher? = null,
    /** Opens the folder the weekly copy of the settings goes to. */
    copyFolders: CopyFolders = NoCopyFolders,
    private val sourceFactory: (url: String, key: String) -> FeedSource = { url, key -> MinifluxSource(url, key) },
) {
    val repo = RexRepository(db, now = now)
    private val transfer = SettingsTransfer(db, repo, now)
    private val engine = SyncEngine(db, now)
    private val icons = IconSync(db)
    private val fetcher by lazy { feedFetcher ?: httpFeedFetcher(feedUserAgent(appVersion)) }
    private val iconFinder by lazy {
        (iconFetcher ?: if (feedFetcher == null) httpIconFetcher(feedUserAgent(appVersion)) else null)?.let { IconFinder(fetcher, it) }
    }
    private val localFetch by lazy { LocalFetch(db, fetcher, now) }
    private val discovery by lazy { FeedDiscovery(fetcher) }
    private val _status = MutableStateFlow(SyncStatus(lastError = repo.lastSyncError))
    val syncStatus: StateFlow<SyncStatus> = _status.asStateFlow()

    /** Each sync that ends from now on, however it ended; syncs that end together count once. */
    fun syncsEnding(): Flow<Unit> = syncStatus.map { it.ended }.distinctUntilChanged().drop(1).map { }

    private val _theme = MutableStateFlow(repo.theme)
    /** The chosen theme; Settings and the reader's `Aa` sheet both change it. */
    val theme: StateFlow<ThemeChoice> = _theme.asStateFlow()

    fun setTheme(choice: ThemeChoice) {
        repo.theme = choice
        _theme.value = choice
    }

    private val _settingsTaken = MutableStateFlow(0)
    /** Goes up when another device's changes were taken in, for open screens to read again what Settings holds. */
    val settingsTaken: StateFlow<Int> = _settingsTaken.asStateFlow()

    private val _signedIn = MutableStateFlow(isSignedInNow())
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    /** A page shared with Rex: its [address], null when the shared text had none. [nth] tells one share from the next. */
    data class SharedPage(val address: String?, val nth: Int)

    private var shares = 0
    private val _sharedPage = MutableStateFlow(repo.value(KEY_SHARED_ADDRESS)?.let { SharedPage(it, ++shares) })

    /** The page shared last, until the screens have opened it ([sharedPageOpened]). */
    val sharedPage: StateFlow<SharedPage?> = _sharedPage.asStateFlow()

    /**
     * Another app shared [text] with Rex: "Add a blog" opens with the first address in it. Before Rex is set up
     * the address is kept on the device, since setting up can mean leaving Rex to make an API key.
     */
    fun share(text: String) {
        val address = addressInSharedText(text)
        if (address != null && !_signedIn.value) repo.putValue(KEY_SHARED_ADDRESS, address)
        _sharedPage.value = SharedPage(address, ++shares)
    }

    fun sharedPageOpened() {
        db.rexQueries.deleteValue(KEY_SHARED_ADDRESS)
        _sharedPage.value = null
    }

    private fun isSignedInNow() = isPhoneOnly || (repo.value(KEY_SERVER_URL) != null && secrets.readApiKey() != null)

    /** Phone-only mode: Rex fetches the blogs itself, with no server. */
    val isPhoneOnly: Boolean get() = repo.value(KEY_MODE) == MODE_LOCAL

    /** Starts phone-only mode on an empty device, with blogs added from now on starting on [newBlogLevel]. */
    fun startOnThisPhone(newBlogLevel: Level? = null) {
        if (!isPhoneOnly) {
            secrets.clear()
            clearAllHere()
        }
        repo.putValue(KEY_MODE, MODE_LOCAL)
        if (newBlogLevel != null) repo.startNewBlogsOn(newBlogLevel)
        _signedIn.value = true
    }

    val serverUrl: String? get() = repo.value(KEY_SERVER_URL)

    /** This device's settings as a JSON file: no API key, nothing that Miniflux already keeps. */
    fun exportSettings(): String = transfer.export(serverUrl.orEmpty())

    /** "Keep a weekly copy": the same file, written by itself to a folder the user chose. */
    val weeklyCopy = WeeklyCopy(db, repo, copyFolders, now, transfer, server = { serverUrl.orEmpty() }, onTaken = {
        _theme.value = repo.theme
        _settingsTaken.update { it + 1 }
    })

    /**
     * Brings this device and the weekly copy's folder together, with "Share levels and rules through this folder"
     * on: called as Rex opens or comes back to the front, soon after a change ([followSharing]) and by each sync.
     * Blogs another device added are fetched at once.
     */
    suspend fun shareSettings() {
        weeklyCopy.share()
        if (hasUnfetchedBlogs() && !_status.value.running) runCatching { sync() }
    }

    /** Switches sharing on and shares at once. */
    suspend fun startSharing() {
        weeklyCopy.startSharing()
        shareSettings()
    }

    /** Shares about 30 seconds after the last change here to anything shared, for as long as it runs. */
    @OptIn(FlowPreview::class)
    suspend fun followSharing() {
        weeklyCopy.state.map { it?.sharing != null }.distinctUntilChanged().collectLatest { on ->
            if (on) weeklyCopy.changes().debounce(WeeklyCopy.SHARE_AFTER_MS).conflate().collect { shareSettings() }
        }
    }

    /** Phone-only mode: whether a blog was subscribed to that no sync has brought yet. */
    private fun hasUnfetchedBlogs(): Boolean {
        if (!isPhoneOnly || weeklyCopy.state.value?.sharing == null) return false
        val synced = db.rexQueries.allFeeds().executeAsList().map { it.id }.toSet()
        return db.rexQueries.localFeeds().executeAsList().any { it.id !in synced }
    }

    /** A name for the exported file, such as rex-settings-2026-12-16.json, by the phone's date. */
    fun settingsFileName(): String {
        val (y, m, d) = localDate(now(), null)
        return SettingsTransfer.fileName("$y-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}")
    }

    /** Reads a settings file without changing anything; throws [SettingsFileException] if it isn't one. */
    fun previewSettings(text: String): ImportPreview = transfer.preview(text)

    /** Applies a previewed settings file. */
    fun importSettings(preview: ImportPreview, subscribeMissing: Boolean = true): ImportResult {
        if (isPhoneOnly) purgeUnsubscribed(now())
        val result = transfer.apply(preview, subscribeMissing)
        _theme.value = repo.theme
        _listenButton.value = repo.listenButton
        return result
    }
    val username: String? get() = repo.value(KEY_USERNAME)

    fun source(): FeedSource? {
        if (isPhoneOnly) return LocalFeedSource(db, localFetch, mayFetch = ::mayFetch)
        val url = repo.value(KEY_SERVER_URL) ?: return null
        val key = secrets.readApiKey() ?: return null
        return sourceFactory(url, key)
    }

    private fun mayFetch() = repo.fetchOnMobileData || !onMobileData()

    /**
     * Checks the address and key with `/v1/me` and saves them only if the server accepts them.
     * Throws [io.github.reosam.rex.source.SourceException] with the reason otherwise.
     */
    suspend fun signIn(url: String, key: String) {
        val normalized = normalizeServerUrl(url)
        val account = sourceFactory(normalized, key.trim()).me()
        if (isPhoneOnly || (repo.value(KEY_SERVER_URL) != null && repo.value(KEY_SERVER_URL) != normalized)) clearAllHere()
        secrets.writeApiKey(key.trim())
        repo.putValue(KEY_SERVER_URL, normalized)
        repo.putValue(KEY_USERNAME, account.username)
        _signedIn.value = true
    }

    /**
     * "Sign out" with Miniflux, "Start over" in phone-only mode: forgets the server and key, or the blogs,
     * empties the local database and goes back to the first screen.
     */
    suspend fun signOut() {
        // A fetch still running (a long first import, say) would otherwise write its blogs back into the
        // emptied database: stop every tracked job and wait for it to end before clearing anything.
        val jobs = workLock.withLock { work.toList() }
        jobs.forEach { it.cancel() }
        jobs.forEach { it.join() }
        secrets.clear()
        clearAllHere()
        _status.update { SyncStatus(ended = it.ended) }
        _signedIn.value = false
    }

    /** Empties the local database, and the state that reads from it: Listening's, and the weekly copy, which is then off. */
    private fun clearAllHere() {
        repo.clearAll()
        weeklyCopy.reload()
        _listenQueue.value = emptyList()
        _listenButton.value = repo.listenButton
    }

    /** Syncs, fetches and blog additions running now, so [signOut] can stop them first. */
    private val work = mutableSetOf<Job>()
    private val workLock = Mutex()

    /** Runs [block] as tracked work: [signOut] cancels it and waits for it before clearing the database. */
    private suspend fun <T> tracked(block: suspend () -> T): T = coroutineScope {
        val job = coroutineContext[Job]!!
        workLock.withLock { work += job }
        try {
            block()
        } finally {
            withContext(NonCancellable) { workLock.withLock { work -= job } }
        }
    }

    // Subscriptions

    /** What "Add a blog" found at an address. */
    sealed interface BlogLookup {
        /** The address is a blog you follow already. */
        data class Followed(val blog: FollowedBlog) : BlogLookup

        /** The feeds there, to pick from, and the server's categories to put one in (none in phone-only mode). */
        data class Found(val feeds: List<FoundFeed>, val categories: List<RemoteCategory> = emptyList()) : BlogLookup
    }

    data class FollowedBlog(val id: Long, val title: String)

    /**
     * "Add a blog": the blog you follow at a feed or site address or, when there is none (or [otherFeeds]
     * asks for the site's other feeds), the feeds found there. With Miniflux the server looks for them.
     * Throws [io.github.reosam.rex.local.DiscoveryException], or [SourceException] with Miniflux.
     */
    suspend fun lookUp(address: String, otherFeeds: Boolean = false): BlogLookup {
        if (!otherFeeds) followedBlog(address)?.let { return BlogLookup.Followed(it) }
        if (isPhoneOnly) return BlogLookup.Found(findFeeds(address))
        val source = source() ?: throw SourceException.Unreachable(null)
        // The blog may have been added on the server's own pages, or the first sync may still be running
        val categories = tracked { engine.refreshFeeds(source) }
        if (!otherFeeds) followedBlog(address)?.let { return BlogLookup.Followed(it) }
        return BlogLookup.Found(findOnServer(source, address), categories)
    }

    /** As [FeedDiscovery] does on the phone: a bare domain that fails is tried at www., comments feeds go last. */
    private suspend fun findOnServer(source: FeedSource, input: String): List<FoundFeed> {
        val address = FeedDiscovery.normalizeAddress(input) ?: throw DiscoveryException("That isn't a web address.")
        var problem: SourceException.Server? = null
        for (attempt in listOfNotNull(address, FeedDiscovery.wwwVariant(input, address))) {
            val found = try {
                source.discover(attempt)
            } catch (e: SourceException.Server) {
                problem = problem ?: e
                continue
            }
            val feeds = found.distinctBy { it.url }
            return feeds.filterNot { isCommentsFeed(FeedLink(it.url, it.title)) }.ifEmpty { feeds }
                .map { FoundFeed(it.url, feed = null, serverTitle = it.title) }
                .ifEmpty { throw DiscoveryException("Found no feed at that address.") }
        }
        throw problem!!
    }

    /** The blog you follow whose feed, or else whose site, is at [address]; http or https, with or without www. */
    fun followedBlog(address: String): FollowedBlog? {
        val key = addressKey(address) ?: return null
        val followed = followed()
        return (followed.firstOrNull { addressKey(it.feedUrl) == key } ?: followed.firstOrNull { addressKey(it.siteUrl) == key })
            ?.let { FollowedBlog(it.id, it.title) }
    }

    /** The blog you follow with this feed. Unlike [followedBlog], another feed of the same site doesn't count. */
    fun followedFeed(feedUrl: String): FollowedBlog? {
        val key = addressKey(feedUrl) ?: return null
        return followed().firstOrNull { addressKey(it.feedUrl) == key }?.let { FollowedBlog(it.id, it.title) }
    }

    private class Subscription(val id: Long, val title: String, val feedUrl: String, val siteUrl: String)

    /** Every blog subscribed to; phone-only includes those not fetched yet. */
    private fun followed(): List<Subscription> =
        if (isPhoneOnly) db.rexQueries.localFeeds().executeAsList().map { Subscription(it.id, it.title, it.feedUrl, it.siteUrl) }
        else db.rexQueries.allFeeds().executeAsList().filter { it.removed == 0L }.map { Subscription(it.id, it.title, it.feedUrl, it.siteUrl) }

    /** Phone-only mode: the feeds at a feed or site address. Throws [io.github.reosam.rex.local.DiscoveryException]. */
    suspend fun findFeeds(address: String): List<FoundFeed> = discovery.discover(address)

    /** The blog already subscribed at [feedUrl] in phone-only mode, if any. */
    fun subscribedAt(feedUrl: String): Long? =
        db.rexQueries.localFeedByUrl(feedUrl).executeAsOneOrNull()?.takeIf { it.removedAt == null }?.id

    /**
     * Subscribes to a feed found by [lookUp] and syncs so it appears on the "New blogs start on" level.
     * Phone-only mode keeps the posts already fetched; with Miniflux the server subscribes, in [categoryId] or
     * its first category, and a refusal is thrown as [SourceException]. Returns the blog's id. If the sync
     * after it fails, the blog stays subscribed and appears with the next one. Its icon isn't waited for:
     * [fetchIcons] brings it.
     */
    suspend fun addBlog(found: FoundFeed, categoryId: Long? = null): Long = tracked {
        if (isPhoneOnly) addBlogNow(found) else unsubscribeLock.withLock {
            val source = source() ?: throw SourceException.Unreachable(null)
            // Unsubscribed from, and the server not told: it only has to stay. One it has been asked to delete can be
            // gone all the same, when its answer was lost
            leavingAt(found.url)?.let { id ->
                if (id in db.rexQueries.unsubscribing() || source.feeds().any { it.id == id }) {
                    undoUnsubscribe(id)
                    return@withLock id
                }
                goneFromServer(id)
            }
            source.createFeed(found.url, categoryId)
        }.also { runCatching { syncNow(forceFull = false, icons = false) } }
    }

    private fun leavingAt(feedUrl: String): Long? {
        val key = addressKey(feedUrl) ?: return null
        return db.rexQueries.run { unsubscribing() + toDelete() }.firstOrNull { id -> db.rexQueries.feedById(id).executeAsOneOrNull()?.let { addressKey(it.feedUrl) } == key }
    }

    private suspend fun addBlogNow(found: FoundFeed): Long {
        val feed = requireNotNull(found.feed) { "found by a server" }
        purgeUnsubscribed(now())
        subscribedAt(found.url)?.let { return it }
        val id = LocalStore(db, now).run {
            val id = subscribe(found.url, found.title, feed.siteUrl)
            store(id, feed)
            id
        }
        localFetch.prune(id)
        db.rexQueries.localFetchWorked(found.etag, found.lastModified, now(), id)
        if (found.pageIcons.isNotEmpty()) pageIcons.update { it + (id to found.pageIcons) }
        runCatching { syncNow(forceFull = false, icons = false) }
        return id
    }

    data class OpmlImport(val added: Int, val skipped: Int)

    /**
     * Phone-only mode: subscribes to every blog in an OPML file that isn't subscribed yet. Fetching them
     * is left to the next sync. Throws [io.github.reosam.rex.local.OpmlException] for a file that isn't OPML.
     */
    fun importOpml(text: String): OpmlImport {
        val blogs = parseOpml(text.encodeToByteArray())
        purgeUnsubscribed(now())
        val store = LocalStore(db, now)
        var added = 0
        db.transaction {
            for (b in blogs) {
                if (subscribedAt(b.feedUrl) != null) continue
                store.subscribe(b.feedUrl, b.title, b.siteUrl)
                added++
            }
        }
        return OpmlImport(added, blogs.size - added)
    }

    /** Every subscribed blog as OPML, in either mode; phone-only includes blogs not fetched yet. */
    fun exportOpml(): String = writeOpml(
        if (isPhoneOnly) {
            db.rexQueries.localFeeds().executeAsList().map { OpmlBlog(it.feedUrl, it.title, it.siteUrl) }
                .sortedBy { it.title.lowercase() }
        } else {
            db.rexQueries.subscriptions().executeAsList().map { OpmlBlog(it.feedUrl, it.title, it.siteUrl) }
        },
    )

    /** rex-subscriptions-2026-12-17.opml, by the device's date. */
    fun opmlFileName(): String {
        val (y, m, d) = localDate(now(), null)
        return "rex-subscriptions-$y-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}.opml"
    }

    /**
     * Phone-only mode: hides the blog at once; its posts and level go once Undo is no longer offered.
     * Returns the time to pass to [purgeUnsubscribed] then.
     */
    fun unsubscribe(feedId: Long): Long {
        val at = now()
        db.transaction {
            val q = db.rexQueries
            q.localFeedById(feedId).executeAsOneOrNull()?.let {
                q.rememberRemoved(SharedKind.Blog, feedKey(it.feedUrl), "", changeTime(at, it.addedAt))
            }
            q.setLocalFeedRemoved(at, feedId)
            q.setFeedRemoved(1, feedId)
        }
        return at
    }

    fun undoUnsubscribe(feedId: Long) {
        if (!isPhoneOnly) return stayOnServer(feedId)
        db.transaction {
            val q = db.rexQueries
            q.setLocalFeedRemoved(null, feedId)
            q.setFeedRemoved(0, feedId)
            q.localFeedById(feedId).executeAsOneOrNull()?.let {
                // The other devices may have been told already, so following it again is news too
                val key = feedKey(it.feedUrl)
                q.setLocalFeedAdded(changeTime(now(), it.addedAt, q.removedAt(SharedKind.Blog, key)), "", feedId)
                q.forgetRemoved(SharedKind.Blog, key)
            }
        }
    }

    /** Deletes blogs unsubscribed at or before [before], with their posts, level and history. */
    fun purgeUnsubscribed(before: Long = now() - UNDO_WINDOW_MS) {
        val q = db.rexQueries
        val gone = q.localFeedsRemovedBefore(before).executeAsList()
        if (gone.isEmpty()) return
        db.transaction { gone.forEach { deleteBlog(it) } }
    }

    /** Deletes a blog from this device with everything kept about it. Call inside a transaction. */
    private fun deleteBlog(feedId: Long) {
        val q = db.rexQueries
        val ids = q.entryIdsOfFeed(feedId).executeAsList()
        ids.chunked(500).forEach { chunk ->
            q.deleteEntries(chunk); q.deleteContents(chunk); q.deletePositions(chunk)
            q.deleteFullContents(chunk); q.deleteOutboxRows(chunk); q.deleteStarOutboxRows(chunk)
            q.deleteTagsIn(chunk); q.unindexEntries(chunk); q.deleteHiddenIn(chunk); q.deleteDislikesIn(chunk)
        }
        q.deleteLocalEntriesOf(feedId); q.deleteLocalFeed(feedId); q.deleteFeed(feedId)
        q.deleteLevelOf(feedId); q.deleteLevelChangesOf(feedId); q.deleteReadEventsOf(feedId)
        q.deleteSuggestionsOf(feedId); q.deleteFeedSettingOf(feedId)
        q.deleteRulesOf(feedId); q.deleteRuleSuggestionsOf(feedId)
        q.deleteUnusedIcons()
    }

    // Unsubscribing with Miniflux. The server can't take it back, so it is told only once Undo has run out in
    // front of someone; a Rex closed before that offers Undo again when it is opened. From then on the blog stays
    // hidden, and every sync asks until the server has deleted it, or has refused, which brings the blog back.

    /** Held while the server is being told, so a blog can't be subscribed to again halfway. */
    private val unsubscribeLock = Mutex()

    /** With Miniflux: the blogs being unsubscribed from, oldest first, each waiting for its Undo to run out. */
    val unsubscribing: Flow<List<FollowedBlog>> = db.rexQueries.getValue(KEY_UNSUBSCRIBING).asFlow()
        .map { query -> idsIn(query.executeAsOneOrNull()) }.distinctUntilChanged()
        .map { ids -> ids.map { FollowedBlog(it, repo.feed(it)?.title.orEmpty()) } }

    /** A blog the server refused to delete: it is back, and [why] is for the person to know. */
    data class NotUnsubscribed(val blog: FollowedBlog, val why: String)

    /** With Miniflux: what the server refused, perhaps during a sync nobody saw, until [toldNotUnsubscribed]. */
    val notUnsubscribed: Flow<List<NotUnsubscribed>> = db.rexQueries.getValue(KEY_NOT_DELETED).asFlow()
        .map { query -> refusalsIn(query.executeAsOneOrNull()) }.distinctUntilChanged()
        .map { all -> all.map { (id, why) -> NotUnsubscribed(FollowedBlog(id, repo.feed(id)?.title.orEmpty()), why) } }

    fun toldNotUnsubscribed(feedId: Long) {
        db.transaction { db.rexQueries.run { setNotDeleted(notDeleted().filter { it.first != feedId }) } }
    }

    /**
     * With Miniflux: how many saved (starred) posts go with the blog. The server is asked, since posts can have been
     * starred there since the last sync; without an answer in two seconds it is as many as Rex knows of.
     */
    suspend fun savedPosts(feedId: Long): Int {
        val q = db.rexQueries
        val source = if (isPhoneOnly) null else source()
        val onServer = if (source == null) null else {
            // Stars given here and not sent yet; a sync under way sends them itself
            if (q.pendingStars().executeAsList().isNotEmpty()) answerSoon { engine.pushOutbox(source) }
            answerSoon { source.starredCount(feedId) }
        }
        val here = q.starredOf(feedId).executeAsOne().toInt()
        if (onServer == null) return here
        val all = onServer + q.starredGoneOf(feedId).executeAsOne().toInt()
        return if (q.pendingStars().executeAsList().isEmpty()) all else maxOf(all, here)
    }

    private suspend fun <T> answerSoon(ask: suspend () -> T): T? = withTimeoutOrNull(2_000) {
        try {
            ask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** With Miniflux: hides the blog at once. The server is told by [finishUnsubscribing], or never after [undoUnsubscribe]. */
    fun startUnsubscribing(feedId: Long) {
        db.transaction {
            val q = db.rexQueries
            q.setUnsubscribing(q.unsubscribing() - feedId + feedId)
            q.setNotDeleted(q.notDeleted().filter { it.first != feedId })
            q.setFeedRemoved(2, feedId)
        }
    }

    /** The blog is on screen again as it was, and the server isn't asked, or asked no more, to delete it. */
    private fun stayOnServer(feedId: Long) {
        db.transaction {
            val q = db.rexQueries
            if (feedId !in q.unsubscribing() + q.toDelete()) return@transaction
            q.setUnsubscribing(q.unsubscribing() - feedId)
            q.setToDelete(q.toDelete() - feedId)
            q.setFeedRemoved(0, feedId)
        }
    }

    /**
     * With Miniflux, once Undo has run out: asks the server to delete the blog. False when it couldn't, because it
     * can't be reached or is in trouble: the blog stays hidden, and every sync asks again. True when it is settled:
     * deleted, or refused ([notUnsubscribed]).
     */
    suspend fun finishUnsubscribing(feedId: Long): Boolean = tracked {
        unsubscribeLock.withLock {
            val q = db.rexQueries
            if (isPhoneOnly || feedId !in q.unsubscribing()) return@withLock true
            db.transaction {
                q.setUnsubscribing(q.unsubscribing() - feedId)
                q.setToDelete(q.toDelete() - feedId + feedId)
            }
            val source = source() ?: return@withLock false
            deleteOnServer(source, feedId) == null
        }
    }

    /** What every sync begins with: the blogs the server is still to delete. Throws when it can't be reached. */
    private suspend fun sendDeletions(source: FeedSource) {
        if (db.rexQueries.toDelete().isEmpty()) return
        unsubscribeLock.withLock {
            for (feedId in db.rexQueries.toDelete()) {
                val problem = deleteOnServer(source, feedId)
                if (problem is SourceException.Unreachable) throw problem
            }
        }
    }

    /** Null when it is settled: deleted, or refused and the blog back. Otherwise why it has to wait. */
    private suspend fun deleteOnServer(source: FeedSource, feedId: Long): SourceException? {
        try {
            engine.deleteFeed(source, feedId)
        } catch (e: SourceException) {
            if (!e.isRefusal) return e
            db.transaction {
                val q = db.rexQueries
                stayOnServer(feedId)
                q.setNotDeleted(q.notDeleted().filter { it.first != feedId } + (feedId to e.message.orEmpty()))
            }
            return null
        }
        goneFromServer(feedId)
        return null
    }

    /** The server has the blog no more: Rex deletes its copy, and the devices sharing this one's folder hear of it. */
    private fun goneFromServer(feedId: Long) {
        db.transaction {
            val q = db.rexQueries
            q.feedById(feedId).executeAsOneOrNull()?.let { feed ->
                val key = feedKey(feed.feedUrl)
                // The server can have one feed twice, by two spellings of its address; then it is still followed
                if (key.isNotEmpty() && followed().none { feedKey(it.feedUrl) == key }) {
                    q.rememberRemoved(SharedKind.Blog, key, "", changeTime(now(), feed.addedAt, q.removedAt(SharedKind.Blog, key)))
                }
            }
            deleteBlog(feedId)
            q.setToDelete(q.toDelete() - feedId)
        }
    }

    /** Full sync. Returns null when not signed in. Errors are kept for Settings and rethrown. */
    suspend fun sync(forceFull: Boolean = false): SyncReport? = tracked { syncNow(forceFull) }

    private suspend fun syncNow(forceFull: Boolean, icons: Boolean = true): SyncReport? {
        // First, so blogs another device added are fetched in this sync, and those it removed aren't
        weeklyCopy.share()
        if (isPhoneOnly) purgeUnsubscribed()
        val source = source() ?: return null
        _status.update { it.copy(running = true) }
        val report = try {
            engine.sync(source, forceFull) { sendDeletions(source) }.also { _status.update { SyncStatus(ended = it.ended + 1) } }
        } catch (e: CancellationException) {
            // Stopped (iPhone's background time ran out, say): not running any more, so the next sync starts
            _status.update { it.copy(running = false, ended = it.ended + 1) }
            throw e
        } catch (e: Exception) {
            _status.update { SyncStatus(lastError = e.message, ended = it.ended + 1) }
            indexBackfill()
            throw e
        }
        indexBackfill()
        if (icons) fetchIcons(source)
        return report
    }

    private val iconLock = Mutex()

    /** Phone-only mode: the icons on the page each blog was just added from, until [fetchIcons] has looked at them. */
    private val pageIcons = MutableStateFlow<Map<Long, List<String>>>(emptyMap())

    /** Brings the icon of a blog just added. Every sync does the same when it has ended. */
    suspend fun fetchIcons() {
        tracked { source()?.let { fetchIcons(it) } }
    }

    /**
     * The icons of blogs that have none here yet, once a sync has ended and the screens show its posts: from
     * Miniflux, or in phone-only mode from the blogs' own sites. What isn't done in [ICONS_FOR_MS] is left to the
     * next one, and nothing that goes wrong is the sync's concern.
     */
    private suspend fun fetchIcons(source: FeedSource) {
        iconLock.withLock { try {
            val finder = if (isPhoneOnly) iconFinder else null
            withTimeoutOrNull(ICONS_FOR_MS) {
                if (!isPhoneOnly) icons.fromServer(source)
                else if (finder != null && mayFetch()) icons.fromSites(finder, now(), pageIcons.getAndUpdate { emptyMap() })
            }
            icons.tidy()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The next sync tries again
        } }
    }

    /**
     * Adds posts stored before the search index existed to it, a batch at a time: when Rex is opened after
     * an update, and after each sync until it's done. Search works meanwhile, over the posts already in.
     */
    private suspend fun indexBackfill() {
        if (backfilling) return
        backfilling = true
        try {
            // Small batches with a yield between, so the screen keeps drawing while an update indexes
            while (SearchIndex.backfillPending(db)) {
                if (SearchIndex.backfill(db, batch = 50) == 0) break
                yield()
            }
        } finally {
            backfilling = false
        }
    }
    private var backfilling = false

    /**
     * The server's own search for [query], keeping the posts Rex doesn't have. Null in phone-only mode,
     * which has no server; throws when the server can't be reached.
     */
    suspend fun searchServer(query: String): List<ServerPost>? {
        if (isPhoneOnly) return null
        val source = source() ?: return null
        return serverSearch(db, source, query)
    }

    /** Stores a post the server's search found, like any synced post, and returns its id. */
    suspend fun keepServerPost(post: ServerPost): Long {
        engine.keep(post.entry)
        return post.entry.id
    }

    // Listening (M7)

    /** What is being read aloud; the platform's player sets it, the screens show it. */
    val listening = ListenState()

    /**
     * What Listening speaks for [entryId]: the version the reader shows (the full article when [full], or
     * when the reader would open it), cut into sentences. Null when the post isn't on this device.
     */
    fun speechScriptFor(entryId: Long, full: Boolean? = null): ListenPost? {
        val post = repo.post(entryId) ?: return null
        val wantFull = full ?: repo.opensFull(entryId, post.feedId)
        val fullContent = if (wantFull) repo.fullArticle(entryId)?.content else null
        val script = speechScript(post, rewritePost(fullContent ?: post.content, post.url), repo.listenSettings.readFootnotes)
        return ListenPost(entryId, post.title, post.feedTitle, script, full = fullContent != null)
    }

    /** Listening started on [entryId]: it is marked read, as opening it does, and leaves the queue. */
    fun startedListening(entryId: Long) {
        if (entryId == SAMPLE_ENTRY) return
        repo.setRead(entryId, true)
        if (_listenQueue.value.any { it.entryId == entryId }) {
            repo.dequeue(entryId)
            refreshQueue()
        }
    }

    /** Listening reached sentence [sentence] of [entryId] (of its full article when [full]). */
    fun listened(entryId: Long, sentence: Int, full: Boolean) {
        if (entryId == SAMPLE_ENTRY) return
        repo.saveListenPosition(entryId, sentence, full)
    }

    private val _listenButton = MutableStateFlow(repo.listenButton)

    /** Settings → Listening → "Listen button": the reader's Listen button and Listen next in the post menu. */
    val listenButton: StateFlow<Boolean> = _listenButton.asStateFlow()

    fun setListenButton(on: Boolean) {
        repo.listenButton = on
        _listenButton.value = on
    }

    private val _listenQueue = MutableStateFlow(repo.listenQueue())

    /** The posts queued with Listen next, in playing order. */
    val listenQueue: StateFlow<List<QueuedPost>> = _listenQueue.asStateFlow()

    private fun refreshQueue() {
        _listenQueue.value = repo.listenQueue()
    }

    /** Listen next: [entryId] plays after the post playing and those queued before it. */
    fun listenNext(entryId: Long) {
        repo.enqueue(entryId)
        refreshQueue()
    }

    fun removeFromQueue(entryId: Long) {
        repo.dequeue(entryId)
        refreshQueue()
    }

    fun moveInQueue(from: Int, to: Int) {
        repo.moveInQueue(from, to)
        refreshQueue()
    }

    /**
     * The post to play when [finished] ends: the first queued post still on this device, taken off the
     * queue; with nothing queued, the next post of [finished]'s blog that isn't read yet, going back as the
     * blog page's Next does (older posts, hidden ones left out), past at most [MAX_READ_SKIPPED] read ones. It plays from where its listening stopped (unless that was its
     * end) or from its start. Null when nothing is queued and the blog has no next post.
     */
    fun nextToListen(finished: Long? = null): Pair<ListenPost, Int>? {
        while (true) {
            val id = repo.takeNextQueued() ?: break
            val post = speechScriptFor(id) ?: continue
            refreshQueue()
            return post to resumeSentence(post)
        }
        refreshQueue()
        val feedId = finished?.let { repo.post(it)?.feedId } ?: return null
        // The blog's next older post you haven't read: one you've read or heard is passed over
        var next = repo.nextPost(finished, ReaderOrigin.Blog(feedId)) ?: return null
        repeat(MAX_READ_SKIPPED) {
            if (repo.post(next)?.read != true) return@repeat
            next = repo.nextPost(next, ReaderOrigin.Blog(feedId)) ?: return null
        }
        if (repo.post(next)?.read == true) return null
        val post = speechScriptFor(next) ?: return null
        return post to resumeSentence(post)
    }

    /** Where listening to [post] picks up: the sentence it stopped at in the same version, unless that was the end. */
    fun resumeSentence(post: ListenPost): Int =
        ListenStart.resumable(repo.listenPosition(post.entryId), post) ?: 0

    /** Whether posts stored before search existed are still being added to the index. */
    val searchStillIndexing: Boolean get() = SearchIndex.backfillPending(db)

    /** Sends queued read status only. */
    suspend fun pushOutbox(): Int = tracked {
        val source = source() ?: return@tracked 0
        engine.pushOutbox(source)
    }

    /**
     * Fetches [entryId]'s full article and keeps it locally: through the server, or on the phone when the
     * server can't load the page or gets less than the feed sent (see [loadFullArticle] in the article
     * package). Phone-only mode goes straight to the page. Throws when not signed in or when neither could load an article.
     */
    suspend fun loadFullArticle(entryId: Long): String {
        val source = source() ?: throw SourceException.Unreachable(null)
        val post = repo.post(entryId)
        val result = loadFullArticle(
            feedContent = post?.content.orEmpty(),
            postUrl = post?.url.orEmpty(),
            server = if (isPhoneOnly) null else ({ source.fullArticle(entryId) }),
            fetchPage = pageFetcher::fetch,
        )
        repo.saveFullArticle(entryId, result.content)
        return result.content
    }

    /**
     * Called when the app is opened: finishes indexing posts stored before an update, then syncs when signed
     * in and the last sync is over 15 minutes old.
     */
    suspend fun syncIfStale() {
        shareSettings()
        // Right after an update, index the posts already stored, without waiting for the next sync
        runCatching { indexBackfill() }
        runCatching { repo.cleanStoredTitlesOnce() }
        runCatching { repo.rematchTitleRulesOnce() }
        runCatching { repo.countFullArticleWordsOnce() }
        if (_signedIn.value && !_status.value.running && syncIsStale()) runCatching { sync() }
    }

    /**
     * One sync with nobody watching (iPhone's background refresh): sends queued read status and syncs, as
     * Sync now does, and never throws. In phone-only mode on mobile data with "Fetch on mobile data" off it
     * fetches nothing and leaves Settings' last error as it was, as Android's worker waiting for Wi-Fi does.
     */
    suspend fun backgroundSync(): BackgroundSync {
        if (!_signedIn.value) return BackgroundSync.NotSignedIn
        if (isPhoneOnly && !repo.fetchOnMobileData && onMobileData()) return BackgroundSync.WaitingForWifi
        return try {
            sync()
            BackgroundSync.Synced
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException.WaitingForWifi) {
            BackgroundSync.WaitingForWifi
        } catch (e: Exception) {
            BackgroundSync.Failed
        }
    }

    /** True when the last successful sync is older than [maxAgeMillis] (or there was none). */
    fun syncIsStale(maxAgeMillis: Long = STALE_AFTER_MS): Boolean {
        val last = repo.lastSyncEnd ?: return true
        return now() - last > maxAgeMillis
    }

    companion object {
        /** How long Undo is offered after unsubscribing; a sync after that deletes the blog. */
        const val UNDO_WINDOW_MS = 60L * 1000

        /** Opening the app syncs when the last sync is older than this. */
        const val STALE_AFTER_MS = 15L * 60 * 1000

        /** How long one sync goes on fetching icons after it. */
        const val ICONS_FOR_MS = 60L * 1000
    }
}

/** How many read posts the blog's next-to-listen passes over before giving up. */
private const val MAX_READ_SKIPPED = 50
