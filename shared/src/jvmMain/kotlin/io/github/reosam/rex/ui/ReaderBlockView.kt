package io.github.reosam.rex.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.reosam.rex.article.Inline
import io.github.reosam.rex.article.InlineStyle
import io.github.reosam.rex.article.ReaderBlock
import io.github.reosam.rex.article.RichText

/** The post's look, from the theme and the `Aa` panel; the numbers are the phone's stylesheet's (readerCss). */
@Immutable
internal data class ReaderLook(val colors: ReaderColors, val text: TextOptions) {
    val ink = color(colors.text)
    val muted = color(colors.muted)
    val link = color(colors.link)
    val rule = color(colors.rule)
    val size: Int = text.sizePx

    val lineHeight: Dp get() = ems(text.lineHeight.toFloatOrNull() ?: 1.6f)

    /** An em of the body text. */
    fun ems(n: Float): Dp = (n * size).dp

    val body = TextStyle(
        color = ink,
        fontFamily = ReaderFonts.of(text.font),
        fontSize = size.sp,
        lineHeight = (text.lineHeight.toFloatOrNull() ?: 1.6f).em,
        // As a browser spreads a line's height: half above the letters, half below, on every line
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        // Each paragraph runs the way its own first letters do: an Urdu one from the right
        textDirection = TextDirection.Content,
    )

    /** Rex's own words and the title, in the computer's plain font. */
    fun plain(ems: Float, lineHeight: Float, color: Color = ink) =
        body.copy(fontFamily = ReaderFonts.plain, fontSize = (ems * size).sp, lineHeight = lineHeight.em, color = color)

    private fun color(hex: String) = Color(0xFF000000 or hex.removePrefix("#").toLong(16))
}

/** The widest the text gets, however wide the window: 40 ems as on the phone, at most this. */
internal val READER_COLUMN = 680.dp

internal fun ReaderLook.columnWidth(): Dp = minOf(ems(40f), READER_COLUMN)

/** How far a list's items are set in, and a quote's text from its bar's left edge. */
private val INDENT = 40.dp
private val BAR = 3.dp

private fun Frame.width(look: ReaderLook): Dp = when (this) {
    is Frame.Bar -> BAR + look.ems(1f)
    is Frame.Indent -> INDENT
}

/**
 * One line of the post in a column [width] wide: its frames' bars and markers, then its block. [previous] is
 * the line above, so that a quote's bar runs on through the space between two of its lines.
 */
@Composable
internal fun ReaderLineView(line: ReaderLine, previous: ReaderLine?, look: ReaderLook, width: Dp, open: (String) -> Unit) {
    val indent = line.frames.fold(0.dp) { sum, f -> sum + f.width(look) }
    val gap = look.ems(line.gap)
    Box(
        Modifier.width(width).drawBehind {
            var x = 0f
            for (frame in line.frames) {
                if (frame is Frame.Bar) {
                    val top = if (previous != null && frame in previous.frames) 0f else gap.toPx()
                    drawRect(look.rule, Offset(x, top), Size(BAR.toPx(), size.height - top))
                }
                x += frame.width(look).toPx()
            }
        }.padding(top = gap),
    ) {
        var left = 0.dp
        for (frame in line.frames) {
            line.markers[frame]?.let { marker ->
                // As on a page, a marker isn't part of the text one selects and copies
                DisableSelection {
                    Text(
                        marker, style = look.body, softWrap = false,
                        modifier = Modifier.padding(start = left).width(INDENT - 8.dp).wrapContentWidth(Alignment.End, unbounded = true),
                    )
                }
            }
            left += frame.width(look)
        }
        Box(Modifier.padding(start = indent).fillMaxWidth()) {
            BlockView(line.block, look, width - indent, muted = line.frames.any { it is Frame.Bar }, open)
        }
    }
}

/** Blocks in a column of their own, laid out whole: inside a cell, a box or a note. */
@Composable
internal fun BlockColumn(blocks: List<ReaderBlock>, look: ReaderLook, width: Dp, open: (String) -> Unit, modifier: Modifier = Modifier) {
    val lines = remember(blocks) { readerLines(blocks).let { l -> l.mapIndexed { i, it -> if (i == 0) ReaderLine(it.block, it.frames, it.markers, 0f, it.anchors) else it } } }
    Column(modifier) {
        lines.forEachIndexed { i, line -> ReaderLineView(line, lines.getOrNull(i - 1), look, width, open) }
    }
}

