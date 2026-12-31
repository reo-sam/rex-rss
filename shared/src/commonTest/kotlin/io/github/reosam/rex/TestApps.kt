package io.github.reosam.rex

import io.github.reosam.rex.data.CopyFile
import io.github.reosam.rex.data.CopyFolder
import io.github.reosam.rex.data.CopyFolders
import io.github.reosam.rex.data.CrashReports
import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.NoCopyFolders
import io.github.reosam.rex.data.NoCrashReports
import io.github.reosam.rex.data.WeeklyCopy
import io.github.reosam.rex.data.testDatabase
import io.github.reosam.rex.local.FeedFetcher
import io.github.reosam.rex.source.FeedSource
import io.github.reosam.rex.source.PageException
import io.github.reosam.rex.source.PageFetcher
import io.github.reosam.rex.source.SourceException
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.ui.FileKind
import io.github.reosam.rex.ui.RexPlatform
import io.github.reosam.rex.ui.WeeklyCopyControls

const val GOOD_KEY = "good-key"

/** Pages for the full-article fallback; tests never reach live sites, so by default none loads. */
val NO_PAGES = PageFetcher { throw PageException("No pages in tests.") }

/**
 * A RexApp on an in-memory database whose server is [server]; only [GOOD_KEY] is accepted. Phone-only mode
 * fetches with [feeds] (none by default: tests never reach live sites), and blogs' icons with [icons], if given.
 */
fun testApp(
    server: FakeFeedSource = FakeFeedSource(),
    now: () -> Long = { 1_800_000_000_000L },
    pages: PageFetcher = NO_PAGES,
    crashes: CrashReports = NoCrashReports,
    onMobileData: () -> Boolean = { false },
    feeds: FeedFetcher? = null,
    folders: CopyFolders = NoCopyFolders,
    icons: FeedFetcher? = null,
): RexApp =
    RexApp(testDatabase(), MemorySecretStore(), now, pageFetcher = pages, crashReports = crashes,
        onMobileData = onMobileData, feedFetcher = feeds, iconFetcher = icons, copyFolders = folders, sourceFactory = { url, key ->
        when {
            url.contains("unreachable") -> object : FeedSource by server {
                override suspend fun me() = throw SourceException.Unreachable(null)
            }
            key != GOOD_KEY -> object : FeedSource by server {
                override suspend fun me() = throw SourceException.Unauthorized()
            }
            else -> server
        }
    })

/** Folders for the weekly copy, in memory: address to file name to text. */
class MemoryFolders : CopyFolders {
    val files = mutableMapOf<String, MutableMap<String, String>>()
    /** The folders that can't be used now: deleted, or no longer lent to Rex. */
    val gone = mutableSetOf<String>()
    /** As if the storage filled up while the copy itself was being written, after this many characters. */
    var cutShortAfter: Int? = null
    var writes = 0
    var reads = 0
    /** When each file last changed, as "folder/name"; each write is a second after the one before. */
    val modified = mutableMapOf<String, Long>()
    private var clock = 1_000L

    /** Puts a file there as a sync tool would: changed, but not by the Rex under test. */
    fun put(address: String, name: String, text: String) {
        files.getOrPut(address) { mutableMapOf() }[name] = text
        clock += 1_000
        modified["$address/$name"] = clock
    }

    override fun open(address: String) = object : CopyFolder {
        private fun folder(): MutableMap<String, String> {
            check(address !in gone) { "No such folder" }
            return files.getOrPut(address) { mutableMapOf() }
        }

        override fun list(): List<CopyFile> = folder().map { (name, text) ->
            CopyFile(name, modified["$address/$name"] ?: 1L, text.encodeToByteArray().size.toLong())
        }

        override fun read(name: String): String? = folder()[name].also { reads++ }

        override fun write(name: String, text: String) {
            folder()
            val cut = cutShortAfter?.takeIf { name == WeeklyCopy.FILE_NAME }
            if (cut != null) {
                put(address, name, text.take(cut))
                error("No space left")
            }
            put(address, name, text)
            writes++
        }
    }
}

/** [desktop] makes it answer as the Windows and Linux app's platform does (see desktopApp's Main.kt). */
class RecordingPlatform(private val desktop: Boolean = false) : RexPlatform {
    override val deviceName: String get() = if (desktop) "computer" else "phone"
    override val hasMobileData: Boolean get() = !desktop
    override val refreshHint: String get() = if (desktop) "use Sync now in Settings" else "pull down"
    val copied = mutableListOf<String>()
    /** As if another program held the clipboard. */
    var clipboardBusy = false
    override val copyLink: ((String) -> Boolean)?
        get() = if (desktop) { url -> if (clipboardBusy) false else copied.add(url) } else null
    val opened = mutableListOf<String>()
    var signedIn = 0
    var signedOut = 0
    var pushes = 0
    val shared = mutableListOf<Pair<String, String>>()
    val sharedText = mutableListOf<Pair<String, String>>()
    var debug = false
    override val isDebugBuild: Boolean get() = debug
    override fun shareText(subject: String, text: String) { sharedText += subject to text }
    override fun openUrl(url: String) { opened += url }
    override fun share(title: String, url: String) { shared += title to url }
    override fun onSignedIn() { signedIn++ }
    override fun onSignedOut() { signedOut++ }
    override fun pushStatusSoon() { pushes++ }
    val savedFiles = mutableListOf<Pair<String, String>>()
    /** What the next "open a file" returns; null as if the person cancelled. */
    var fileToOpen: String? = null
    override val canUseFiles: Boolean get() = true
    override val takesSharedPages: Boolean get() = !desktop
    var copies: WeeklyCopyControls? = null
    override val weeklyCopy: WeeklyCopyControls? get() = copies
    override fun saveFile(fileName: String, text: String, kind: FileKind, done: (Boolean) -> Unit) { savedFiles += fileName to text; done(true) }
    override fun openFile(kind: FileKind, done: (String?) -> Unit) = done(fileToOpen)
}
