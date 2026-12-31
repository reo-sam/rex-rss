package io.github.reosam.rex.local

import io.github.reosam.rex.data.cleanTags
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Entities
import com.fleeksoft.ksoup.parser.Parser

// Feeds are read with Ksoup's XML parser (Ksoup is jsoup ported to common Kotlin, Apache licence). It is
// lenient where real feeds are broken: undeclared entities such as &nbsp;, stray ampersands, unclosed
// tags and a wrong or missing encoding declaration all still give a tree. Namespaced elements keep their
// prefix in the tag name (content:encoded), so elements are matched by local name. JSON Feeds are read
// with kotlinx.serialization.

/**
 * Reads RSS 2.0, RSS 1.0 (RDF), Atom or a JSON Feed. [url] is where the document came from, after
 * redirects; relative links are resolved against it (or the feed's own `xml:base`). Throws
 * [NotAFeedException] for anything else, such as a web page.
 */
fun parseFeed(body: ByteArray, url: String): ParsedFeed {
    val text = body.decodeLeadingAscii()
    if (text.startsWith("{")) return parseJsonFeed(body.decodeToString().removePrefix("\uFEFF"), url)
    val doc = parseBytes(body, url, Parser.xmlParser())
    val root = doc.children().firstOrNull { !it.normalName().startsWith("?") }
        ?: throw NotAFeedException()
    return when (root.local()) {
        "rss" -> parseRss(root, url, FeedFormat.Rss2)
        "rdf" -> parseRss(root, url, FeedFormat.Rss1)
        "feed" -> parseAtom(root, url)
        else -> {
            // An RSS 2.0 channel without its <rss> wrapper still reads
            val channel = root.takeIf { it.local() == "channel" } ?: throw NotAFeedException()
            parseRss(channel, url, FeedFormat.Rss2)
        }
    }
}

/** The first non-space characters, for telling JSON from XML without decoding the whole body twice. */
private fun ByteArray.decodeLeadingAscii(): String {
    var i = 0
    if (size >= 3 && this[0] == 0xEF.toByte() && this[1] == 0xBB.toByte() && this[2] == 0xBF.toByte()) i = 3
    while (i < size && this[i].toInt().toChar().isWhitespace()) i++
    return if (i < size) this[i].toInt().toChar().toString() else ""
}

// RSS 2.0 and RSS 1.0

private fun parseRss(root: Element, url: String, format: FeedFormat): ParsedFeed {
    val channel = if (root.local() == "channel") root else root.child("channel") ?: root
    val base = baseOf(channel, url)
    val feedTitle = plainTitle(channel.child("title")?.wholeText().orEmpty())
    // <link> without a namespace is the site; atom:link is usually the feed itself
    val site = channel.children().firstOrNull { it.normalName() == "link" }?.wholeText()?.trim().orEmpty()
        .ifEmpty { channel.children().firstOrNull { it.local() == "link" && it.attr("rel") == "alternate" }?.attr("href").orEmpty() }
    val feedAuthor = channel.child("creator")?.wholeText()?.trim()?.takeIf { it.isNotEmpty() }
        ?: channel.child("author")?.wholeText()?.let(::rssAuthor)
        ?: channel.child("managingEditor")?.wholeText()?.let(::rssAuthor)
        ?: ""
    // RSS 1.0 puts items beside the channel; a few RSS 2.0 feeds do too
    val items = (channel.children() + if (channel !== root) root.children() else emptyList())
        .filter { it.local() == "item" }
    val entries = items.map { item -> rssItem(item, baseOf(item, base), feedAuthor) }
    // RSS 1.0 has its image beside the channel. A podcast's itunes:image has no url in it, and is a poster
    val icon = (channel.children() + if (channel !== root) root.children() else emptyList())
        .filter { it.local() == "image" }.firstNotNullOfOrNull { it.child("url")?.wholeText() }
    return ParsedFeed(format, feedTitle, resolve(site, base), uniqueKeys(entries), resolve(icon.orEmpty(), base))
}

