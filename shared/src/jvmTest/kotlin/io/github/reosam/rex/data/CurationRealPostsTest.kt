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

    /**
     * Step 5: for each post, searching a word from its title and the rarest word of its text both find it,
     * each within a second. Words are the plain a-z and 0-9 ones, so the check doesn't hang on how a
     * tokenizer treats accents; how many posts had none is counted.
     */
    @Test
    fun searchFindsEveryPostByATitleWordAndByARareWordFromItsText() = runBlocking {
        if (skip()) return@runBlocking
        withKey { key ->
            val db = synced(key)
            val repo = RexRepository(db)
            val q = db.rexQueries
            val posts = q.allEntryIds().executeAsList().map { q.entryById(it).executeAsOne() }
            assertEquals(443, posts.size, "posts")
            val plain = Regex("[a-z0-9]+")
            val bodies = posts.associate { p -> p.id to searchWords(q.searchText(p.id).executeAsOneOrNull()?.body.orEmpty()).toSet() }
            val df = HashMap<String, Int>()
            bodies.values.forEach { words -> words.forEach { df[it] = (df[it] ?: 0) + 1 } }
            val problems = mutableListOf<String>()
            var byTitle = 0
            var byText = 0
            var noTitleWord = 0
            var noTextWord = 0
            var slowest = 0L
            fun finds(word: String, id: Long): Boolean {
                val start = System.nanoTime()
                // The finished word, as if typed and followed by a space
                val found = repo.searchPosts("$word ", 100_000).any { it.id == id }
                slowest = maxOf(slowest, (System.nanoTime() - start) / 1_000_000)
                return found
            }
            for (p in posts) {
                val titleWord = searchWords(p.title).filter { plain.matches(it) }.maxByOrNull { it.length }
                if (titleWord == null) noTitleWord++
                else if (finds(titleWord, p.id)) byTitle++
                else problems += "post ${p.id}: not found by a word from its title"

                val textWord = bodies.getValue(p.id).filter { it.length >= 4 && plain.matches(it) }
                    .minWithOrNull(compareBy<String>({ df.getValue(it) }, { -it.length }, { it }))
                if (textWord == null) noTextWord++
                else if (finds(textWord, p.id)) byText++
                else problems += "post ${p.id}: not found by a rare word from its text"
            }
            println("CurationRealPostsTest: search found $byTitle posts by a title word ($noTitleWord titles with no plain word), " +
                "$byText by a rare text word ($noTextWord texts with none); slowest search $slowest ms")
            if (problems.isNotEmpty()) {
                problems.take(40).forEach { println("CurationRealPostsTest: $it") }
                fail("${problems.size} problems; the first: ${problems.first()}")
            }
            assertTrue(slowest < 1000, "every search within a second ($slowest ms)")
            assertTrue(byTitle > 400 && byText > 400, "nearly every post has a plain word to search for")
        }
    }

    /**
     * Step 5: Miniflux's own search, through Rex, returns posts the device was made to drop, and opening one
     * stores it again. Ten posts are dropped, each with a word in its title that no other post has.
     */
    @Test
    fun theServersSearchFindsPostsTheDeviceDropped() = runBlocking {
        if (skip()) return@runBlocking
        withKey { key ->
            val db = synced(key)
            val q = db.rexQueries
            val source = MinifluxSource(server!!, key)
            val engine = SyncEngine(db)
            val posts = q.allEntryIds().executeAsList().map { q.entryById(it).executeAsOne() }
            val plain = Regex("[a-z]{6,}")
            val everywhere = HashMap<String, Int>()
            for (p in posts) {
                val words = (searchWords(p.title) + searchWords(q.searchText(p.id).executeAsOneOrNull()?.body.orEmpty())).toSet()
                words.forEach { everywhere[it] = (everywhere[it] ?: 0) + 1 }
            }
            val chosen = posts.mapNotNull { p ->
                searchWords(p.title).firstOrNull { plain.matches(it) && everywhere[it] == 1 }?.let { p.id to it }
            }.take(10)
            assertEquals(10, chosen.size, "posts with a word of their own in the title")
            var found = 0
            var stored = 0
            for ((id, word) in chosen) {
                q.deleteEntries(listOf(id))
                q.deleteContents(listOf(id))
                q.unindexEntry(id)
                val answer = serverSearch(db, source, word)
                val hit = answer?.firstOrNull { it.entry.id == id }
                if (hit == null) { println("CurationRealPostsTest: post $id: the server's search didn't return it"); continue }
                found++
                engine.keep(hit.entry)
                if (q.entryById(id).executeAsOneOrNull() != null && RexRepository(db).searchPosts("$word ", 50).any { it.id == id }) stored++
                else println("CurationRealPostsTest: post $id: not stored again after opening")
            }
            println("CurationRealPostsTest: the server's search found $found of ${chosen.size} dropped posts, $stored stored again")
            assertEquals(chosen.size, found, "dropped posts the server's search found")
            assertEquals(chosen.size, stored, "dropped posts stored again")
        }
    }

    /**
     * M6.1: a reading time shows beside a post exactly when it is long, worked out from the length the post
     * lists read (stored word counts, never the text), which matches a count of the stored text.
     */
    @Test
    fun everyLongPostAndOnlyLongPostsShowAReadingTime() = runBlocking {
        if (skip()) return@runBlocking
        withKey { key ->
            val db = synced(key)
            val q = db.rexQueries
            val repo = RexRepository(db)
            val listed = q.allFeeds().executeAsList().flatMap { repo.blogPage(it.id, 1_000, 0) }
            assertEquals(443, listed.size, "posts on the blog pages")
            val problems = mutableListOf<String>()
            var labelled = 0
            for (p in listed) {
                val counted = wordCount(q.contentById(p.id).executeAsOneOrNull().orEmpty()).toLong()
                if (p.length != counted) problems += "post ${p.id}: listed length ${p.length}, stored text counts $counted"
                if (p.length != repo.postLength(p.id)) problems += "post ${p.id}: listed length differs from postLength"
                val label = readingTimeLabel(p.length)
                if (label != null) labelled++
                if (label != null && p.length < 2_261) problems += "post ${p.id}: a reading time under 2,261 words"
                if (label == null && p.length >= 2_261) problems += "post ${p.id}: no reading time at 2,261 words or more"
            }
            println("CurationRealPostsTest: ${listed.size} posts, $labelled with a reading time")
            if (problems.isNotEmpty()) {
                problems.take(40).forEach { println("CurationRealPostsTest: $it") }
                fail("${problems.size} problems with reading times; the first: ${problems.first()}")
            }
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
