package io.github.reosam.rex.local

import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Short feeds written for these tests, one per format, plus the cases real feeds get wrong. */
class FeedParserTest {
    private fun parse(text: String, url: String = "https://blog.example/feed.xml") = parseFeed(text.encodeToByteArray(), url)
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilliseconds()

    @Test
    fun rss2WithFullContentAuthorsAndDates() {
        val feed = parse(
            """<?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/" xmlns:dc="http://purl.org/dc/elements/1.1/">
              <channel>
                <title>Alice's Blog</title>
                <link>https://blog.example/</link>
                <managingEditor>alice@blog.example (Alice A.)</managingEditor>
                <item>
                  <title>Full post</title>
                  <link>https://blog.example/full</link>
                  <guid isPermaLink="false">post-1</guid>
                  <pubDate>Mon, 15 Dec 2026 10:30:00 +0000</pubDate>
                  <description>A summary</description>
                  <content:encoded><![CDATA[<p>The <b>whole</b> post</p>]]></content:encoded>
                  <dc:creator>Bob</dc:creator>
                </item>
                <item>
                  <title>Summary only</title>
                  <link>https://blog.example/summary</link>
                  <pubDate>15 Dec 26 09:00 EST</pubDate>
                  <description>&lt;p&gt;Escaped &amp;amp; summary&lt;/p&gt;</description>
                </item>
              </channel>
            </rss>""",
        )
        assertEquals(FeedFormat.Rss2, feed.format)
        assertEquals("Alice's Blog", feed.title)
        assertEquals("https://blog.example/", feed.siteUrl)
        val (full, summary) = feed.entries
        assertEquals("guid:post-1", full.key)
        assertEquals("<p>The <b>whole</b> post</p>", full.content)
        assertEquals("Bob", full.author, "the post's own author")
        assertEquals(ms("2026-12-15T10:30:00Z"), full.published)
        assertEquals("link:https://blog.example/summary", summary.key, "no GUID: its link")
        assertEquals("<p>Escaped &amp; summary</p>", summary.content)
        assertEquals("Alice A.", summary.author, "else the feed's")
        assertEquals(ms("2026-12-15T14:00:00Z"), summary.published, "EST and a two-digit year")
    }

    @Test
    fun rss1Rdf() {
        val feed = parse(
            """<?xml version="1.0"?>
            <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" xmlns="http://purl.org/rss/1.0/"
                     xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:content="http://purl.org/rss/1.0/modules/content/">
              <channel rdf:about="https://old.example/">
                <title>Old School</title>
                <link>https://old.example/</link>
                <dc:creator>Carol</dc:creator>
              </channel>
              <item rdf:about="https://old.example/a">
                <title>First</title>
                <link>https://old.example/a</link>
                <dc:date>2026-12-01T08:00:00+01:00</dc:date>
                <description>Short</description>
                <content:encoded>&lt;p&gt;Long&lt;/p&gt;</content:encoded>
              </item>
              <item rdf:about="https://old.example/b">
                <title>Second</title>
                <link>https://old.example/b</link>
              </item>
            </rdf:RDF>""",
        )
        assertEquals(FeedFormat.Rss1, feed.format)
        assertEquals("Old School", feed.title)
        assertEquals(2, feed.entries.size)
        assertEquals("guid:https://old.example/a", feed.entries[0].key, "rdf:about is the item's id")
        assertEquals("<p>Long</p>", feed.entries[0].content)
        assertEquals("Carol", feed.entries[0].author)
        assertEquals(ms("2026-12-01T07:00:00Z"), feed.entries[0].published)
        assertNull(feed.entries[1].published, "no date: first seen, decided when stored")
    }

    @Test
    fun atomWithEveryContentType() {
        val feed = parse(
            """<?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom" xml:base="https://atom.example/blog/">
              <title type="html">Dan &amp;lt;3 Atom</title>
              <link rel="self" href="https://atom.example/feed.atom"/>
              <link rel="alternate" type="text/html" href="/"/>
              <author><name>Dan</name></author>
              <entry>
                <title type="html">&lt;em&gt;Emphasis&lt;/em&gt; &amp;amp; more</title>
                <id>urn:uuid:1</id>
                <link href="posts/one"/>
                <updated>2026-12-10T12:00:00Z</updated>
                <published>2026-12-09T12:00:00Z</published>
                <summary>Summary</summary>
                <content type="html">&lt;p&gt;HTML &lt;a href="../about"&gt;about&lt;/a&gt;&lt;/p&gt;</content>
              </entry>
              <entry>
                <title type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml">XHTML <b>title</b></div></title>
                <id>urn:uuid:2</id>
                <link rel="alternate" href="https://atom.example/two"/>
                <updated>2026-12-11T12:00:00Z</updated>
                <author><name>Erin</name></author>
                <content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml"><p>Inline <i>xhtml</i></p></div></content>
              </entry>
              <entry>
                <title>Plain text</title>
                <id>urn:uuid:3</id>
                <content type="text">Line one &lt;not a tag&gt;

            Second paragraph</content>
              </entry>
            </feed>""",
        )
        assertEquals(FeedFormat.Atom, feed.format)
        assertEquals("Dan <3 Atom", feed.title)
        assertEquals("https://atom.example/", feed.siteUrl, "relative to xml:base")
        val (one, two, three) = feed.entries
        assertEquals("Emphasis & more", one.title, "HTML in a title becomes text")
        assertEquals("https://atom.example/blog/posts/one", one.url)
        assertEquals(ms("2026-12-09T12:00:00Z"), one.published, "published before updated")
        assertEquals("<p>HTML <a href=\"https://atom.example/blog/about\">about</a></p>", one.content,
            "content over summary, its links made absolute against the post")
        assertEquals("Dan", one.author, "the feed's author when the post names none")
        assertEquals("XHTML title", two.title)
        assertEquals("<p>Inline <i>xhtml</i></p>", two.content)
        assertEquals("Erin", two.author)
        assertEquals(ms("2026-12-11T12:00:00Z"), two.published, "updated when there is no published")
        assertEquals("<p>Line one &lt;not a tag&gt;</p><p>Second paragraph</p>", three.content)
    }

