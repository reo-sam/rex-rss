package io.github.reosam.rex.sync

import io.github.reosam.rex.data.RexRepository
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.source.MinifluxSource
import io.github.reosam.rex.source.SourceException
import kotlinx.coroutines.runBlocking
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Runs Rex's shared sync code against the seeded test Miniflux from docs/testing.md. Only ever the
 * disposable test server: it needs REX_TEST_SERVER (e.g. http://localhost:8080), REX_TEST_USER and
 * REX_TEST_PASSWORD, and does nothing without them. CI's test-server job sets them after seeding.
 *
 * It leaves the server as it found it: every status it changes is changed back.
 */
class SyncIntegrationTest {
    private val server = System.getenv("REX_TEST_SERVER")
    private val http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()

    @Test
    fun syncAgainstTheSeededTestServer() = runBlocking {
        if (server.isNullOrEmpty()) {
            println("SyncIntegrationTest: REX_TEST_SERVER not set, nothing to do")
            return@runBlocking
        }
        val (keyId, key) = createApiKey()
        try {
            val db = jvmDatabase(null)
            val repo = RexRepository(db)
            val sync = SyncEngine(db)
            val source = MinifluxSource(server, key)
            val q = db.rexQueries

            assertEquals("admin", source.me().username)

            val first = sync.sync(source)
            assertTrue(first.full)
            assertEquals(41, q.allFeeds().executeAsList().count { it.removed == 0L }, "feeds")
            assertEquals(443L, q.entryCount().executeAsOne(), "posts")
            assertEquals(215L, q.countRead().executeAsOne(), "read")
            assertEquals(37L, q.countStarred().executeAsOne(), "starred")
            assertEquals(41, repo.home(2).size)

            val ids = q.allEntryIds().executeAsList()
            val unread = ids.first { q.entryById(it).executeAsOne().read == 0L }
            val read = ids.first { q.entryById(it).executeAsOne().read == 1L }

            // Through Rex's outbox: one post read, one unread, then confirmed on the server
            repo.setRead(unread, true)
            repo.setRead(read, false)
            val second = sync.sync(source)
            assertFalse(second.full)
            assertEquals(2, second.pushed)
            assertEquals(0, repo.pendingOutboxCount())
            assertEquals("read", serverStatus(key, unread))
            assertEquals("unread", serverStatus(key, read))

            // A change made outside Rex (the Miniflux web interface) reaches Rex through changed_after
            Thread.sleep(1100)
            putStatus(key, unread, "unread")
            val third = sync.sync(source)
            assertFalse(third.full)
            assertEquals(0L, q.entryById(unread).executeAsOne().read, "server-side change picked up")

            // Put the server back as seeded: `read` was read before
            repo.setRead(read, true)
            sync.sync(source)
            assertEquals("unread", serverStatus(key, unread))
            assertEquals("read", serverStatus(key, read))
            assertEquals(215L, q.countRead().executeAsOne())

            // Stars through Rex's outbox: one post starred and one unstarred, confirmed on the server
            // (Miniflux's endpoint toggles; the outbox holds the wanted state), then both put back
            val toStar = ids.first { q.entryById(it).executeAsOne().starred == 0L }
            val toUnstar = ids.first { q.entryById(it).executeAsOne().starred == 1L }
            repo.setStarred(toStar, true)
            repo.setStarred(toUnstar, false)
            repo.setStarred(toUnstar, true)   // a double tap
            repo.setStarred(toUnstar, false)
            val starred = sync.sync(source)
            assertEquals(2, starred.pushed)
            assertEquals(0, repo.pendingOutboxCount())
            assertEquals(true, serverStarred(key, toStar))
            assertEquals(false, serverStarred(key, toUnstar))
            // Sending the same wish again changes nothing on the server
            repo.setStarred(toStar, false); repo.setStarred(toStar, true)
            sync.pushOutbox(source)
            assertEquals(true, serverStarred(key, toStar))
            // A star set in the Miniflux web interface reaches Rex
            Thread.sleep(1100)
            toggleOnServer(key, toUnstar)
            sync.sync(source)
            assertEquals(1L, q.entryById(toUnstar).executeAsOne().starred, "server-side star picked up")
            // Back as seeded
            repo.setStarred(toStar, false)
            sync.sync(source)
            assertEquals(false, serverStarred(key, toStar))
            assertEquals(true, serverStarred(key, toUnstar))
            assertEquals(37L, q.countStarred().executeAsOne())

            // Full article: Miniflux's fetch-content endpoint answers for a post, and leaves the server's
            // copy of the post as the feed sent it. Whether the page itself loads depends on the original
            // site being reachable from the server, so either outcome is accepted here.
            val sample = ids.first()
            val before = serverContent(key, sample)
            val outcome = try {
                "loaded ${source.fullArticle(sample).length} characters"
            } catch (e: SourceException.Server) {
                "Miniflux couldn't load the page (${e.message})"
            }
            println("SyncIntegrationTest: full article of post $sample: $outcome")
            assertEquals(before, serverContent(key, sample), "fetching the full article doesn't change the server's copy")
        } finally {
            deleteApiKey(keyId)
        }
    }

    private fun basic(): String {
        val user = System.getenv("REX_TEST_USER") ?: "admin"
        val pass = System.getenv("REX_TEST_PASSWORD") ?: "test123"
        return "Basic " + Base64.getEncoder().encodeToString("$user:$pass".toByteArray())
    }

    private fun send(request: HttpRequest.Builder): HttpResponse<String> =
        http.send(request.build(), HttpResponse.BodyHandlers.ofString())

    private fun createApiKey(): Pair<Long, String> {
        val body = """{"description":"rex-sync-test-${System.nanoTime()}"}"""
        val r = send(HttpRequest.newBuilder(URI("$server/v1/api-keys")).header("Authorization", basic())
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)))
        assertEquals(201, r.statusCode(), r.body())
        val id = Regex("\"id\":(\\d+)").find(r.body())!!.groupValues[1].toLong()
        val token = Regex("\"token\":\"([^\"]+)\"").find(r.body())!!.groupValues[1]
        return id to token
    }

    private fun deleteApiKey(id: Long) {
        send(HttpRequest.newBuilder(URI("$server/v1/api-keys/$id")).header("Authorization", basic()).DELETE())
    }

    private fun serverStatus(key: String, id: Long): String {
        val r = send(HttpRequest.newBuilder(URI("$server/v1/entries/$id")).header("X-Auth-Token", key).GET())
        assertEquals(200, r.statusCode(), r.body())
        return Regex("\"status\":\"(\\w+)\"").find(r.body())!!.groupValues[1]
    }

    private fun serverContent(key: String, id: Long): String {
        val r = send(HttpRequest.newBuilder(URI("$server/v1/entries/$id")).header("X-Auth-Token", key).GET())
        assertEquals(200, r.statusCode(), r.body())
        return Regex("\"content\":\"((?:[^\"\\\\]|\\\\.)*)\"").find(r.body())!!.groupValues[1]
    }

    private fun serverStarred(key: String, id: Long): Boolean {
        val r = send(HttpRequest.newBuilder(URI("$server/v1/entries/$id")).header("X-Auth-Token", key).GET())
        assertEquals(200, r.statusCode(), r.body())
        return Regex("\"starred\":(true|false)").find(r.body())!!.groupValues[1] == "true"
    }

    /** As the web interface's star button does. */
    private fun toggleOnServer(key: String, id: Long) {
        val r = send(HttpRequest.newBuilder(URI("$server/v1/entries/$id/bookmark")).header("X-Auth-Token", key)
            .PUT(HttpRequest.BodyPublishers.noBody()))
        assertEquals(204, r.statusCode(), r.body())
    }

    private fun putStatus(key: String, id: Long, status: String) {
        val r = send(HttpRequest.newBuilder(URI("$server/v1/entries")).header("X-Auth-Token", key)
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString("""{"entry_ids":[$id],"status":"$status"}""")))
        assertEquals(204, r.statusCode(), r.body())
    }
}