private fun rssItem(item: Element, base: String, feedAuthor: String): ParsedEntry {
    val guidEl = item.child("guid")
    val guid = guidEl?.wholeText()?.trim().orEmpty().ifEmpty { item.attr("rdf:about").trim() }
    val linkText = item.children().firstOrNull { it.normalName() == "link" }?.wholeText()?.trim().orEmpty()
        .ifEmpty { item.children().firstOrNull { it.local() == "link" && it.hasAttr("href") }?.attr("href").orEmpty() }
    val permalink = guid.takeIf { guidEl?.attr("isPermaLink") != "false" && looksLikeUrl(it) }.orEmpty()
    val link = resolve(linkText.ifEmpty { permalink }, base)
    val published = parseDate(item.child("pubDate")?.wholeText())
        ?: parseDate(item.child("date")?.wholeText())
        ?: parseDate(item.child("published")?.wholeText())
        ?: parseDate(item.child("updated")?.wholeText())
        ?: parseDate(item.child("modified")?.wholeText())
    val rawContent = item.child("encoded")?.let(::markup)?.takeIf { it.isNotBlank() }
        ?: item.child("description")?.let(::markup)
        ?: item.child("summary")?.let(::markup)
        ?: ""
    val author = item.child("creator")?.wholeText()?.trim()?.takeIf { it.isNotEmpty() }
        ?: item.child("author")?.wholeText()?.let(::rssAuthor)?.takeIf { it.isNotEmpty() }
        ?: feedAuthor
    val rawTitle = item.child("title")?.wholeText().orEmpty()
    val dateText = item.child("pubDate")?.wholeText() ?: item.child("date")?.wholeText()
    val tags = item.children().filter { it.local() == "category" || it.local() == "subject" }.map { it.wholeText() }
    return entry(guid, link, plainTitle(rawTitle), author, published, rawContent, link.ifEmpty { base }, dateText, tags)
}

/** "jo@example.com (Jo Bloggs)" is Jo Bloggs; a bare address stays as it is. */
private fun rssAuthor(raw: String): String {
    val t = raw.trim()
    val inParens = Regex("""\(([^)]+)\)""").find(t)?.groupValues?.get(1)?.trim()
    return if (inParens != null && t.contains('@')) inParens else t
}

// Atom

private fun parseAtom(root: Element, url: String): ParsedFeed {
    val base = baseOf(root, url)
    val feedTitle = atomText(root.child("title"))
    val site = atomLink(root, base)
    val feedAuthor = atomAuthor(root).orEmpty()
    val entries = root.children().filter { it.local() == "entry" }.map { e ->
        val entryBase = baseOf(e, base)
        val id = e.child("id")?.wholeText()?.trim().orEmpty()
        val link = atomLink(e, entryBase)
        val published = parseDate(e.child("published")?.wholeText())
            ?: parseDate(e.child("issued")?.wholeText())
            ?: parseDate(e.child("updated")?.wholeText())
            ?: parseDate(e.child("modified")?.wholeText())
        val content = e.child("content")?.takeIf { !it.hasAttr("src") }?.let(::atomContent)?.takeIf { it.isNotBlank() }
            ?: e.child("summary")?.let(::atomContent)
            ?: ""
        val author = atomAuthor(e) ?: e.child("source")?.let(::atomAuthor) ?: feedAuthor
        val dateText = e.child("published")?.wholeText() ?: e.child("updated")?.wholeText()
        val tags = e.children().filter { it.local() == "category" }.map { it.attr("term").ifBlank { it.attr("label") } }
        entry(id, link, atomText(e.child("title")), author, published, content, link.ifEmpty { entryBase }, dateText, tags)
    }
    return ParsedFeed(FeedFormat.Atom, feedTitle, site, uniqueKeys(entries), resolve(root.child("icon")?.wholeText().orEmpty(), base))
}

