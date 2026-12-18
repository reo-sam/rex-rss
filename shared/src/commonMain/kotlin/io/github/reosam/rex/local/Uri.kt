package io.github.reosam.rex.local

/** A web address that doesn't follow the rules [Uri] reads by. */
internal class UriSyntaxException(message: String, val input: String, val index: Int) :
    IllegalArgumentException("$message at index $index: $input")

/**
 * A web address read the way Rex read them on Android and the desktop before M6, with java.net.URI: RFC
 * 2396 with RFC 2732's bracketed IPv6 hosts, visible non-ASCII characters allowed as they are, an empty
 * authority allowed before a path, and an authority that isn't host and port kept as a registry name with
 * no host. Resolving one address against another follows URI.resolve too, quirks included (an empty
 * reference gives the base's directory, and only a resolved relative path has its dot segments removed).
 * UriTest checks it against java.net.URI.
 */
internal class Uri private constructor(
    val scheme: String?,
    private val opaquePart: String?,
    val authority: String?,
    val userInfo: String?,
    val host: String?,
    val port: Int,
    /** The path as written, escapes and all; null for an opaque address such as mailto:someone. */
    val rawPath: String?,
    val rawQuery: String?,
    val fragment: String?,
    private val written: String?,
) {
    val isOpaque: Boolean get() = rawPath == null
    val isAbsolute: Boolean get() = scheme != null

    /** The path with its %-escapes decoded as UTF-8. */
    val path: String? get() = rawPath?.let(::decodeEscapes)

    /** This address with [reference] resolved against it. */
    fun resolve(reference: String): Uri = resolve(parse(reference))

    fun resolve(child: Uri): Uri {
        if (child.isOpaque || isOpaque) return child
        if (child.scheme == null && child.authority == null && child.rawPath!!.isEmpty() && child.fragment != null &&
            child.rawQuery == null
        ) {
            if (fragment != null && child.fragment == fragment) return this
            return Uri(scheme, null, authority, userInfo, host, port, rawPath, rawQuery, child.fragment, null)
        }
        if (child.scheme != null) return child
        if (child.authority != null) {
            return Uri(scheme, null, child.authority, child.userInfo, child.host, child.port, child.rawPath,
                child.rawQuery, child.fragment, null)
        }
        val cp = child.rawPath!!
        val path = if (cp.startsWith('/')) cp else mergePaths(rawPath!!, cp, isAbsolute)
        return Uri(scheme, null, authority, userInfo, host, port, path, child.rawQuery, child.fragment, null)
    }

    override fun toString(): String {
        written?.let { return it }
        return buildString {
            if (scheme != null) append(scheme).append(':')
            if (opaquePart != null) {
                append(opaquePart)
            } else {
                if (host != null) {
                    append("//")
                    if (userInfo != null) append(userInfo).append('@')
                    val brackets = ':' in host && !host.startsWith("[") && !host.endsWith("]")
                    if (brackets) append('[')
                    append(host)
                    if (brackets) append(']')
                    if (port != -1) append(':').append(port)
                } else if (authority != null) {
                    append("//").append(authority)
                }
                if (rawPath != null) append(rawPath)
                if (rawQuery != null) append('?').append(rawQuery)
            }
            if (fragment != null) append('#').append(fragment)
        }
    }

    companion object {
        /** [text] read as an address; throws [UriSyntaxException] when it breaks the rules. */
        fun parse(text: String): Uri = Reader(text).read()

        fun parseOrNull(text: String): Uri? = try { parse(text) } catch (e: UriSyntaxException) { null }
    }

    private class Reader(private val s: String) {
        private val n = s.length
        private var scheme: String? = null
        private var opaquePart: String? = null
        private var authority: String? = null
        private var userInfo: String? = null
        private var host: String? = null
        private var port = -1
        private var path: String? = null
        private var query: String? = null
        private var fragment: String? = null
        private var ipv6Bytes = 0

        fun read(): Uri {
            var p = 0
            var colon = -1
            for (i in 0 until n) {
                val c = s[i]
                if (c == '/' || c == '?' || c == '#') break
                if (c == ':') { colon = i; break }
            }
            if (colon >= 0) {
                if (colon == 0) fail("Expected scheme name", 0)
                if (!ALPHA.has(s[0])) fail("Illegal character in scheme name", 0)
                check(1, colon, SCHEME, "scheme name")
                scheme = s.substring(0, colon)
                p = colon + 1
                if (at(p, '/')) {
                    p = hierarchical(p)
                } else {
                    val q = indexOf("#", p, n)
                    if (q <= p) fail("Expected scheme-specific part", p)
                    check(p, q, URIC, "opaque part")
                    opaquePart = s.substring(p, q)
                    p = q
                }
            } else {
                p = hierarchical(0)
            }
            if (at(p, '#')) {
                check(p + 1, n, URIC, "fragment")
                fragment = s.substring(p + 1)
                p = n
            }
            if (p < n) fail("Expected end of URI", p)
            return Uri(scheme, opaquePart, authority, userInfo, host, port, path, query, fragment, s)
        }

        private fun hierarchical(start: Int): Int {
            var p = start
            if (at(p, '/') && at(p + 1, '/')) {
                p += 2
                val q = indexOf("/?#", p, n)
                if (q > p) p = authority(p, q)
                // An empty authority is allowed before a path, query or fragment
                else if (q >= n) fail("Expected authority", p)
            }
            var q = indexOf("?#", p, n)
            check(p, q, PATH, "path")
            path = s.substring(p, q)
            p = q
            if (at(p, '?')) {
                p++
                q = indexOf("#", p, n)
                check(p, q, URIC, "query")
                query = s.substring(p, q)
                p = q
            }
            return p
        }

        private fun authority(start: Int, end: Int): Int {
            // A ']' after the first character lets '%' stand bare, for an IPv6 scope
            val serverClass = if (indexOf("]", start, end) > start) SERVER_PERCENT else SERVER
            val serverChars = scan(start, end, serverClass) == end
            val regChars = scan(start, end, REG_NAME) == end
            if (regChars && !serverChars) {
                authority = s.substring(start, end)
                return end
            }
            var q = start
            var error: UriSyntaxException? = null
            if (serverChars) {
                try {
                    q = server(start, end, lenient = regChars)
                    if (q < end) {
                        if (regChars) { forgetServer(); q = start } else fail("Expected end of authority", q)
                    } else {
                        authority = s.substring(start, end)
                    }
                } catch (e: UriSyntaxException) {
                    forgetServer()
                    error = e
                    q = start
                }
            }
            if (q < end) {
                when {
                    regChars -> authority = s.substring(start, end)
                    error != null -> throw error
                    else -> fail("Illegal character in authority", q)
                }
            }
            return end
        }

        private fun forgetServer() {
            userInfo = null
            host = null
            port = -1
        }

        private fun server(start: Int, end: Int, lenient: Boolean): Int {
            var p = start
            val atSign = indexOf("@", p, end)
            if (atSign < end) {
                check(p, atSign, USERINFO, "user info")
                userInfo = s.substring(p, atSign)
                p = atSign + 1
            }
            if (at(p, '[')) {
                p++
                val close = indexOf("]", p, end)
                if (close > p && at(close, ']')) {
                    val percent = indexOf("%", p, close)
                    if (percent > p) {
                        ipv6(p, percent)
                        if (percent + 1 == close) fail("Expected scope id", percent)
                        check(percent + 1, close, SCOPE_ID, "scope id")
                    } else {
                        ipv6(p, close)
                    }
                    host = s.substring(p - 1, close + 1)
                    p = close + 1
                } else {
                    fail("Expected closing bracket for IPv6 address", close)
                }
            } else {
                var q = ipv4Host(p, end)
                if (q <= p) q = hostname(p, end, lenient)
                p = q
            }
            if (at(p, ':')) {
                p++
                val q = indexOf("/", p, end)
                if (q > p) {
                    check(p, q, DIGIT, "port number")
                    port = s.substring(p, q).toIntOrNull() ?: fail("Malformed port number", p)
                    p = q
                }
            } else if (p < end && lenient) {
                return p
            }
            if (p < end) fail("Expected port number", p)
            return p
        }

        /** The end of a dotted IPv4 host at [start], setting [host]; -1 when there is none. */
        private fun ipv4Host(start: Int, end: Int): Int {
            val p = try { ipv4(start, end, strict = false) } catch (e: UriSyntaxException) { return -1 }
            if (p == -1) return -1
            if (p > start && p < end && s[p] != ':') return -1
            if (p > start) host = s.substring(start, p)
            return p
        }

        private fun ipv4(start: Int, end: Int, strict: Boolean): Int {
            val run = scan(start, end, DIGIT_DOT)
            if (run <= start || (strict && run != end)) return -1
            var p = start
            var failedAt = start
            for (part in 0 until 4) {
                if (part > 0) {
                    if (!at(p, '.') || p >= run) { failedAt = p; break }
                    p++
                }
                val q = ipv4Byte(p, run)
                if (q <= p) { failedAt = q; break }
                p = q
                if (part == 3) {
                    if (p < run) { failedAt = p; break }
                    return p
                }
            }
            if (strict) fail("Malformed IPv4 address", failedAt)
            return -1
        }

        /** The end of a number from 0 to 255 at [start] (any number of leading zeros), or [start]. */
        private fun ipv4Byte(start: Int, end: Int): Int {
            val q = scan(start, end, DIGIT)
            if (q <= start) return q
            var i = start
            while (i < q && s[i] == '0') i++
            val significant = q - i
            return when {
                significant < 3 -> q
                significant > 3 -> start
                s.substring(i, q).toInt() > 255 -> start
                else -> q
            }
        }

        private fun hostname(start: Int, end: Int, lenient: Boolean): Int {
            var p = start
            var lastLabel = -1
            while (true) {
                var q = scan(p, end, ALPHANUM)
                if (q <= p) break
                lastLabel = p
                p = q
                q = scan(p, end, ALPHANUM_DASH)
                if (q > p) {
                    if (s[q - 1] == '-') fail("Illegal character in hostname", q - 1)
                    p = q
                }
                if (!at(p, '.')) break
                p++
                if (p >= end) break
            }
            if (p < end && !at(p, ':')) {
                if (lenient) return p
                fail("Illegal character in hostname", p)
            }
            if (lastLabel < 0) fail("Expected hostname", start)
            if (lastLabel > start && !ALPHA.has(s[lastLabel])) fail("Illegal character in hostname", lastLabel)
            host = s.substring(start, p)
            return p
        }

        private fun ipv6(start: Int, end: Int): Int {
            var p = start
            var compressed = false
            val q = hexGroups(p, end)
            if (q > p) {
                p = q
                if (at(p, "::")) {
                    compressed = true
                    p = afterDoubleColon(p + 2, end)
                } else if (at(p, ':')) {
                    p = strictIpv4(p + 1, end, "IPv4 address")
                    ipv6Bytes += 4
                }
            } else if (at(p, "::")) {
                compressed = true
                p = afterDoubleColon(p + 2, end)
            }
            if (p < end) fail("Malformed IPv6 address", start)
            if (ipv6Bytes > 16) fail("IPv6 address too long", start)
            if (!compressed && ipv6Bytes < 16) fail("IPv6 address too short", start)
            if (compressed && ipv6Bytes == 16) fail("Malformed IPv6 address", start)
            return p
        }

        private fun afterDoubleColon(start: Int, end: Int): Int {
            if (start == end) return start
            val q = hexGroups(start, end)
            if (q > start) {
                if (at(q, ':')) {
                    val r = strictIpv4(q + 1, end, "hex digits or IPv4 address")
                    ipv6Bytes += 4
                    return r
                }
                return q
            }
            val r = strictIpv4(start, end, "hex digits or IPv4 address")
            ipv6Bytes += 4
            return r
        }

        private fun strictIpv4(start: Int, end: Int, expected: String): Int {
            val p = ipv4(start, end, strict = true)
            if (p <= start) fail("Expected $expected", start)
            return p
        }

        /** Hex groups joined by single colons from [start]; -1 when none, or when an IPv4 part starts there. */
        private fun hexGroups(start: Int, end: Int): Int {
            var q = scan(start, end, HEX)
            if (q <= start) return -1
            if (at(q, '.')) return -1
            if (q > start + 4) fail("IPv6 hexadecimal digit sequence too long", start)
            ipv6Bytes += 2
            var p = q
            while (p < end) {
                if (!at(p, ':') || at(p + 1, ':')) break
                p++
                q = scan(p, end, HEX)
                if (q <= p) fail("Expected digits for an IPv6 address", p)
                if (at(q, '.')) { p--; break }
                if (q > p + 4) fail("IPv6 hexadecimal digit sequence too long", p)
                ipv6Bytes += 2
                p = q
            }
            return p
        }

        // --- Scanning ---

        private fun at(i: Int, c: Char) = i < n && i >= 0 && s[i] == c
        private fun at(i: Int, text: String) = i >= 0 && s.startsWith(text, i)

        /** The first index in [start, end) holding one of [chars], or [end]. */
        private fun indexOf(chars: String, start: Int, end: Int): Int {
            var p = start
            while (p < end && s[p] !in chars) p++
            return p
        }

        /** How far from [start] the text keeps to [cls], %-escapes and visible non-ASCII included where allowed. */
        private fun scan(start: Int, end: Int, cls: CharClass): Int {
            var p = start
            while (p < end) {
                val c = s[p]
                if (cls.has(c)) { p++; continue }
                if (!cls.escapes) break
                if (c == '%') {
                    if (p + 3 <= end && HEX.has(s[p + 1]) && HEX.has(s[p + 2])) { p += 3; continue }
                    fail("Malformed escape pair", p)
                }
                if (c.code > 128 && !c.isSpaceChar() && !c.isIsoControl()) { p++; continue }
                break
            }
            return p
        }

        private fun check(start: Int, end: Int, cls: CharClass, what: String) {
            val p = scan(start, end, cls)
            if (p < end) fail("Illegal character in $what", p)
        }

        private fun fail(message: String, index: Int): Nothing = throw UriSyntaxException(message, s, index)
    }
}

