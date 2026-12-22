package io.github.reosam.rex.article

import com.fleeksoft.ksoup.Ksoup
import io.github.reosam.rex.article.ReaderBlock.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The post as blocks: every kind of block from hand-made HTML, through the reader's own cleaning and rewriting. */
class ReaderBlocksTest {
    private val base = "https://blog.example/post"

    /** The blocks of [html] as a post, and a check that they hold all its words in order. */
    private fun blocks(html: String): List<ReaderBlock> {
        val body = rewritePost(html, base).body
        val blocks = parseReaderBlocks(body, base)
        assertEquals(squeezed(Ksoup.parseBodyFragment(body).body().text()), squeezed(blocks.plainText()), "the words of $html")
        return blocks
    }

    private fun squeezed(s: String) = s.filterNot { it.isWhitespace() || it == '\u200B' }

    private fun text(vararg parts: Inline) = RichText(parts.toList())
    private fun para(s: String) = Paragraph(text(Inline.Run(s)))
    private fun run(s: String, link: String? = null, style: InlineStyle = InlineStyle()) = Inline.Run(s, style, link)

    @Test
    fun aParagraphKeepsItsEmphasisAndLinks() {
        val p = blocks("<p>Plain <b>bold <i>both</i></b> <em>slanted</em>, <code>x = 1</code> and <a href=\"/about\">a link</a>.</p>").single()
        assertEquals(text(
            run("Plain "), run("bold ", style = InlineStyle(bold = true)), run("both", style = InlineStyle(bold = true, italic = true)),
            run(" "), run("slanted", style = InlineStyle(italic = true)), run(", "), run("x = 1", style = InlineStyle(code = true)),
            run(" and "), run("a link", "https://blog.example/about"), run("."),
        ), assertIs<Paragraph>(p).text)
    }

    @Test
    fun superAndSubscriptStrikeUnderlineMarkAndSmall() {
        val p = assertIs<Paragraph>(blocks("<p>H<sub>2</sub>O x<sup>2</sup> <del>old</del><ins>new</ins> <mark>lit</mark> <small>tiny</small></p>").single())
        val runs = p.text.parts.filterIsInstance<Inline.Run>()
        assertEquals(listOf(-1, 1), runs.filter { it.text == "2" }.map { it.style.script })
        val styles = runs.associate { it.text to it.style }
        assertTrue(styles.getValue("old").strike)
        assertTrue(styles.getValue("new").underline)
        assertTrue(styles.getValue("lit").mark)
        assertTrue(styles.getValue("tiny").small)
    }

    @Test
    fun spacesCollapseAsABrowserCollapsesThem() {
        assertEquals(listOf(para("One two three"), para("four")), blocks("\n  <p>\n One\n\ttwo  <span> three </span> </p>\n<p> four</p>  "))
        // A space inside the emphasis isn't lost, and none is doubled
        assertEquals("a b c", assertIs<Paragraph>(blocks("<p>a <i> b </i> c</p>").single()).text.plain)
        // An unbreakable space is the author's own, but a paragraph of nothing else is only a gap
        assertEquals("a\u00A0b", assertIs<Paragraph>(blocks("<p>a&nbsp;b</p><p>&nbsp;</p>").single()).text.plain)
    }

    @Test
    fun oneLineBreakStaysAndTwoStartAParagraph() {
        val p = blocks("Roses<br>\n are red<br><br>Violets<br>")
        assertEquals(listOf(Paragraph(text(run("Roses"), Inline.LineBreak, run("are red"))), para("Violets")), p)
    }

    @Test
    fun textOutsideAnyElementAndUnknownElementsAreParagraphs() {
        assertEquals(listOf(para("Loose text"), para("in a div"), para("and after")), blocks("Loose text<div>in a <blink>div</blink></div>and after"))
    }

    @Test
    fun headingsHaveTheirLevel() {
        assertEquals(listOf(Heading(1, text(run("One"))), Heading(4, text(run("Four"))), para("Text")), blocks("<h1>One</h1><h4>Four</h4>Text"))
    }

