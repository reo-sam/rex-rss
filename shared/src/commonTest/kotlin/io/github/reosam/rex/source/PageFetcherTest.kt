package io.github.reosam.rex.source

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageFetcherTest {
    private val requests = mutableListOf<HttpRequestData>()

    private fun fetcher(status: HttpStatusCode = HttpStatusCode.OK, body: String = "<p>page</p>") = HttpPageFetcher {
        HttpClient(MockEngine { request ->
            requests += request
            respond(body, status, headersOf(
                HttpHeaders.ContentType to listOf("text/html; charset=utf-8"),
                HttpHeaders.SetCookie to listOf("session=abc; Path=/"),
            ))
        })
    }

    @Test
    fun anOrdinaryMobileBrowserWithNoCookies() = runTest {
        val f = fetcher()
        assertEquals("<p>page</p>", f.fetch("https://news.example/a").html)
        f.fetch("https://news.example/b")
        assertEquals(2, requests.size)
        for (r in requests) {
            assertEquals(MOBILE_USER_AGENT, r.headers[HttpHeaders.UserAgent])
            assertTrue("Android" in MOBILE_USER_AGENT && "Mobile" in MOBILE_USER_AGENT)
            // The cookie the site set on the first visit is not sent back
            assertNull(r.headers[HttpHeaders.Cookie])
            assertNull(r.headers[HttpHeaders.Referrer])
        }
    }

    @Test
    fun errorsAndOddAddressesAreRefused() = runTest {
        assertFailsWith<PageException> { fetcher(HttpStatusCode.Forbidden).fetch("https://news.example/a") }
        assertFailsWith<PageException> { fetcher().fetch("file:///etc/passwd") }
        assertFailsWith<PageException> { fetcher().fetch("javascript:alert(1)") }
        assertFailsWith<PageException> { fetcher(body = "x".repeat(MAX_PAGE_BYTES + 10)).fetch("https://news.example/big") }
    }
}
