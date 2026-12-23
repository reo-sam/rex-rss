package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.KeyInjectionScope
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The desktop reader's saved position (M9 Part 3): a post opens again where it was left. */
@OptIn(ExperimentalTestApi::class)
class DesktopPlaceTest {
    private val words = "Some words that make this paragraph long enough to run over several lines of the page, however wide it is. "
    /** 150 numbered paragraphs of one to six lines. */
    private val long = (1..150).joinToString("") { "<p>Line $it. ${words.repeat(it % 5)}</p>" }

    private var window by mutableStateOf(DpSize(800.dp, 700.dp))

    private fun app(content: String): RexApp = testApp(FakeFeedSource().apply {
        addFeed(1, "A blog"); addEntry(5, 1, published = 1_800_000_000_000L - 3_600_000L, content = content)
    }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }

    private fun ComposeUiTest.start(rex: RexApp, pictures: PictureStore? = null) {
        setContent {
            CompositionLocalProvider(LocalPictureStore provides pictures) {
                Box(Modifier.requiredSize(window).onPreviewKeyEvent(DesktopKeys::preview).onKeyEvent(DesktopKeys::handle)) {
                    App(rex, RecordingPlatform(desktop = true))
                }
            }
        }
        open()
    }

    private fun ComposeUiTest.open() {
        waitUntil { count("post-5") > 0 }
        onNodeWithTag("post-5").performClick()
        waitUntil { count("postBody") > 0 }
        waitForIdle()
    }

    private fun ComposeUiTest.leaveAndReopen() {
        keys { pressKey(Key.Escape) }
        waitUntil { count("postBody") == 0 }
        open()
    }

