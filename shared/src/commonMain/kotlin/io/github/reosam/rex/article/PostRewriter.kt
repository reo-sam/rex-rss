package io.github.reosam.rex.article

import io.github.reosam.rex.local.Uri
import io.github.reosam.rex.local.decodeQueryPart
import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode

// Common code, on Ksoup, since M6 (before, jsoup in the two JVM apps). The reader runs no script, so
// everything a post would need a script for is done here, once per post, by rewriting its HTML.
//
// Miniflux's sanitizer keeps `id` on a, sup, li, ol, ul, dl and headings, and drops every `class` and
// every div. So a post as Miniflux stores it has footnotes like
//   Jekyll/kramdown: <sup id="fnref:1"><a href="#fn:1">1</a></sup> … <li id="fn:1">… <a href="#fnref:1">↩</a></li>
//   Substack:        <a href="#footnote-1" id="footnote-anchor-1">1</a> … <a id="footnote-1" href="#footnote-anchor-1">1</a><p>…</p>
// and the class names the sites send (footnote-anchor, reversefootnote, div.footnote) are matched too,
// for pages that keep them.

/**
 * The reader's allow-list cleaning alone (ReaderCleaner.kt): no scripts, styles, frames, forms, objects,
 * embeds or event attributes; links only to the web, mail and places in the post. May throw.
 */
internal fun cleanPostForReader(html: String, baseUrl: String): String = cleanReaderHtml(html, baseUrl)

/** The cleaning and rewriting. May throw; call [rewritePost]. */
internal fun rewritePostHtml(html: String, baseUrl: String): RewrittenPost {
    // The reader's allow-list first (ReaderCleaner.kt): what follows only ever sees plain markup
    val doc = cleanReaderDocument(Ksoup.parseBodyFragment(html, baseUrl))
    doc.outputSettings().prettyPrint(false)
    val page = SamePage(baseUrl)
    val notes = Footnotes(doc, page).find()
    rewriteLinks(doc.body(), doc, page, notes.keys, inNote = false)
    imagesToViewer(doc.body())
    embedsToCards(doc.body())
    tablesToScrollBoxes(doc.body())
    return RewrittenPost(doc.body().html(), notes)
}

/** Tells links to a place in this post from links to other pages. */
private class SamePage(baseUrl: String) {
    private val page = baseUrl.trim().substringBefore('#')

    /** The id that [href] points at in this post, or null when it goes elsewhere. */
    fun fragment(href: String): String? {
        val h = href.trim()
        val hash = h.indexOf('#')
        if (hash < 0) return null
        val before = h.substring(0, hash)
        if (before.isNotEmpty() && before != page) return null
        val id = decodeRexPart(h.substring(hash + 1))
        return id.ifEmpty { null }
    }
}

/** The element a fragment names: by id, or an old-style `<a name>`. */
private fun Document.target(id: String): Element? =
    getElementById(id) ?: getElementsByAttributeValue("name", id).firstOrNull()

/**
 * Points footnote references at `rex-note:`. Other links to a place in the post become a bare `#id` in the
 * post itself, so the WebView scrolls there on its own without loading anything; in the copies of the notes,
 * which the sheet shows as a page of their own, they become `rex-jump:` for Rex to handle.
 */
private fun rewriteLinks(root: Element, doc: Document, page: SamePage, noteIds: Set<String>, inNote: Boolean) {
    for (a in root.select("a[href]")) {
        val id = page.fragment(a.attr("href")) ?: continue
        when {
            id in noteIds -> a.attr("href", NOTE_SCHEME + encodeRexPart(id))
            doc.target(id) != null -> a.attr("href", if (inNote) JUMP_SCHEME + encodeRexPart(id) else "#" + encodeRexPart(id))
            else -> continue // nothing to go to: left as it came
        }
        a.removeAttr("target")
    }
}

private class Footnotes(private val doc: Document, private val page: SamePage) {
    /** Every reference's link element, and the ids of it and its close ancestors (what back-links point at). */
    private val referenceIds = mutableSetOf<String>()

