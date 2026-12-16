package io.github.reosam.rex.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The full-article button, with a fake server. The test server's feeds point to the original sites,
 * so loading real pages there depends on those sites; SyncIntegrationTest only checks the endpoint.
 */
@OptIn(ExperimentalTestApi::class)
class FullArticleTest {
    private val now = 1_800_000_000_000L

    private fun setup(): Pair<RexApp, FakeFeedSource> {
        val server = FakeFeedSource().apply {
            addFeed(1, "Matt Levine"); addFeed(2, "Other")
            addEntry(5, 1, published = now - 1_000)
            addEntry(6, 1, published = now - 2_000)
            addEntry(7, 2, published = now - 3_000)
            fullArticles[5] = "<p>The whole column, every word of it</p>"
            fullArticles[7] = "<p>All of post 7</p>"
            // 6 fails, as a page that can't be reached would
        }
        val rex = testApp(server, now = { now })
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        return rex to server
    }

    private fun label(tag: String, test: androidx.compose.ui.test.ComposeUiTest): String =
        test.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)!!.single()

    @Test
    fun theIconSwitchesVersionsAndTheArticleIsKept() = runComposeUiTest {
        val (rex, server) = setup()
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("post-5").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-5").performClick()
        assertEquals("Load full article", label("fullArticle", this))
        onNodeWithTag("fullArticle").performClick()
        waitUntil { rex.repo.fullArticle(5) != null }
        waitForIdle()
        assertEquals("Show feed version", label("fullArticle", this))
        assertEquals("<p>The whole column, every word of it</p>", rex.repo.fullArticle(5)!!.content)
        // Back to the feed's version, then the full one again: no second fetch
        onNodeWithTag("fullArticle").performClick()
        waitForIdle()
        assertEquals("Load full article", label("fullArticle", this))
        assertFalse(rex.repo.fullArticle(5)!!.showing)
        onNodeWithTag("fullArticle").performClick()
        waitForIdle()
        assertTrue(rex.repo.fullArticle(5)!!.showing)
        // Reopening the post shows the full article again without fetching
        onNodeWithTag("back").performClick()
        waitUntil { onAllNodesWithTag("post-5").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-5").performClick()
        waitForIdle()
        assertEquals("Show feed version", label("fullArticle", this))
        assertEquals(listOf(5L), server.fullArticleCalls)
        // The server's copy of the post is untouched
        assertEquals("<p>Words in post 5</p>", server.entries.getValue(5).content)
        assertEquals("<p>Words in post 5</p>", rex.repo.post(5)!!.content)
    }

    @Test
    fun aFailureSaysSoAndKeepsTheFeedVersion() = runComposeUiTest {
        val (rex, _) = setup()
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("post-6").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-6").performClick()
        onNodeWithTag("fullArticle").performClick()
        waitUntil { onAllNodesWithTag("fullArticleError").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("fullArticleError").assertExists()
        assertEquals("Load full article", label("fullArticle", this))
        assertNull(rex.repo.fullArticle(6))
    }

    @Test
    fun alwaysLoadFullArticleFetchesOnOpen() = runComposeUiTest {
        val (rex, server) = setup()
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("blog-2").fetchSemanticsNodes().isNotEmpty() }
        waitUntil { onAllNodesWithTag("post-7").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-7").performClick()
        onNodeWithTag("readerBlogName").performClick()
        onNodeWithTag("alwaysFull").assertIsOff().performClick()
        onNodeWithTag("alwaysFull").assertIsOn()
        assertTrue(rex.repo.alwaysFull(2))
        assertFalse(rex.repo.alwaysFull(1))
        waitUntil { onAllNodesWithTag("blogPost-7").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("blogPost-7").performClick()
        waitUntil { rex.repo.fullArticle(7) != null }
        waitForIdle()
        assertEquals("Show feed version", label("fullArticle", this))
        assertEquals(listOf(7L), server.fullArticleCalls)
    }

    @Test
    fun eachVersionKeepsItsOwnPosition() {
        val (rex, _) = setup()
        rex.repo.savePosition(5, 0.4)
        rex.repo.savePosition(5, 0.7, full = true)
        assertEquals(0.4, rex.repo.position(5))
        assertEquals(0.7, rex.repo.position(5, full = true))
        assertNull(rex.repo.position(6, full = true))
    }
}
