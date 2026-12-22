package io.github.reosam.rex

import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.testDatabase
import io.github.reosam.rex.local.FeedFetcher
import io.github.reosam.rex.local.FeedResponse
import io.github.reosam.rex.local.LocalStore
import io.github.reosam.rex.source.FeedSource
import io.github.reosam.rex.source.RemoteFeed
import io.github.reosam.rex.sync.FakeFeedSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The sync iPhone's background refresh runs (M6 Part 5): it never throws, and says what it did. */
class BackgroundSyncTest {
    private val server = FakeFeedSource().apply {
        addFeed(1)
        addEntry(1, 1, published = 1_700_000_000_000L)
        addEntry(2, 1, published = 1_700_000_100_000L)
    }

    /** Phone-only mode's blogs, answering "nothing new" and counting the requests. */
    private val asked = mutableListOf<String>()
    private val feeds = FeedFetcher { url, _, _ -> asked += url; FeedResponse.NotModified(null, null, null) }

    @Test
    fun withNobodySignedInItDoesNothing() = runBlocking {
        val rex = testApp(server)
        assertEquals(BackgroundSync.NotSignedIn, rex.backgroundSync())
        assertTrue(server.queries.isEmpty())
    }

    @Test
    fun withMinifluxItSendsQueuedReadStatusAndFetchesNewPosts() = runBlocking {
        val rex = testApp(server)
        rex.signIn("http://100.64.0.1", GOOD_KEY)
        rex.sync()
        rex.repo.setRead(1, true)
        server.addEntry(3, 1, published = 1_700_000_200_000L)

        assertEquals(BackgroundSync.Synced, rex.backgroundSync())
        assertEquals(listOf(listOf(1L) to true), server.statusCalls)
        assertNotNull(rex.db.rexQueries.entryById(3).executeAsOneOrNull(), "the new post arrived")
        assertNull(rex.repo.lastSyncError)
    }

    @Test
    fun withMinifluxMobileDataDoesNotMatter() = runBlocking {
        val rex = testApp(server, onMobileData = { true })
        rex.signIn("http://100.64.0.1", GOOD_KEY)
        rex.repo.fetchOnMobileData = false
        assertEquals(BackgroundSync.Synced, rex.backgroundSync())
    }

    @Test
    fun anUnreachableServerIsReportedNotThrown() = runBlocking {
        val rex = testApp(server)
        rex.signIn("http://100.64.0.1", GOOD_KEY)
        rex.repo.setRead(1, true)
        server.offline = true
        assertEquals(BackgroundSync.Failed, rex.backgroundSync())
        assertNotNull(rex.repo.lastSyncError, "Settings shows why")
        assertEquals(false, rex.syncStatus.value.running)

        server.offline = false
        assertEquals(BackgroundSync.Synced, rex.backgroundSync())
    }

    /** iOS ends background time by cancelling the sync: it must not stay "running", or no sync starts again. */
    @Test
    fun aSyncStoppedPartWayIsNotLeftRunning() = runBlocking {
        val stalled = CompletableDeferred<Unit>()
        val slow = object : FeedSource by server {
            override suspend fun feeds(): List<RemoteFeed> { stalled.complete(Unit); awaitCancellation() }
        }
        val rex = RexApp(testDatabase(), MemorySecretStore(), sourceFactory = { _, _ -> slow })
        rex.signIn("http://100.64.0.1", GOOD_KEY)
        val run = launch { rex.backgroundSync() }
        stalled.await()
        assertTrue(rex.syncStatus.value.running)
        run.cancelAndJoin()
        assertEquals(false, rex.syncStatus.value.running)
        assertTrue(rex.syncIsStale(), "the stopped sync doesn't count as one")
    }

    @Test
    fun onThisPhoneOnMobileDataWithFetchingOffNothingIsFetchedAndNoErrorIsLeft() = runBlocking {
        var mobile = true
        val rex = testApp(onMobileData = { mobile }, feeds = feeds)
        rex.startOnThisPhone()
        LocalStore(rex.db, rex.now).subscribe("https://blog.example/feed", "A blog")
        rex.repo.fetchOnMobileData = false

        assertEquals(BackgroundSync.WaitingForWifi, rex.backgroundSync())
        assertTrue(asked.isEmpty())
        assertNull(rex.repo.lastSyncError, "nothing for Settings to show")

        mobile = false
        assertEquals(BackgroundSync.Synced, rex.backgroundSync())
        assertEquals(listOf("https://blog.example/feed"), asked)
    }

    @Test
    fun onThisPhoneOnMobileDataWithFetchingOnItFetches() = runBlocking {
        val rex = testApp(onMobileData = { true }, feeds = feeds)
        rex.startOnThisPhone()
        LocalStore(rex.db, rex.now).subscribe("https://blog.example/feed", "A blog")
        assertEquals(BackgroundSync.Synced, rex.backgroundSync())
        assertEquals(1, asked.size)
    }

    /**
     * iPhone asks for its next background refresh whenever a sync ends. Here whoever follows the status can't
     * run while the sync does, as when it ends before another thread has looked, so "running" is never seen.
     */
    @Test
    fun aSyncThatEndsBeforeAnyoneSawItRunningIsStillNoticed() = runBlocking {
        val rex = testApp(server)
        rex.signIn("http://100.64.0.1", GOOD_KEY)
        var ended = 0
        val following = launch { rex.syncsEnding().collect { ended++ } }
        yield()
        rex.sync()
        yield()
        assertEquals(1, ended)
        server.offline = true
        assertEquals(BackgroundSync.Failed, rex.backgroundSync())
        yield()
        assertEquals(2, ended, "a failed one too")
        following.cancelAndJoin()
    }
}
