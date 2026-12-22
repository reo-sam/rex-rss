package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.KeyInjectionScope
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Reading a post on the desktop from the keyboard. */
@OptIn(ExperimentalTestApi::class)
class ReaderKeysTest {
    private val post = "<p>First<sup><a href=\"#fn:1\">1</a></sup></p>" + (1..120).joinToString("") { "<p>Line $it.</p>" } +
        "<ol><li id=\"fn:1\"><p>The note.</p></li></ol>"

    private fun ComposeUiTest.open(): RexApp {
        val rex = testApp(FakeFeedSource().apply {
            addFeed(1, "A blog"); addEntry(5, 1, published = 1_800_000_000_000L - 3_600_000L, content = post)
        })
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        // The window gives the post what nothing in it used, as desktopApp's Main.kt has it do
        val window = Modifier.requiredSize(800.dp, 700.dp).onPreviewKeyEvent(DesktopKeys::preview).onKeyEvent(DesktopKeys::handle)
        setContent { Box(window) { App(rex, RecordingPlatform(desktop = true)) } }
        waitUntil { onAllNodesWithTag("post-5").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-5").performClick()
        waitUntil { onAllNodesWithTag("postBody").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        return rex
    }

    /** Sends keys as the keyboard does, to whatever has the focus. */
    private fun ComposeUiTest.keys(send: KeyInjectionScope.() -> Unit) {
        onNodeWithTag("reader").performKeyInput(send)
        waitForIdle()
    }

    /** Where each numbered line now on screen stands, by its number. */
    private fun ComposeUiTest.lines(): Map<Int, Float> =
        onAllNodesWithTag("paragraph").fetchSemanticsNodes().mapNotNull { n ->
            val text = n.config.getOrElseNullable(SemanticsProperties.Text) { null }?.firstOrNull()?.text ?: return@mapNotNull null
            Regex("Line (\\d+)\\.").matchEntire(text)?.let { it.groupValues[1].toInt() to n.positionInRoot.y }
        }.toMap()

    /** How far the post moved up between two looks, by a line in both. */
    private fun moved(before: Map<Int, Float>, after: Map<Int, Float>): Float {
        val both = before.keys.intersect(after.keys)
        assertTrue(both.isNotEmpty(), "a line of the last screen is still there to read on from: $before then $after")
        return both.first().let { before.getValue(it) - after.getValue(it) }
    }

    @Test
    fun spaceAndThePageKeysTurnAScreenKeepingAFewLines() = runComposeUiTest {
        open()
        val height = onNodeWithTag("postBody").fetchSemanticsNode().size.height
        val top = lines()
        keys { pressKey(Key.Spacebar) }
        val one = lines()
        val screen = moved(top, one)
        assertTrue(screen > height * 0.8f && screen < height, "most of a screen: $screen of $height")
        keys { pressKey(Key.PageDown) }
        assertEquals(screen, moved(one, lines()), 2f)
        keys { pressKey(Key.PageUp) }
        keys { withKeyDown(Key.ShiftLeft) { pressKey(Key.Spacebar) } }
        assertEquals(0f, moved(top, lines()), 2f)
        // Pressed twice quickly, two screens
        keys { pressKey(Key.Spacebar, 5); pressKey(Key.Spacebar, 5) }
        keys { pressKey(Key.PageUp) }
        assertEquals(0f, moved(one, lines()), 2f)
    }

    @Test
    fun theArrowsMoveALine() = runComposeUiTest {
        open()
        val top = lines()
        keys { pressKey(Key.DirectionDown) }
        // 18 pixels of text at 1.6
        assertEquals(28.8f, moved(top, lines()), 1f)
        keys { pressKey(Key.DirectionUp) }
        assertEquals(0f, moved(top, lines()), 1f)
    }

    @Test
    fun theBarGoesOnTheWayDownAndOneLineUpBringsItBack() = runComposeUiTest {
        open()
        onNodeWithTag("readerBar").assertExists()
        keys { pressKey(Key.PageDown) }
        onNodeWithTag("readerBar").assertDoesNotExist()
        keys { pressKey(Key.DirectionUp) }
        onNodeWithTag("readerBar").assertExists()
        keys { pressKey(Key.DirectionDown) }
        onNodeWithTag("readerBar").assertDoesNotExist()
    }

    @Test
    fun homeAndEndGoToThePostsEnds() = runComposeUiTest {
        open()
        val top = lines()
        keys { pressKey(Key.MoveEnd) }
        assertTrue(120 in lines(), "the last line: ${lines().keys}")
        keys { pressKey(Key.MoveHome) }
        assertTrue(abs(moved(top, lines())) < 1f)
    }

    @Test
    fun ctrlPlusAndMinusChangeTheTextsSizeAsTheAaPanelDoes() = runComposeUiTest {
        val rex = open()
        keys { repeat(3) { pressKey(Key.PageDown) } }
        val before = lines()
        fun size() = rex.repo.textOptions.size
        fun lineHeight() = onAllNodesWithTag("paragraph").onFirst().fetchSemanticsNode().size.height
        assertEquals(29, lineHeight())
        // The plus of a US keyboard, with Shift and without, a German one's and the number pad's
        keys { withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.Equals) } } }
        assertEquals(3, size())
        assertEquals(32, lineHeight())
        keys { withKeyDown(Key.CtrlLeft) { pressKey(Key.Equals); pressKey(Key.Plus); pressKey(Key.NumPadAdd) } }
        assertEquals(4, size(), "no larger than the largest")
        assertTrue(lines().keys.any { it in before }, "still at the same place")
        keys { withKeyDown(Key.CtrlLeft) { pressKey(Key.Minus); pressKey(Key.NumPadSubtract) } }
        assertEquals(2, size())
        assertEquals(before.keys, lines().keys)
        assertEquals(0f, moved(before, lines()), 1.5f)
        // The panel shows it, and moves with it
        onNodeWithTag("textOptionsButton").performClick()
        keys { withKeyDown(Key.CtrlLeft) { repeat(5) { pressKey(Key.Minus) } } }
        assertEquals(0, size())
        assertEquals(0f, onNodeWithTag("textSize").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)
        // A plus without Ctrl is nothing to the post
        keys { pressKey(Key.Equals) }
        assertEquals(0, size())
    }

    @Test
    fun theKeysWaitWhileANoteIsOpen() = runComposeUiTest {
        open()
        val top = lines()
        onNode(hasText("First", substring = true) and hasTestTag("paragraph")).performFirstLinkClick()
        waitUntil { onAllNodesWithTag("noteSheet").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        // The sheet closes itself on Esc; the post under it neither scrolls nor closes
        keys { pressKey(Key.PageDown); pressKey(Key.Escape) }
        onNodeWithTag("postBody").assertExists()
        assertEquals(0f, moved(top, lines()), 1f)
    }

    @Test
    fun escClosesTheTextOptionsAndThenThePost() = runComposeUiTest {
        open()
        onNodeWithTag("textOptionsButton").performClick()
        onNodeWithTag("closeTextOptions").assertExists()
        keys { pressKey(Key.Escape) }
        onNodeWithTag("closeTextOptions").assertDoesNotExist()
        onNodeWithTag("postBody").assertExists()
        // The keyboard is still with the Aa button, yet the post has its keys
        val top = lines()
        keys { pressKey(Key.PageDown) }
        assertTrue(moved(top, lines()) > 300f)
        keys { pressKey(Key.Escape) }
        waitUntil { onAllNodesWithTag("homeList").fetchSemanticsNodes().isNotEmpty() }
    }
}
