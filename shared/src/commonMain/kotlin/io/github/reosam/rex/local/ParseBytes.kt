package io.github.reosam.rex.local

import com.fleeksoft.charset.Charset
import com.fleeksoft.charset.Charsets
import com.fleeksoft.charset.decodeToString
import com.fleeksoft.ksoup.nodes.Comment
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.XmlDeclaration
import com.fleeksoft.ksoup.parser.Parser

/**
 * A document read from its bytes, its character set found as jsoup finds it when given none, so feeds,
 * pages and OPML files read the same as they did on jsoup: a byte order mark wins; else the first 5 KB
 * are read as UTF-8 and searched for a `<meta charset>` or an XML declaration's `encoding`; else UTF-8.
 * Bytes that don't fit the character set become U+FFFD. Ksoup itself takes only text, hence this.
 */
internal fun parseBytes(body: ByteArray, baseUri: String, parser: Parser): Document {
    var start = 0
    var charsetName: String? = byteOrderMark(body)
    if (charsetName == "UTF-8") start = 3
    if (charsetName == null) {
        val head = body.decodeToString(0, minOf(body.size, FIRST_READ))
        val sniffed = parser.newInstance().parseInput(head, baseUri)
        var found: String? = null
        for (meta in sniffed.select("meta[http-equiv=content-type], meta[charset]")) {
            if (meta.hasAttr("http-equiv")) found = charsetFromContentType(meta.attr("content"))
            if (found == null && meta.hasAttr("charset")) found = meta.attr("charset")
            if (found != null) break
        }
        if (found == null && sniffed.childNodeSize() > 0) {
            val decl = when (val first = sniffed.childNode(0)) {
                is XmlDeclaration -> first
                is Comment -> if (first.isXmlDeclaration()) first.asXmlDeclaration() else null
                else -> null
            }
            if (decl != null && decl.name().equals("xml", ignoreCase = true)) found = decl.attr("encoding")
        }
        found = supportedCharset(found)
        if (found != null && !found.equals("UTF-8", ignoreCase = true)) {
            charsetName = found.trim().replace(QUOTES, "")
        }
    }
    val charset: Charset = if (charsetName == null || charsetName == "UTF-8") Charsets.UTF8 else Charsets.forName(charsetName)
    // The arguments are an offset and a length
    val text = body.decodeToString(charset, start, body.size - start)
    val doc = parser.newInstance().parseInput(text, baseUri)
    doc.outputSettings().charset(charset)
    // A character set that reads but can't write: the document is written as UTF-8 instead
    if (!charset.canEncode()) doc.charset(Charsets.UTF8)
    return doc
}

private const val FIRST_READ = 1024 * 5
private val QUOTES = Regex("[\"']")
private val CHARSET_IN_TYPE = Regex("(?i)\\bcharset=\\s*(?:[\"'])?([^\\s,;\"']*)")

private fun byteOrderMark(b: ByteArray): String? {
    fun at(i: Int) = if (i < b.size) b[i].toInt() and 0xff else -1
    return when {
        at(0) == 0x00 && at(1) == 0x00 && at(2) == 0xFE && at(3) == 0xFF ||
            at(0) == 0xFF && at(1) == 0xFE && at(2) == 0x00 && at(3) == 0x00 -> "UTF-32"
        at(0) == 0xFE && at(1) == 0xFF || at(0) == 0xFF && at(1) == 0xFE -> "UTF-16"
        at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF -> "UTF-8"
        else -> null
    }
}

/** "text/html; charset=EUC-JP" is EUC-JP, when this platform can read it. */
private fun charsetFromContentType(contentType: String): String? {
    val m = CHARSET_IN_TYPE.find(contentType) ?: return null
    return supportedCharset(m.groupValues[1].trim().replace("charset=", ""))
}

private fun supportedCharset(name: String?): String? {
    if (name.isNullOrEmpty()) return null
    val cs = name.trim().replace(QUOTES, "")
    return when {
        known(cs) -> cs
        known(cs.uppercase()) -> cs.uppercase()
        else -> null
    }
}

/**
 * Whether [name] is a character set's own name or one of its aliases, as jsoup asked Java. Ksoup's
 * character sets also take looser spellings (x-mac-roman for x-MacRoman), which jsoup ignored.
 */
/** A character set's aliases: Java's on Android and the desktop, Ksoup's own on iPhone. */
internal expect fun charsetAliases(charset: Charset): Collection<String>

private fun known(name: String): Boolean = runCatching {
    if (!Charsets.isSupported(name)) return@runCatching false
    val charset = Charsets.forName(name)
    charset.name().equals(name, ignoreCase = true) || charsetAliases(charset).any { it.equals(name, ignoreCase = true) }
}.getOrDefault(false)
