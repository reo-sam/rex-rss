package io.github.reosam.rex.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.ComposeUiTest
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class LevelsUiTest {
    private val hour = 3_600_000L
    private var now = 1_800_000_000_000L

    /** Four blogs, each with a recent post, and a dormant fifth. */
    private fun app(): RexApp = testApp(FakeFeedSource().apply {
        addFeed(1, "Alice"); addFeed(2, "Bob"); addFeed(3, "Carol"); addFeed(4, "Dan"); addFeed(5, "Eve")
        addEntry(11, 1, published = now - 1 * hour)
        addEntry(21, 2, published = now - 2 * hour)
        addEntry(31, 3, published = now - 3 * hour)
        addEntry(41, 4, published = now - 4 * hour)
        addEntry(51, 5, published = now - 60 * DAY_MS)
    }, now = { now }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }

    private fun ComposeUiTest.openLevels(rex: RexApp) {
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("levels").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("levels").performClick()
        waitUntil { onAllNodesWithTag("levelRow-1").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
    }

    @Test
    fun theLevelsScreenShowsFourBandsReachedFromHome() = runComposeUiTest {
        val rex = app()
        openLevels(rex)
        for (level in Level.entries) onNodeWithTag("band-${level.name}").assertExists()
        // Every blog starts on Shelf
        val shelf = onNodeWithTag("band-Shelf").getBoundsInRoot()
        val digest = onNodeWithTag("band-Digest").getBoundsInRoot()
        for (id in 1..5) {
            val row = onNodeWithTag("levelRow-$id").getBoundsInRoot()
            assertTrue(row.top >= shelf.top && row.bottom <= digest.top)
        }
    }

    @Test
    fun theMenuMovesABlog() = runComposeUiTest {
        val rex = app()
        openLevels(rex)
        onNodeWithTag("levelRow-2").performClick()
        onNodeWithTag("levelOption-Digest").performClick()
        awaitShown(2, Level.Digest)
        assertEquals(Level.Digest, rex.repo.level(2))
        assertTrue(rex.repo.levels().single { it.feedId == 2L }.byHand)
        val row = onNodeWithTag("levelRow-2").getBoundsInRoot()
        assertTrue(row.top >= onNodeWithTag("band-Digest").getBoundsInRoot().top)
        // Off Home now
        onNodeWithTag("back").performClick()
        waitUntil { onAllNodesWithTag("blog-1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("blog-2").assertDoesNotExist()
    }

    /** Long-presses [tag] and drags it so the finger ends at [y] (root coordinates). */
    private fun ComposeUiTest.drag(tag: String, y: Float) {
        // Measured once the screen has settled: a slow machine can still be laying out the list
        waitForIdle()
        val row = onNodeWithTag(tag).getBoundsInRoot()
        val startY = (row.top + row.bottom).value / 2 * density.density
        val dy = y - startY
        onNodeWithTag(tag).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(10) { moveBy(Offset(0f, dy / 10)); advanceEventTime(16) }
            up()
        }
        waitForIdle()
    }

    /**
     * Waits until the list shows blog [id] on [level]. Rex reads the levels again in the background after a
     * move, and rows that move up while the next one is being pressed would put the finger on another blog.
     */
    private fun ComposeUiTest.awaitShown(id: Long, level: Level) {
        waitUntil {
            onAllNodesWithTag("levelLabel-$id", useUnmergedTree = true).fetchSemanticsNodes()
                .any { node -> node.config[SemanticsProperties.Text].any { it.text.endsWith(level.label) } }
        }
        waitForIdle()
    }

    @Test
    fun longPressAndDragMovesABlogToAnotherBand() = runComposeUiTest {
        val rex = app()
        openLevels(rex)
        val front = onNodeWithTag("band-Front").getBoundsInRoot()
        drag("levelRow-3", (front.top + front.bottom).value / 2 * density.density)
        assertEquals(Level.Front, rex.repo.level(3))
        awaitShown(3, Level.Front)
        // and down to Quiet
        val quiet = onNodeWithTag("band-Quiet").getBoundsInRoot()
        drag("levelRow-4", (quiet.top.value + 20) * density.density)
        assertEquals(Level.Quiet, rex.repo.level(4))
        assertTrue(rex.repo.levels().single { it.feedId == 4L }.byHand)
    }

    /**
     * The owner's case: 41 blogs, so the lower bands are scrolled out of view when a blog near the top is
     * dragged up to Front. It landed in Quiet, because off-screen bands were measured clipped.
     */
    @Test
    fun withALongListADragToFrontLandsInFront() = runComposeUiTest {
        val rex = testApp(FakeFeedSource().apply {
            for (id in 1L..41L) {
                addFeed(id, "Blog $id")
                addEntry(id * 10, id, published = now - id * hour)
            }
        }, now = { now }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }
        openLevels(rex)
        val screenBottom = onRoot().getBoundsInRoot().bottom.value * density.density
        val quietTop = onNodeWithTag("band-Quiet").fetchSemanticsNode().positionInRoot.y
        assertTrue(quietTop > screenBottom, "precondition: the Quiet band is below the screen")
        val front = onNodeWithTag("band-Front").getBoundsInRoot()
        drag("levelRow-2", (front.top + front.bottom).value / 2 * density.density)
        assertEquals(Level.Front, rex.repo.level(2))
        awaitShown(2, Level.Front)
        drag("levelRow-3", (front.top + front.bottom).value / 2 * density.density)
        assertEquals(Level.Front, rex.repo.level(3))
        assertEquals(0, rex.repo.levels().count { it.level == Level.Quiet })
    }

    @Test
    fun draggingWithinFrontSetsTheOrderHomePinsThemIn() = runComposeUiTest {
        val rex = app()
        rex.repo.setLevel(1, Level.Front)
        rex.repo.setLevel(2, Level.Front)
        rex.repo.setLevel(3, Level.Front)
        openLevels(rex)
        // Carol above Alice
        val alice = onNodeWithTag("levelRow-1").getBoundsInRoot()
        drag("levelRow-3", (alice.top.value + 4) * density.density)
        assertEquals(listOf(3L, 1L, 2L), rex.repo.levels().filter { it.level == Level.Front }.map { it.feedId })
        onNodeWithTag("back").performClick()
        waitUntil { onAllNodesWithTag("blog-3").fetchSemanticsNodes().isNotEmpty() }
        val tops = listOf(3, 1, 2, 4).map { onNodeWithTag("blog-$it").getBoundsInRoot().top }
        assertEquals(tops.sorted(), tops, "Front blogs pinned in the dragged order, then Shelf")
    }

    @Test
    fun eachBlogShowsWhenItLastPosted_BeforeItsLevel() = runComposeUiTest {
        val long = "A blog with a name far too long to fit on one line of the Levels screen ".repeat(4)
        val rex = testApp(FakeFeedSource().apply {
            addFeed(1, "Quiet one"); addFeed(2, "Nothing yet"); addFeed(3, long)
            addEntry(11, 1, published = now - 10 * DAY_MS)
            addEntry(31, 3, published = now - 3 * DAY_MS)
        }, now = { now }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }
        rex.repo.setLevel(1, Level.Quiet)
        openLevels(rex)
        onNodeWithTag("levelLabel-1", useUnmergedTree = true).assertTextEquals("1w · Quiet")
        onNodeWithTag("levelLabel-2", useUnmergedTree = true).assertTextEquals("no posts · Shelf")
        onNodeWithTag("levelLabel-3", useUnmergedTree = true).assertTextEquals("3d · Shelf")
        // A long name ellipsizes; the age and level stay whole, inside the row, which keeps its 48 dp
        fun layout(tag: String): TextLayoutResult {
            val results = mutableListOf<TextLayoutResult>()
            onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            return results.single()
        }
        assertTrue(layout("levelName-3").isLineEllipsized(0), "the long name is cut")
        assertFalse(layout("levelLabel-3").hasVisualOverflow, "the age and level are whole")
        val row = onNodeWithTag("levelRow-3").getBoundsInRoot()
        val label = onNodeWithTag("levelLabel-3", useUnmergedTree = true).getBoundsInRoot()
        assertTrue(label.left >= row.left && label.right <= row.right)
        assertEquals(48.dp, row.bottom - row.top)
    }

    @Test
    fun tappingTheNameOpensTheBlogsPage() = runComposeUiTest {
        val rex = app()
        openLevels(rex)
        onNodeWithTag("levelName-5").performClick()
        waitUntil { onAllNodesWithTag("blogLevel").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("blogLevel").assertTextContains("Shelf")
    }

    @Test
    fun theBlogPageShowsAndChangesTheLevel_TheOnlyWayBackToAQuietBlogIsLevels() = runComposeUiTest {
        val rex = app()
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("blog-1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Alice").performClick()
        waitUntil { onAllNodesWithTag("blogLevel").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("blogLevel").performClick()
        onNodeWithTag("levelOption-Quiet").performClick()
        waitForIdle()
        onNodeWithTag("blogLevel").assertTextContains("Quiet")
        assertEquals(Level.Quiet, rex.repo.level(1))
        onNodeWithTag("back").performClick()
        waitUntil { onAllNodesWithTag("blog-2").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("blog-1").assertDoesNotExist()
        onNodeWithTag("levels").performClick()
        waitUntil { onAllNodesWithTag("levelRow-1").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(onNodeWithTag("levelRow-1").getBoundsInRoot().top >= onNodeWithTag("band-Quiet").getBoundsInRoot().top)
    }

    @Test
    fun aSuggestionCanBeAcceptedAndUndone_OrDismissed() = runComposeUiTest {
        // Rex in use for 40 days; Bob has twelve posts since then, a week or more old, none opened in Rex
        val server = FakeFeedSource().apply {
            addFeed(1, "Alice"); addFeed(2, "Bob")
            addEntry(11, 1, published = now - hour)
            for (i in 0L until 12) addEntry(200 + i, 2, published = now - (8 + i) * DAY_MS, read = true)
        }
        val rex = testApp(server, now = { now })
        val start = now
        now = start - 40 * DAY_MS
        rex.repo.inUseSince()
        now = start
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }

        openLevels(rex)
        waitUntil { onAllNodesWithTag("suggestion-2").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("You rarely open posts from Bob. Move it to Digest?").assertExists()
        onNodeWithTag("accept-2").performClick()
        waitUntil { onAllNodesWithTag("acceptedMove-2").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("suggestion-2").assertDoesNotExist()
        onNodeWithText("Bob moved to Digest").assertExists()
        assertEquals(Level.Digest, rex.repo.level(2))
        onNodeWithTag("undo-2").performClick()
        waitUntil { onAllNodesWithTag("acceptedMove-2").fetchSemanticsNodes().isEmpty() }
        assertEquals(Level.Shelf, rex.repo.level(2))
    }

    @Test
    fun aDismissedSuggestionGoes() = runComposeUiTest {
        val server = FakeFeedSource().apply {
            addFeed(2, "Bob")
            for (i in 0L until 12) addEntry(200 + i, 2, published = now - (8 + i) * DAY_MS)
        }
        val rex = testApp(server, now = { now })
        val start = now
        now = start - 40 * DAY_MS
        rex.repo.inUseSince()
        now = start
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("levels").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("levels").performClick()
        waitUntil { onAllNodesWithTag("suggestion-2").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("dismiss-2").performClick()
        waitUntil { onAllNodesWithTag("suggestion-2").fetchSemanticsNodes().isEmpty() }
        assertEquals(Level.Shelf, rex.repo.level(2))
        assertTrue(rex.repo.refreshSuggestions().isEmpty())
    }

    @Test
    fun openingAPostInTheReaderIsRecorded() = runComposeUiTest {
        val rex = app()
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("post-21").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-21").performClick()
        waitUntil { rex.repo.readEvents(21).isNotEmpty() }
        assertEquals(2L, rex.repo.readEvents(21).single().feedId)
    }
}
