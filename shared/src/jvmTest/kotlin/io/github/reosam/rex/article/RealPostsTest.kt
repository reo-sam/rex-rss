package io.github.reosam.rex.article

import io.github.reosam.rex.data.ReaderPost
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.source.MinifluxSource
import io.github.reosam.rex.sync.SyncEngine
import io.github.reosam.rex.ui.DesktopReading
import io.github.reosam.rex.ui.measureTables
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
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
 * The reader's rewriting over every post in the owner's export, as the seeded test Miniflux serves them.
 * Runs only in CI's test-server job (REX_TEST_SERVER set), and does nothing elsewhere.
 *
 * The posts are private and this repository and its CI logs are public: everything this test prints or
 * puts in a failure message is a count or a post's id, never a word, address or snippet of a post.
 */
class RealPostsTest {
    private val server = System.getenv("REX_TEST_SERVER")
    private val http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()

    private class Post(val id: Long, val url: String, val content: String)

    @Test
    fun everyRealPostRewritesForTheReader() = runBlocking {
        if (server.isNullOrEmpty()) {
            println("RealPostsTest: REX_TEST_SERVER not set, nothing to do")
            return@runBlocking
        }
        val posts = loadPosts()
        assertEquals(443, posts.size, "posts")
        val problems = mutableListOf<String>()
        val counts = sortedMapOf<String, Int>()
        fun count(what: String, n: Int = 1) { if (n > 0) counts[what] = (counts[what] ?: 0) + n }

        for (p in posts) {
            val out = try {
                rewritePostHtml(p.content, p.url)
            } catch (e: Throwable) {
                problems += "post ${p.id}: rewriting threw ${e::class.simpleName}"
                continue
            }
            val before = Jsoup.parseBodyFragment(p.content, p.url)
            val after = Jsoup.parseBodyFragment(out.body, p.url)
            checkCleaning(p, problems, ::count)
            checkFootnotes(p, before, after, out, problems, ::count)
            checkEmbeds(p, before, after, problems, ::count)
            checkImages(p, after, problems, ::count)
            val tables = after.select("table").filter { t -> t.parents().none { it.tagName() == "table" } }
            count("tables", tables.size)
            if (tables.any { it.parent()?.hasClass("rex-scroll") != true }) problems += "post ${p.id}: a table outside a scrolling box"
            val mathIn = before.select("math").size
            val mathOut = after.select("math").size
            count("MathML formulas", mathOut)
            if (mathOut != mathIn) problems += "post ${p.id}: $mathIn MathML formulas came in, $mathOut are shown"
            checkBlocks(p, after, out, problems, ::count)
        }
        println("RealPostsTest: ${posts.size} posts")
        val slowest = parseMicros.sorted()
        println("RealPostsTest: blocks parsed in ${slowest[slowest.size * 95 / 100] / 1000} ms for the 95th-percentile post, ${slowest.last() / 1000} ms for the slowest")
        for ((what, n) in counts) println("RealPostsTest: $what: $n")
        if (problems.isNotEmpty()) {
            problems.take(80).forEach { println("RealPostsTest: $it") }
            fail("${problems.size} problems over the real posts; the first: ${problems.first()}")
        }
    }

