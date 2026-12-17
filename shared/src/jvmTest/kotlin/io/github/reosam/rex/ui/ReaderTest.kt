package io.github.reosam.rex.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.data.ReaderPost
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ReaderTest {
    private val post = ReaderPost(1, 2, "Blog", "A <b>bold</b> & title", "https://blog.example/p", "Ann", 0,
        false, false, "<table><tr><td>a</td></tr></table><script>alert(1)</script>")

    @Test
    fun pageEscapesTheTitleAndKeepsWideTablesInTheirOwnBox() {
        val html = readerHtml(post, LightReaderColors, bylineFor(post))
        assertTrue(html.contains("A &lt;b&gt;bold&lt;/b&gt; &amp; title"))
        assertTrue(html.contains(".rex-scroll { overflow-x: auto;"))
        assertFalse(html.contains("table { display: block"), "the table keeps its own layout")
        assertTrue(html.contains("max-width: 100% !important"))
        assertTrue(html.contains("""name="viewport" content="width=device-width"""))
        assertTrue(readerHtml(post, DarkReaderColors, "").contains("#151514"))
        assertEquals("Blog · Ann", bylineFor(post))
        // Tapping the title opens the original in the browser
        assertTrue(html.contains("""<a class="rex-title-link" href="https://blog.example/p">A &lt;b&gt;"""))
        // Room below the post so the floating bar never covers its last lines
        assertTrue(html.contains("padding: 20px 18px ${READER_BOTTOM_PADDING_PX}px"))
        assertFalse(readerHtml(post.copy(url = "javascript:alert(1)"), LightReaderColors, "").contains("rex-title-link"))
    }

    @Test
    fun aTwelveColumnTableKeepsItsColumnsAndBodySizeText() {
        val row = (1..12).joinToString("") { "<td>Cell number $it</td>" }
        val head = (1..12).joinToString("") { "<th>Column $it</th>" }
        val body = io.github.reosam.rex.article.rewritePost("<table><thead><tr>$head</tr></thead><tbody><tr>$row</tr><tr>$row</tr></tbody></table>", post.url).body
        val doc = org.jsoup.Jsoup.parseBodyFragment(body)
        val table = doc.selectFirst("div.rex-scroll > table")!!
        assertEquals(listOf(12, 12, 12), table.select("tr").map { it.select("th, td").size })
        assertTrue(table.attr("style").isEmpty())
        // No rule for tables or their cells sets a text size, so they stay at the body's
        val css = readerCss(LightReaderColors, TextOptions(size = 4))
        val tableRules = Regex("""(?m)^\s*([^{}]*\b(table|th|td|tr|thead|tbody|\.rex-scroll)\b[^{}]*)\{([^}]*)}""").findAll(css).toList()
        assertTrue(tableRules.isNotEmpty())
        for (r in tableRules) assertFalse(r.groupValues[3].contains("font-size") || r.groupValues[3].contains("font:"), r.value)
        // Cells wrap but don't collapse into one-word lines, and headers stand out by weight and a rule
        assertTrue(css.contains("min-width: 6em"))
        assertTrue(css.contains("th { font-weight: 650; }"))
        assertTrue(css.contains("border-bottom: 2px solid"))
    }

    @Test
    fun theRenderTimeIsTakenOnceFromWhenTheReaderStarted() {
        val clock = kotlin.time.TestTimeSource()
        val state = PostBodyState(post, null, {}, {}, startedAt = clock.markNow())
        assertEquals(null, state.renderMs)
        clock += kotlin.time.Duration.parse("420ms")
        state.shown()
        clock += kotlin.time.Duration.parse("1s")
        state.shown() // later redraws don't count
        assertEquals(420L, state.renderMs)
    }

    @Test
    fun footnoteReferencesOpenTheSheetAndOtherLinksGoWhereTheyPoint() {
        val opened = mutableListOf<String>()
        val notes = mutableListOf<String>()
        val jumps = mutableListOf<String>()
        val state = PostBodyState(post, null, {}, { opened += it }, openNote = { notes += it })
        routeReaderLink("rex-note:fn%3A1", state) { jumps += it }
        routeReaderLink("rex-jump:part-2", state) { jumps += it }
        routeReaderLink("https://elsewhere.example/", state) { jumps += it }
        assertEquals(listOf("fn:1"), notes)
        assertEquals(listOf("part-2"), jumps)
        assertEquals(listOf("https://elsewhere.example/"), opened)
    }

    @Test
    fun imagesOpenTheViewerWhichShowsOnlyTheImage() {
        val images = mutableListOf<String>()
        val opened = mutableListOf<String>()
        val state = PostBodyState(post, null, {}, { opened += it }, openImage = { images += it })
        routeReaderLink("rex-image:" + io.github.reosam.rex.article.encodeRexPart("https://cdn.example/a b.png?w=2"), state) {}
        assertEquals(listOf("https://cdn.example/a b.png?w=2"), images)
        assertTrue(opened.isEmpty())
        val html = imageViewerHtml("https://cdn.example/x.png?a=1&b=\"2\"")
        assertTrue(html.contains("""<img src="https://cdn.example/x.png?a=1&amp;b=&quot;2&quot;""""))
        assertTrue(html.contains("""<a href="rex-close:">"""))
        assertTrue(html.contains("background:#000"))
        assertFalse(html.contains("<script"))
        // The image fills the screen and is fitted inside it, so an SVG with only a viewBox gets a size
        // (a centring flex box collapses it to nothing), on the reader's background so dark charts show
        assertTrue(html.contains("img{display:block;width:100%;height:100%;object-fit:contain}"))
        assertFalse(html.contains("display:flex"))
        assertTrue(imageViewerHtml("https://cdn.example/chart.svg", "#F4ECD8").contains("background:#F4ECD8"))
        assertFalse(imageViewerHtml("https://cdn.example/chart.svg", "red;}</style><script>").contains("<script"))
    }

    @Test
    fun theNoteSheetUsesTheReadersStylesheetAndShowsTheNumber() {
        val html = noteHtml(io.github.reosam.rex.article.PostNote("3", "<p>The note.</p>"), DarkReaderColors,
            TextOptions(size = 4))
        assertTrue(html.contains("Note 3"))
        assertTrue(html.contains("<p>The note.</p>"))
        assertTrue(html.contains(readerCss(DarkReaderColors, TextOptions(size = 4))))
    }

    @Test
    fun positionIsAFractionOfTheScrollableHeight() {
        assertEquals(0.5, ReadingPosition.fraction(4500, 10_000, 1000))
        assertEquals(4500, ReadingPosition.scrollYFor(0.5, 10_000, 1000))
        // When images load and the page grows, the same fraction lands at the same paragraph
        assertEquals(9500, ReadingPosition.scrollYFor(0.5, 20_000, 1000))
        assertEquals(0.0, ReadingPosition.fraction(10, 500, 1000))
        assertEquals(1.0, ReadingPosition.fraction(99_999, 10_000, 1000))
    }

    @Test
    fun positionIsSavedEveryTwoSecondsWhileScrollingAndOnLeaving() {
        var clock = 0L
        val saved = mutableListOf<Double>()
        val saver = PositionSaver({ saved += it }) { clock }
        saver.onScroll(0.1)                 // first scroll saves
        clock = 500; saver.onScroll(0.2)    // too soon
        clock = 1_900; saver.onScroll(0.3)  // too soon
        clock = 2_000; saver.onScroll(0.4)  // 2 s after the last save
        clock = 2_100; saver.onScroll(0.45)
        saver.flush()                       // leaving the post
        assertEquals(listOf(0.1, 0.4, 0.45), saved)
    }

    @Test
    fun openingAPostMarksItReadThroughTheOutbox() = runComposeUiTest {
        val server = FakeFeedSource().apply { addFeed(1, "Blog"); addEntry(5, 1, published = 1_800_000_000_000L - 3_600_000L) }
        val rex = testApp(server)
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        val platform = RecordingPlatform()
        setContent { App(rex, platform) }
        waitUntil { runCatching { onNodeWithTag("post-5").assertExists() }.isSuccess }
        onNodeWithTag("post-5").performClick()
        waitForIdle()
        assertEquals(1L, rex.db.rexQueries.entryById(5).executeAsOne().read)
        assertEquals(1, rex.repo.pendingOutboxCount())
        assertTrue(platform.pushes >= 1)
        onNodeWithTag("openInBrowser").performClick()
        assertEquals(listOf("https://blog1.example/5"), platform.opened)
        onNodeWithTag("readToggle").performClick()
        assertEquals(0L, rex.db.rexQueries.entryById(5).executeAsOne().read)
        runBlocking { rex.sync() }
        assertFalse(server.entries.getValue(5).read)
        assertEquals(0, rex.repo.pendingOutboxCount())
    }
}