@Composable
private fun BlockView(block: ReaderBlock, look: ReaderLook, width: Dp, muted: Boolean, open: (String) -> Unit) {
    val color = if (muted) look.muted else look.ink
    when (block) {
        is ReaderBlock.Paragraph ->
            // The whole width, so that a paragraph running from the right starts at the right
            if (block.caption) Rich(block.text, look, captionStyle(look), open, Modifier.fillMaxWidth(), width = width)
            else Rich(block.text, look, look.body.copy(color = color), open, Modifier.fillMaxWidth().testTag("paragraph"), width = width)
        is ReaderBlock.Heading -> Rich(
            block.text, look,
            look.body.copy(color = color, fontWeight = FontWeight.Bold, fontSize = (headingSize(block.level) * look.size).sp, lineHeight = 1.3.em),
            open, Modifier.fillMaxWidth().testTag("heading").semantics { heading() }, width = width,
        )
        is ReaderBlock.Code -> CodeView(block, look, open)
        is ReaderBlock.Rule -> Box(Modifier.fillMaxWidth().height(1.dp).background(look.rule))
        is ReaderBlock.Formula -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.horizontalScroll(rememberScrollState())) {
                Rich(RichText(block.formula.shown), look, look.body.copy(color = color), open, Modifier.testTag("formula"), wrap = false)
            }
        }
        is ReaderBlock.Image -> PictureView(block, look, width, open)
        is ReaderBlock.Table -> TableView(block, look, width, open)
        is ReaderBlock.Details -> DetailsView(block, look, width, open)
        is ReaderBlock.EmbedCard -> EmbedView(block, look, open)
        // Never lines of their own (readerLines); drawn whole if they ever were
        is ReaderBlock.ListBlock, is ReaderBlock.Quote -> BlockColumn(listOf(block), look, width, open)
        is ReaderBlock.Anchor -> {}
    }
}

internal fun captionStyle(look: ReaderLook) = look.body.copy(color = look.muted, fontSize = (0.85f * look.size).sp, lineHeight = 1.4.em)

/** Text with its emphasis, links and pictures, the largest of them [width] wide. */
@Composable
internal fun Rich(
    text: RichText, look: ReaderLook, style: TextStyle, open: (String) -> Unit, modifier: Modifier = Modifier,
    wrap: Boolean = true, width: Dp = READER_COLUMN,
) {
    val pictures = inlinePictures(text, look, width, open)
    val here = pictures.map { it != null }
    val shown = remember(text, look, open, here) { annotated(text, look, here, open) }
    val content = pictures.withIndex().mapNotNull { (i, p) -> p?.let { pictureId(i) to it } }.toMap()
    Text(shown, style = style, modifier = modifier, softWrap = wrap, inlineContent = content)
}

private fun pictureId(i: Int) = "picture$i"

/** [text] as Compose has it. [here] says which of its pictures, in order, are drawn; the others are their descriptions. */
internal fun annotated(text: RichText, look: ReaderLook, here: List<Boolean>, open: (String) -> Unit): AnnotatedString = buildAnnotatedString {
    var picture = 0
    fun run(r: Inline.Run) {
        val s = spanFor(r.style, look)
        if (s == null) append(r.text) else withStyle(s) { append(r.text) }
    }
    fun part(p: Inline) {
        when (p) {
            is Inline.Run -> run(p)
            is Inline.LineBreak -> append('\n')
            is Inline.Math -> p.formula.shown.forEach(::run)
            is Inline.Picture -> {
                val i = picture++
                val alt = p.image.alt.ifEmpty { "[picture]" }
                // Copied, a picture is its description
                if (here.getOrElse(i) { false }) appendInlineContent(pictureId(i), alt)
                else withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(alt) }
            }
        }
    }
    // A picture that is drawn is clicked itself, and has no line under it
    var seen = 0
    val links = text.parts.map { if (it is Inline.Picture && here.getOrElse(seen++) { false }) null else it.link }
    var i = 0
    while (i < text.parts.size) {
        // One link however many styles its words have, so it lights up and is found as one
        val link = links[i]
        val from = i
        while (i < text.parts.size && links[i] == link) i++
        val parts = text.parts.subList(from, i)
        if (link == null) parts.forEach(::part)
        else withLink(
            LinkAnnotation.Clickable(link, TextLinkStyles(SpanStyle(color = look.link, textDecoration = TextDecoration.Underline))) { open(link) },
        ) { parts.forEach(::part) }
    }
}

private fun spanFor(s: InlineStyle, look: ReaderLook): SpanStyle? {
    if (s == InlineStyle()) return null
    var size = 1f
    if (s.code) size *= 0.9f
    if (s.small) size *= 0.83f
    if (s.script != 0) size *= 0.75f
    val lines = listOfNotNull(TextDecoration.Underline.takeIf { s.underline }, TextDecoration.LineThrough.takeIf { s.strike })
    return SpanStyle(
        color = if (s.mark) Color.Black else Color.Unspecified,
        background = if (s.mark) Color(0xFFFFEB6B) else Color.Unspecified,
        fontSize = if (size == 1f) androidx.compose.ui.unit.TextUnit.Unspecified else size.em,
        fontWeight = if (s.bold) FontWeight.Bold else null,
        fontStyle = if (s.italic) FontStyle.Italic else null,
        fontFamily = if (s.code) ReaderFonts.code else null,
        // A third up is as high as a raised figure goes without pushing its line down from the one above
        baselineShift = when (s.script) { 1 -> BaselineShift(0.33f); -1 -> BaselineShift(-0.1f); else -> null },
        textDecoration = if (lines.isEmpty()) null else TextDecoration.combine(lines),
    )
}

