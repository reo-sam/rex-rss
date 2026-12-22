package io.github.reosam.rex.article

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode
import io.github.reosam.rex.local.WebAddress

// A post as blocks, for a reader that draws the text itself (the desktop's, M9) rather than handing HTML
// to a web view. The blocks are read from the same rewritten HTML the phones' web views show
// (RewrittenPost), so the cleaning, footnotes, viewer links and player cards are already done. Every word
// of that HTML is in the blocks, in the same order; RealPostsTest checks it over the real posts.

/** One piece of a post, drawn under the one before it. */
sealed interface ReaderBlock {
    /** [caption]: a figure's caption that couldn't go with one picture (a table's, or a gallery's), set small. */
    data class Paragraph(val text: RichText, val caption: Boolean = false) : ReaderBlock

    data class Heading(val level: Int, val text: RichText) : ReaderBlock

    /** [spaced]: its items are paragraphs with space between them, as written with `<p>`, not single lines. */
    data class ListBlock(val ordered: Boolean, val items: List<ListItem>, val spaced: Boolean = false) : ReaderBlock

    data class Quote(val blocks: List<ReaderBlock>) : ReaderBlock

    /** Preformatted text, its spaces and line breaks as written; links and emphasis inside are kept. */
    data class Code(val text: RichText) : ReaderBlock

    data object Rule : ReaderBlock

    /**
     * A picture on its own line. [src] is what the page shows, empty when the post gives no address; [link]
     * is where a click goes: a `rex-image:` address (the viewer, with the largest version) or the page the
     * picture links to. [width] and [height] are what the post says, in CSS pixels. [sources] are the other
     * sizes the post offers it in (its `srcset`), for [sourceFor] to choose from.
     */
    data class Image(
        val src: String,
        val alt: String,
        val caption: RichText? = null,
        val width: Int? = null,
        val height: Int? = null,
        val link: String? = null,
        val sources: List<PictureSource> = emptyList(),
    ) : ReaderBlock

    /** A table; [caption] is its own `<caption>`, drawn above it. */
    data class Table(val rows: List<TableRow>, val caption: RichText? = null) : ReaderBlock

    /** An expandable box: [summary] always shows, [blocks] when it's open; [open] is how the post has it. */
    data class Details(val summary: RichText, val blocks: List<ReaderBlock>, val open: Boolean = false) : ReaderBlock

    /**
     * What the rewriting made of a player: a box that opens [link] outside Rex. [kind] is "video", "audio" or
     * "other". Sound and video files in the post are cards too, with a [label] of Rex's own ([ownLabel]).
     */
    data class EmbedCard(
        val link: String,
        val label: String,
        val thumbnail: String? = null,
        val kind: String = "other",
        val ownLabel: Boolean = false,
    ) : ReaderBlock

    /** A formula set on its own line. */
    data class Formula(val formula: MathText) : ReaderBlock

    /** A place links in the post can go to: whatever comes next. */
    data class Anchor(val id: String) : ReaderBlock
}

/** One of the sizes a picture comes in: so many pixels [width], or so many of them to a CSS pixel ([density]). */
data class PictureSource(val url: String, val width: Int? = null, val density: Double? = null)

/**
 * The address to load for a picture drawn [px] pixels wide on a screen with [density] pixels to a CSS pixel,
 * as a browser chooses: the smallest that fills them, or else the largest there is.
 */
fun ReaderBlock.Image.sourceFor(px: Int, density: Float): PictureSource {
    val wanted = width?.let { (it * density).toInt().coerceAtMost(px) } ?: px
    val sized = sources.filter { it.width != null }.sortedBy { it.width }
    if (sized.isNotEmpty()) return sized.firstOrNull { it.width!! >= wanted } ?: sized.last()
    val plain = PictureSource(src)
    val dense = (sources + listOf(plain).filter { usable(src) }).sortedBy { it.density ?: 1.0 }
    return dense.firstOrNull { (it.density ?: 1.0) >= density } ?: dense.lastOrNull() ?: plain
}

/** Not an inline stand-in some pages have until their script puts the picture there. */
private fun usable(src: String) = src.isNotEmpty() && !src.startsWith("data:", ignoreCase = true)

/** An item of a list; [marker] is what stands before it ("•", "3.", "b."), null for none. */
data class ListItem(val marker: String?, val blocks: List<ReaderBlock>)

/** A table's row; [header] when it heads the table. */
data class TableRow(val cells: List<TableCell>, val header: Boolean = false)

