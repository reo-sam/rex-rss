package io.github.reosam.rex.article

import io.github.reosam.rex.data.addMonths
import io.github.reosam.rex.data.addWeeks
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.data.localDate
import io.github.reosam.rex.data.monthStartOf
import io.github.reosam.rex.data.plainText
import io.github.reosam.rex.data.weekStartOf
import io.github.reosam.rex.local.cleanPostHtml
import io.github.reosam.rex.local.feedLinksInPage
import io.github.reosam.rex.local.parseDate
import io.github.reosam.rex.local.parseFeed
import io.github.reosam.rex.local.parseOpml
import io.github.reosam.rex.local.resolve
import io.github.reosam.rex.source.MinifluxSource
import io.github.reosam.rex.sync.SyncEngine
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * What the reader shows and what the feed code returns, saved by one build and compared by another (M6
 * part 1: the HTML and feed code moved from jsoup and java.time to Ksoup and kotlinx-datetime, and had to
 * give the same output).
 *
 * CI's test-server job runs this file twice: first copied into a checkout of main as it was before this
 * branch, with REX_SNAPSHOT=write, then in this branch with REX_SNAPSHOT=compare. So it only calls what
 * both have (rewritePostHtml, parseFeed, parseDate, resolve, embedCard, the week functions and so on),
 * and must keep compiling against main.
 *
 * Inputs, when they are there:
 * - the posts as the seeded test Miniflux serves them (REX_TEST_SERVER), through the reader's cleaning and
 *   rewriting: body, footnotes and cards;
 * - the owner's export (REX_TEST_EXPORT, the private rex-fixtures.json.gz): each post's content through the
 *   reader, and each blog written out as RSS 2.0, RSS 1.0 and a JSON Feed and read back by parseFeed;
 * - the 41 Atom feeds tools/make_feeds.py writes (REX_TEST_FEEDS), read by parseFeed;
 * - cases written here, with nothing private in them: addresses, dates, players, srcsets, pages and OPML.
 *
 * The snapshot lives in REX_SNAPSHOT_DIR, outside the repository, and is never committed or uploaded: it
 * holds the private posts. The posts are private and the CI log is public, so for private inputs this
 * prints only section names, post ids and character positions, never a word of a post.
 */
class OutputSnapshotTest {
    private val mode = System.getenv("REX_SNAPSHOT")?.takeIf { it.isNotEmpty() }
    private val dir = System.getenv("REX_SNAPSHOT_DIR")?.takeIf { it.isNotEmpty() }?.let(::File)
    private val server = System.getenv("REX_TEST_SERVER")?.takeIf { it.isNotEmpty() }
    private val export = System.getenv("REX_TEST_EXPORT")?.takeIf { it.isNotEmpty() }?.let(::File)
    private val feeds = System.getenv("REX_TEST_FEEDS")?.takeIf { it.isNotEmpty() }?.let(::File)

    /**
     * Differences that are improvements, as "section key" to the reason; listed in the pull request too.
     * Anything else that differs fails the test.
     */
    private val accepted: List<Pair<Regex, String>> = listOf(
        Regex("addresses resolve .*") to "addresses read as RFC 3986 and browsers do, not as java.net.URI did",
        Regex("feeds 12") to "\"..\" above the site's root dropped, as browsers do",
        Regex("players card (17|34|36)") to "addresses Java refused (a broken escape, a space, a non-ASCII host) now read",
        Regex("(server|export)-posts \\d+ feed") to "three links their authors broke (HTML inside a link, \"https:/x\", backslashes) read as browsers do",
        Regex("(atom|export)-feeds .*") to "the same three links, and entry addresses with \"..\" above the site's root",
        Regex("post-links .*") to "the same links; cards for addresses Java refused",
    )

    /** Sections whose inputs are private: only keys and positions are printed. */
    private val privateSections = setOf("server-posts", "export-posts", "export-feeds", "atom-feeds", "post-links")

    @Test
    fun outputMatchesTheSnapshot() {
        if (mode == null || dir == null) {
            println("OutputSnapshotTest: REX_SNAPSHOT or REX_SNAPSHOT_DIR not set, nothing to do")
            return
        }
        val sections = LinkedHashMap<String, Map<String, String>>()
        val timings = LinkedHashMap<String, Long>()
        sections["dates"] = dates()
        sections["weeks"] = weeks()
        sections["addresses"] = addresses()
        sections["players"] = players()
        sections["srcsets"] = srcsets()
        sections["pages"] = pages()
        sections["opml"] = opml()
        sections["feeds"] = writtenFeeds()
        sections["html"] = writtenHtml()
        if (server != null) {
            val posts = serverPosts()
            assertEquals(443, posts.size, "posts on the test server")
            sections["server-posts"] = reader(posts, timings, "server")
            sections["post-links"] = postLinks(posts)
        }
        if (export != null) {
            val (blogs, posts) = readExport(export)
            sections["export-posts"] = reader(posts, timings, "export")
            sections["export-feeds"] = exportFeeds(blogs, posts)
        }
        if (feeds != null) sections["atom-feeds"] = atomFeeds(feeds)

        when (mode) {
            "write" -> write(sections, timings)
            "compare" -> compare(sections, timings)
            else -> fail("REX_SNAPSHOT is write or compare, not $mode")
        }
    }

    // --- Writing and comparing -------------------------------------------------------------------