/** Preformatted text on a shaded ground, scrolling sideways rather than breaking its lines. */
@Composable
private fun CodeView(block: ReaderBlock.Code, look: ReaderLook, open: (String) -> Unit) {
    val text = remember(block) { codeLines(block.text) }
    Box(
        Modifier.fillMaxWidth().background(look.rule, RoundedCornerShape(6.dp))
            .horizontalScroll(rememberScrollState()).padding(look.ems(0.68f)).testTag("codeBlock"),
    ) {
        Rich(text, look, look.body.copy(fontFamily = ReaderFonts.code, fontSize = (0.85f * look.size).sp, lineHeight = 1.45.em,
            textDirection = TextDirection.Ltr), open, wrap = false)
    }
}

/** [text] ready to draw: no empty line at its ends, tabs as spaces, and the code font's own size throughout. */
private fun codeLines(text: RichText): RichText {
    val parts = text.parts.map { p ->
        if (p is Inline.Run) p.copy(text = p.text.replace("\t", "    "), style = p.style.copy(code = false)) else p
    }.toMutableList()
    (parts.firstOrNull() as? Inline.Run)?.let { parts[0] = it.copy(text = it.text.trimStart('\n')) }
    (parts.lastOrNull() as? Inline.Run)?.let { parts[parts.lastIndex] = it.copy(text = it.text.trimEnd()) }
    return RichText(parts)
}

internal fun Modifier.box(look: ReaderLook) = border(BorderStroke(1.dp, look.rule), RoundedCornerShape(8.dp))

internal fun Modifier.opens(link: String, open: (String) -> Unit) =
    clickable { open(link) }.pointerHoverIcon(PointerIcon.Hand)

/** A player's card: the box that opens the video or the sound where it plays. */
@Composable
private fun EmbedView(card: ReaderBlock.EmbedCard, look: ReaderLook, open: (String) -> Unit) {
    Text(
        "\u2197\u00A0${card.label}",
        style = look.plain(0.85f, 1.3f).copy(fontWeight = FontWeight.Medium),
        modifier = Modifier.fillMaxWidth().box(look).opens(card.link, open)
            .padding(horizontal = look.ems(0.9f), vertical = look.ems(0.7f)).testTag("embedCard"),
    )
}

/** An expandable box, always open until Part 2 lets it close. */
@Composable
private fun DetailsView(d: ReaderBlock.Details, look: ReaderLook, width: Dp, open: (String) -> Unit) {
    val side = look.ems(0.9f)
    Column(Modifier.fillMaxWidth().box(look).padding(horizontal = side, vertical = look.ems(0.55f)).testTag("details")) {
        Rich(d.summary, look, look.body.copy(fontWeight = FontWeight.SemiBold), open)
        if (d.blocks.isNotEmpty()) BlockColumn(d.blocks, look, width - side * 2, open, Modifier.padding(top = look.ems(0.5f)))
    }
}

/**
 * A table, plainly, until Part 2: every column as wide as the next, scrolling sideways when they don't fit
 * the text's width.
 */
@Composable
private fun TableView(table: ReaderBlock.Table, look: ReaderLook, width: Dp, open: (String) -> Unit) {
    val grid = remember(table) { TableGrid(table) }
    val column = maxOf(width / grid.columns, look.ems(8f))
    Column(Modifier.fillMaxWidth()) {
        table.caption?.let { Rich(it, look, captionStyle(look), open, Modifier.padding(bottom = look.ems(0.4f))) }
        Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("table")) {
            grid.rows.forEachIndexed { r, row ->
                if (r > 0) {
                    val head = table.rows[r - 1].header
                    Box(Modifier.width(column * grid.columns).height(if (head) 2.dp else 1.dp).background(if (head) look.muted else look.rule))
                }
                Row(Modifier.widthIn(min = column * grid.columns), horizontalArrangement = Arrangement.Start) {
                    var at = 0
                    for ((col, cell) in row) {
                        if (col > at) Spacer(Modifier.width(column * (col - at)))
                        val side = look.ems(0.6f)
                        val w = column * cell.columns.coerceAtMost(grid.columns - col)
                        BlockColumn(cell.blocks, look, w - side * 2, open, Modifier.width(w).padding(horizontal = side, vertical = look.ems(0.35f)))
                        at = col + cell.columns.coerceAtMost(grid.columns - col)
                    }
                }
            }
        }
    }
}

/** Which column each cell starts in, once cells that span columns and rows have taken theirs. */
internal class TableGrid(table: ReaderBlock.Table) {
    val rows: List<List<Pair<Int, io.github.reosam.rex.article.TableCell>>>
    val columns: Int

    init {
        val taken = mutableMapOf<Int, Int>() // column → rows still covered from above
        var widest = 1
        rows = table.rows.map { row ->
            val covered = taken.filterValues { it > 0 }.keys.toSet()
            for (c in covered) taken[c] = taken.getValue(c) - 1
            var at = 0
            row.cells.map { cell ->
                while (at in covered) at++
                val start = at
                for (c in start until start + cell.columns) if (cell.rows > 1) taken[c] = maxOf(taken[c] ?: 0, cell.rows - 1)
                at += cell.columns
                start to cell
            }.also { widest = maxOf(widest, at) }
        }
        columns = widest
    }
}
