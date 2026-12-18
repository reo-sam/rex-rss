package io.github.reosam.rex.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SuggestionUiTest {
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L

    private fun app() = testApp(FakeFeedSource().apply {
        addFeed(1, "Alice's blog")
        for (i in 1L..4) addEntry(i, 1, published = now - i * day, title = "Open Thread $i")
        for (i in 5L..14) addEntry(i, 1, published = now - i * day, title = "Essay number $i")
    }, now = { now }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }

    @Test
    fun aWaitingSuggestionShowsOnTheBlogPageUntilAnswered() = runComposeUiTest {
        val rex = app()
        for (id in 1L..3) rex.repo.toggleDislike(id)
        setContent { App(rex, RecordingPlatform()) }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("blog-1")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Alice's blog").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("suggestion")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("You've disliked 3 posts titled Open Thread from Alice's blog. Hide these?").assertExists()
        onNodeWithTag("suggestionHide").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("suggestion")).fetchSemanticsNodes().isEmpty() }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("blogPost-1")).fetchSemanticsNodes().isEmpty() }
        val rule = rex.repo.rules().single()
        assertTrue(rule.fromSuggestion)
        assertEquals(1L, rule.feedId)
        assertNull(rex.repo.waitingSuggestion(1))
    }

    @Test
    fun noClosesItForGood() = runComposeUiTest {
        val rex = app()
        for (id in 1L..3) rex.repo.toggleDislike(id)
        setContent { App(rex, RecordingPlatform()) }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("blog-1")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Alice's blog").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("suggestionNo")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("suggestionNo").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("suggestion")).fetchSemanticsNodes().isEmpty() }
        assertTrue(rex.repo.rules().isEmpty())
        assertNull(rex.repo.toggleDislike(4).second)
    }
}