    fun find(): Map<String, PostNote> {
        // First pass: which links are references, and to which note
        val refs = LinkedHashMap<String, MutableList<Element>>()
        for (a in doc.body().select("a[href]")) {
            val id = page.fragment(a.attr("href")) ?: continue
            val target = doc.target(id) ?: continue
            if (!isReference(a, id, target)) continue
            refs.getOrPut(id) { mutableListOf() }.add(a)
            // What a back-link points at: the link itself, or the superscript around it
            a.id().takeIf { it.isNotEmpty() }?.let(referenceIds::add)
            a.parents().firstOrNull { it.tagName() == "sup" }?.id()?.takeIf { it.isNotEmpty() }?.let(referenceIds::add)
        }
        // Second pass: each note's text, without its back-links
        val boxes = LinkedHashMap<String, Pair<String, Element>>()
        for ((id, links) in refs) {
            val box = noteContent(doc.target(id)!!, refs.keys) ?: continue
            stripBackLinks(box)
            if (box.text().isBlank() && box.selectFirst("img") == null) continue
            boxes[id] = label(links.first(), id, boxes.size + 1) to box
        }
        // Links inside the notes go where they go in the post: another note, or a place in the post
        return boxes.mapValues { (_, v) ->
            val (label, box) = v
            rewriteLinks(box, doc, page, boxes.keys, inNote = true)
            imagesToViewer(box)
            tablesToScrollBoxes(box)
            PostNote(label, box.html().trim())
        }
    }

    private fun isReference(a: Element, id: String, target: Element): Boolean {
        val lower = id.lowercase()
        // Back-links from a note to its reference
        if (lower.startsWith("fnref") || lower.startsWith("footnote-anchor") || lower.startsWith("footnote-ref")) return false
        if (a.hasClass("reversefootnote") || a.hasClass("footnote-number") || a.hasClass("footnote-back")) return false
        if (target.tagName() == "sup" || target.parents().any { it.tagName() == "sup" }) return false
        // Jekyll/kramdown and Substack
        if (lower.startsWith("fn:") || lower.startsWith("footnote-")) return true
        if (a.hasClass("footnote-anchor") || a.hasClass("footnote-ref") || a.attr("rel") == "footnote" ||
            a.attr("role") == "doc-noteref") return true
        // The generic shape: a superscript link to an element in a footnotes list or block
        val superscript = a.parents().any { it.tagName() == "sup" } || a.selectFirst("sup") != null
        if (!superscript) return false
        if ((sequenceOf(target) + target.parents().asSequence()).any { it.mentionsFootnote() }) return true
        // Classes are gone after Miniflux: a list item named like a note (fn1, fn-2, note-3)
        return target.tagName() == "li" && NOTE_LIKE_ID.containsMatchIn(target.id())
    }

    private fun Element.mentionsFootnote(): Boolean =
        id().contains("footnote", ignoreCase = true) || className().contains("footnote", ignoreCase = true)

    /** A copy of the note's content in a fresh element, or null when there is none to show. */
    private fun noteContent(target: Element, noteIds: Set<String>): Element? {
        val box = Ksoup.parseBodyFragment("", doc.location() ?: "").also { it.outputSettings().prettyPrint(false) }.body()
        if (target.tagName() != "a") {
            for (n in target.childNodes()) box.appendChild(n.clone())
            return box
        }
        // Substack: the note's number is a link, and the note follows it
        val parent = target.parent()
        if (parent != null && parent.hasClass("footnote")) {
            val content = parent.selectFirst(".footnote-content")
            val nodes = content?.childNodes() ?: parent.childNodes().filter { it !== target }
            for (n in nodes) box.appendChild(n.clone())
            return box
        }
        // Without its div (Miniflux drops them): what follows the number, up to the next note
        var from: Node = target
        while (true) {
            val nodes = followingUntilNextNote(from, noteIds)
            if (nodes.any { it.hasContent() }) {
                for (n in nodes) box.appendChild(n.clone())
                return box
            }
            val up = from.parent() as? Element ?: return null
            if (up === doc.body()) return null
            from = up
        }
    }

    private fun followingUntilNextNote(from: Node, noteIds: Set<String>): List<Node> {
        val out = mutableListOf<Node>()
        var n = from.nextSibling()
        while (n != null && !n.startsNote(noteIds)) {
            out += n
            n = n.nextSibling()
        }
        return out
    }

    private fun Node.startsNote(noteIds: Set<String>): Boolean {
        if (this !is Element) return false
        if (id() in noteIds) return true
        return noteIds.any { getElementById(it) != null }
    }

    private fun Node.hasContent(): Boolean = when (this) {
        is TextNode -> !isBlank()
        is Element -> text().isNotBlank() || selectFirst("img") != null
        else -> false
    }

