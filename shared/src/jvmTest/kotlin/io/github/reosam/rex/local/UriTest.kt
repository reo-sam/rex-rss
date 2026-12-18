package io.github.reosam.rex.local

import java.net.URI
import java.net.URLDecoder
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Rex read web addresses with java.net.URI before M6; the common [Uri] must read and resolve them the
 * same way. Each address below, and a few hundred thousand random ones over the characters that matter,
 * go through both.
 */
class UriTest {
    private val bases = listOf(
        "https://example.com/a/b/c.html?q=1#f", "http://a/b/c/d;p?q", "https://example.com", "https://example.com/",
        "http://[::1]:8080/x", "http://user@host:80/p", "https://exa_mple.com/x/y", "http://1.2.3.4/x", "http://256.1.1.1/x",
        "file:///tmp/x", "mailto:a@b", "", "relative/path", "/abs/path", "https://ex.com/%7Euser/", "https://ex.com/é/ü",
        "http://a:99999999999/", "http://a:/x", "http://a.b-c.d1/x/", "https://ex.com/a/b/", "https://ex.com/a/b/../c/./d",
        "https://ex.com?q", "https://ex.com#f", "https://ex.com/a:b/c", "http://a/b//c//d", "https://www.youtube.com/embed/x",
    )

    private val refs = listOf(
        "g:h", "g", "./g", "g/", "/g", "//g", "?y", "g?y", "#s", "g#s", "g?y#s", ";x", "g;x", "g;x?y#s", "", ".", "./",
        "..", "../", "../g", "../..", "../../", "../../g", "../../../g", "../../../../g", "/./g", "/../g", "g.", "..g",
        "g..", "./../g", "./g/.", "g/./h", "g/../h", "g;x=1/./y", "g;x=1/../y", "g?y/./x", "g?y/../x", "g#s/./x",
        "g#s/../x", "http:g", " ", "a b", "%", "%2", "%41", "%e2%82%ac", "é", "\u00a0", "a\tb", "[", "]", "//[::1]/",
        "//[::1%eth0]/", "//[fe80::1%25eth0]/", "//[1:2:3:4:5:6:7:8]/", "//[1:2:3:4:5:6:7:8:9]/", "//[1::2:3.4.5.6]/",
        "//[::ffff:1.2.3.4]/", "//[12345::]/", "//[::1/", "//user:pw@host:8080/x?y#z", "//host:abc/", "//ho_st/",
        "//1.2.3/", "//01.02.03.004/", "//1.2.3.4.5/", "//1.2.3.256/", "//0300.1.1.1/", "//-a.com/", "//a-.com/",
        "//a..b/", "//1a.2b/", "//a.1b/", "//a.b./", "//:80/", "//@host/", "//a@b@c/", "javascript:alert(1)",
        "data:image/png;base64,xx", "a:b/c", "x/../a:b", "./a:b", "//", "///x", "////x", "?", "#", "a//b",
        "a/./../../b", "C:\\x", "\\x", "http://例え.jp/", "https://ex.com/a?b=c&d=%E2%82%AC", "..//..//g",
        "https://ex.com/a/../../b", "HTTPS://EX.COM/A", "https://ex.com:443/", "https://ex.com:/", "https://ex.com:0443/",
        "mailto:", "x:", ":x", "1x:y", "x+y-z.w:q", "//ex.com?x", "//ex.com#x", "/a/b/../../../c", "a/b/c/../../../..",
        "a/b/c/../../../../d", "g/..", "g/../", "/..", "/.", "../a:b", "\u0000", "\u007f", "\u2028", "\ud83d\ude00",
    )

    @Test
    fun readsLikeJavaNetUri() {
        val inputs = (bases + refs + bases.flatMap { b -> refs.map { b + it } }).toMutableList()
        val random = Random(6)
        val alphabet = "abcAZ019:/?#@[]%.-_+;=&$,!~*'() \téZ\u00a0F\\\"<>`{}|^"
        repeat(300_000) {
            val len = random.nextInt(0, 16)
            inputs += buildString { repeat(len) { append(alphabet[random.nextInt(alphabet.length)]) } }
        }
        val shown = mutableListOf<String>()
        var differ = 0
        for (s in inputs) {
            val want = runCatching { describe(URI(s)) }.getOrElse { "threw" }
            val got = runCatching { describe(Uri.parse(s)) }.getOrElse { if (it is UriSyntaxException) "threw" else "crashed $it" }
            if (want != got) { differ++; if (shown.size < 40) shown += "\"$s\": java $want, common $got" }
        }
        println("UriTest: read ${inputs.size} addresses, $differ differ")
        assertEquals(emptyList(), shown)
    }

    @Test
    fun resolvesLikeJavaNetUri() {
        val pairs = ArrayList<Pair<String, String>>()
        for (b in bases) for (r in refs) pairs += b to r
        val random = Random(7)
        val pieces = refs + listOf("a", "b", "..", ".", "/", "//", "?", "#", ":", "x:", "%41", "é", " ", ";p", "@")
        repeat(300_000) {
            val ref = buildString { repeat(random.nextInt(1, 5)) { append(pieces[random.nextInt(pieces.size)]) } }
            pairs += bases[random.nextInt(bases.size)] to ref
        }
        val shown = mutableListOf<String>()
        var differ = 0
        for ((b, r) in pairs) {
            val want = runCatching { describe(URI(b).resolve(r)) }.getOrElse { "threw" }
            val got = runCatching { describe(Uri.parse(b).resolve(r)) }.getOrElse {
                if (it is IllegalArgumentException) "threw" else "crashed $it"
            }
            if (want != got) { differ++; if (shown.size < 40) shown += "\"$b\" + \"$r\": java $want, common $got" }
        }
        println("UriTest: resolved ${pairs.size} pairs, $differ differ")
        assertEquals(emptyList(), shown)
    }

    @Test
    fun decodesQueryPartsLikeUrlDecoder() {
        val inputs = mutableListOf("", "a", "a+b", "%41", "%4", "%", "%%41", "%e2%82%ac", "%E2%82", "%ff", "%+f", "%-1",
            "%-0", "%0g", "%gg", "a%20b+c", "%C3%A9t%C3%A9", "%41%", "%41%4", "%\u0661\u0662", "%ＡＢ")
        val random = Random(8)
        val alphabet = "%+-0123456789abcdefABCDEFgz é"
        repeat(200_000) {
            inputs += buildString { repeat(random.nextInt(0, 10)) { append(alphabet[random.nextInt(alphabet.length)]) } }
        }
        val shown = mutableListOf<String>()
        for (s in inputs) {
            val want = runCatching { URLDecoder.decode(s, Charsets.UTF_8) }.getOrElse { "threw" }
            val got = runCatching { decodeQueryPart(s) }.getOrElse { if (it is IllegalArgumentException) "threw" else "crashed $it" }
            if (want != got && shown.size < 40) shown += "\"$s\": java $want, common $got"
        }
        assertEquals(emptyList(), shown)
    }

    private fun describe(u: URI) = listOf(u.toString(), u.scheme, u.isOpaque, u.rawAuthority, u.rawUserInfo, u.host,
        u.port, u.rawPath, u.path, u.rawQuery, u.rawFragment).joinToString(" | ")

    private fun describe(u: Uri) = listOf(u.toString(), u.scheme, u.isOpaque, u.authority, u.userInfo, u.host,
        u.port, u.rawPath, u.path, u.rawQuery, u.fragment).joinToString(" | ")
}
