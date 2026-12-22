package io.github.reosam.rex.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import io.github.reosam.rex.article.Inline
import io.github.reosam.rex.article.ReaderBlock
import io.github.reosam.rex.article.RichText
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.time.Duration.Companion.milliseconds

// The reading position on the desktop (M9 Part 3). It is the phone's: how far the post is scrolled, out of as
// far as it goes, 0 to 1. A list that lays out only what is near the window can't measure that, but it means the
// same as this: at 0.3, what is three tenths of the way through the post stands three tenths of the way down the
// window. How far through the post something is goes by how tall each line would be on a page, reckoned from its
// words and pictures alone. So the place is found again exactly, whatever the window's size and the text's are
// by then.

/** The share of the post each item of its list takes up, from [heights], reckoned in ems. */
internal class ReaderPlaces(heights: List<Float>) {
    private val above = DoubleArray(heights.size + 1).also { a -> heights.forEachIndexed { i, h -> a[i + 1] = a[i] + if (h.isFinite()) maxOf(h, 0.1f) else 1f } }
    private val total get() = above.last()

    /** The item that is [fraction] of the way through the post, and how far down that item, 0 to 1. */
    fun at(fraction: Double): Pair<Int, Double> {
        val place = fraction.coerceIn(0.0, 1.0) * total
        val item = (above.indexOfLast { it <= place }).coerceIn(0, above.size - 2)
        return item to ((place - above[item]) / (above[item + 1] - above[item])).coerceIn(0.0, 1.0)
    }

    /** How far through the post the place [y] pixels below the window's top is, 0 to 1. */
    private fun through(y: Double, items: List<LazyListItemInfo>, windowTop: Int): Double {
        val item = items.lastOrNull { it.offset - windowTop <= y } ?: return above[items.first().index] / total
        val down = if (item.size <= 0) 1.0 else ((y - (item.offset - windowTop)) / item.size).coerceIn(0.0, 1.0)
        return (above[item.index] + down * (above[item.index + 1] - above[item.index])) / total
    }

    /** Where [list] is, 0 to 1; null before it has been laid out. A post that fits the window is at 0. */
    fun fraction(list: LazyListState): Double? {
        val info = list.layoutInfo
        val items = info.visibleItemsInfo
        if (items.isEmpty()) return null
        if (!list.canScrollBackward) return 0.0
        if (!list.canScrollForward) return 1.0
        val height = info.viewportEndOffset - info.viewportStartOffset
        var low = 0.0
        var high = 1.0
        repeat(HALVINGS) {
            val middle = (low + high) / 2
            if (through(middle * height, items, info.viewportStartOffset) > middle) low = middle else high = middle
        }
        return (low + high) / 2
    }

    /** Scrolls [list], once it is laid out, to [fraction]. */
    suspend fun show(list: LazyListState, fraction: Double) {
        val last = list.layoutInfo.totalItemsCount - 1
        if (last < 0) return
        if (fraction <= 0.0) return list.scrollToItem(0)
        if (fraction >= 1.0) return list.scrollToItem(last, PAST_THE_END)
        val (index, down) = at(fraction)
        if (list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
        // Again if what came into the window on the way changed anything
        repeat(3) {
            val info = list.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return
            val wanted = fraction * (info.viewportEndOffset - info.viewportStartOffset) - down * item.size
            val off = (item.offset - info.viewportStartOffset - wanted).toFloat()
            if (abs(off) < 0.5f || list.scrollBy(off) == 0f) return
        }
    }

    private companion object {
        /** To well under a pixel of the longest post. */
        const val HALVINGS = 40
        const val PAST_THE_END = 1_000_000
    }
}

/**
 * Keeps the post at one place while what is in the window changes height: pictures arriving above it, or the text
 * set anew. The reader's first key, click or turn of the wheel ends it.
 */
internal class PlaceKeeper(private val places: ReaderPlaces, private val list: LazyListState, first: Double?) {
    /** The place it is keeping; null once the reader moves about. */
    var aim: Double? = first?.takeIf { it > 0 }
        private set
    private var keeping: Job? = null