    /**
     * The desktop's reader (M9 Part 3) draws every post: 95 in 100 are on screen within [SHOWN_WITHIN_MS], opened at the
     * top and in the middle; and each, left in the middle, is found again there to the pixel. No picture is fetched.
     */
    @Test
    fun everyRealPostShowsInTimeOnTheDesktopAndIsFoundWhereItWasLeft() = runBlocking {
        if (server.isNullOrEmpty()) {
            println("RealPostsTest: REX_TEST_SERVER not set, nothing to do")
            return@runBlocking
        }
        val posts = loadPosts()
        assertEquals(443, posts.size, "posts")
        val problems = mutableListOf<String>()
        val atTop = mutableListOf<Double>()
        val inMiddle = mutableListOf<Double>()
        DesktopReading().use { reading ->
            for (p in posts) {
                val post = ReaderPost(p.id, 1, "A blog", "A post", p.url, "", 1_800_000_000_000L, false, false, p.content)
                try {
                    atTop += reading.open(post, null)
                    inMiddle += reading.open(post, 0.5)
                    val before = reading.picture()
                    val left = reading.leave()
                    reading.open(post, left)
                    if (!DesktopReading.same(before, reading.picture())) problems += "post ${p.id}: left at $left, opens elsewhere"
                } catch (e: Throwable) {
                    problems += "post ${p.id}: drawing it threw ${e::class.simpleName}"
                }
            }
        }
        println("RealPostsTest: on the desktop, ${posts.size - problems.size} of ${posts.size} posts found where they were left")
        for ((where, times) in listOf("at its top" to atTop, "in its middle" to inMiddle)) {
            val sorted = times.sorted()
            val most = sorted[sorted.size * 95 / 100]
            println("RealPostsTest: on the desktop, a post opened $where shows in ${sorted[sorted.size / 2].toInt()} ms (median), " +
                "${most.toInt()} ms for the 95th-percentile post, ${sorted.last().toInt()} ms for the slowest")
            if (most > SHOWN_WITHIN_MS) problems += "a post opened $where shows in ${most.toInt()} ms, more than $SHOWN_WITHIN_MS"
        }
        if (problems.isNotEmpty()) {
            problems.take(80).forEach { println("RealPostsTest: $it") }
            fail("${problems.size} problems over the real posts; the first: ${problems.first()}")
        }
    }

    /**
     * The reader's allow-list: what it took out of the copy Miniflux serves. The text and everything the
     * reader shows (links, images, tables, ids, details, players) must come through; the rest is counted.
     */
    private fun checkCleaning(p: Post, problems: MutableList<String>, count: (String, Int) -> Unit) {
        val audit = CleaningAudit(p.content, p.url)
        if (!audit.textKept) problems += "post ${p.id}: the allow-list changed the text"
        for ((what, n) in audit.losses) problems += "post ${p.id}: the allow-list lost $n $what"
        if (audit.removedTags.isNotEmpty() || audit.removedAttributes.isNotEmpty()) count("posts the allow-list changed", 1)
        for ((tag, n) in audit.removedTags) count("allow-list removed <$tag>", n)
        for ((attr, n) in audit.removedAttributes) count("allow-list removed attribute $attr", n)
        count("allow-list made links to other schemes plain text", audit.otherLinksDropped)
    }

    private val parseMicros = mutableListOf<Long>()

