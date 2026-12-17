package io.github.reosam.rex

import io.github.reosam.rex.data.SettingsTransfer
import io.github.reosam.rex.data.ImportPreview
import io.github.reosam.rex.data.ImportResult
import io.github.reosam.rex.data.localDate
import io.github.reosam.rex.article.loadFullArticle
import io.github.reosam.rex.data.CrashReports
import io.github.reosam.rex.data.NoCrashReports
import io.github.reosam.rex.data.RexRepository
import io.github.reosam.rex.data.RexRepository.Companion.KEY_SERVER_URL
import io.github.reosam.rex.data.RexRepository.Companion.KEY_USERNAME
import io.github.reosam.rex.data.SecretStore
import io.github.reosam.rex.db.RexDatabase
import io.github.reosam.rex.data.RexRepository.Companion.KEY_MODE
import io.github.reosam.rex.data.RexRepository.Companion.MODE_LOCAL
import io.github.reosam.rex.local.FeedFetcher
import io.github.reosam.rex.local.LocalFetch
import io.github.reosam.rex.local.feedUserAgent
import io.github.reosam.rex.local.httpFeedFetcher
import io.github.reosam.rex.source.FeedSource
import io.github.reosam.rex.source.LocalFeedSource
import io.github.reosam.rex.source.HttpPageFetcher
import io.github.reosam.rex.source.MinifluxSource
import io.github.reosam.rex.source.PageFetcher
import io.github.reosam.rex.source.SourceException
import io.github.reosam.rex.source.normalizeServerUrl
import io.github.reosam.rex.sync.SyncEngine
import io.github.reosam.rex.sync.SyncReport
import io.github.reosam.rex.ui.ThemeChoice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock

/** What the sync is doing, for the pull-to-refresh spinner and Settings. */
data class SyncStatus(val running: Boolean = false, val lastError: String? = null)