/** A cell: usually one paragraph, but a post may put anything in it. */
data class TableCell(val blocks: List<ReaderBlock>, val header: Boolean = false, val columns: Int = 1, val rows: Int = 1)

/** A formula: [text] is every character the post has for it, [shown] the formula written on one line. */
data class MathText(val text: String, val shown: List<Inline.Run>)

/** Text with its emphasis, links, pictures and formulas, spaces already collapsed as a browser does. */
data class RichText(val parts: List<Inline>) {
    val isEmpty: Boolean get() = parts.isEmpty()

    /** The post's own words here. */
    val plain: String get() = buildString {
        for (p in parts) when (p) {
            is Inline.Run -> if (!p.added) append(p.text)
            is Inline.LineBreak -> append('\n')
            is Inline.Math -> append(p.formula.text)
            is Inline.Picture -> {}
        }
    }
}

/** A stretch of a [RichText]. [link] is an address [io.github.reosam.rex.ui.routeReaderLink] understands. */
sealed interface Inline {
    val link: String?

    /** Text in one style. [added]: characters the page shows but the post doesn't write, like the marks round a `<q>`. */
    data class Run(val text: String, val style: InlineStyle = InlineStyle(), override val link: String? = null, val added: Boolean = false) : Inline

    data object LineBreak : Inline { override val link: String? get() = null }

    /** A formula within a sentence. */
    data class Math(val formula: MathText, override val link: String? = null) : Inline

    /** A small picture within a sentence: an emoji, or a formula sent as a picture. */
    data class Picture(val image: ReaderBlock.Image) : Inline { override val link: String? get() = image.link }
}

/** How a run of text is set; [script] is 1 for superscript, -1 for subscript. */
data class InlineStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val strike: Boolean = false,
    val underline: Boolean = false,
    val mark: Boolean = false,
    val small: Boolean = false,
    val script: Int = 0,
)

/**
 * The blocks of [html], a rewritten post's body or one of its notes. [baseUrl] is the post's address.
 * Never throws: HTML the parser can't take becomes one paragraph of its text.
 */
fun readerBlocks(html: String, baseUrl: String): List<ReaderBlock> =
    try {
        parseReaderBlocks(html, baseUrl)
    } catch (e: Throwable) {
        val text = runCatching { Ksoup.parseBodyFragment(html).body().text() }.getOrDefault("")
        if (text.isBlank()) emptyList() else listOf(ReaderBlock.Paragraph(RichText(listOf(Inline.Run(text)))))
    }

/** The same, throwing what the parsing throws; for tests. */
internal fun parseReaderBlocks(html: String, baseUrl: String): List<ReaderBlock> {
    val body = Ksoup.parseBodyFragment(html, baseUrl).body()
    val ids = buildSet {
        for (e in body.select("[id]")) add(e.id())
        for (e in body.select("a[name]")) add(e.attr("name"))
    }
    val flow = Flow()
    BlockParser(baseUrl, ids).children(body, flow, Context())
    return flow.finish()
}

/** The post's own words in these blocks, in order, a line break between blocks. */
fun List<ReaderBlock>.plainText(): String = buildString { appendPlain(this@plainText) }

private fun StringBuilder.appendPlain(blocks: List<ReaderBlock>) {
    for (b in blocks) {
        when (b) {
            is ReaderBlock.Paragraph -> append(b.text.plain)
            is ReaderBlock.Heading -> append(b.text.plain)
            is ReaderBlock.ListBlock -> for (item in b.items) appendPlain(item.blocks)
            is ReaderBlock.Quote -> appendPlain(b.blocks)
            is ReaderBlock.Code -> append(b.text.plain)
            is ReaderBlock.Image -> b.caption?.let { append(it.plain) }
            is ReaderBlock.Table -> {
                b.caption?.let { append(it.plain).append('\n') }
                for (row in b.rows) for (cell in row.cells) appendPlain(cell.blocks)
            }
            is ReaderBlock.Details -> { append(b.summary.plain).append('\n'); appendPlain(b.blocks) }
            is ReaderBlock.EmbedCard -> if (!b.ownLabel) append(b.label)
            is ReaderBlock.Formula -> append(b.formula.text)
            is ReaderBlock.Rule, is ReaderBlock.Anchor -> {}
        }
        append('\n')
    }
}

// --- Parsing --------------------------------------------------------------------------------------

/** What the elements around a piece of text make of it. */
private data class Context(
    val style: InlineStyle = InlineStyle(),
    val link: String? = null,
    /** Inside `<pre>`: spaces and line breaks stay. */
    val pre: Boolean = false,
    /** How many unordered lists are around: the bullet changes with it. */
    val bullets: Int = 0,
    /** How many elements deep this is. */
    val depth: Int = 0,
)

