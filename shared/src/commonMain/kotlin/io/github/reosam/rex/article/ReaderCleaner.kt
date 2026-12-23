package io.github.reosam.rex.article

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Attribute
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode
import com.fleeksoft.ksoup.safety.Cleaner
import com.fleeksoft.ksoup.safety.Safelist
import io.github.reosam.rex.local.WebAddress

// The reader's own allow-list, applied to every post body right before it is shown, whichever way the
// HTML came: Miniflux's copy, the phone's own feed reading (already cleaned by PostCleaner), Miniflux's
// full article or the phone's Readability extract. Each of those is cleaned on its way in; this is the
// last check, so the WebView never depends on another program's sanitizer being there and up to date.
//
// What gets through is plain document markup: text, headings, lists, quotes, code, tables, figures,
// images (http, https and inline data: pictures), audio and video with their sources, details/summary,
// MathML (the presentation elements Miniflux's sanitizer allows, with no attributes but xmlns and display
// on <math>), and links to http, https, mailto and places in the post. Everything that runs, loads a page
// inside the page or sends something (scripts, styles, frames, forms and their controls, objects, embeds,
// applets, SVG, meta, link and base) is taken out, with its content. Players in iframes, embeds and
// objects become an iframe carrying only the player's address, which the rewriting then turns into a
// card that opens the video in its app or the browser: nothing of theirs loads in the reader.

/** Takes out, with everything inside them, the elements that run, send or load a page within the page. */
private const val REMOVED_WITH_CONTENT =
    "script, style, noscript, template, applet, frame, frameset, noframes, form, input, button, select, " +
        "textarea, datalist, option, optgroup, output, svg, canvas, dialog, portal, meta, link, base, " +
        "head, title, object, embed, param, track"

/** The MathML elements Miniflux's sanitizer allows, kept by the reader with their content. */
internal val MATHML_TAGS = arrayOf(
    "math", "mi", "mn", "mo", "ms", "mtext", "mrow", "msup", "msub", "msubsup", "mfrac", "msqrt", "mroot",
    "mover", "munder", "munderover", "mtable", "mtr", "mtd", "mspace", "mstyle", "semantics", "annotation",
)

/** The reader's allow-list. Elements not on it are dropped and their text kept; attributes not on it go. */
private val readerSafelist: Safelist = ProtocolCheckedSafelist().apply {
    addTags(
        "a", "abbr", "acronym", "address", "article", "aside", "audio", "b", "bdi", "bdo", "big", "blockquote",
        "br", "caption", "center", "cite", "code", "col", "colgroup", "dd", "del", "details", "dfn", "div",
        "dl", "dt", "em", "figcaption", "figure", "footer", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hr",
        "i", "iframe", "img", "ins", "kbd", "li", "main", "mark", "nav", "ol", "p", "picture", "pre", "q", "rp",
        "rt", "rtc", "ruby", "s", "samp", "section", "small", "source", "span", "strike", "strong", "sub",
        "summary", "sup", "table", "tbody", "td", "tfoot", "th", "thead", "time", "tr", "tt", "u", "ul", "var",
        "video", "wbr",
    )
    // MathML, as Miniflux's sanitizer allows it; none of these elements loads or runs anything
    .addTags(*MATHML_TAGS)
    .addAttributes("math", "xmlns", "display")
    // Ids carry footnotes and in-page links; classes help find footnotes on pages that keep them
    .addAttributes(":all", "id", "class", "title", "lang", "dir")
    .addAttributes("a", "href", "name", "rel", "rev", "role")
    .addAttributes("sup", "role").addAttributes("li", "role").addAttributes("section", "role").addAttributes("div", "role")
    .addAttributes("img", "alt", "src", "srcset", "sizes", "width", "height", "loading", "decoding", "fetchpriority", "referrerpolicy")
    .addAttributes("a", "referrerpolicy")
    .addAttributes("source", "src", "srcset", "sizes", "media", "type")
    .addAttributes("video", "src", "poster", "width", "height")
    .addAttributes("audio", "src")
    .addAttributes("iframe", "src")
    .addAttributes("ol", "start", "reversed", "type").addAttributes("li", "value")
    .addAttributes("td", "rowspan", "colspan").addAttributes("th", "rowspan", "colspan", "scope")
    .addAttributes("col", "span").addAttributes("colgroup", "span")
    .addAttributes("details", "open").addAttributes("q", "cite").addAttributes("blockquote", "cite")
    .addAttributes("time", "datetime").addAttributes("del", "datetime").addAttributes("ins", "datetime")
    checkProtocols("a", "href", "http", "https", "mailto", "#")
    checkProtocols("img", "src", "http", "https", "data")
    checkProtocols("source", "src", "http", "https")
    checkProtocols("video", "src", "http", "https")
    checkProtocols("video", "poster", "http", "https")
    checkProtocols("audio", "src", "http", "https")
    checkProtocols("iframe", "src", "http", "https")
    checkProtocols("q", "cite", "http", "https")
    checkProtocols("blockquote", "cite", "http", "https")
    preserveRelativeLinks(true)
}

