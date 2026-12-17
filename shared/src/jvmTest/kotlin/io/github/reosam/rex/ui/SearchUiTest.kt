package io.github.reosam.rex.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.data.RuleKind
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class SearchUiTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L

    private val server = FakeFeedSource().apply {
        addFeed(1, "Alice's blog"); addFeed(2, "Bob's blog")
        addEntry(10, 1, published = now - 5 * hour, title = "Bridges of Norway", content = "<p>Ferries mostly.</p>")
        addEntry(11, 1, published = now - 3 * hour, title = "Notes", content = "<p>On the bridge at the harbour we waited.</p>")
        addEntry(12, 2, published = now - 1 * hour, title = "Open Thread 4", content = "<p>Talk about a bridge.</p>")
        addEntry(13, 2, published = now - 40 * hour, title = "An old bridge essay", content = "<p>Stone.</p>")
    }

    private fun app() = testApp(server, now = { now }).also {
        runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() }
        // The device dropped post 13; Miniflux still has it
        it.db.rexQueries.deleteEntries(listOf(13L))
        it.db.rexQueries.unindexEntry(13)
    }

    private fun ComposeUiTest.waitFor(tag: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun blogsMatchAsYouTypeAndOpenTheirPage() = runComposeUiTest {
        val rex = app()
        rex.repo.addRule(null, RuleKind.TitleContains, "open thread")
        setContent { App(rex, RecordingPlatform()) }
        waitFor("searchButton")
        onNodeWithTag("searchButton").performClick()
        waitFor("searchField")

        onNodeWithTag("searchField").performTextInput("bo")
        waitFor("searchBlog-2")
        onAllNodes(hasTestTag("searchBlog-1")).fetchSemanticsNodes().let { assertEquals(0, it.size, "Alice's blog doesn't match") }

        // Tapping a blog opens its page
        onNodeWithTag("searchBlog-2").performClick()
        waitFor("blogFilters")
        onNodeWithTag("blogPost-12").assertDoesNotExist()
    }

    @Test
    fun postsComeTitleMatchesFirstWithHiddenOnesAndTheServerAddsWhatTheDeviceDropped() = runComposeUiTest {
        val rex = app()
        rex.repo.addRule(null, RuleKind.TitleContains, "open thread")
        setContent { App(rex, RecordingPlatform()) }
        waitFor("searchButton")
        onNodeWithTag("searchButton").performClick()
        waitFor("searchField")
        onNodeWithTag("searchField").performTextInput("bridge")

        waitFor("searchPost-10")
        waitFor("searchPost-11")
        waitFor("searchPost-12")
        onNodeWithText("On the bridge at the harbour we waited.", substring = true).assertExists()
        // The hidden post comes with the rule that hides it
        onNodeWithTag("ruleChip-12").assertExists()
        // The server's own search adds the post the device no longer keeps
        waitFor("serverPost-13")
        onAllNodes(hasTestTag("serverPost-10")).fetchSemanticsNodes().let { assertEquals(0, it.size, "already here") }
        assertEquals(listOf("bridge"), server.searches.distinct())

        onNodeWithTag("serverPost-13").performClick()
        waitFor("readerBlogName")
        assertEquals("An old bridge essay", rex.repo.post(13)?.title, "opening it stored it")
        onNodeWithTag("back").performClick()
        // Back on search with the query kept; the post is now a stored result
        waitFor("searchPost-13")
    }

    @Test
    fun anUnreachableServerSaysSoAndLocalResultsStay() = runComposeUiTest {
        val rex = app()
        setContent { App(rex, RecordingPlatform()) }
        waitFor("searchButton")
        server.offline = true
        onNodeWithTag("searchButton").performClick()
        waitFor("searchField")
        onNodeWithTag("searchField").performTextInput("bridge")
        waitFor("searchPost-10")
        waitFor("serverFailed")
        onNodeWithText("Couldn't reach your server.").assertExists()
    }

    @Test
    fun everythingIsReachedFromHomesMenu() = runComposeUiTest {
        val rex = app()
        rex.repo.addRule(null, RuleKind.TitleContains, "open thread")
        setContent { App(rex, RecordingPlatform()) }
        waitFor("homeMenu")
        onNodeWithTag("homeMenu").performClick()
        waitFor("everythingButton")
        onNodeWithTag("everythingButton").performClick()
        waitFor("everything")
        waitFor("everythingPost-12")
        onNodeWithTag("everythingPost-11").assertExists()
        onNodeWithTag("everythingPost-10").assertExists()
        onNodeWithTag("ruleChip-12").assertExists()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Everything")).fetchSemanticsNodes().isNotEmpty() }
    }
}
