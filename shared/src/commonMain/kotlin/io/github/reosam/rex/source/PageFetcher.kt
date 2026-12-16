package io.github.reosam.rex.source

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.request
import io.ktor.http.HttpHeaders
import io.ktor.http.charset
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.charsets.Charsets
import io.ktor.utils.io.charsets.decode
import io.ktor.utils.io.readBuffer
import kotlin.coroutines.cancellation.CancellationException

/** A web page as the phone downloaded it: the address it ended at after redirects, and its HTML. */
data class FetchedPage(val url: String, val html: String)

/** Downloads a post's own page on the phone, for the full-article fallback. */
fun interface PageFetcher {
    suspend fun fetch(url: String): FetchedPage
}

/** Why the phone couldn't load a page. */
class PageException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The user agent of Chrome on an Android phone, as Chrome itself reduces it. Sites get an ordinary
 * mobile visitor: no Rex name, no cookies, no referrer.
 */
const val MOBILE_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36"

/** Pages larger than this are refused; an article page is rarely over 2 MB. */
const val MAX_PAGE_BYTES = 5 * 1024 * 1024

/**
 * [PageFetcher] over HTTP. Sends no cookies and keeps none: Ktor only handles cookies with its
 * HttpCookies plugin, which isn't installed, and OkHttp's default cookie jar is empty.
 */
class HttpPageFetcher(engineClient: () -> HttpClient = { defaultHttpClient() }) : PageFetcher {
    private val client by lazy {
        engineClient().config {
            followRedirects = true
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                requestTimeoutMillis = 30_000
                socketTimeoutMillis = 20_000
            }
        }
    }

    override suspend fun fetch(url: String): FetchedPage {
        if (!isWebAddress(url)) throw PageException("Not a web address.")
        try {
            return client.prepareGet(url) {
                header(HttpHeaders.UserAgent, MOBILE_USER_AGENT)
                header(HttpHeaders.Accept, "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            }.execute { response ->
                if (!response.status.isSuccess()) throw PageException("The site answered ${response.status.value}.")
                val length = response.contentLength()
                if (length != null && length > MAX_PAGE_BYTES) throw PageException("The page is too large.")
                val body = response.bodyAsChannel().readBuffer(MAX_PAGE_BYTES + 1L)
                if (body.size > MAX_PAGE_BYTES) throw PageException("The page is too large.")
                val charset = response.charset() ?: Charsets.UTF_8
                FetchedPage(response.request.url.toString(), charset.newDecoder().decode(body))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: PageException) {
            throw e
        } catch (e: Exception) {
            throw PageException("Couldn't load the page.", e)
        }
    }
}

/** True for http and https addresses, the only ones Rex fetches or links to. */
fun isWebAddress(url: String): Boolean {
    val u = url.trim()
    return u.startsWith("https://", ignoreCase = true) || u.startsWith("http://", ignoreCase = true)
}
