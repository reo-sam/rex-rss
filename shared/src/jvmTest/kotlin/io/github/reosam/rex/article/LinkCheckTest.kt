package io.github.reosam.rex.article

import org.jsoup.Jsoup
import org.jsoup.internal.StringUtil
import org.jsoup.nodes.Attribute
import org.jsoup.safety.Safelist
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The reader's allow-lists ran on jsoup before M6. The common code checks link addresses with
 * [absoluteLikeJsoup] and [allowedProtocol]; here both go through jsoup too, over a list of awkward
 * addresses and a few hundred thousand random ones, and must give the same answers.
 */
class LinkCheckTest {
    private val bases = listOf(
        "https://example.com/a/b/c.html?q=1#f", "http://a/b/c/d;p?q", "https://example.com", "https://example.com/",
        "http://[::1]:8080/x", "http://user@host:80/p", "https://exa_mple.com/x/y", "http://1.2.3.4/x", "",
        "file:///tmp/x", "mailto:a@b", "relative/path", "/abs/path", "https://ex.com/%7Euser/", "https://ex.com/é/ü",
        "http://a:99999999999/", "http://a:/x", "https://ex.com/a/b/../c/./d", "https://ex.com?q", "https://ex.com#f",
        "https://ex.com/a:b/c", "http://a/b//c//d", "https://www.youtube.com/embed/x", "ftp://f.example/dir/",
        "https://substack.com/@writer/p-1", "HTTPS://Example.COM:443/A/", "http://a b/", "https://x.com/a?b#c",
        "jar:file:/x.jar!/a/b", "about:blank", "url:https://u.com/a/b", " https://sp.com/x ", "http://[::1%eth0]/",
    )

    private val links = listOf(
        "g:h", "g", "./g", "g/", "/g", "//g", "?y", "g?y", "#s", "g#s", "g?y#s", ";x", "", ".", "./", "..", "../",
        "../g", "../..", "../../g", "../../../g", "/./g", "/../g", "/../../g", "/./../g", "g.", "..g", "./../g", "g/./h",
        "g/../h", "http:g", "https:g", "http:/g", "http://", "https://", "http:", "http://x", " ", "a b", "%", "é",
        "\u00a0", "a\tb", "a\nb", "[", "//[::1]/", "//[::1%eth0]/", "//[1:2:3:4:5:6:7:8]/", "//[1:2:3:4:5:6:7:8:9]/",
        "//[::ffff:1.2.3.4]/", "//[::1/", "//[::1]x/", "//[::1]:/", "//user:pw@host:8080/x?y#z", "//host:abc/",
        "//host:+80/", "//host:-1/", "//host:-2/", "//host:٨٠/", "//a@b@c/", "//ho st/", "//ho|st/", "//ho^st/",
        "//h\u2100st/", "javascript:alert(1)", " javascript:alert(1)", "java\tscript:x", "JaVaScRiPt:x",
        "vbscript:x", "data:image/png;base64,xx", "data:text/html,x", "DATA:image/gif,x", "mailto:a@b.c",
        "MAILTO:x?subject=y#z", "mailto:", "mailto: ", "mailto:\u00a0", "tel:+1", "sms:1", "a,b:c", "a+b:c", "1a:b",
        "é:x", "ftp://f/x", "file:/etc/passwd", "file:///x", "jar:file:/x.jar!/y", "jrt:/x", "jmod:/x", "url:http://u/x",
        "URL:x", "  http://e.com/x  ", "\u0000http://e.com/", "ht\u0001tp://e.com/", "http://e.com/\u0007x", "////x",
        "///x", "//", "?", "#", "#a b", "#a\nb", "# ", "#\u2028 x", "#a\u0085", "##", "#\r", "x#y#z", "x?y?z",
        "?y#s", "https://ex.com/a/../../b", "HTTPS://EX.COM/A", "https://ex.com:443/", "https://ex.com:/",
        "http://e.com:2147483648/", "http://e.com:2147483647/", "http://e.com:-2147483648/", "C:\\x", "\\x",
        "http://例え.jp/", "https://ex.com/a?b=c&d=%E2%82%AC", "http:#x", "http:?x", "http:", "https:/x", "//x?y",
        "//x#y", "//@/", "//:80/", "//[]/", "//[:]/", "//[::]/", "//[1::]/", "//[::1.2.3.4]/", "//[::1.2.3]/",
        "//[::256.1.1.1]/", "//[::01.2.3.4]/", "//[1:2:3:4:5:6:1.2.3.4]/", "//[12345::]/", "//[g::]/", "//[::1%]/",
        "//[::1%a/b]/", "//[::1%25eth0]/", "//[fe80::1%eth\u0000]/", "/a/b/c/./../../g", "a/b/c/../../../../d",
        "g/..", "/..", "/.", "../a:b", "./a:b", "x/../a:b", "\u007f", "\ud83d\ude00", "//e.com/\ud83d\ude00",
    )

