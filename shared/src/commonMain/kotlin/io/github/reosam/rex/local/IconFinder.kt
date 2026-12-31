package io.github.reosam.rex.local

import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.parser.Parser
import io.github.reosam.rex.data.MAX_ICON_BYTES
import io.github.reosam.rex.data.base64Picture
import io.github.reosam.rex.ui.iconPicture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Downloads icons as feeds are downloaded, but none over [MAX_ICON_BYTES], and gives each up sooner. */
fun httpIconFetcher(userAgent: String): FeedFetcher = HttpFeedFetcher(userAgent, timeoutMs = 10_000, maxBytes = MAX_ICON_BYTES)

/**
 * Phone-only mode: finds a blog's icon on its own site, in the first of these that has a picture that would do:
 * the page it was added from, the icon its feed names, its site's page, and /favicon.ico.
 *
 * @param pages fetches a site's page, by the same rules as its feed
 * @param pictures fetches a picture
 * @param usable whether a file is a picture Rex can show as an icon, its long side at most so many times the short one
 */
class IconFinder(
    private val pages: FeedFetcher,
    private val pictures: FeedFetcher,
    private val usable: (ByteArray, Float) -> Boolean = { bytes, longest -> iconPicture(bytes, longest) != null },
) {
    sealed interface Result {
        class Found(val picture: ByteArray) : Result

        /** The site has none Rex can use. */
        data object None : Result

        /** The site couldn't be read, so nobody knows. */
        data object Trouble : Result
    }

    suspend fun find(siteUrl: String, feedUrl: String, feedIcon: String, inPage: List<String>): Result {
        val tried = mutableSetOf<String>()
        suspend fun first(links: List<String>, longest: Float = 2f): Result.Found? {
            for (link in links.filter { it !in tried }.take(TRIES)) {
                tried += link
                picture(link, longest)?.let { return Result.Found(it) }
            }
            return null
        }

        first(inPage)?.let { return it }
        // Many feeds name a wide logo here, which is no icon
        if (feedIcon.isNotEmpty()) first(listOf(feedIcon), longest = 1.25f)?.let { return it }

        val site = siteUrl.ifEmpty { FeedDiscovery.siteRoot(feedUrl).orEmpty() }
        val page = try {
            pages.fetch(site, null, null) as? FeedResponse.Fetched
        } catch (e: FeedFetchException) {
            if (e.noNetwork) return Result.Trouble
            null
        }
        if (page != null) first(withContext(Dispatchers.Default) { iconLinksInPage(page.body, page.url) })?.let { return it }
        FeedDiscovery.siteRoot(page?.url ?: site)?.let { root -> first(listOf("$root/favicon.ico"))?.let { return it } }
        return if (page == null) Result.Trouble else Result.None
    }

    private suspend fun picture(link: String, longest: Float): ByteArray? {
        val bytes = if (link.startsWith("data:", ignoreCase = true)) dataPicture(link) else try {
            (pictures.fetch(link, null, null) as? FeedResponse.Fetched)?.body
        } catch (e: FeedFetchException) {
            null
        }
        if (bytes == null || bytes.size > MAX_ICON_BYTES) return null
        return withContext(Dispatchers.Default) { bytes.takeIf { usable(it, longest) } }
    }

    private companion object {
        /** How many of one page's icons are tried. */
        const val TRIES = 3
    }
}

/** A picture written into the address itself, in base64 or, as an SVG often is, as text. */
private fun dataPicture(link: String): ByteArray? {
    if (link.length > MAX_ICON_BYTES * 2) return null
    if (";base64," in link.take(200)) return base64Picture(decodeEscapes(link))
    val at = link.indexOf(',')
    return if (at < 0) null else decodeEscapes(link.substring(at + 1)).encodeToByteArray()
}

/**
 * The icons a web page names in its head, absolute, the best to draw small first: one a little larger than it
 * is shown, then a drawing for any size, then the one for a phone's home screen, then one of unknown size.
 */
fun iconLinksInPage(body: ByteArray, url: String): List<String> {
    val doc = runCatching { parseBytes(body, url, Parser.htmlParser()) }.getOrNull() ?: return emptyList()
    val base = doc.selectFirst("base[href]")?.let { resolve(it.attr("href"), url) }.orEmpty().ifEmpty { url }
    return doc.select("link[rel][href]").mapNotNull { el ->
        val rel = el.attr("rel").lowercase().split(' ', '\t', '\n')
        val touch = rel.any { it.startsWith("apple-touch-icon") }
        if (!touch && "icon" !in rel) return@mapNotNull null
        val href = el.attr("href").trim()
        val link = if (href.startsWith("data:image/", ignoreCase = true)) href else resolve(href, base)
        if (link.isEmpty()) null else link to rank(el, link, touch)
    }.sortedBy { it.second }.map { it.first }.distinct()
}

/** Lower is better. */
private fun rank(el: Element, link: String, touch: Boolean): Int {
    val sizes = el.attr("sizes").lowercase()
    val size = sizes.split(' ').mapNotNull { it.substringBefore('x', "").toIntOrNull() }.maxOrNull()
    val svg = "svg" in el.attr("type").lowercase() || link.startsWith("data:image/svg", ignoreCase = true) ||
        link.substringBefore('?').endsWith(".svg", ignoreCase = true) || sizes == "any" && !link.substringBefore('?').endsWith(".ico", ignoreCase = true)
    val by = when {
        !touch && size != null && size in 32..256 -> abs(size - 64)
        svg -> 300
        touch -> 400
        size == null -> 500
        size < 32 -> 600 - size
        else -> 700
    }
    // Drawn for a browser with a dark frame: Rex sees to that itself
    return if ("dark" in el.attr("media").lowercase()) by + 1000 else by
}
