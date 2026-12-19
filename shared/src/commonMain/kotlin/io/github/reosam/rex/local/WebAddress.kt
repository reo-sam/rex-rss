package io.github.reosam.rex.local

/**
 * A web address split into its five parts as RFC 3986 reads them (appendix B): scheme, authority, path,
 * query and fragment, each as written, with nothing decoded. Making one address absolute against another
 * follows the RFC's own algorithm (section 5.2), which browsers follow too, and WebAddressTest checks it
 * against the RFC's examples.
 *
 * This replaces a copy of java.net.URI and java.net.URL made for M6, quirks included: the reader keeps
 * the same links, except for broken addresses, which Java rejected and Rex now reads as a browser would.
 */
internal class WebAddress private constructor(
    /** "https", as written; null for a relative address. */
    val scheme: String?,
    /** "user@host:8080", or null when there is no "//". */
    val authority: String?,
    /** The path as written, %-escapes and all; never null, may be empty. */
    val rawPath: String,
    val rawQuery: String?,
    val fragment: String?,
) {
    val isAbsolute: Boolean get() = scheme != null

    /** The host, without user information or port; "[::1]" keeps its brackets. Null when there is none. */
    val host: String?
        get() {
            val a = authority ?: return null
            val hostPort = a.substringAfterLast('@')
            val host = if (hostPort.startsWith('[')) {
                if (']' in hostPort) hostPort.substringBefore(']') + "]" else ""
            } else {
                hostPort.substringBefore(':')
            }
            return host.ifEmpty { null }
        }

    /** The path with its %-escapes decoded as UTF-8. */
    val path: String get() = decodeEscapes(rawPath)

    /** [reference] made absolute against this address (RFC 3986, 5.2.2). */
    fun resolve(reference: String): WebAddress = resolve(parse(reference))

    fun resolve(r: WebAddress): WebAddress {
        if (r.scheme != null) {
            return WebAddress(r.scheme, r.authority, removeDotSegments(r.rawPath), r.rawQuery, r.fragment)
        }
        if (r.authority != null) {
            return WebAddress(scheme, r.authority, removeDotSegments(r.rawPath), r.rawQuery, r.fragment)
        }
        if (r.rawPath.isEmpty()) {
            return WebAddress(scheme, authority, rawPath, r.rawQuery ?: rawQuery, r.fragment)
        }
        val path = if (r.rawPath.startsWith('/')) r.rawPath else merge(r.rawPath)
        return WebAddress(scheme, authority, removeDotSegments(path), r.rawQuery, r.fragment)
    }

    /** RFC 3986, 5.2.3: the reference's path after this address's directory. */
    private fun merge(refPath: String): String =
        if (authority != null && rawPath.isEmpty()) "/$refPath"
        else rawPath.substringBeforeLast('/', missingDelimiterValue = "").let { if ('/' in rawPath) "$it/$refPath" else refPath }

    /** RFC 3986, 5.3. */
    override fun toString(): String = buildString {
        if (scheme != null) append(scheme).append(':')
        if (authority != null) append("//").append(authority)
        append(rawPath)
        if (rawQuery != null) append('?').append(rawQuery)
        if (fragment != null) append('#').append(fragment)
    }

    companion object {
        private val parts = Regex("""^(([^:/?#]+):)?(//([^/?#]*))?([^?#]*)(\?([^#]*))?(#(.*))?$""", RegexOption.DOT_MATCHES_ALL)
        private val schemeName = Regex("[A-Za-z][A-Za-z0-9+.-]*")

        /**
         * [text] read as an address. As a browser does, tabs and line breaks anywhere are dropped, and
         * spaces and control characters at either end; a scheme that isn't a valid scheme name (such as
         * "a b:c") makes the whole text a relative path.
         */
        fun parse(text: String): WebAddress {
            val t = text.filterNot { it == '\t' || it == '\n' || it == '\r' }.trim { it <= ' ' }
            val m = parts.matchEntire(t) ?: return WebAddress(null, null, t, null, null)
            val g = m.groupValues
            val scheme = g[2].takeIf { m.groups[2] != null }
            if (scheme != null && !schemeName.matches(scheme)) {
                // "a b:c" isn't a scheme: read it as a path, keeping its query and fragment
                return parse("./$t").let { WebAddress(null, null, it.rawPath.removePrefix("./"), it.rawQuery, it.fragment) }
            }
            return WebAddress(
                scheme = scheme,
                authority = g[4].takeIf { m.groups[3] != null },
                rawPath = g[5],
                rawQuery = g[7].takeIf { m.groups[6] != null },
                fragment = g[9].takeIf { m.groups[8] != null },
            )
        }

        /** [reference] made absolute against [base], or null when [base] isn't an absolute address. */
        fun resolve(base: String, reference: String): String? {
            val b = parse(base)
            if (!b.isAbsolute) return null
            return b.resolve(reference).toString()
        }

        /** The scheme of [value] once made absolute against [base], in lower case; null when there is none. */
        fun schemeOf(base: String, value: String): String? {
            val v = parse(value)
            if (v.isAbsolute) return v.scheme!!.lowercase()
            val b = parse(base)
            return if (b.isAbsolute) b.scheme!!.lowercase() else null
        }
    }
}

/** RFC 3986, 5.2.4: "." and ".." taken out of a path. */
private fun removeDotSegments(path: String): String {
    if (!path.contains('.')) return path
    var input = path
    val output = StringBuilder()
    while (input.isNotEmpty()) {
        when {
            input.startsWith("../") -> input = input.substring(3)
            input.startsWith("./") -> input = input.substring(2)
            input.startsWith("/./") -> input = input.substring(2)
            input == "/." -> input = "/"
            input.startsWith("/../") || input == "/.." -> {
                input = if (input == "/..") "/" else input.substring(3)
                val cut = output.lastIndexOf("/")
                output.setLength(if (cut < 0) 0 else cut)
            }
            input == "." || input == ".." -> input = ""
            else -> {
                val start = if (input.startsWith('/')) 1 else 0
                val end = input.indexOf('/', start).let { if (it < 0) input.length else it }
                output.append(input, 0, end)
                input = input.substring(end)
            }
        }
    }
    return output.toString()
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
        if (c != '%' || brackets || i + 2 >= s.length) {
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
 * A form-encoded query part decoded: '+' is a space, runs of %XX are UTF-8. Throws
 * IllegalArgumentException on a broken escape.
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