    private fun write(sections: Map<String, Map<String, String>>, timings: Map<String, Long>) {
        dir!!.mkdirs()
        for ((name, values) in sections) {
            // One entry at a time: the whole section as one JSON tree doesn't fit the test's memory
            File(dir, "$name.json").bufferedWriter().use { out ->
                out.write("{")
                values.entries.forEachIndexed { n, (key, value) ->
                    if (n > 0) out.write(",")
                    out.write(JsonPrimitive(key).toString())
                    out.write(":")
                    out.write(JsonPrimitive(value).toString())
                }
                out.write("}")
            }
            println("OutputSnapshotTest: wrote $name, ${values.size} items")
        }
        File(dir, "timings.json").writeText(JsonObject(timings.mapValues { JsonPrimitive(it.value) }).toString())
        for ((what, ms) in timings) println("OutputSnapshotTest: $what took $ms ms")
    }

    private fun compare(sections: Map<String, Map<String, String>>, timings: Map<String, Long>) {
        val problems = mutableListOf<String>()
        var acceptedSeen = 0
        for ((name, now) in sections) {
            val file = File(dir, "$name.json")
            if (!file.exists()) {
                problems += "$name: not in the snapshot"
                continue
            }
            val before = Json.parseToJsonElement(file.readText()).jsonObject.mapValues { it.value.jsonPrimitive.content }
            var differ = 0
            for (key in (before.keys + now.keys)) {
                val a = before[key]
                val b = now[key]
                if (a == b) continue
                val reason = accepted.firstOrNull { it.first.matches("$name $key") }?.second
                if (reason != null) {
                    acceptedSeen++
                    println("OutputSnapshotTest: $name $key differs, accepted: $reason")
                    continue
                }
                differ++
                problems += when {
                    a == null -> "$name $key: new"
                    b == null -> "$name $key: missing"
                    name in privateSections -> "$name $key: differs at character ${firstDifference(a, b)} " +
                        "(${a.length} before, ${b.length} now)"
                    else -> "$name $key: was <$a>, now <$b>"
                }
            }
            println("OutputSnapshotTest: $name, ${now.size} items, $differ differ")
        }
        val before = File(dir, "timings.json").takeIf { it.exists() }
            ?.let { Json.parseToJsonElement(it.readText()).jsonObject.mapValues { e -> e.value.jsonPrimitive.content } }
            .orEmpty()
        for ((what, ms) in timings) println("OutputSnapshotTest: $what took $ms ms (before: ${before[what] ?: "?"} ms)")
        println("OutputSnapshotTest: $acceptedSeen accepted differences")
        if (problems.isNotEmpty()) {
            problems.take(200).forEach { println("OutputSnapshotTest: $it") }
            fail("${problems.size} differences from the snapshot; the first: ${problems.first()}")
        }
    }

    private fun firstDifference(a: String, b: String): Int {
        val n = minOf(a.length, b.length)
        for (i in 0 until n) if (a[i] != b[i]) return i
        return n
    }

    /** Runs [block], and records a failure as its exception's type, as a section's value. */
    private inline fun outcome(block: () -> String): String =
        try { block() } catch (e: Throwable) { "threw ${e::class.simpleName}" }

    // --- The reader -------------------------------------------------------------------------------

    private class Post(val id: Long, val url: String, val content: String)

    private fun rewritten(r: RewrittenPost): String = buildJsonObject {
        put("body", r.body)
        put("notes", buildJsonObject {
            for ((id, n) in r.notes) put(id, buildJsonArray { add(JsonPrimitive(n.label)); add(JsonPrimitive(n.html)) })
        })
    }.toString()

    private fun reader(posts: List<Post>, timings: MutableMap<String, Long>, label: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (p in posts) {
            out["${p.id}"] = outcome { rewritten(rewritePostHtml(p.content, p.url)) }
            out["${p.id} clean"] = outcome { cleanPostForReader(p.content, p.url) }
            out["${p.id} text"] = plainText(p.content)
            out["${p.id} feed"] = outcome { cleanPostHtml(p.content, p.url) }
        }
        // How long the rewriting takes, warmed up: the best of three passes, and the longest post's best
        repeat(2) { for (p in posts) runCatching { rewritePostHtml(p.content, p.url) } }
        timings["$label: rewriting all ${posts.size} posts"] = (1..3).minOf {
            val t = System.nanoTime()
            for (p in posts) runCatching { rewritePostHtml(p.content, p.url) }
            (System.nanoTime() - t) / 1_000_000
        }
        posts.maxByOrNull { it.content.length }?.let { longest ->
            timings["$label: rewriting the longest post"] = (1..5).minOf {
                val t = System.nanoTime()
                runCatching { rewritePostHtml(longest.content, longest.url) }
                (System.nanoTime() - t) / 1_000_000
            }
        }
        return out
    }

    /** Every address in the posts resolved against the post's address, as phone-only mode does. */
    private fun postLinks(posts: List<Post>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val attr = Regex("""(?:href|src|poster)\s*=\s*"([^"]*)"""")
        for (p in posts) {
            val links = attr.findAll(p.content).map { it.groupValues[1].replace("&amp;", "&") }.toList()
            out["${p.id}"] = links.joinToString("\n") { resolve(it, p.url) }
            out["${p.id} cards"] = links.joinToString("\n") { l -> embedCard(l)?.let { "${it.link} ${it.label} ${it.thumbnail} ${it.kind}" } ?: "-" }
        }
        return out
    }

    private fun serverPosts(): List<Post> = runBlocking {
        val http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()
        val user = System.getenv("REX_TEST_USER") ?: "admin"
        val pass = System.getenv("REX_TEST_PASSWORD") ?: "test123"
        val basic = "Basic " + Base64.getEncoder().encodeToString("$user:$pass".toByteArray())
        val created = http.send(HttpRequest.newBuilder(URI("$server/v1/api-keys")).header("Authorization", basic)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("""{"description":"rex-snapshot-${System.nanoTime()}"}""")).build(),
            HttpResponse.BodyHandlers.ofString())
        assertEquals(201, created.statusCode(), "creating an API key")
        val keyId = Regex("\"id\":(\\d+)").find(created.body())!!.groupValues[1]
        val token = Regex("\"token\":\"([^\"]+)\"").find(created.body())!!.groupValues[1]
        try {
            val db = jvmDatabase(null)
            SyncEngine(db).sync(MinifluxSource(server!!, token))
            val q = db.rexQueries
            q.allEntryIds().executeAsList().sorted().map { id ->
                Post(id, q.entryById(id).executeAsOne().url, q.contentById(id).executeAsOneOrNull().orEmpty())
            }
        } finally {
            http.send(HttpRequest.newBuilder(URI("$server/v1/api-keys/$keyId")).header("Authorization", basic).DELETE().build(),
                HttpResponse.BodyHandlers.discarding())
        }
    }