    @Test
    fun jsonFeed() {
        val feed = parse(
            """{
              "version": "https://jsonfeed.org/version/1.1",
              "title": "Jason",
              "home_page_url": "https://json.example/",
              "feed_url": "https://json.example/feed.json",
              "authors": [{"name": "Jay"}],
              "items": [
                {"id": 1, "url": "/one", "title": "One", "content_html": "<p>Hi</p>",
                 "date_published": "2026-12-12T09:00:00-05:00"},
                {"id": "two", "content_text": "Just text", "date_modified": "2026-12-13T00:00:00Z",
                 "authors": [{"name": "Kim"}]}
              ]
            }""",
            url = "https://json.example/feed.json",
        )
        assertEquals(FeedFormat.JsonFeed, feed.format)
        assertEquals("Jason", feed.title)
        val (one, two) = feed.entries
        assertEquals("guid:1", one.key, "a numeric id counts too")
        assertEquals("https://json.example/one", one.url)
        assertEquals(ms("2026-12-12T14:00:00Z"), one.published)
        assertEquals("Jay", one.author)
        assertEquals("<p>Just text</p>", two.content)
        assertEquals("Just text", two.title, "no title: the start of the text")
        assertEquals("Kim", two.author)
        assertEquals(ms("2026-12-13T00:00:00Z"), two.published)
    }

    @Test
    fun noGuidNoLinkIsRecognisedByTitleAndDate() {
        val doc = """<rss version="2.0"><channel><title>T</title>
            <item><title>Same</title><pubDate>Tue, 16 Dec 2026 08:00:00 GMT</pubDate><description>a</description></item>
            <item><title>Same</title><pubDate>Wed, 17 Dec 2026 08:00:00 GMT</pubDate><description>b</description></item>
            </channel></rss>"""
        val first = parse(doc).entries
        val again = parse(doc.replace(">a<", ">changed<")).entries
        assertTrue(first[0].key.startsWith("hash:"))
        assertFalse(first[0].key == first[1].key, "different dates, different posts")
        assertEquals(first.map { it.key }, again.map { it.key }, "the text doesn't make the key")
    }

    @Test
    fun relativeLinksResolveAgainstTheFeedAddressAfterRedirects() {
        val feed = parse(
            """<rss version="2.0"><channel><title>R</title><link>/</link>
               <item><title>Rel</title><link>/2026/rel</link><guid>g</guid>
               <description>&lt;img src="img/a.png" srcset="img/a2.png 2x"&gt;&lt;a href="#fn:1"&gt;1&lt;/a&gt;</description></item>
               </channel></rss>""",
            url = "https://moved.example/blog/feed",
        )
        assertEquals("https://moved.example/", feed.siteUrl)
        val e = feed.entries.single()
        assertEquals("https://moved.example/2026/rel", e.url)
        assertTrue(e.content.contains("src=\"https://moved.example/2026/img/a.png\""), e.content)
        assertTrue(e.content.contains("srcset=\"https://moved.example/2026/img/a2.png 2x\""), e.content)
        assertTrue(e.content.contains("href=\"#fn:1\""), "in-page links stay for footnotes: ${e.content}")
    }

    @Test
    fun cdataTitlesEntitiesAndBrokenXml() {
        val feed = parseFeed(
            """<?xml version="1.0" encoding="ISO-8859-1"?>
            <rss version="2.0"><channel><title><![CDATA[Café & Co]]></title>
            <item><title><![CDATA[Tom & Jerry's <b>best</b>]]></title><guid>x</guid>
            <description>caf&eacute;&nbsp;open & unescaped</description></item>
            </channel></rss>""".latin1(),
            "https://c.example/feed",
        )
        assertEquals("Café & Co", feed.title)
        assertEquals("Tom & Jerry's best", feed.entries.single().title)
        assertTrue(feed.entries.single().content.contains("café"), feed.entries.single().content)
    }

    @Test
    fun sameGuidTwiceInOneFeedIsOnePost() {
        val feed = parse(
            """<rss version="2.0"><channel><title>D</title>
               <item><title>A</title><guid> dup </guid></item>
               <item><title>B</title><guid>dup</guid></item></channel></rss>""",
        )
        assertEquals(listOf("guid:dup"), feed.entries.map { it.key }, "trimmed GUIDs, first one kept")
    }

