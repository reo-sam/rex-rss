package io.github.reosam.rex.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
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
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RulesUiTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L

    private fun app() = testApp(FakeFeedSource().apply {
        addFeed(1, "Alice's blog"); addFeed(2, "Bob's blog")
        addEntry(10, 1, published = now - 5 * hour, title = "Open Thread 12")
        addEntry(11, 1, published = now - 3 * hour, title = "Open Thread 13", tags = listOf("chat"))
        addEntry(12, 1, published = now - 1 * hour, title = "A real essay")
        addEntry(20, 2, published = now - 2 * hour, title = "Open Thread 1")
    }, now = { now }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }

    private fun ComposeUiTest.waitFor(tag: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.waitGone(tag: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isEmpty() }

    private fun ComposeUiTest.waitText(tag: String, text: String) = waitUntil(timeoutMillis = 5_000) {
        runCatching { onNodeWithTag(tag).assertTextContains(text) }.isSuccess
    }

    @Test
    fun aLongPressOnHomeHidesPostsLikeThisWithUndo() = runComposeUiTest {
        val rex = app()
        setContent { App(rex, RecordingPlatform()) }
        waitFor("post-11")
        onNodeWithTag("post-11").performTouchInput { longClick() }
        waitFor("hideLikeThis")
        onNodeWithTag("hideLikeThis").performClick()
        waitFor("ruleEditor")
        // Nothing chosen yet; tapping two title words makes the phrase
        onNodeWithTag("titleWord-0").performClick()
        onNodeWithTag("titleWord-1").performClick()
        onNodeWithTag("ruleValue").assertTextContains("Open Thread")
        // Starts on this blog, and says what it would hide before saving
        waitText("ruleCount", "Hides 2 stored posts")
        onNodeWithTag("ruleEveryBlog").performClick()
        waitText("ruleCount", "Hides 3 stored posts")
        onNodeWithTag("ruleEveryBlog").performClick()
        waitText("ruleCount", "Hides 2 stored posts")
        onNodeWithTag("ruleSave").performClick()

        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Hidden 2 posts")).fetchSemanticsNodes().isNotEmpty() }
        waitGone("post-11")
        onNodeWithTag("post-12").assertExists()
        onNodeWithTag("post-20").assertExists()
        val rule = rex.repo.rules().single()
        assertEquals(1L, rule.feedId)
        assertEquals(RuleKind.TitleContains, rule.kind)
        assertEquals("Open Thread", rule.value)

        onNodeWithText("Undo").performClick()
        waitFor("post-11")
        assertTrue(rex.repo.rules().isEmpty())
    }

    @Test
    fun aRightClickOnTheBlogPageOffersTheLengthAndTags() = runComposeUiTest {
        val rex = app()
        setContent { App(rex, RecordingPlatform()) }
        waitFor("blog-1")
        onNodeWithText("Alice's blog").performClick()
        waitFor("blogPost-11")
        onNodeWithTag("blogPost-11").performMouseInput { rightClick() }
        waitFor("hideLikeThis")
        onNodeWithTag("hideLikeThis").performClick()
        waitFor("ruleEditor")
        // "Words in post 11": four words, so under 50 and no "over"
        onNodeWithTag("seedLength-Under").assertTextContains("Under 50 words")
        onNodeWithTag("seedLength-Over").assertDoesNotExist()
        onNodeWithTag("seedTag-0").assertTextContains("chat").performClick()
        onNodeWithTag("ruleValue").assertTextContains("chat")
        waitText("ruleCount", "Hides 1 stored post")
        onNodeWithTag("ruleSave").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Hidden 1 post")).fetchSemanticsNodes().isNotEmpty() }
        waitGone("blogPost-11")
        // It waits in Filtered, with its reason; the page's Filters row counts the blog's rule
        onNodeWithTag("blogFilters").assertTextContains("1 rule")
        onNodeWithTag("filteredHeader").performScrollTo().performClick()
        onNodeWithTag("ruleChip-11").performScrollTo().assertTextContains("tagged chat")
    }

    @Test
    fun filtersListEveryRuleAndDeletingOneBringsItsPostsBack() = runComposeUiTest {
        val rex = app()
        val every = rex.repo.addRule(null, RuleKind.TitleContains, "open thread").first
        val own = rex.repo.addRule(1, RuleKind.TitleContains, "essay").first
        setContent { App(rex, RecordingPlatform()) }
        // Every post is hidden, so both blogs wait in Older
        waitFor("olderSection")
        onNodeWithTag("blog-1").assertDoesNotExist()
        onNodeWithTag("settings").performClick()
        onNodeWithTag("filtersButton").performScrollTo().performClick()
        waitFor("filterRule-${every.id}")
        onNodeWithTag("filtersGroup-every").assertTextContains("Every blog")
        onNodeWithTag("filtersGroup-1").assertTextContains("Alice's blog")
        onNodeWithTag("filterRule-${every.id}").assertTextContains("3 posts")
        onNodeWithTag("filterRule-${own.id}").assertTextContains("1 post")
        onNodeWithTag("filterRule-${every.id}").performClick()
        waitFor("ruleDelete")
        onNodeWithTag("ruleDelete").performClick()
        waitGone("filterRule-${every.id}")
        assertTrue(rex.repo.home(2).flatMap { b -> b.posts.map { it.id } }.containsAll(listOf(11L, 20L)))
        onNodeWithTag("back").performClick()
        onNodeWithTag("back").performClick()
        waitFor("post-20")
        onNodeWithTag("post-12").assertDoesNotExist()
    }

    @Test
    fun aBlogPagesFiltersRowOpensItsOwnRules() = runComposeUiTest {
        val rex = app()
        val every = rex.repo.addRule(null, RuleKind.Under, "2").first
        val own = rex.repo.addRule(1, RuleKind.TitleContains, "open thread").first
        setContent { App(rex, RecordingPlatform()) }
        waitFor("blog-1")
        onNodeWithText("Alice's blog").performClick()
        waitText("blogFilters", "1 rule")
        onNodeWithTag("blogFilters").performClick()
        waitFor("filterRule-${own.id}")
        onNodeWithTag("filterRule-${every.id}").assertDoesNotExist()
        // A new rule here is for this blog
        onNodeWithTag("addRule").performClick()
        waitFor("ruleEditor")
        onNodeWithTag("ruleKind-Tagged").performClick()
        onNodeWithTag("ruleValue").performTextInput("chat")
        onNodeWithTag("ruleSave").performClick()
        waitUntil(timeoutMillis = 5_000) { rex.repo.rules().size == 3 }
        assertEquals(1L, rex.repo.rules().last().feedId)
    }
}
