package io.github.reosam.rex.listen

import com.fleeksoft.ksoup.Ksoup
import io.github.reosam.rex.article.rewritePostHtml
import io.github.reosam.rex.data.RexRepository
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.source.MinifluxSource
import io.github.reosam.rex.sync.SyncEngine
import kotlinx.coroutines.runBlocking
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
 * Listening's speech script (M7 Part 1) over every post in the owner's export, as the seeded test Miniflux
 * serves them and the reader shows them: every post gives a script, no item is empty or over the limit,
 * and each item's page text is in the post's plain text, so the reader's find can highlight it. Both with
 * footnotes skipped and read. The reader's paragraph marks (M7 Part 3.1): as many as the script's paragraphs
 * on the page, none inside a sentence, and nothing else on the page changed. Runs only in CI's test-server
 * job (REX_TEST_SERVER set).
 *
 * The posts are private and this repository and its CI logs are public: everything this test prints or
 * puts in a failure message is a count or a post's id, never a word, address or snippet of a post.
 */
class SpeechRealPostsTest {
    private val server = System.getenv("REX_TEST_SERVER")
    private val http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()

    @Test
    fun everyRealPostGivesAScriptTheReaderCanFind() = runBlocking {
        if (server.isNullOrEmpty()) {
            println("SpeechRealPostsTest: REX_TEST_SERVER not set, nothing to do")
            return@runBlocking
        }
        val (keyId, key) = createApiKey()
        try {
            val db = jvmDatabase(null)
            SyncEngine(db).sync(MinifluxSource(server!!, key))
            val repo = RexRepository(db)
            val ids = db.rexQueries.allEntryIds().executeAsList()
            assertEquals(443, ids.size, "posts")

            val problems = mutableListOf<String>()
            val counts = sortedMapOf<String, Long>()
            fun count(what: String, n: Int = 1) { if (n > 0) counts[what] = (counts[what] ?: 0) + n }

            for (id in ids) {
                val post = repo.post(id)
                if (post == null) {
                    problems += "post $id: not stored"
                    continue
                }
                val shown = try {
                    rewritePostHtml(post.content, post.url)
                } catch (e: Throwable) {
                    count("posts the reader shows unrewritten (not checked)")
                    continue
                }
                // What the page shows, as find sees it: the title, the byline, the body
                val pageText = collapse(
                    post.title + " " + Ksoup.parseBodyFragment(shown.body).body().text(),
                ).replace(INVISIBLE_ON_PAGE, "")

                // The reader's paragraph marks (M7 Part 3.1): one at the start of each paragraph the script
                // counts, none inside a sentence, and the page otherwise unchanged
                val marked = markParagraphs(shown)
                val markedText = collapse(
                    post.title + " " + Ksoup.parseBodyFragment(marked.html).body().text(),
                ).replace(INVISIBLE_ON_PAGE, "")
                count("paragraph marks", marked.marks)
                if (marked.html.replace(PARAGRAPH_MARK_HTML, "") != shown.body) problems += "post $id: the marks changed the page"

                for (readNotes in listOf(false, true)) {
                    val label = if (readNotes) "with footnotes" else "without footnotes"
                    val script = try {
                        buildSpeechScript(post.title, post.author, post.feedTitle, shown, readNotes)
                    } catch (e: Throwable) {
                        problems += "post $id ($label): the script threw ${e::class.simpleName}"
                        continue
                    }
                    if (script.items.isEmpty()) problems += "post $id ($label): an empty script"
                    var notFound = 0
                    for (item in script.items) {
                        if (item.spoken.isBlank()) problems += "post $id ($label): an empty item"
                        if (item.spoken.length > SPEECH_LIMIT) problems += "post $id ($label): an item of ${item.spoken.length} characters"
                        val page = item.pageText ?: continue
                        if (page.isBlank()) problems += "post $id ($label): an item with empty page text"
                        else if (collapse(page).replace(INVISIBLE_ON_PAGE, "") !in pageText) notFound++
                    }
                    if (notFound > 0) problems += "post $id ($label): $notFound items whose page text isn't in the post"
                    if (marked.marks != script.pageParagraphs) {
                        problems += "post $id ($label): ${marked.marks} paragraph marks for ${script.pageParagraphs} paragraphs on the page"
                    }
                    val split = script.items.count { item ->
                        item.pageText?.let { collapse(it).replace(INVISIBLE_ON_PAGE, "") in pageText && collapse(it).replace(INVISIBLE_ON_PAGE, "") !in markedText } == true
                    }
                    if (split > 0) problems += "post $id ($label): a paragraph mark inside $split sentences"
                    if (readNotes) {
                        count("items with footnotes read", script.size)
                        count("footnotes read", script.items.count { it.spoken == FOOTNOTE_INTRO && it.pageText == null })
                        continue
                    }
                    count("items", script.size)
                    count("paragraphs", script.paragraphs)
                    if (script.items.none { it.pageText != null && it.pageText != post.title.trim() }) count("posts with nothing spoken from the body")
                    count("items cut at the limit", script.items.count { it.spoken.length >= SPEECH_LIMIT - 20 })
                    count("tables skipped", script.items.count { it.spoken == TABLE_SKIPPED && it.pageText == null })
                    count("code blocks skipped", script.items.count { it.spoken == CODE_SKIPPED && it.pageText == null })
                    count("formulas skipped", script.items.count { it.spoken == FORMULA_SKIPPED && it.pageText == null })
                    val hindi = script.items.count { it.language == SpeechLanguage.Hindi }
                    val urdu = script.items.count { it.language == SpeechLanguage.Urdu }
                    count("Hindi sentences", hindi)
                    count("Urdu sentences", urdu)
                    if (hindi > 0) count("posts with Hindi sentences")
                    if (urdu > 0) count("posts with Urdu sentences")
                }
            }
            println("SpeechRealPostsTest: ${ids.size} posts")
            for ((what, n) in counts) println("SpeechRealPostsTest: $what: $n")
            if (problems.isNotEmpty()) {
                problems.take(80).forEach { println("SpeechRealPostsTest: $it") }
                fail("${problems.size} problems over the real posts; the first: ${problems.first()}")
            }
            assertTrue((counts["items"] ?: 0) > 443, "more than a sentence a post")
        } finally {
            deleteApiKey(keyId)
        }
    }

