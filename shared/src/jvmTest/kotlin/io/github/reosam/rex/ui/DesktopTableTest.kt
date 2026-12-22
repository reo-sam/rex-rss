package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.article.ReaderBlock
import io.github.reosam.rex.article.readerBlocks
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Tables in the desktop's reader (M9 Part 2). */
@OptIn(ExperimentalTestApi::class)
class DesktopTableTest {
    private fun table(html: String) = readerBlocks(html, "https://blog.example/p").single() as ReaderBlock.Table

    @Test
    fun cellsKeepTheirPlacesAroundSpans() {
        val grid = TableGrid(table("<table><tr><td rowspan=2>a</td><td colspan=2>b</td></tr><tr><td>c</td><td rowspan=9>d</td></tr><tr><td>e</td></tr></table>"))
        assertEquals(3, grid.columns)
        assertEquals(listOf(listOf(0, 0, 2, 1), listOf(0, 1, 1, 2), listOf(1, 1, 1, 1), listOf(1, 2, 2, 1), listOf(2, 0, 1, 1)),
            grid.cells.map { listOf(it.row, it.column, it.rows, it.columns) })
    }

    @Test
    fun aLongTableIsCutBetweenRowsNeverThroughACell() {
        val rows = (0 until 100).joinToString("") { if (it == 24) "<tr><td rowspan=4>tall</td><td>$it</td></tr>" else if (it in 25..27) "<tr><td>$it</td></tr>" else "<tr><td>$it</td><td>x</td></tr>" }
        val lines = readerLines(readerBlocks("<p>before</p><table>$rows</table><p>after</p>", ""))
        val parts = lines.filter { it.table != null }
        assertEquals(listOf(28, 25, 25, 22), parts.map { (it.block as ReaderBlock.Table).rows.size })
        assertEquals(1, parts.map { it.table!!.frame }.toSet().size, "one table, scrolled as one")
        assertEquals(listOf(1.2f, 0f, 0f, 0f), parts.map { it.gap })
        assertEquals(listOf(true, false, false, false), parts.map { it.table!!.first })
        assertEquals(listOf(false, false, false, true), parts.map { it.table!!.last })
        assertEquals(1, readerLines(readerBlocks("<table>${"<tr><td>a</td><td>b</td></tr>".repeat(50)}</table>", "")).size)
    }

    // --- Widths ---

    private fun widths(room: Float, columns: Int, vararg cells: CellWidth) =
        columnWidths(cells.toList(), columns, room, comfortable = 100f, longest = 200f)

    @Test
    fun aTableThatFitsIsAsWideAsItsText() =
        assertContentEquals(floatArrayOf(50f, 300f), widths(680f, 2, CellWidth(0, 1, 40f, 50f), CellWidth(1, 1, 60f, 300f), CellWidth(1, 1, 60f, 80f)))

    @Test
    fun oneThatDoesNotWrapsItsLongTextAndLeavesTheShortAlone() {
        val w = widths(680f, 3, CellWidth(0, 1, 40f, 50f), CellWidth(1, 1, 60f, 900f), CellWidth(2, 1, 60f, 1900f))
        assertEquals(680f, w.sum(), 0.1f)
        assertEquals(50f, w[0], "a column of numbers doesn't break")
        assertTrue(w[1] >= 100f && w[2] > w[1])
    }

    @Test
    fun oneTooWideEvenSoKeepsColumnsOneCanReadAndScrolls() {
        val w = widths(680f, 12, *Array(12) { CellWidth(it, 1, 60f, 500f) })
        assertContentEquals(FloatArray(12) { 100f }, w)
        // An address with no space in it doesn't push everything else away
        assertEquals(200f, widths(680f, 5, CellWidth(0, 1, 900f, 900f), *Array(4) { CellWidth(it + 1, 1, 150f, 900f) })[0])
    }

    @Test
    fun aHeadingOverTwoColumnsWidensThemOnlyIfItMust() {
        assertContentEquals(floatArrayOf(80f, 90f), widths(680f, 2, CellWidth(0, 2, 60f, 150f), CellWidth(0, 1, 40f, 80f), CellWidth(1, 1, 40f, 90f)))
        assertEquals(300f, widths(680f, 2, CellWidth(0, 2, 60f, 300f), CellWidth(0, 1, 40f, 80f), CellWidth(1, 1, 40f, 90f)).sum(), 0.1f)
    }

