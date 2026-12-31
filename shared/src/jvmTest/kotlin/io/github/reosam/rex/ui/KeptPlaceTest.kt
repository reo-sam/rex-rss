package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.DAY_MS
import io.github.reosam.rex.data.Level
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** Back returns every list to where it was left; a screen opened afresh starts at its top. */
@OptIn(ExperimentalTestApi::class)
class KeptPlaceTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L

    /**
     * Blogs 1 to 30 on Home, newest first, and 31 to 40 in Older. Blog 20 has 120 posts (2001 the newest); blogs 1 to
     * 12 have a post of this week for the Digest, should they be moved there.
     */
    private fun app(): RexApp = testApp(FakeFeedSource().apply {
        for (b in 1L..30L) {
            addFeed(b, "Blog $b")
            for (p in 1L..(if (b == 20L) 120L else 2L)) addEntry(b * 100 + p, b, published = now - b * hour - p * 60_000)
        }
        for (b in 31L..40L) { addFeed(b, "Blog $b"); addEntry(b * 100 + 1, b, published = now - 60 * DAY_MS - b * hour) }
    }, now = { now }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }

    @Composable
    private fun Phone(content: @Composable () -> Unit) = Box(Modifier.requiredSize(360.dp, 720.dp)) { content() }

    private fun ComposeUiTest.waitFor(tag: String) =
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.topOf(tag: String): Float = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top

    /** By its name on Home, which is part of a row that is tapped as one. */
    private fun ComposeUiTest.openBlog20() = onNodeWithTag("blogName-20", useUnmergedTree = true).performClick()

    private fun ComposeUiTest.isThere(tag: String) = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** Home scrolled to blog 20's card, a little past it, so the place isn't a row's edge; returns the card's top. */
    private fun ComposeUiTest.homeAtBlog20(): Float {
        waitFor("blog-1")
        onNodeWithTag("homeList").performScrollToIndex(17)
        onNodeWithTag("homeList").performTouchInput { swipeUp(startY = centerY, endY = centerY - 57f, durationMillis = 400) }
        waitForIdle()
        assertTrue(isThere("blog-20"), "blog 20 should be in view")
        assertTrue(!isThere("blog-1"), "Home's top should not")
        return topOf("blog-20")
    }

    /** Scrolls [list], which loads a page of posts at a time, until [tag] is in it; returns where that is. */
    private fun ComposeUiTest.scrollFarTo(list: String, tag: String): Float {
        waitUntil(timeoutMillis = 10_000) { runCatching { onNodeWithTag(list).performScrollToNode(hasTestTag(tag)) }.isSuccess }
        waitForIdle()
        return topOf(tag)
    }

    private fun assertSamePlace(before: Float, after: Float, what: String) =
        assertTrue(abs(before - after) < 1f, "$what: was at $before, now at $after")

    @Test
    fun homeIsWhereItWasAfterABlogsPageAndAfterAPost() = runComposeUiTest {
        val rex = app()
        setContent { Phone { App(rex, RecordingPlatform()) } }
        val before = homeAtBlog20()

        openBlog20()
        waitFor("blogList")
        onNodeWithTag("back").performClick()
        waitFor("blog-20")
        assertSamePlace(before, topOf("blog-20"), "after the blog's page")

        onNodeWithTag("post-2001").performClick()
        waitFor("readerBlogName")
        onNodeWithTag("back").performClick()
        waitFor("blog-20")
        assertSamePlace(before, topOf("blog-20"), "after a post")

        // Through both: the post's blog, one of its posts, and back all the way
        onNodeWithTag("post-2001").performClick()
        waitFor("readerBlogName")
        onNodeWithTag("readerBlogName").performClick()
        waitFor("blogPost-2002")
        onNodeWithTag("blogPost-2002").performClick()
        waitFor("readerBlogName")
        repeat(3) { onNodeWithTag("back").performClick(); waitForIdle() }
        waitFor("blog-20")
        assertSamePlace(before, topOf("blog-20"), "after a post, its blog and another post")
    }

    @Test
    fun olderStaysOpenAndHomeStaysThere() = runComposeUiTest {
        val rex = app()
        setContent { Phone { App(rex, RecordingPlatform()) } }
        waitFor("blog-1")
        onNodeWithTag("homeList").performScrollToNode(hasTestTag("olderSection"))
        onNodeWithTag("olderSection").performClick()
        onNodeWithTag("homeList").performScrollToNode(hasTestTag("older-38"))
        val before = topOf("older-38")
        onNodeWithTag("older-38").performClick()
        waitFor("blogList")
        onNodeWithTag("back").performClick()
        waitFor("older-38")
        assertSamePlace(before, topOf("older-38"), "a blog in Older")
    }

    @Test
    fun aBlogsPageIsWhereItWasPastItsFirstPageOfPostsButOpensAtItsTop() = runComposeUiTest {
        val rex = app()
        setContent { Phone { App(rex, RecordingPlatform()) } }
        homeAtBlog20()
        openBlog20()
        waitFor("blogPost-2001")
        // Post 90 is on the second page of 50
        val before = scrollFarTo("blogList", "blogPost-2090")
        onNodeWithTag("blogPost-2090").performClick()
        waitFor("readerBlogName")

        // The same blog opened over the post is another screen, with a place of its own
        onNodeWithTag("readerBlogName").performClick()
        waitFor("blogPost-2001")
        assertTrue(!isThere("blogPost-2090"), "the second page of the same blog opens at its top")
        onNodeWithTag("back").performClick()
        waitFor("readerBlogName")
        onNodeWithTag("back").performClick()
        waitFor("blogPost-2090")
        assertSamePlace(before, topOf("blogPost-2090"), "the blog's page after a post")

        // Closed and opened again, it starts at its top
        onNodeWithTag("back").performClick()
        waitFor("blog-20")
        openBlog20()
        waitFor("blogPost-2001")
        assertTrue(!isThere("blogPost-2090"), "a blog's page opened anew starts at its top")
    }

    @Test
    fun homeAndTheDigestEachKeepTheirPlace() = runComposeUiTest {
        val rex = app()
        for (b in 1L..12L) rex.repo.setLevel(b, Level.Digest)
        setContent { Phone { App(rex, RecordingPlatform()) } }
        waitFor("blog-13")
        onNodeWithTag("homeList").performScrollToNode(hasTestTag("blog-25"))
        waitForIdle()
        val home = topOf("blog-25")

        onNodeWithTag("tabDigest").performClick()
        val week = rex.repo.currentWeekStart()
        val card = "digestBlog-$week-11"
        waitFor("digestThisWeek")
        onNodeWithTag("digestList").performScrollToNode(hasTestTag(card))
        waitForIdle()
        val digest = topOf(card)
        onNodeWithTag("digestPost-1101").performClick()
        waitFor("readerBlogName")
        onNodeWithTag("back").performClick()
        waitFor(card)
        assertSamePlace(digest, topOf(card), "the Digest after a post")

        onNodeWithTag("tabHome").performClick()
        waitFor("blog-25")
        assertSamePlace(home, topOf("blog-25"), "Home after the Digest")
        onNodeWithTag("tabDigest").performClick()
        waitFor(card)
        assertSamePlace(digest, topOf(card), "the Digest after Home")
    }

    @Test
    fun levelsEverythingAndSearchAreWhereTheyWere() = runComposeUiTest {
        val rex = app()
        setContent { Phone { App(rex, RecordingPlatform()) } }
        waitFor("blog-1")

        onNodeWithTag("levels").performClick()
        waitFor("levelsList")
        // The bands aren't a lazy list, so a row out of sight is there too, with nothing of it showing
        fun inView() = (1L..40L).filter { b ->
            onNodeWithTag("levelName-$b").fetchSemanticsNode().boundsInRoot.let { it.height > 30f && it.top > 200f }
        }
        val first = inView()
        onNodeWithTag("levelsList").performTouchInput { swipeUp() }
        waitForIdle()
        val moved = inView().first { it !in first }
        val level = topOf("levelName-$moved")
        onNodeWithTag("levelName-$moved").performClick()
        waitFor("blogList")
        onNodeWithTag("back").performClick()
        waitFor("levelsList")
        assertSamePlace(level, topOf("levelName-$moved"), "Levels")
        onNodeWithTag("back").performClick()

        // Both are read a page of 50 at a time; these posts are past the first
        onNodeWithTag("homeMenu").performClick()
        onNodeWithTag("everythingButton").performClick()
        waitFor("everything")
        val everything = scrollFarTo("everything", "everythingPost-2060")
        onNodeWithTag("everythingPost-2060").performClick()
        waitFor("readerBlogName")
        onNodeWithTag("back").performClick()
        waitFor("everythingPost-2060")
        assertSamePlace(everything, topOf("everythingPost-2060"), "Everything")
        onNodeWithTag("back").performClick()

        onNodeWithTag("searchButton").performClick()
        waitFor("searchField")
        onNodeWithTag("searchField").performTextInput("post")
        val found = rex.repo.searchPosts("post", 100).last().id
        waitFor("searchPost-${rex.repo.searchPosts("post", 1).single().id}")
        val search = scrollFarTo("searchResults", "searchPost-$found")
        onNodeWithTag("searchPost-$found").performClick()
        waitFor("readerBlogName")
        onNodeWithTag("back").performClick()
        waitFor("searchPost-$found")
        assertSamePlace(search, topOf("searchPost-$found"), "Search")
    }

    @Test
    fun signingOutStartsHomeAtItsTop() = runComposeUiTest {
        val rex = app()
        val platform = RecordingPlatform()
        setContent { Phone { App(rex, platform) } }
        homeAtBlog20()
        onNodeWithTag("settings").performClick()
        onNodeWithTag("signOut").performScrollTo().performClick()
        waitFor("confirmSignOut")
        onNodeWithTag("confirmSignOut").performClick()
        waitFor("useMiniflux")
        onNodeWithTag("useMiniflux").performClick()
        onNodeWithTag("server").performTextInput("http://100.64.0.1")
        onNodeWithTag("apiKey").performTextInput(GOOD_KEY)
        onNodeWithTag("signIn").performClick()
        waitFor("blog-1") // at the old place it would be far above
    }

    @Test
    fun aWindowMadeAnewKeepsHomesPlaceAndNoClosedScreens() = runComposeUiTest {
        val rex = app()
        // As Android does when the phone is turned: what can be kept is written down, and Rex drawn from nothing
        var registry by mutableStateOf(SaveableStateRegistry(null) { true })
        var shown by mutableStateOf(true)
        setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) { if (shown) Phone { App(rex, RecordingPlatform()) } }
        }
        val before = homeAtBlog20()
        openBlog20()
        waitFor("blogPost-2001")
        onNodeWithTag("blogList").performScrollToIndex(30)
        waitForIdle()

        val kept = runOnIdle { registry.performSave() }
        runOnIdle { shown = false }
        waitForIdle()
        runOnIdle { registry = SaveableStateRegistry(kept) { true }; shown = true }
        waitFor("blog-20")
        assertSamePlace(before, topOf("blog-20"), "Home")
        // The first screen opened now has the number the blog's page had, and none of what it kept
        openBlog20()
        waitFor("blogPost-2001")
        assertTrue(isThere("openSite"), "the page opens at its top")
    }
}
