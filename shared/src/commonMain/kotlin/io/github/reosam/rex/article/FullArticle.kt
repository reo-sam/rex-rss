package io.github.reosam.rex.article

import io.github.reosam.rex.data.wordCount
import io.github.reosam.rex.source.FetchedPage
import io.github.reosam.rex.source.PageException
import io.github.reosam.rex.source.isWebAddress
import io.github.reosam.rex.ui.escapeHtml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.cancellation.CancellationException

/** The article Readability found on a page, cleaned for the reader, and the page's own lead image. */
data class PageArticle(val content: String, val leadImage: String?)

/**
 * Finds the article on [html] with Readability4J and cleans it: no scripts, styles, forms, frames or
 * event handlers; links and images made absolute against [pageUrl]. Null when there is no article.
 */
expect fun extractArticle(html: String, pageUrl: String): PageArticle?

/** The line that ends a full article the site cut short. It opens the post in the browser. */
const val CONTINUES_ON_SITE = "Continues on the site"

/**
 * Fewer words than this and a page's article counts as cut short: a summary, a teaser or a paywall's
 * opening. Only judged when the fallback ran, so a short post Miniflux loads whole never gets the line.
 */
const val ARTICLE_MIN_WORDS = 300

fun continuesOnSiteHtml(postUrl: String): String =
    """<p class="rex-continues"><a href="${escapeHtml(postUrl.trim().substringBefore('#'))}">$CONTINUES_ON_SITE</a></p>"""

/** What Full article shows, and where it came from. */
data class FullArticleResult(val content: String, val fromPhone: Boolean, val continuesOnSite: Boolean)

/**
 * The full article for a post whose feed version is [feedContent]:
 *
 * 1. Miniflux's fetch ([server]). When it returns at least as much text as the feed, that's the article.
 * 2. Otherwise (it failed, or returned less), the phone fetches the page itself ([fetchPage]) and
 *    extracts the article. The longest of Miniflux's text, the extract and the feed version is shown.
 * 3. When the fallback ran and the page's structured data marks it not free, or the text shown is
 *    still shorter than an article, it ends with [CONTINUES_ON_SITE].
 *
 * Throws when neither Miniflux nor the phone got an article, so the reader keeps the feed version.
 */
suspend fun loadFullArticle(
    feedContent: String,
    postUrl: String,
    /** Miniflux's copy; null in phone-only mode, which goes straight to the page. */
    server: (suspend () -> String)?,
    fetchPage: suspend (String) -> FetchedPage,
): FullArticleResult {
    val feedWords = wordCount(feedContent)
    var failure: Exception? = null
    val fromServer = if (server == null) null else try {
        server()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        failure = e
        null
    }
    if (fromServer != null && wordCount(fromServer) >= feedWords) return FullArticleResult(fromServer, false, false)

    val page = if (!isWebAddress(postUrl)) null else try {
        fetchPage(postUrl.trim())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (failure == null) failure = e
        null
    }
    val extract = page?.let { p -> withContext(Dispatchers.Default) { extractArticle(p.html, p.url) } }
        ?.takeIf { wordCount(it.content) > 0 }
    if (fromServer == null && extract == null) throw failure ?: PageException("No article on the page.")

    val notFree = page != null && markedNotFree(page.html)
    var fromPage = extract?.content
    // A paywalled page's lead photo is often only in its metadata, outside the article markup
    if (fromPage != null && notFree && extract.leadImage != null && !fromPage.contains("<img", ignoreCase = true)) {
        fromPage = """<figure><img src="${escapeHtml(extract.leadImage)}" alt=""></figure>""" + "\n" + fromPage
    }
    val best = listOfNotNull(fromServer, fromPage, feedContent).maxBy { wordCount(it) }
    val cutShort = notFree || wordCount(best) < ARTICLE_MIN_WORDS
    val content = if (cutShort) best + "\n" + continuesOnSiteHtml(postUrl) else best
    return FullArticleResult(content, fromPhone = best === fromPage, continuesOnSite = cutShort)
}

private val ldJsonScript = Regex(
    """<script\b[^>]*type\s*=\s*["']?application/ld\+json["']?[^>]*>(.*?)</script\s*>""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
)
private val notFreeText = Regex(""""isAccessibleForFree"\s*:\s*"?false"?""", RegexOption.IGNORE_CASE)
private val notFreeMicrodata = Regex(
    """<meta\b[^>]*itemprop\s*=\s*["']?isAccessibleForFree["']?[^>]*content\s*=\s*["']?false""",
    RegexOption.IGNORE_CASE,
)
private val lenientJson = Json { isLenient = true }

/**
 * True when the page's structured data says its article isn't free to read: schema.org's
 * `isAccessibleForFree: false` in JSON-LD (at any depth, as Google's paywall markup nests it) or in
 * microdata.
 */
fun markedNotFree(html: String): Boolean {
    if (notFreeMicrodata.containsMatchIn(html)) return true
    return ldJsonScript.findAll(html).any { match ->
        val block = match.groupValues[1]
        val json = try {
            lenientJson.parseToJsonElement(block.trim())
        } catch (e: Exception) {
            null
        }
        if (json != null) notFreeIn(json) else notFreeText.containsMatchIn(block)
    }
}

private fun notFreeIn(e: JsonElement): Boolean = when (e) {
    is JsonObject -> e.entries.any { (key, value) ->
        (key == "isAccessibleForFree" && value is JsonPrimitive && value.content.equals("false", ignoreCase = true)) ||
            notFreeIn(value)
    }
    is JsonArray -> e.any(::notFreeIn)
    else -> false
}
