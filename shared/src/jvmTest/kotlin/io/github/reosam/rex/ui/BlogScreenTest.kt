package io.github.reosam.rex.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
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
class BlogScreenTest {
    private val now = 1_800_000_000_000L

    @Test
    fun allPostsNewestFirstLoadingMoreAndASiteLink() = runComposeUiTest {
        val server = FakeFeedSource().apply {
            addFeed(1, "Long blog")
            // 120 posts; id 1 is the oldest, 120 the newest; every third read
            for (i in 1L..120L) addEntry(i, 1, published = now - (121 - i) * 3_600_000L, read = i % 3 == 0L)
        }
        val rex = testApp(server, now = { now })
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        val platform = RecordingPlatform()
        setContent { App(rex, platform) }
        waitUntil { onAllNodesWithTag("blog-1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Long blog").performClick()
        waitUntil { onAllNodesWithTag("blogPost-120").fetchSemanticsNodes().isNotEmpty() }

        // Only the first page is loaded at first
        assertEquals(50, rex.repo.blogPage(1, 50, 0).size)
        onNodeWithTag("blogList").performScrollToIndex(50)
        waitUntil(timeoutMillis = 5_000) {
            runCatching { onNodeWithTag("blogList").performScrollToNode(hasTestTag("blogPost-1")) }.isSuccess
        }
        onNodeWithTag("blogPost-1").assertExists()

        onNodeWithTag("blogList").performScrollToIndex(0)
        onNodeWithTag("openSite").performClick()
        assertEquals(listOf("https://blog1.example"), platform.opened)
    }

    @Test
    fun postsMinifluxDeletedStayOnTheBlogPage() = runComposeUiTest {
        val server = FakeFeedSource().apply { addFeed(1, "Cleaned blog"); addEntry(7, 1, published = now - 86_400_000L) }
        val rex = testApp(server, now = { now })
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        server.entries.clear()
        runBlocking { rex.sync(forceFull = true) }
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("blog-1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-7").assertExists()
        onNodeWithText("Cleaned blog").performClick()
        waitUntil { onAllNodesWithTag("blogPost-7").fetchSemanticsNodes().isNotEmpty() }
    }
}