/** [base]'s directory with [child] after it, dot segments removed. */
private fun mergePaths(base: String, child: String, absolute: Boolean): String {
    val slash = base.lastIndexOf('/')
    val merged = when {
        child.isEmpty() -> if (slash >= 0) base.substring(0, slash + 1) else ""
        slash >= 0 || !absolute -> base.substring(0, slash + 1) + child
        else -> "/$child"
    }
    return normalizePath(merged)
}

/**
 * [path] with "." segments removed, each ".." taken off with the segment before it (a leading ".." stays),
 * runs of slashes made one, and "./" put in front of a relative path whose first segment would otherwise
 * read as a scheme.
 */
private fun normalizePath(path: String): String {
    val absolute = path.startsWith('/')
    class Segment(val text: String, val slashAfter: Boolean) { var kept = true }
    val segments = ArrayList<Segment>()
    var p = 0
    while (p < path.length && path[p] == '/') p++
    while (p < path.length) {
        val end = path.indexOf('/', p).let { if (it < 0) path.length else it }
        segments += Segment(path.substring(p, end), end < path.length)
        p = end
        while (p < path.length && path[p] == '/') p++
    }
    for ((i, seg) in segments.withIndex()) {
        when (seg.text) {
            "." -> seg.kept = false
            ".." -> {
                val before = (i - 1 downTo 0).firstOrNull { segments[it].kept }
                if (before != null && segments[before].text != "..") {
                    seg.kept = false
                    segments[before].kept = false
                }
            }
        }
    }
    val first = segments.indexOfFirst { it.kept }
    val dotFirst = !absolute && first > 0 && ':' in segments[first].text
    return buildString {
        if (absolute) append('/')
        if (dotFirst) append("./")
        for (seg in segments) if (seg.kept) {
            append(seg.text)
            if (seg.slashAfter) append('/')
        }
    }
}