    @Test
    fun makesAddressesAbsoluteLikeJsoup() {
        val pairs = ArrayList<Pair<String, String>>()
        for (b in bases) for (l in links) pairs += b to l
        val random = Random(11)
        val pieces = links + listOf("a", "b", "..", ".", "/", "//", "?", "#", ":", "x:", "@", "[", "]", " ", "%", "é",
            "http:", "https://", "mailto:", "data:", "\t", "\n", "\u0000", "+", "-", "1", "80", "::", "1.2.3.4")
        repeat(300_000) {
            val link = buildString { repeat(random.nextInt(1, 6)) { append(pieces[random.nextInt(pieces.size)]) } }
            pairs += bases[random.nextInt(bases.size)] to link
        }
        val shown = mutableListOf<String>()
        var differ = 0
        for ((b, l) in pairs) {
            val want = runCatching { StringUtil.resolve(b, l) }.getOrElse { "crashed $it" }
            val got = runCatching { absoluteLikeJsoup(b, l) }.getOrElse { "crashed $it" }
            if (want != got) {
                differ++
                if (shown.size < 40) shown += "\"$b\" + \"$l\": jsoup \"$want\", common \"$got\""
            }
        }
        println("LinkCheckTest: made ${pairs.size} addresses absolute, $differ differ")
        assertEquals(emptyList(), shown)
    }

    @Test
    fun checksSchemesLikeJsoupsSafelist() {
        val protocolSets = listOf(
            listOf("http", "https", "mailto", "#"), listOf("http", "https", "data"), listOf("http", "https"),
            listOf("https"), listOf("http", "https", "mailto"),
        )
        val random = Random(12)
        val pieces = links + listOf("http:", "https://", "mailto:", "data:", "#", " ", "\n", "\u2028", "x", "/", ":")
        val values = links.toMutableList()
        repeat(100_000) { values += buildString { repeat(random.nextInt(1, 5)) { append(pieces[random.nextInt(pieces.size)]) } } }
        val shown = mutableListOf<String>()
        var checked = 0
        for ((n, protocols) in protocolSets.withIndex()) {
            val safelist = Safelist().addTags("a").addAttributes("a", "href").addProtocols("a", "href", *protocols.toTypedArray())
            for (b in bases) {
                val a = Jsoup.parseBodyFragment("<a></a>", b).selectFirst("a")!!
                for ((i, v) in values.withIndex()) {
                    if ((i + n) % 7 != 0 && i >= links.size) continue
                    a.attr("href", v)
                    val want = safelist.isSafeAttribute("a", a, Attribute("href", v))
                    val got = allowedProtocol(a.baseUri(), v, protocols)
                    checked++
                    if (want != got && shown.size < 40) shown += "$protocols \"$b\" \"$v\": jsoup $want, common $got"
                }
            }
        }
        println("LinkCheckTest: checked $checked values against jsoup's Safelist")
        assertEquals(emptyList(), shown)
    }
}