    /** Takes out of a note's copy the links that lead back to the reference. */
    private fun stripBackLinks(box: Element) {
        for (a in box.select("a")) {
            val id = page.fragment(a.attr("href"))?.lowercase()
            val back = a.hasClass("reversefootnote") || a.hasClass("footnote-number") || a.hasClass("footnote-back") ||
                a.attr("rev") == "footnote" || a.attr("role") == "doc-backlink" ||
                (id != null && (id.startsWith("fnref") || id.startsWith("footnote-anchor") ||
                    page.fragment(a.attr("href")) in referenceIds))
            if (back) a.remove()
        }
    }

    /** The reference's own text ("1", "[2]"), or the note's place in the post. */
    private fun label(link: Element, id: String, place: Int): String {
        val text = link.text().trim().trim('[', ']', '(', ')').trim()
        if (text.isNotEmpty() && text.length <= 8) return text
        return Regex("\\d+").find(id)?.value ?: place.toString()
    }

    private companion object {
        val NOTE_LIKE_ID = Regex("(?i)(fn|note)")
    }
}

// --- Embeds ---------------------------------------------------------------------------------------

/**
 * Players need a script, so each iframe becomes a card: a link styled as a box, with the video's
 * thumbnail where one is known, that opens the YouTube app, SoundCloud or the browser. Native audio and
 * video keep their controls, which need no script, never start by themselves and load nothing until played.
 */
private fun embedsToCards(body: Element) {
    for (frame in body.select("iframe")) {
        val card = embedCard(frame.attr("src"))
        if (card == null) frame.remove() else frame.replaceWith(card.toElement())
    }
    for (media in body.select("audio, video")) {
        media.removeAttr("autoplay")
        media.attr("controls", "")
        // Nothing is fetched from the player's site until play is pressed (a poster loads like any image)
        media.attr("preload", "none")
    }
}

/** What an embed becomes: [link] to open, a [label] and, for videos with a known id, a [thumbnail]. */
internal data class EmbedCard(val link: String, val label: String, val thumbnail: String? = null, val kind: String) {
    fun toElement(): Element {
        val a = Element("a").attr("href", link).addClass("rex-embed").addClass("rex-embed-$kind")
        if (thumbnail != null) {
            val thumb = a.appendElement("span").addClass("rex-embed-thumb")
            thumb.appendElement("img").attr("src", thumbnail).attr("alt", "").attr("loading", "lazy")
            thumb.appendElement("span").addClass("rex-play")
        }
        a.appendElement("span").addClass("rex-embed-label").text(label)
        return a
    }
}

/** The card for an iframe's [src], or null when it has no address worth linking to. */
internal fun embedCard(src: String): EmbedCard? {
    val raw = src.trim().let { if (it.startsWith("//")) "https:$it" else it }
    val uri = try { Uri.parse(raw) } catch (e: Exception) { return null }
    val scheme = uri.scheme?.lowercase()
    if (scheme != "https" && scheme != "http") return null
    val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
    val query = queryOf(uri.rawQuery)
    val path = uri.path.orEmpty()
    when (host) {
        "youtube.com", "youtube-nocookie.com", "youtu.be" -> {
            val id = when {
                host == "youtu.be" -> path.removePrefix("/").substringBefore('/')
                path.startsWith("/embed/") -> path.removePrefix("/embed/").substringBefore('/')
                path.startsWith("/v/") -> path.removePrefix("/v/").substringBefore('/')
                path.startsWith("/shorts/") -> path.removePrefix("/shorts/").substringBefore('/')
                else -> query["v"].orEmpty()
            }
            val list = query["list"]
            if (id != "videoseries" && YOUTUBE_ID.matches(id)) {
                val start = startSeconds(query["start"] ?: query["t"])
                val link = "https://www.youtube.com/watch?v=$id" + (start?.let { "&t=${it}s" } ?: "")
                return EmbedCard(link, "Video on YouTube", "https://i.ytimg.com/vi/$id/hqdefault.jpg", "video")
            }
            if (list != null && YOUTUBE_LIST.matches(list)) {
                return EmbedCard("https://www.youtube.com/playlist?list=$list", "Videos on YouTube", kind = "video")
            }
            return EmbedCard("https://www.youtube.com/", "Video on YouTube", kind = "video")
        }
        "player.vimeo.com", "vimeo.com" -> {
            val id = Regex("/(?:video/)?(\\d+)").find(path)?.groupValues?.get(1)
            val hash = query["h"]?.takeIf { Regex("[0-9a-f]+").matches(it) }
            val link = if (id != null) "https://vimeo.com/$id" + (hash?.let { "/$it" } ?: "") else "https://vimeo.com/"
            return EmbedCard(link, "Video on Vimeo", kind = "video")
        }
        "w.soundcloud.com", "soundcloud.com" -> {
            // The player's url parameter names the track or playlist. A soundcloud.com address opens the
            // app; an api.soundcloud.com one doesn't open in a browser, so the player's own page is used.
            val target = query["url"]?.let { if (it.startsWith("//")) "https:$it" else it }
            val targetHost = target?.let { runCatching { Uri.parse(it).host?.lowercase() }.getOrNull() }
            val permalink = target != null &&
                targetHost in setOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com", "on.soundcloud.com")
            return EmbedCard(httpsOf(if (permalink) target!! else raw), "Audio on SoundCloud", kind = "audio")
        }
    }
    val shownHost = uri.host!!.removePrefix("www.")
    return EmbedCard(httpsOf(raw), "Embedded content from $shownHost", kind = "other")
}

