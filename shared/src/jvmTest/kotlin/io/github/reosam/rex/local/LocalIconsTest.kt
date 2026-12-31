package io.github.reosam.rex.local

import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.sync.IconSync
import io.github.reosam.rex.ui.MadeUpIcons
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Icons in phone-only mode, from adding a blog or importing many to Home. The web here is a map of made-up files. */
class LocalIconsTest {
    private val web = mutableMapOf<String, ByteArray>()
    private val asked = CopyOnWriteArrayList<String>()
    private val fetcher = FeedFetcher { url, _, _ ->
        asked += url
        FeedResponse.Fetched(url, null, null, null, web[url] ?: throw FeedFetchException("the site answered 404"))
    }
    private var clock = 1_800_000_000_000L
    private var mobile = false
    private val rex = RexApp(jvmDatabase(null), MemorySecretStore(), { clock }, onMobileData = { mobile }, feedFetcher = fetcher, iconFetcher = fetcher)
        .also { it.startOnThisPhone() }

    /** A blog at [host] whose page names /icon.png, there when [icon] is. [feedIcon]: what goes into the feed's head. */
    private fun blog(host: String, icon: ByteArray?, feedIcon: String = "") {
        web["https://$host/"] = """<html><head><link rel="alternate" type="application/atom+xml" href="/feed"><link rel="icon" href="/icon.png"></head></html>""".toByteArray()
        web["https://$host/feed"] = """<feed xmlns="http://www.w3.org/2005/Atom"><title>$host</title><link href="https://$host/"/>$feedIcon
            <entry><id>$host-1</id><title>A post</title><link href="https://$host/1"/><updated>2027-01-14T10:00:00Z</updated></entry></feed>""".toByteArray()
        if (icon != null) web["https://$host/icon.png"] = icon
    }

    private fun home() = rex.repo.home(2).associateBy { it.title }
    private fun picture(host: String) = home().getValue(host).icon?.let { rex.repo.iconData(it) }

    private fun add(address: String) = runBlocking {
        rex.addBlog((rex.lookUp(address) as RexApp.BlogLookup.Found).feeds.single())
    }

    @Test
    fun aBlogAddedByItsPageTakesTheIconThatPageNamesAndIsNotKeptWaitingForIt() = runBlocking<Unit> {
        blog("one.example", MadeUpIcons.square())
        add("https://one.example/")
        assertNull(picture("one.example"))
        assertTrue(asked.none { it.endsWith("icon.png") }, "adding is over before its icon is asked for")
        val pages = asked.count { it == "https://one.example/" }
        rex.fetchIcons()
        assertContentEquals(MadeUpIcons.square(), picture("one.example"))
        assertEquals(pages, asked.count { it == "https://one.example/" }, "the page was in hand")
        // and it stays, with nothing more asked
        asked.clear()
        rex.sync()
        assertEquals(listOf("https://one.example/feed"), asked.toList())
        assertNotNull(picture("one.example"))
    }

    @Test
    fun aBlogAddedByItsFeedTakesTheFeedsOwnIconOrElseItsSites() = runBlocking<Unit> {
        blog("one.example", MadeUpIcons.square(), feedIcon = "<icon>/own.png</icon>")
        web["https://one.example/own.png"] = MadeUpIcons.ring(MadeUpIcons.NAVY)
        blog("two.example", MadeUpIcons.square())
        add("https://one.example/feed")
        add("https://two.example/feed")
        rex.fetchIcons()
        assertContentEquals(MadeUpIcons.ring(MadeUpIcons.NAVY), picture("one.example"))
        assertContentEquals(MadeUpIcons.square(), picture("two.example"))
    }

