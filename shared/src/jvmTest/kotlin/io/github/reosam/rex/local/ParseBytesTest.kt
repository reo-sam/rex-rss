package io.github.reosam.rex.local

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Entities
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import com.fleeksoft.ksoup.parser.Parser as KParser
import org.jsoup.parser.Parser as JParser

/**
 * Feeds, pages and OPML files were read from their bytes by jsoup before M6, which found the character set
 * itself. [parseBytes] does that for Ksoup; here both read the same documents, in many character sets,
 * declared in every way jsoup looks for and in some ways it doesn't, and must give the same tree and the
 * same output character set.
 */
class ParseBytesTest {
    private val names = listOf(
        "utf-8", "UTF-8", "utf8", "UTF8", " utf-8 ", "'utf-8'", "\"UTF-8\"", "latin1", "ISO-8859-1", "iso-8859-1",
        "ISO_8859-1:1987", "iso-8859-15", "windows-1252", "cp1252", "WINDOWS-1251", "koi8-r", "Shift_JIS", "sjis",
        "EUC-JP", "gb2312", "GBK", "gb18030", "big5", "EUC-KR", "us-ascii", "ascii", "UTF-16", "utf-16le",
        "UTF-16BE", "UTF-32", "macintosh", "IBM437", "x-user-defined", "x-unknown", "", " ", "illegal name!",
        "utf-7", "ISO-2022-JP", "x-mac-roman", "tis-620", "'", "charset", "UTF-8;", "iso-8859-1, utf-8",
    )
    private val text = "Café – ‘quotes’ “and” naïve résumé, Ελληνικά, Кириллица, 日本語, 한국어, ✓ 😀 &amp; <b>x</b>"

    private fun encode(s: String, name: String): ByteArray {
        val cs = runCatching { Charset.forName(name.trim().trim('\'', '"')) }.getOrNull()
        return if (cs != null && cs.canEncode()) s.toByteArray(cs) else s.toByteArray(Charsets.UTF_8)
    }