/** Elements nested deeper than this give only their text: no page needs them, and each level takes stack. */
private const val DEEPEST = 250

private val HTML_SPACE = charArrayOf(' ', '\t', '\n', '\r', '\u000C')

private fun Char.isHtmlSpace() = this in HTML_SPACE

/** Elements that start and end a block and otherwise only hold others. */
private val CONTAINERS = setOf(
    "p", "div", "section", "article", "aside", "header", "footer", "main", "nav", "address", "center", "figure",
    "figcaption", "summary", "caption", "li", "dt", "tbody", "thead", "tfoot", "tr", "td", "th",
)

private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

/** A picture this small in either direction is a counting pixel, not something to see. */
private const val PIXEL = 2

/** Kinds of picture not every reader can draw. */
private val RARE_KINDS = setOf("image/avif", "image/heic", "image/heif", "image/jxl")

/** A picture at most this tall or wide, in CSS pixels, sits in its sentence as on the page. */
private const val INLINE_PICTURE = 48

/**
 * Collects the blocks of one place that holds blocks (the post, a list item, a quote, a cell). Text gathers
 * in [parts] until something ends the paragraph; [paragraph] makes the block it becomes.
 */
private class Flow(private val paragraph: (RichText) -> ReaderBlock = { ReaderBlock.Paragraph(it) }) {
    val blocks = mutableListOf<ReaderBlock>()
    private val parts = mutableListOf<Inline>()
    /** Places inside the paragraph being gathered; they go just before it. */
    private val anchors = mutableListOf<String>()
    /** A collapsed space waits here for a word after it, so none is left at the end of a line. */
    private var space: Inline.Run? = null

    fun text(s: String, c: Context) {
        if (c.pre) { add(Inline.Run(s.replace("\r\n", "\n").replace('\r', '\n'), c.style, c.link)); return }
        var i = 0
        while (i < s.length) {
            val start = i
            if (s[i].isHtmlSpace()) {
                while (i < s.length && s[i].isHtmlSpace()) i++
                if (space == null) space = Inline.Run(" ", c.style, c.link)
            } else {
                while (i < s.length && !s[i].isHtmlSpace()) i++
                add(Inline.Run(s.substring(start, i), c.style, c.link))
            }
        }
    }

    /** Adds something that shows, after the space waiting before it. */
    fun add(part: Inline) {
        val waiting = space
        space = null
        if (waiting != null && parts.isNotEmpty() && parts.last() !is Inline.LineBreak) append(waiting)
        append(part)
    }

    private fun append(part: Inline) {
        val last = parts.lastOrNull()
        if (part is Inline.Run && last is Inline.Run && last.style == part.style && last.link == part.link && last.added == part.added) {
            parts[parts.lastIndex] = last.copy(text = last.text + part.text)
        } else parts += part
    }

    fun lineBreak() {
        space = null
        if (parts.lastOrNull() is Inline.LineBreak) {
            // Two in a row leave an empty line, which is how some posts write a new paragraph
            flush()
        } else if (parts.isNotEmpty()) parts += Inline.LineBreak
    }

    /** In preformatted text: what follows starts on a line of its own. */
    fun newLine() {
        val last = parts.lastOrNull() as? Inline.Run ?: return
        if (!last.text.endsWith('\n')) append(last.copy(text = "\n"))
    }

    /** A place inside a line of text. */
    fun anchor(id: String) { anchors += id }

    /** Ends the paragraph being gathered, if any. */
    fun flush() {
        for (id in anchors) blocks += ReaderBlock.Anchor(id)
        anchors.clear()
        space = null
        while (parts.lastOrNull() is Inline.LineBreak) parts.removeAt(parts.lastIndex)
        if (parts.isEmpty()) return
        // Small pictures with no words beside them are pictures on their own
        val text = parts.filter { it !is Inline.LineBreak && (it as? Inline.Run)?.text?.isBlank() != true }
        if (text.all { it is Inline.Picture }) text.forEach { blocks += (it as Inline.Picture).image }
        else blocks += paragraph(RichText(parts.toList()))
        parts.clear()
    }

    fun block(b: ReaderBlock) { flush(); blocks += b }

    fun finish(): List<ReaderBlock> { flush(); return blocks.toList() }
}

