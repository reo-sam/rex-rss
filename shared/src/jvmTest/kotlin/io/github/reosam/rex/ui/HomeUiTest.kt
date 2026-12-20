package io.github.reosam.rex.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class HomeUiTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L

    private fun app() = testApp(FakeFeedSource().apply {
        addFeed(1, "Quiet blog"); addFeed(2, "Busy blog"); addFeed(3, "Silent blog")
        addEntry(10, 1, published = now - 14 * 24 * hour)
        for (i in 0L until 6) addEntry(20 + i, 2, published = now - (3 + i) * hour, read = i == 0L)
    }, now = { now }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }

    @Test
    fun blogsByLastPostWithTwoPostsEachAndAges() = runComposeUiTest {
        val rex = app()
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("blog-2").fetchSemanticsNodes().isNotEmpty() }
        val order = rex.repo.home(2).map { it.title }
        assertEquals(listOf("Busy blog", "Quiet blog", "Silent blog"), order)
        // A blog with no posts sits in the collapsed Older section
        onNodeWithTag("blog-3").assertDoesNotExist()
        onNodeWithTag("olderSection").performClick()
        onNodeWithTag("older-3").assertTextContains("no posts")
        // A busy blog still takes one card with two posts
        onNodeWithTag("post-20").assertExists()
        onNodeWithTag("post-21").assertExists()
        onNodeWithTag("post-22").assertDoesNotExist()
        onNodeWithTag("post-20").assertTextContains("3h")
        onNodeWithTag("post-10").assertTextContains("2w")
        // The blog's name carries no age of its own; the age sits beside each post only
        onAllNodesWithText("3h").assertCountEquals(1)
        onAllNodesWithText("2w").assertCountEquals(1)
    }

    @Test
    fun readPostsStayOnHome() = runComposeUiTest {
        val rex = app()
        rex.repo.setRead(21, true)
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("post-20").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-20").assertExists()
    }

    @Test
    fun threePostsPerBlogFromSettings() = runComposeUiTest {
        val rex = app()
        rex.repo.postsPerBlog = 3
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("post-22").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun tappingTheBlogNameOpensItsPage() = runComposeUiTest {
        val rex = app()
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("blog-1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Quiet blog").performClick()
        onNodeWithTag("back").assertExists()
        onNodeWithTag("settings").assertDoesNotExist()
    }

    private fun words(n: Int) = "<p>" + List(n) { "word" }.joinToString(" ") + "</p>"

    @Test
    fun aLongPostShowsItsReadingTimeBeforeItsAge_AShortOneOnlyItsAge() = runComposeUiTest {
        val rex = testApp(FakeFeedSource().apply {
            addFeed(1, "Essays")
            addEntry(10, 1, published = now - 3 * hour, content = words(3_000))
            addEntry(11, 1, published = now - 4 * hour, content = words(2_000))
        }, now = { now }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("post-10").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-10").assertTextContains("13 min \u00B7 3h")
        onNodeWithTag("post-11").assertTextContains("4h")
        onAllNodesWithText("min", substring = true).assertCountEquals(1)
    }

    @Test
    fun fetchingTheFullArticleOfATruncatedPostShowsItsReadingTime() = runComposeUiTest {
        val server = FakeFeedSource().apply {
            addFeed(1, "Excerpts")
            addEntry(10, 1, published = now - 3 * hour, content = words(150))
            fullArticles[10] = words(4_000)
        }
        val rex = testApp(server, now = { now }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("post-10").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-10").assertTextContains("3h")
        onAllNodesWithText("min", substring = true).assertCountEquals(0)
        runBlocking { rex.loadFullArticle(10) }
        waitUntil { onAllNodesWithText("17 min", substring = true).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-10").assertTextContains("17 min \u00B7 3h")
    }
}