/** Cleans [html] for the reader with the allow-list above. [baseUrl] is the post's address. */
internal fun cleanReaderHtml(html: String, baseUrl: String): String =
    cleanReaderDocument(Ksoup.parseBodyFragment(html, baseUrl)).body().html()

/** The same, on a parsed document; returns a new document with the same base address. */
internal fun cleanReaderDocument(dirty: Document): Document {
    playersToFrames(dirty.body())
    dropKatexDrawings(dirty.body())
    dirty.select(REMOVED_WITH_CONTENT).remove()
    val clean = Cleaner(readerSafelist).clean(dirty)
    clean.outputSettings().prettyPrint(false)
    val body = clean.body()
    // A feed's own classes never pass for Rex's (its cards, chips and end-of-post links)
    for (el in body.select("[class]")) {
        val kept = el.classNames().filterNot { it.startsWith("rex-", ignoreCase = true) }
        if (kept.isEmpty()) el.removeAttr("class") else el.attr("class", kept.joinToString(" "))
    }
    // Miniflux marks images and links no-referrer and images lazy: kept, and only those safe values
    for (el in body.select("[referrerpolicy]")) if (!el.attr("referrerpolicy").equals("no-referrer", true)) el.removeAttr("referrerpolicy")
    // <math> keeps only the MathML namespace and block or inline display
    for (m in body.select("math[xmlns]")) if (m.attr("xmlns") != "http://www.w3.org/1998/Math/MathML") m.removeAttr("xmlns")
    for (m in body.select("math[display]")) if (m.attr("display").lowercase() !in setOf("block", "inline")) m.removeAttr("display")
    for (el in body.select("img[loading]")) if (el.attr("loading").lowercase() !in setOf("lazy", "eager")) el.removeAttr("loading")
    // An inline picture is fine (it loads nothing); any other data: address is not
    for (img in body.select("img[src]")) {
        val src = img.attr("src").trim()
        if (src.startsWith("data:", ignoreCase = true) && !src.startsWith("data:image/", ignoreCase = true)) img.removeAttr("src")
    }
    // srcset holds addresses too, which the allow-list doesn't check: only web ones stay
    for (el in body.select("[srcset]")) {
        val kept = srcsetCandidates(el.attr("srcset")).filter { webAddress(el, it.url) }
        if (kept.isEmpty()) el.removeAttr("srcset") else el.attr("srcset", kept.joinToString(", ") { c ->
            c.url + (c.width?.let { " ${it}w" } ?: c.density?.let { " ${it.toString().removeSuffix(".0")}x" } ?: "")
        })
    }
    // A source with no address left is nothing; an image keeps its alt text, as it always did
    body.select("source:not([src]):not([srcset])").remove()
    return clean
}

/**
 * Old-style players (`<embed src>`, `<object data>` or its `movie` param) become an iframe with only the
 * player's address, so they get the same card as an iframe. One without a web address is removed later.
 */
private fun playersToFrames(body: Element) {
    for (player in body.select("object, embed")) {
        if (player.parents().any { it.tagName() == "object" }) continue // the embed inside an object: one card
        val src = when (player.tagName()) {
            "embed" -> player.attr("src")
            else -> player.attr("data").ifBlank {
                player.select("param").firstOrNull { it.attr("name").lowercase() in setOf("movie", "src", "url") }
                    ?.attr("value").orEmpty()
            }
        }
        if (!webAddress(player, src)) continue
        player.replaceWith(Element("iframe").attr("src", absoluteOf(player, src.trim().let { if (it.startsWith("//")) "https:$it" else it })))
    }
}

private fun absoluteOf(context: Element, url: String): String = try {
    val base = context.baseUri()
    if (base.isBlank()) url.trim() else WebAddress.resolve(base, url.trim().replace(" ", "%20")) ?: url.trim()
} catch (e: Exception) {
    url.trim()
}

private fun webAddress(context: Element, url: String): Boolean {
    val u = url.trim()
    if (u.isEmpty()) return false
    val abs = absoluteOf(context, if (u.startsWith("//")) "https:$u" else u)
    return abs.startsWith("http://", ignoreCase = true) || abs.startsWith("https://", ignoreCase = true)
}

/**
 * A Ksoup allow-list that checks an address's scheme with [allowedProtocol], which reads addresses as
 * RFC 3986 and browsers do, rather than with Ksoup's own, simpler resolving.
 */