    private fun basic(): String {
        val user = System.getenv("REX_TEST_USER") ?: "admin"
        val pass = System.getenv("REX_TEST_PASSWORD") ?: "test123"
        return "Basic " + Base64.getEncoder().encodeToString("$user:$pass".toByteArray())
    }

    private fun createApiKey(): Pair<Long, String> {
        val body = """{"description":"rex-speech-posts-${System.nanoTime()}"}"""
        val r = http.send(HttpRequest.newBuilder(URI("$server/v1/api-keys")).header("Authorization", basic())
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString())
        assertEquals(201, r.statusCode(), "creating an API key")
        val id = Regex("\"id\":(\\d+)").find(r.body())!!.groupValues[1].toLong()
        val token = Regex("\"token\":\"([^\"]+)\"").find(r.body())!!.groupValues[1]
        assertTrue(token.isNotEmpty())
        return id to token
    }

    private fun deleteApiKey(id: Long) {
        http.send(HttpRequest.newBuilder(URI("$server/v1/api-keys/$id")).header("Authorization", basic()).DELETE().build(),
            HttpResponse.BodyHandlers.discarding())
    }

    private companion object {
        /** The soft hyphen and zero-width characters, which find passes over as the page shows nothing. */
        val INVISIBLE_ON_PAGE = Regex("[\u00AD\u200B\u200C\u200D\u2060\uFEFF]")
    }
}