/** The alternate (web page) link: rel="alternate" or no rel, HTML preferred. */
private fun atomLink(parent: Element, base: String): String {
    val links = parent.children().filter { it.local() == "link" && it.hasAttr("href") }
    val alternates = links.filter { it.attr("rel").ifEmpty { "alternate" } == "alternate" }
    val pick = alternates.firstOrNull { it.attr("type").let { t -> t.isEmpty() || t.contains("html") } }
        ?: alternates.firstOrNull()
        ?: return ""
    return resolve(pick.attr("href"), baseOf(pick, base))
}

private fun atomAuthor(parent: Element): String? {
    val authors = parent.children().filter { it.local() == "author" }
    val names = authors.mapNotNull { a ->
        (a.child("name")?.wholeText()?.trim()?.takeIf { it.isNotEmpty() } ?: a.child("email")?.wholeText()?.trim())
            ?.takeIf { it.isNotEmpty() }
    }
    return names.takeIf { it.isNotEmpty() }?.joinToString(", ")
}

/** An Atom text construct as plain text (titles). */
private fun atomText(el: Element?): String {
    if (el == null) return ""
    return when (el.attr("type").lowercase()) {
        "xhtml" -> collapse(textOf(el.child("div") ?: el))
        "html", "text/html" -> plainTitle(el.wholeText(), html = true)
        else -> plainTitle(el.wholeText())
    }
}

/** An Atom content or summary as HTML. */
private fun atomContent(el: Element): String = when (el.attr("type").lowercase()) {
    "xhtml", "application/xhtml+xml" -> (el.child("div") ?: el).let { innerXml(it) }
    "html", "text/html" -> markup(el)
    "", "text", "text/plain" -> textToHtml(el.wholeText())
    else -> markup(el)
}

// JSON Feed

private val json = Json { ignoreUnknownKeys = true; isLenient = true }

