package io.github.reosam.rex.ui

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.defaultScrollbarStyle
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.MultiParagraphIntrinsics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.article.ReaderBlock
import io.github.reosam.rex.article.RichText
import io.github.reosam.rex.article.TableCell

/** A cell on its table's grid, both counted from 0. */
internal class GridCell(val row: Int, val column: Int, val rows: Int, val columns: Int, val cell: TableCell)

/** Where each cell stands once those that span columns and rows have taken their places. */
internal class TableGrid(table: ReaderBlock.Table) {
    val cells: List<GridCell>
    val columns: Int

    init {
        val out = mutableListOf<GridCell>()
        val taken = mutableMapOf<Int, Int>() // column → rows still covered from above
        var widest = 1
        table.rows.forEachIndexed { r, row ->
            val covered = taken.filterValues { it > 0 }.keys.toSet()
            for (c in covered) taken[c] = taken.getValue(c) - 1
            var at = 0
            for (cell in row.cells) {
                while (at in covered) at++
                // One that says it reaches past the last row ends there
                val down = cell.rows.coerceAtMost(table.rows.size - r)
                if (down > 1) for (c in at until at + cell.columns) taken[c] = maxOf(taken[c] ?: 0, down - 1)
                out += GridCell(r, at, down, cell.columns, cell)
                at += cell.columns
            }
            widest = maxOf(widest, at)
        }
        cells = out
        columns = widest
    }

    /** The rows in runs of [size] or a few more, never cutting through a cell. */
    fun parts(rows: Int, size: Int): List<IntRange> {
        val reach = IntArray(rows) { it }
        for (c in cells) reach[c.row] = maxOf(reach[c.row], c.row + c.rows - 1)
        val out = mutableListOf<IntRange>()
        var start = 0
        var to = 0
        for (r in 0 until rows) {
            to = maxOf(to, reach[r])
            if (to == r && (r - start + 1 >= size || r == rows - 1)) { out += start..r; start = r + 1 }
        }
        return out
    }
}

/**
 * A table as a whole, however many lines of the post it is drawn as: they have the same columns, and scroll
 * sideways together.
 */
internal class TableFrame(private val table: ReaderBlock.Table) {
    val grid = TableGrid(table)
    val rows: Int get() = table.rows.size
    val scroll = ScrollState(0)

    private var measured: Triple<ReaderLook, Dp, Density>? = null
    private var widths = FloatArray(0)

    /** Each column's width in a post [room] wide, in CSS pixels; measured once for each look and room. */
    fun widths(look: ReaderLook, room: Dp, density: Density, fonts: FontFamily.Resolver): FloatArray {
        val key = Triple(look, room, density)
        if (measured != key) {
            val measure = CellMeasure(look, density, fonts)
            val sides = CELL_SIDE * 2 * look.size
            widths = columnWidths(
                grid.cells.map { c -> measure.blocks(c.cell.blocks).let { CellWidth(c.column, c.columns, it.word + sides, it.line + sides) } },
                grid.columns, room.value, comfortable = COMFORTABLE * look.size, longest = LONGEST_WORD * look.size,
            )
            measured = key
        }
        return widths
    }
}

/** How wide a cell's text is: its longest word, and its longest line were it never broken. */
internal class CellWidth(val column: Int, val columns: Int, val word: Float, val line: Float)

/**
 * The columns' widths, as a browser sets them: as wide as their text when the whole table fits in [room], or
 * else each gives way as far as it can. None gets narrower than its longest word (up to [longest]) or, when it
 * has whole sentences to hold, than [comfortable]; a table still too wide then scrolls sideways.
 */
