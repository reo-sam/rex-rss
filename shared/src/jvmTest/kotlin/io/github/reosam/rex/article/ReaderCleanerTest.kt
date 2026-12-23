package io.github.reosam.rex.article

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The reader's allow-list over hostile feed HTML. Every sample is made up here; none comes from a real
 * blog or the private test data.
 */
class ReaderCleanerTest {
    private val page = "https://blog.example/2026/12/post"

    private fun shown(html: String): Document = Jsoup.parseBodyFragment(rewritePost(html, page).body, page)
    private fun shownHtml(html: String): String = rewritePost(html, page).body

    @Test
    fun scriptsStylesAndTemplatesGoWithEverythingInThem() {
        val html = shownHtml(
            """<p>Before.</p><script>steal(document.cookie)</script><style>body{display:none}</style>""" +
                """<noscript><img src="https://track.example/px.gif"></noscript><template><p>hidden</p></template>""" +
                """<SCRIPT type="module">import "https://evil.example/x.js"</SCRIPT><p>After.</p>""",
        )
        for (bad in listOf("<script", "<style", "steal", "display:none", "track.example", "hidden", "evil.example", "<noscript", "<template")) {
            assertFalse(html.contains(bad, ignoreCase = true), "left: $bad")
        }
        assertEquals("Before. After.", Jsoup.parse(html).text())
    }

    @Test
    fun eventHandlersStylesAndPingsAreTakenOffEveryElement() {
        val doc = shown(
            """<p onclick="x()" style="position:fixed;top:0">Hi <b onmouseover="x()">there</b></p>""" +
                """<img src="https://img.example/a.png" onerror="x()" onload="x()" style="width:1px">""" +
                """<a href="https://elsewhere.example/" ping="https://track.example/" target="_blank" onclick="x()">link</a>""" +
                """<details ontoggle="x()" open><summary onclick="x()">More</summary>Inside</details>""",
        )
        val attrs = doc.body().select("*").flatMap { e -> e.attributes().map { it.key } }.toSet()
        for (bad in listOf("onclick", "onmouseover", "onerror", "onload", "ontoggle", "style", "ping", "target")) {
            assertFalse(bad in attrs, "left: $bad")
        }
        assertEquals("https://elsewhere.example/", doc.selectFirst("a[href^=https://elsewhere]")!!.attr("href"))
        assertNotNull(doc.selectFirst("details[open] > summary"))
    }

    @Test
    fun linksOnlyGoToTheWebMailOrThePost() {
        val bad = listOf(
            "javascript:alert(1)", " JaVaScRiPt:alert(1)", "java\tscript:alert(1)", "vbscript:msgbox(1)",
            "data:text/html,<script>x()</script>", "file:///sdcard/secret", "content://com.android.contacts/",
            "intent://scan/#Intent;scheme=zxing;end", "market://details?id=x", "rex-action:dislike",
            "rex-note:fn%3A1", "rex-image:https%3A%2F%2Fa.example%2Fa.png", "rex-jump:top", "sms:+15550100",
        )
        val doc = shown(bad.joinToString("") { """<p><a href="${it.replace("\"", "&quot;")}">tap</a></p>""" } +
            """<p><a href="https://ok.example/">web</a> <a href="mailto:me@ok.example">mail</a> <a href="#top">up</a></p><h2 id="top">Top</h2>""")
        val hrefs = doc.select("a[href]").map { it.attr("href") }
        assertEquals(listOf("https://ok.example/", "mailto:me@ok.example", "#top"), hrefs)
        assertEquals(bad.size, doc.select("p").count { it.text() == "tap" }, "the words stay, as plain text")
    }

    @Test
    fun formsAndTheirControlsAreRemoved() {
        val html = shownHtml(
            """<p>Sign up:</p><form action="https://collect.example/" method="post"><label>Email <input name="e"></label>""" +
                """<select><option>A</option></select><textarea>x</textarea><button formaction="https://collect.example/2">Go</button></form>""" +
                """<input type="image" src="https://track.example/i.png"><button>Loose</button><p>End.</p>""",
        )
        for (bad in listOf("<form", "<input", "<select", "<option", "<textarea", "<button", "collect.example", "track.example", "Loose")) {
            assertFalse(html.contains(bad, ignoreCase = true), "left: $bad")
        }
    }