private fun parseJsonFeed(text: String, url: String): ParsedFeed {
    val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: throw NotAFeedException()
    val version = root.str("version")
    if (version == null || !version.contains("jsonfeed.org")) throw NotAFeedException()
    val base = root.str("feed_url")?.let { resolve(it, url) }?.takeIf { it.isNotEmpty() } ?: url
    val feedAuthor = jsonAuthor(root).orEmpty()
    val items = (root["items"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    val entries = items.map { item ->
        val id = when (val v = item["id"]) {
            is JsonPrimitive -> v.contentOrNull?.trim().orEmpty()
            else -> ""
        }
        val link = resolve(item.str("url") ?: item.str("external_url") ?: "", base)
        val published = parseDate(item.str("date_published")) ?: parseDate(item.str("date_modified"))
        val content = item.str("content_html")?.takeIf { it.isNotBlank() }
            ?: item.str("content_text")?.takeIf { it.isNotBlank() }?.let(::textToHtml)
            ?: item.str("summary")?.let(::textToHtml)
            ?: ""
        val author = jsonAuthor(item) ?: feedAuthor
        val tags = (item["tags"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        entry(id, link, plainTitle(item.str("title").orEmpty()), author, published, content, link.ifEmpty { base },
            item.str("date_published"), tags)
    }
    return ParsedFeed(FeedFormat.JsonFeed, collapse(root.str("title").orEmpty()),
        resolve(root.str("home_page_url").orEmpty(), base), uniqueKeys(entries),
        resolve(root.str("favicon") ?: root.str("icon").orEmpty(), base))
}

private fun JsonObject.str(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Version 1.1's `authors`, else version 1's `author`. */
private fun jsonAuthor(o: JsonObject): String? {
    val names = ((o["authors"] as? JsonArray).orEmpty() + listOfNotNull(o["author"]))
        .mapNotNull { (it as? JsonObject)?.str("name")?.trim()?.takeIf(String::isNotEmpty) }
    return names.takeIf { it.isNotEmpty() }?.distinct()?.joinToString(", ")
}

private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()

// Shared

/**
 * One post: the key that recognises it next time, and its content cleaned. A post with no title takes the
 * start of its text, as Miniflux does, or else its link.
 */
private fun entry(
    guid: String, link: String, title: String, author: String, published: Long?,
    rawContent: String, contentBase: String, dateText: String?, tags: List<String> = emptyList(),
): ParsedEntry {
    val key = when {
        guid.isNotEmpty() -> "guid:$guid"
        link.isNotEmpty() -> "link:$link"
        else -> "hash:" + stableHash(title + "\n" + dateText?.trim().orEmpty())
    }
    val content = cleanPostHtml(rawContent, contentBase)
    val shownTitle = title.ifEmpty {
        collapse(textOf(Ksoup.parse(content))).let { if (it.length > 100) it.take(100).trimEnd() + "…" else it }
    }.ifEmpty { link }
    return ParsedEntry(key, shownTitle, link, collapse(author), published, content, cleanTags(tags))
}

/** A feed that lists the same post twice keeps the first. */
private fun uniqueKeys(entries: List<ParsedEntry>): List<ParsedEntry> {
    val seen = HashSet<String>()
    return entries.filter { seen.add(it.key) }
}

private fun Element.local(): String = normalName().substringAfter(':')

private fun Element.child(local: String): Element? {
    val want = local.lowercase()
    return children().firstOrNull { it.local() == want }
}

/**
 * The HTML inside an element: its text when the feed escaped the markup or wrapped it in CDATA, the
 * markup itself when the feed left it unescaped.
 */
private fun markup(el: Element): String =
    if (el.children().isEmpty()) el.wholeText() else innerXml(el)

private fun innerXml(el: Element): String {
    el.ownerDocument()?.outputSettings()?.prettyPrint(false)
    return el.html()
}

/** Titles: entities and any markup removed, spaces collapsed. */
private fun plainTitle(raw: String, html: Boolean = false): String {
    val t = raw.trim()
    if (t.isEmpty()) return ""
    val markupLike = html || t.contains('<') || Regex("&[#a-zA-Z0-9]+;").containsMatchIn(t)
    return collapse(if (markupLike) textOf(Ksoup.parse(t)) else t)
}

/**
 * An element's text as jsoup gave it: Ksoup's text() already trims Unicode spaces, jsoup's trimmed
 * control characters too, which a title's [collapse] doesn't.
 */
private fun textOf(el: Element): String = el.text().trim { it <= ' ' }

private fun collapse(s: String) = s.replace(Regex("\\s+"), " ").trim()

private fun textToHtml(text: String): String {
    val t = text.trim()
    if (t.isEmpty()) return ""
    return t.split(Regex("\\n\\s*\\n")).joinToString("") { para ->
        "<p>" + Entities.escape(para.trim()).replace("\n", "<br>") + "</p>"
    }
}

/** The base for relative links inside [el]: its own and its parents' `xml:base`, over [fallback]. */
private fun baseOf(el: Element, fallback: String): String {
    val chain = generateSequence(el) { it.parent() as? Element }
        .filter { it !is Document }
        .mapNotNull { e -> e.attr("xml:base").takeIf { it.isNotBlank() } }
        .toList().asReversed()
    return chain.fold(fallback) { acc, b -> resolve(b, acc).ifEmpty { acc } }
}

/** [href] made absolute against [base]; http and https only, anything else becomes empty. */
internal fun resolve(href: String, base: String): String {
    val h = href.trim()
    if (h.isEmpty()) return ""
    val abs = WebAddress.resolve(base.trim(), h) ?: return ""
    return if (looksLikeUrl(abs)) abs else ""
}

private fun looksLikeUrl(s: String) = s.startsWith("http://", true) || s.startsWith("https://", true)