/**
 * The app's parts wired together: database, key store, server and sync. One per process.
 *
 * @param pageFetcher downloads a post's own page for the full-article fallback; tests use saved pages
 * @param crashReports the crash log the platform's crash handler writes to
 * @param sourceFactory builds the server client; tests swap in a fake
 * @param appVersion goes into the User-Agent phone-only mode sends to blogs
 * @param onMobileData true while the device's connection is metered (mobile data)
 * @param feedFetcher phone-only mode's feed downloads; tests use a local server or a fake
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
    private val sourceFactory: (url: String, key: String) -> FeedSource = { url, key -> MinifluxSource(url, key) },
) {
    val repo = RexRepository(db, now = now)
    private val transfer = SettingsTransfer(db, repo, now)
    private val engine = SyncEngine(db, now)
    private val localFetch by lazy { LocalFetch(db, feedFetcher ?: httpFeedFetcher(feedUserAgent(appVersion)), now) }
    private val _status = MutableStateFlow(SyncStatus(lastError = repo.lastSyncError))
    val syncStatus: StateFlow<SyncStatus> = _status.asStateFlow()

    private val _theme = MutableStateFlow(repo.theme)
    /** The chosen theme; Settings and the reader's `Aa` sheet both change it. */
    val theme: StateFlow<ThemeChoice> = _theme.asStateFlow()

    fun setTheme(choice: ThemeChoice) {
        repo.theme = choice
        _theme.value = choice
    }

    private val _signedIn = MutableStateFlow(isSignedInNow())
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    private fun isSignedInNow() = isPhoneOnly || (repo.value(KEY_SERVER_URL) != null && secrets.readApiKey() != null)

    /** Phone-only mode: Rex fetches the blogs itself, with no server. */
    val isPhoneOnly: Boolean get() = repo.value(KEY_MODE) == MODE_LOCAL

    /** Starts phone-only mode on an empty device. */
    fun startOnThisPhone() {
        if (!isPhoneOnly) {
            secrets.clear()
            repo.clearAll()
        }
        repo.putValue(KEY_MODE, MODE_LOCAL)
        _signedIn.value = true
    }

    val serverUrl: String? get() = repo.value(KEY_SERVER_URL)

    /** This device's settings as a JSON file: no API key, nothing that Miniflux already keeps. */
    fun exportSettings(): String = transfer.export(serverUrl.orEmpty())

    /** A name for the exported file, such as rex-settings-2026-12-16.json, by the phone's date. */
    fun settingsFileName(): String {
        val (y, m, d) = localDate(now(), null)
        return SettingsTransfer.fileName("$y-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}")
    }

    /** Reads a settings file without changing anything; throws [SettingsFileException] if it isn't one. */
    fun previewSettings(text: String): ImportPreview = transfer.preview(text)

    /** Applies a previewed settings file. */
    fun importSettings(preview: ImportPreview): ImportResult {
        val result = transfer.apply(preview)
        _theme.value = repo.theme
        return result
    }
    val username: String? get() = repo.value(KEY_USERNAME)

    fun source(): FeedSource? {
        if (isPhoneOnly) return LocalFeedSource(db, localFetch, mayFetch = { repo.fetchOnMobileData || !onMobileData() })
        val url = repo.value(KEY_SERVER_URL) ?: return null
        val key = secrets.readApiKey() ?: return null
        return sourceFactory(url, key)
    }

    /**
     * Checks the address and key with `/v1/me` and saves them only if the server accepts them.
     * Throws [io.github.reosam.rex.source.SourceException] with the reason otherwise.
     */
    suspend fun signIn(url: String, key: String) {
        val normalized = normalizeServerUrl(url)
        val account = sourceFactory(normalized, key.trim()).me()
        if (repo.value(KEY_SERVER_URL) != null && repo.value(KEY_SERVER_URL) != normalized) repo.clearAll()
        secrets.writeApiKey(key.trim())
        repo.putValue(KEY_SERVER_URL, normalized)
        repo.putValue(KEY_USERNAME, account.username)
        _signedIn.value = true
    }

    /** Forgets the server and key and empties the local database. */
    fun signOut() {
        secrets.clear()
        repo.clearAll()
        _status.value = SyncStatus()
        _signedIn.value = false
    }

    /** Full sync. Returns null when not signed in. Errors are kept for Settings and rethrown. */
    suspend fun sync(forceFull: Boolean = false): SyncReport? {
        val source = source() ?: return null
        _status.value = _status.value.copy(running = true)
        return try {
            engine.sync(source, forceFull).also { _status.value = SyncStatus(running = false, lastError = null) }
        } catch (e: Exception) {
            _status.value = SyncStatus(running = false, lastError = e.message)
            throw e
        }
    }

    /** Sends queued read status only. */
    suspend fun pushOutbox(): Int {
        val source = source() ?: return 0
        return engine.pushOutbox(source)
    }

    /**
     * Fetches [entryId]'s full article and keeps it locally: through the server, or on the phone when the
     * server can't load the page or gets less than the feed sent (see [loadFullArticle] in the article
     * package). Throws when not signed in or when neither could load an article.
     */
    suspend fun loadFullArticle(entryId: Long): String {
        val source = source() ?: throw SourceException.Unreachable(null)
        val post = repo.post(entryId)
        val result = loadFullArticle(
            feedContent = post?.content.orEmpty(),
            postUrl = post?.url.orEmpty(),
            server = { source.fullArticle(entryId) },
            fetchPage = pageFetcher::fetch,
        )
        repo.saveFullArticle(entryId, result.content)
        return result.content
    }

    /** Syncs when signed in and the last sync is over 15 minutes old: called when the app is opened. */
    suspend fun syncIfStale() {
        if (_signedIn.value && !_status.value.running && syncIsStale()) runCatching { sync() }
    }

    /** True when the last successful sync is older than [maxAgeMillis] (or there was none). */
    fun syncIsStale(maxAgeMillis: Long = STALE_AFTER_MS): Boolean {
        val last = repo.lastSyncEnd ?: return true
        return now() - last > maxAgeMillis
    }

    companion object {
        /** Opening the app syncs when the last sync is older than this. */
        const val STALE_AFTER_MS = 15L * 60 * 1000
    }
}
