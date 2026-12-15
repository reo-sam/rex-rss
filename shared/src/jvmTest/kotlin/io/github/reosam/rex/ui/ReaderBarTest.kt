package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.ReaderOrigin
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ReaderBarTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L
    private val levine = "Matt Levine - Bloomberg Opinion Columnist"
    private val icons = listOf("readToggle", "starToggle", "nextPost", "fullArticle", "share")

    /** Matt Levine's blog (newest, posts 11 to 13) and Schneier's (post 21). */
    private fun app(): RexApp = testApp(FakeFeedSource().apply {
        addFeed(1, levine); addFeed(2, "Schneier on Security")
        addEntry(11, 1, published = now - 1 * hour)
        addEntry(12, 1, published = now - 2 * hour)
        addEntry(13, 1, published = now - 3 * hour)
        addEntry(21, 2, published = now - 5 * hour)
    }, now = { now }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }

    @Test
    fun barIsOneRowOfFiveIconsOnANarrowPhoneWithLargeText() = runComposeUiTest {
        val rex = app()
        setContent {
            val density = LocalDensity.current.density
            // A 360 dp wide phone with the system font at 1.3×
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 1.3f)) {
                Box(Modifier.requiredWidth(360.dp).height(720.dp)) { App(rex, RecordingPlatform()) }
            }
        }
        for (post in listOf("post-11", "post-21")) {
            waitUntil { onAllNodesWithTag(post).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag(post).performClick()
            waitForIdle()
            val bounds = icons.map { tag ->
                onNodeWithTag(tag).assertExists()
                onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()
            }
            // Same row: every icon shares one top edge, left to right in the spec's order
            assertTrue(bounds.all { it.top == bounds[0].top }, "icons on one row: $bounds")
            assertTrue(bounds.zipWithNext().all { (a, b) -> a.right <= b.left }, "icons in order: $bounds")
            val bar = onNodeWithTag("readerBar").getBoundsInRoot()
            assertTrue(bar.bottom - bar.top <= 64.dp, "bar is one row tall: $bar")
            assertTrue(bar.right <= 360.dp && bar.left >= 0.dp, "bar fits the screen: $bar")
            // Pinned to the bottom of the screen even though the post is short
            assertTrue(720.dp - bar.bottom <= 24.dp, "bar at the bottom: $bar")
            // The blog's name moved to the top bar; the bottom bar has none
            onNodeWithTag("readerBlogName").assertIsDisplayed()
            // The long name is cut short, never pushing the Aa button off the top bar
            val aa = onNodeWithTag("textOptionsButton").assertIsDisplayed().getBoundsInRoot()
            assertTrue(aa.right <= 360.dp, "Aa on screen: $aa")
            // Every icon has a name for screen readers
            for (tag in icons) {
                val node = onNodeWithTag(tag).fetchSemanticsNode()
                val description = node.config.getOrNull(SemanticsProperties.ContentDescription)
                    ?: node.children.flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                assertTrue(description.isNotEmpty(), "$tag has a content description")
            }
            onNodeWithTag("back").performClick()
            waitForIdle()
        }
    }

    @Test
    fun nextFollowsHomeOrderThenTheBlogPage() = runComposeUiTest {
        val rex = app()
        // Home shows two posts per blog: 11, 12 (Levine) then 21 (Schneier)
        assertEquals(12L, rex.repo.nextPost(11, ReaderOrigin.Home))
        assertEquals(21L, rex.repo.nextPost(12, ReaderOrigin.Home))
        assertNull(rex.repo.nextPost(21, ReaderOrigin.Home))
        // From the blog page: the next older post of that blog, 13 included
        assertEquals(13L, rex.repo.nextPost(12, ReaderOrigin.Blog(1)))
        assertNull(rex.repo.nextPost(13, ReaderOrigin.Blog(1)))

        val platform = RecordingPlatform()
        setContent { App(rex, platform) }
        waitUntil { onAllNodesWithTag("post-12").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-12").performClick()
        onNodeWithTag("nextPost").assertIsEnabled().performClick()
        waitForIdle()
        assertEquals(1L, rex.db.rexQueries.entryById(21).executeAsOne().read, "the next post opens and is marked read")
        onNodeWithTag("nextPost").assertIsNotEnabled()
        onNodeWithTag("share").performClick()
        assertEquals(listOf("Post 21" to "https://blog2.example/21"), platform.shared)
        // Back goes to Home, not to the post before
        onNodeWithTag("back").performClick()
        waitForIdle()
        waitUntil { onAllNodesWithTag("homeList").fetchSemanticsNodes().isNotEmpty() }
        // The blog name in the top bar opens the blog's page
        waitUntil { onAllNodesWithTag("post-11").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-11").performClick()
        onNodeWithTag("readerBlogName").performClick()
        waitForIdle()
        onNodeWithTag("blogList").assertExists()
        waitUntil { onAllNodesWithTag("blogPost-12").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("blogPost-12").performClick()
        onNodeWithTag("nextPost").performClick()
        waitForIdle()
        assertEquals(1L, rex.db.rexQueries.entryById(13).executeAsOne().read)
    }

    @Test
    fun starTogglesOnThePost() = runComposeUiTest {
        val rex = app()
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("post-11").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-11").performClick()
        onNodeWithTag("starToggle").performClick()
        waitForIdle()
        assertEquals(1L, rex.db.rexQueries.entryById(11).executeAsOne().starred)
        onNodeWithTag("starToggle").performClick()
        waitForIdle()
        assertEquals(0L, rex.db.rexQueries.entryById(11).executeAsOne().starred)
        // The wanted state waits in the outbox: unstarred, as the server has it, so nothing changes there
        assertEquals(0L, rex.db.rexQueries.starOutboxFor(11).executeAsOne().starred)
    }
}