/** [s] with %-escapes decoded as UTF-8 (bad sequences become U+FFFD); a '%' between brackets stays. */
private fun decodeEscapes(s: String): String {
    if ('%' !in s) return s
    val out = StringBuilder(s.length)
    var brackets = false
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '[') brackets = true else if (brackets && c == ']') brackets = false
        if (c != '%' || brackets) {
            out.append(c)
            i++
            continue
        }
        val bytes = ArrayList<Byte>()
        while (i + 2 < s.length && s[i] == '%') {
            bytes += ((hexValue(s[i + 1]) shl 4) or hexValue(s[i + 2])).toByte()
            i += 3
        }
        out.append(bytes.toByteArray().decodeToString())
    }
    return out.toString()
}

private fun hexValue(c: Char): Int = when (c) {
    in '0'..'9' -> c - '0'
    in 'a'..'f' -> c - 'a' + 10
    in 'A'..'F' -> c - 'A' + 10
    else -> 0
}

/**
 * A form-encoded query part decoded as java.net.URLDecoder did: '+' is a space, runs of %XX are UTF-8.
 * Throws IllegalArgumentException on a broken escape.
 */
internal fun decodeQueryPart(s: String): String {
    if ('+' !in s && '%' !in s) return s
    val out = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        when (val c = s[i]) {
            '+' -> { out.append(' '); i++ }
            '%' -> {
                val bytes = ArrayList<Byte>()
                var cur = c
                while (i + 2 < s.length && cur == '%') {
                    val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                        ?: throw IllegalArgumentException("Illegal hex characters in escape (%) pattern")
                    if (v < 0) throw IllegalArgumentException("Illegal hex characters in escape (%) pattern")
                    bytes += v.toByte()
                    i += 3
                    if (i < s.length) cur = s[i]
                }
                if (i < s.length && cur == '%') throw IllegalArgumentException("Incomplete trailing escape (%) pattern")
                out.append(bytes.toByteArray().decodeToString())
            }
            else -> { out.append(c); i++ }
        }
    }
    return out.toString()
}

