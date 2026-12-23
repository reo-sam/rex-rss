package io.github.reosam.rex

import io.github.reosam.rex.data.Level
import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.RuleKind
import io.github.reosam.rex.local.FoundFeed
import io.github.reosam.rex.source.SourceException
import io.github.reosam.rex.sync.FakeFeedSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Unsubscribing with Miniflux: the server is told only after Undo, and a blog is hidden only while it leaves. */
class UnsubscribeMinifluxTest {
    private var now = 1_800_000_000_000L
    private val server = FakeFeedSource().apply {
        for (feed in 1L..2L) {
            addFeed(feed)
            for (n in 1..2) addEntry(feed * 10 + n, feed, published = 1_799_000_000_000L + n, starred = n == 1)
        }
    }

    private fun signedIn(): RexApp = testApp(server, now = { now }).also { rex ->
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
    }

    private fun RexApp.onHome() = repo.home(2).map { it.feedId }.toSet()
    private suspend fun RexApp.leaving() = unsubscribing.first().map { it.id }

    @Test
    fun theServerIsToldNothingUntilUndoHasRunOut() = runBlocking {
        val rex = signedIn()
        rex.repo.setLevel(1, Level.Front)
        val since = rex.db.rexQueries.feedById(1).executeAsOne().addedAt
        rex.startUnsubscribing(1)
        assertEquals(setOf(2L), rex.onHome())
        assertEquals(listOf(RexApp.FollowedBlog(1, "Blog 1")), rex.unsubscribing.first())
        // Syncs come and go meanwhile, full ones too: still hidden, and the server still has it all
        now += 3 * 86_400_000L
        rex.sync(); rex.sync(forceFull = true); rex.backgroundSync()
        assertEquals(setOf(2L), rex.onHome())
        assertEquals(emptyList(), server.deletions)

        rex.undoUnsubscribe(1)
        assertEquals(setOf(1L, 2L), rex.onHome())
        assertEquals(Level.Front, rex.repo.level(1))
        assertEquals(since, rex.db.rexQueries.feedById(1).executeAsOne().addedAt, "followed since when it was")
        assertEquals(emptyList(), rex.leaving())
        assertNull(rex.finishUnsubscribing(1), "nothing left to do")
        assertEquals(emptyList(), server.deletions)
    }

    @Test
    fun afterUndoTheServerDeletesItAndRexItsCopy() = runBlocking {
        val rex = signedIn()
        rex.repo.setLevel(1, Level.Quiet)
        rex.repo.addRule(1, RuleKind.Under, "100")
        rex.repo.setRead(12, true) // still to be sent
        rex.startUnsubscribing(1)
        assertNull(rex.finishUnsubscribing(1))
        assertEquals(listOf(1L), server.deletions)
        assertEquals(setOf(2L), server.entries.values.map { it.feedId }.toSet())
        assertNull(rex.repo.feed(1))
        assertNull(rex.repo.post(11), "a starred post goes too, as on the server")
        assertTrue(rex.db.rexQueries.pendingOutbox().executeAsList().isEmpty())
        assertTrue(rex.repo.rules().isEmpty())
        assertEquals(emptyList(), rex.leaving())
        rex.sync(); rex.sync(forceFull = true)
        assertEquals(setOf(2L), rex.onHome())
        assertNull(rex.repo.feed(1))
        assertEquals(2, rex.repo.blogPage(2, 10, 0).size)
    }

    @Test
    fun whenTheServerCantBeReachedOrRefusesTheBlogIsBackAndSaysWhy() = runBlocking {
        val rex = signedIn()
        rex.repo.setLevel(1, Level.Front)
        rex.startUnsubscribing(1)
        server.offline = true
        assertEquals("Couldn't reach the server.", rex.finishUnsubscribing(1))
        assertEquals(setOf(1L, 2L), rex.onHome())
        assertEquals(Level.Front, rex.repo.level(1))
        assertEquals(emptyList(), rex.leaving(), "it isn't tried again behind anyone's back")
        server.offline = false
        rex.sync()
        assertEquals(emptyList(), server.deletions)

        server.refusal = SourceException.Server(500, "database is locked")
        rex.startUnsubscribing(1)
        assertEquals("The server answered 500: database is locked", rex.finishUnsubscribing(1))
        assertEquals(setOf(1L, 2L), rex.onHome())
    }

