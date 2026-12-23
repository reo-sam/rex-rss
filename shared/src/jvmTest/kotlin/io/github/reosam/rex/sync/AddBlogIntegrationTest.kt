package io.github.reosam.rex.sync

import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.Level
import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.source.SourceException
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Add a blog with Miniflux (M8), against the test Miniflux from docs/testing.md: discover, create, sync, the
 * level for new blogs, and Unsubscribe. The blog is made up here and put beside the generated feeds, in the folder the test
 * feed server serves (REX_TEST_FEEDS); the server and the folder are left as they were found. Does nothing
 * without REX_TEST_SERVER, REX_TEST_USER, REX_TEST_PASSWORD and REX_TEST_FEEDS, which CI's test-server job sets.
 */
class AddBlogIntegrationTest {
    private val server = System.getenv("REX_TEST_SERVER")
    private val folder = System.getenv("REX_TEST_FEEDS")
    private val http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()

    /** The feed server's address inside the test network, as Miniflux reaches it. */
    private val site = "http://feeds/rex-add-a-blog"

    private val files = mapOf(
        "rex-add-a-blog.html" to """<html><head><title>A made-up post</title>
            <link rel="alternate" type="application/atom+xml" title="Made-up blog" href="$site.xml">
            <link rel="alternate" type="application/atom+xml" title="Comments on Made-up blog" href="$site-comments.xml">
            </head><body><p>A post.</p></body></html>""",
        "rex-add-a-blog.xml" to """<?xml version="1.0" encoding="utf-8"?><feed xmlns="http://www.w3.org/2005/Atom">
            <title>Made-up blog</title><id>$site</id><link href="$site.html"/><updated>2026-12-20T10:00:00Z</updated>
            <entry><id>$site/1</id><title>First</title><link href="$site.html?1"/><updated>2026-12-19T10:00:00Z</updated>
            <content type="html">&lt;p&gt;One&lt;/p&gt;</content></entry>
            <entry><id>$site/2</id><title>Second</title><link href="$site.html?2"/><updated>2026-12-20T10:00:00Z</updated>
            <content type="html">&lt;p&gt;Two&lt;/p&gt;</content></entry></feed>""",
        "rex-add-a-blog-nofeed.html" to "<html><head><title>No feed here</title></head><body></body></html>",
    )