    @Test
    fun listsNestAndCount() {
        val list = assertIs<ListBlock>(blocks("<ul><li>One<ul><li>Inner</li></ul></li><li><p>Two</p><p>more</p></li></ul>").single())
        assertFalse(list.ordered)
        assertTrue(list.spaced)
        assertEquals(listOf("•", "•"), list.items.map { it.marker })
        val inner = assertIs<ListBlock>(list.items[0].blocks[1])
        assertEquals(ListItem("◦", listOf(para("Inner"))), inner.items.single())
        assertFalse(inner.spaced)
        assertEquals(listOf(para("Two"), para("more")), list.items[1].blocks)

        fun markers(html: String) = assertIs<ListBlock>(blocks(html).single()).items.map { it.marker }
        assertEquals(listOf("1.", "2."), markers("<ol><li>a</li><li>b</li></ol>"))
        assertEquals(listOf("5.", "9.", "10."), markers("<ol start=5><li>a</li><li value=9>b</li><li>c</li></ol>"))
        assertEquals(listOf("3.", "2.", "1."), markers("<ol reversed><li>a</li><li>b</li><li>c</li></ol>"))
        assertEquals(listOf("i.", "ii."), markers("<ol type=i><li>a</li><li>b</li></ol>"))
        assertEquals("aa", listNumber(27, "a"))
        assertEquals("MCMXCIV", listNumber(1994, "I"))
    }

    @Test
    fun aListStraightInsideAListBelongsToTheItemBefore() {
        val list = assertIs<ListBlock>(blocks("<ul><li>One</li><ul><li>Under one</li></ul><li>Two</li></ul>").single())
        assertEquals(2, list.items.size)
        assertEquals("Under one", assertIs<ListBlock>(list.items[0].blocks[1]).items.single().blocks.plainText().trim())
    }

    @Test
    fun aDefinitionListSetsItsDefinitionsIn() {
        assertEquals(listOf(para("Term"), ListBlock(false, listOf(ListItem(null, listOf(para("What it means")))))),
            blocks("<dl><dt>Term</dt><dd>What it means</dd></dl>"))
    }

    @Test
    fun quotesHoldBlocksAndQHasItsMarks() {
        assertEquals(listOf(Quote(listOf(para("Said"), Quote(listOf(para("inner")))))), blocks("<blockquote><p>Said</p><blockquote>inner</blockquote></blockquote>"))
        val q = assertIs<Paragraph>(blocks("<p>She said <q>yes</q>.</p>").single()).text
        assertEquals("She said “yes”.", q.parts.joinToString("") { (it as Inline.Run).text })
        assertEquals("She said yes.", q.plain, "the marks aren't the post's own words")
    }

    @Test
    fun codeKeepsItsSpacesLinesAndLinks() {
        val code = assertIs<Code>(blocks("<pre><code>if (x) {\n    <a href=\"https://docs.example/go\">go</a>()\n}</code></pre>").single())
        assertEquals("if (x) {\n    go()\n}", code.text.plain)
        assertEquals("https://docs.example/go", code.text.parts.single { it.link != null }.link)
        // One element a line
        assertEquals("a\nb", assertIs<Code>(blocks("<pre><div>a</div><div>b</div></pre>").single()).text.plain.trim())
        assertEquals("a\nb", assertIs<Code>(blocks("<pre>a<br>b</pre>").single()).text.plain)
    }

    @Test
    fun ruleBetweenParagraphs() = assertEquals(listOf(para("a"), Rule, para("b")), blocks("<p>a</p><hr><p>b</p>"))