/** Cards always link over https: a page that offered an http player serves https too. */
private fun httpsOf(url: String): String = url.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")

private val YOUTUBE_ID = Regex("[A-Za-z0-9_-]{6,20}")
private val YOUTUBE_LIST = Regex("[A-Za-z0-9_-]{6,64}")

/** A query string's parameters, decoded; the first value of each. */
private fun queryOf(raw: String?): Map<String, String> {
    if (raw.isNullOrEmpty()) return emptyMap()
    val out = LinkedHashMap<String, String>()
    for (part in raw.split('&')) {
        if (part.isEmpty()) continue
        val k = part.substringBefore('=')
        val v = part.substringAfter('=', "")
        val key = runCatching { decodeQueryPart(k) }.getOrDefault(k)
        if (key !in out) out[key] = runCatching { decodeQueryPart(v) }.getOrDefault(v)
    }
    return out
}

/** A YouTube start time, "90", "90s" or "1m30s", in seconds; null when there is none. */
internal fun startSeconds(value: String?): Int? {
    val v = value?.trim()?.lowercase() ?: return null
    v.toIntOrNull()?.let { return it.takeIf { s -> s > 0 } }
    val m = Regex("^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?$").find(v) ?: return null
    if (m.value.isEmpty()) return null
    val (h, min, sec) = m.destructured
    val total = (h.toIntOrNull() ?: 0) * 3600 + (min.toIntOrNull() ?: 0) * 60 + (sec.toIntOrNull() ?: 0)
    return total.takeIf { it > 0 }
}

// --- Images ---------------------------------------------------------------------------------------

private val IMAGE_FILE = Regex("(?i)\\.(png|jpe?g|gif|webp|avif|svg|bmp|heic|heif|jxl)$")

/**
 * Each image opens a full-screen viewer: an image on its own is wrapped in a `rex-image:` link to its
 * largest version, and a link around an image that goes to an image file is pointed at the viewer too.
 * A link around an image that goes to a page is left alone.
 */
private fun imagesToViewer(root: Element) {
    for (img in root.select("img")) {
        val sources = imageSources(img)
        if (sources.isEmpty()) continue // no address, or an inline data: picture
        val link = img.parents().firstOrNull { it.tagName() == "a" }
        if (link != null) {
            val href = if (!link.hasAttr("href")) "" else absoluteLikeJsoup(link.baseUri(), link.attr("href")).ifEmpty { link.attr("href") }
            if (href.startsWith("http", ignoreCase = true) && (href in sources || isImageFile(href))) {
                link.attr("href", IMAGE_SCHEME + encodeRexPart(href))
                link.removeAttr("target")
            }
            continue
        }
        // A picture's sources belong to it: the link goes around the whole picture
        val picture = img.parent()?.takeIf { it.tagName() == "picture" }
        val target = picture ?: img
        val a = Element("a").attr("href", IMAGE_SCHEME + encodeRexPart(largestSource(img, picture) ?: sources.first()))
            .addClass("rex-image")
        target.before(a)
        a.appendChild(target)
    }
}

/** Every web address the image may show: its src and the candidates of its own and its picture's srcset. */
private fun imageSources(img: Element): Set<String> {
    val out = LinkedHashSet<String>()
    fun add(url: String) {
        val abs = absolute(img, url)
        if (abs.startsWith("http://", true) || abs.startsWith("https://", true)) out += abs
    }
    img.attr("src").takeIf { it.isNotBlank() }?.let(::add)
    srcsetCandidates(img.attr("srcset")).forEach { add(it.url) }
    img.parent()?.takeIf { it.tagName() == "picture" }?.select("source[srcset]")?.forEach { s ->
        srcsetCandidates(s.attr("srcset")).forEach { add(it.url) }
    }
    return out
}

