package io.github.reosam.rex.source

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.client.request.HttpRequestData
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MinifluxSourceTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private val requests = mutableListOf<HttpRequestData>()

    private fun source(handler: suspend io.ktor.client.engine.mock.MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData) =
        MinifluxSource("http://100.64.1.2:8080/", "secret", HttpClient(MockEngine { req -> requests += req; handler(req) }))

    @Test
    fun sendsKeyAndReadsEntries() = runTest {
        val s = source {
            respond(
                """{"total":1,"entries":[{"id":7,"feed_id":3,"status":"read","title":"T","url":"https://x/7",
                   "published_at":"2026-12-01T10:00:00-05:00","changed_at":"2026-12-04T05:15:48.769785Z",
                   "content":"<p>a b c</p>","starred":true,"extra":1}]}""",
                HttpStatusCode.OK, jsonHeaders,
            )
        }
        val page = s.entries(EntryQuery(afterEntryId = 5, changedAfterEpochSeconds = 1700000000))
        val e = page.entries.single()
        assertEquals(7, e.id); assertTrue(e.read); assertTrue(e.starred)
        assertEquals(1796137200000, e.published) // 2026-12-01T15:00Z
        val url = requests.single().url
        assertEquals("secret", requests.single().headers["X-Auth-Token"])
        assertEquals("/v1/entries", url.encodedPath)
        assertEquals("5", url.parameters["after_entry_id"])
        assertEquals("1700000000", url.parameters["changed_after"])
        assertEquals("1000", url.parameters["limit"])
        assertEquals("id", url.parameters["order"])
    }

    @Test
    fun readsWhichIconEachFeedHas() = runTest {
        val s = source {
            respond(
                """[{"id":1,"title":"A","site_url":"https://a.example","feed_url":"https://a.example/f","category":{"id":2,"title":"All"},
                    "icon":{"feed_id":1,"icon_id":7,"external_icon_id":"abc"}},
                    {"id":2,"title":"B","icon":null},{"id":3,"title":"C","icon":{"feed_id":3,"icon_id":0}},{"id":4,"title":"D"}]""",
                HttpStatusCode.OK, jsonHeaders,
            )
        }
        assertEquals(listOf("miniflux-7", null, null, null), s.feeds().map { it.icon })
    }

    @Test
    fun readsAnIconAndSaysWhenThereIsNone() = runTest {
        fun answer(data: String) = source { respond("""{"id":7,"mime_type":"image/png","data":"$data"}""", HttpStatusCode.OK, jsonHeaders) }
        assertEquals(listOf<Byte>(1, 2, 3, 4), answer("image/png;base64,AQIDBA==").icon("miniflux-7")!!.toList())
        assertEquals("/v1/icons/7", requests.last().url.encodedPath)
        assertEquals("secret", requests.last().headers["X-Auth-Token"])
        assertEquals(listOf<Byte>(1, 2, 3, 4), answer("data:image/png;base64,AQIDBA").icon("miniflux-7")!!.toList())
        assertEquals(null, answer("image/png;base64,").icon("miniflux-7"))
        assertEquals(null, answer("image/png").icon("miniflux-7"))
        assertEquals(null, source { respond("""{"error_message":"Resource Not Found"}""", HttpStatusCode.NotFound, jsonHeaders) }.icon("miniflux-7"))
        // Too large to take
        assertEquals(null, answer("image/png;base64," + "A".repeat(io.github.reosam.rex.data.MAX_ICON_BYTES * 2)).icon("miniflux-7"))
        // Anything but Miniflux saying so is no answer about the icon
        assertFailsWith<SourceException.NotMiniflux> { source { respond("404 page not found", HttpStatusCode.NotFound) }.icon("miniflux-7") }
        assertFailsWith<SourceException.Unreachable> { source { throw IOException("no network") }.icon("miniflux-7") }
    }

    @Test
    fun fullArticleUsesFetchContentWithoutSavingOnTheServer() = runTest {
        val s = source { respond("""{"content":"<p>The whole column</p>","reading_time":12}""", HttpStatusCode.OK, jsonHeaders) }
        assertEquals("<p>The whole column</p>", s.fullArticle(42))
        val req = requests.single()
        assertEquals(HttpMethod.Get, req.method)
        assertEquals("/v1/entries/42/fetch-content", req.url.encodedPath)
        assertEquals(null, req.url.parameters["update_content"])
    }

    @Test
    fun fullArticleFailsWhenMinifluxCantLoadThePage() = runTest {
        val s = source { respond("""{"error_message":"scraper: unable to fetch"}""", HttpStatusCode.InternalServerError, jsonHeaders) }
        assertFailsWith<SourceException.Server> { s.fullArticle(42) }
        val empty = source { respond("""{"content":"","reading_time":0}""", HttpStatusCode.OK, jsonHeaders) }
        assertFailsWith<SourceException.Server> { empty.fullArticle(42) }
    }

    @Test
    fun readsTheStarAndTogglesItWithTheBookmarkEndpoint() = runTest {
        val s = source { req ->
            when {
                req.url.encodedPath == "/v1/entries/9" -> respond("""{"id":9,"feed_id":1,"starred":true}""", HttpStatusCode.OK, jsonHeaders)
                req.url.encodedPath == "/v1/entries/10" -> respond("""{"error_message":"Not Found"}""", HttpStatusCode.NotFound, jsonHeaders)
                else -> respond("", HttpStatusCode.NoContent)
            }
        }
        assertEquals(true, s.isStarred(9))
        assertEquals(null, s.isStarred(10))
        s.toggleStarred(9)
        val put = requests.last()
        assertEquals(HttpMethod.Put, put.method)
        assertEquals("/v1/entries/9/bookmark", put.url.encodedPath)
    }

    @Test
    fun putsStatus() = runTest {
        val s = source { respond("", HttpStatusCode.NoContent) }
        s.setRead(listOf(1, 2), true)
        val req = requests.single()
        assertEquals(HttpMethod.Put, req.method)
        assertEquals("""{"entry_ids":[1,2],"status":"read"}""", req.body.toByteArray().decodeToString())
    }

    @Test
    fun discoversFeedsAndSubscribes() = runTest {
        val s = source { req ->
            if (req.url.encodedPath == "/v1/discover") {
                respond("""[{"title":"Posts","url":"https://blog.example/feed","type":"atom"}]""", HttpStatusCode.OK, jsonHeaders)
            } else respond("""{"feed_id":262}""", HttpStatusCode.Created, jsonHeaders)
        }
        assertEquals(listOf(RemoteFoundFeed("https://blog.example/feed", "Posts")), s.discover("https://blog.example/a-post"))
        assertEquals(HttpMethod.Post, requests.last().method)
        assertEquals("""{"url":"https://blog.example/a-post"}""", requests.last().body.toByteArray().decodeToString())
        assertEquals(262, s.createFeed("https://blog.example/feed", 22))
        assertEquals("/v1/feeds", requests.last().url.encodedPath)
        assertEquals("""{"feed_url":"https://blog.example/feed","category_id":22}""", requests.last().body.toByteArray().decodeToString())
        // Without a category the server uses its first
        s.createFeed("https://blog.example/feed", null)
        assertEquals("""{"feed_url":"https://blog.example/feed"}""", requests.last().body.toByteArray().decodeToString())
    }

    @Test
    fun deletingAFeedAsksForItByNumberAndOneAlreadyGoneIsNoError() = runTest {
        val s = source { respond("", HttpStatusCode.NoContent) }
        s.deleteFeed(262)
        assertEquals(HttpMethod.Delete, requests.last().method)
        assertEquals("/v1/feeds/262", requests.last().url.encodedPath)
        source { respond("""{"error_message":"Resource Not Found"}""", HttpStatusCode.NotFound, jsonHeaders) }.deleteFeed(262)
        // Anything but Miniflux saying so leaves the blog where it is
        assertFailsWith<SourceException.NotMiniflux> { source { respond("404 page not found", HttpStatusCode.NotFound) }.deleteFeed(262) }
        assertFailsWith<SourceException.NotMiniflux> {
            source { respond("<html>Sign in to the Wi-Fi</html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html")) }.deleteFeed(262)
        }
        assertFailsWith<SourceException.Unauthorized> {
            source { respond("""{"error_message":"Access Unauthorized"}""", HttpStatusCode.Unauthorized, jsonHeaders) }.deleteFeed(262)
        }
    }

    @Test
    fun starredPostsAreCountedWithoutFetchingThem() = runTest {
        val s = source { respond("""{"total":7,"entries":[{"id":1,"feed_id":262,"starred":true}]}""", HttpStatusCode.OK, jsonHeaders) }
        assertEquals(7, s.starredCount(262))
        assertEquals("/v1/feeds/262/entries", requests.last().url.encodedPath)
        assertEquals("true", requests.last().url.parameters["starred"])
        assertEquals("1", requests.last().url.parameters["limit"])
    }

    @Test
    fun discoveryTellsNoFeedFromAServersError() = runTest {
        val none = source { respond("""{"error_message":"Resource Not Found"}""", HttpStatusCode.NotFound, jsonHeaders) }
        assertEquals(emptyList(), none.discover("https://blog.example/"))
        val old = source { respond("404 page not found", HttpStatusCode.NotFound) }
        assertFailsWith<SourceException.NotMiniflux> { old.discover("https://blog.example/") }
        val broken = source { respond("""{"error_message":"This website is unreachable"}""", HttpStatusCode.InternalServerError, jsonHeaders) }
        assertEquals("This website is unreachable", assertFailsWith<SourceException.Server> { broken.discover("https://blog.example/") }.detail)
        val refused = source { respond("""{"error_message":"This feed already exists."}""", HttpStatusCode.BadRequest, jsonHeaders) }
        assertEquals("This feed already exists.", assertFailsWith<SourceException.Server> { refused.createFeed("https://blog.example/feed", 1) }.detail)
    }

    @Test
    fun wrongKeyIsUnauthorized() = runTest {
        val s = source { respond("""{"error_message":"Access Unauthorized"}""", HttpStatusCode.Unauthorized, jsonHeaders) }
        assertFailsWith<SourceException.Unauthorized> { s.me() }
    }

    @Test
    fun aWebPageIsNotMiniflux() = runTest {
        val s = source { respond("<html>hello</html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html")) }
        assertFailsWith<SourceException.NotMiniflux> { s.me() }
        val s404 = source { respond("not found", HttpStatusCode.NotFound) }
        assertFailsWith<SourceException.NotMiniflux> { s404.me() }
    }

    @Test
    fun noAnswerIsUnreachable() = runTest {
        val s = source { throw IOException("connect timed out") }
        assertFailsWith<SourceException.Unreachable> { s.me() }
    }

    @Test
    fun addressesAreNormalized() {
        assertEquals("http://100.64.1.2:8080", normalizeServerUrl(" 100.64.1.2:8080/ "))
        assertEquals("https://rss.example.org", normalizeServerUrl("https://rss.example.org/"))
    }
}
