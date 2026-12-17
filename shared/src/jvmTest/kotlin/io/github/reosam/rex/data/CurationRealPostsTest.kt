package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase
import io.github.reosam.rex.source.MinifluxSource
import io.github.reosam.rex.sync.SyncEngine
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * M5's tags, rules and search over every post in the owner's export, as the seeded test Miniflux serves
 * them. Runs only in CI's test-server job (REX_TEST_SERVER set), and does nothing elsewhere.
 *
 * The posts are private and this repository and its CI logs are public: everything this test prints or
 * puts in a failure message is a count or a post's id, never a title, tag, blog name, word or address.
 */
class CurationRealPostsTest {
    private val server = System.getenv("REX_TEST_SERVER")
    private val http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()
    private val json = Json { ignoreUnknownKeys = true }

    private fun skip(): Boolean {
        if (!server.isNullOrEmpty()) return false
        println("CurationRealPostsTest: REX_TEST_SERVER not set, nothing to do")
        return true
    }

    /** Step 1: every post is in the search index, and carries exactly the tags Miniflux has for it. */
    @Test
    fun everyPostIsIndexedAndKeepsItsTags() = runBlocking {
        if (skip()) return@runBlocking
        withKey { key ->
            val db = synced(key)
            val q = db.rexQueries
            val ids = q.allEntryIds().executeAsList()
            assertEquals(443, ids.size, "posts")
            val missing = ids.filter { q.isIndexed(it).executeAsOne() == 0L }
            assertEquals(443L, q.indexedCount().executeAsOne(), "posts in the search index")
            assertTrue(missing.isEmpty(), "posts missing from the search index: ${missing.take(20)}")

            val serverTags = minifluxTags(key)
            assertEquals(443, serverTags.size, "posts from Miniflux")
            val problems = mutableListOf<String>()
            var tagged = 0
            var tagRows = 0
            for ((id, tags) in serverTags) {
                val want = cleanTags(tags).map { it.lowercase() }.sorted()
                val have = q.tagsOf(id).executeAsList().map { it.lowercase() }.sorted()
                if (want.isNotEmpty()) tagged++
                tagRows += have.size
                if (want != have) problems += "post $id: ${want.size} tags on Miniflux, ${have.size} stored, or they differ"
            }
            println("CurationRealPostsTest: ${ids.size} posts, ${ids.size - missing.size} indexed")
            println("CurationRealPostsTest: $tagged posts with tags, $tagRows tags stored")
            if (problems.isNotEmpty()) {
                problems.take(40).forEach { println("CurationRealPostsTest: $it") }
                fail("${problems.size} posts whose tags differ; the first: ${problems.first()}")
            }
            assertTrue(tagged > 0, "the export's posts have tags, so some stored post should")
        }
    }

    /**
     * Step 2: for each post, a rule on its title's first word hides it, and hides exactly the posts whose
     * titles hold that word as a whole word (checked here with a separate pattern, not Rex's matcher).
     */
    @Test
    fun aRuleOnEachTitlesFirstWordHidesExactlyThePostsWithThatWord() = runBlocking {
        if (skip()) return@runBlocking
        withKey { key ->
            val db = synced(key)
            val repo = RexRepository(db)
            val q = db.rexQueries
            val posts = q.allEntryIds().executeAsList().map { q.entryById(it).executeAsOne() }
            assertEquals(443, posts.size, "posts")
            val problems = mutableListOf<String>()
            var checked = 0
            var noWord = 0
            for (p in posts) {
                val word = matchWords(p.title).firstOrNull()
                if (word == null) { noWord++; continue }
                val pattern = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(word) + "(?![\\p{L}\\p{N}])")
                val expected = posts.filter { pattern.containsMatchIn(it.title.lowercase().replace(Regex("['\u2019\u02BC]"), "")) }
                    .map { it.id }.toSet()
                val (rule, hidden) = repo.addRule(null, RuleKind.TitleContains, word)
                val got = posts.map { it.id }.filter { id -> q.hidingRule(id).executeAsOne().ruleId == rule.id }.toSet()
                if (p.id !in got) problems += "post ${p.id}: not hidden by a rule on its own first word"
                if (got != expected) problems += "post ${p.id}: the rule hid ${got.size} posts, ${expected.size} hold the word (${(got - expected).size} extra, ${(expected - got).size} missed)"
                if (hidden != got.size) problems += "post ${p.id}: reported $hidden hidden, ${got.size} hidden"
                // Home never shows a post the rule hides
                val shown = repo.home(1000).flatMap { b -> b.posts.map { it.id } }.toSet()
                if (shown.any { it in got }) problems += "post ${p.id}: a hidden post still on Home"
                repo.deleteRule(rule.id)
                checked++
            }
            println("CurationRealPostsTest: rules checked for $checked posts, $noWord titles with no word")
            if (problems.isNotEmpty()) {
                problems.take(40).forEach { println("CurationRealPostsTest: $it") }
                fail("${problems.size} problems; the first: ${problems.first()}")
            }
            assertEquals(0L, q.ruleHiddenCounts().executeAsList().size.toLong(), "every rule's posts back")
        }
    }

    private suspend fun synced(key: String): RexDatabase {
        val db = jvmDatabase(null)
        SyncEngine(db).sync(MinifluxSource(server!!, key))
        return db
    }

    /** Each post's tags as Miniflux's API returns them. */
    private fun minifluxTags(key: String): Map<Long, List<String>> {
        val out = HashMap<Long, List<String>>()
        var offset = 0
        while (true) {
            val r = http.send(HttpRequest.newBuilder(URI("$server/v1/entries?limit=500&offset=$offset&order=id&direction=asc"))
                .header("X-Auth-Token", key).GET().build(), HttpResponse.BodyHandlers.ofString())
            assertEquals(200, r.statusCode(), "listing posts")
            val entries = json.parseToJsonElement(r.body()).jsonObject["entries"]?.jsonArray.orEmpty()
            for (e in entries) {
                val o = e.jsonObject
                val tags = (o["tags"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                out[o["id"]!!.jsonPrimitive.long] = tags
            }
            if (entries.size < 500) break
            offset += 500
        }
        return out
    }

    private fun JsonArray?.orEmpty(): List<kotlinx.serialization.json.JsonElement> = this ?: emptyList()

    private suspend fun <T> withKey(block: suspend (String) -> T): T {
        val (id, key) = createApiKey()
        try {
            return block(key)
        } finally {
            deleteApiKey(id)
        }
    }

    private fun basic(): String {
        val user = System.getenv("REX_TEST_USER") ?: "admin"
        val pass = System.getenv("REX_TEST_PASSWORD") ?: "test123"
        return "Basic " + Base64.getEncoder().encodeToString("$user:$pass".toByteArray())
    }

    private fun createApiKey(): Pair<Long, String> {
        val body = """{"description":"rex-curation-${System.nanoTime()}"}"""
        val r = http.send(HttpRequest.newBuilder(URI("$server/v1/api-keys")).header("Authorization", basic())
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString())
        assertEquals(201, r.statusCode(), "creating an API key")
        val o = json.parseToJsonElement(r.body()).jsonObject
        return o["id"]!!.jsonPrimitive.long to o["token"]!!.jsonPrimitive.content
    }

    private fun deleteApiKey(id: Long) {
        http.send(HttpRequest.newBuilder(URI("$server/v1/api-keys/$id")).header("Authorization", basic()).DELETE().build(),
            HttpResponse.BodyHandlers.discarding())
    }
}