    @Test
    fun theSizeOfAPictureThatFillsItsPlaceIsChosen() {
        fun chosen(html: String, px: Int, density: Float) = assertIs<Image>(blocks(html).single()).sourceFor(px, density).url.substringAfterLast('/')
        val wide = "<img src=\"/a.jpg\" srcset=\"/a.jpg 400w, /b.jpg 800w, /c.jpg 1600w\">"
        assertEquals(listOf("a.jpg", "b.jpg", "c.jpg", "c.jpg"), listOf(300, 680, 1360, 3000).map { chosen(wide, it, 1f) })
        // A picture the post draws small needs no more than that
        assertEquals("a.jpg", chosen(wide.replace("<img", "<img width=\"200\""), 1360, 2f))
        val dense = "<img src=\"/a.jpg\" srcset=\"/b.jpg 2x, /c.jpg 3x\">"
        assertEquals(listOf("a.jpg", "b.jpg", "b.jpg", "c.jpg"), listOf(1f, 1.5f, 2f, 4f).map { chosen(dense, 680, it) })
        assertEquals("a.jpg", chosen("<img src=\"/a.jpg\">", 680, 2f))
        // A stand-in written into the page gives way to the picture
        assertEquals("b.jpg", chosen("<img src=\"data:image/gif;base64,R0lGODlhAQABAAAAACw=\" srcset=\"/b.jpg 1x\">", 680, 1f))
        // Of a <picture>'s kinds, one every reader draws
        assertEquals("b.webp", chosen("<picture><source type=\"image/avif\" srcset=\"/b.avif\"><source type=\"image/webp\" srcset=\"/b.webp\"><img alt=\"b\"></picture>", 680, 1f))
    }

    @Test
    fun picturesKnowTheirAddressSizeCaptionAndWhereTheyLead() {
        val figure = blocks("<figure><img src=\"/a.jpg\" alt=\"A hill\" width=\"800\" height=\"600\" srcset=\"/a.jpg 800w, /big.jpg 2400w\"><figcaption>The <i>hill</i></figcaption></figure>")
        assertEquals(listOf(Image("https://blog.example/a.jpg", "A hill", text(run("The "), run("hill", style = InlineStyle(italic = true))),
            800, 600, IMAGE_SCHEME + encodeRexPart("https://blog.example/big.jpg"),
            listOf(PictureSource("https://blog.example/a.jpg", 800), PictureSource("https://blog.example/big.jpg", 2400)))), figure)
        // A picture that links to a page keeps the page
        val linked = assertIs<Image>(blocks("<p><a href=\"https://shop.example/\"><img src=\"https://cdn.example/b.png\"></a></p>").single())
        assertEquals("https://shop.example/", linked.link)
        assertNull(linked.caption)
        // Without a src, the first address its srcset names
        assertEquals("https://cdn.example/s.webp", assertIs<Image>(blocks("<picture><source srcset=\"https://cdn.example/s.webp 1x\"><img alt=\"s\"></picture>").single()).src)
        // A counting pixel is nothing to see
        assertEquals(emptyList<ReaderBlock>(), blocks("<img src=\"https://count.example/p.gif\" width=1 height=1>"))
    }

    @Test
    fun aPictureInTheMiddleOfAParagraphSplitsItUnlessItIsSmall() {
        val split = blocks("<p>Before<br><img src=\"https://cdn.example/a.jpg\" width=600>After</p>")
        assertEquals(listOf("Paragraph", "Image", "Paragraph"), split.map { it::class.simpleName })
        val emoji = assertIs<Paragraph>(blocks("<p>Well <img src=\"https://cdn.example/smile.png\" alt=\"smile\" width=18 height=18> then</p>").single())
        assertEquals("smile", emoji.text.parts.filterIsInstance<Inline.Picture>().single().image.alt)
        // A formula sent as a picture, its size unsaid, has words on both sides
        val tex = assertIs<Paragraph>(blocks("<p>where <img src=\"https://tex.example/?x^2\" alt=\"x^2\"> grows</p>").single())
        assertEquals(1, tex.text.parts.count { it is Inline.Picture })
        // A small picture alone is a picture
        assertIs<Image>(blocks("<p><img src=\"https://cdn.example/i.png\" width=32 height=32></p>").single())
    }