/** The text of blocks that hold only text (a summary, a caption), run together with line breaks. */
private fun List<ReaderBlock>.asText(): RichText {
    val out = mutableListOf<Inline>()
    for (b in this) {
        val text = when (b) {
            is ReaderBlock.Paragraph -> b.text.parts
            is ReaderBlock.Heading -> b.text.parts
            is ReaderBlock.Code -> b.text.parts
            is ReaderBlock.Image -> listOf(Inline.Picture(b.copy(caption = null))) +
                b.caption?.let { listOf(Inline.LineBreak) + it.parts }.orEmpty()
            is ReaderBlock.Formula -> listOf(Inline.Math(b.formula))
            is ReaderBlock.Anchor, is ReaderBlock.Rule -> continue
            // Anything bigger keeps at least its words
            else -> listOf(b).plainText().trim().takeIf { it.isNotEmpty() }?.let { listOf(Inline.Run(it)) } ?: continue
        }
        if (out.isNotEmpty()) out += Inline.LineBreak
        out += text
    }
    return RichText(out)
}

private class BlockParser(private val baseUrl: String, private val ids: Set<String>) {

    fun children(e: Element, flow: Flow, c: Context) {
        if (c.depth > DEEPEST) { flow.text(e.text(), c); return }
        val deeper = c.copy(depth = c.depth + 1)
        for (n in e.childNodes()) node(n, flow, deeper)
    }

    private fun node(n: Node, flow: Flow, c: Context) {
        when (n) {
            is TextNode -> flow.text(n.getWholeText(), c)
            is Element -> element(n, flow, c)
        }
    }

    /** A new holder of blocks inside this one. A link around it (`<a><div>…`) carries on inside. */
    private fun inside(e: Element, c: Context, paragraph: (RichText) -> ReaderBlock = { ReaderBlock.Paragraph(it) }): List<ReaderBlock> {
        val flow = Flow(paragraph)
        children(e, flow, c)
        return flow.finish()
    }

    private fun element(e: Element, flow: Flow, c: Context) {
        val tag = e.tagName().lowercase()
        if (c.pre && (tag in CONTAINERS || tag in HEADINGS || tag == "ul" || tag == "ol" || tag == "blockquote")) {
            // A line per element, as some code listings have it
            mark(e, flow)
            flow.newLine(); children(e, flow, c); flow.newLine()
            return
        }
        when (tag) {
            in HEADINGS -> {
                startBlock(e, flow)
                val level = tag[1].digitToInt()
                flow.blocks += inside(e, c) { ReaderBlock.Heading(level, it) }
            }
            "figure" -> { startBlock(e, flow); figure(e, flow, c); flow.flush() }
            in CONTAINERS -> { startBlock(e, flow); children(e, flow, c); flow.flush() }
            "ul", "ol" -> { startBlock(e, flow); list(e, tag == "ol", c)?.let { flow.blocks += it } }
            "dl" -> { startBlock(e, flow); children(e, flow, c); flow.flush() }
            // What a <dd> says is set in from its term, like an item without a bullet
            "dd" -> {
                startBlock(e, flow)
                val blocks = inside(e, c)
                if (blocks.isNotEmpty()) flow.blocks += ReaderBlock.ListBlock(false, listOf(ListItem(null, blocks)))
            }
            "blockquote" -> {
                startBlock(e, flow)
                val blocks = inside(e, c)
                // A quote a figure frames has no bar on the page (readerCss)
                if (e.parents().any { it.tagName() == "figure" }) flow.blocks += blocks
                else if (blocks.isNotEmpty()) flow.blocks += ReaderBlock.Quote(blocks)
            }
            "pre" -> {
                startBlock(e, flow)
                flow.blocks += inside(e, c.copy(pre = true)) { ReaderBlock.Code(it) }
            }
            "hr" -> { startBlock(e, flow); flow.blocks += ReaderBlock.Rule }
            "br" -> if (c.pre) flow.text("\n", c) else flow.lineBreak()
            "wbr" -> flow.add(Inline.Run("\u200B", c.style, c.link, added = true))
            "table" -> { startBlock(e, flow); table(e, flow, c) }
            "details" -> { startBlock(e, flow); flow.blocks += details(e, c) }
            "audio", "video" -> { startBlock(e, flow); media(e, tag, flow, c) }
            "img" -> image(e, flow, c)
            "math" -> math(e, flow, c)
            "a" -> link(e, flow, c)
            "source", "track", "col", "colgroup", "iframe" -> {}
            else -> inline(e, tag, flow, c)
        }
    }

    /** Notes the element's own id, as a place inside the current line. */
    private fun mark(e: Element, flow: Flow) {
        e.id().takeIf { it.isNotEmpty() }?.let(flow::anchor)
    }

