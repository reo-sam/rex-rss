package io.github.reosam.rex

import io.github.reosam.rex.data.Level
import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.ReaderOrigin
import io.github.reosam.rex.data.RuleKind
import io.github.reosam.rex.local.FoundFeed
import io.github.reosam.rex.source.SourceException
import io.github.reosam.rex.sync.FakeFeedSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Unsubscribing with Miniflux: the server is told only after Undo, and a blog stays hidden until the server has deleted it, or is back. */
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

    private fun restarted(rex: RexApp) = RexApp(rex.db, MemorySecretStore().apply { writeApiKey(GOOD_KEY) }, { now },
        pageFetcher = NO_PAGES, sourceFactory = { _, _ -> server })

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
        assertTrue(rex.finishUnsubscribing(1), "nothing left to do")
        assertEquals(emptyList(), server.deletions)
    }

    @Test
    fun afterUndoTheServerDeletesItAndRexItsCopy() = runBlocking {
        val rex = signedIn()
        rex.repo.setLevel(1, Level.Quiet)
        rex.repo.addRule(1, RuleKind.Under, "100")
        rex.repo.setRead(12, true) // still to be sent
        rex.startUnsubscribing(1)
        assertTrue(rex.finishUnsubscribing(1))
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
    fun offlineTheBlogStaysHiddenAndEverySyncAsksAgain() = runBlocking {
        val rex = signedIn()
        assertEquals(1, rex.repo.searchPosts("11", 10).size)
        rex.startUnsubscribing(1)
        server.offline = true
        assertFalse(rex.finishUnsubscribing(1))
        assertEquals(emptyList(), rex.leaving(), "Undo isn't offered twice")
        assertFailsWith<SourceException.Unreachable> { rex.sync() }
        assertEquals("Couldn't reach the server.", rex.repo.lastSyncError)
        assertEquals(setOf(2L), rex.onHome())
        assertNotNull(rex.repo.post(11), "Rex deletes its copy last")

        // The server is there but in trouble: the sync goes on, and its list of blogs doesn't bring this one back
        server.offline = false
        server.refusal = SourceException.Server(503, "Service Unavailable")
        rex.sync(); rex.sync(forceFull = true)
        assertEquals(setOf(2L), rex.onHome())
        assertTrue(rex.repo.searchPosts("11", 10).isEmpty())
        assertEquals(setOf(2L), rex.repo.everything(50).map { it.feedId }.toSet())
        assertEquals(setOf(2L), generateSequence(22L) { rex.repo.nextPost(it, ReaderOrigin.Everything) }.map { rex.repo.post(it)!!.feedId }.toSet())
        assertNull(rex.followedBlog("https://blog1.example"))
        assertEquals(emptyList(), rex.notUnsubscribed.first())

        // Any sync will do, one in the background too, after a restart
        server.refusal = null
        val again = restarted(rex)
        assertEquals(BackgroundSync.Synced, again.backgroundSync())
        assertEquals(listOf(1L), server.deletions)
        assertNull(again.repo.feed(1))
        assertNull(again.repo.post(11))
        again.sync()
        assertEquals(listOf(1L), server.deletions, "asked no more")
    }

    @Test
    fun aRefusalBringsTheBlogBackAndIsKeptUntilTold() = runBlocking {
        val rex = signedIn()
        rex.repo.setLevel(1, Level.Front)
        rex.startUnsubscribing(1)
        server.refusal = SourceException.Unauthorized()
        assertTrue(rex.finishUnsubscribing(1), "settled")
        assertEquals(setOf(1L, 2L), rex.onHome())
        assertEquals(Level.Front, rex.repo.level(1))
        val told = RexApp.NotUnsubscribed(RexApp.FollowedBlog(1, "Blog 1"), "The server refused the API key.")
        assertEquals(listOf(told), rex.notUnsubscribed.first())
        rex.toldNotUnsubscribed(1)
        assertEquals(emptyList(), rex.notUnsubscribed.first())
        server.refusal = null
        rex.sync()
        assertEquals(emptyList(), server.deletions, "it isn't tried again behind anyone's back")

        // Refused in a sync nobody watched: said when Rex is next opened
        rex.startUnsubscribing(1)
        server.offline = true
        assertFalse(rex.finishUnsubscribing(1))
        server.offline = false
        server.refusal = SourceException.Server(400, "no")
        rex.backgroundSync()
        assertEquals(setOf(1L, 2L), rex.onHome())
        assertEquals(listOf("The server answered 400: no"), restarted(rex).notUnsubscribed.first().map { it.why })
    }

    @Test
    fun whichFailuresAreRefusals() {
        val refusals = listOf(SourceException.Unauthorized(), SourceException.Server(400, ""), SourceException.Server(405, ""), SourceException.Server(422, ""))
        val passing = listOf(SourceException.Unreachable(null), SourceException.NotMiniflux("a Wi-Fi's sign-in page"),
            SourceException.Server(302, ""), SourceException.Server(408, ""), SourceException.Server(429, ""),
            SourceException.Server(500, ""), SourceException.Server(502, ""), SourceException.Server(503, ""))
        refusals.forEach { assertTrue(it.isRefusal, it.message) }
        passing.forEach { assertFalse(it.isRefusal, it.message) }
    }

    @Test
    fun aLostAnswerIsSettledByTheNextSync() = runBlocking {
        val rex = signedIn()
        rex.startUnsubscribing(1)
        server.loseNextDeletionAnswer = true
        assertFalse(rex.finishUnsubscribing(1))
        rex.sync()
        assertNull(rex.repo.feed(1))
        assertNull(rex.repo.post(11))
    }

    @Test
    fun savedPostsAreCountedOnTheServerAndHere() = runBlocking {
        val rex = signedIn()
        assertEquals(1, rex.savedPosts(1))
        // Starred on the server's own pages, and here, since the last sync
        server.entries[12] = server.entries.getValue(12).copy(starred = true)
        assertEquals(2, rex.savedPosts(1))
        rex.repo.setStarred(11, false)
        assertEquals(1, rex.savedPosts(1))
        // One the server has deleted already, which Rex has kept
        server.entries.remove(12L); server.entries.remove(11L)
        assertEquals(0, rex.savedPosts(1))
        assertEquals(1, rex.savedPosts(2))
        server.entries.remove(21L)
        rex.sync(forceFull = true)
        assertEquals(1, rex.savedPosts(2))
        // No answer: as many as Rex knows of
        rex.repo.setStarred(22, true)
        server.offline = true
        assertEquals(2, rex.savedPosts(2))
    }

    @Test
    fun closedBeforeUndoRanOutRexStillKnowsAndHasToldTheServerNothing() = runBlocking {
        val rex = signedIn()
        rex.startUnsubscribing(1)
        // Started again on the same database, as after being closed
        val again = restarted(rex)
        assertEquals(listOf(RexApp.FollowedBlog(1, "Blog 1")), again.unsubscribing.first())
        again.sync()
        assertEquals(setOf(2L), again.onHome())
        assertEquals(emptyList(), server.deletions)
        assertTrue(again.finishUnsubscribing(1))
        assertEquals(listOf(1L), server.deletions)
    }

    @Test
    fun aSyncThatAskedBeforeTheBlogWentDoesntBringItBack() = runBlocking {
        val rex = signedIn()
        rex.startUnsubscribing(1)
        server.afterListing = { server.afterListing = null; assertTrue(rex.finishUnsubscribing(1)) }
        rex.sync()
        assertEquals(listOf(1L), server.deletions)
        assertNull(rex.repo.feed(1))
        assertEquals(setOf(2L), rex.onHome())

        // The same with a new post on its way
        server.addEntry(23, 2, published = 1_799_000_000_009L)
        rex.startUnsubscribing(2)
        server.afterPage = { server.afterPage = null; assertTrue(rex.finishUnsubscribing(2)) }
        rex.sync()
        assertEquals(listOf(1L, 2L), server.deletions)
        assertNull(rex.repo.feed(2))
        assertNull(rex.repo.post(23))
        assertEquals(emptySet(), rex.onHome())
    }

    @Test
    fun deletedOnTheServersOwnPagesMeanwhileRexsCopyGoesToo() = runBlocking {
        val rex = signedIn()
        rex.startUnsubscribing(1)
        server.deleteFeed(1); server.deletions.clear()
        rex.sync()
        assertEquals(setOf(2L), rex.repo.everything(50).map { it.feedId }.toSet())
        assertTrue(rex.finishUnsubscribing(1))
        assertNull(rex.repo.feed(1))
        assertNull(rex.repo.post(11))
    }

    @Test
    fun severalAtOnceEachHaveTheirOwnUndo() = runBlocking {
        val rex = signedIn()
        rex.startUnsubscribing(2); rex.startUnsubscribing(1)
        assertEquals(listOf(2L, 1L), rex.leaving())
        rex.undoUnsubscribe(2)
        assertTrue(rex.finishUnsubscribing(1))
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

        // The same while the server is still to be asked again: the deletion is called off
        rex.startUnsubscribing(1)
        server.refusal = SourceException.Server(500, "database is locked")
        assertFalse(rex.finishUnsubscribing(1))
        assertEquals(1L, rex.addBlog(feed))
        server.refusal = null
        rex.sync()
        assertEquals(setOf(1L, 2L), rex.onHome())
        assertEquals(emptyList(), server.deletions + server.created)

        // Unless it has been deleted already, and only the answer was lost
        rex.startUnsubscribing(1)
        server.loseNextDeletionAnswer = true
        assertFalse(rex.finishUnsubscribing(1))
        val id = rex.addBlog(feed)
        assertEquals(1, server.created.size)
        assertNotNull(rex.repo.feed(id))
        assertEquals(1, rex.repo.blogPage(id, 10, 0).size)
    }

    @Test
    fun signingOutForgetsIt() = runBlocking {
        val rex = signedIn()
        rex.startUnsubscribing(1)
        rex.signOut()
        assertEquals(emptyList(), rex.leaving())
        assertTrue(rex.finishUnsubscribing(1))
        assertEquals(emptyList(), server.deletions)
    }
}
