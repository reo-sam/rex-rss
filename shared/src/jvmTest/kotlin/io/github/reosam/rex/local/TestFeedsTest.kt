package io.github.reosam.rex.local

import io.github.reosam.rex.article.CleaningAudit
import io.github.reosam.rex.article.rewritePostHtml
import io.github.reosam.rex.data.jvmDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Phone-only mode's parser over the 41 feeds `tools/make_feeds.py` generates from the private test data.
 * Runs only in CI's test-server job (REX_TEST_FEEDS names the generated directory) and does nothing
 * elsewhere. The posts are private and the CI log is public: this prints only counts and post numbers.
 */
class TestFeedsTest {
    private val dir = System.getenv("REX_TEST_FEEDS")?.takeIf { it.isNotEmpty() }?.let(::File)
    /** The same feeds over HTTP from the test server's nginx, such as http://localhost:8081 */
    private val feedServer = System.getenv("REX_TEST_FEED_SERVER")?.takeIf { it.isNotEmpty() }?.trimEnd('/')

    @Test
    fun all41GeneratedFeedsParseAndEveryPostIsFoundOnce() {
        if (dir == null) {
            println("TestFeedsTest: REX_TEST_FEEDS not set, nothing to do")
            return
        }
        val manifest = Json.parseToJsonElement(File(dir, "manifest.json").readText()).jsonObject
        val feeds = manifest["feeds"]!!.jsonArray.map { it.jsonObject }
        assertEquals(41, feeds.size, "feeds in the manifest")

        val db = jvmDatabase(null)
        val store = LocalStore(db)
        val problems = mutableListOf<String>()
        var changedByAllowList = 0
        var posts = 0
        var expected = 0
        val formats = sortedMapOf<String, Int>()
        for ((i, f) in feeds.withIndex()) {
            val url = f["test_feed_url"]!!.jsonPrimitive.content
            val file = File(dir, url.substringAfterLast('/'))
            val parsed = parseFeed(file.readBytes(), url)
            formats[parsed.format.name] = (formats[parsed.format.name] ?: 0) + 1
            if (parsed.title.isEmpty()) problems += "feed $i: no title"
            val want = (f["entries"] as JsonArray).map { it.jsonObject }
            expected += want.size
            posts += parsed.entries.size
            // make_feeds.py gives each post the Atom id tag:rex-fixtures,2026:entry-<export id>
            val found = parsed.entries.groupingBy { it.key.substringAfterLast("entry-") }.eachCount()
            val linked = mutableSetOf<String>()
            for (w in want) {
                val id = w["export_entry_id"]!!.jsonPrimitive.long.toString()
                val n = found[id] ?: 0
                if (n != 1) problems += "feed $i: post $id found $n times"
                val link = w["url"]?.takeIf { it is kotlinx.serialization.json.JsonPrimitive && it.isString }?.jsonPrimitive?.content
                if (link != null && link.startsWith("http")) linked += id
            }
            if (parsed.entries.size != want.size) problems += "feed $i: ${parsed.entries.size} posts, ${want.size} expected"
            for (e in parsed.entries) {
                if (e.published == null) problems += "feed $i: post ${e.key.substringAfterLast("entry-")} has no date"
                if (e.url.isEmpty() && e.key.substringAfterLast("entry-") in linked) {
                    problems += "feed $i: post ${e.key.substringAfterLast("entry-")} lost its link"
                }
                runCatching { rewritePostHtml(e.content, e.url) }.onFailure {
                    problems += "feed $i: post ${e.key.substringAfterLast("entry-")}: the reader's rewriting threw ${it::class.simpleName}"
                }
                // The reader's allow-list over what phone-only mode stored: the same text, nothing it shows lost
                val audit = CleaningAudit(e.content, e.url)
                if (!audit.textKept) problems += "feed $i: post ${e.key.substringAfterLast("entry-")}: the allow-list changed the text"
                for ((what, n) in audit.losses) problems += "feed $i: post ${e.key.substringAfterLast("entry-")}: the allow-list lost $n $what"
                if (audit.removedTags.isNotEmpty() || audit.removedAttributes.isNotEmpty()) changedByAllowList++
            }
            val feedId = store.subscribe(url, url)
            val first = store.store(feedId, parsed)
            if (first.added != parsed.entries.size) problems += "feed $i: stored ${first.added} of ${parsed.entries.size}"
            val again = store.store(feedId, parseFeed(file.readBytes(), url))
            if (again.added != 0 || again.updated != 0) problems += "feed $i: a second read added ${again.added}, changed ${again.updated}"
        }
        println("TestFeedsTest: ${feeds.size} feeds ($formats), $posts posts parsed, $expected expected, ${problems.size} problems")
        println("TestFeedsTest: the reader's allow-list changed the markup of $changedByAllowList stored posts")
        problems.take(50).forEach { println("TestFeedsTest: $it") }
        assertTrue(problems.isEmpty(), "${problems.size} problems; first: ${problems.take(10)}")
        assertEquals(443, posts, "posts")
        assertEquals(443L, db.rexQueries.entryCount().executeAsOne(), "posts stored, each once")
    }
    @Test
    fun fetchingAll41TwiceGets304sOrNoChangesTheSecondTime() = kotlinx.coroutines.runBlocking {
        if (dir == null || feedServer == null) {
            println("TestFeedsTest: REX_TEST_FEEDS or REX_TEST_FEED_SERVER not set, nothing to do")
            return@runBlocking
        }
        val manifest = Json.parseToJsonElement(File(dir, "manifest.json").readText()).jsonObject
        val feeds = manifest["feeds"]!!.jsonArray.map { it.jsonObject }
        var clock = 1_800_000_000_000L
        val db = jvmDatabase(null)
        val store = LocalStore(db) { clock }
        val fetch = LocalFetch(db, HttpFeedFetcher(feedUserAgent("test"))) { clock }
        for (f in feeds) {
            val url = f["test_feed_url"]!!.jsonPrimitive.content
            store.subscribe("$feedServer/${url.substringAfterLast('/')}", url.substringAfterLast('/'))
        }
        val first = fetch.fetch()
        println("TestFeedsTest: first fetch $first")
        assertEquals(41, first.asked)
        assertEquals(41, first.changed, "every feed fetched")
        assertEquals(0, first.failed)
        assertEquals(443, first.added)
        assertEquals(443L, db.rexQueries.entryCount().executeAsOne())
        val withValidators = db.rexQueries.localFeeds().executeAsList().count { it.etag != null || it.lastModified != null }

        clock += 60 * 60 * 1000L
        val second = fetch.fetch()
        println("TestFeedsTest: second fetch $second, $withValidators feeds had validators")
        assertEquals(41, second.asked)
        assertEquals(0, second.failed)
        assertEquals(41, second.notModified + second.changed)
        assertEquals(0, second.added + second.updated, "nothing new or changed")
        assertEquals(withValidators, second.notModified, "every feed that sent validators answered 304")
    }