    @Test
    fun framesBecomeCardsAndNothingLoadsInThePage() {
        val doc = shown(
            """<iframe src="https://www.youtube.com/embed/abcdefghijk?start=30" allow="autoplay"></iframe>""" +
                """<iframe src="https://charts.example/embed/42" srcdoc="<script>x()</script>"></iframe>""" +
                """<iframe srcdoc="<p>inline page</p>"></iframe><iframe src="javascript:x()"></iframe>""" +
                """<frameset><frame src="https://frame.example/"></frameset>""",
        )
        assertTrue(doc.select("iframe, frame, frameset").isEmpty())
        val cards = doc.select("a.rex-embed")
        assertEquals(listOf("https://www.youtube.com/watch?v=abcdefghijk&t=30s", "https://charts.example/embed/42"), cards.map { it.attr("href") })
        assertEquals("Embedded content from charts.example", cards[1].text())
        assertFalse(doc.html().contains("frame.example"))
        assertFalse(doc.html().contains("srcdoc"))
    }

    @Test
    fun embedsAndObjectsWithAPlayerBecomeTheSameCards() {
        val doc = shown(
            """<p>Old-style players:</p>""" +
                """<embed src="https://www.youtube.com/v/abcdefghijk" type="application/x-shockwave-flash">""" +
                """<object data="https://player.vimeo.com/video/123456"><param name="allowfullscreen" value="true"></object>""" +
                """<object width="400"><param name="movie" value="//www.youtube.com/v/zyxwvutsrqp"><embed src="https://www.youtube.com/v/zyxwvutsrqp"></object>""" +
                """<embed src="javascript:x()"><object data="data:text/html,hi">fallback text</object><embed>""",
        )
        assertTrue(doc.select("embed, object, param, iframe").isEmpty())
        assertEquals(
            listOf("https://www.youtube.com/watch?v=abcdefghijk", "https://vimeo.com/123456", "https://www.youtube.com/watch?v=zyxwvutsrqp"),
            doc.select("a.rex-embed").map { it.attr("href") },
            "one card for each player; the embed inside an object is the same player",
        )
        assertFalse(doc.text().contains("fallback"))
    }

    @Test
    fun pagesWithinThePageAndThingsThatChangeThePageAreRemoved() {
        val html = shownHtml(
            """<meta http-equiv="refresh" content="0;url=https://evil.example/"><base href="https://evil.example/">""" +
                """<link rel="stylesheet" href="https://evil.example/a.css"><p><a href="next">Next</a></p>""" +
                """<svg onload="x()"><script>x()</script><a href="https://evil.example/"><text>svg link</text></a></svg>""" +
                """<canvas>c</canvas><dialog open>d</dialog><applet code="x.class">a</applet>""",
        )
        assertFalse(html.contains("evil.example"))
        for (bad in listOf("<meta", "<base", "<link", "<svg", "<canvas", "<dialog", "<applet")) {
            assertFalse(html.contains(bad, ignoreCase = true), "left: $bad")
        }
        assertEquals("https://blog.example/2026/12/next", Jsoup.parseBodyFragment(html, page).selectFirst("a")!!.absUrl("href"))
    }

    @Test
    fun mathMLIsKeptWithNothingButItsNamespaceAndDisplay() {
        val doc = shown(
            """<p>Half is <math xmlns="http://www.w3.org/1998/Math/MathML" display="block" onclick="x()" style="color:red" """ +
                """href="javascript:x()"><mfrac><mn>1</mn><mn>2</mn></mfrac></math>.</p>""",
        )
        val math = assertNotNull(doc.selectFirst("p > span.rex-scroll > math"), "a displayed formula scrolls in its own box, still in its paragraph")
        assertEquals(setOf("xmlns", "display"), math.attributes().map { it.key }.toSet())
        assertEquals("block", math.attr("display"))
        val frac = assertNotNull(math.selectFirst("mfrac"))
        assertEquals(listOf("1", "2"), frac.select("mn").map { it.text() })
    }

