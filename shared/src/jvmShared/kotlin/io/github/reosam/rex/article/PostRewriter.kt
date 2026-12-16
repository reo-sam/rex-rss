package io.github.reosam.rex.article

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

// Compiled into both the Android and the desktop app (see shared/build.gradle.kts), next to
// ArticleExtract.kt. The reader runs no script, so everything a post would need a script for is done
// here, once per post, by rewriting its HTML.
//
// Miniflux's sanitizer keeps `id` on a, sup, li, ol, ul, dl and headings, and drops every `class` and
// every div. So a post as Miniflux stores it has footnotes like
//   Jekyll/kramdown: <sup id="fnref:1"><a href="#fn:1">1</a></sup> … <li id="fn:1">… <a href="#fnref:1">↩</a></li>
//   Substack:        <a href="#footnote-1" id="footnote-anchor-1">1</a> … <a id="footnote-1" href="#footnote-anchor-1">1</a><p>…</p>
// and the class names the sites send (footnote-anchor, reversefootnote, div.footnote) are matched too,
// for pages that keep them.

internal actual fun rewritePostHtml(html: String, baseUrl: String): RewrittenPost {
    val doc = Jsoup.parseBodyFragment(html, baseUrl)
    doc.outputSettings().prettyPrint(false)
    val page = SamePage(baseUrl)
    val notes = Footnotes(doc, page).find()
    rewriteLinks(doc.body(), doc, page, notes.keys)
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
 * Points footnote references at `rex-note:` and every other link to a place in the post at `rex-jump:`,
 * in the post itself and in the copies of the notes.
 */
private fun rewriteLinks(root: Element, doc: Document, page: SamePage, noteIds: Set<String>) {
    for (a in root.select("a[href]")) {
        val id = page.fragment(a.attr("href")) ?: continue
        when {
            id in noteIds -> a.attr("href", NOTE_SCHEME + encodeRexPart(id))
            doc.target(id) != null -> a.attr("href", JUMP_SCHEME + encodeRexPart(id))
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
            rewriteLinks(box, doc, page, boxes.keys)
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
        val box = Jsoup.parseBodyFragment("", doc.location()).also { it.outputSettings().prettyPrint(false) }.body()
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
        is TextNode -> !isBlank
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