    @Test
    fun aCaptionForSeveralPicturesOrATableStandsOnItsOwn() {
        val table = blocks("<figure><table><tr><td>1</td><td>2</td></tr></table><figcaption>Two numbers</figcaption></figure>")
        assertEquals(Paragraph(text(run("Two numbers")), caption = true), table[1])
        val first = blocks("<figure><figcaption>Above</figcaption><img src=\"https://cdn.example/a.jpg\"></figure>")
        assertEquals(Paragraph(text(run("Above")), caption = true), first[0])
        assertIs<Image>(first[1])
    }

    @Test
    fun tablesKnowTheirHeaderRowAndTheirCellsHoldAnything() {
        val t = assertIs<Table>(blocks("<table><caption>Sizes</caption><thead><tr><th>Name</th><th>Size</th></tr></thead>" +
            "<tbody><tr><td><b>A</b></td><td colspan=2>1<ul><li>x</li></ul></td></tr></tbody></table>").single())
        assertEquals("Sizes", t.caption?.plain)
        assertEquals(listOf(true, false), t.rows.map { it.header })
        assertEquals("Name", t.rows[0].cells[0].blocks.plainText().trim())
        assertTrue(assertIs<Paragraph>(t.rows[0].cells[0].blocks.single()).text.parts.all { (it as Inline.Run).style.bold })
        assertEquals(2, t.rows[1].cells[1].columns)
        assertEquals(listOf("Paragraph", "ListBlock"), t.rows[1].cells[1].blocks.map { it::class.simpleName })
        // A row of <th> heads a table without a <thead>; a column of them doesn't
        val plain = assertIs<Table>(blocks("<table><tr><th>a</th><th>b</th></tr><tr><th>c</th><td>d</td></tr></table>").single())
        assertEquals(listOf(true, false), plain.rows.map { it.header })
    }

    @Test
    fun aTableOfOneCellIsOnlyAFrame() {
        assertEquals(listOf(para("The whole"), para("post")), blocks("<table><tr><td><p>The whole</p><p>post</p></td></tr></table>"))
    }

    @Test
    fun expandableBoxes() {
        assertEquals(Details(text(run("More")), listOf(para("Hidden")), open = false), blocks("<details><summary>More</summary><p>Hidden</p></details>").single())
        val bare = assertIs<Details>(blocks("<details open>Text</details>").single())
        assertEquals("Details", (bare.summary.parts.single() as Inline.Run).text)
        assertTrue(bare.open)
    }

    @Test
    fun playersAndSoundFilesAreCards() {
        assertEquals(ReaderBlock.EmbedCard("https://www.youtube.com/watch?v=abcdef12345", "Video on YouTube", "https://i.ytimg.com/vi/abcdef12345/hqdefault.jpg", "video"),
            blocks("<iframe src=\"https://www.youtube.com/embed/abcdef12345\"></iframe>").single())
        // The words inside <audio> show only where sound can't play at all, so they aren't the post's
        val audio = parseReaderBlocks(rewritePost("<audio src=\"/a.mp3\">Your browser is old</audio>", base).body, base).single()
        assertEquals(ReaderBlock.EmbedCard("https://blog.example/a.mp3", "Play the audio in your browser", kind = "audio", ownLabel = true), audio)
        assertEquals("", listOf(audio).plainText().trim())
    }

