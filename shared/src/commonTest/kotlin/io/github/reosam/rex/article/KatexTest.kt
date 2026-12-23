package io.github.reosam.rex.article

import com.fleeksoft.ksoup.Ksoup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** KaTeX formulas: the MathML stays and KaTeX's drawn copy goes, with or without KaTeX's classes. */
class KatexTest {
    private val base = "https://blog.example/post"

    // The shape KaTeX writes for "F = 25 E", shortened (made up for the test)
    private val inline = """<p>So <span class="katex"><span class="katex-mathml"><math xmlns="http://www.w3.org/1998/Math/MathML"><semantics><mrow><mi>F</mi><mo>=</mo><mn>25</mn><mi>E</mi></mrow><annotation encoding="application/x-tex">F = 25 E</annotation></semantics></math></span><span class="katex-html" aria-hidden="true"><span class="base"><span class="strut"></span><span class="mord mathnormal">F</span><span class="mrel">=</span><span class="mord">25</span><span class="mord mathnormal">E</span></span></span></span> holds.</p>"""

    private val display = """<p><span class="katex-display"><span class="katex"><span class="katex-mathml"><math xmlns="http://www.w3.org/1998/Math/MathML" display="block"><semantics><mrow><mfrac><mrow><mi>Δ</mi><mi>S</mi></mrow><mrow><mi>Δ</mi><mi>F</mi></mrow></mfrac></mrow><annotation encoding="application/x-tex">\frac{\Delta S}{\Delta F}</annotation></semantics></math></span><span class="katex-html" aria-hidden="true"><span class="base"><span class="mord"><span class="vlist"><span>ΔF</span><span class="frac-line"></span><span>ΔS</span></span></span></span></span></span></span></p>"""

    private fun stripped(html: String): String {
        val doc = Ksoup.parseBodyFragment(html)
        for (el in doc.select("[class]")) el.removeAttr("class")
        doc.outputSettings().prettyPrint(false)
        return doc.body().html()
    }

    /** As Miniflux keeps a post: no spans (their text stays), no classes, no aria-hidden. */
    private fun minifluxed(html: String): String {
        val doc = Ksoup.parseBodyFragment(html)
        for (el in doc.select("span").reversed()) el.unwrap()
        for (el in doc.select("[class], [aria-hidden]")) { el.removeAttr("class"); el.removeAttr("aria-hidden") }
        doc.outputSettings().prettyPrint(false)
        return doc.body().html()
    }

    private fun shown(html: String) = Ksoup.parseBodyFragment(cleanReaderHtml(html, base)).body()

    @Test fun inlineFormulaShowsOnce() {
        val body = shown(inline)
        assertEquals(1, body.select("math").size)
        val outside = body.ownTextAround().replace(" ", "")
        assertTrue(outside.startsWith("So") && outside.endsWith("holds."), outside)
        assertFalse(outside.contains("F") || outside.contains("25"), outside)
    }

    @Test fun displayFormulaShowsOnce() {
        val body = shown(display)
        assertEquals(1, body.select("math[display=block]").size)
        assertFalse(body.text().replace(" ", "").contains("ΔFΔS"))
    }

    @Test fun withoutClassesTheCopyIsStillFound() {
        val noHidden = stripped(inline).replace(" aria-hidden=\"true\"", "")
        for (html in listOf(stripped(inline), stripped(display), noHidden)) {
            val body = shown(html)
            assertEquals(1, body.select("math").size, html)
            val outside = body.clone().also { it.select("math").remove() }.text().replace(" ", "")
            assertFalse(outside.contains("F=25E") || outside.contains("ΔF"), html)
        }
    }

    @Test fun minifluxsCopyLosesTheDrawnLetters() {
        for (html in listOf(inline, display)) {
            val m = minifluxed(html)
            assertTrue(m.contains("</math>F=25E") || m.contains("</math>ΔFΔS"), m)
            val body = shown(m)
            assertEquals(1, body.select("math").size, m)
            val outside = body.clone().also { it.select("math").remove() }.text().replace(" ", "")
            assertFalse(outside.contains("F=25E") || outside.contains("ΔF"), outside)
        }
        assertTrue(shown(minifluxed(inline)).text().endsWith("holds."))
    }

    @Test fun textThatOnlyStartsLikeTheFormulaStays() {
        val html = """<p>where <math><mi>E</mi></math> is spent, and <math><mi>s</mi></math> grows.</p>"""
        val outside = shown(html).clone().also { it.select("math").remove() }.text()
        assertTrue(outside.contains("is spent"), outside)
        assertTrue(outside.contains("grows"), outside)
    }

    @Test fun ordinarySpansNextToMathStay() {
        val html = """<p><span><span><math><mi>x</mi></math></span><span>a note beside it</span></span></p>"""
        assertTrue(shown(html).text().contains("a note beside it"))
    }

    private fun com.fleeksoft.ksoup.nodes.Element.ownTextAround(): String =
        clone().also { it.select("math").remove() }.text().replace(Regex("\\s+"), " ").trim()
}