private fun Char.isSpaceChar() = category == CharCategory.SPACE_SEPARATOR ||
    category == CharCategory.LINE_SEPARATOR || category == CharCategory.PARAGRAPH_SEPARATOR

private fun Char.isIsoControl() = code <= 0x1f || code in 0x7f..0x9f

/** ASCII characters allowed in one part of an address, and whether %-escapes and visible non-ASCII are too. */
private class CharClass(chars: String, val escapes: Boolean = false) {
    private val allowed = BooleanArray(128).also { a -> for (c in chars) a[c.code] = true }
    fun has(c: Char) = c.code in 1..127 && allowed[c.code]
}

private const val DIGITS = "0123456789"
private const val LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
private const val UNRESERVED_CHARS = "$LETTERS$DIGITS-_.!~*'()"
private val DIGIT = CharClass(DIGITS)
private val DIGIT_DOT = CharClass("$DIGITS.")
private val ALPHA = CharClass(LETTERS)
private val ALPHANUM = CharClass(LETTERS + DIGITS)
private val ALPHANUM_DASH = CharClass("$LETTERS$DIGITS-")
private val HEX = CharClass("${DIGITS}ABCDEFabcdef")
private val SCHEME = CharClass("$LETTERS$DIGITS+-.")
private val SCOPE_ID = CharClass("$LETTERS${DIGITS}_.")
private val URIC = CharClass("$UNRESERVED_CHARS;/?:@&=+$,[]", escapes = true)
private val PATH = CharClass("$UNRESERVED_CHARS:@&=+$,;/", escapes = true)
private val USERINFO = CharClass("$UNRESERVED_CHARS;:&=+$,", escapes = true)
private val REG_NAME = CharClass("$UNRESERVED_CHARS$,;:@&=+", escapes = true)
private val SERVER = CharClass("$UNRESERVED_CHARS;:&=+$,-.:@[]", escapes = true)
private val SERVER_PERCENT = CharClass("$UNRESERVED_CHARS;:&=+$,-.:@[]%", escapes = true)