    @Test
    fun aWebPageOrJunkIsNotAFeed() {
        assertFailsWith<NotAFeedException> { parse("<!DOCTYPE html><html><head><title>Hi</title></head><body>x</body></html>") }
        assertFailsWith<NotAFeedException> { parse("") }
        assertFailsWith<NotAFeedException> { parse("""{"hello": "world"}""") }
        assertFailsWith<NotAFeedException> { parse("Not found") }
    }

    @Test
    fun postHtmlIsCleanedLikeMiniflux() {
        val dirty = """
            <p onclick="steal()" style="color:red" class="x">Hi<script>alert(1)</script></p>
            <a href="javascript:alert(1)">bad</a><a href="https://ok.example/">good</a>
            <img src="data:image/png;base64,AAAA" onerror="x()"><img src="https://img.example/a.png">
            <iframe src="https://www.youtube.com/embed/abc"></iframe><iframe src="https://evil.example/x"></iframe>
            <video src="https://v.example/v.mp4"></video>
            <details><summary>More</summary><p>Inside</p></details>
            <style>body{display:none}</style><form><input name="q"></form>
        """
        val html = parseFeed(
            """<rss version="2.0"><channel><title>C</title><item><guid>c</guid><description><![CDATA[$dirty]]></description></item></channel></rss>"""
                .encodeToByteArray(), "https://c.example/feed",
        ).entries.single().content
        for (bad in listOf("onclick", "style=", "class=", "<script", "alert", "javascript:", "data:", "onerror", "evil.example", "<form", "<input", "display:none")) {
            assertFalse(html.contains(bad), "$bad left in: $html")
        }
        assertTrue(html.contains("<a>bad</a><a href=\"https://ok.example/\">good</a>"), html)
        assertEquals(1, Regex("<img").findAll(html).count(), "the data: image goes, the real one stays")
        assertTrue(html.contains("src=\"https://www.youtube.com/embed/abc\""), "players kept for the embed cards")
        assertTrue(html.contains("<video") && html.contains("controls"), html)
        assertTrue(html.contains("<details><summary>More</summary>"), html)
    }

    @Test
    fun datesInTheFormsFeedsUse() {
        assertEquals(ms("2026-12-15T10:30:00Z"), parseDate("Mon, 15 Dec 2026 10:30:00 GMT"))
        assertEquals(ms("2026-12-15T10:30:00Z"), parseDate("15 Dec 2026 10:30 +0000"))
        assertEquals(ms("2026-12-15T05:00:00Z"), parseDate("Mon, 15 Dec 2026 10:30:00 +0530"))
        assertEquals(ms("2026-12-15T18:30:00Z"), parseDate("Monday, 15 December 2026 10:30:00 PST"))
        assertEquals(ms("2026-12-15T10:30:00Z"), parseDate("2026-12-15T10:30:00Z"))
        assertEquals(ms("2026-12-15T10:30:00Z"), parseDate("2026-12-15T11:30:00.000+01:00"))
        assertEquals(ms("2026-12-15T10:30:00Z"), parseDate("2026-12-15 10:30:00"))
        assertEquals(ms("2026-12-15T10:30:00Z"), parseDate("2026-12-15T12:30:00+0200"))
        assertEquals(ms("2026-12-15T00:00:00Z"), parseDate("2026-12-15"))
        assertNull(parseDate("yesterday"))
        assertNull(parseDate(""))
    }

    @Test
    fun tagsFromEachFormat() {
        val rss = parse(
            """<rss version="2.0" xmlns:dc="http://purl.org/dc/elements/1.1/"><channel><title>T</title>
              <category>Channel tag, not a post's</category>
              <item><title>A</title><link>https://blog.example/a</link>
                <category> Physics </category><category domain="x"><![CDATA[Long  read]]></category>
                <category>physics</category><category> </category><dc:subject>Essays</dc:subject></item>
            </channel></rss>"""
        )
        assertEquals(listOf("Physics", "Long read", "Essays"), rss.entries.single().tags)

        val atom = parse(
            """<feed xmlns="http://www.w3.org/2005/Atom"><title>T</title>
              <entry><id>1</id><title>A</title><category term="Maps"/><category term="" label="Travel"/></entry>
            </feed>"""
        )
        assertEquals(listOf("Maps", "Travel"), atom.entries.single().tags)

        val json = parse(
            """{"version":"https://jsonfeed.org/version/1.1","title":"T",
               "items":[{"id":"1","title":"A","content_text":"x","tags":["Code", 3, "code", "Notes"]}]}"""
        )
        assertEquals(listOf("Code", "Notes"), json.entries.single().tags)
        assertEquals(emptyList(), parse("""<rss version="2.0"><channel><item><title>A</title></item></channel></rss>""").entries.single().tags)
    }
}

/** The text as ISO-8859-1 bytes (every character here is below U+0100). */
private fun String.latin1(): ByteArray = ByteArray(length) { this[it].code.toByte() }