private fun absolute(context: Element, url: String): String {
    val base = context.baseUri()
    return try {
        if (base.isBlank()) url.trim() else Uri.parse(base).resolve(url.trim().replace(" ", "%20")).toString()
    } catch (e: Exception) {
        url.trim()
    }
}

private fun isImageFile(url: String): Boolean =
    IMAGE_FILE.containsMatchIn(url.substringBefore('#').substringBefore('?'))

/** The widest candidate in the image's (or its picture's) srcset, by width or else by density. */
private fun largestSource(img: Element, picture: Element?): String? {
    val all = srcsetCandidates(img.attr("srcset")) +
        (picture?.select("source[srcset]")?.flatMap { srcsetCandidates(it.attr("srcset")) } ?: emptyList())
    val usable = all.filter {
        val abs = absolute(img, it.url)
        abs.startsWith("http://", true) || abs.startsWith("https://", true)
    }
    val best = usable.filter { it.width != null }.maxByOrNull { it.width!! }
        ?: usable.maxByOrNull { it.density ?: 1.0 }
        ?: return img.attr("src").takeIf { it.isNotBlank() }?.let { absolute(img, it) }
    return absolute(img, best.url)
}

internal data class SrcsetCandidate(val url: String, val width: Int? = null, val density: Double? = null)

/**
 * A srcset attribute's candidates, parsed as the HTML standard says: a URL, then descriptors up to a
 * comma that is outside parentheses. A URL may itself hold commas; trailing commas end it.
 */
internal fun srcsetCandidates(srcset: String): List<SrcsetCandidate> {
    val out = mutableListOf<SrcsetCandidate>()
    val s = srcset
    var i = 0
    fun isSpace(c: Char) = c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000C'
    while (i < s.length) {
        while (i < s.length && (isSpace(s[i]) || s[i] == ',')) i++
        if (i >= s.length) break
        val start = i
        while (i < s.length && !isSpace(s[i])) i++
        var url = s.substring(start, i)
        val descriptors = mutableListOf<String>()
        if (url.endsWith(',')) {
            url = url.trimEnd(',')
        } else {
            // Descriptors: tokens up to a comma outside parentheses
            val token = StringBuilder()
            var inParens = false
            while (i < s.length) {
                val c = s[i]
                when {
                    inParens -> { token.append(c); if (c == ')') inParens = false }
                    c == '(' -> { token.append(c); inParens = true }
                    c == ',' -> { i++; break }
                    isSpace(c) -> { if (token.isNotEmpty()) { descriptors += token.toString(); token.clear() } }
                    else -> token.append(c)
                }
                i++
            }
            if (token.isNotEmpty()) descriptors += token.toString()
        }
        if (url.isEmpty()) continue
        var width: Int? = null
        var density: Double? = null
        var bad = false
        for (d in descriptors) {
            val num = d.dropLast(1)
            when (d.lastOrNull()) {
                'w' -> if (width == null && density == null) width = num.toIntOrNull()?.takeIf { it > 0 } else bad = true
                'x' -> if (width == null && density == null) density = num.toDoubleOrNull()?.takeIf { it > 0 } else bad = true
                'h' -> {} // a future descriptor; ignored
                else -> bad = true
            }
            if ((d.lastOrNull() == 'w' && width == null) || (d.lastOrNull() == 'x' && density == null)) bad = true
        }
        if (!bad) out += SrcsetCandidate(url, width, density)
    }
    return out
}

// --- Tables -----------------------------------------------------------------------------------------

/**
 * Each outermost table, and each displayed formula, goes in a box that scrolls sideways, so a wide one
 * keeps its own layout instead of squeezing or spilling off the screen.
 */
private fun tablesToScrollBoxes(root: Element) {
    for (math in root.select("math[display=block]")) {
        if (math.parents().any { it.hasClass("rex-scroll") }) continue
        // A span, since a formula often sits inside a paragraph, where a div can't go
        val box = Element("span").addClass("rex-scroll")
        math.before(box)
        box.appendChild(math)
    }
    for (table in root.select("table")) {
        if (table.parents().any { it.tagName() == "table" || it.hasClass("rex-scroll") }) continue
        val box = Element("div").addClass("rex-scroll")
        table.before(box)
        box.appendChild(table)
    }
}