    /**
     * The desktop's reader (M9): the blocks hold every word of the rewritten post and its notes, in order,
     * spaces aside, and as many pictures, tables, cards and boxes. The words inside `<audio>` and `<video>`
     * are left out of both: a browser shows them only where it can't play the file at all.
     */
    private fun checkBlocks(p: Post, after: Document, out: RewrittenPost, problems: MutableList<String>, count: (String, Int) -> Unit) {
        val start = System.nanoTime()
        val blocks = try {
            parseReaderBlocks(out.body, p.url)
        } catch (e: Throwable) {
            problems += "post ${p.id}: reading the blocks threw ${e::class.simpleName}"
            return
        }
        parseMicros += (System.nanoTime() - start) / 1000
        sameWords(p, "the post", after, blocks, problems)
        for (note in out.notes.values) {
            sameWords(p, "a note", Jsoup.parseBodyFragment(note.html, p.url), parseReaderBlocks(note.html, p.url), problems)
        }
        val found = sortedMapOf<String, Int>()
        fun see(what: String) { found[what] = (found[what] ?: 0) + 1 }
        fun look(text: RichText) { for (part in text.parts) if (part is Inline.Picture) see("Image within a line") }
        fun walk(list: List<ReaderBlock>) {
            for (b in list) {
                see(b::class.simpleName!!)
                when (b) {
                    is ReaderBlock.Paragraph -> look(b.text)
                    is ReaderBlock.Heading -> look(b.text)
                    is ReaderBlock.Code -> look(b.text)
                    is ReaderBlock.ListBlock -> b.items.forEach { walk(it.blocks) }
                    is ReaderBlock.Quote -> walk(b.blocks)
                    is ReaderBlock.Table -> { b.caption?.let(::look); b.rows.forEach { r -> r.cells.forEach { walk(it.blocks) } } }
                    is ReaderBlock.Details -> { look(b.summary); walk(b.blocks) }
                    is ReaderBlock.Image -> b.caption?.let(::look)
                    else -> {}
                }
            }
        }
        walk(blocks)
        for ((what, n) in found) count("blocks: $what", n)
        // The desktop's tables: every row in some part of its table, and columns of a real width
        for (t in measureTables(blocks)) {
            count("tables on the desktop: " + if (t.wide) "scrolling sideways" else "fitting the text", 1)
            if (t.parts > 1) count("tables on the desktop: laid out in parts", 1)
            t.problem?.let { problems += "post ${p.id}: a table on the desktop $it" }
        }
        // Pictures the page shows: not a card's thumbnail, a counting pixel, or one with neither address nor alt text
        val pictures = after.select("img").count { img ->
            img.parents().none { it.hasClass("rex-embed") } &&
                !((img.attr("width").toIntOrNull() ?: 99) <= 2 && (img.attr("height").toIntOrNull() ?: 99) <= 2) &&
                (img.attr("src").isNotBlank() || img.attr("srcset").isNotBlank() || img.attr("alt").isNotBlank())
        }
        val drawn = (found["Image"] ?: 0) + (found["Image within a line"] ?: 0)
        if (drawn != pictures) problems += "post ${p.id}: $pictures pictures on the page, $drawn in the blocks"
        val cards = after.select("a.rex-embed, audio[src], video[src], audio:not([src]):has(source), video:not([src]):has(source)").size
        if ((found["EmbedCard"] ?: 0) != cards) problems += "post ${p.id}: $cards cards and players on the page, ${found["EmbedCard"] ?: 0} in the blocks"
        val tables = after.select("table").size
        val frames = tables - (found["Table"] ?: 0)
        if (frames < 0) problems += "post ${p.id}: more tables in the blocks than on the page"
        count("blocks: tables of one cell, drawn as what they hold", frames)
    }

    private fun sameWords(p: Post, what: String, page: Document, blocks: List<ReaderBlock>, problems: MutableList<String>) {
        val copy = page.clone()
        copy.select("audio, video").empty()
        val shown = squeezed(copy.body().text())
        val held = squeezed(blocks.plainText())
        if (shown == held) return
        // Where they part, in characters; never which characters
        val at = shown.commonPrefixWith(held).length
        problems += "post ${p.id}: the blocks of $what hold ${held.length} characters for the page's ${shown.length}, the same up to $at"
    }

    /** Without spaces, and without the zero-width space and soft hyphen, which jsoup's text() leaves out too. */
    private fun squeezed(s: String) = s.filterNot { it.isWhitespace() || it == '\u200B' || it == '\u00AD' }