    // --- The owner's export ------------------------------------------------------------------------

    private class Blog(val id: Long, val title: String, val site: String, val feedUrl: String)

    private fun readExport(file: File): Pair<List<Blog>, Map<Long, List<ExportPost>>> {
        val root = Json.parseToJsonElement(GZIPInputStream(file.inputStream()).readBytes().decodeToString()).jsonObject
        fun JsonElement?.str() = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content.orEmpty()
        val blogs = root["feeds"]!!.jsonArray.map { it.jsonObject }.map {
            Blog(it["id"].str().toLong(), it["title"].str(), it["site_url"].str(), it["feed_url"].str())
        }
        val posts = root["entries"]!!.jsonArray.map { it.jsonObject }.map { e ->
            ExportPost(e["id"].str().toLong(), e["feed_id"].str().toLong(), e["title"].str(), e["url"].str(),
                e["author"].str(), e["published_at"].str(), e["content"].str(),
                (e["tags"] as? JsonArray)?.map { it.str() }.orEmpty())
        }
        return blogs to posts.groupBy { it.feedId }
    }

    private class ExportPost(
        val id: Long, val feedId: Long, val title: String, val url: String, val author: String,
        val published: String, val content: String, val tags: List<String>,
    )

    private fun reader(posts: Map<Long, List<ExportPost>>, timings: MutableMap<String, Long>, label: String) =
        reader(posts.values.flatten().sortedBy { it.id }.map { Post(it.id, it.url, it.content) }, timings, label)

    private fun parsed(body: ByteArray, url: String): String = outcome {
        val f = parseFeed(body, url)
        buildJsonObject {
            put("format", f.format.name)
            put("title", f.title)
            put("site", f.siteUrl)
            put("entries", buildJsonArray {
                for (e in f.entries) add(buildJsonObject {
                    put("key", e.key); put("title", e.title); put("url", e.url); put("author", e.author)
                    put("published", e.published?.toString() ?: "none"); put("content", e.content)
                    put("tags", buildJsonArray { e.tags.forEach { add(JsonPrimitive(it)) } })
                })
            })
        }.toString()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** Dates as RSS writes them, in the shapes real feeds use, picked by the post's id. */
    private fun rfc822(iso: String, id: Long): String {
        val t = runCatching { java.time.OffsetDateTime.parse(iso) }.getOrNull() ?: return iso
        val shapes = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z", "EEE, d MMM yyyy HH:mm:ss 'GMT'", "dd MMM yy HH:mm 'EST'",
            "EEE, dd MMM yyyy HH:mm:ss xxx", "d MMM yyyy HH:mm:ss 'PDT'", "EEE dd MMM yyyy HH:mm:ss Z",
            "yyyy-MM-dd'T'HH:mm:ssxxx", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss.SSSZ", "yyyy-MM-dd",
        )
        val shape = shapes[(id % shapes.size).toInt()]
        val zone = if (shape.endsWith("'EST'")) java.time.ZoneOffset.ofHours(-5) else if (shape.endsWith("'PDT'"))
            java.time.ZoneOffset.ofHours(-7) else if (shape.endsWith("'GMT'")) java.time.ZoneOffset.UTC else t.offset
        return java.time.format.DateTimeFormatter.ofPattern(shape, java.util.Locale.US)
            .format(t.atZoneSameInstant(zone))
    }