    @Test
    fun everyColumnOfATableHasItsWidthEvenAnEmptyOne() {
        val wide = "<table><tr>${"<th>A heading of words</th>".repeat(14)}</tr><tr><td></td><td>x</td></tr></table>"
        val measured = measureTables(readerBlocks("<table><tr><td></td><td>a</td></tr></table>$wide<table>${"<tr><td>a</td><td></td></tr>".repeat(80)}</table>", ""))
        assertEquals(listOf(false, true, false), measured.map { it.wide })
        assertEquals(listOf(1, 1, 4), measured.map { it.parts })
        assertEquals(listOf(null, null, null), measured.map { it.problem })
    }

    // --- In the app ---

    private fun ComposeUiTest.open(post: String) {
        val rex = testApp(FakeFeedSource().apply {
            addFeed(1, "A blog"); addEntry(5, 1, published = 1_800_000_000_000L - 3_600_000L, content = post)
        })
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        setContent { Box(Modifier.requiredSize(800.dp, 700.dp)) { App(rex, RecordingPlatform(desktop = true)) } }
        waitUntil { onAllNodesWithTag("post-5").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-5").performClick()
        waitUntil { onAllNodesWithTag("postBody").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
    }

    private fun ComposeUiTest.bounds(text: String) = onNodeWithText(text).getUnclippedBoundsInRoot()

    @Test
    fun aTableWiderThanTheTextScrollsSidewaysWithItsHeader() = runComposeUiTest {
        fun row(tag: String, word: String) = (1..12).joinToString("", "<tr>", "</tr>") { "<$tag>$word number $it</$tag>" }
        open("<table><thead>${row("th", "Column")}</thead><tbody>${row("td", "A cell of sentences, long enough to wrap,")}</tbody></table>")
        onNodeWithText("Column number 1").assertIsDisplayed()
        onNodeWithText("Column number 12").assertIsNotDisplayed()
        val first = bounds("A cell of sentences, long enough to wrap, number 1")
        assertTrue(first.width > 130.dp && first.height > 50.dp, "wrapped at a readable width: $first")
        // The columns are the header's
        assertEquals(first.left, bounds("Column number 1").left)
        val scroll = onNodeWithTag("table").fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange]
        assertTrue(scroll.maxValue() > 1000f, "there is more to the side: ${scroll.maxValue()}")
        // A wheel turned sideways, as with Shift held
        onNodeWithTag("table").performMouseInput { moveTo(Offset(100f, 60f)); repeat(60) { scroll(Offset(10f, 0f)) } }
        waitForIdle()
        onNodeWithText("Column number 12").assertIsDisplayed()
        assertEquals(bounds("A cell of sentences, long enough to wrap, number 12").left, bounds("Column number 12").left)
        onNodeWithTag("sidewaysBar").assertIsDisplayed()
    }

    @Test
    fun aSmallTableIsNoWiderThanItsTextAndHasNoBar() = runComposeUiTest {
        open("<table><tr><th>Name</th><th>N</th></tr><tr><td>North</td><td>12</td></tr></table>")
        val gap = bounds("12").left - bounds("North").left
        assertTrue(gap < 120.dp, "$gap")
        assertEquals(0, onAllNodesWithTag("sidewaysBar").fetchSemanticsNodes().size)
    }

    @Test
    fun aCellOverSeveralRowsStandsBesideThemAll() = runComposeUiTest {
        open("<table><tr><td rowspan=2>One<br>two<br>three<br>four</td><td>top</td></tr><tr><td>low</td></tr><tr><td>next</td><td>x</td></tr></table>")
        val tall = bounds("One\ntwo\nthree\nfour")
        assertTrue(bounds("low").top > bounds("top").bottom && bounds("low").bottom < tall.bottom)
        assertTrue(bounds("next").top > tall.bottom)
    }

    @Test
    fun aLinkGoesToItsRowFarDownALongTable() = runComposeUiTest {
        open("<p><a href=\"#r150\">Row 150</a></p><table>${(1..200).joinToString("") { "<tr><td id=\"r$it\">$it</td><td>Line $it here</td></tr>" }}</table>" + "<p>After.</p>".repeat(40))
        assertTrue(onAllNodesWithTag("cell").fetchSemanticsNodes().size < 200, "only what is near the window is laid out")
        onNode(hasText("Row 150") and hasTestTag("paragraph")).performFirstLinkClick { it.item is LinkAnnotation.Clickable }
        waitUntil { onAllNodes(hasText("Line 150 here")).fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        // At the top of the window, not somewhere down the part of the table it's in
        val body = onNodeWithTag("postBody").getUnclippedBoundsInRoot()
        assertTrue(bounds("Line 150 here").top - body.top in 0.dp..40.dp, "${bounds("Line 150 here")} in $body")
    }
}
