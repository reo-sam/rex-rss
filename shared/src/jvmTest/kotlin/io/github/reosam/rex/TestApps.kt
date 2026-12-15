package io.github.reosam.rex

import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.source.FeedSource
import io.github.reosam.rex.source.SourceException
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.ui.RexPlatform

const val GOOD_KEY = "good-key"

/** A RexApp on an in-memory database whose server is [server]; only [GOOD_KEY] is accepted. */
fun testApp(server: FakeFeedSource = FakeFeedSource(), now: () -> Long = { 1_800_000_000_000L }): RexApp =
    RexApp(jvmDatabase(null), MemorySecretStore(), now) { url, key ->
        when {
            url.contains("unreachable") -> object : FeedSource by server {
                override suspend fun me() = throw SourceException.Unreachable(null)
            }
            key != GOOD_KEY -> object : FeedSource by server {
                override suspend fun me() = throw SourceException.Unauthorized()
            }
            else -> server
        }
    }

class RecordingPlatform : RexPlatform {
    val opened = mutableListOf<String>()
    var signedIn = 0
    var signedOut = 0
    var pushes = 0
    val shared = mutableListOf<Pair<String, String>>()
    override fun openUrl(url: String) { opened += url }
    override fun share(title: String, url: String) { shared += title to url }
    override fun onSignedIn() { signedIn++ }
    override fun onSignedOut() { signedOut++ }
    override fun pushStatusSoon() { pushes++ }
}
