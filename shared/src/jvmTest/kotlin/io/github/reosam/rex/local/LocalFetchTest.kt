package io.github.reosam.rex.local

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.RexRepository
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.source.SourceException
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Phone-only fetching against a small HTTP server on this machine; nothing leaves it. */
class LocalFetchTest {
    private val routes = ConcurrentHashMap<String, (HttpExchange) -> Unit>()
    private val requests = ConcurrentHashMap<String, MutableList<Map<String, String?>>>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = Executors.newCachedThreadPool()
        createContext("/") { ex ->
            val path = ex.requestURI.path
            requests.getOrPut(path) { java.util.Collections.synchronizedList(mutableListOf()) } += mapOf(
                "ua" to ex.requestHeaders.getFirst("User-Agent"),
                "inm" to ex.requestHeaders.getFirst("If-None-Match"),
                "ims" to ex.requestHeaders.getFirst("If-Modified-Since"),
            )
            try {
                (routes[path] ?: { send(it, 404, "nothing here") })(ex)
            } catch (_: Exception) {
            } finally {
                ex.close()
            }
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"

    @AfterTest
    fun stop() = server.stop(0)

    private var clock = 1_800_000_000_000L // 15 Jan 2027
    private val db = jvmDatabase(null)
    private val q = db.rexQueries
    private val fetcher = HttpFeedFetcher(feedUserAgent("1.2.3"), timeoutMs = 1_500)
    private val fetch = LocalFetch(db, fetcher) { clock }
    private val store = LocalStore(db) { clock }

    private fun send(ex: HttpExchange, status: Int, body: String, headers: Map<String, String> = emptyMap()) {
        headers.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
        val bytes = body.toByteArray()
        if (status == 304) {
            ex.sendResponseHeaders(304, -1)
        } else {
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.write(bytes)
        }
    }

    private fun rss(n: Int, title: String = "Blog", from: Int = 0) = buildString {
        append("<rss version=\"2.0\"><channel><title>$title</title><link>https://blog.example/</link>")
        for (i in from until from + n) {
            append("<item><guid>post-$i</guid><title>Post $i</title><link>https://blog.example/$i</link>")
            append("<pubDate>${rfc822(i)}</pubDate><description>Text $i</description></item>")
        }
        append("</channel></rss>")
    }

    /** Post i is i days after 1 Jan 2026. */
    private fun rfc822(i: Int): String {
        val d = java.time.LocalDate.of(2026, 1, 1).plusDays(i.toLong())
        return java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(d.atStartOfDay(java.time.ZoneOffset.UTC))
    }

    private fun subscribe(path: String) = store.subscribe("$base$path", path)
    private fun feed(id: Long) = q.localFeedById(id).executeAsOne()

    @Test
    fun firstFetchStoresPostsAndTheSecondSendsValidatorsAndGets304() = runBlocking {
        routes["/feed"] = { ex ->
            if (ex.requestHeaders.getFirst("If-None-Match") == "\"v1\"") send(ex, 304, "", mapOf("ETag" to "\"v1\""))
            else send(ex, 200, rss(3), mapOf("ETag" to "\"v1\"", "Last-Modified" to "Wed, 16 Dec 2026 10:00:00 GMT"))
        }
        val id = subscribe("/feed")
        val first = fetch.fetch()
        assertEquals(FetchReport(1, 1, 0, 0, 3, 0, 0), first)
        assertEquals("Blog", feed(id).title)
        assertEquals("\"v1\"", feed(id).etag)
        assertEquals(3L, q.entryCount().executeAsOne())

        clock += 60_000
        val second = fetch.fetch()
        assertEquals(FetchReport(1, 0, 1, 0, 0, 0, 0), second)
        val sent = requests["/feed"]!!
        assertEquals("Rex/1.2.3 (+https://github.com/reo-sam/rex-rss)", sent[0]["ua"])
        assertNull(sent[0]["inm"], "nothing to send the first time")
        assertEquals("\"v1\"", sent[1]["inm"])
        assertEquals("Wed, 16 Dec 2026 10:00:00 GMT", sent[1]["ims"])
        assertEquals(clock, feed(id).lastSuccess)
        assertEquals(3L, q.entryCount().executeAsOne())
    }

    @Test
    fun a301MovesTheStoredAddressAndA302DoesNot() = runBlocking {
        routes["/old"] = { send(it, 301, "", mapOf("Location" to "/new")) }
        routes["/new"] = { send(it, 200, rss(1)) }
        routes["/away"] = { send(it, 302, "", mapOf("Location" to "$base/today")) }
        routes["/today"] = { send(it, 200, rss(1, "Other")) }
        val moved = subscribe("/old")
        val visiting = subscribe("/away")
        val report = fetch.fetch()
        assertEquals(2, report.changed)
        assertEquals("$base/new", feed(moved).feedUrl, "permanent: the blog lives at the new address now")
        assertEquals("$base/away", feed(visiting).feedUrl, "temporary: keep asking the old address")
        clock += 60_000
        fetch.fetch()
        assertEquals(1, requests["/old"]!!.size, "the old address isn't asked again")
    }

    @Test
    fun failingFeedsBackOff1Then6Then24HoursSayWhyAndStaySubscribed() = runBlocking {
        routes["/gone"] = { send(it, 410, "gone") }
        routes["/ok"] = { send(it, 200, rss(1)) }
        val gone = subscribe("/gone")
        val missing = subscribe("/missing")
        subscribe("/ok")
        val repo = RexRepository(db) { clock }

        val r1 = fetch.fetch()
        assertEquals(2, r1.failed)
        assertEquals("the site answered 410", feed(gone).lastError)
        assertEquals("Couldn't fetch since 15 Jan: the site answered 404", repo.fetchProblem(missing, "UTC"))
        assertEquals(clock + HOUR, feed(missing).nextFetch)

        // Not asked again until the hour is up
        clock += 30 * MINUTE
        assertEquals(1, fetch.fetch().asked)
        clock += 31 * MINUTE
        fetch.fetch()
        assertEquals(clock + 6 * HOUR, feed(missing).nextFetch)
        clock += 7 * HOUR
        fetch.fetch()
        assertEquals(clock + 24 * HOUR, feed(missing).nextFetch)
        assertEquals(3L, feed(missing).failures)
        assertEquals("Couldn't fetch since 15 Jan: the site answered 404", repo.fetchProblem(missing, "UTC"),
            "still the date it first failed")
        assertEquals(3, q.localFeeds().executeAsList().size, "never dropped")

        // Working again: the problem goes and it is fetched every time
        routes["/missing"] = { send(it, 200, rss(2)) }
        clock += 25 * HOUR
        fetch.fetch()
        assertNull(repo.fetchProblem(missing, "UTC"))
        assertEquals(0L, feed(missing).nextFetch)
        assertEquals(0L, feed(missing).failures)
    }

    @Test
    fun aSlowSiteAnOversizedFeedAndAWebPageFail() = runBlocking {
        routes["/slow"] = { Thread.sleep(3_000); send(it, 200, rss(1)) }
        routes["/big"] = { send(it, 200, rss(1) + " ".repeat(6 * 1024 * 1024)) }
        routes["/page"] = { send(it, 200, "<!doctype html><html><head><title>Home</title></head><body><p>Hi</p></body></html>",
            mapOf("Content-Type" to "text/html")) }
        routes["/ok"] = { send(it, 200, rss(1)) }
        val slow = subscribe("/slow")
        val big = subscribe("/big")
        val page = subscribe("/page")
        subscribe("/ok")
        val report = fetch.fetch()
        assertEquals(3, report.failed)
        assertEquals("the site took too long to answer", feed(slow).lastError)
        assertEquals("the feed is larger than 5 MB", feed(big).lastError)
        assertEquals("not a feed", feed(page).lastError)
    }

    @Test
    fun whenNothingAnswersTheDeviceIsOfflineAndNoBlogIsBlamed() = runBlocking {
        val dead = java.net.ServerSocket(0).use { it.localPort } // a port nobody listens on
        val a = store.subscribe("http://127.0.0.1:$dead/a", "a")
        val b = store.subscribe("http://127.0.0.1:$dead/b", "b")
        val e = assertFailsWith<FeedFetchException> { fetch.fetch() }
        assertTrue(e.noNetwork)
        assertEquals(0L, feed(a).failures)
        assertEquals(0L, feed(b).nextFetch)
    }

    @Test
    fun atMostSixFeedsAtATime() = runBlocking {
        val now = AtomicInteger()
        val most = AtomicInteger()
        repeat(15) { i ->
            routes["/f$i"] = { ex ->
                most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
                Thread.sleep(150)
                now.decrementAndGet()
                send(ex, 200, rss(1, "Blog $i"))
            }
            subscribe("/f$i")
        }
        assertEquals(15, fetch.fetch().changed)
        assertTrue(most.get() in 2..6, "at most 6 at once, saw ${most.get()}")
    }

    @Test
    fun keeps200NewestPerBlogPlusStarredAndOpenedPostsAndPrunedOnesStayGone() = runBlocking {
        routes["/many"] = { send(it, 200, rss(250)) }
        val id = subscribe("/many")
        val r = fetch.fetch()
        assertEquals(250, r.added)
        assertEquals(50, r.pruned, "the first fetch keeps only the newest 200")
        assertEquals(200L, q.entryCount().executeAsOne())

        // Post 0 is gone; post 60 is the oldest kept. Star one old post, open another.
        val ids = q.blogEntries(id, 300, 0).executeAsList()
        val oldest = ids.last()
        assertEquals("Post 50", oldest.title)
        val repo = RexRepository(db) { clock }
        repo.setStarred(oldest.id, true)
        repo.recordOpen(ids[ids.size - 2].id)

        // 20 new posts arrive; the feed still sends the old ones too
        routes["/many"] = { send(it, 200, rss(270)) }
        clock += HOUR
        val again = fetch.fetch()
        assertEquals(20, again.added, "pruned posts aren't added back")
        assertEquals(18, again.pruned)
        assertEquals(202L, q.entryCount().executeAsOne(), "200 newest, plus the starred and the opened post")
        assertEquals(202L, q.localEntryCount(id).executeAsOne(), "pruned posts are marked, not forgotten")
    }

    @Test
    fun phoneOnlyModeSyncsThroughTheSameEngineAndScreens() = runBlocking {
        routes["/feed"] = { send(it, 200, rss(3), mapOf("ETag" to "\"x\"")) }
        val rex = RexApp(jvmDatabase(null), MemorySecretStore(), { clock }, appVersion = "9.9", feedFetcher = fetcher)
        rex.startOnThisPhone()
        assertTrue(rex.signedIn.value)
        assertTrue(rex.isPhoneOnly)
        val id = LocalStore(rex.db) { clock }.subscribe("$base/feed", "feed")

        val report = rex.sync()!!
        assertEquals(3, report.fetched)
        val home = rex.repo.home(2)
        assertEquals(listOf("Blog"), home.map { it.title })
        assertEquals(2, home.single().posts.size)

        // Read and starred stay on the phone; the outbox empties on the next sync
        val post = home.single().posts.first().id
        rex.repo.setRead(post, true)
        rex.repo.setStarred(post, true)
        clock += 20 * MINUTE
        rex.sync()
        assertEquals(0, rex.repo.pendingOutboxCount())
        val entry = rex.db.rexQueries.entryById(post).executeAsOne()
        assertEquals(1L, entry.read)
        assertEquals(1L, entry.starred)
        assertEquals(id, entry.feedId)

        // A sync a day later walks every post (the "full" sync) and marks none gone
        clock += 25 * HOUR
        assertTrue(rex.sync()!!.full)
        assertEquals(0L, rex.db.rexQueries.countServerGone().executeAsOne())
    }

    @Test
    fun onMobileDataWithFetchingOffNothingIsFetched() = runBlocking {
        routes["/feed"] = { send(it, 200, rss(1)) }
        val rex = RexApp(jvmDatabase(null), MemorySecretStore(), { clock }, onMobileData = { true }, feedFetcher = fetcher)
        rex.startOnThisPhone()
        LocalStore(rex.db) { clock }.subscribe("$base/feed", "feed")
        assertTrue(rex.repo.fetchOnMobileData, "on unless turned off")
        rex.repo.fetchOnMobileData = false
        assertFailsWith<SourceException.WaitingForWifi> { rex.sync() }
        assertNull(requests["/feed"])
        rex.repo.fetchOnMobileData = true
        rex.sync()
        assertEquals(1, requests["/feed"]!!.size)
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
    }
}
