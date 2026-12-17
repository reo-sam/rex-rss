package io.github.reosam.rex.local

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BareAddressTest {
    @Test
    fun aDomainTypedBareAlsoTriesItsWwwForm() {
        assertEquals("https://www.oneusefulthing.org", FeedDiscovery.wwwVariant("oneusefulthing.org", "https://oneusefulthing.org"))
        assertEquals("https://www.example.com/blog/", FeedDiscovery.wwwVariant("example.com/blog/", "https://example.com/blog/"))
        // A full address, a www. one, an IP address or a local server is taken as typed
        assertNull(FeedDiscovery.wwwVariant("https://oneusefulthing.org", "https://oneusefulthing.org"))
        assertNull(FeedDiscovery.wwwVariant("www.oneusefulthing.org", "https://www.oneusefulthing.org"))
        assertNull(FeedDiscovery.wwwVariant("192.168.1.5", "https://192.168.1.5"))
        assertNull(FeedDiscovery.wwwVariant("localhost:8080", "https://localhost:8080"))
    }

    @Test
    fun whenTheBareDomainFailsTheWwwFormIsFoundAndSubscribed() = runBlocking {
        val asked = mutableListOf<String>()
        val atom = """<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom"><title>Useful</title>""" +
            """<entry><id>1</id><title>One</title><link href="https://www.example.org/p/one"/><updated>2026-12-01T00:00:00Z</updated></entry></feed>"""
        val fetcher = FeedFetcher { url, _, _ ->
            asked += url
            when (url) {
                "https://example.org" -> throw FeedFetchException("couldn't reach the site")
                "https://www.example.org" -> FeedResponse.Fetched(url, null, null, null,
                    """<html><head><link rel="alternate" type="application/atom+xml" href="/feed"></head></html>""".encodeToByteArray())
                "https://www.example.org/feed" -> FeedResponse.Fetched(url, null, null, null, atom.encodeToByteArray())
                else -> throw FeedFetchException("not found")
            }
        }
        val found = FeedDiscovery(fetcher).discover("example.org").single()
        assertEquals("https://www.example.org/feed", found.url)
        assertEquals(listOf("https://example.org", "https://www.example.org"), asked.take(2))
    }
}