    @Test
    fun formulasAreWrittenOnOneLine() {
        fun shown(math: String): String = when (val b = blocks("<math display=\"block\">$math</math>").single()) {
            is Formula -> buildString {
                var script = 0
                for (r in b.formula.shown) {
                    if (r.style.script != script && script != 0) append('}')
                    if (r.style.script != script && r.style.script != 0) append(if (r.style.script > 0) "^{" else "_{")
                    script = r.style.script
                    append(r.text)
                }
                if (script != 0) append('}')
            }
            else -> error("not a formula: $b")
        }
        assertEquals("x^{2} + y = 1", shown("<msup><mi>x</mi><mn>2</mn></msup><mo>+</mo><mi>y</mi><mo>=</mo><mn>1</mn>"))
        assertEquals("(a + b)/2", shown("<mfrac><mrow><mi>a</mi><mo>+</mo><mi>b</mi></mrow><mn>2</mn></mfrac>"))
        assertEquals("√(a + 1)", shown("<msqrt><mi>a</mi><mo>+</mo><mn>1</mn></msqrt>"))
        assertEquals("∑_{i=0}^{n}", shown("<munderover><mo>∑</mo><mrow><mi>i</mi><mo>=</mo><mn>0</mn></mrow><mi>n</mi></munderover>"))
        assertEquals("e^{x^2}", shown("<msup><mi>e</mi><msup><mi>x</mi><mn>2</mn></msup></msup>"))
        assertEquals("x", shown("<semantics><mi>x</mi><annotation>\\TeX x</annotation></semantics>"))
        val inline = assertIs<Paragraph>(blocks("<p>Let <math><mi>x</mi></math> be</p>").single())
        assertEquals("x", inline.text.parts.filterIsInstance<Inline.Math>().single().formula.text)
    }

    @Test
    fun footnotesAndLinksWithinThePost() {
        val post = "<p>Claim<sup id=\"fnref:1\"><a href=\"#fn:1\">1</a></sup>, see <a href=\"#part\">below</a> or <a href=\"#gone\">there</a>.</p>" +
            "<h2 id=\"part\">Part</h2><ol><li id=\"fn:1\"><p>The note. <a href=\"#fnref:1\">↩</a></p></li></ol>"
        val b = blocks(post)
        assertEquals(Anchor("fnref:1"), b[0])
        val p = assertIs<Paragraph>(b[1]).text.parts.filterIsInstance<Inline.Run>()
        val note = p.single { it.text == "1" }
        assertEquals("rex-note:fn%3A1", note.link)
        assertEquals(1, note.style.script)
        assertEquals("rex-jump:part", p.single { it.text == "below" }.link)
        // A place this copy of the post doesn't have is looked for on the site
        assertEquals("https://blog.example/post#gone", p.single { it.text == "there" }.link)
        assertEquals(listOf(Anchor("part"), Heading(2, text(run("Part")))), b.subList(2, 4))
        assertEquals(Anchor("fn:1"), assertIs<ListBlock>(b[4]).items.single().blocks.first())
    }

    @Test
    fun anchorsInsideALineGoBeforeItsParagraph() {
        assertEquals(listOf(Anchor("a"), Anchor("b"), para("One two")), blocks("<p>One <a name=\"a\"></a><span id=\"b\">two</span></p>"))
    }

    @Test
    fun aLinkRoundBlocksReachesTheirText() {
        val b = blocks("<a href=\"https://x.example/\"><div>One</div><h3>Two</h3></a>")
        assertEquals("https://x.example/", assertIs<Paragraph>(b[0]).text.parts.single().link)
        assertEquals("https://x.example/", assertIs<Heading>(b[1]).text.parts.single().link)
    }

    @Test
    fun rubyReadingsStandInBrackets() {
        val p = assertIs<Paragraph>(blocks("<p><ruby>漢<rt>kan</rt></ruby></p>").single()).text
        assertEquals("漢(kan)", p.parts.joinToString("") { (it as Inline.Run).text })
        assertEquals("漢(kan)", assertIs<Paragraph>(blocks("<ruby>漢<rp>(</rp><rt>kan</rt><rp>)</rp></ruby>").single()).text.plain)
    }

    @Test
    fun hindiAndUrduComeThroughWhole() {
        assertEquals(listOf(para("हिन्दी में एक वाक्य।"), para("اردو میں ایک جملہ۔")),
            blocks("<p lang=hi>हिन्दी में एक वाक्य।</p><p dir=rtl>اردو میں ایک جملہ۔</p>"))
    }

    @Test
    fun hopelessHtmlIsItsText() {
        val deep = "<p>start</p>" + "<span>".repeat(5_000) + "end"
        assertEquals("startend", readerBlocks(deep, base).plainText().filterNot { it == '\n' })
        assertEquals(emptyList<ReaderBlock>(), readerBlocks("", base))
    }
}
