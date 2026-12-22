package io.github.reosam.rex.ui

import io.github.reosam.rex.article.ListItem
import io.github.reosam.rex.article.ReaderBlock
import io.github.reosam.rex.article.RichText

// The desktop reader draws a post as a list that lays out only what is near the screen. So that a post which
// is one long quote or list scrolls as lightly as any other, quotes and lists aren't items of that list
// themselves: each block inside them is, carrying the frames it stands in.

/** What a line of the post stands inside of, from the left. */
internal sealed interface Frame {
    /** A quote's bar, unbroken from the quote's first line to its last. */
    class Bar : Frame
    /** A list item's or a definition's indent. */
    class Indent : Frame
}

/** One block to draw: a leaf of the post, with where it stands. */
internal class ReaderLine(
    val block: ReaderBlock,
    val frames: List<Frame>,
    /** The list markers this line begins with: the item's own, and those of the items it is the first line of. */
    val markers: Map<Frame, String>,
    /** Space above, in ems of the body text; margins already collapsed as a browser does. */
    val gap: Float,
    /** The places in the post that begin here. */
    val anchors: List<String>,
    /** For a table, which of its rows [block] is. */
    val table: TablePart? = null,
)

/** Some of the rows of [frame]'s table, or all of them. */
internal class TablePart(val frame: TableFrame, val first: Boolean, val last: Boolean)

/** The [ReaderLine]s of a post's blocks. [above] is the space kept above the first, unless its own is larger. */
internal fun readerLines(blocks: List<ReaderBlock>, above: Float = 0f): List<ReaderLine> =
    LineBuilder(above).also { it.blocks(blocks, emptyList(), tight = false) }.finish()

private class LineBuilder(private var margin: Float) {
    private val lines = mutableListOf<ReaderLine>()
    private var anchors = mutableListOf<String>()
    private var markers = mutableMapOf<Frame, String>()

    /** Space wanted here; neighbours' margins overlap, so the larger one counts. */
    private fun space(ems: Float) { margin = maxOf(margin, ems) }

    fun blocks(blocks: List<ReaderBlock>, frames: List<Frame>, tight: Boolean) {
        for (b in blocks) block(b, frames, tight)
    }

    private fun block(b: ReaderBlock, frames: List<Frame>, tight: Boolean) {
        when (b) {
            is ReaderBlock.Anchor -> anchors += b.id
            is ReaderBlock.ListBlock -> {
                val nested = frames.any { it is Frame.Indent }
                if (!nested) space(1f)
                for (item in b.items) item(item, frames, tight = !b.spaced)
                if (!nested) space(1f)
            }
            is ReaderBlock.Quote -> {
                space(1.2f)
                blocks(b.blocks, frames + Frame.Bar(), tight = false)
                space(1.2f)
            }
            is ReaderBlock.Table -> {
                space(1.2f)
                table(b, frames)
                space(1.2f)
            }
            else -> {
                val m = when (b) {
                    is ReaderBlock.Paragraph -> if (b.caption) 0.45f else if (tight) 0f else 1f
                    is ReaderBlock.Heading -> headingMargin(b.level)
                    is ReaderBlock.Rule -> 2f
                    is ReaderBlock.Code -> 1f
                    else -> 1.2f
                }
                // Inside a tight list the browser puts no space between an item's own line and the next item's
                space(m)
                line(b, frames)
                space(m)
            }
        }
    }

    private fun item(item: ListItem, frames: List<Frame>, tight: Boolean) {
        val indent = Frame.Indent()
        item.marker?.let { markers[indent] = it }
        val before = lines.size
        blocks(item.blocks, frames + indent, tight)
        // An empty item still shows its number
        if (lines.size == before && item.marker != null) line(ReaderBlock.Paragraph(RichText(emptyList())), frames + indent)
    }

    /** A long table is a line for every so many of its rows, with nothing between them. */
    private fun table(t: ReaderBlock.Table, frames: List<Frame>) {
        val frame = TableFrame(t)
        val parts = if (t.rows.size <= TABLE_PART * 2) listOf(t.rows.indices) else frame.grid.parts(t.rows.size, TABLE_PART)
        parts.forEachIndexed { i, rows ->
            val part = if (parts.size == 1) t else ReaderBlock.Table(t.rows.slice(rows), t.caption.takeIf { i == 0 })
            line(part, frames, TablePart(frame, first = i == 0, last = i == parts.lastIndex))
        }
    }

    private fun line(b: ReaderBlock, frames: List<Frame>, table: TablePart? = null) {
        lines += ReaderLine(b, frames, markers, margin, anchors, table)
        margin = 0f
        markers = mutableMapOf()
        anchors = mutableListOf()
    }

    fun finish(): List<ReaderLine> {
        val last = lines.lastOrNull()
        // A place at the very end of the post is its last line
        if (anchors.isNotEmpty() && last != null) {
            lines[lines.lastIndex] = ReaderLine(last.block, last.frames, last.markers, last.gap, last.anchors + anchors, last.table)
        }
        return lines
    }
}

/** Every id whose place is in this line: before it, or inside its table or box. */
internal fun ReaderLine.places(): List<String> = anchors + placesIn(block)

internal fun placesIn(b: ReaderBlock): List<String> = when (b) {
    is ReaderBlock.Anchor -> listOf(b.id)
    is ReaderBlock.Details -> b.blocks.flatMap(::placesIn)
    is ReaderBlock.Table -> b.rows.flatMap { r -> r.cells.flatMap { c -> c.blocks.flatMap(::placesIn) } }
    is ReaderBlock.Quote -> b.blocks.flatMap(::placesIn)
    is ReaderBlock.ListBlock -> b.items.flatMap { i -> i.blocks.flatMap(::placesIn) }
    else -> emptyList()
}

/** A heading's size, in ems of the body text, and its margin, as browsers set them. */
internal fun headingSize(level: Int): Float = when (level) { 1 -> 2f; 2 -> 1.5f; 3 -> 1.17f; 4 -> 1f; 5 -> 0.83f; else -> 0.67f }

private fun headingMargin(level: Int): Float = when (level) { 1 -> 1.34f; 2 -> 1.25f; 3 -> 1.17f; 4 -> 1.33f; 5 -> 1.39f; else -> 1.56f }