    @Test
    fun importedBlogsGetTheirsAfterTheFirstRefreshAndSitesWithOnePictureShowNone() = runBlocking<Unit> {
        blog("one.example", MadeUpIcons.square())
        // The platform's own picture, from an address of each blog's own
        blog("a.platform.example", MadeUpIcons.ring(MadeUpIcons.ORANGE))
        blog("b.platform.example", MadeUpIcons.ring(MadeUpIcons.ORANGE))
        blog("none.example", null)
        rex.importOpml(writeOpml(listOf("one.example", "a.platform.example", "b.platform.example", "none.example").map { OpmlBlog("https://$it/feed", it, "") }))
        rex.sync()
        assertEquals(mapOf("one.example" to true, "a.platform.example" to false, "b.platform.example" to false, "none.example" to false),
            home().mapValues { it.value.icon != null })
        // One of the two gone, the other's says something again
        val b = home().getValue("b.platform.example").feedId
        rex.unsubscribe(b)
        assertNotNull(picture("a.platform.example"))
        rex.undoUnsubscribe(b)
        assertNull(picture("a.platform.example"))
    }

    @Test
    fun aSiteWithoutOneIsAskedAgainOnlyAfterAMonthAndOneInTroubleAfterADay() = runBlocking<Unit> {
        blog("none.example", null)
        blog("ill.example", MadeUpIcons.square())
        val page = web.remove("https://ill.example/")!!
        val icon = web.remove("https://ill.example/icon.png")!!
        rex.importOpml(writeOpml(listOf("none.example", "ill.example").map { OpmlBlog("https://$it/feed", it, "") }))
        rex.sync()
        fun icons() = asked.filter { !it.endsWith("/feed") }.also { asked.clear() }
        assertEquals(setOf("https://none.example/", "https://none.example/icon.png", "https://none.example/favicon.ico",
            "https://ill.example/", "https://ill.example/favicon.ico"), icons().toSet())
        clock += 60 * 60 * 1000
        rex.sync()
        assertEquals(emptyList(), icons())
        web["https://ill.example/"] = page
        web["https://ill.example/icon.png"] = icon
        clock += IconSync.AGAIN_AFTER_TROUBLE_MS
        rex.sync()
        assertEquals(listOf("https://ill.example/", "https://ill.example/icon.png"), icons())
        assertNotNull(picture("ill.example"))
        web["https://none.example/icon.png"] = MadeUpIcons.STAR_SVG.toByteArray()
        clock += IconSync.AGAIN_AFTER_NONE_MS
        rex.sync()
        assertNotNull(picture("none.example"))
    }

    @Test
    fun onMobileDataWithFetchingOffNoIconIsAskedFor() = runBlocking<Unit> {
        blog("one.example", MadeUpIcons.square())
        add("https://one.example/")
        rex.repo.fetchOnMobileData = false
        mobile = true
        rex.fetchIcons()
        assertTrue(asked.none { it.endsWith("icon.png") })
        mobile = false
        rex.sync()
        assertNotNull(picture("one.example"))
    }

    @Test
    fun startingOverLeavesNoIcons() = runBlocking<Unit> {
        blog("one.example", MadeUpIcons.square())
        add("https://one.example/")
        rex.fetchIcons()
        assertEquals(1L, rex.db.rexQueries.iconCount().executeAsOne())
        rex.signOut()
        assertEquals(0L, rex.db.rexQueries.iconCount().executeAsOne())
    }

    @Test
    fun feedsOfEachKindNameTheirIcon() {
        fun icon(feed: String) = parseFeed(feed.toByteArray(), "https://one.example/feed").icon
        assertEquals("https://one.example/i.png", icon("""<feed xmlns="http://www.w3.org/2005/Atom"><title>A</title><icon> /i.png </icon><logo>/wide.png</logo></feed>"""))
        assertEquals("https://one.example/i.png", icon("""<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel><title>A</title>
            <itunes:image href="https://one.example/poster.jpg"/><image><url>https://one.example/i.png</url><title>A</title></image></channel></rss>"""))
        assertEquals("https://one.example/i.png", icon("""<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" xmlns="http://purl.org/rss/1.0/">
            <channel rdf:about="https://one.example/"><title>A</title></channel><image rdf:about="x"><url>https://one.example/i.png</url></image></rdf:RDF>"""))
        assertEquals("https://one.example/f.png", icon("""{"version":"https://jsonfeed.org/version/1.1","title":"A","favicon":"/f.png","icon":"/large.png","items":[]}"""))
        assertEquals("", icon("""<feed xmlns="http://www.w3.org/2005/Atom"><title>A</title><icon>javascript:x</icon></feed>"""))
    }
}