internal class ProtocolCheckedSafelist : Safelist() {
    private val protocols = HashMap<String, HashMap<String, List<String>>>()

    /** Allows [attribute] on [tag] only with one of [names] as its scheme ("#" for a place in the page). */
    fun checkProtocols(tag: String, attribute: String, vararg names: String): ProtocolCheckedSafelist {
        val forTag = protocols.getOrPut(tag) { HashMap() }
        forTag[attribute] = (forTag[attribute].orEmpty() + names).distinct()
        return this
    }

    override fun isSafeAttribute(tagName: String, el: Element, attr: Attribute): Boolean {
        if (!super.isSafeAttribute(tagName, el, attr)) return false
        val allowed = protocols[tagName]?.get(attr.key) ?: return true
        return allowedProtocol(el.baseUri(), attr.value, allowed)
    }
}

/**
 * Whether [value], an attribute of an element whose page is at [base], may stay under an allow-list entry
 * naming [protocols]: its scheme once made absolute against the page, read as a browser reads it (tabs,
 * line breaks and surrounding spaces ignored, so "java\tscript:" is javascript). "#" stands for a link to a
 * place in the page. A relative value with no page address to resolve it against is refused.
 */
internal fun allowedProtocol(base: String, value: String, protocols: Collection<String>): Boolean {
    if ("#" in protocols && value.startsWith('#') && value.none { it.isWhitespace() }) return true
    val scheme = WebAddress.schemeOf(base, value) ?: return false
    return scheme in protocols
}

/**
 * KaTeX writes each formula twice: as MathML, which the reader draws, and as spans styled by KaTeX's own
 * stylesheet, which the reader doesn't have, so that copy shows as a second, garbled run of letters
 * ("F = 25EF=25E"). The copy goes. With KaTeX's classes it's `.katex-html`. Miniflux keeps no spans, so in
 * its copy of a post the drawn letters are bare text straight after the `<math>`: the same characters,
 * in another order where the drawing stacks them (a fraction's denominator comes first). That text goes
 * when its characters, spaces aside, are exactly the formula's.
 */
internal fun dropKatexDrawings(root: Element) {
    root.select(".katex-html").remove()
    // A formula's TeX source isn't shown; dropped, so neither Listen nor the desktop reader meets it
    root.select("math annotation, math annotation-xml").remove()
    for (math in root.select("math")) dropCopyAfter(math)
}

/** Removes the text after [math] that holds exactly its characters, if there is such text. */
private fun dropCopyAfter(math: Element) {
    val wanted = mathKey(math.text())
    if (wanted.isEmpty()) return
    val texts = textsAfter(math)
    val taken = ArrayList<Char>(wanted.size)
    var lastNode = -1
    var lastIndex = -1
    loop@ for ((n, node) in texts.withIndex()) {
        val t = node.getWholeText()
        for ((i, c) in t.withIndex()) {
            if (!counts(c)) continue
            taken += c
            if (taken.size == wanted.size) { lastNode = n; lastIndex = i; break@loop }
        }
    }
    if (lastNode < 0 || taken.sorted() != wanted) return
    for (n in 0 until lastNode) texts[n].text("")
    texts[lastNode].text(texts[lastNode].getWholeText().substring(lastIndex + 1))
}

/** The text nodes after [math], through inline elements, up to the next formula or break. */
private fun textsAfter(math: Element): List<TextNode> {
    val out = ArrayList<TextNode>()
    fun walk(node: Node): Boolean {
        when (node) {
            is TextNode -> out += node
            is Element -> {
                if (node.tagName() in setOf("math", "br", "img", "p", "div", "li", "table", "pre")) return false
                for (child in node.childNodes()) if (!walk(child)) return false
            }
        }
        return true
    }
    // KaTeX's own spans with their classes gone: the copy is beside the span the MathML sits in
    var from: Node = math
    while (onlySpaceAfter(from)) {
        val up = from.parent() as? Element ?: break
        if (up.tagName() != "span") break
        from = up
    }
    var next = from.nextSibling()
    while (next != null && walk(next)) next = next.nextSibling()
    return out
}

/** True when nothing but spaces follows [node] in its parent. */
private fun onlySpaceAfter(node: Node): Boolean {
    var next = node.nextSibling()
    while (next != null) {
        if (next !is TextNode || !next.isBlank()) return false
        next = next.nextSibling()
    }
    return true
}

/** A formula's characters in order of code, leaving out spaces and invisible operators. */
private fun mathKey(text: String): List<Char> = text.filter(::counts).toList().sorted()

private fun counts(c: Char): Boolean = !c.isWhitespace() && c != '\u200B' && c != '\u2061' && c != '\u2062' && c != '\u2063'