    private fun startBlock(e: Element, flow: Flow) {
        flow.flush()
        e.id().takeIf { it.isNotEmpty() }?.let { flow.blocks += ReaderBlock.Anchor(it) }
    }

    private fun inline(e: Element, tag: String, flow: Flow, c: Context) {
        mark(e, flow)
        val s = c.style
        val style = when (tag) {
            "b", "strong" -> s.copy(bold = true)
            "i", "em", "cite", "var", "dfn" -> s.copy(italic = true)
            "code", "kbd", "samp", "tt" -> s.copy(code = true)
            "s", "strike", "del" -> s.copy(strike = true)
            "u", "ins" -> s.copy(underline = true)
            "mark" -> s.copy(mark = true)
            "small" -> s.copy(small = true)
            "sup" -> s.copy(script = 1)
            "sub" -> s.copy(script = -1)
            else -> s
        }
        val inner = c.copy(style = style)
        when (tag) {
            // The browser writes the marks round a <q> itself
            "q" -> { flow.add(Inline.Run("\u201C", style, c.link, added = true)); children(e, flow, inner)
                flow.add(Inline.Run("\u201D", style, c.link, added = true)) }
            // The reading of a word, over it on a page: here after it, small, in brackets (the post's own <rp>
            // where it has them)
            "rt" -> {
                val own = e.parent()?.selectFirst("rp") != null
                val small = c.copy(style = s.copy(small = true))
                if (!own) flow.add(Inline.Run("(", small.style, c.link, added = true))
                children(e, flow, small)
                if (!own) flow.add(Inline.Run(")", small.style, c.link, added = true))
            }
            else -> children(e, flow, inner)
        }
    }

    // --- Links ---

    private fun link(e: Element, flow: Flow, c: Context) {
        if (e.hasClass("rex-embed")) { startBlock(e, flow); flow.blocks += embed(e); return }
        mark(e, flow)
        e.attr("name").takeIf { it.isNotEmpty() && it != e.id() }?.let(flow::anchor)
        children(e, flow, c.copy(link = address(e.attr("href")) ?: c.link))
    }

    /** Where [href] goes, in the form the reader routes: a `rex-…:` address or a full web or mail one. */
    private fun address(href: String): String? {
        val h = href.trim()
        return when {
            h.isEmpty() -> null
            h.startsWith(NOTE_SCHEME) || h.startsWith(IMAGE_SCHEME) || h.startsWith(JUMP_SCHEME) -> h
            // A place in the post; one the post doesn't have is looked for on the site
            h.startsWith("#") && decodeRexPart(h.substring(1)) in ids -> JUMP_SCHEME + encodeRexPart(decodeRexPart(h.substring(1)))
            else -> absolute(h)
        }
    }

    private fun absolute(url: String): String {
        val u = url.trim()
        return try {
            if (baseUrl.isBlank()) u else WebAddress.resolve(baseUrl, u.replace(" ", "%20")) ?: u
        } catch (e: Exception) {
            u
        }
    }

    private fun embed(e: Element) = ReaderBlock.EmbedCard(
        link = e.attr("href"),
        label = e.text().trim(),
        thumbnail = e.selectFirst("img")?.attr("src")?.takeIf { it.isNotBlank() },
        kind = e.classNames().firstOrNull { it.startsWith("rex-embed-") }?.removePrefix("rex-embed-") ?: "other",
    )

    /** A sound or video file: a card that opens it outside Rex, in place of the browser's own player. */
    private fun media(e: Element, tag: String, flow: Flow, c: Context) {
        val src = e.attr("src").ifBlank { e.select("source[src]").firstOrNull()?.attr("src").orEmpty() }
        // Without a file there is nothing to play, only what the post says instead
        if (src.isBlank()) { children(e, flow, c); flow.flush(); return }
        flow.blocks += ReaderBlock.EmbedCard(
            link = absolute(src),
            label = if (tag == "audio") "Play the audio in your browser" else "Play the video in your browser",
            thumbnail = e.attr("poster").takeIf { it.isNotBlank() }?.let(::absolute),
            kind = tag,
            ownLabel = true,
        )
    }

    // --- Pictures ---

    private fun figure(e: Element, flow: Flow, c: Context) {
        val first = flow.blocks.size
        for (n in e.childNodes()) {
            if (n !is Element || n.tagName() != "figcaption") { node(n, flow, c); continue }
            startBlock(n, flow)
            val caption = inside(n, c)
            val last = flow.blocks.lastOrNull()
            if (flow.blocks.size > first && last is ReaderBlock.Image && last.caption == null && caption.all { it is ReaderBlock.Paragraph }) {
                if (caption.isNotEmpty()) flow.blocks[flow.blocks.lastIndex] = last.copy(caption = caption.asText())
            } else flow.blocks += caption.map { if (it is ReaderBlock.Paragraph) it.copy(caption = true) else it }
        }
    }