    @Test
    fun closedBeforeUndoRanOutRexStillKnowsAndHasToldTheServerNothing() = runBlocking {
        val rex = signedIn()
        rex.startUnsubscribing(1)
        // Started again on the same database, as after being closed
        val secrets = MemorySecretStore().apply { writeApiKey(GOOD_KEY) }
        val again = RexApp(rex.db, secrets, { now }, pageFetcher = NO_PAGES, sourceFactory = { _, _ -> server })
        assertEquals(listOf(RexApp.FollowedBlog(1, "Blog 1")), again.unsubscribing.first())
        again.sync()
        assertEquals(setOf(2L), again.onHome())
        assertEquals(emptyList(), server.deletions)
        assertNull(again.finishUnsubscribing(1))
        assertEquals(listOf(1L), server.deletions)
    }

    @Test
    fun aSyncThatAskedBeforeTheBlogWentDoesntBringItBack() = runBlocking {
        val rex = signedIn()
        rex.startUnsubscribing(1)
        server.afterListing = { server.afterListing = null; assertNull(rex.finishUnsubscribing(1)) }
        rex.sync()
        assertEquals(listOf(1L), server.deletions)
        assertNull(rex.repo.feed(1))
        assertEquals(setOf(2L), rex.onHome())

        // The same with a new post on its way
        server.addEntry(23, 2, published = 1_799_000_000_009L)
        rex.startUnsubscribing(2)
        server.afterPage = { server.afterPage = null; assertNull(rex.finishUnsubscribing(2)) }
        rex.sync()
        assertEquals(listOf(1L, 2L), server.deletions)
        assertNull(rex.repo.feed(2))
        assertNull(rex.repo.post(23))
        assertEquals(emptySet(), rex.onHome())
    }

    @Test
    fun deletedOnTheServersOwnPagesMeanwhileThereIsNothingToUndo() = runBlocking {
        val rex = signedIn()
        rex.startUnsubscribing(1)
        server.deleteFeed(1); server.deletions.clear()
        rex.sync()
        assertEquals(emptyList(), rex.leaving())
        rex.undoUnsubscribe(1)
        assertEquals(setOf(2L), rex.onHome())
    }

    @Test
    fun severalAtOnceEachHaveTheirOwnUndo() = runBlocking {
        val rex = signedIn()
        rex.startUnsubscribing(2); rex.startUnsubscribing(1)
        assertEquals(listOf(2L, 1L), rex.leaving())
        rex.undoUnsubscribe(2)
        assertNull(rex.finishUnsubscribing(1))
        assertEquals(listOf(1L), server.deletions)
        assertEquals(setOf(2L), rex.onHome())
    }

    @Test
    fun subscribingAgainMeanwhileKeepsItAndAfterwardsStartsAfresh() = runBlocking {
        val rex = signedIn()
        val feed = FoundFeed("https://blog1.example/feed", feed = null, serverTitle = "Blog 1")
        rex.startUnsubscribing(1)
        assertNull(rex.followedBlog("https://blog1.example"))
        assertEquals(1L, rex.addBlog(feed))
        assertEquals(setOf(1L, 2L), rex.onHome())
        assertEquals(emptyList(), server.created)

        rex.startUnsubscribing(1)
        assertNull(rex.finishUnsubscribing(1))
        val id = rex.addBlog(feed)
        assertNotNull(rex.repo.feed(id))
        assertEquals(1, rex.repo.blogPage(id, 10, 0).size)
    }

    @Test
    fun signingOutForgetsIt() = runBlocking {
        val rex = signedIn()
        rex.startUnsubscribing(1)
        rex.signOut()
        assertEquals(emptyList(), rex.leaving())
        assertNull(rex.finishUnsubscribing(1))
        assertEquals(emptyList(), server.deletions)
    }
}
