package io.github.reosam.rex.article

import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.source.FetchedPage
import io.github.reosam.rex.source.PageException
import io.github.reosam.rex.source.PageFetcher
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Full article when Miniflux can't load the page: the phone fetches it and extracts the article. Saved
 * pages only (shared/src/jvmTest/resources/pages), never live sites.
 */
class FullArticleFallbackTest {
    private val now = 1_800_000_000_000L
    private val line = CONTINUES_ON_SITE

    private fun saved(name: String): String =
        javaClass.getResource("/pages/$name")!!.readText()

    /** A phone that loads only [pages], by address, and records what it was asked for. */
    private class SavedPages(private val pages: Map<String, String>) : PageFetcher {
        val asked = mutableListOf<String>()
        override suspend fun fetch(url: String): FetchedPage {
            asked += url
            return FetchedPage(url, pages[url] ?: throw PageException("not saved"))
        }
    }

    /** Post 5 of feed 1 at https://blog1.example/5; Miniflux's fetch gives [server] or fails when null. */
    private fun app(page: String?, server: String? = null): Pair<RexApp, SavedPages> {
        val fake = FakeFeedSource().apply {
            addFeed(1, "Columnist")
            addEntry(5, 1, published = now - 1_000)
            if (server != null) fullArticles[5] = server
        }
        val pages = SavedPages(if (page == null) emptyMap() else mapOf("https://blog1.example/5" to saved(page)))
        val rex = testApp(fake, now = { now }, pages = pages)
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        return rex to pages
    }

    private fun RexApp.full(): String = runBlocking { loadFullArticle(5) }

    @Test
    fun aPaywalledPageShowsItsPhotoAndOpeningThenTheLine() {
        val (rex, pages) = app("paywalled.html")
        val html = rex.full()
        assertEquals(listOf("https://blog1.example/5"), pages.asked)
        assertTrue(markedNotFree(saved("paywalled.html")))
        assertTrue("OPENING-PARAGRAPH" in html)
        // The lead photo, from the page's metadata since the article markup has none
        assertTrue("https://images.ledger.example/lead/quiet-tuesday.jpg" in html, html)
        assertTrue(html.trimEnd().endsWith(continuesOnSiteHtml("https://blog1.example/5")), html)
        assertTrue(""">$line</a>""" in html)
        for (junk in listOf("NAVIGATION-TEXT", "FOOTER-TEXT", "<script", "trackEverything")) assertFalse(junk in html, junk)
        assertEquals(html, rex.repo.fullArticle(5)!!.content)
    }

    @Test
    fun aShortSummaryPageEndsWithTheLine() {
        val (rex, _) = app("summary.html")
        val html = rex.full()
        assertFalse(markedNotFree(saved("summary.html")))
        assertTrue("SUMMARY-TEXT" in html)
        assertTrue(html.trimEnd().endsWith(continuesOnSiteHtml("https://blog1.example/5")), html)
        // Not marked paywalled, so its logo isn't added as a lead photo
        assertFalse("logo.png" in html)
    }

    @Test
    fun aFullPageHasNoLine() {
        val (rex, _) = app("full.html")
        val html = rex.full()
        assertFalse(markedNotFree(saved("full.html")))
        assertTrue("FIRST-PARAGRAPH" in html)
        assertTrue("LAST-PARAGRAPH" in html)
        assertFalse(line in html)
        // Its own photo, made absolute; no frames, scripts, handlers or comments
        assertTrue("""src="https://blog1.example/images/tram-stop.jpg"""" in html, html)
        for (junk in listOf("<iframe", "onclick", "COMMENTS-TEXT", "NAVIGATION-TEXT", "FOOTER-TEXT")) {
            assertFalse(junk in html, junk)
        }
        // Footnote anchors survive
        assertTrue("""id="fn1"""" in html)
    }

    @Test
    fun minifluxGettingAsMuchAsTheFeedSkipsThePhone() {
        val (rex, pages) = app("full.html", server = "<p>The column as Miniflux found it, all of it</p>")
        assertEquals("<p>The column as Miniflux found it, all of it</p>", rex.full())
        assertEquals(emptyList(), pages.asked)
    }

    @Test
    fun minifluxGettingLessThanTheFeedFallsBackToThePhone() {
        // The feed sends "Words in post 5"; Miniflux finds only two words
        val (rex, pages) = app("full.html", server = "<p>Subscribe now</p>")
        val html = rex.full()
        assertEquals(1, pages.asked.size)
        assertTrue("LAST-PARAGRAPH" in html)
        assertFalse("Subscribe now" in html)
    }

    @Test
    fun whenNeitherLoadsTheFeedVersionStays() {
        val (rex, pages) = app(null)
        assertFailsWith<Exception> { rex.full() }
        assertEquals(1, pages.asked.size)
        assertNull(rex.repo.fullArticle(5))
    }

    @Test
    fun whenOnlyMinifluxsShortTextLoadsItIsShownWithTheFeedIfLonger() {
        // Miniflux finds less than the feed and the page won't load: the feed's own text is the most there is
        val (rex, _) = app(null, server = "<p>Two words</p>")
        val html = rex.full()
        assertTrue(html.startsWith("<p>Words in post 5</p>"), html)
        assertTrue(html.trimEnd().endsWith(continuesOnSiteHtml("https://blog1.example/5")))
    }

    @Test
    fun structuredDataMarkings() {
        fun page(ld: String) = """<html><head><script type="application/ld+json">$ld</script></head><body></body></html>"""
        assertTrue(markedNotFree(page("""{"@type":"NewsArticle","isAccessibleForFree":false}""")))
        assertTrue(markedNotFree(page("""{"@type":"NewsArticle","isAccessibleForFree":"False"}""")))
        assertTrue(markedNotFree(page("""[{"@type":"WebSite"},{"@type":"Article","hasPart":[{"isAccessibleForFree":"false"}]}]""")))
        assertFalse(markedNotFree(page("""{"@type":"NewsArticle","isAccessibleForFree":true}""")))
        assertFalse(markedNotFree(page("""{"@type":"NewsArticle"}""")))
        // Broken JSON still counts when the words are there
        assertTrue(markedNotFree(page("""{"@type":"NewsArticle", "isAccessibleForFree": false,, }""")))
        // Microdata
        assertTrue(markedNotFree("""<div itemscope><meta itemprop="isAccessibleForFree" content="false"></div>"""))
        assertFalse(markedNotFree("<p>isAccessibleForFree: false in a post about paywalls</p>"))
    }

    @Test
    fun theLineLinksThePostWithoutItsFragment() {
        assertEquals(
            """<p class="rex-continues"><a href="https://a.example/p?x=1&amp;y=2">$line</a></p>""",
            continuesOnSiteHtml("https://a.example/p?x=1&y=2#top"),
        )
    }
}
