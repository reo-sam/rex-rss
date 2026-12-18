package io.github.reosam.rex.local

import io.github.reosam.rex.article.srcsetCandidates
import org.jsoup.Jsoup
import kotlin.test.Test
import kotlin.test.assertEquals

class PostCleanerTest {
    private val cdn = "https://substackcdn.com/image/fetch/\$s_!H2vr!"
    private fun at(w: Int) = "$cdn,w_$w,c_limit,f_webp,q_auto:good,fl_progressive:steep/https%3A%2F%2Fsubstack-post-media.s3.amazonaws.com%2Fpublic%2Fimages%2Fa.png"

    @Test
    fun imageAddressesWithCommasSurviveTheSrcsetIntact() {
        // Substack's addresses hold commas; splitting srcset at every comma broke every image in its posts
        val html = """<picture><source type="image/webp" srcset="${at(424)} 424w, ${at(848)} 848w" sizes="100vw">""" +
            """<img src="${at(1456)}" srcset="${at(424)} 424w, ${at(1456)} 1456w" sizes="100vw" alt=""></picture>"""
        val doc = Jsoup.parseBodyFragment(cleanPostHtml(html, "https://nntaleb.substack.com/p/x"))
        assertEquals(at(1456), doc.selectFirst("img")!!.attr("src"))
        assertEquals(listOf(at(424), at(1456)), srcsetCandidates(doc.selectFirst("img")!!.attr("srcset")).map { it.url })
        assertEquals(listOf(424, 1456), srcsetCandidates(doc.selectFirst("img")!!.attr("srcset")).map { it.width })
        assertEquals(listOf(at(424), at(848)), srcsetCandidates(doc.selectFirst("source")!!.attr("srcset")).map { it.url })
    }

    @Test
    fun relativeSrcsetAddressesStillBecomeAbsoluteWithTheirDensities() {
        val doc = Jsoup.parseBodyFragment(cleanPostHtml("""<img src="a.png" srcset="a.png 1x, a2.png 2x, a3.png 1.5x">""",
            "https://blog.example/2026/post"))
        assertEquals("https://blog.example/2026/a.png 1x, https://blog.example/2026/a2.png 2x, https://blog.example/2026/a3.png 1.5x",
            doc.selectFirst("img")!!.attr("srcset"))
    }

    @Test
    fun mathMLIsKeptAsMinifluxKeepsIt() {
        val html = """<p>Half: <math xmlns="http://www.w3.org/1998/Math/MathML" display="block" onclick="x()" href="https://evil.example"><mfrac><mn>1</mn><mn>2</mn></mfrac></math></p>"""
        val doc = Jsoup.parseBodyFragment(cleanPostHtml(html, "https://blog.example/p/x"))
        val math = doc.selectFirst("math")!!
        assertEquals("block", math.attr("display"))
        assertEquals("http://www.w3.org/1998/Math/MathML", math.attr("xmlns"))
        assertEquals(setOf("xmlns", "display"), math.attributes().map { it.key }.toSet(), "no other attributes")
        assertEquals(2, doc.select("math mfrac mn").size)
    }
}