    @Test
    fun mathMLCarriesNoScriptsLinksOrOtherNamespaces() {
        val html = shownHtml(
            """<p><math xmlns="https://evil.example/ns" display="x"><semantics><mrow><mi mathvariant="bold" """ +
                """href="javascript:x()">x</mi><mo>+</mo><mtext><script>x()</script>y</mtext></mrow>""" +
                """<annotation encoding="application/x-tex">x+y</annotation>""" +
                """<annotation-xml encoding="text/html"><a href="javascript:x()">tap</a><style>*{}</style></annotation-xml>""" +
                """</semantics><maction actiontype="toggle"><mi>z</mi></maction></math></p>""",
        )
        for (bad in listOf("evil.example", "javascript", "<script", "<style", "mathvariant", "href", "annotation-xml", "maction", "display=")) {
            assertFalse(html.contains(bad, ignoreCase = true), "left: $bad")
        }
        val math = assertNotNull(Jsoup.parseBodyFragment(html, page).selectFirst("math"))
        assertTrue(math.attributes().isEmpty)
        assertNotNull(math.selectFirst("semantics > mrow > mi"))
        assertNull(math.selectFirst("annotation"), "a formula's TeX source is dropped")
    }

    @Test
    fun imagesKeepOnlyWebAndInlinePictureAddresses() {
        val doc = shown(
            """<p><img src="data:image/png;base64,AAAA" alt="inline"></p>""" +
                """<p><img src="data:text/html;base64,PHNjcmlwdD4=" alt="not a picture"></p>""" +
                """<p><img src="javascript:x()" srcset="javascript:x() 1x, https://img.example/b.png 2x" alt="mixed"></p>""" +
                """<p><img src="https://img.example/c.png" srcset="file:///x.png 100w"></p>""",
        )
        val imgs = doc.select("img")
        assertEquals(listOf("inline", "not a picture", "mixed", ""), imgs.map { it.attr("alt") })
        assertEquals("data:image/png;base64,AAAA", imgs[0].attr("src"))
        assertFalse(imgs[1].hasAttr("src"), "only its alt text is left")
        assertFalse(imgs[2].hasAttr("src"))
        assertEquals("https://img.example/b.png 2x", imgs[2].attr("srcset"))
        assertFalse(imgs[3].hasAttr("srcset"))
    }

    @Test
    fun imagesStayLazyAndSendNoReferrerAsMinifluxMarksThem() {
        val doc = shown(
            """<p><img src="https://img.example/a.png" loading="lazy" decoding="async" referrerpolicy="no-referrer"></p>""" +
                """<p><img src="https://img.example/b.png" loading="sometimes" referrerpolicy="unsafe-url"></p>""" +
                """<p><a href="https://elsewhere.example/" referrerpolicy="no-referrer">link</a></p>""",
        )
        val (a, b) = doc.select("img")
        assertEquals("lazy", a.attr("loading"))
        assertEquals("no-referrer", a.attr("referrerpolicy"))
        assertEquals("async", a.attr("decoding"))
        assertFalse(b.hasAttr("loading"))
        assertFalse(b.hasAttr("referrerpolicy"), "a policy that would send the post's full address goes")
        assertEquals("no-referrer", doc.selectFirst("a[href^=https://elsewhere]")!!.attr("referrerpolicy"))
    }

    @Test
    fun aFeedCannotDressItsOwnMarkupAsRexs() {
        val doc = shown(
            """<p><a class="rex-dislike rex-on" href="https://evil.example/">Not for me</a></p>""" +
                """<div class="rex-suggest note">Hide everything?</div>""",
        )
        assertTrue(doc.select("[class*=rex-]").isEmpty())
        assertEquals("note", doc.selectFirst("div")!!.className())
    }

    @Test
    fun audioAndVideoLoadNothingUntilPlayedAndNeverStartThemselves() {
        val doc = shown(
            """<video src="https://media.example/a.mp4" poster="https://media.example/a.jpg" autoplay loop muted preload="auto">""" +
                """<track src="https://media.example/a.vtt"><source src="javascript:x()"><source src="https://media.example/a.webm" type="video/webm"></video>""" +
                """<audio src="https://media.example/a.mp3" autoplay></audio>""",
        )
        for (m in doc.select("video, audio")) {
            assertEquals("none", m.attr("preload"))
            assertTrue(m.hasAttr("controls"))
            for (bad in listOf("autoplay", "loop", "muted")) assertFalse(m.hasAttr(bad), "left: $bad")
        }
        assertNull(doc.selectFirst("track"))
        assertEquals(listOf("https://media.example/a.webm"), doc.select("source").map { it.attr("src") })
    }

