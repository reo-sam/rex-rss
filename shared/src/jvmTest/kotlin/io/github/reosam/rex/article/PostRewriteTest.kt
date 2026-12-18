package io.github.reosam.rex.article

import org.jsoup.Jsoup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The reader's HTML rewriting, on short samples written for these tests that follow each site's markup.
 * Nothing here comes from the owner's posts: the checks over those run in CI's test-server job.
 */
class PostRewriteTest {
    private val base = "https://blog.example/2026/a-post"

    private fun hrefs(html: String): List<String> = Jsoup.parseBodyFragment(html).select("a[href]").map { it.attr("href") }

    @Test
    fun jekyllFootnotesAsTheSiteSendsThem() {
        val html = """
            <p>Cats sleep a lot.<sup id="fnref:1" role="doc-noteref"><a href="#fn:1" class="footnote" rel="footnote">1</a></sup>
            Dogs less so.<sup id="fnref:2"><a href="#fn:2" class="footnote" rel="footnote">2</a></sup></p>
            <div class="footnotes" role="doc-endnotes"><ol>
            <li id="fn:1"><p>About sixteen hours. <a href="https://cats.example/">Source</a>.&nbsp;<a href="#fnref:1" class="reversefootnote" role="doc-backlink">&#8617;</a></p></li>
            <li id="fn:2"><p>Twelve, give or take.&nbsp;<a href="#fnref:2" class="reversefootnote">&#8617;</a></p></li>
            </ol></div>
        """.trimIndent()
        val r = rewritePost(html, base)
        assertEquals(setOf("fn:1", "fn:2"), r.notes.keys)
        assertEquals("1", r.notes.getValue("fn:1").label)
        val note = r.notes.getValue("fn:1").html
        assertTrue(note.contains("About sixteen hours."))
        assertTrue(note.contains("""href="https://cats.example/""""), "other links in the note still work")
        assertFalse(note.contains("fnref"), "back-link taken out of the sheet's copy")
        assertFalse(note.contains("↩"))
        val links = hrefs(r.body)
        assertTrue("rex-note:fn%3A1" in links && "rex-note:fn%3A2" in links)
        // The notes stay at the foot of the post; their back-links scroll up to the reference in place,
        // as a bare fragment the WebView handles without loading anything
        assertTrue(r.body.contains("""<li id="fn:1">"""))
        assertTrue("#fnref%3A1" in links)
        assertFalse(links.any { it.startsWith("rex-jump:") })
    }

    @Test
    fun jekyllFootnotesAfterMinifluxDroppedTheClassesAndDivs() {
        val html = """<p>Text<sup id="fnref:a"><a href="#fn:a">1</a></sup></p><ol><li id="fn:a"><p>The note. <a href="#fnref:a">↩</a></p></li></ol>"""
        val r = rewritePost(html, base)
        assertEquals("<p>The note. </p>", r.notes.getValue("fn:a").html)
        assertTrue("rex-note:fn%3Aa" in hrefs(r.body))
    }

    @Test
    fun substackFootnotesAsTheSiteSendsThem() {
        val html = """
            <p>A claim.<a class="footnote-anchor" data-component-name="FootnoteAnchorToDOM" id="footnote-anchor-1" href="#footnote-1" target="_self">1</a></p>
            <div class="footnote" data-component-name="FootnoteToDOM"><a id="footnote-1" href="#footnote-anchor-1" class="footnote-number" contenteditable="false" target="_self">1</a>
            <div class="footnote-content"><p>The evidence, in two paragraphs.</p><p>Second one.</p></div></div>
        """.trimIndent()
        val r = rewritePost(html, base)
        val note = r.notes.getValue("footnote-1")
        assertEquals("1", note.label)
        assertEquals("<p>The evidence, in two paragraphs.</p><p>Second one.</p>", note.html)
        val anchor = Jsoup.parseBodyFragment(r.body).getElementById("footnote-anchor-1")!!
        assertEquals("rex-note:footnote-1", anchor.attr("href"))
        assertFalse(anchor.hasAttr("target"))
    }

    @Test
    fun substackFootnotesAfterMinifluxDroppedTheDivs() {
        val html = """<p>One.<a href="#footnote-1" id="footnote-anchor-1">1</a> Two.<a href="#footnote-2" id="footnote-anchor-2">2</a></p>""" +
            """<a id="footnote-1" href="#footnote-anchor-1">1</a><p>First note.</p>""" +
            """<a id="footnote-2" href="#footnote-anchor-2">2</a><p>Second note,</p><p>in two parts.</p>"""
        val r = rewritePost(html, base)
        assertEquals("<p>First note.</p>", r.notes.getValue("footnote-1").html)
        assertEquals("<p>Second note,</p><p>in two parts.</p>", r.notes.getValue("footnote-2").html)
        assertEquals("2", r.notes.getValue("footnote-2").label)
        // The numbers at the foot jump back up
        assertTrue("#footnote-anchor-1" in hrefs(r.body))
    }

    @Test
    fun theGenericShapeASuperscriptLinkIntoAFootnotesBlock() {
        val html = """<p>Said so<sup><a href="#note-7">[7]</a></sup>.</p>""" +
            """<section class="endnotes footnotes"><ol><li id="note-7">Plainly. <a href="#ref-7" class="footnote-back">back</a></li></ol></section>"""
        val r = rewritePost(html, base)
        assertEquals("7", r.notes.getValue("note-7").label, "brackets trimmed")
        assertEquals("Plainly.", r.notes.getValue("note-7").html)
        // Pandoc puts the sup inside the link
        val pandoc = """<p>X<a href="#fn1" class="footnote-ref" id="fnref1"><sup>1</sup></a></p><ol><li id="fn1"><p>Y<a href="#fnref1" class="footnote-back">↩︎</a></p></li></ol>"""
        assertEquals("<p>Y</p>", rewritePost(pandoc, base).notes.getValue("fn1").html)
    }

    @Test
    fun aReferenceWhoseNoteIsMissingStaysAnOrdinaryLink() {
        val r = rewritePost("""<p>Text<sup><a href="#fn:9">9</a></sup></p>""", base)
        assertTrue(r.notes.isEmpty())
        assertEquals(listOf("#fn:9"), hrefs(r.body))
        // A note with nothing in it but its back-link is no note either
        val empty = rewritePost("""<p>T<sup id="fnref:1"><a href="#fn:1">1</a></sup></p><ol><li id="fn:1"><a href="#fnref:1">↩</a></li></ol>""", base)
        assertTrue(empty.notes.isEmpty())
    }

    @Test
    fun otherLinksWithinThePostJumpAndLinksElsewhereAreLeftAlone() {
        val html = """<ul><li><a href="#part-2">Part 2</a></li><li><a href="$base#part-3">Part 3</a></li></ul>""" +
            """<h2 id="part-2">Two</h2><h2 id="part-3">Three</h2>""" +
            """<a href="https://other.example/#part-2">elsewhere</a> <a href="/about">about</a> <a href="#nowhere">gone</a>"""
        val links = hrefs(rewritePost(html, base).body)
        // Same-page links, written either way, become bare fragments: the WebView scrolls, nothing loads
        assertEquals(listOf("#part-2", "#part-3", "https://other.example/#part-2", "/about", "#nowhere"), links)
    }

    @Test
    fun aNoteThatCitesAnotherNoteOpensItInTheSheet() {
        val html = """<p>A<sup><a href="#fn:1">1</a></sup> B<sup><a href="#fn:2">2</a></sup></p>""" +
            """<ol><li id="fn:1">See also <a href="#fn:2">note 2</a>.</li><li id="fn:2">The second.</li></ol>"""
        assertTrue(rewritePost(html, base).notes.getValue("fn:1").html.contains("""href="rex-note:fn%3A2""""))
    }

    @Test
    fun neverThrowsAndKeepsThePostWhenThereIsNothingToDo() {
        assertEquals("", rewritePost("", base).body)
        assertEquals("<p>Plain.</p>", rewritePost("<p>Plain.</p>", "").body)
        assertEquals("<p>x</p>", rewritePost("<p>x</p>", "not a url at all ::").body)
    }

    @Test
    fun youTubeEmbedsInEachForm() {
        val id = "dQw4w9WgXcQ"
        for (src in listOf("https://www.youtube.com/embed/$id", "https://www.youtube-nocookie.com/embed/$id?rel=0",
            "//www.youtube.com/embed/$id", "https://youtu.be/$id", "https://m.youtube.com/watch?v=$id&feature=x")) {
            val card = embedCard(src)!!
            assertEquals("https://www.youtube.com/watch?v=$id", card.link, src)
            assertEquals("https://i.ytimg.com/vi/$id/hqdefault.jpg", card.thumbnail, src)
            assertEquals("Video on YouTube", card.label)
        }
        // Start times are kept
        assertEquals("https://www.youtube.com/watch?v=$id&t=90s", embedCard("https://www.youtube-nocookie.com/embed/$id?start=90")!!.link)
        assertEquals("https://www.youtube.com/watch?v=$id&t=65s", embedCard("https://youtu.be/$id?t=1m5s")!!.link)
        assertEquals(3725, startSeconds("1h2m5s"))
        assertEquals(null, startSeconds("soon"))
        // A playlist has no single thumbnail
        val list = embedCard("https://www.youtube.com/embed/videoseries?list=PLabc12345")!!
        assertEquals("https://www.youtube.com/playlist?list=PLabc12345", list.link)
        assertEquals(null, list.thumbnail)
    }

    @Test
    fun vimeoSoundCloudAndOtherEmbeds() {
        assertEquals("https://vimeo.com/76979871", embedCard("https://player.vimeo.com/video/76979871?dnt=1")!!.link)
        assertEquals("Video on Vimeo", embedCard("https://player.vimeo.com/video/1")!!.label)
        assertEquals("https://vimeo.com/5/abc123", embedCard("https://player.vimeo.com/video/5?h=abc123")!!.link)
        val sc = embedCard("https://w.soundcloud.com/player/?url=https%3A//soundcloud.com/artist/a-track&color=%23ff5500")!!
        assertEquals("https://soundcloud.com/artist/a-track", sc.link)
        assertEquals("Audio on SoundCloud", sc.label)
        // An API address doesn't open in a browser: the player's own page does
        val api = "https://w.soundcloud.com/player/?url=https%3A//api.soundcloud.com/tracks/123456&auto_play=false"
        assertEquals(api, embedCard(api)!!.link)
        val other = embedCard("http://www.example.org/widget?id=3")!!
        assertEquals("https://www.example.org/widget?id=3", other.link)
        assertEquals("Embedded content from example.org", other.label)
        for (bad in listOf("", "about:blank", "javascript:alert(1)", "data:text/html,hi", "not a url")) {
            assertEquals(null, embedCard(bad), bad)
        }
    }

    @Test
    fun iframesBecomeCardsAndMediaNeverAutoplays() {
        val html = """<p>Watch:</p><iframe src="https://www.youtube-nocookie.com/embed/abcdefghijk" width="560" height="315" allowfullscreen></iframe>""" +
            """<iframe src=""></iframe><audio src="https://cdn.example/a.mp3" autoplay></audio><video src="https://cdn.example/v.mp4" autoplay controls></video>"""
        val doc = Jsoup.parseBodyFragment(rewritePost(html, base).body)
        assertTrue(doc.select("iframe").isEmpty())
        val card = doc.selectFirst("a.rex-embed")!!
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk", card.attr("href"))
        assertEquals("https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg", card.selectFirst("img")!!.attr("src"))
        assertEquals("Video on YouTube", card.text())
        assertEquals(1, doc.select("a.rex-embed").size, "an iframe with no address is dropped")
        for (m in doc.select("audio, video")) {
            assertFalse(m.hasAttr("autoplay"))
            assertTrue(m.hasAttr("controls"))
        }
    }

    private fun viewerOf(a: org.jsoup.nodes.Element?): String? =
        a?.attr("href")?.takeIf { it.startsWith(IMAGE_SCHEME) }?.let { decodeRexPart(it.removePrefix(IMAGE_SCHEME)) }

    @Test
    fun imagesOnTheirOwnAreWrappedForTheViewer() {
        val html = """<p><img src="/img/a.png" alt="A"></p><p><img src="data:image/png;base64,AAAA"></p><p><img alt="no source"></p>"""
        val doc = Jsoup.parseBodyFragment(rewritePost(html, base).body)
        val imgs = doc.select("img")
        assertEquals("https://blog.example/img/a.png", viewerOf(imgs[0].parent()))
        assertEquals("/img/a.png", imgs[0].attr("src"), "the image itself is left as it came")
        assertEquals("p", imgs[1].parent()!!.tagName(), "an inline data: picture has nothing to open")
        assertEquals("p", imgs[2].parent()!!.tagName())
    }

    @Test
    fun theViewerGetsTheLargestCandidate() {
        val html = """<img src="https://cdn.example/s.jpg" srcset="https://cdn.example/m.jpg 800w, https://cdn.example/l.jpg 1600w, https://cdn.example/xs.jpg 320w">""" +
            """<img src="https://cdn.example/d1.jpg" srcset="https://cdn.example/d2.jpg 2x, https://cdn.example/d3.jpg 3x">""" +
            """<picture><source srcset="https://cdn.example/p.avif 2000w" type="image/avif"><img src="https://cdn.example/p.jpg" srcset="https://cdn.example/p-1000.jpg 1000w"></picture>"""
        val doc = Jsoup.parseBodyFragment(rewritePost(html, base).body)
        val imgs = doc.select("img")
        assertEquals("https://cdn.example/l.jpg", viewerOf(imgs[0].parent()))
        assertEquals("https://cdn.example/d3.jpg", viewerOf(imgs[1].parent()))
        val picture = doc.selectFirst("picture")!!
        assertEquals("https://cdn.example/p.avif", viewerOf(picture.parent()), "the link goes around the whole picture")
        assertEquals("picture", imgs[2].parent()!!.tagName())
    }

    @Test
    fun imagesInLinksOpenTheViewerOnlyWhenTheLinkIsToAnImage() {
        val html = """<a href="https://cdn.example/big.jpg"><img src="https://cdn.example/small.jpg"></a>""" +
            """<a href="https://cdn.example/photo"><img src="https://cdn.example/photo"></a>""" +
            """<a href="https://cdn.example/full.webp?w=2000"><img src="https://cdn.example/thumb.webp"></a>""" +
            """<a href="https://elsewhere.example/a-page" target="_blank"><img src="https://cdn.example/x.png"></a>"""
        val doc = Jsoup.parseBodyFragment(rewritePost(html, base).body)
        val links = doc.select("body > a")
        assertEquals(4, links.size, "no link is wrapped twice")
        assertEquals("https://cdn.example/big.jpg", viewerOf(links[0]))
        assertEquals("https://cdn.example/photo", viewerOf(links[1]), "a link to the image's own address")
        assertEquals("https://cdn.example/full.webp?w=2000", viewerOf(links[2]))
        assertEquals("https://elsewhere.example/a-page", links[3].attr("href"), "a link to a page opens as links do")
    }

    @Test
    fun srcsetIsParsedAsTheStandardSays() {
        assertEquals(
            listOf(SrcsetCandidate("a.jpg", width = 100), SrcsetCandidate("b,c.jpg", width = 200), SrcsetCandidate("d.jpg")),
            srcsetCandidates(" a.jpg 100w,\n b,c.jpg 200w , d.jpg"),
        )
        assertEquals(listOf(SrcsetCandidate("x.jpg"), SrcsetCandidate("y.jpg", density = 1.5)), srcsetCandidates("x.jpg,, y.jpg 1.5x"))
        assertEquals(emptyList(), srcsetCandidates("bad.jpg 100w 2x, worse.jpg -3w"), "invalid candidates are dropped")
        assertEquals(emptyList(), srcsetCandidates(""))
    }

    @Test
    fun rexAddressesRoundTrip() {
        for (s in listOf("fn:1", "footnote-1", "a b/c?d#e", "naïve-ü", "emoji-😀")) {
            assertEquals(s, decodeRexPart(encodeRexPart(s)))
        }
        assertEquals("fn%3A1", encodeRexPart("fn:1"))
        assertEquals("100%", decodeRexPart("100%"))
    }

    @Test
    fun aLinkInANoteToAPlaceInThePostIsLeftForRexToHandle() {
        val html = """<h2 id="method">Method</h2><p>A<sup><a href="#fn:1">1</a></sup></p>""" +
            """<ol><li id="fn:1">As in <a href="#method">the method</a>.</li></ol>"""
        val r = rewritePost(html, base)
        // The sheet is a page of its own, so the note's copy can't scroll the post by itself
        assertTrue("rex-jump:method" in hrefs(r.notes.getValue("fn:1").html))
        // At the foot of the post, the same link scrolls in place
        assertTrue("#method" in hrefs(r.body))
    }

    @Test
    fun aDisplayedFormulaScrollsInItsOwnBoxAndAnInlineOneStaysInItsLine() {
        val html = """<p>Inline <math><mi>x</mi></math> here.</p><math display="block"><mrow><mi>a</mi><mo>+</mo><mi>b</mi></mrow></math>"""
        val doc = org.jsoup.Jsoup.parseBodyFragment(rewritePost(html, base).body)
        assertTrue(doc.selectFirst("span.rex-scroll > math[display=block]") != null)
        assertTrue(doc.selectFirst("p > math:not([display])") != null)
    }
}
