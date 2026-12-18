package io.github.reosam.rex.sync

import io.github.reosam.rex.data.RexRepository
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.source.SourceException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncEngineTest {
    private val day = 24L * 3600 * 1000
    private var now = 100L * day
    private val db = jvmDatabase(null)
    private val repo = RexRepository(db) { now }
    private val sync = SyncEngine(db) { now }
    private val server = FakeFeedSource()

    private fun seed() {
        server.addFeed(1, "Alpha"); server.addFeed(2, "Beta"); server.addFeed(3, "Empty")
        // Alpha: 1200 posts, more than one page
        for (i in 1L..1200L) server.addEntry(i, 1, published = now - (1201 - i) * 3600_000L, read = i % 2 == 0L)
        server.addEntry(2001, 2, published = now - 10 * day, starred = true)
        server.addEntry(2002, 2, published = now - 2 * day)
    }

    @Test
    fun firstSyncPagesThroughEveryPost() = runTest {
        seed()
        val report = sync.sync(server)
        assertTrue(report.full)
        assertEquals(1202L, db.rexQueries.entryCount().executeAsOne())
        assertEquals(600L, db.rexQueries.countRead().executeAsOne())
        assertEquals(1L, db.rexQueries.countStarred().executeAsOne())
        assertTrue(server.queries.all { it.limit <= 1000 })
        assertTrue(server.queries.size >= 2, "should page")
        val home = repo.home(2)
        assertEquals(listOf("Alpha", "Beta", "Empty"), home.map { it.title })
        assertEquals(listOf(1200L, 1199L), home[0].posts.map { it.id })
        assertTrue(home[2].posts.isEmpty())
    }

    @Test
    fun postsDeletedOnTheServerAreKeptAndMarked() = runTest {
        seed()
        sync.sync(server)
        // Miniflux cleans out Beta's posts
        server.entries.remove(2001); server.entries.remove(2002)
        val report = sync.sync(server, forceFull = true)
        assertEquals(2, report.markedGone)
        assertEquals(1202L, db.rexQueries.entryCount().executeAsOne())
        assertEquals(2L, db.rexQueries.countServerGone().executeAsOne())
        val beta = repo.home(2).single { it.title == "Beta" }
        assertEquals(listOf(2002L, 2001L), beta.posts.map { it.id })
        assertEquals(now - 2 * day, beta.lastPublished)
        assertTrue(repo.blogPage(2, 10, 0).all { it.serverGone })
    }

    @Test
    fun laterSyncsFetchNewPostsAndChangesOnly() = runTest {
        seed()
        sync.sync(server)
        server.queries.clear()
        now += 3600_000; server.clockSeconds = now / 1000
        server.addEntry(3000, 2, published = now)
        server.changeOnServer(5, read = true)          // read in the Miniflux web interface
        server.changeOnServer(2, read = false)
        val report = sync.sync(server)
        assertFalse(report.full)
        assertTrue(server.queries.any { it.afterEntryId == 2002L && it.changedAfterEpochSeconds == null })
        assertTrue(server.queries.any { it.changedAfterEpochSeconds != null })
        assertTrue(report.fetched >= 3)
        assertEquals(1L, db.rexQueries.entryById(5).executeAsOne().read)
        assertEquals(0L, db.rexQueries.entryById(2).executeAsOne().read)
        assertEquals(3000L, repo.home(2).first().posts.first().id)
    }

    @Test
    fun readStatusGoesThroughTheOutboxAndSurvivesBeingOffline() = runTest {
        seed()
        sync.sync(server)
        repo.setRead(1, true)
        repo.setRead(2, false)
        assertEquals(2, repo.pendingOutboxCount())
        server.offline = true
        assertFailsWith<SourceException.Unreachable> { sync.sync(server) }
        assertEquals(2, repo.pendingOutboxCount(), "nothing lost while offline")
        assertEquals(1L, db.rexQueries.outboxFor(1).executeAsOne().attempts)
        server.offline = false
        now += 60_000; server.clockSeconds = now / 1000
        sync.sync(server)
        assertEquals(0, repo.pendingOutboxCount())
        assertTrue(server.entries.getValue(1).read)
        assertFalse(server.entries.getValue(2).read)
        assertEquals(1L, db.rexQueries.entryById(1).executeAsOne().read)
    }

    @Test
    fun starsGoThroughTheOutboxAsTheWantedState() = runTest {
        seed()
        sync.sync(server)
        repo.setStarred(2002, true)
        repo.setStarred(2001, false)
        assertEquals(1L, db.rexQueries.entryById(2002).executeAsOne().starred, "changed here at once")
        val report = sync.sync(server)
        assertEquals(2, report.pushed)
        assertEquals(0, repo.pendingOutboxCount())
        assertTrue(server.entries.getValue(2002).starred)
        assertFalse(server.entries.getValue(2001).starred)
        assertEquals(listOf(2001L, 2002L), server.starToggles.sorted())
    }

    @Test
    fun aDoubleTapSendsNothing() = runTest {
        seed()
        sync.sync(server)
        repo.setStarred(2002, true)
        repo.setStarred(2002, false)
        sync.sync(server)
        assertFalse(server.entries.getValue(2002).starred)
        assertEquals(emptyList(), server.starToggles, "the server already had the wanted state")
        assertEquals(0, repo.pendingOutboxCount())
    }

    @Test
    fun aRetryAfterALostAnswerDoesNotFlipTheStarBack() = runTest {
        seed()
        sync.sync(server)
        repo.setStarred(2002, true)
        server.loseNextToggleAnswer = true
        assertFailsWith<SourceException.Unreachable> { sync.sync(server) }
        assertTrue(server.entries.getValue(2002).starred, "the toggle reached the server")
        assertEquals(1, repo.pendingOutboxCount(), "but Rex didn't hear back, so it stays queued")
        sync.sync(server)
        assertTrue(server.entries.getValue(2002).starred, "the retry saw it was already starred")
        assertEquals(listOf(2002L), server.starToggles)
        assertEquals(0, repo.pendingOutboxCount())
    }

    @Test
    fun aQueuedStarWinsOverStaleServerStateAndAGonePostIsDropped() = runTest {
        seed()
        sync.sync(server)
        repo.setStarred(2002, true)
        server.offline = true
        runCatching { sync.sync(server) }
        server.offline = false
        assertEquals(1L, db.rexQueries.entryById(2002).executeAsOne().starred)
        server.entries.remove(2002)
        sync.sync(server)
        assertEquals(0, repo.pendingOutboxCount(), "the server no longer has the post")
        assertEquals(emptyList(), server.starToggles)
    }

    @Test
    fun queuedChangeWinsOverStaleServerStatus() = runTest {
        seed()
        sync.sync(server)
        repo.setRead(3, true)
        // A full sync that cannot push (push fails) must not undo the local change; simulate by
        // storing a server page while the change is still queued
        server.offline = true
        runCatching { sync.sync(server) }
        server.offline = false
        assertEquals(1L, db.rexQueries.entryById(3).executeAsOne().read)
        assertNotNull(db.rexQueries.outboxFor(3).executeAsOneOrNull())
    }

    @Test
    fun feedsUnsubscribedOnTheServerLeaveHome() = runTest {
        seed()
        sync.sync(server)
        server.feeds.removeAll { it.id == 3L }
        sync.sync(server)
        assertNull(repo.home(2).firstOrNull { it.feedId == 3L })
    }

    @Test
    fun newBlogsStartOnTheChosenLevelAndKnownOnesStayPut() = runTest {
        seed()
        sync.sync(server)
        // Blogs already here keep Shelf when the setting changes
        repo.newBlogLevel = io.github.reosam.rex.data.Level.Quiet
        server.addFeed(4, "Delta")
        sync.sync(server)
        assertEquals(io.github.reosam.rex.data.Level.Shelf, repo.level(1))
        assertEquals(io.github.reosam.rex.data.Level.Quiet, repo.level(4))
        // Not a choice made by hand, so it stays open to Rex's suggestions
        assertEquals(0L, db.rexQueries.levelFor(4).executeAsOne().byHand)
        // A blog moved by hand after that keeps its level on later syncs
        repo.setLevel(4, io.github.reosam.rex.data.Level.Front)
        sync.sync(server)
        assertEquals(io.github.reosam.rex.data.Level.Front, repo.level(4))
    }

    @Test
    fun newBlogsStartingOnFrontGoToTheEndOfFront() = runTest {
        seed()
        sync.sync(server)
        repo.setLevel(1, io.github.reosam.rex.data.Level.Front)
        repo.newBlogLevel = io.github.reosam.rex.data.Level.Front
        server.addFeed(5, "Echo")
        sync.sync(server)
        val front = db.rexQueries.allLevels().executeAsList().filter { it.level == 0L }.sortedBy { it.frontOrder }.map { it.feedId }
        assertEquals(listOf(1L, 5L), front)
    }

    @Test
    fun tagsAreStoredAndPostsStoredBeforeTagsGetThemFromOneFullSync() = runTest {
        server.addFeed(1, "Alpha")
        server.addEntry(1, 1, published = now - day, tags = listOf("Physics"))
        server.addEntry(2, 1, published = now - day)
        sync.sync(server)
        val q = db.rexQueries
        assertEquals(listOf("Physics"), q.tagsOf(1).executeAsList())
        assertEquals(2L, q.indexedCount().executeAsOne(), "new posts go straight into the search index")

        // An update from a Rex that kept no tags: the same posts, unchanged on the server, now with tags
        q.deleteTagsOf(1)
        server.entries[2] = server.entries[2]!!.copy(tags = listOf("Essays", "essays"))
        q.putValue(io.github.reosam.rex.data.SearchIndex.KEY_TAGS_BACKFILL, "1")
        now += 60_000
        val report = sync.sync(server)
        assertTrue(report.full, "the backfill walks every post")
        assertEquals(listOf("Physics"), q.tagsOf(1).executeAsList())
        assertEquals(listOf("Essays"), q.tagsOf(2).executeAsList())
        assertNull(q.getValue(io.github.reosam.rex.data.SearchIndex.KEY_TAGS_BACKFILL).executeAsOneOrNull())
        now += 60_000
        assertFalse(sync.sync(server).full, "only once")
    }
}