    /** Documents made to test character sets, then random ones. */
    private fun documents(): Pair<List<ByteArray>, List<ByteArray>> {
        val out = ArrayList<ByteArray>()
        val boms = listOf(
            byteArrayOf(), byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()),
        )
        for (name in names) {
            val xml = "<?xml version=\"1.0\" encoding=\"$name\"?>\n<rss><channel><title>$text</title>" +
                "<item><description><![CDATA[<p>$text</p>]]></description></item></channel></rss>"
            val xmlSingle = "<?xml version='1.0' encoding='$name'?><feed><title>$text</title></feed>"
            val meta = "<!doctype html><html><head><meta charset=\"$name\"><title>$text</title>" +
                "<link rel=alternate type=application/rss+xml href=/feed></head><body>$text</body></html>"
            val httpEquiv = "<html><head><meta http-equiv=\"Content-Type\" content=\"text/html; charset=$name\">" +
                "</head><body><p>$text</p></body></html>"
            val late = "<html><head><title>${"x".repeat(6000)}</title><meta charset=\"$name\"></head><body>$text</body></html>"
            val opml = "<?xml version=\"1.0\" encoding=\"$name\"?><opml version=\"2.0\"><body>" +
                "<outline text=\"$text\" xmlUrl=\"https://e.com/f\"/></body></opml>"
            for (doc in listOf(xml, xmlSingle, meta, httpEquiv, late, opml)) {
                val bytes = encode(doc, name)
                for (bom in boms) out += bom + bytes
            }
        }
        // Byte order marks that disagree with what's declared, and UTF-16 and UTF-32 without one
        val doc = "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><rss><channel><title>$text</title></channel></rss>"
        for (cs in listOf("UTF-16BE", "UTF-16LE", "UTF-32BE", "UTF-32LE")) {
            val c = Charset.forName(cs)
            val bom = "\uFEFF".toByteArray(c)
            out += bom + doc.toByteArray(c)
            out += doc.toByteArray(c)
        }
        // Broken bytes in UTF-8, and a multi-byte character cut at the 5 KB mark
        out += "<rss><title>a\u00ff b</title></rss>".toByteArray(Charsets.ISO_8859_1)
        out += ("<html><head><title>" + "é".repeat(2600) + "</title><meta charset=latin1></head></html>").toByteArray(Charsets.UTF_8)
        out += ByteArray(0)
        out += byteArrayOf(0xEF.toByte(), 0xBB.toByte())
        out += byteArrayOf(0xFF.toByte())
        val random = Random(6)
        val noise = ArrayList<ByteArray>()
        repeat(300) { noise += random.nextBytes(random.nextInt(0, 400)) }
        repeat(300) {
            val s = "<?xml version=\"1.0\" encoding=\"${names.random(random)}\"?><a>" +
                String(CharArray(random.nextInt(0, 200)) { (random.nextInt(0, 0x3000)).toChar() }) + "</a>"
            noise += encode(s, names.random(random))
        }
        return out to noise
    }

    @Test
    fun readsBytesLikeJsoup() {
        var compared = 0
        var cdataPages = 0
        val differ = ArrayList<String>()
        val (made, noise) = documents()
        for (bytes in made + noise) {
            for (xml in listOf(true, false)) {
                val base = "https://example.com/feed"
                val j = Jsoup.parse(ByteArrayInputStream(bytes), null, base, if (xml) JParser.xmlParser() else JParser.htmlParser())
                val k = parseBytes(bytes, base, if (xml) KParser.xmlParser() else KParser.htmlParser())
                j.outputSettings().prettyPrint(false)
                k.outputSettings().prettyPrint(false)
                compared++
                // In HTML, jsoup reads <![CDATA[ as a broken comment and Ksoup as CDATA; Rex reads pages
                // only for their <link> elements, so a page holding CDATA is compared by those
                // Random bytes also meet two more of Ksoup's readings that differ from jsoup's in markup
                // Rex never keeps: a bogus comment opened by <!/, and tag names in non-Latin letters. Those
                // are compared by character set and links only.
                val cdata = !xml && j.outerHtml().contains("<!--[CDATA[")
                if (cdata) cdataPages++
                val partly = cdata || bytes in noise
                val jo = if (partly) j.select("link, meta").outerHtml() else j.outerHtml()
                val ko = if (partly) k.select("link, meta").outerHtml() else k.outerHtml()
                val jc = j.outputSettings().charset().name()
                val kc = k.outputSettings().charset().name()
                if (jo != ko || jc != kc) {
                    differ += "xml=$xml charset $jc/$kc\n  jsoup: ${jo.take(300)}\n  ksoup: ${ko.take(300)}"
                }
            }
        }
        println("ParseBytesTest: $compared documents compared ($cdataPages HTML ones holding CDATA by their links), ${differ.size} differ")
        assertEquals(emptyList(), differ.take(5), "${differ.size} of $compared documents differ")
    }

    @Test
    fun escapesAndReadsTextLikeJsoup() {
        val random = Random(66)
        val samples = ArrayList<String>()
        samples += listOf("", "a & b", "<p>", "\"quoted\" 'single'", "\u00a0nbsp", "é ü ✓ 😀", "&amp;", "a\nb\r\nc\td")
        repeat(20_000) {
            samples += String(CharArray(random.nextInt(0, 60)) {
                when (random.nextInt(4)) {
                    0 -> "<>&\"' \n\t;#x".random(random)
                    1 -> random.nextInt(0x20, 0x7f).toChar()
                    2 -> random.nextInt(0x80, 0x3000).toChar()
                    else -> "&amp;&lt;&#39;&#x1F600;&nbsp;&copy&bogus;<b>".random(random)
                }
            })
        }
        // Feed titles use text() collapsed: runs of spaces made one and the ends trimmed (Kotlin's trim,
        // which also takes Unicode spaces off; Ksoup's text() trims those already, jsoup's doesn't). jsoup's
        // text() also trims control characters, which FeedParser's textOf does after Ksoup's.
        // A reference to code point 0 is the one known difference: jsoup reads it as U+FFFD, Ksoup drops it.
        fun collapse(t: String) = t.replace(Regex("\\s+"), " ").trim()
        val zeroReference = Regex("&#(0+(?![0-9])|[xX]0+(?![0-9a-fA-F]))")
        var differ = 0
        var zeroReferences = 0
        val shown = ArrayList<String>()
        for (s in samples) {
            val je = org.jsoup.nodes.Entities.escape(s)
            val ke = Entities.escape(s)
            var jt = collapse(Jsoup.parse(s).text())
            val kt = collapse(Ksoup.parse(s).text().trim { it <= ' ' })
            if (jt != kt && zeroReference.containsMatchIn(s)) {
                jt = collapse(jt.replace("\uFFFD", ""))
                if (jt == kt) zeroReferences++
            }
            if (je != ke || jt != kt) {
                differ++
                if (shown.size < 5) shown += "[$s]\n  escape $je / $ke\n  text $jt / $kt"
            }
        }
        println("ParseBytesTest: ${samples.size} strings escaped and read, $differ differ, $zeroReferences differ only by a reference to code point 0")
        assertEquals(emptyList(), shown, "$differ of ${samples.size} strings differ")
    }
}
