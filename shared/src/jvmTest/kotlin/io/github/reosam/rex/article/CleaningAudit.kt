package io.github.reosam.rex.article

import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * What the reader's allow-list changed in one post, for the tests over the owner's real posts. Holds
 * counts and tag names only, never a word or address of a post: those tests' logs are public.
 */
internal class CleaningAudit(raw: String, baseUrl: String) {
    private val before: Document = Jsoup.parseBodyFragment(raw, baseUrl)
    private val after: Document = Jsoup.parseBodyFragment(cleanReaderHtml(raw, baseUrl), baseUrl)

    /** Whether the post's visible text came through unchanged. */
    val textKept: Boolean = norm(before.body().text()) == norm(after.body().text())

    /**
     * Losses that would show in the reader, or let it send more than before: links, pictures, tables, ids,
     * details, players, and Miniflux's no-referrer and lazy-loading marks. Empty when none.
     */
    val losses: Map<String, Int> = buildMap {
        fun lost(what: String, b: Int, a: Int) { if (b > a) put(what, b - a) }
        lost("web links", webLinks(before), webLinks(after))
        lost("in-page links", before.select("a[href^=#]").size, after.select("a[href^=#]").size)
        lost("images with a web address", webImages(before), webImages(after))
        lost("tables", before.select("table").size, after.select("table").size)
        lost("ids", before.select("[id]").size, after.select("[id]").size)
        lost("details", before.select("details").size, after.select("details").size)
        lost("iframes with a web address", webFrames(before), webFrames(after))
        lost("audio and video", before.select("audio, video").size, after.select("audio, video").size)
        lost("no-referrer marks", before.select("[referrerpolicy=no-referrer]").size, after.select("[referrerpolicy=no-referrer]").size)
        lost("lazy-loading marks", before.select("img[loading=lazy]").size, after.select("img[loading=lazy]").size)
    }

    /** Links to anything but the web, mail or the post (tel:, app schemes) that became plain text. */
    val otherLinksDropped: Int = before.select("a[href]").count {
        val h = it.attr("href").trim()
        h.isNotEmpty() && !h.startsWith("#") && !web(it.absUrl("href")) && !h.startsWith("mailto:", true)
    } - after.select("a[href]").count {
        val h = it.attr("href").trim()
        h.isNotEmpty() && !h.startsWith("#") && !web(it.absUrl("href")) && !h.startsWith("mailto:", true)
    }

    /** Elements taken out, by tag name, and attributes taken off, by name: what the feed copy still had. */
    val removedTags: Map<String, Int> = diff(tagCounts(before), tagCounts(after))
    val removedAttributes: Map<String, Int> = diff(attributeCounts(before), attributeCounts(after))

    private fun diff(b: Map<String, Int>, a: Map<String, Int>) =
        b.mapValues { (k, n) -> n - (a[k] ?: 0) }.filterValues { it > 0 }

    private fun tagCounts(d: Document) = d.body().select("*").drop(1).groupingBy { it.tagName() }.eachCount()

    private fun attributeCounts(d: Document) =
        d.body().select("*").drop(1).flatMap { e -> e.attributes().map { it.key } }.groupingBy { it }.eachCount()

    private fun webLinks(d: Document) = d.select("a[href]").count { web(it.absUrl("href")) || it.attr("href").startsWith("mailto:", true) }
    private fun webImages(d: Document) = d.select("img").count { web(it.absUrl("src")) }
    private fun webFrames(d: Document) = d.select("iframe").count { web(it.absUrl("src")) }
    private fun web(u: String) = u.startsWith("http://", true) || u.startsWith("https://", true)
    private fun norm(s: String) = s.replace(Regex("\\s+"), " ").trim()
}
