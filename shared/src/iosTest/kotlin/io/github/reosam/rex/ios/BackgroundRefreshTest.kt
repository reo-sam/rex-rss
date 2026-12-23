package io.github.reosam.rex.ios

import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.MemoryFolders
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.WeeklyCopy
import io.github.reosam.rex.data.testDatabase
import io.github.reosam.rex.source.FeedSource
import io.github.reosam.rex.source.RemoteFeed
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** When Rex asks iOS for a background refresh, and what a run does with the time it gets (M6 Part 5). */
class BackgroundRefreshTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun stop() = scope.cancel()

    private class Scheduler : RefreshScheduler {
        val asked = mutableListOf<String>()
        override fun request(earliestInSeconds: Double) { asked += "request ${earliestInSeconds.toInt()}" }
        override fun withdraw() { asked += "withdraw" }
    }

    private class Task : RefreshTask {
        var expiry: (() -> Unit)? = null
        val results = mutableListOf<Boolean>()
        val done = CompletableDeferred<Boolean>()
        override fun onExpiry(block: () -> Unit) { expiry = block }
        override fun finish(success: Boolean) { results += success; done.complete(success) }
    }

    private val server = FakeFeedSource().apply {
        addFeed(1)
        addEntry(1, 1, published = 1_700_000_000_000L)
    }

    @Test
    fun aRunAsksForTheNextFirstThenSyncsAndSaysItSucceeded() = runBlocking {
        val rex = testApp(server)
        rex.signIn("http://100.64.0.1", GOOD_KEY)
        val scheduler = Scheduler()
        var networkAsked = false
        val task = Task()
        BackgroundRefresh(rex, scope, scheduler, networkReady = { networkAsked = true }).run(task)
        assertTrue(withTimeout(10_000) { task.done.await() })
        assertEquals(listOf("request 3600"), scheduler.asked)
        assertTrue(networkAsked, "waits for the phone's answer on mobile data before syncing")
        assertEquals(1L, rex.db.rexQueries.entryById(1).executeAsOneOrNull()?.id)
        delay(100)
        assertEquals(listOf(true), task.results, "told once")
    }

    @Test
    fun withNobodySignedInARunWithdrawsTheRequestAndEnds() = runBlocking {
        val rex = testApp(server)
        val scheduler = Scheduler()
        val task = Task()
        BackgroundRefresh(rex, scope, scheduler).run(task)
        assertTrue(withTimeout(10_000) { task.done.await() })
        assertEquals(listOf("withdraw"), scheduler.asked)
        assertTrue(server.queries.isEmpty())
    }

    /** The weekly copy (M8 Part 2) needs no network, and waits its week however often iOS runs the refresh. */
    @Test
    fun aRunWritesTheWeeklyCopyOnlyWhenAWeekHasPassed() = runBlocking {
        var now = 1_800_000_000_000L
        val folders = MemoryFolders()
        val rex = testApp(server, now = { now }, folders = folders)
        rex.signIn("http://100.64.0.1", GOOD_KEY)
        rex.weeklyCopy.start("files", "the Files app")
        server.offline = true
        suspend fun run() {
            val task = Task()
            BackgroundRefresh(rex, scope, Scheduler()).run(task)
            withTimeout(10_000) { task.done.await() }
        }
        now += WeeklyCopy.WEEK_MS - 1
        run()
        assertEquals(1, folders.writes, "only the first, from switching on")
        now += 1
        run()
        assertEquals(now, rex.weeklyCopy.state.value?.last)
        assertEquals(setOf(WeeklyCopy.FILE_NAME, WeeklyCopy.PREVIOUS_NAME), folders.files.getValue("files").keys.toSet())
    }

    @Test
    fun anUnreachableServerEndsTheRunAsFailed() = runBlocking {
        val rex = testApp(server)
        rex.signIn("http://100.64.0.1", GOOD_KEY)
        server.offline = true
        val task = Task()
        BackgroundRefresh(rex, scope, Scheduler()).run(task)
        assertEquals(false, withTimeout(10_000) { task.done.await() })
    }

    @Test
    fun whenTimeRunsOutTheSyncStopsAndTheRunEndsOnce() = runBlocking {
        val stalled = CompletableDeferred<Unit>()
        val slow = object : FeedSource by server {
            override suspend fun feeds(): List<RemoteFeed> { stalled.complete(Unit); awaitCancellation() }
        }
        val rex = RexApp(testDatabase(), MemorySecretStore(), sourceFactory = { _, _ -> slow })
        rex.signIn("http://100.64.0.1", GOOD_KEY)
        val task = Task()
        BackgroundRefresh(rex, scope, Scheduler()).run(task)
        withTimeout(10_000) { stalled.await() }
        task.expiry!!.invoke()
        assertEquals(false, task.done.await())
        delay(200)
        assertEquals(listOf(false), task.results, "told once")
        assertEquals(false, rex.syncStatus.value.running, "the next sync can start")
    }

    @Test
    fun signingInAndOutAndEachSyncAskAgain() = runBlocking {
        val rex = testApp(server)
        val scheduler = Scheduler()
        val following = BackgroundRefresh(rex, scope, scheduler).follow()
        suspend fun settle() { delay(300) }
        settle()
        assertEquals(listOf("withdraw"), scheduler.asked, "nobody signed in yet")
        rex.signIn("http://100.64.0.1", GOOD_KEY)
        settle()
        assertEquals(listOf("withdraw", "request 3600"), scheduler.asked)
        rex.sync()
        settle()
        assertEquals(listOf("withdraw", "request 3600", "request 3600"), scheduler.asked, "after the sync")
        rex.signOut()
        settle()
        assertEquals("withdraw", scheduler.asked.last())
        following.cancel()
    }
}
