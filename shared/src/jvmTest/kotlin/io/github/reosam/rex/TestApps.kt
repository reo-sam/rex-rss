package io.github.reosam.rex

import io.github.reosam.rex.data.CrashReports
import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.NoCrashReports
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.source.FeedSource
import io.github.reosam.rex.source.PageException
import io.github.reosam.rex.source.PageFetcher
import io.github.reosam.rex.source.SourceException
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.ui.RexPlatform

const val GOOD_KEY = "good-key"

/** Pages for the full-article fallback; tests never reach live sites, so by default none loads. */
val NO_PAGES = PageFetcher { throw PageException("No pages in tests.") }

/** A RexApp on an in-memory database whose server is [server]; only [GOOD_KEY] is accepted. */
fun testApp(
    server: FakeFeedSource = FakeFeedSource(),
    now: () -> Long = { 1_800_000_000_000L },
    pages: PageFetcher = NO_PAGES,
    crashes: CrashReports = NoCrashReports,
): RexApp =
    RexApp(jvmDatabase(null), MemorySecretStore(), now, pageFetcher = pages, crashReports = crashes, sourceFactory = { url, key ->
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

class RecordingPlatform : RexPlatform {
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
}
