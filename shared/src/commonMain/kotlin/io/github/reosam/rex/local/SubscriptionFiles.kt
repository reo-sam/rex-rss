package io.github.reosam.rex.local

import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.parser.Parser

private val FEED_TYPES = setOf(
    "application/rss+xml", "application/atom+xml", "application/feed+json", "application/json",
    "application/rdf+xml", "application/xml", "text/xml",
)

/** The feeds a web page links to in its head, resolved against [url]; empty for anything else. */
fun feedLinksInPage(body: ByteArray, url: String): List<FeedLink> {
    val doc = runCatching { parseBytes(body, url, Parser.htmlParser()) }.getOrNull() ?: return emptyList()
    val links = doc.select("link[rel][href]")
        .filter { el -> el.attr("rel").lowercase().split(' ').contains("alternate") }
        .filter { el -> el.attr("type").substringBefore(';').trim().lowercase() in FEED_TYPES }
        .mapNotNull { el ->
            val abs = resolve(el.attr("href"), url)
            if (abs.isEmpty()) null else FeedLink(abs, el.attr("title").trim())
        }
        .distinctBy { it.url }
    // Blogs often link their comments feed the same way; it's only offered when there's nothing else
    val posts = links.filterNot { isCommentsFeed(it) }
    return posts.ifEmpty { links }
}

internal fun isCommentsFeed(link: FeedLink) =
    link.title.contains("comments", ignoreCase = true) || link.url.contains("/comments/feed", ignoreCase = true)

/**
 * Every outline with an `xmlUrl` in an OPML file, nested ones included (folders are ignored), each feed
 * once. Lenient about broken XML; throws [OpmlException] for a file that isn't OPML at all.
 */
fun parseOpml(body: ByteArray): List<OpmlBlog> {
    val doc = try {
        parseBytes(body, "", Parser.xmlParser())
    } catch (e: Exception) {
        throw OpmlException("This file couldn't be read as an OPML subscription list.")
    }
    val all = doc.getAllElements()
    if (all.none { it.normalName().substringAfter(':') == "opml" }) {
        throw OpmlException("This file isn't an OPML subscription list.")
    }
    return all.filter { it.normalName().substringAfter(':') == "outline" }
        .mapNotNull { el ->
            val xmlUrl = attr(el, "xmlUrl").trim()
            if (!xmlUrl.startsWith("http://", ignoreCase = true) && !xmlUrl.startsWith("https://", ignoreCase = true)) {
                return@mapNotNull null
            }
            val title = attr(el, "title").ifBlank { attr(el, "text") }.trim().ifEmpty { xmlUrl }
            OpmlBlog(xmlUrl, title, attr(el, "htmlUrl").trim())
        }
        .distinctBy { it.feedUrl }
}

/** OPML attribute names vary in case between writers (xmlUrl, xmlurl, XMLURL). */
private fun attr(el: Element, name: String): String =
    el.attributes().firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.orEmpty()
