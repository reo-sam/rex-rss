package io.github.reosam.rex.local

import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import kotlinx.io.readByteArray

/** Feeds larger than this are refused. */
const val MAX_FEED_BYTES = 5 * 1024 * 1024

/** Each feed gets this long, redirects included. */
const val FEED_TIMEOUT_MS = 20_000L

/** The HTTP fetcher, with phone-only mode's limits (20 s, 5 MB), on this platform's Ktor engine. */
fun httpFeedFetcher(userAgent: String): FeedFetcher = HttpFeedFetcher(userAgent)

/**
 * Phone-only mode's HTTP fetching. Follows up to five redirects itself, so a permanent one (301, 308) can
 * move the stored address while a temporary one (302, 303, 307) leaves it. Sends no cookies and keeps
 * none. The answer's ETag and Last-Modified come back for the next request's If-None-Match and
 * If-Modified-Since.
 */
class HttpFeedFetcher(
    private val userAgent: String,
    private val timeoutMs: Long = FEED_TIMEOUT_MS,
    private val maxBytes: Int = MAX_FEED_BYTES,
    engineClient: () -> HttpClient = { io.github.reosam.rex.source.defaultHttpClient() },
) : FeedFetcher {
    private val client by lazy {
        engineClient().config {
            followRedirects = false
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = timeoutMs
                requestTimeoutMillis = timeoutMs
                socketTimeoutMillis = timeoutMs
            }
        }
    }

    override suspend fun fetch(url: String, etag: String?, lastModified: String?): FeedResponse = try {
        withTimeout(timeoutMs) { follow(url, etag, lastModified) }
    } catch (e: TimeoutCancellationException) {
        throw FeedFetchException("the site took too long to answer", cause = e)
    } catch (e: CancellationException) {
        throw e
    } catch (e: FeedFetchException) {
        throw e
    } catch (e: HttpRequestTimeoutException) {
        throw FeedFetchException("the site took too long to answer", cause = e)
    } catch (e: IOException) {
        val timedOut = generateSequence<Throwable>(e) { it.cause }.any { it is SocketTimeoutException }
        if (timedOut) throw FeedFetchException("the site took too long to answer", cause = e)
        throw FeedFetchException("couldn't reach the site", noNetwork = true, cause = e)
    } catch (e: Exception) {
        throw FeedFetchException("couldn't reach the site", noNetwork = true, cause = e)
    }

    private suspend fun follow(start: String, etag: String?, lastModified: String?): FeedResponse {
        var url = start
        var movedTo: String? = null
        var permanentSoFar = true
        repeat(MAX_REDIRECTS + 1) {
            if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
                throw FeedFetchException("the address isn't a web address")
            }
            val step = client.prepareGet(url) {
                header(HttpHeaders.UserAgent, userAgent)
                header(HttpHeaders.Accept,
                    "application/rss+xml, application/atom+xml, application/feed+json, application/json;q=0.9, application/xml;q=0.9, text/xml;q=0.9, */*;q=0.8")
                // Validators belong to the address they came from; a redirect's target gets them too, which
                // is harmless and lets a moved feed still answer 304
                etag?.let { header(HttpHeaders.IfNoneMatch, it) }
                lastModified?.let { header(HttpHeaders.IfModifiedSince, it) }
            }.execute { response ->
                val status = response.status.value
                when {
                    status in REDIRECTS -> {
                        val location = response.headers[HttpHeaders.Location]
                            ?: throw FeedFetchException("the site answered $status without an address")
                        Step.Redirect(resolveAgainst(url, location), permanent = status == 301 || status == 308)
                    }
                    status == 304 -> Step.Done(FeedResponse.NotModified(movedTo,
                        response.headers[HttpHeaders.ETag], response.headers[HttpHeaders.LastModified]))
                    status in 200..299 -> {
                        val length = response.contentLength()
                        if (length != null && length > maxBytes) throw tooLarge()
                        val body = response.bodyAsChannel().readBuffer(maxBytes + 1L)
                        if (body.size > maxBytes) throw tooLarge()
                        Step.Done(FeedResponse.Fetched(url, movedTo,
                            response.headers[HttpHeaders.ETag], response.headers[HttpHeaders.LastModified],
                            body.readByteArray()))
                    }
                    else -> throw FeedFetchException("the site answered $status")
                }
            }
            when (step) {
                is Step.Done -> return step.response
                is Step.Redirect -> {
                    if (step.permanent && permanentSoFar) movedTo = step.to else permanentSoFar = false
                    url = step.to
                }
            }
        }
        throw FeedFetchException("the site sent too many redirects")
    }

    private fun tooLarge() = FeedFetchException("the feed is larger than ${maxBytes / (1024 * 1024)} MB")

    private sealed class Step {
        class Done(val response: FeedResponse) : Step()
        class Redirect(val to: String, val permanent: Boolean) : Step()
    }

    private companion object {
        const val MAX_REDIRECTS = 5
        val REDIRECTS = setOf(301, 302, 303, 307, 308)

        fun resolveAgainst(base: String, location: String): String =
            runCatching { Uri.parse(base).resolve(location.trim()).toString() }.getOrElse {
                throw FeedFetchException("the site redirected to an address that doesn't work")
            }
    }
}