    /** Each blog as RSS 2.0, RSS 1.0 and a JSON Feed, with relative links and xml:base, read back. */
    private fun exportFeeds(blogs: List<Blog>, posts: Map<Long, List<ExportPost>>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (b in blogs.sortedBy { it.id }) {
            val items = posts[b.id].orEmpty().sortedBy { it.id }
            val rss2 = buildString {
                append("""<?xml version="1.0" encoding="UTF-8"?><rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:atom="http://www.w3.org/2005/Atom"><channel>""")
                append("<title>${esc(b.title)}</title><link>${esc(b.site)}</link>")
                append("""<atom:link rel="self" href="${esc(b.feedUrl)}"/>""")
                for ((i, p) in items.withIndex()) {
                    append("<item><title>${esc(p.title)}</title>")
                    if (i % 3 == 0) append("<link>${esc(p.url)}</link><guid>${esc(p.url)}</guid>")
                    else if (i % 3 == 1) append("<guid isPermaLink=\"false\">post-${p.id}</guid><link>${esc(p.url)}</link>")
                    else append("<guid>${esc(p.url)}</guid>")
                    append("<pubDate>${esc(rfc822(p.published, p.id))}</pubDate>")
                    if (p.author.isNotEmpty()) append(if (i % 2 == 0) "<dc:creator>${esc(p.author)}</dc:creator>" else "<author>x@y.example (${esc(p.author)})</author>")
                    for (t in p.tags) append("<category>${esc(t)}</category>")
                    if (i % 2 == 0) append("<content:encoded><![CDATA[${p.content.replace("]]>", "]]]]><![CDATA[>")}]]></content:encoded>")
                    else append("<description>${esc(p.content)}</description>")
                    append("</item>")
                }
                append("</channel></rss>")
            }
            out["${b.id} rss2"] = parsed(rss2.encodeToByteArray(), b.feedUrl)
            val rss1 = buildString {
                append("""<?xml version="1.0"?><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" xmlns="http://purl.org/rss/1.0/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:content="http://purl.org/rss/1.0/modules/content/">""")
                append("<channel rdf:about=\"${esc(b.feedUrl)}\"><title>${esc(b.title)}</title><link>${esc(b.site)}</link></channel>")
                for (p in items) {
                    append("<item rdf:about=\"${esc(p.url)}\"><title>${esc(p.title)}</title><link>${esc(p.url)}</link>")
                    append("<dc:date>${esc(p.published)}</dc:date><dc:creator>${esc(p.author)}</dc:creator>")
                    for (t in p.tags) append("<dc:subject>${esc(t)}</dc:subject>")
                    append("<content:encoded>${esc(p.content)}</content:encoded></item>")
                }
                append("</rdf:RDF>")
            }
            out["${b.id} rss1"] = parsed(rss1.encodeToByteArray(), b.feedUrl)
            val jsonFeed = buildJsonObject {
                put("version", "https://jsonfeed.org/version/1.1")
                put("title", b.title); put("home_page_url", b.site); put("feed_url", b.feedUrl)
                put("items", buildJsonArray {
                    for ((i, p) in items.withIndex()) add(buildJsonObject {
                        put("id", if (i % 2 == 0) p.url else "${p.id}"); put("url", p.url); put("title", p.title)
                        put("date_published", p.published)
                        if (i % 4 == 3) put("content_text", plainText(p.content)) else put("content_html", p.content)
                        put("authors", buildJsonArray { add(buildJsonObject { put("name", p.author) }) })
                        put("tags", buildJsonArray { p.tags.forEach { add(JsonPrimitive(it)) } })
                    })
                })
            }.toString()
            out["${b.id} json"] = parsed(jsonFeed.encodeToByteArray(), b.feedUrl)
            // The same RSS in another encoding, declared and undeclared
            out["${b.id} rss2 utf-16"] = parsed(rss2.replace("encoding=\"UTF-8\"", "encoding=\"UTF-16\"").toByteArray(Charsets.UTF_16), b.feedUrl)
            out["${b.id} rss2 latin-1"] = parsed(rss2.replace("encoding=\"UTF-8\"", "encoding=\"ISO-8859-1\"")
                .toByteArray(Charsets.ISO_8859_1), b.feedUrl)
        }
        return out
    }

    private fun atomFeeds(dir: File): Map<String, String> {
        val manifest = Json.parseToJsonElement(File(dir, "manifest.json").readText()).jsonObject
        return manifest["feeds"]!!.jsonArray.map { it.jsonObject }.withIndex().associate { (i, f) ->
            val url = f["test_feed_url"]!!.jsonPrimitive.content
            "$i" to parsed(File(dir, url.substringAfterLast('/')).readBytes(), url)
        }
    }

    // --- Cases written here --------------------------------------------------------------------------

    private val dateCases = listOf(
        "Mon, 15 Dec 2026 10:30:00 +0000", "Mon, 15 Dec 2026 10:30:00 GMT", "15 Dec 2026 10:30:00 +0530",
        "Mon, 15 Dec 2026 10:30 EST", "15 Dec 26 09:00 EST", "Mon,15 Dec 2026 10:30:00 PDT", "Monday, 15 December 2026 10:30:00 CET",
        "15-Dec-2026 10:30:00 +01:00", "Mon, 5 Jan 1998 00:00:00 -0800", "Mon, 15 Dec 2026 10:30:00.123 +0000",
        "Mon, 15 Dec 2026", "15 Dec 2026", "Mon, 15 Dec 2026 10:30:00", "Mon, 15 Dec 2026 10:30:00 XYZ",
        "Mon, 31 Feb 2026 10:30:00 +0000", "Mon, 15 Foo 2026 10:30:00 +0000", "Mon, 15 Dec 2026 25:30:00 +0000",
        "Mon, 15 Dec 2026 10:61:00 +0000", "Mon, 15 Dec 2026 10:30:00 +2400", "Mon, 15 Dec 2026 10:30:00 -1900",
        "Mon, 15 Dec 2026 10:30:00 +1800", "Tue, 1 Jan 50 00:00:00 GMT", "Tue, 1 Jan 49 00:00:00 GMT",
        "Thu, 01 Jan 1970 00:00:00 GMT", "Sun, 29 Feb 2032 12:00:00 IST", "Sat, 29 Feb 2025 12:00:00 IST",
        "15 dec 2026 10:30:00 gmt", "15 DEC 2026 10:30:00 Z", "15 Dec. 2026 10:30 UT", "15 December 2026 10:30:00 JST",
        "Mon, 15 Dec 2026 10:30:00 AEST", "Mon, 15 Dec 2026 10:30:00 BST", "Mon, 15 Dec 2026 10:30:00 CEST",
        "2026-12-15T10:30:00Z", "2026-12-15T10:30:00z", "2026-12-15t10:30:00Z", "2026-12-15T10:30:00+05:30",
        "2026-12-15T10:30:00.123456789+05:30", "2026-12-15T10:30:00.1234567891Z", "2026-12-15T10:30Z",
        "2026-12-15T10:30:00+0530", "2026-12-15T10:30:00-0800", "2026-12-15T10:30+0530", "2026-12-15T10:30:00+05",
        "2026-12-15T10:30:00+05:30:15", "2026-12-15T10:30:00+18:00", "2026-12-15T10:30:00+19:00",
        "2026-12-15T10:30:00", "2026-12-15T10:30", "2026-12-15T10:30:00.5", "2026-12-15", "2026-12-15 10:30:00",
        "2026-12-15 10:30:00 UTC", "2026-12-15 10:30:00UTC", "2026-12-15T10:30:00 +05:30", "2026-12-15 10:30:00 +0530",
        "2026-12-15T24:00:00Z", "2026-02-30T10:30:00Z", "2026-02-30", "2026-13-01", "2026-12-15T10:30:60Z",
        "2026-12-15Tjunk", "2026-12-15junk", "2026-1-5", "2026-01-05T1:02:03Z", "20261215", "2026-12-15T10:30:00,5Z",
        "2026-12-15T10:30:00.Z", "12026-12-15T10:30:00Z", "0001-01-01T00:00:00Z", "1969-12-31T23:59:59.999Z",
        "2026-12-15T10:30:00-00:00", "2026-12-15T10:30:00+00", "2026-12-15T10:30:00GMT", " 2026-12-15T10:30:00Z ",
        "2026-12-15T10:30:00\u00A0Z", "2026-12-15T10:30:00  Z", "  Mon,  15   Dec 2026 10:30:00   +0000 ", "",
        " ", "yesterday", "1734259800", "Mon, 15 Dec 2026 10:30:00 +05:30", "Mon, 15 Dec 2026 10:30:00 +5:30",
        "Mon, 15 Dec 2026 10:30:00 +053", "Mon, 15 Dec 2026 1:3:4 +0000", "Mon, 15 Dec 2026 10:30:00 -0000",
        "Mon, 15 Dec 2026T10:30:00 +0000", "15 Dec 2026 10:30:00 EDT extra", "Fri, 13 Mar 2026 02:30:00 EST",
        "2026-03-08T02:30:00", "Wed, 02 Oct 2002 08:00:00 EST", "Wed, 02 Oct 2002 13:00:00 GMT",
        "Wed, 02 Oct 2002 15:00:00 +0200", "Sat, 07 Sep 2002 0:00:01 GMT", "1 Jan 2000", "Jan 1 2000",
    )

    private fun dates(): Map<String, String> =
        dateCases.withIndex().associate { (i, s) -> "$i" to outcome { parseDate(s)?.toString() ?: "none" } }

    private val zones = listOf("Asia/Kolkata", "America/New_York", "Europe/London", "Australia/Lord_Howe",
        "Pacific/Chatham", "America/Sao_Paulo", "America/Santiago", "Asia/Tehran", "Pacific/Apia", "UTC")

    private fun weeks(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        // Every twelve hours from 2023 to 2028, which crosses every clock change in these zones
        val start = 1_672_531_200_000L // 2023-01-01T00:00Z
        for (zone in zones) {
            var t = start
            var i = 0
            while (t < 1_830_297_600_000L) { // 2028-01-01
                val w = weekStartOf(t, zone)
                val m = monthStartOf(t, zone)
                out["$zone $i"] = listOf(w, addWeeks(w, 1, zone), addWeeks(w, -3, zone), localDate(t, zone),
                    m, addMonths(m, 1, zone), addMonths(m, -13, zone), localDate(w, zone)).joinToString(" ")
                t += 12 * 3_600_000L + 7 * 60_000L
                i++
            }
        }
        return out
    }

    private val bases = listOf("https://blog.example/2026/12/post.html", "https://blog.example/2026/12/", "https://blog.example",
        "https://blog.example/a/b/c?x=1#top", "http://Blog.Example:8080/a/./b/../c", "https://blog.example/p?q=1",
        "", "not a url", "https://blog.example/a b/c", "https://xn--bcher-kva.example/ä/ö")

    private val hrefs = listOf("", " ", "#", "#fn:1", "#fn%3A1", "?page=2", "?", "post2.html", "./post2.html", "../post2.html",
        "../../../../x", "/", "/abs/path", "//cdn.example/img.png", "//cdn.example", "https://other.example/x?y=1#z",
        "HTTPS://Other.Example/X", "http://other.example", "mailto:a@b.example", "javascript:alert(1)", "data:image/png;base64,AAAA",
        "tel:+123", "ftp://files.example/a", "a b.html", "a%20b.html", "/wiki/Help:Contents", "Help:Contents", "a:b",
        "img.png?w=1,2&h=3", "café.html", "/ü/ä?ö=1", "https://blog.example/a/../b/./c", ".", "..", "./", "../",
        "/./a", "/../a", "x/../../y", "#top bottom", "  /padded  ", "https://user:pw@host.example/x", "https://[::1]/x",
        "https://host.example:99999/x", "https://host_name.example/x", "http:/one-slash", "https:no-slash", "//",
        "///triple", "\\back\\slash", "https://blog.example/x?a=%zz", "%E2%82%AC", "https://blog.example/%E2%82%AC",
        "https://blog.example/a|b", "https://blog.example/{x}", "https://blog.example/x\"y", "file:///etc/passwd",
        "about:blank", "https://-bad-.example/", "https://ex ample.com/", "?q=a b", "#a b", "x?y#z", "https://blog.example#",
        "https://blog.example?", "HTTP://BLOG.EXAMPLE/PATH", "https://blog.example/a/b/../../../../c", "g;x?y#s",
        "g;x=1/../y", ";x", "g?y/./x", "g#s/../x", "http:g")

    private fun addresses(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((i, b) in bases.withIndex()) for ((j, h) in hrefs.withIndex()) out["resolve $i $j"] = outcome { resolve(h, b) }
        return out
    }

    private val playerCases = listOf(
        "https://www.youtube.com/embed/dQw4w9WgXcQ", "https://www.youtube.com/embed/dQw4w9WgXcQ?start=90",
        "//www.youtube.com/embed/dQw4w9WgXcQ?t=1m30s", "https://youtu.be/dQw4w9WgXcQ?t=42", "https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=1h2m3s",
        "https://www.youtube-nocookie.com/embed/videoseries?list=PL1234567890", "https://www.youtube.com/embed/?list=PLabc_DEF-123",
        "https://www.youtube.com/shorts/abcdefghijk", "https://www.youtube.com/v/abcdefghijk", "https://www.youtube.com/embed/x",
        "https://player.vimeo.com/video/123456789?h=abcdef12", "https://player.vimeo.com/video/123456789?h=XYZ", "https://vimeo.com/123",
        "https://player.vimeo.com/", "https://w.soundcloud.com/player/?url=https%3A//api.soundcloud.com/tracks/123&color=ff5500",
        "https://w.soundcloud.com/player/?url=https%3A%2F%2Fsoundcloud.com%2Fartist%2Ftrack", "https://w.soundcloud.com/player/?url=//soundcloud.com/a/b",
        "https://w.soundcloud.com/player/?url=%zz", "http://open.spotify.com/embed/track/abc", "https://bandcamp.com/EmbeddedPlayer/album=1/",
        "https://www.example.com/embed?a=1+2&b=%E2%82%AC", "javascript:alert(1)", "data:text/html,x", "", " ", "about:blank",
        "https://www.youtube.com/embed/dQw4w9WgXcQ?start=0", "https://www.youtube.com/embed/dQw4w9WgXcQ?start=-5",
        "https://www.youtube.com/watch?v=dQw4w9WgXcQ&v=other1234", "https://www.youtube.com/watch?V=dQw4w9WgXcQ",
        "https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=90s&list=PLx", "https://YOUTUBE.com/embed/dQw4w9WgXcQ",
        "HTTPS://www.youtube.com/embed/dQw4w9WgXcQ", "https://www.youtube.com/embed/dQw4w9WgXcQ?t=1m", "https://www.youtube.com/embed/a b",
        "https://ex ample.com/x", "https://例え.jp/embed", "https://host.example:8443/embed/1", "https://user@host.example/x",
        "https:///nohost", "//", "https://www.youtube.com/embed/dQw4w9WgXcQ?start=1.5", "https://www.youtube.com/embed/dQw4w9WgXcQ?a&start=3",
        "https://www.youtube.com/embed/dQw4w9WgXcQ?=x&start", "https://player.vimeo.com/video/abc", "https://vimeo.com/channels/staff/123456",
    )

    private fun players(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((i, s) in playerCases.withIndex()) {
            out["card $i"] = outcome { embedCard(s)?.let { "${it.link} | ${it.label} | ${it.thumbnail} | ${it.kind}" } ?: "none" }
        }
        for (s in listOf(null, "", "0", "90", "90s", "1m30s", "1h", "1h2m3s", "2m", "abc", "1m30", " 45 ", "-3", "00", "1H2M")) {
            out["start $s"] = outcome { startSeconds(s)?.toString() ?: "none" }
        }
        return out
    }

    private fun srcsets(): Map<String, String> {
        val cases = listOf("", "a.png", "a.png 1x, b.png 2x", "a.png 100w, b.png 200w", "a.png, b.png 2x",
            "https://cdn.example/img,w_100.png 100w, https://cdn.example/img,w_200.png 200w", "a.png 1.5x", "a.png 0x",
            "a.png 100w 2x", "a.png foo", "a.png (max-width: 600px) 100w", "a.png 100h", ",,a.png,, b.png 2x", "a.png 100w,b.png 200w",
            "a.png\t100w,\nb.png 200w", "data:image/png;base64,AAA= 1x", "a.png 2.0x, b.png 3x")
        return cases.withIndex().associate { (i, s) -> "$i" to srcsetCandidates(s).joinToString(" | ") { "${it.url} ${it.width} ${it.density}" } }
    }

    private fun pages(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val dir = File("src/jvmTest/resources/pages").takeIf { it.isDirectory }
        dir?.listFiles()?.sortedBy { it.name }?.forEach { f ->
            out["file ${f.name}"] = outcome { feedLinksInPage(f.readBytes(), "https://blog.example/").toString() }
        }
        val cases = listOf(
            """<html><head><link rel="alternate" type="application/rss+xml" title="Posts" href="/feed.xml"><link rel="alternate" type="application/atom+xml" title="Comments" href="/comments/feed"></head></html>""",
            """<html><head><link rel="Alternate Home" type="application/atom+xml; charset=utf-8" href="atom.xml"><link rel="alternate" type="application/feed+json" href="https://x.example/feed.json"></head></html>""",
            """<link rel="alternate" type="text/html" href="/other"><link rel="alternate" type="application/rss+xml" href="javascript:x"><link rel="alternate" type="application/rss+xml" href="">""",
            """<html><head><link rel=alternate type=application/rss+xml href=//cdn.example/f title="Only comments"></head></html>""",
            """<html><head><link rel="alternate" type="application/rss+xml" href="/a.xml"><link rel="alternate" type="application/rss+xml" href="/a.xml"></head></html>""",
            "\u0000\u0001 not html at all", "",
        )
        for ((i, c) in cases.withIndex()) {
            out["case $i"] = outcome { feedLinksInPage(c.encodeToByteArray(), "https://blog.example/blog/").toString() }
        }
        // A page in Latin-1 declared in a meta tag
        out["latin-1"] = outcome {
            feedLinksInPage("""<html><head><meta charset="iso-8859-1"><link rel="alternate" type="application/rss+xml" title="Café" href="/f"></head></html>"""
                .toByteArray(Charsets.ISO_8859_1), "https://blog.example/").toString()
        }
        return out
    }

    private fun opml(): Map<String, String> {
        val cases = listOf(
            """<?xml version="1.0"?><opml version="2.0"><body><outline text="Folder"><outline type="rss" text="One" xmlUrl="https://a.example/feed" htmlUrl="https://a.example/"/><outline title="Two &quot;q&quot; &lt;b&gt;" xmlURL="https://b.example/rss"/></outline><outline text="Three" xmlurl="ftp://c.example/x"/><outline text="" XMLURL="https://d.example/f"/></body></opml>""",
            """<opml><body><outline text="A" xmlUrl="https://a.example/feed"><outline text="B" xmlUrl="https://b.example/feed"></body>""",
            """<x:opml xmlns:x="urn:x"><x:body><x:outline text="N" xmlUrl="https://n.example/f"/></x:body></x:opml>""",
            """<opml><body><outline text="Dup" xmlUrl="https://a.example/feed"/><outline text="Dup2" xmlUrl="https://a.example/feed"/><outline text=" spaced " xmlUrl=" https://s.example/f "/></body></opml>""",
            """{"version":1}""", "<html><body>Hi</body></html>", "", "<opml>&nbsp;&amp;<body><outline text=\"E&eacute;\" xmlUrl=\"https://e.example/f\"/></body></opml>",
        )
        return cases.withIndex().associate { (i, c) -> "$i" to outcome { parseOpml(c.encodeToByteArray()).toString() } }
    }

    /** Feeds written here: the shapes real feeds get wrong, in every format. */
    private fun writtenFeeds(): Map<String, String> {
        val cases = listOf(
            """<?xml version="1.0" encoding="UTF-8"?><rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/" xmlns:dc="http://purl.org/dc/elements/1.1/"><channel><title>Alice's &amp; Blog</title><link>https://blog.example/</link><managingEditor>alice@blog.example (Alice A.)</managingEditor><item><title>Full &lt;b&gt;post&lt;/b&gt;</title><link>/full</link><guid isPermaLink="false">post-1</guid><pubDate>Mon, 15 Dec 2026 10:30:00 +0000</pubDate><description>A summary</description><content:encoded><![CDATA[<p>The <b>whole</b> post <a href="rel.html">rel</a> <img data-src="lazy.png" src="data:image/gif;base64,R0lG"> <iframe src="https://www.youtube.com/embed/dQw4w9WgXcQ"></iframe><iframe src="https://evil.example/x"></iframe><script>x()</script></p>]]></content:encoded><dc:creator>Bob</dc:creator><category> a  b </category><category>A B</category></item><item><title></title><description>&lt;p&gt;Escaped &amp;amp; summary with &amp;nbsp; and more text that goes on for a while so the title is cut from it at one hundred characters or so, right?&lt;/p&gt;</description><pubDate>15 Dec 26 09:00 EST</pubDate></item><item><description>No title, no link, no date</description></item></channel></rss>""",
            """<rss><channel><title>Broken &nbsp; feed & stray</title><item><title>Unclosed<item><title>Second</title><link>https://b.example/2</link></item></channel>""",
            """<?xml version="1.0" encoding="ISO-8859-1"?><rss version="2.0"><channel><title>Caf\u00e9</title><item><title>Cr\u00e8me</title><guid>https://c.example/1</guid></item></channel></rss>""",
            """<feed xmlns="http://www.w3.org/2005/Atom" xml:base="https://atom.example/blog/"><title type="html">Atom &amp;lt;i&amp;gt;feed&amp;lt;/i&amp;gt;</title><link href="/" rel="alternate" type="text/html"/><link href="feed.xml" rel="self"/><author><name>Ann</name></author><entry xml:base="posts/"><id>urn:1</id><title type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml">X<b>HTML</b> title</div></title><link href="one.html"/><published>2026-12-15T10:30:00+05:30</published><content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml"><p>Body <a href="two.html">two</a> <a href="#fn:1">1</a></p><p id="fn:1">Note</p></div></content><category term="t1"/><category label="t2"/></entry><entry><id>urn:2</id><title>Text</title><link rel="enclosure" href="a.mp3"/><updated>2026-12-14T10:30:00Z</updated><summary type="text">Line one
line two

Para two &amp; more</summary><author><email>e@x.example</email></author></entry><entry><id>urn:3</id><title type="html">&lt;b&gt;Bold&lt;/b&gt;</title><content src="https://x.example/c"/><summary type="html">&lt;p&gt;S&lt;/p&gt;</summary><source><author><name>Src</name></author></source></entry></feed>""",
            """{"version":"https://jsonfeed.org/version/1","title":"J  feed","home_page_url":"/","feed_url":"https://j.example/feed.json","author":{"name":"Old"},"items":[{"id":1,"url":"p/1","title":"One","content_text":"Plain & simple\n\nSecond","date_published":"2026-12-15T10:30:00Z","tags":["x",1,"y"]},{"id":"2","external_url":"https://ext.example","summary":"Sum","authors":[{"name":"A"},{"name":"A"},{"name":"B"}],"date_modified":"2026-12-14"},{"content_html":"<p>no id</p>"}]}""",
            """{"title":"not a json feed"}""", "<html><body><p>A web page</p></body></html>", "", "   ",
            """<?xml version="1.0"?><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" xmlns="http://purl.org/rss/1.0/"><channel rdf:about="https://r.example/"><title>RDF</title><link>https://r.example/</link></channel><item rdf:about="https://r.example/1"><title>R1</title><link>https://r.example/1</link></item></rdf:RDF>""",
            """<channel><title>Bare channel</title><item><title>I</title><link>https://bare.example/i</link></item></channel>""",
            "\uFEFF<?xml version=\"1.0\"?><rss><channel><title>BOM</title><item><guid>g</guid><title>T</title><guid>g</guid></item><item><guid>g</guid><title>Dup</title></item></channel></rss>",
            """<rss version="2.0"><channel><title>Relative</title><link>/home</link><item><title>Rel</title><link>../up/post</link><description><![CDATA[<img src="/i.png" srcset="/i.png 1x, //cdn.example/i,2.png 2x"><video src="v.mp4" poster="p.jpg"></video><a href="mailto:a@b.example">m</a><a href="javascript:x">j</a><math display="inline" xmlns="bad"><mi>x</mi></math><details open><summary>S</summary>D</details><table><tr><td colspan="2">t</td></tr></table><svg><circle/></svg><object data="x.swf"></object>]]></description></item></channel></rss>""",
        )
        return cases.withIndex().associate { (i, c) ->
            val bytes = if (i == 2) c.toByteArray(Charsets.ISO_8859_1) else c.encodeToByteArray()
            "$i" to parsed(bytes, "https://blog.example/feed.xml")
        }
    }

    /** Post bodies written here, through the reader: footnotes in each style, players, images and tables. */
    private fun writtenHtml(): Map<String, String> {
        val cases = listOf(
            """<p>Text<sup id="fnref:1"><a href="#fn:1" class="footnote">1</a></sup> and <a href="#sec">a section</a> and <a href="#nowhere">nothing</a>.</p><h2 id="sec">Sec</h2><div class="footnotes"><ol><li id="fn:1"><p>The note <a href="#sec">see</a> <a href="#fn:2">2</a> <img src="n.png"><a href="#fnref:1" class="reversefootnote">↩</a></p></li><li id="fn:2">Two</li></ol></div>""",
            """<p>Sub<a href="#footnote-1" id="footnote-anchor-1" class="footnote-anchor">1</a></p><div class="footnote"><a id="footnote-1" href="#footnote-anchor-1" class="footnote-number">1</a><div class="footnote-content"><p>Substack note</p></div></div>""",
            """<p>Bare<a href="#footnote-2" id="footnote-anchor-2">2</a> after Miniflux</p><a id="footnote-2" href="#footnote-anchor-2">2</a><p>Note two text</p><a id="footnote-3" href="#footnote-anchor-3">3</a><p>Three</p>""",
            """<p>Generic<sup><a href="#n1">[1]</a></sup> <sup><a href="https://blog.example/post#n2">a long label here</a></sup></p><ol><li id="n1">One</li><li id="n2">Two</li></ol><p><a name="old">old anchor</a><a href="#old">to old</a></p>""",
            """<iframe src="https://www.youtube.com/embed/dQw4w9WgXcQ?start=30"></iframe><iframe src="//player.vimeo.com/video/1"></iframe><iframe></iframe><iframe src="javascript:x"></iframe><video src="v.mp4" autoplay></video><audio src="a.mp3"></audio><embed src="https://www.youtube.com/v/dQw4w9WgXcQ"><object data="https://player.vimeo.com/video/2"><embed src="x"></object><object><param name="movie" value="//w.soundcloud.com/player/?url=https%3A//soundcloud.com/a/b"></object>""",
            """<p><img src="a.png" srcset="a.png 1x, a@2x.png 2x"> <a href="big.jpg"><img src="small.jpg"></a> <a href="/page"><img src="p.png"></a> <picture><source srcset="w.webp 800w, w2.webp 1600w" type="image/webp"><img src="w.jpg"></picture> <img src="data:image/png;base64,AA"> <img> <img src="data:text/html,x"> <img src="javascript:x" srcset="javascript:y 1x, ok.png 2x"></p>""",
            """<table><tr><td><table><tr><td>inner</td></tr></table></td></tr></table><p>Formula <math display="block"><mi>x</mi></math> and <math display="weird" xmlns="http://www.w3.org/1998/Math/MathML"><mfrac><mn>1</mn><mn>2</mn></mfrac></math></p>""",
            """<script>alert(1)</script><style>p{}</style><form><input value="x"><button>b</button></form><p onclick="x()" style="color:red" class="rex-card keep" referrerpolicy="origin">Clean <a href="javascript:alert(1)" target="_blank">js</a> <a href="https://ok.example" target="_blank" referrerpolicy="no-referrer">ok</a></p><svg><text>svg</text></svg><noscript>ns</noscript><img loading="weird" src="i.png"><img loading="lazy" src="j.png"><source src="x"><source>""",
            """<p>Entities &amp; &lt;tag&gt; &nbsp; &copy; &#8212; &#x1F600; "quotes" 'apos' <a href="https://x.example/?a=1&b=2&amp;c=3" title="T &quot;q&quot;">link</a></p><pre>  pre
  text  </pre><p>Unclosed <b>bold <i>both</p><p>After</p>""",
            """<details><summary>Sum</summary><p>Hidden</p></details><dl><dt id="t">T</dt><dd>D</dd></dl><ruby>漢<rt>kan</rt></ruby><p dir="rtl" lang="ar">عربي</p><blockquote cite="https://q.example">Q</blockquote><q cite="javascript:x">q</q><time datetime="2026-12-15">today</time><ol start="3" reversed type="a"><li value="5">x</li></ol>""",
            """<p>Link to <a href="https://blog.example/post#sec">same page</a>, <a href="https://blog.example/other#sec">other page</a>, <a href="#s%C3%A9c">encoded</a></p><h3 id="séc">É</h3><h2 id="sec">S</h2>""",
            "", "plain text", "<p>&lt;script&gt;</p>", """<div><div><p>Nested divs</p></div></div><center>c</center><font color="red">f</font>""",
        )
        val out = LinkedHashMap<String, String>()
        for ((i, c) in cases.withIndex()) {
            out["$i"] = outcome { rewritten(rewritePostHtml(c, "https://blog.example/post")) }
            out["$i clean"] = outcome { cleanPostForReader(c, "https://blog.example/post") }
            out["$i no base"] = outcome { rewritten(rewritePostHtml(c, "")) }
            out["$i text"] = plainText(c)
            out["$i feed"] = outcome { cleanPostHtml(c, "https://blog.example/post") }
        }
        return out
    }
}