    /** Step 1: no reference left pointing at a note in the post, and every note has text or a picture. */
    private fun checkFootnotes(
        p: Post, before: Document, after: Document, out: RewrittenPost,
        problems: MutableList<String>, count: (String, Int) -> Unit,
    ) {
        val jekyll = before.select("a[href]").count { fragmentOf(it.attr("href"), p.url)?.startsWith("fn:") == true }
        val substack = before.select("a[href]").count {
            val f = fragmentOf(it.attr("href"), p.url)
            f != null && f.startsWith("footnote-") && !f.startsWith("footnote-anchor")
        }
        if (jekyll > 0) count("posts with Jekyll footnotes", 1)
        if (substack > 0) count("posts with Substack footnotes", 1)
        val notes = after.select("a[href^=$NOTE_SCHEME]")
        if (notes.isNotEmpty()) count("posts with footnote sheets", 1)
        count("footnote references rewritten", notes.size)
        count("notes found", out.notes.size)
        count("links within a post that scroll in place", after.select("a[href^=#]").size)
        if (after.select("a[href^=$JUMP_SCHEME]").isNotEmpty()) problems += "post ${p.id}: a rex-jump link in the post itself"

        // A reference whose note isn't in the post at all (some feeds leave the notes out of their copy)
        // stays an ordinary link, as the task says; every other one must open a sheet.
        fun pointsAtFoot(f: String) = f.startsWith("fn:") || (f.startsWith("footnote-") && !f.startsWith("footnote-anchor"))
        fun inPost(f: String) = before.getElementById(f) != null || before.select("a[name]").any { it.attr("name") == f }
        val toFoot = after.select("a[href]").mapNotNull { fragmentOf(it.attr("href"), p.url)?.takeIf(::pointsAtFoot) }
        val missing = toFoot.count { !inPost(it) }
        if (missing > 0) count("posts whose feed copy has references but not the notes", 1)
        count("footnote references whose note isn't in the feed copy, left as they came", missing)
        val left = toFoot.count(::inPost)
        if (left > 0) {
            problems += "post ${p.id}: $left footnote references still point at the foot of the post"
            for (a in after.select("a[href]")) {
                val f = fragmentOf(a.attr("href"), p.url) ?: continue
                if (pointsAtFoot(f) && inPost(f)) {
                    problems += "post ${p.id}:   left ${shape(a, before, f, p.url)}"
                }
            }
        }
        for (a in notes) {
            val id = decodeRexPart(a.attr("href").removePrefix(NOTE_SCHEME))
            val note = out.notes[id]
            if (note == null) problems += "post ${p.id}: a reference has no note"
            else {
                val box = Jsoup.parseBodyFragment(note.html)
                if (box.text().isBlank() && box.selectFirst("img") == null) {
                    problems += "post ${p.id}: a note is empty: ${tags(box.body())}; at the foot ${shape(a, before, id, p.url)}"
                }
            }
        }
    }

    // Structure only, for finding why a reference was left: tag names and the shape of ids, never text.
    private fun idShape(id: String): String = when {
        id.isEmpty() -> "none"
        id.startsWith("fn:") -> "fn:" + if (id.drop(3).all(Char::isDigit)) "N" else "word"
        id.startsWith("footnote-anchor-") -> "footnote-anchor-" + if (id.drop(16).all(Char::isDigit)) "N" else "other"
        id.startsWith("footnote-") -> "footnote-" + if (id.drop(9).all(Char::isDigit)) "N" else "other"
        id.startsWith("fnref") -> "fnref" + if (id.drop(5).trimStart(':').all(Char::isDigit)) "N" else "other"
        else -> "other"
    }

    private fun tags(e: org.jsoup.nodes.Element?): String =
        e?.childNodes()?.take(12)?.joinToString(",") {
            when (it) {
                is org.jsoup.nodes.Element -> it.tagName() + (if (it.id().isNotEmpty()) "#" + idShape(it.id()) else "")
                is org.jsoup.nodes.TextNode -> if (it.isBlank) "ws" else "text"
                else -> "other"
            }
        } ?: "-"

    private fun shape(ref: org.jsoup.nodes.Element, before: Document, f: String, page: String): String {
        val byId = before.select("[id]").filter { it.id() == f }
        val byName = before.select("a[name]").filter { it.attr("name") == f }
        val t = byId.firstOrNull() ?: byName.firstOrNull()
        val refParents = ref.parents().take(3).joinToString(">") { it.tagName() }
        val refId = ref.id().ifEmpty { ref.parents().firstOrNull { it.tagName() == "sup" }?.id().orEmpty() }
        val backs = if (refId.isEmpty()) 0 else before.select("a[href]").count { fragmentOf(it.attr("href"), page) == refId }
        val tInfo = if (t == null) "no target" else
            "target ${t.tagName()} (ids ${byId.size}, names ${byName.size}) in ${t.parents().take(3).joinToString(">") { it.tagName() }}; " +
                "target holds [${tags(t)}]; after it [${tags(t.parent())}]"
        return "ref ${idShape(f)} own id ${idShape(refId)} in $refParents, back-links $backs; $tInfo"
    }

