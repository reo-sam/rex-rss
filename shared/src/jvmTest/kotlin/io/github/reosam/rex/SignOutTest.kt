package io.github.reosam.rex

import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.source.EntryPage
import io.github.reosam.rex.source.EntryQuery
import io.github.reosam.rex.source.FeedSource
import io.github.reosam.rex.sync.FakeFeedSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SignOutTest {
    @Test
    fun aSyncStillRunningIsStoppedBeforeTheAppIsClearedAndWritesNothingAfter() = runBlocking {
        val server = FakeFeedSource()
        server.addFeed(1, "Alpha")
        server.addEntry(1, 1, published = 1_799_000_000_000L)
        val asked = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        // A server that answers the feed list, then hangs on the posts, as a long first fetch does
        val slow = object : FeedSource by server {
            override suspend fun entries(query: EntryQuery): EntryPage {
                asked.complete(Unit)
                never.await()
                return server.entries(query)
            }
        }
        val rex = RexApp(io.github.reosam.rex.data.jvmDatabase(null), MemorySecretStore(), { 1_800_000_000_000L },
            pageFetcher = NO_PAGES, sourceFactory = { _, _ -> slow })
        rex.signIn("http://100.64.0.1", GOOD_KEY)
        val sync = async { runCatching { rex.sync() } }
        withTimeout(5_000) { asked.await() }
        // The feed list is already written; the sync is stuck waiting for posts
        assertEquals(1, rex.db.rexQueries.allFeeds().executeAsList().size)

        withTimeout(5_000) { rex.signOut() }

        assertTrue(sync.await().isFailure, "the running sync was stopped")
        assertFalse(rex.signedIn.value)
        assertTrue(rex.db.rexQueries.allFeeds().executeAsList().isEmpty(), "nothing written back after clearing")
    }
}