    private fun image(e: Element, flow: Flow, c: Context) {
        mark(e, flow)
        val picture = e.parent()?.takeIf { it.tagName() == "picture" }
        // A `<picture>`'s own files only where the img names none: which of them a browser takes depends on more than size
        val offered = srcsetCandidates(e.attr("srcset")).ifEmpty {
            if (e.attr("src").isNotBlank()) emptyList()
            else picture?.select("source[srcset]")?.sortedBy { it.attr("type").lowercase() in RARE_KINDS }
                ?.firstNotNullOfOrNull { s -> srcsetCandidates(s.attr("srcset")).takeIf { it.isNotEmpty() } }.orEmpty()
        }
        val src = e.attr("src").ifBlank { offered.firstOrNull()?.url.orEmpty() }.trim()
        val width = pixels(e.attr("width"))
        val height = pixels(e.attr("height"))
        if (width != null && height != null && width <= PIXEL && height <= PIXEL) return
        val alt = e.attr("alt").trim()
        if (src.isEmpty() && alt.isEmpty()) return
        val image = ReaderBlock.Image(
            src = if (src.startsWith("data:", ignoreCase = true) || src.isEmpty()) src else absolute(src),
            alt = alt, width = width, height = height, link = c.link,
            sources = offered.map { PictureSource(absolute(it.url), it.width, it.density) },
        )
        if (c.pre || inSentence(e, picture, width, height, alt)) flow.add(Inline.Picture(image)) else flow.block(image)
    }

    /** Whether a picture belongs in its line: it is small, or, its size unsaid, has words right on both sides of it. */
    private fun inSentence(e: Element, picture: Element?, width: Int?, height: Int?, alt: String): Boolean {
        if (width != null || height != null) return (width ?: Int.MAX_VALUE) <= INLINE_PICTURE || (height ?: Int.MAX_VALUE) <= INLINE_PICTURE
        if (alt.isEmpty()) return false
        var outer: Element = picture ?: e
        while (outer.parent()?.tagName() == "a") outer = outer.parent()!!
        fun words(n: Node?) = n is TextNode && !n.isBlank()
        return words(outer.previousSibling()) && words(outer.nextSibling())
    }

    private fun pixels(s: String): Int? = s.trim().removeSuffix("px").trim().toDoubleOrNull()?.toInt()?.takeIf { it > 0 }

    // --- Lists ---

    private fun list(e: Element, ordered: Boolean, c: Context): ReaderBlock.ListBlock? {
        val inner = c.copy(bullets = if (ordered) c.bullets else c.bullets + 1)
        val items = mutableListOf<ListItem>()
        val own = e.childNodes().filterIsInstance<Element>().filter { it.tagName() == "li" }
        val step = if (e.hasAttr("reversed")) -1 else 1
        var number = e.attr("start").trim().toIntOrNull() ?: if (step < 0) own.size else 1
        for (n in e.childNodes()) {
            if (n is Element && n.tagName() == "li") {
                n.attr("value").trim().toIntOrNull()?.let { number = it }
                val marker = if (ordered) listNumber(number, e.attr("type")) + "." else BULLETS[(inner.bullets - 1) % BULLETS.size]
                number += step
                val blocks = buildList {
                    n.id().takeIf { it.isNotEmpty() }?.let { add(ReaderBlock.Anchor(it)) }
                    addAll(inside(n, inner))
                }
                items += ListItem(marker, blocks)
                continue
            }
            // Text or a list straight inside a list, as old pages write nested ones: part of the item before it
            val flow = Flow()
            node(n, flow, inner)
            val blocks = flow.finish()
            if (blocks.isEmpty()) continue
            val last = items.lastOrNull()
            if (last != null) items[items.lastIndex] = last.copy(blocks = last.blocks + blocks) else items += ListItem(null, blocks)
        }
        return if (items.isEmpty()) null else ReaderBlock.ListBlock(ordered, items,
            spaced = own.any { li -> li.childNodes().any { it is Element && it.tagName() == "p" } })
    }

    // --- Tables and boxes ---