    /** What M3 made work still works after the allow-list: notes, in-page links, tables, pictures, details, code. */
    @Test
    fun everyThingTheReaderShowsComesThrough() {
        val html = """
            <h2 id="intro">Intro</h2>
            <p>Cats sleep a lot.<sup id="fnref:1"><a href="#fn:1" class="footnote" rel="footnote">1</a></sup> See <a href="#tbl">the table</a>.</p>
            <figure><picture><source type="image/avif" srcset="https://img.example/a.avif 800w"><source type="image/webp" srcset="https://img.example/a.webp 800w">
            <img src="https://img.example/a.png" alt="A cat" width="800" height="600"></picture><figcaption>A cat.</figcaption></figure>
            <p><img src="https://img.example/diagram.svg" alt="Diagram"></p>
            <div class="rex-ignored"><table id="tbl"><thead><tr><th scope="col">Animal</th><th>Hours</th></tr></thead>
            <tbody><tr><td rowspan="2">Cat</td><td>16</td></tr><tr><td>14</td></tr></tbody></table></div>
            <details><summary>Spoiler</summary><p>It's the cat.</p></details>
            <blockquote cite="https://quote.example/"><p>Quoted.</p></blockquote>
            <pre><code class="language-kotlin">val x = 1 &lt; 2</code></pre>
            <ol start="3"><li>three</li></ol><p>H<sub>2</sub>O and E=mc<sup>2</sup>, <abbr title="also known as">aka</abbr>, <mark>marked</mark>.</p>
            <div class="footnotes"><ol><li id="fn:1"><p>About sixteen hours.&nbsp;<a href="#fnref:1" class="reversefootnote">&#8617;</a></p></li></ol></div>
        """.trimIndent()
        val out = rewritePost(html, page)
        val doc = Jsoup.parseBodyFragment(out.body, page)
        assertEquals("About sixteen hours.", Jsoup.parse(out.notes["fn:1"]!!.html).text().trim())
        assertNotNull(doc.selectFirst("a[href=rex-note:fn%3A1]"))
        assertNotNull(doc.selectFirst("a[href=#tbl]"))
        assertNotNull(doc.selectFirst("div.rex-scroll > table#tbl"))
        assertEquals("2", doc.selectFirst("td")!!.attr("rowspan"))
        assertEquals(2, doc.select("a.rex-image").size, "the picture and the SVG image open the viewer")
        assertEquals(listOf("image/avif", "image/webp"), doc.select("picture source").map { it.attr("type") })
        assertNotNull(doc.selectFirst("details > summary"))
        assertNotNull(doc.selectFirst("figure figcaption"))
        assertEquals("language-kotlin", doc.selectFirst("pre code")!!.className())
        assertEquals("val x = 1 < 2", doc.selectFirst("pre code")!!.wholeText())
        assertEquals("3", doc.selectFirst("ol[start]")!!.attr("start"))
        assertEquals("https://quote.example/", doc.selectFirst("blockquote")!!.attr("cite"))
        assertNotNull(doc.selectFirst("abbr[title]"))
        assertNotNull(doc.selectFirst("mark"))
    }

    @Test
    fun theFullArticleFromThePageKeepsItsPlayerAsACard() {
        val para = "<p>" + "This is a long paragraph about cats and the hours they sleep, with commas, and more words. ".repeat(8) + "</p>"
        val pageHtml = """<html><head><title>Cats</title></head><body><nav><a href="/">Home</a></nav>
            <article><h1>Cats</h1>$para<iframe src="https://www.youtube.com/embed/abcdefghijk" width="560" height="315"></iframe>$para$para</article>
            <form action="/subscribe"><input name="email"></form></body></html>"""
        val article = assertNotNull(extractArticle(pageHtml, page))
        val doc = shown(article.content)
        assertEquals(listOf("https://www.youtube.com/watch?v=abcdefghijk"), doc.select("a.rex-embed").map { it.attr("href") })
        assertTrue(doc.select("iframe, form, input").isEmpty())
    }
}