    /** Where the post is, or is about to be. */
    fun here(): Double? = aim ?: Snapshot.withoutReadObservation { places.fraction(list) }

    fun letGo() {
        aim = null
        keeping?.cancel()
    }

    /** Shows [fraction], calls [shown], and stays there for a while. */
    suspend fun keep(fraction: Double, shown: () -> Unit = {}) {
        keeping?.cancel()
        keeping = currentCoroutineContext()[Job]
        aim = fraction
        try {
            places.show(list, fraction)
            shown()
            withTimeoutOrNull(KEEP_MS.milliseconds) {
                snapshotFlow { list.layoutInfo.let { i -> i.viewportSize to i.visibleItemsInfo.map { it.index to it.size } } }
                    .collect { places.show(list, fraction) }
            }
        } finally {
            if (keeping == currentCoroutineContext()[Job]) aim = null
        }
    }

    private companion object {
        /** As long as the phone goes on finding its place while pictures load. */
        const val KEEP_MS = 6_000
    }
}

/** About how tall [line] is in the reader, in ems, going by its words and what the post says of its pictures. */
internal fun roughHeight(line: ReaderLine): Float {
    val indent = line.frames.size * 2.2f
    return line.gap + roughHeight(line.block, maxOf(COLUMN - indent, 10f))
}

private fun roughHeight(b: ReaderBlock, wide: Float): Float = when (b) {
    is ReaderBlock.Paragraph -> textHeight(b.text, wide, if (b.caption) 0.85f else 1f)
    is ReaderBlock.Heading -> textHeight(b.text, wide, headingSize(b.level))
    is ReaderBlock.Code -> (b.text.plain.trim('\n').count { it == '\n' } + 1) * 1.25f + 1.4f
    is ReaderBlock.Image -> imageHeight(b, wide) + (b.caption?.let { textHeight(it, wide, 0.85f) } ?: 0f)
    is ReaderBlock.Table -> b.rows.sumOf { row ->
        val each = maxOf(wide / maxOf(row.cells.sumOf { it.columns }, 1), 6f)
        ((row.cells.maxOfOrNull { c -> roughHeight(c.blocks, each * c.columns) } ?: LINE) + 0.7f).toDouble()
    }.toFloat()
    is ReaderBlock.Details -> textHeight(b.summary, wide, 1f) + 1f + if (b.open) roughHeight(b.blocks, wide) else 0f
    is ReaderBlock.EmbedCard -> 2.5f + if (b.thumbnail != null) wide * 9 / 16 else 0f
    is ReaderBlock.ListBlock -> b.items.sumOf { roughHeight(it.blocks, wide).toDouble() }.toFloat()
    is ReaderBlock.Quote -> roughHeight(b.blocks, wide)
    is ReaderBlock.Formula -> LINE
    is ReaderBlock.Rule, is ReaderBlock.Anchor -> 0f
}

private fun roughHeight(blocks: List<ReaderBlock>, wide: Float): Float =
    blocks.sumOf { roughHeight(it, wide).toDouble() }.toFloat() + maxOf(blocks.size - 1, 0)

private fun textHeight(t: RichText, wide: Float, size: Float): Float {
    val perLine = wide / (LETTER * size)
    val lines = t.plain.split('\n').sumOf { ceil(it.length / perLine).toInt().coerceAtLeast(1) }
    // A line is as tall as the tallest picture in it
    val picture = t.parts.maxOfOrNull { if (it is Inline.Picture) imageHeight(it.image, wide) else 0f } ?: 0f
    return maxOf((lines - 1) * LINE * size + maxOf(LINE * size, picture), LINE * size)
}

private fun imageHeight(i: ReaderBlock.Image, wide: Float): Float =
    pictureBox(i.width, i.height, own = null, column = wide * PIXELS).height / PIXELS

/** The text's width and a line's height, in ems; an average letter's width; and the pixels in an em. */
private const val COLUMN = 38f
private const val LINE = 1.6f
private const val LETTER = 0.47f
private const val PIXELS = 18f
