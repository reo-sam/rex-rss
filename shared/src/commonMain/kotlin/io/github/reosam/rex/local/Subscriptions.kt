package io.github.reosam.rex.local

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** A feed a web page points to with `<link rel="alternate">`. */
data class FeedLink(val url: String, val title: String)

/** The feeds a web page links to in its head, resolved against [url]; empty for anything else. */
expect fun feedLinksInPage(body: ByteArray, url: String): List<FeedLink>

/** One blog in an OPML file. */
data class OpmlBlog(val feedUrl: String, val title: String, val siteUrl: String)

class OpmlException(message: String) : Exception(message)

/**
 * Every outline with an `xmlUrl` in an OPML file, nested ones included (folders are ignored), each feed
 * once. Lenient about broken XML; throws [OpmlException] for a file that isn't OPML at all.
 */
expect fun parseOpml(body: ByteArray): List<OpmlBlog>

/** An OPML 2.0 subscription list. */
fun writeOpml(blogs: List<OpmlBlog>, title: String = "Rex subscriptions"): String = buildString {
    append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    append("<opml version=\"2.0\">\n")
    append("  <head><title>").append(xmlEscape(title)).append("</title></head>\n")
    append("  <body>\n")
    for (b in blogs) {
        append("    <outline type=\"rss\" text=\"").append(xmlEscape(b.title))
        append("\" title=\"").append(xmlEscape(b.title))
        append("\" xmlUrl=\"").append(xmlEscape(b.feedUrl)).append('"')
        if (b.siteUrl.isNotEmpty()) append(" htmlUrl=\"").append(xmlEscape(b.siteUrl)).append('"')
        append("/>\n")
    }
    append("  </body>\n</opml>\n")
}

private fun xmlEscape(s: String) = buildString(s.length) {
    for (c in s) when (c) {
        '&' -> append("&amp;")
        '<' -> append("&lt;")
        '>' -> append("&gt;")
        '"' -> append("&quot;")
        '\'' -> append("&apos;")
        else -> if (c.code < 0x20 && c != '\t' && c != '\n' && c != '\r') Unit else append(c)
    }
}

/** A feed found for "Add a blog", with what the confirmation shows: its title and newest post. */
class FoundFeed(
    val url: String,
    val feed: ParsedFeed,
    val etag: String?,
    val lastModified: String?,
) {
    val title: String get() = feed.title.ifBlank { url }
    val newest: ParsedEntry? get() = feed.entries.maxByOrNull { it.published ?: Long.MIN_VALUE }
}

/** Why "Add a blog" found nothing, in plain words. */
class DiscoveryException(message: String) : Exception(message)

/**
 * "Add a blog": takes a feed address or a site address. A feed is used as it is. For a site, the feeds
 * its pages link to with `<link rel="alternate">`, else the usual places ([USUAL_PATHS]); each is fetched
 * and kept only if it really is a feed.
 */
class FeedDiscovery(private val fetcher: FeedFetcher) {
    suspend fun discover(input: String): List<FoundFeed> {
        val address = normalizeAddress(input) ?: throw DiscoveryException("That isn't a web address.")
        // A bare domain someone typed (oneusefulthing.org) may answer only at www.; try that if it fails
        val tries = listOf(address) + listOfNotNull(wwwVariant(input, address))
        var first: FeedResponse.Fetched? = null
        var problem: String? = null
        var opened = address
        for (attempt in tries) {
            val r = try {
                fetcher.fetch(attempt, null, null)
            } catch (e: FeedFetchException) {
                problem = problem ?: e.reason
                continue
            }
            if (r is FeedResponse.Fetched) { first = r; opened = attempt; break }
        }
        if (first == null) throw DiscoveryException(problem?.let { "Couldn't open that address: $it." } ?: "Couldn't open that address.")
        val subscribeAt = first.movedTo ?: opened
        asFeed(first, subscribeAt)?.let { return listOf(it) }

        val linked = feedLinksInPage(first.body, first.url).map { it.url }.distinct()
        val found = tryAll(linked)
        if (found.isNotEmpty()) return found
        val guesses = usualPlaces(first.url).filter { it !in linked }
        return tryAll(guesses).ifEmpty { throw DiscoveryException("Found no feed at that address.") }
    }

    private suspend fun tryAll(urls: List<String>): List<FoundFeed> = coroutineScope {
        urls.take(MAX_CANDIDATES).map { url ->
            async {
                try {
                    (fetcher.fetch(url, null, null) as? FeedResponse.Fetched)?.let { asFeed(it, it.movedTo ?: url) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            }
        }.awaitAll().filterNotNull().distinctBy { it.url }
    }

    private fun asFeed(r: FeedResponse.Fetched, subscribeAt: String): FoundFeed? = try {
        FoundFeed(subscribeAt, parseFeed(r.body, r.url), r.etag, r.lastModified)
    } catch (e: Exception) {
        null // a web page, or nothing a feed reader can read
    }

    companion object {
        val USUAL_PATHS = listOf("/feed", "/rss", "/atom.xml", "/index.xml", "/feed.xml")
        private const val MAX_CANDIDATES = 10

        /** The usual feed paths under the page's own folder (a blog at example.com/blog/), then the site's root. */
        fun usualPlaces(url: String): List<String> {
            val root = siteRoot(url) ?: return emptyList()
            val path = url.removePrefix(root).substringBefore('?').substringBefore('#').trimEnd('/')
            val folder = if (path.isEmpty() || '.' in path.substringAfterLast('/')) path.substringBeforeLast('/', "") else path
            val bases = listOfNotNull(if (folder.isNotEmpty()) root + folder else null, root)
            return bases.flatMap { b -> USUAL_PATHS.map { b + it } }.distinct()
        }

        /** Adds https:// to an address typed without one; null for anything that isn't a web address. */
        fun normalizeAddress(input: String): String? {
            val t = input.trim()
            if (t.isEmpty() || t.any { it.isWhitespace() }) return null
            val withScheme = when {
                t.startsWith("https://", ignoreCase = true) || t.startsWith("http://", ignoreCase = true) -> t
                "://" in t -> return null
                else -> "https://$t"
            }
            val host = withScheme.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            return if (host.isEmpty() || (!host.contains('.') && !host.startsWith("localhost") && !host.contains(':'))) null else withScheme
        }

        /**
         * The www. form of an address typed without a scheme or www. (oneusefulthing.org gives
         * https://www.oneusefulthing.org); null when the person typed a full address or a www. one.
         */
        fun wwwVariant(input: String, normalized: String): String? {
            val typed = input.trim()
            if ("://" in typed) return null
            val host = normalized.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            if (host.startsWith("www.", ignoreCase = true) || host.startsWith("localhost") || host.any { it == ':' } ||
                host.all { it.isDigit() || it == '.' }) return null
            return normalized.replaceFirst("://$host", "://www.$host")
        }

        /** "https://example.com" from any address on the site. */
        fun siteRoot(url: String): String? {
            val scheme = url.substringBefore("://", "")
            if (scheme.isEmpty()) return null
            val host = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            return if (host.isEmpty()) null else "$scheme://$host"
        }
    }
}