internal fun columnWidths(cells: List<CellWidth>, columns: Int, room: Float, comfortable: Float, longest: Float): FloatArray {
    val least = FloatArray(columns)
    val most = FloatArray(columns)
    for (c in cells) if (c.columns == 1) {
        least[c.column] = maxOf(least[c.column], minOf(c.word, longest), minOf(c.line, comfortable))
        most[c.column] = maxOf(most[c.column], c.line)
    }
    // Cells over several columns widen them only where those are too narrow together
    for (c in cells.filter { it.columns > 1 }.sortedBy { it.columns }) {
        val over = c.column until minOf(c.column + c.columns, columns)
        val short = maxOf(minOf(c.word, longest), minOf(c.line, comfortable)) - over.sumOf { least[it].toDouble() }.toFloat()
        if (short > 0) for (i in over) least[i] += short / over.count()
        for (i in over) most[i] = maxOf(most[i], least[i])
        val shortLine = c.line - over.sumOf { most[it].toDouble() }.toFloat()
        if (shortLine > 0) for (i in over) most[i] += shortLine / over.count()
    }
    for (i in 0 until columns) most[i] = maxOf(most[i], least[i])
    if (most.sum() <= room) return most
    val spare = room - least.sum()
    if (spare <= 0) return least
    val give = most.sum() - least.sum()
    return FloatArray(columns) { least[it] + (most[it] - least[it]) * spare / give }
}

/** Measures what is in cells, in CSS pixels, without laying it out. */
private class CellMeasure(private val look: ReaderLook, private val density: Density, private val fonts: FontFamily.Resolver) {
    class Width(val word: Float, val line: Float)

    fun blocks(blocks: List<ReaderBlock>): Width {
        var word = 0f
        var line = 0f
        for (b in blocks) block(b).let { word = maxOf(word, it.word); line = maxOf(line, it.line) }
        return Width(word, line)
    }

    private fun block(b: ReaderBlock): Width = when (b) {
        is ReaderBlock.Paragraph -> text(b.text)
        is ReaderBlock.Heading -> text(b.text, headingSize(b.level))
        is ReaderBlock.Image -> ((b.width ?: (PICTURE * look.size).toInt()).toFloat()).let { Width(minOf(it, PICTURE * look.size), it) }
        is ReaderBlock.ListBlock -> blocks(b.items.flatMap { it.blocks }).let { Width(it.word + INDENT.value, it.line + INDENT.value) }
        is ReaderBlock.Quote -> blocks(b.blocks).let { Width(it.word + look.size * 1.2f, it.line + look.size * 1.2f) }
        is ReaderBlock.Formula -> text(RichText(b.formula.shown)).let { Width(it.line, it.line) }
        is ReaderBlock.Rule, is ReaderBlock.Anchor -> Width(0f, 0f)
        // Anything with a box of its own (code, a card, another table) wants some room, and wraps or scrolls in it
        is ReaderBlock.Code, is ReaderBlock.Table, is ReaderBlock.Details, is ReaderBlock.EmbedCard -> Width(PICTURE * look.size, PICTURE * look.size * 2)
    }

    private fun text(t: RichText, size: Float = 1f): Width {
        if (t.isEmpty) return Width(0f, 0f)
        val style = if (size == 1f) look.body else look.body.copy(fontSize = look.body.fontSize * size)
        val m = MultiParagraphIntrinsics(annotated(t, look, emptyList()) {}, style, emptyList(), density, fonts)
        // A little over, so that no rounding breaks the line it was measured for
        return Width(m.minIntrinsicWidth / density.density + 1, m.maxIntrinsicWidth / density.density + 1)
    }
}

/** A cell's padding, in ems, as on the phone. */
private const val CELL_SIDE = 0.6f
private const val CELL_TOP = 0.35f

/** In ems: how narrow a column of sentences gets, how long a word counts before it is broken, and a picture's room. */
private const val COMFORTABLE = 9f
private const val LONGEST_WORD = 20f
private const val PICTURE = 8f

/** A table of more rows than this is drawn as several lines of the post, so only those near the window are laid out. */
internal const val TABLE_PART = 25

/**
 * Some of a table's rows, or all of them: [table] is those rows, [frame] the whole. Its columns fit their text;
 * when they don't fit the post, it scrolls sideways, with a bar under its last row.
 */
