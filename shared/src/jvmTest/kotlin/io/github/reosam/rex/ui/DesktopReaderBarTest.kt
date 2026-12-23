package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.NO_PAGES
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.source.FetchedPage
import io.github.reosam.rex.source.PageFetcher
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The desktop reader's bar and the end of its posts (M9 Part 3): the phone's, with Share copying the link. */
@OptIn(ExperimentalTestApi::class)
class DesktopReaderBarTest {
    private val now = 1_800_000_000_000L
    private val platform = RecordingPlatform(desktop = true)
    private val feedText = (1..80).joinToString("") { "<p>Feed line $it.</p>" }
    private val fullText = (1..90).joinToString("") { "<p>Full line $it, with more to it than the feed's.</p>" }

    private fun app(pages: PageFetcher = NO_PAGES, posts: Int = 3, full: Map<Long, String> = mapOf(1L to fullText)): RexApp =
        testApp(FakeFeedSource().apply {
            addFeed(1, "A blog")
            for (i in 1..posts) addEntry(i.toLong(), 1, published = now - i * 60_000L, title = if (i <= 4) "Open Thread $i" else "Essay number $i on something", content = feedText)
            fullArticles += full
        }, now = { now }, pages = pages).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }

    private fun ComposeUiTest.start(rex: RexApp, post: Long = 1) {
        val window = Modifier.requiredSize(800.dp, 700.dp).onPreviewKeyEvent(DesktopKeys::preview).onKeyEvent(DesktopKeys::handle)
        setContent { Box(window) { App(rex, platform) } }
        waitUntil { count("post-$post") > 0 }
        onNodeWithTag("post-$post").performClick()
        waitUntil { count("postBody") > 0 }
        waitForIdle()
    }

    private fun ComposeUiTest.count(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun ComposeUiTest.press(key: Key) { onNodeWithTag("reader").performKeyInput { pressKey(key) }; waitForIdle() }
    private fun ComposeUiTest.label(tag: String) =
        onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)!!.single()

    @Test
    fun fullArticleSwapsTheBlocksAndEachVersionKeepsItsPlace() = runComposeUiTest {
        val rex = app()
        start(rex)
        assertEquals("Load full article", label("fullArticle"))
        repeat(2) { press(Key.PageDown) }
        press(Key.DirectionUp) // the bar comes back on the way up
        press(Key.DirectionUp)
        onNodeWithTag("fullArticle").performClick()
        waitUntil { rex.repo.fullArticle(1) != null }
        waitUntil { onAllNodesWithText("Full line 1, with more to it than the feed's.").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("Show feed version", label("fullArticle"))
        assertEquals(0, onAllNodesWithText("Feed line 1.").fetchSemanticsNodes().size)
        val feedPlace = rex.repo.position(1)!!
        assertTrue(feedPlace > 0.1, "$feedPlace")
        // The keyboard is with the new text; its place is its own
        press(Key.MoveEnd)
        onNodeWithText("Full line 90, with more to it than the feed's.").assertIsDisplayed()
        press(Key.Escape)
        waitUntil { count("homeList") > 0 }
        assertEquals(1.0, rex.repo.position(1, full = true))
        assertEquals(feedPlace, rex.repo.position(1))
        // It opens again as the full article, where that was left
        onNodeWithTag("post-1").performClick()
        waitUntil { count("postBody") > 0 }
        waitForIdle()
        onNodeWithText("Full line 90, with more to it than the feed's.").assertIsDisplayed()
        // Back to the feed's version, without fetching
        onNodeWithTag("fullArticle").performClick()
        waitForIdle()
        onNodeWithText("Feed line 1.").assertIsDisplayed()
    }

    @Test
    fun aFullArticleThatCannotBeLoadedSaysSo() = runComposeUiTest {
        start(app(full = emptyMap()))
        onNodeWithTag("fullArticle").performClick()
        waitUntil { count("fullArticleError") > 0 }
        onNodeWithText("Feed line 1.").assertIsDisplayed()
    }

    @Test
    fun withoutMinifluxsCopyTheComputerTakesTheArticleFromThePage() = runComposeUiTest {
        val article = (1..40).joinToString("") { "<p>Page line $it, which is on the blog's own page and has enough words in it to be the article.</p>" }
        val rex = app(full = emptyMap(), pages = { url ->
            FetchedPage(url, "<html><head><title>T</title></head><body><nav><a href=\"/\">Home</a></nav><article><h1>T</h1>$article</article></body></html>")
        })
        start(rex)
        onNodeWithTag("fullArticle").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Page line 1,", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, onAllNodesWithText("Home").fetchSemanticsNodes().size)
    }

    @Test
    fun shareCopiesTheLinkAndSaysSo() = runComposeUiTest {
        start(app())
        assertEquals("Copy link", label("share"))
        onNodeWithTag("share").performClick()
        assertEquals(listOf("https://blog1.example/1"), platform.copied)
        onNodeWithText("Link copied").assertIsDisplayed()
        waitUntil(timeoutMillis = 10_000) { count("linkCopied") == 0 }
        platform.clipboardBusy = true
        onNodeWithTag("share").performClick()
        onNodeWithText("Couldn't copy the link").assertIsDisplayed()
        assertEquals(emptyList<String>(), platform.opened)
        assertEquals(emptyList<Pair<String, String>>(), platform.shared)
    }

    @Test
    fun nextPostStarAndMarkUnread() = runComposeUiTest {
        val rex = app()
        start(rex)
        onNodeWithTag("starToggle").performClick()
        onNodeWithTag("readToggle").performClick()
        assertEquals("Unstar", label("starToggle"))
        assertEquals("Mark read", label("readToggle"))
        // The button just clicked has the keyboard, and goes with the bar; in the app the window then passes the keys on
        onNodeWithTag("reader").requestFocus()
        press(Key.PageDown)
        press(Key.MoveEnd)
        onNodeWithTag("nextPost").performClick()
        waitForIdle()
        onNodeWithText("Open Thread 2").assertIsDisplayed()
        onNodeWithText("Feed line 1.").assertIsDisplayed()
        assertEquals(1.0, rex.repo.position(1))
        assertEquals(1L, rex.db.rexQueries.entryById(1).executeAsOne().starred)
        assertEquals(0L, rex.db.rexQueries.entryById(1).executeAsOne().read)
        // The next post has the keyboard
        press(Key.MoveEnd)
        onNodeWithText("Feed line 80.").assertIsDisplayed()
    }

    @Test
    fun theEndOfAPostHasNotForMeAndTheBlogsPage() = runComposeUiTest {
        val rex = app()
        start(rex)
        press(Key.MoveEnd)
        onNodeWithTag("notForMe").assertIsDisplayed().assertIsOff().performClick()
        onNodeWithTag("notForMe").assertIsOn()
        assertTrue(rex.repo.isDisliked(1))
        onNodeWithTag("notForMe").performClick()
        onNodeWithTag("notForMe").assertIsOff()
        onNodeWithText("More from A blog").performClick()
        waitUntil { count("alwaysFull") > 0 }
    }

    @Test
    fun aSuggestedRuleShowsAtTheEndAndIsAnswered() = runComposeUiTest {
        val rex = app(posts = 14)
        rex.repo.toggleDislike(2)
        rex.repo.toggleDislike(3)
        start(rex)
        press(Key.MoveEnd)
        onNodeWithTag("notForMe").performClick()
        waitForIdle()
        // It comes into view under the links, though it is the new end of the post
        onNodeWithTag("suggestionHide").assertIsDisplayed()
        val bar = onNodeWithTag("readerBar").fetchSemanticsNode().boundsInRoot
        assertTrue(onNodeWithTag("endSuggestion").fetchSemanticsNode().boundsInRoot.bottom <= bar.top, "clear of the bar")
        onNodeWithTag("suggestionHide").performClick()
        waitForIdle()
        onNodeWithText("The rule is in Settings, Filters.", substring = true).assertIsDisplayed()
        assertEquals(0, count("suggestionHide"))
        assertEquals(1, rex.repo.rules().size)
    }
}