    private fun table(e: Element, flow: Flow, c: Context) {
        var caption: RichText? = null
        val rows = mutableListOf<TableRow>()
        fun row(tr: Element, head: Boolean) {
            val anchor = tr.id().takeIf { it.isNotEmpty() }
            val cells = tr.childNodes().filterIsInstance<Element>().filter { it.tagName() == "td" || it.tagName() == "th" }
                .mapIndexed { i, cell ->
                    val header = cell.tagName() == "th"
                    val blocks = buildList {
                        if (i == 0) anchor?.let { add(ReaderBlock.Anchor(it)) }
                        cell.id().takeIf { it.isNotEmpty() }?.let { add(ReaderBlock.Anchor(it)) }
                        addAll(inside(cell, if (header) c.copy(style = c.style.copy(bold = true)) else c))
                    }
                    TableCell(blocks, header, span(cell, "colspan"), span(cell, "rowspan"))
                }
            if (cells.isNotEmpty()) rows += TableRow(cells, head || cells.all { it.header })
        }
        for (part in e.childNodes().filterIsInstance<Element>()) when (part.tagName()) {
            "caption" -> caption = inside(part, c).asText().takeIf { !it.isEmpty }
            "tr" -> row(part, false)
            "thead", "tbody", "tfoot" -> for (tr in part.childNodes().filterIsInstance<Element>()) {
                if (tr.tagName() == "tr") row(tr, part.tagName() == "thead")
            }
        }
        // A table of one cell only frames the page, or the whole post: what it holds is drawn as the rest is
        val only = rows.singleOrNull()?.cells?.singleOrNull()
        when {
            only != null && caption == null -> flow.blocks += only.blocks
            rows.isEmpty() && caption != null -> flow.blocks += ReaderBlock.Paragraph(caption, caption = true)
            rows.isNotEmpty() -> flow.blocks += ReaderBlock.Table(rows, caption)
        }
    }

    private fun span(cell: Element, attribute: String): Int = cell.attr(attribute).trim().toIntOrNull()?.coerceIn(1, 100) ?: 1

    private fun details(e: Element, c: Context): ReaderBlock.Details {
        val summary = e.childNodes().firstOrNull { it is Element || (it as? TextNode)?.isBlank() == false }
            ?.let { it as? Element }?.takeIf { it.tagName() == "summary" }
        val flow = Flow()
        summary?.id()?.takeIf { it.isNotEmpty() }?.let(flow::anchor)
        for (n in e.childNodes()) if (n !== summary) node(n, flow, c)
        val text = summary?.let { inside(it, c).asText() } ?: RichText(emptyList())
        return ReaderBlock.Details(
            // The browser's own word for a box without a summary
            if (text.isEmpty) RichText(listOf(Inline.Run("Details", added = true))) else text,
            flow.finish(), e.hasAttr("open"),
        )
    }

    // --- Formulas ---

    private fun math(e: Element, flow: Flow, c: Context) {
        val runs = MathLine(c.style).write(e)
        val formula = MathText(e.text().trim(), runs)
        if (formula.text.isEmpty()) return
        if (e.attr("display").lowercase() == "block" && !c.pre) flow.block(ReaderBlock.Formula(formula))
        else flow.add(Inline.Math(formula, c.link))
    }
}

private val BULLETS = listOf("•", "◦", "▪")

/** An ordered list's [n]th marker in the style its `type` asks for: 1, a, A, i or I. */
internal fun listNumber(n: Int, type: String): String = when (type.trim()) {
    "a" -> letters(n) ?: "$n"
    "A" -> letters(n)?.uppercase() ?: "$n"
    "i" -> roman(n) ?: "$n"
    "I" -> roman(n)?.uppercase() ?: "$n"
    else -> "$n"
}

private fun letters(n: Int): String? {
    if (n < 1) return null
    var left = n
    val out = StringBuilder()
    while (left > 0) { left--; out.append('a' + left % 26); left /= 26 }
    return out.reverse().toString()
}

private fun roman(n: Int): String? {
    if (n !in 1..3999) return null
    var left = n
    return buildString {
        for ((value, sign) in ROMAN) while (left >= value) { append(sign); left -= value }
    }
}

private val ROMAN = listOf(1000 to "m", 900 to "cm", 500 to "d", 400 to "cd", 100 to "c", 90 to "xc", 50 to "l", 40 to "xl",
    10 to "x", 9 to "ix", 5 to "v", 4 to "iv", 1 to "i")

/**
 * Writes a MathML formula on one line: powers and indices raised and lowered, fractions with a slash, roots
 * with their sign, and brackets where one line would otherwise read as another formula.
 */
private class MathLine(private val base: InlineStyle) {
    private val runs = mutableListOf<Inline.Run>()
    private var script = 0