@Composable
internal fun TableView(table: ReaderBlock.Table, frame: TableFrame, first: Boolean, last: Boolean, look: ReaderLook, width: Dp, open: (String) -> Unit) {
    val density = LocalDensity.current
    val fonts = LocalFontFamilyResolver.current
    val widths = remember(frame, look, width, density, fonts) { frame.widths(look, width, density, fonts) }
    val grid = remember(table, frame) { if (first && last) frame.grid else TableGrid(table) }
    val wide = widths.sum() > width.value + 0.5f
    Column(Modifier.fillMaxWidth()) {
        table.caption?.let { Rich(it, look, captionStyle(look), open, Modifier.padding(bottom = look.ems(0.4f)), width = width) }
        Box(Modifier.fillMaxWidth()) {
            Box(Modifier.horizontalScroll(frame.scroll).padding(bottom = if (wide && last) BAR_ROOM else 0.dp).testTag("table")) {
                Cells(table, grid, widths, first, look, open)
            }
            if (wide && last) SidewaysBar(frame.scroll, look, Modifier.align(Alignment.BottomCenter))
        }
    }
}

private val BAR_ROOM = 14.dp

/** The bar that shows there is more to the side, and moves there with the mouse. */
@Composable
internal fun SidewaysBar(scroll: ScrollState, look: ReaderLook, modifier: Modifier) {
    val style = defaultScrollbarStyle().copy(unhoverColor = look.muted.copy(alpha = 0.35f), hoverColor = look.muted.copy(alpha = 0.7f))
    HorizontalScrollbar(rememberScrollbarAdapter(scroll), modifier.fillMaxWidth().testTag("sidewaysBar"), style = style)
}

/** The cells in their places, with the lines between them. */
@Composable
private fun Cells(table: ReaderBlock.Table, grid: TableGrid, widths: FloatArray, first: Boolean, look: ReaderLook, open: (String) -> Unit) {
    fun span(c: GridCell) = (c.column until minOf(c.column + c.columns, widths.size)).sumOf { widths[it].toDouble() }.toFloat().dp
    val side = look.ems(CELL_SIDE)
    val places = remember(grid) { arrayOfNulls<Rect>(grid.cells.size) }
    Layout(
        content = {
            for (c in grid.cells) {
                BlockColumn(c.cell.blocks, look, span(c) - side * 2, open, Modifier.padding(horizontal = side, vertical = look.ems(CELL_TOP)).testTag("cell"))
            }
        },
        modifier = Modifier.drawBehind {
            val line = 1.dp.toPx()
            places.forEachIndexed { i, r ->
                if (r == null) return@forEachIndexed
                val c = grid.cells[i]
                if (c.column == 0) drawRect(look.rule, r.topLeft, Size(line, r.height))
                if (c.row == 0 && first) drawRect(look.rule, r.topLeft, Size(r.width, line))
                drawRect(look.rule, Offset(r.right - line, r.top), Size(line, r.height))
                if (table.rows[c.row].header) drawRect(look.muted, Offset(r.left, r.bottom - line * 2), Size(r.width, line * 2))
                else drawRect(look.rule, Offset(r.left, r.bottom - line), Size(r.width, line))
            }
        },
    ) { children, _ ->
        // Whole pixels, so that neighbours' lines meet
        val x = IntArray(widths.size + 1)
        var sum = 0f
        widths.forEachIndexed { i, w -> sum += w; x[i + 1] = sum.dp.roundToPx() }
        fun right(c: GridCell) = x[minOf(c.column + c.columns, widths.size)]
        val placed = children.mapIndexed { i, child -> grid.cells[i].let { c -> child.measure(Constraints.fixedWidth(right(c) - x[c.column])) } }
        val heights = IntArray(table.rows.size)
        grid.cells.forEachIndexed { i, c -> if (c.rows == 1) heights[c.row] = maxOf(heights[c.row], placed[i].height) }
        // A cell over several rows makes the last of them taller when they are too low for it together
        grid.cells.forEachIndexed { i, c ->
            if (c.rows > 1) {
                val rows = c.row until c.row + c.rows
                heights[rows.last] += (placed[i].height - rows.sumOf { heights[it] }).coerceAtLeast(0)
            }
        }
        val y = IntArray(heights.size + 1)
        heights.forEachIndexed { r, h -> y[r + 1] = y[r] + h }
        grid.cells.forEachIndexed { i, c ->
            places[i] = Rect(x[c.column].toFloat(), y[c.row].toFloat(), right(c).toFloat(), y[c.row + c.rows].toFloat())
        }
        layout(x.last(), y.last()) {
            grid.cells.forEachIndexed { i, c -> placed[i].place(x[c.column], y[c.row]) }
        }
    }
}
