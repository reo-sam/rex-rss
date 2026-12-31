package io.github.reosam.rex.data

import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.sync.IconSync
import io.github.reosam.rex.sync.SyncEngine
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Which blog gets an icon: only one whose picture no other site has. */
class BlogIconsTest {
    @Test
    fun addressesOfOneSite() {
        assertTrue(areOneSite(listOf("https://a.example/")))
        assertTrue(areOneSite(listOf("https://a.example/", "http://www.A.example", "https://a.example:443/podcast/", "https://a.example/blog/index.html")))
        assertTrue(areOneSite(listOf("https://host.example/~jo/", "https://host.example/~jo/notes")))
        // A platform's blogs: by subdomain, or side by side under one host
        assertFalse(areOneSite(listOf("https://a.platform.example/", "https://b.platform.example/")))
        assertFalse(areOneSite(listOf("https://platform.example/@a", "https://platform.example/@b")))
        assertFalse(areOneSite(listOf("https://platform.example/channel/a", "https://platform.example/channel/b", "https://platform.example/channel/a")))
        assertFalse(areOneSite(listOf("https://a.example/", "https://a.example.org/")))
        assertFalse(areOneSite(listOf("http://bridge:8081/", "http://bridge:8082/")))
        assertFalse(areOneSite(listOf("not an address", "nor this")))
    }

    private val db = testDatabase()
    private val now = 1_800_000_000_000L
    private val repo = RexRepository(db, now = { now })
    private val engine = SyncEngine(db) { now }
    private val icons = IconSync(db) { true }
    private val server = FakeFeedSource().apply { for (i in 1..3) icons["miniflux-$i"] = byteArrayOf(i.toByte()) }

    private fun blog(id: Long, site: String, icon: String?) {
        server.addFeed(id, siteUrl = site, feedUrl = "$site/feed-$id", icon = icon)
        server.addEntry(id * 10, id, published = now - id * 1000)
    }

    private fun sync() = runBlocking { engine.sync(server); icons.fromServer(server); icons.tidy() }

    /** The picture each blog shows, by its one byte. */
    private fun shown() = repo.home(2).associate { it.feedId to it.icon?.let { icon -> repo.iconData(icon)!!.single().toInt() } }

    @Test
    fun aPictureSeveralSitesHaveIsShownOnNoneOfThemAndOneSitesBlogsShareTheirs() {
        blog(1, "https://a.platform.example", "miniflux-1")
        blog(2, "https://b.platform.example", "miniflux-1")
        blog(3, "https://own.example", "miniflux-2")
        blog(4, "https://own.example/podcast", "miniflux-2")
        blog(5, "https://none.example", null)
        sync()
        assertEquals(mapOf(1L to null, 2L to null, 3L to 2, 4L to 2, 5L to null), shown())
    }

    @Test
    fun itIsWorkedOutAgainAsBlogsComeAndGo() {
        blog(1, "https://a.platform.example", "miniflux-1")
        sync()
        assertEquals(1, shown()[1], "the only blog with it: nothing says that it's the platform's")
        blog(2, "https://b.platform.example", "miniflux-1")
        sync()
        assertEquals(mapOf<Long, Int?>(1L to null, 2L to null), shown())
        // Unsubscribed from in Rex, with Undo still offered, and taken back
        db.rexQueries.setFeedRemoved(2, 2)
        assertEquals(1, shown()[1])
        db.rexQueries.setFeedRemoved(0, 2)
        assertEquals(null, shown()[1])
        // Gone from the server
        server.feeds.removeAll { it.id == 2L }
        sync()
        assertEquals(1, shown()[1])
    }

    @Test
    fun aBlogWithNoSiteAddressGoesByItsFeeds() {
        server.addFeed(1, siteUrl = "", feedUrl = "https://a.example/feed", icon = "miniflux-1")
        server.addFeed(2, siteUrl = "", feedUrl = "https://b.example/feed", icon = "miniflux-1")
        server.addFeed(3, siteUrl = "", feedUrl = "https://c.example/feed", icon = "miniflux-3")
        for (i in 1L..3L) server.addEntry(i, i, published = now - i)
        sync()
        assertEquals(mapOf(1L to null, 2L to null, 3L to 3), shown())
    }

    @Test
    fun theDigestShowsTheSameIconAsHome() {
        blog(1, "https://a.example", "miniflux-1")
        sync()
        val onHome = repo.home(2).single().icon
        repo.setLevel(1, Level.Digest)
        assertTrue(onHome != null)
        assertEquals(onHome, repo.digest().first().blogs.single().icon)
    }

    @Test
    fun emptyingRexTakesTheIconsToo() {
        blog(1, "https://a.example", "miniflux-1")
        sync()
        assertEquals(1L, db.rexQueries.iconCount().executeAsOne())
        repo.clearAll()
        assertEquals(0L, db.rexQueries.iconCount().executeAsOne())
    }
}