    fun write(math: Element): List<Inline.Run> {
        inner(math)
        return runs.toList()
    }

    private fun put(text: String, italic: Boolean = false) {
        if (text.isEmpty()) return
        val style = base.copy(italic = base.italic || italic, script = if (script != 0) script else base.script)
        val last = runs.lastOrNull()
        if (last != null && last.style == style) runs[runs.lastIndex] = last.copy(text = last.text + text)
        else runs += Inline.Run(text, style)
    }

    private fun inner(e: Element) { for (n in e.childNodes()) if (n is Element) element(n) else if (n is TextNode) put(n.text().trim()) }

    private fun parts(e: Element): List<Element> = e.childNodes().filterIsInstance<Element>()

    private fun element(e: Element) {
        val p = parts(e)
        when (e.tagName().lowercase()) {
            "mi" -> e.text().trim().let { put(it, italic = it.length == 1) }
            "mn", "ms" -> put(e.text().trim())
            "mtext" -> put(e.text().replace('\u00A0', ' '))
            "mo" -> operator(e.text().trim())
            "mspace" -> put(" ")
            // Another form of the same formula (its TeX), which no browser shows
            "annotation", "annotation-xml" -> {}
            "msup" -> { p.getOrNull(0)?.let(::group); p.getOrNull(1)?.let { scripted(it, 1) } }
            "msub" -> { p.getOrNull(0)?.let(::group); p.getOrNull(1)?.let { scripted(it, -1) } }
            "msubsup", "munderover" -> {
                p.getOrNull(0)?.let(::group); p.getOrNull(1)?.let { scripted(it, -1) }; p.getOrNull(2)?.let { scripted(it, 1) }
            }
            "munder" -> { p.getOrNull(0)?.let(::group); p.getOrNull(1)?.let { scripted(it, -1) } }
            "mover" -> { p.getOrNull(0)?.let(::group); p.getOrNull(1)?.let { scripted(it, 1) } }
            "mfrac" -> { p.getOrNull(0)?.let(::group); put("/"); p.getOrNull(1)?.let(::group) }
            "msqrt" -> { put("√"); bracketed(p.size > 1 || p.any { !simple(it) }) { p.forEach(::element) } }
            "mroot" -> { p.getOrNull(1)?.let { scripted(it, 1) }; put("√"); p.getOrNull(0)?.let(::group) }
            "mtable" -> { put("["); p.forEachIndexed { i, row -> if (i > 0) put("; "); element(row) }; put("]") }
            "mtr" -> p.forEachIndexed { i, cell -> if (i > 0) put(", "); element(cell) }
            else -> inner(e)
        }
    }

    /** [e] as one thing: in brackets when it's more than a letter or a number. */
    private fun group(e: Element) = bracketed(!simple(e)) { element(e) }

    private fun bracketed(yes: Boolean, write: () -> Unit) {
        if (yes) put("(")
        write()
        if (yes) put(")")
    }

    private fun scripted(e: Element, to: Int) {
        // A power of a power would look like one power: written with a caret instead
        if (script != 0) { put(if (to > 0) "^" else "_"); group(e); return }
        script = to
        element(e)
        script = 0
    }

    private fun simple(e: Element): Boolean = when (e.tagName().lowercase()) {
        "mi", "mn", "mo", "mtext", "ms" -> true
        "mrow", "mstyle", "semantics" -> parts(e).filter { it.tagName() != "annotation" }.let { p ->
            p.size <= 1 && p.all(::simple) || bracketedAlready(p)
        }
        "msup", "msub", "msubsup", "mover", "munder", "munderover" -> parts(e).firstOrNull()?.let(::simple) ?: true
        "mtable" -> true
        else -> false
    }

    private fun bracketedAlready(p: List<Element>): Boolean =
        p.size > 1 && p.first().text().trim() in setOf("(", "[", "{", "|") && p.last().text().trim() in setOf(")", "]", "}", "|")

    private fun operator(o: String) {
        when {
            // Marks that say "times" or "applied to" without showing
            o.isEmpty() || o.all { it in '\u2061'..'\u2064' } -> {}
            script == 0 && o in SPACED && runs.isNotEmpty() -> put(" $o ")
            o == "," || o == ";" -> put("$o ")
            else -> put(o)
        }
    }

    private companion object {
        val SPACED = setOf("=", "+", "-", "−", "±", "×", "·", "<", ">", "≤", "≥", "≠", "≈", "∼", "≡", "→", "⇒", "↔", "∈", "∉", "⊂",
            "⊆", "∪", "∩", "∧", "∨", ":=", "∝", "∣")
    }
}