    @Test
    fun importingTheTestDataOpmlGives41Blogs() {
        if (dir == null) {
            println("TestFeedsTest: REX_TEST_FEEDS not set, nothing to do")
            return
        }
        val rex = io.github.reosam.rex.RexApp(jvmDatabase(null), io.github.reosam.rex.data.MemorySecretStore(), { 1_800_000_000_000L })
        rex.startOnThisPhone()
        val result = rex.importOpml(File(dir, "subscriptions.opml").readText())
        println("TestFeedsTest: OPML import $result")
        assertEquals(41, result.added, "blogs added")
        assertEquals(0, result.skipped)
        // Exported again, the same 41 feed addresses
        val manifest = Json.parseToJsonElement(File(dir, "manifest.json").readText()).jsonObject
        val expected = manifest["feeds"]!!.jsonArray.map { it.jsonObject["test_feed_url"]!!.jsonPrimitive.content }.toSet()
        val exported = parseOpml(rex.exportOpml().encodeToByteArray()).map { it.feedUrl }.toSet()
        assertEquals(41, exported.size)
        assertEquals(expected, exported, "exported feed addresses match the manifest")
        assertEquals(io.github.reosam.rex.RexApp.OpmlImport(0, 41), rex.importOpml(File(dir, "subscriptions.opml").readText()))
    }
}