    private fun ComposeUiTest.count(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun ComposeUiTest.keys(send: KeyInjectionScope.() -> Unit) {
        onNodeWithTag("reader").performKeyInput(send)
        waitForIdle()
    }

    /** Where each numbered paragraph now on screen stands, by its number. */
    private fun ComposeUiTest.lines(): Map<Int, Float> {
        val body = onNodeWithTag("postBody").fetchSemanticsNode().boundsInRoot
        return onAllNodesWithTag("paragraph").fetchSemanticsNodes().mapNotNull { n ->
            val text = n.config.getOrElseNullable(SemanticsProperties.Text) { null }?.firstOrNull()?.text ?: return@mapNotNull null
            val y = n.positionInRoot.y
            // The list keeps a few it has scrolled past, to use again: those aren't placed
            if (!n.layoutInfo.isPlaced || y + n.size.height <= body.top || y >= body.bottom) return@mapNotNull null
            Regex("Line (\\d+)\\..*").matchEntire(text)?.let { it.groupValues[1].toInt() to y }
        }.toMap()
    }

    private fun assertSamePlace(before: Map<Int, Float>, after: Map<Int, Float>) {
        assertTrue(before.isNotEmpty() && 1 !in before, "somewhere down the post: $before")
        assertEquals(before.keys, after.keys)
        for ((line, y) in before) assertEquals(y, after.getValue(line), 1.5f, "line $line: $before then $after")
    }

    @Test
    fun aPostOpensWhereItWasLeft() = runComposeUiTest {
        val rex = app(long)
        start(rex)
        assertTrue(1 in lines(), "the first time, at its top")
        keys { repeat(7) { pressKey(Key.PageDown) }; repeat(3) { pressKey(Key.DirectionDown) } }
        val left = lines()
        leaveAndReopen()
        assertSamePlace(left, lines())
        assertTrue(rex.repo.position(5)!! in 0.1..0.5, "${rex.repo.position(5)}")
        // Left again untouched, it stays there
        leaveAndReopen()
        assertSamePlace(left, lines())
    }

    @Test
    fun theEndsAreKeptToo() = runComposeUiTest {
        val rex = app(long)
        start(rex)
        keys { pressKey(Key.MoveEnd) }
        val end = lines()
        assertTrue(150 in end)
        leaveAndReopen()
        assertEquals(1.0, rex.repo.position(5))
        assertSamePlace(end, lines())
        keys { pressKey(Key.MoveHome) }
        leaveAndReopen()
        assertEquals(0.0, rex.repo.position(5))
        assertTrue(1 in lines())
    }

    @Test
    fun aPostThatFitsTheWindowIsAtItsTop() = runComposeUiTest {
        val rex = app("<p>Line 1.</p>")
        start(rex)
        leaveAndReopen()
        assertEquals(0.0, rex.repo.position(5))
        assertTrue(1 in lines())
    }

    @Test
    fun thePlaceIsTheSameShareOfThePostAsOnThePhone() = runComposeUiTest {
        // Paragraphs all alike, so the middle of the post is the middle one, in the middle of the window
        val rex = app((1..200).joinToString("") { "<p>Line $it.</p>" })
        rex.repo.savePosition(5, 0.5)
        start(rex)
        val shown = lines().keys
        assertEquals(100.0, shown.average(), 2.0, "$shown")
    }

    @Test
    fun aWindowOfAnotherSizeAndLargerTextOpenAtTheSamePlace() = runComposeUiTest {
        val rex = app(long)
        start(rex)
        keys { repeat(9) { pressKey(Key.PageDown) } }
        val left = lines().keys
        keys { pressKey(Key.Escape) }
        window = DpSize(560.dp, 500.dp)
        rex.repo.textOptions = TextOptions(size = 4)
        open()
        val found = lines().keys
        assertTrue(found.isNotEmpty() && left.containsAll(found), "$left then, with less room, $found")
    }

    @Test
    fun changingTheTextKeepsThePlace() = runComposeUiTest {
        val rex = app(long)
        start(rex)
        keys { repeat(9) { pressKey(Key.PageDown) } }
        val before = lines()
        onNodeWithTag("textOptionsButton").performClick()
        for (size in listOf(4f, 0f)) {
            onNodeWithTag("textSize").performSemanticsAction(SemanticsActions.SetProgress) { it(size) }
            waitForIdle()
            val now = lines().keys
            assertTrue(before.keys.count { it in now } >= minOf(before.size, now.size) - 2, "$before then at size $size $now")
        }
        onNodeWithTag("textSize").performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        waitForIdle()
        assertSamePlace(before, lines())
    }

    @Test
    fun picturesThatArriveAfterwardsDoNotMoveThePlace() = runComposeUiTest {
        // Squares, where the place kept for each is less than square
        val post = (1..60).joinToString("") { "<img src=\"https://i.example/$it.png\"><p>Line $it. $words</p>" }
        val rex = app(post)
        val gate = CompletableDeferred<Unit>()
        rex.repo.savePosition(5, 0.4)
        start(rex, PictureStore(null) { _, _ -> gate.await(); testPicture(700, 700) })
        waitUntil { count("pictureComing") > 0 }
        val item = lines()
        gate.complete(Unit)
        waitUntil { count("pictureDrawn") > 0 && count("pictureComing") == 0 }
        waitForIdle()
        val after = lines()
        assertTrue(item.keys.intersect(after.keys).isNotEmpty(), "$item then $after")
        // Nothing was read meanwhile, so the saved place is as it was
        keys { pressKey(Key.Escape) }
        assertEquals(0.4, rex.repo.position(5)!!, 1e-6)
    }

    @Test
    fun theWheelTakesOverAtOnce() = runComposeUiTest {
        val rex = app(long)
        rex.repo.savePosition(5, 0.4)
        start(rex)
        val opened = lines()
        onNodeWithTag("reader").performMouseInput { moveTo(center); repeat(5) { scroll(3f) } }
        waitForIdle()
        val scrolled = lines()
        assertTrue(scrolled.keys.max() > opened.keys.max(), "$opened then $scrolled")
        leaveAndReopen()
        assertSamePlace(scrolled, lines())
        assertTrue(rex.repo.position(5)!! > 0.4)
    }

    @Test
    fun aPostNeverOpenedHasNoPlace() = runComposeUiTest {
        val rex = app(long)
        assertNull(rex.repo.position(5))
        start(rex)
        assertTrue(1 in lines())
    }
}
