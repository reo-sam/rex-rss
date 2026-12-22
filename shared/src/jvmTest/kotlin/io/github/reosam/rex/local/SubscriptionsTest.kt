package io.github.reosam.rex.local

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.Level
import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.jvmDatabase
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Add a blog, OPML in and out, and unsubscribing, against sample pages served on this machine. */
class SubscriptionsTest {
    private val routes = ConcurrentHashMap<String, Pair<String, String>>() // path -> (content type, body)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = Executors.newCachedThreadPool()
        createContext("/") { ex: HttpExchange ->
            try {
                val route = routes[ex.requestURI.path]
                if (route == null) {
                    ex.sendResponseHeaders(404, -1)
                } else {
                    val bytes = route.second.toByteArray()
                    ex.responseHeaders.add("Content-Type", route.first)
                    ex.sendResponseHeaders(200, bytes.size.toLong())
                    ex.responseBody.write(bytes)
                }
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
    private val fetcher = HttpFeedFetcher(feedUserAgent("test"), timeoutMs = 2_000)
    private val discovery = FeedDiscovery(fetcher)

    private fun page(path: String, head: String) {
        routes[path] = "text/html" to "<!doctype html><html><head><title>Site</title>$head</head><body><p>Hello</p></body></html>"
    }

    private fun atom(path: String, title: String, posts: Int = 2) {
        routes[path] = "application/atom+xml" to buildString {
            append("<feed xmlns=\"http://www.w3.org/2005/Atom\"><title>$title</title><link href=\"https://site.example/\"/>")
            for (i in 1..posts) {
                append("<entry><id>$title-$i</id><title>$title post $i</title><link href=\"https://site.example/$i\"/>")
                append("<updated>2027-01-0${i}T10:00:00Z</updated><content type=\"html\">&lt;p&gt;Text $i&lt;/p&gt;</content></entry>")
            }
            append("</feed>")
        }
    }

    private fun rss(path: String, title: String) {
        routes[path] = "application/rss+xml" to "<rss version=\"2.0\"><channel><title>$title</title><link>https://site.example/</link>" +
            "<item><guid>a</guid><title>Only post</title><link>https://site.example/a</link></item></channel></rss>"
    }

    private fun phoneOnlyRex(): RexApp =
        RexApp(jvmDatabase(null), MemorySecretStore(), { clock }, feedFetcher = fetcher).also { it.startOnThisPhone() }

    // Discovery

    @Test
    fun aFeedAddressIsUsedAsItIs() = runBlocking {
        atom("/feed.xml", "Direct")
        val found = discovery.discover("$base/feed.xml").single()
        assertEquals("$base/feed.xml", found.url)
        assertEquals("Direct", found.title)
        assertEquals("Direct post 2", found.newest?.title)
    }

    @Test
    fun aSiteAddressFindsTheFeedItsPageLinksTo() = runBlocking {
        page("/", """<link rel="alternate" type="application/atom+xml" title="Posts" href="/posts.atom">
            <link rel="alternate" type="application/rss+xml" title="Comments" href="/comments/feed">""")
        atom("/posts.atom", "Linked")
        rss("/comments/feed", "Comments")
        val found = discovery.discover("$base/")
        // A comments feed is left out when the page has another
        assertEquals(listOf("$base/posts.atom"), found.map { it.url })
    }

    @Test
    fun severalFeedsAreAllOfferedToPickFrom() = runBlocking {
        page("/", """<link rel="alternate" type="application/atom+xml" href="atom.xml">
            <link rel="alternate" type="application/rss+xml" href="$base/rss.xml">
            <link rel="alternate" type="application/feed+json" href="/missing.json">""")
        atom("/atom.xml", "Atom one")
        rss("/rss.xml", "RSS one")
        val found = discovery.discover(base)
        assertEquals(setOf("$base/atom.xml", "$base/rss.xml"), found.map { it.url }.toSet())
    }

    @Test
    fun withoutLinksTheUsualPathsAreTried() = runBlocking {
        page("/blog/", "")
        atom("/blog/index.xml", "Under the folder")
        atom("/feed", "At the root")
        val found = discovery.discover("$base/blog/")
        assertEquals(setOf("$base/blog/index.xml", "$base/feed"), found.map { it.url }.toSet())
    }

    @Test
    fun aPageWithNoFeedSaysSo() = runBlocking {
        page("/", "")
        val e = assertFailsWith<DiscoveryException> { discovery.discover(base) }
        assertEquals("Found no feed at that address.", e.message)
        assertEquals("That isn't a web address.", assertFailsWith<DiscoveryException> { discovery.discover("not an address") }.message)
        assertTrue(assertFailsWith<DiscoveryException> { discovery.discover("$base/gone") }.message!!.startsWith("Couldn't open that address"))
    }

    @Test
    fun addressesWithoutHttpsGetIt() {
        assertEquals("https://example.com", FeedDiscovery.normalizeAddress(" example.com "))
        assertEquals("http://example.com/feed", FeedDiscovery.normalizeAddress("http://example.com/feed"))
        assertNull(FeedDiscovery.normalizeAddress("ftp://example.com"))
        assertNull(FeedDiscovery.normalizeAddress("hello"))
        assertEquals("http://bridge/feed", FeedDiscovery.normalizeAddress("http://bridge/feed"))
        assertNull(FeedDiscovery.normalizeAddress("https://"))
        assertEquals(
            listOf("https://a.example/blog/feed", "https://a.example/blog/rss", "https://a.example/blog/atom.xml",
                "https://a.example/blog/index.xml", "https://a.example/blog/feed.xml",
                "https://a.example/feed", "https://a.example/rss", "https://a.example/atom.xml",
                "https://a.example/index.xml", "https://a.example/feed.xml"),
            FeedDiscovery.usualPlaces("https://a.example/blog/index.html"),
        )
    }

    // Adding

    @Test
    fun anAddedBlogHasItsPostsAndStartsOnTheNewBlogLevel() = runBlocking {
        atom("/feed.xml", "New blog", posts = 3)
        val rex = phoneOnlyRex()
        rex.repo.newBlogLevel = Level.Quiet
        val found = rex.findFeeds("$base/feed.xml").single()
        val id = rex.addBlog(found)
        assertEquals("New blog", rex.repo.feed(id)?.title)
        assertEquals(Level.Quiet, rex.repo.level(id))
        assertEquals(3, rex.repo.blogPage(id, 50, 0).size)
        // Adding it again finds the same blog
        assertEquals(id, rex.subscribedAt(found.url))
        assertEquals(id, rex.addBlog(found))
    }

    // OPML

    @Test
    fun opmlRoundTripGivesTheSameSubscriptions() = runBlocking {
        val first = phoneOnlyRex()
        val store = LocalStore(first.db) { clock }
        store.subscribe("https://one.example/feed", "One & only", "https://one.example/")
        store.subscribe("https://two.example/atom.xml", "Two \"quoted\" <b>", "")
        store.subscribe("https://three.example/rss?x=1&y=2", "Three", "https://three.example/")
        val opml = first.exportOpml()
        assertTrue(first.opmlFileName().matches(Regex("rex-subscriptions-\\d{4}-\\d{2}-\\d{2}\\.opml")))

        val second = phoneOnlyRex()
        val result = second.importOpml(opml)
        assertEquals(RexApp.OpmlImport(added = 3, skipped = 0), result)
        assertEquals(parseOpml(opml.encodeToByteArray()), parseOpml(second.exportOpml().encodeToByteArray()))
        assertEquals(
            setOf("https://one.example/feed", "https://two.example/atom.xml", "https://three.example/rss?x=1&y=2"),
            parseOpml(second.exportOpml().encodeToByteArray()).map { it.feedUrl }.toSet(),
        )
        assertEquals("Two \"quoted\" <b>", parseOpml(opml.encodeToByteArray()).first { "two" in it.feedUrl }.title)

        // Importing again adds nothing
        assertEquals(RexApp.OpmlImport(added = 0, skipped = 3), second.importOpml(opml))
    }

    @Test
    fun nestedOutlinesAreAllTakenAndFoldersIgnored() {
        val opml = """<?xml version="1.0"?>
            <opml version="1.0"><head><title>Mine</title></head><body>
              <outline text="Tech">
                <outline text="A" type="rss" xmlUrl="https://a.example/feed" htmlUrl="https://a.example/"/>
                <outline text="Deeper"><outline title="B" xmlURL="https://b.example/rss"/></outline>
              </outline>
              <outline text="C" xmlUrl="https://c.example/atom"/>
              <outline text="C again" xmlUrl="https://c.example/atom"/>
              <outline text="No feed" htmlUrl="https://d.example/"/>
              <outline text="Not the web" xmlUrl="file:///etc/passwd"/>
            </body></opml>"""
        val blogs = parseOpml(opml.encodeToByteArray())
        assertEquals(listOf("https://a.example/feed", "https://b.example/rss", "https://c.example/atom"), blogs.map { it.feedUrl })
        assertEquals(listOf("A", "B", "C"), blogs.map { it.title })
        assertEquals("https://a.example/", blogs[0].siteUrl)
    }

    @Test
    fun malformedOpmlIsReadAsFarAsItGoesAndOtherFilesAreRefused() {
        // Unclosed tags and a bare ampersand: what can be read is still read
        val broken = """<opml><body><outline text="A & B" xmlUrl="https://a.example/feed"><outline text="C" xmlUrl="https://c.example/feed"></body>"""
        assertEquals(listOf("https://a.example/feed", "https://c.example/feed"), parseOpml(broken.encodeToByteArray()).map { it.feedUrl })
        assertFailsWith<OpmlException> { parseOpml("""{"version":1}""".encodeToByteArray()) }
        assertFailsWith<OpmlException> { parseOpml("<html><body>Hi</body></html>".encodeToByteArray()) }
        val rex = phoneOnlyRex()
        assertFailsWith<OpmlException> { rex.importOpml("not opml at all") }
        // An OPML file with no feeds is not an error
        assertEquals(RexApp.OpmlImport(0, 0), rex.importOpml("<opml><body></body></opml>"))
    }

    @Test
    fun miniflux_modeExportsTheBlogsItSynced() {
        val rex = RexApp(jvmDatabase(null), MemorySecretStore(), { clock })
        rex.db.rexQueries.upsertFeed(7, "Seven", "https://seven.example/", "https://seven.example/feed", null, 7)
        rex.db.rexQueries.upsertFeed(8, "Eight", "https://eight.example/", "https://eight.example/feed", null, 8)
        rex.db.rexQueries.setFeedRemoved(1, 8)
        assertEquals(listOf(OpmlBlog("https://seven.example/feed", "Seven", "https://seven.example/")),
            parseOpml(rex.exportOpml().encodeToByteArray()))
    }

    // Unsubscribing

    @Test
    fun unsubscribeHidesAtOnceUndoBringsItBackAndPurgeDeletesItsPosts() = runBlocking {
        atom("/a.xml", "Alpha", posts = 2)
        atom("/b.xml", "Beta", posts = 2)
        val rex = phoneOnlyRex()
        val a = rex.addBlog(rex.findFeeds("$base/a.xml").single())
        val b = rex.addBlog(rex.findFeeds("$base/b.xml").single())
        rex.repo.setLevel(a, Level.Front)
        assertEquals(setOf("Alpha", "Beta"), rex.repo.home(2).map { it.title }.toSet())

        rex.unsubscribe(a)
        assertEquals(listOf("Beta"), rex.repo.home(2).map { it.title })
        assertTrue("Alpha" !in parseOpml(rex.exportOpml().encodeToByteArray()).map { it.title })
        rex.undoUnsubscribe(a)
        assertEquals(setOf("Alpha", "Beta"), rex.repo.home(2).map { it.title }.toSet())
        assertEquals(Level.Front, rex.repo.level(a))

        clock += 1_000
        val at = rex.unsubscribe(a)
        // A sync while Undo is still offered keeps it hidden but doesn't delete it
        rex.sync()
        assertEquals(listOf("Beta"), rex.repo.home(2).map { it.title })
        assertEquals(2L, rex.db.rexQueries.localEntryCount(a).executeAsOne())
        rex.purgeUnsubscribed(before = at)
        assertNull(rex.repo.feed(a))
        assertEquals(Level.Shelf, rex.repo.level(a)) // no level kept
        assertTrue(rex.repo.blogPage(a, 50, 0).isEmpty())
        assertNull(rex.db.rexQueries.localFeedById(a).executeAsOneOrNull())
        assertEquals(0L, rex.db.rexQueries.localEntryCount(a).executeAsOne())
        assertEquals(2L, rex.db.rexQueries.localEntryCount(b).executeAsOne())
        assertNotNull(rex.repo.feed(b))

        // Subscribing again starts afresh
        val again = rex.addBlog(rex.findFeeds("$base/a.xml").single())
        assertEquals(2, rex.repo.blogPage(again, 50, 0).size)
    }

    @Test
    fun aSyncAfterTheUndoWindowDeletesTheBlog() = runBlocking {
        atom("/a.xml", "Alpha")
        val rex = phoneOnlyRex()
        val a = rex.addBlog(rex.findFeeds("$base/a.xml").single())
        rex.unsubscribe(a)
        clock += RexApp.UNDO_WINDOW_MS + 1
        rex.sync()
        assertNull(rex.db.rexQueries.localFeedById(a).executeAsOneOrNull())
        assertEquals(0L, rex.db.rexQueries.localEntryCount(a).executeAsOne())
    }
}
