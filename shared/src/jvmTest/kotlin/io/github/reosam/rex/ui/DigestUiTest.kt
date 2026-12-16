package io.github.reosam.rex.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.DAY_MS
import io.github.reosam.rex.data.Level
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DigestUiTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L // a Friday morning, so the posts below share a week in any zone

    private fun app(): RexApp = testApp(FakeFeedSource().apply {
        addFeed(1, "Alice"); addFeed(2, "Bob"); addFeed(3, "Carol")
        addEntry(11, 1, published = now - 1 * hour)
        addEntry(12, 1, published = now - 5 * hour)
        addEntry(21, 2, published = now - 2 * hour)
        addEntry(31, 3, published = now - 3 * hour)
        addEntry(22, 2, published = now - 30 * DAY_MS) // a past issue
    }, now = { now }).also {
        runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() }
        it.repo.setLevel(1, Level.Digest); it.repo.setLevel(2, Level.Digest)
    }

    private fun read(rex: RexApp, id: Long) = rex.db.rexQueries.entryById(id).executeAsOne().read

    @Test
    fun theDigestTabShowsThisWeeksIssueAndNextWalksIt() = runComposeUiTest {
        val rex = app()
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("tabDigest").fetchSemanticsNodes().isNotEmpty() }
        // Digest blogs are not on Home
        waitUntil { onAllNodesWithTag("blog-3").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, onAllNodesWithTag("blog-1").fetchSemanticsNodes().size)
        onNodeWithTag("tabDigest").performClick()
        waitUntil { onAllNodesWithTag("digestPost-11").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("digestThisWeek").assertExists()
        for (id in listOf(11L, 12L, 21L)) onNodeWithTag("digestPost-$id").assertExists()
        assertEquals(0, onAllNodesWithTag("digestPost-31").fetchSemanticsNodes().size, "a Shelf blog is not in Digest")
        assertEquals(0, onAllNodesWithTag("digestPost-22").fetchSemanticsNodes().size, "past issues start closed")
        // Alice has the newest post, so her blog comes first
        val week = rex.repo.currentWeekStart()
        val alice = onNodeWithTag("digestBlog-$week-1").fetchSemanticsNode().boundsInRoot
        val bob = onNodeWithTag("digestBlog-$week-2").fetchSemanticsNode().boundsInRoot
        assertEquals(true, alice.bottom <= bob.top)

        onNodeWithTag("digestPost-11").performClick()
        waitForIdle()
        assertEquals(1L, read(rex, 11), "opening from Digest works like Home")
        onNodeWithTag("nextPost").performClick()
        waitForIdle()
        assertEquals(1L, read(rex, 12))
        onNodeWithTag("nextPost").performClick()
        waitForIdle()
        assertEquals(1L, read(rex, 21))
        onNodeWithTag("nextPost").assertIsNotEnabled()
        // Back returns to the Digest tab
        onNodeWithTag("back").performClick()
        waitUntil { onAllNodesWithTag("digestList").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun aPastIssueOpensByItsWeek() = runComposeUiTest {
        val rex = app()
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("tabDigest").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("tabDigest").performClick()
        val issue = rex.repo.digest().first { 22L in it.postIds }
        waitUntil { onAllNodesWithTag("digestWeek-${issue.weekStart}").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("digestWeek-${issue.weekStart}").performClick()
        waitUntil { onAllNodesWithTag("digestPost-22").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("digestPost-22").performClick()
        waitForIdle()
        assertEquals(1L, read(rex, 22))
        onNodeWithTag("nextPost").assertIsNotEnabled()
    }
}