    @Test
    fun aSharedPageIsFoundSubscribedAndSyncedOnTheLevelForNewBlogs() = runBlocking {
        if (server.isNullOrEmpty() || folder.isNullOrEmpty()) {
            println("AddBlogIntegrationTest: REX_TEST_SERVER or REX_TEST_FEEDS not set, nothing to do")
            return@runBlocking
        }
        files.forEach { (name, text) -> File(folder, name).writeText(text) }
        val (keyId, key) = createApiKey()
        var added: Long? = null
        try {
            val rex = RexApp(jvmDatabase(null), MemorySecretStore())
            rex.signIn(server, key)
            rex.repo.newBlogLevel = Level.Shelf
            rex.sync()
            val before = rex.db.rexQueries.allFeeds().executeAsList().count { it.removed == 0L }
            rex.repo.newBlogLevel = Level.Quiet

            // A blog already on the server is followed, by its feed's address
            val known = rex.db.rexQueries.allFeeds().executeAsList().first()
            assertEquals(known.id, assertIs<RexApp.BlogLookup.Followed>(rex.lookUp(known.feedUrl)).blog.id)

            // A post's page: the feed it links to, without the comments
            val found = assertIs<RexApp.BlogLookup.Found>(rex.lookUp("$site.html"))
            assertEquals(listOf("$site.xml"), found.feeds.map { it.url })
            assertEquals("Made-up blog", found.feeds.single().title)
            assertTrue(found.categories.isNotEmpty())
            // The server's first category is the first Rex lists: it's the one used when none is named
            val id = rex.addBlog(found.feeds.single())
            added = id
            assertEquals(found.categories.first().id, rex.db.rexQueries.feedById(id).executeAsOne().categoryId)

            assertEquals("Made-up blog", rex.repo.feed(id)?.title)
            assertEquals(Level.Quiet, rex.repo.level(id))
            assertEquals(listOf("Second", "First"), rex.repo.blogPage(id, 50, 0).map { it.title })
            assertEquals(before + 1, rex.db.rexQueries.allFeeds().executeAsList().count { it.removed == 0L })

            // Now it is followed, by its page and its feed
            assertEquals(id, assertIs<RexApp.BlogLookup.Followed>(rex.lookUp("$site.html")).blog.id)
            assertEquals(id, assertIs<RexApp.BlogLookup.Followed>(rex.lookUp("$site.xml")).blog.id)

            // The server's refusals, in its own words
            val again = assertFailsWith<SourceException.Server> { rex.addBlog(found.feeds.single()) }
            assertEquals("This feed already exists.", again.detail)
            val gone = assertFailsWith<SourceException.Server> { rex.lookUp("$site-gone.html") }
            println("AddBlogIntegrationTest: a missing page: ${gone.detail}")
            assertEquals("Found no feed at that address.",
                assertFailsWith<io.github.reosam.rex.local.DiscoveryException> { rex.lookUp("$site-nofeed.html") }.message)

            // Unsubscribed from in Rex: the server has everything until Undo has run out, then nothing of it
            val posts = rex.repo.blogPage(id, 50, 0).map { it.id }
            rex.repo.setStarred(posts.first(), true)
            assertEquals(1, rex.savedPosts(id)) // sends the star first
            assertTrue(get("entries/${posts.first()}").body().contains("\"starred\":true"))
            rex.startUnsubscribing(id)
            rex.sync(forceFull = true)
            assertNull(rex.followedBlog("$site.xml"))
            assertEquals(200, get("feeds/$id").statusCode())
            rex.undoUnsubscribe(id)
            assertEquals(id, rex.followedBlog("$site.xml")?.id)
            rex.startUnsubscribing(id)
            assertTrue(rex.finishUnsubscribing(id))
            added = null
            assertEquals(404, get("feeds/$id").statusCode())
            assertEquals(List(posts.size) { 404 }, posts.map { get("entries/$it").statusCode() }, "every post is gone, the starred one too")
            rex.sync(forceFull = true)
            assertNull(rex.followedBlog("$site.xml"))
            assertEquals(before, rex.db.rexQueries.allFeeds().executeAsList().count { it.removed == 0L })
            println("AddBlogIntegrationTest: unsubscribed: the feed and its ${posts.size} posts, one starred, answer 404")

            // Subscribed to again, its posts come afresh: unread, unstarred, under other numbers
            val back = rex.addBlog(found.feeds.single())
            added = back
            val afresh = rex.repo.blogPage(back, 50, 0)
            assertEquals(listOf("Second", "First"), afresh.map { it.title })
            assertTrue(afresh.none { it.read || it.id in posts || rex.repo.post(it.id)!!.starred })

            // Deleted on the server's own pages meanwhile: Rex finds it gone, which is what was asked for
            rex.startUnsubscribing(back)
            deleteFeed(back)
            added = null
            assertTrue(rex.finishUnsubscribing(back))
            rex.sync()
            assertNull(rex.followedBlog("$site.xml"))
            println("AddBlogIntegrationTest: found, subscribed, synced and unsubscribed from again")
        } finally {
            added?.let { deleteFeed(it) }
            deleteApiKey(keyId)
            files.keys.forEach { File(folder, it).delete() }
        }
    }

    private fun basic(): String {
        val user = System.getenv("REX_TEST_USER") ?: "admin"
        val pass = System.getenv("REX_TEST_PASSWORD") ?: "test123"
        return "Basic " + Base64.getEncoder().encodeToString("$user:$pass".toByteArray())
    }

    private fun send(request: HttpRequest.Builder): HttpResponse<String> =
        http.send(request.header("Authorization", basic()).build(), HttpResponse.BodyHandlers.ofString())

    private fun createApiKey(): Pair<Long, String> {
        val r = send(HttpRequest.newBuilder(URI("$server/v1/api-keys")).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("""{"description":"rex-add-blog-test-${System.nanoTime()}"}""")))
        assertEquals(201, r.statusCode(), r.body())
        return Regex("\"id\":(\\d+)").find(r.body())!!.groupValues[1].toLong() to
            Regex("\"token\":\"([^\"]+)\"").find(r.body())!!.groupValues[1]
    }

    private fun deleteApiKey(id: Long) {
        send(HttpRequest.newBuilder(URI("$server/v1/api-keys/$id")).DELETE())
    }

    private fun get(path: String): HttpResponse<String> = send(HttpRequest.newBuilder(URI("$server/v1/$path")).GET())

    private fun deleteFeed(id: Long) {
        assertEquals(204, send(HttpRequest.newBuilder(URI("$server/v1/feeds/$id")).DELETE()).statusCode())
    }
}