    /** Step 2: no iframe left, every card links over https, and no audio or video starts by itself. */
    private fun checkEmbeds(p: Post, before: Document, after: Document, problems: MutableList<String>, count: (String, Int) -> Unit) {
        count("iframes in the posts", before.select("iframe").size)
        val left = after.select("iframe").size
        if (left > 0) problems += "post ${p.id}: $left iframes left"
        for (card in after.select("a.rex-embed")) {
            count("cards: " + card.selectFirst(".rex-embed-label")?.text()?.substringBefore(" from ").orEmpty(), 1)
            if (!card.attr("href").startsWith("https://")) problems += "post ${p.id}: a card without an https link"
        }
        val media = after.select("audio, video")
        count("audio and video elements", media.size)
        if (media.any { it.hasAttr("autoplay") || !it.hasAttr("controls") }) problems += "post ${p.id}: media that autoplays or has no controls"
    }

    /** Step 3: every image with a web address is wrapped for the viewer or sits inside a link. */
    private fun checkImages(p: Post, after: Document, problems: MutableList<String>, count: (String, Int) -> Unit) {
        var unlinked = 0
        for (img in after.select("img")) {
            if (img.parents().any { it.hasClass("rex-embed") }) continue // a card's thumbnail
            count("images", 1)
            val src = img.attr("src").trim()
            val link = img.parents().firstOrNull { it.tagName() == "a" }
            when {
                link == null && (src.isEmpty() || src.startsWith("data:")) && img.attr("srcset").isBlank() ->
                    count("images with no web address, left alone", 1)
                link == null -> unlinked++
                link.hasClass("rex-image") -> count("images wrapped for the viewer", 1)
                link.attr("href").startsWith(IMAGE_SCHEME) -> count("images in links to an image file, opening the viewer", 1)
                else -> count("images in links to a page, left as links", 1)
            }
        }
        for (a in after.select("a[href^=$IMAGE_SCHEME]")) {
            val url = decodeRexPart(a.attr("href").removePrefix(IMAGE_SCHEME))
            if (!url.startsWith("http://") && !url.startsWith("https://")) problems += "post ${p.id}: a viewer link without a web address"
        }
        if (unlinked > 0) problems += "post ${p.id}: $unlinked images neither wrapped nor in a link"
    }

    private fun fragmentOf(href: String, page: String): String? {
        val hash = href.indexOf('#')
        if (hash < 0) return null
        val before = href.substring(0, hash)
        if (before.isNotEmpty() && before != page.substringBefore('#')) return null
        return decodeRexPart(href.substring(hash + 1))
    }

    /** Every post, synced from the test server by Rex's own sync code into a database in memory. */
    private suspend fun loadPosts(): List<Post> {
        val (keyId, key) = createApiKey()
        try {
            val db = jvmDatabase(null)
            SyncEngine(db).sync(MinifluxSource(server!!, key))
            val q = db.rexQueries
            return q.allEntryIds().executeAsList().map { id ->
                Post(id, q.entryById(id).executeAsOne().url, q.contentById(id).executeAsOneOrNull().orEmpty())
            }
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
        val body = """{"description":"rex-real-posts-${System.nanoTime()}"}"""
        val r = http.send(HttpRequest.newBuilder(URI("$server/v1/api-keys")).header("Authorization", basic())
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString())
        assertEquals(201, r.statusCode(), "creating an API key")
        val id = Regex("\"id\":(\\d+)").find(r.body())!!.groupValues[1].toLong()
        val token = Regex("\"token\":\"([^\"]+)\"").find(r.body())!!.groupValues[1]
        assertTrue(token.isNotEmpty())
        return id to token
    }

    private companion object {
        /** M9's brief: a post shows in under 300 ms on CI's runner, for the 95th-percentile post. */
        const val SHOWN_WITHIN_MS = 300
    }

    private fun deleteApiKey(id: Long) {
        http.send(HttpRequest.newBuilder(URI("$server/v1/api-keys/$id")).header("Authorization", basic()).DELETE().build(),
            HttpResponse.BodyHandlers.discarding())
    }
}
