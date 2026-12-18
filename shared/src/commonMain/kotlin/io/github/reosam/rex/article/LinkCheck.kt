package io.github.reosam.rex.article

// Before M6 the reader's allow-lists ran on jsoup, which decides whether a link or picture address may
// stay by making it absolute with java.net.URL and looking at the scheme of the result. Ksoup, which the
// common code uses, makes addresses absolute in a simpler way, so the same check would let different
// addresses through. The functions here make an address absolute the way jsoup 1.24.1 did on the JVM,
// java.net.URL's leniency and quirks included, and check its scheme the way jsoup's Safelist did, so the
// reader keeps and drops exactly what it did before. LinkCheckTest compares them with jsoup itself.

/** An address java.net.URL would not have taken. */
private class BadAddress : Exception()

/** The schemes the JVM's java.net.URL can read. */
private val readableSchemes = setOf("http", "https", "ftp", "file", "jrt", "jmod", "mailto", "jar")

/** Where jsoup itself failed with a NullPointerException (a jar: address with no file). */
private class JsoupFailure : Exception()

/** An address as java.net.URL holds one. [noFile] marks a jar: address Java left without a file. */
private class JavaAddress(
    val scheme: String,
    val host: String?,
    val port: Int,
    val authority: String?,
    val userInfo: String?,
    val path: String,
    val query: String?,
    val ref: String?,
    val noFile: Boolean = false,
) {
    val file: String get() = if (query == null) path else "$path?$query"

    override fun toString(): String = buildString {
        append(scheme).append(':')
        if (!authority.isNullOrEmpty()) append("//").append(authority)
        append(path)
        if (query != null) append('?').append(query)
        if (ref != null) append('#').append(ref)
    }
}

/**
 * [link] made absolute against [base], as jsoup's `absUrl` did: "" when no absolute address can be made,
 * and the link itself when it has a scheme Java can't read (`tel:`, `data:`), unless that scheme is http.
 */
internal fun absoluteLikeJsoup(base: String, link: String): String {
    val b = withoutControls(base)
    val l = withoutControls(link)
    try {
        return resolveAgainst(read(null, b), l).toString()
    } catch (e: JsoupFailure) {
        return ""
    } catch (e: BadAddress) {
        try {
            val alone = read(null, l)
            requireHost(alone)
            return alone.toString()
        } catch (e: BadAddress) {
            return if (startsWithScheme(l) && !hasWebScheme(l)) l else ""
        }
    }
}

/**
 * Whether [value], an attribute of an element whose page is at [base], may stay under an allow-list
 * entry naming [protocols]: what jsoup's Safelist checked. "#" stands for a link to a place in the page.
 */
internal fun allowedProtocol(base: String, value: String, protocols: Collection<String>): Boolean {
    val checked = absoluteLikeJsoup(base, value).ifEmpty { if (hasWebScheme(value)) "" else value }
    for (protocol in protocols) {
        if (protocol == "#") {
            if (inPageLink(checked)) return true
            continue
        }
        val lower = checked.lowercase()
        if (lower.startsWith(protocol) && lower.length > protocol.length && lower[protocol.length] == ':') return true
    }
    return false
}

/** True when [value] starts with "http:" or "https:", in any case. */
internal fun hasWebScheme(value: String): Boolean {
    val colon = value.indexOf(':')
    if (colon <= 0) return false
    val scheme = value.substring(0, colon)
    return scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)
}

/**
 * A "#place" link jsoup accepted: Java's `matches(".*\\s.*")` failed on it. That pattern needs a
 * whitespace character, and its dots don't match line ends, so a value whose only line end is that
 * whitespace (a \n or \r) matches, and one with a line end elsewhere never does.
 */
private fun inPageLink(value: String): Boolean {
    if (!value.startsWith("#")) return false
    val lineEnds = value.count { it == '\n' || it == '\r' || it == '\u0085' || it == '\u2028' || it == '\u2029' }
    val matchesWhitespace = when (lineEnds) {
        0 -> value.any { it in " \t\n\u000B\u000C\r" }
        1 -> value.any { it == '\n' || it == '\r' }
        else -> false
    }
    return !matchesWhitespace
}

private fun withoutControls(s: String): String =
    if (s.none { it < ' ' }) s else s.filter { it >= ' ' }

/** jsoup's `^[a-zA-Z][a-zA-Z0-9+-.]*:`, where `+-.` is the range from '+' to '.', comma included. */
private fun startsWithScheme(s: String): Boolean {
    if (s.isEmpty() || !s[0].isAsciiLetter()) return false
    for (i in 1 until s.length) {
        val c = s[i]
        if (c == ':') return true
        if (!(c.isAsciiLetter() || c in '0'..'9' || c in '+'..'.')) return false
    }
    return false
}

private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'

private fun requireHost(a: JavaAddress) {
    if ((a.scheme == "http" || a.scheme == "https") && a.host.isNullOrEmpty()) throw BadAddress()
}

/** jsoup's resolve(URL, String): Java's resolution, then a leading "/../" or "/./" run taken out. */
private fun resolveAgainst(base: JavaAddress, link: String): JavaAddress {
    val l = if (link.startsWith("?")) base.path + link else link
    val read = read(base, l)
    if (read.noFile) throw JsoupFailure()
    var file = withoutLeadingDotSegments(read.file)
    if (read.ref != null) file += "#" + read.ref
    val resolved = fromParts(read.scheme, read.host ?: "", read.port, file)
    requireHost(resolved)
    return resolved
}

private fun withoutLeadingDotSegments(file: String): String {
    if (!file.startsWith("/")) return file
    var i = 1
    while (true) {
        i += when {
            file.startsWith("../", i) -> 3
            file.startsWith("./", i) -> 2
            else -> break
        }
    }
    return if (i == 1) file else "/" + file.substring(i)
}

/** java.net.URL(protocol, host, port, file): the address put back together from its parts. */
private fun fromParts(scheme: String, host0: String, port: Int, file0: String): JavaAddress {
    val host = if (host0.contains(':') && !host0.startsWith("[")) "[$host0]" else host0
    if (port < -1) throw BadAddress()
    val authority = if (port == -1) host else "$host:$port"
    val hash = file0.indexOf('#')
    val ref = if (hash < 0) null else file0.substring(hash + 1)
    val file = if (hash < 0) file0 else file0.substring(0, hash)
    val q = file.lastIndexOf('?')
    val path = if (q == -1) file else file.substring(0, q)
    val query = if (q == -1) null else file.substring(q + 1)
    if (scheme !in readableSchemes) throw BadAddress()
    checkHost(host)
    if (scheme == "jar" && file.regionMatches(0, "jar:", 0, 4, ignoreCase = true)) throw BadAddress()
    return JavaAddress(scheme, host, port, authority, null, path, query, ref)
}

/** java.net.URL(context, spec) with the JVM's own stream handlers. */
private fun read(context: JavaAddress?, spec0: String): JavaAddress {
    var limit = spec0.length
    while (limit > 0 && spec0[limit - 1] <= ' ') limit--
    var start = 0
    while (start < limit && spec0[start] <= ' ') start++
    if (spec0.regionMatches(start, "url:", 0, 4, ignoreCase = true)) start += 4
    val placeOnly = start < spec0.length && spec0[start] == '#'

    var newScheme: String? = null
    if (!placeOnly) {
        var i = start
        while (i < limit && spec0[i] != '/') {
            if (spec0[i] == ':') {
                val s = spec0.substring(start, i).lowercase()
                if (isSchemeName(s)) {
                    newScheme = s
                    start = i + 1
                }
                break
            }
            i++
        }
    }

    var scheme = newScheme
    var host: String? = null
    var port = -1
    var authority: String? = null
    var userInfo: String? = null
    var path: String? = null
    var query: String? = null
    var ref: String? = null
    var relative = false
    if (context != null && (newScheme == null || newScheme.equals(context.scheme, ignoreCase = true))) {
        if (context.path.startsWith("/")) newScheme = null
        if (newScheme == null) {
            scheme = context.scheme
            authority = context.authority
            userInfo = context.userInfo
            host = context.host
            port = context.port
            path = context.path
            relative = true
        }
    }
    if (scheme == null || scheme !in readableSchemes) throw BadAddress()

    val hash = spec0.indexOf('#', start)
    if (hash >= 0) {
        ref = spec0.substring(hash + 1, limit)
        limit = hash
    }
    if (relative && start == limit) {
        query = context!!.query
        if (ref == null) ref = context.ref
    }

    if (scheme == "jar") return readJar(spec0, start, limit, if (relative) context!!.file else null)
    if (scheme == "mailto") {
        val file = if (start < limit) spec0.substring(start, limit) else ""
        if (file.all { it.isJavaWhitespace() }) throw BadAddress()
        // The mail handler sets the address through the old setter, which drops the #part
        val q = file.lastIndexOf('?')
        return JavaAddress(
            scheme, "", port, null, null,
            if (q == -1) file else file.substring(0, q), if (q == -1) null else file.substring(q + 1), null,
        )
    }
    return readHierarchical(scheme, spec0, start, limit, host, port, authority, userInfo, path, query, ref)
}

/** The JVM's jar: handler: an address inside an archive, "jar:<archive address>!/<entry>". */
private fun readJar(spec: String, start: Int, limit: Int, contextFile: String?): JavaAddress {
    val hash = spec.indexOf('#', limit)
    val placeOnly = hash == start
    var file: String? = null
    var ref: String? = null
    if (hash > -1) {
        ref = spec.substring(hash + 1)
        if (placeOnly) file = contextFile
    }
    val absolute = spec.regionMatches(0, "jar:", 0, 4, ignoreCase = true)
    val part = spec.substring(start, limit)
    if (part.regionMatches(0, "jar:", 0, 4, ignoreCase = true)) throw BadAddress()
    if (absolute) {
        val bang = bangSlash(part)
        if (bang == -1) throw BadAddress()
        read(null, part.substring(0, bang - 1))
        file = part
    } else if (!placeOnly) {
        val ctx = contextFile ?: throw BadAddress()
        val joined = if (part.startsWith("/")) {
            val bang = bangSlash(ctx)
            if (bang == -1) throw BadAddress()
            ctx.substring(0, bang) + part
        } else {
            val slash = ctx.lastIndexOf('/')
            if (slash == -1) throw BadAddress()
            (if (slash < ctx.length - 1) ctx.substring(0, slash + 1) else ctx) + part
        }
        file = jarCanonical(joined, bangSlash(joined))
    }
    if (file == null) return JavaAddress("jar", "", -1, null, null, "", null, ref, noFile = true)
    val q = file.lastIndexOf('?')
    return JavaAddress(
        "jar", "", -1, null, null,
        if (q == -1) file else file.substring(0, q), if (q == -1) null else file.substring(q + 1), ref,
    )
}

/** Where the entry starts in a jar: address: the '/' of its last "!/", or -1. */
private fun bangSlash(s: String): Int {
    var bang = s.length
    while (true) {
        bang = s.lastIndexOf('!', bang)
        if (bang == -1) return -1
        if (bang != s.length - 1 && s[bang + 1] == '/') return bang + 1
        bang--
    }
}

/** The jar: handler's own dot-segment removal, applied to the entry part of [file] from [from]. */
private fun jarCanonical(file0: String, from: Int): String {
    val len = file0.length
    if (from >= len) return file0
    if (from < 0 && len == 0) throw BadAddress()
    if (file0.indexOf("./", maxOf(from, 0)) == -1 && file0[len - 1] != '.') return file0
    if (from < 0) throw BadAddress()
    var file = file0.substring(from)
    while (true) {
        val i = file.indexOf("/../")
        if (i < 0) break
        val before = if (i > 0) file.lastIndexOf('/', i - 1) else -1
        file = if (before >= 0) file.substring(0, before) + file.substring(i + 3) else file.substring(i + 3)
    }
    while (true) {
        val i = file.indexOf("/./")
        if (i < 0) break
        file = file.substring(0, i) + file.substring(i + 2)
    }
    while (file.endsWith("/..")) {
        val i = file.indexOf("/..")
        val before = if (i > 0) file.lastIndexOf('/', i - 1) else -1
        file = if (before >= 0) file.substring(0, before + 1) else file.substring(0, i)
    }
    if (file.endsWith("/.")) file = file.substring(0, file.length - 1)
    return file0.substring(0, from) + file
}

/** URLStreamHandler.parseURL, the reading every handler but mail's uses here. */
private fun readHierarchical(
    scheme: String, spec0: String, start0: Int, limit0: Int,
    host0: String?, port0: Int, authority0: String?, userInfo0: String?, path0: String?, query0: String?, ref: String?,
): JavaAddress {
    var spec = spec0
    var start = start0
    var limit = limit0
    var host = host0
    var port = port0
    var authority = authority0
    var userInfo = userInfo0
    var path = path0
    var query = query0
    var relativePath = false
    var queryOnly = false

    if (start < limit) {
        val q = spec.indexOf('?')
        queryOnly = q == start
        if (q != -1 && q < limit) {
            query = spec.substring(q + 1, limit)
            limit = q
            spec = spec.substring(0, q)
        }
    }

    val uncName = start <= limit - 4 && spec.startsWith("////", start)
    if (!uncName && start <= limit - 2 && spec.startsWith("//", start)) {
        start += 2
        var end = spec.indexOf('/', start)
        if (end < 0 || end > limit) {
            end = spec.indexOf('?', start)
            if (end < 0 || end > limit) end = limit
        }
        val auth = spec.substring(start, end)
        authority = auth
        host = auth
        val at = auth.indexOf('@')
        if (at != -1) {
            if (at != auth.lastIndexOf('@')) {
                userInfo = null
                host = null
            } else {
                userInfo = auth.substring(0, at)
                host = auth.substring(at + 1)
            }
        } else {
            userInfo = null
        }
        if (host != null) {
            if (host.isNotEmpty() && host[0] == '[') {
                val close = host.indexOf(']')
                if (close <= 2) throw BadAddress()
                val whole = host
                host = whole.substring(0, close + 1)
                if (!isIpv6Literal(host.substring(1, close))) throw BadAddress()
                port = -1
                if (whole.length > close + 1) {
                    if (whole[close + 1] != ':') throw BadAddress()
                    if (whole.length > close + 2) port = javaParseInt(whole, close + 2, whole.length)
                }
            } else {
                val colon = host.indexOf(':')
                port = -1
                if (colon >= 0) {
                    if (host.length > colon + 1) port = javaParseInt(host, colon + 1, host.length)
                    host = host.substring(0, colon)
                }
            }
        } else {
            host = ""
        }
        if (port < -1) throw BadAddress()
        start = end
        if (auth.isNotEmpty()) path = ""
    }
    if (host == null) host = ""

    if (start < limit) {
        val tail = spec.substring(start, limit)
        path = when {
            spec[start] == '/' -> tail
            !path.isNullOrEmpty() -> {
                relativePath = true
                val slash = path.lastIndexOf('/')
                if (slash == -1 && authority != null) "/$tail" else path.substring(0, slash + 1) + tail
            }
            else -> if (authority != null) "/$tail" else tail
        }
    } else if (queryOnly && path != null) {
        val slash = path.lastIndexOf('/')
        path = if (slash < 0) "/" else path.substring(0, slash + 1)
    }
    var p = path ?: ""
    if (relativePath) p = javaDotSegments(p)

    checkHost(host)
    if (userInfo != null && userInfo.any { it in USERINFO_BANNED }) throw BadAddress()
    if (authority != null && authority.any { it in AUTHORITY_BANNED }) throw BadAddress()
    return JavaAddress(scheme, host, port, authority, userInfo, p, query, ref)
}

/** The dot-segment removal Java applies to a merged relative path, which differs from RFC 3986's. */
private fun javaDotSegments(path0: String): String {
    var path = path0
    while (true) {
        val i = path.indexOf("/./")
        if (i < 0) break
        path = path.substring(0, i) + path.substring(i + 2)
    }
    var i = 0
    while (true) {
        i = path.indexOf("/../", i)
        if (i < 0) break
        val before = if (i > 0) path.lastIndexOf('/', i - 1) else -1
        if (before >= 0 && path.indexOf("/../", before) != 0) {
            path = path.substring(0, before) + path.substring(i + 3)
            i = 0
        } else {
            i += 3
        }
    }
    while (path.endsWith("/..")) {
        val dots = path.indexOf("/..")
        val before = path.lastIndexOf('/', dots - 1)
        if (before < 0) break
        path = path.substring(0, before + 1)
    }
    if (path.startsWith("./") && path.length > 2) path = path.substring(2)
    if (path.endsWith("/.")) path = path.substring(0, path.length - 1)
    return path
}

/** A scheme name as java.net.URL accepts one: a letter, then letters, digits, '.', '+' or '-'. */
private fun isSchemeName(s: String): Boolean {
    if (s.isEmpty() || !s[0].isLetter()) return false
    for (i in 1 until s.length) {
        val c = s[i]
        if (!c.isLetterOrDigit() && c != '.' && c != '+' && c != '-') return false
    }
    return true
}

/** Java's Character.isWhitespace, which, unlike Kotlin's, leaves out the no-break spaces. */
private fun Char.isJavaWhitespace(): Boolean = when {
    this in '\t'..'\r' || this in '\u001C'..'\u001F' -> true
    this == '\u00A0' || this == '\u2007' || this == '\u202F' -> false
    else -> category == CharCategory.SPACE_SEPARATOR || category == CharCategory.LINE_SEPARATOR ||
        category == CharCategory.PARAGRAPH_SEPARATOR
}

/** Integer.parseInt over part of [s]: a sign, then decimal digits of any script, within Int range. */
private fun javaParseInt(s: String, from: Int, to: Int): Int {
    if (from >= to) throw BadAddress()
    var i = from
    val negative = s[i] == '-'
    if (s[i] == '-' || s[i] == '+') {
        i++
        if (i == to) throw BadAddress()
    }
    var value = 0L
    while (i < to) {
        val d = s[i].digitToIntOrNull() ?: throw BadAddress()
        value = value * 10 + d
        if (value > 2147483648L) throw BadAddress()
        i++
    }
    if (negative) value = -value
    if (value > Int.MAX_VALUE || value < Int.MIN_VALUE) throw BadAddress()
    return value.toInt()
}

private const val CONTROLS = "\u0000\u0001\u0002\u0003\u0004\u0005\u0006\u0007\u0008\u0009\u000A\u000B\u000C\u000D" +
    "\u000E\u000F\u0010\u0011\u0012\u0013\u0014\u0015\u0016\u0017\u0018\u0019\u001A\u001B\u001C\u001D\u001E\u001F\u007F"

/** What Java's early URL checks refuse in a host name (non-ASCII ones are the look-alikes of / : ? @ #). */
private val HOST_BANNED = (CONTROLS + " \"#/:<>?@[\\]^`{|}" +
    "\u2047\u2048\u2049\u2100\u2101\u2105\u2106\u2A74\uFE55\uFE56\uFE5F\uFE6B\uFF03\uFF0F\uFF1A\uFF1F\uFF20").toSet()
private val SCOPE_BANNED = (CONTROLS + "[]/\\#?").toSet()
private val USERINFO_BANNED = (CONTROLS + "#/?@[\\]").toSet()
private val AUTHORITY_BANNED = (CONTROLS + "#/?\\").toSet()

private fun checkHost(host: String) {
    if (host.startsWith("[") && host.endsWith("]")) {
        val inside = host.substring(1, host.length - 1)
        if (!isIpv6Literal(inside)) throw BadAddress()
        val percent = inside.indexOf('%')
        if (percent >= 0 && inside.substring(percent).any { it in SCOPE_BANNED }) throw BadAddress()
    } else if (host.any { it in HOST_BANNED }) {
        throw BadAddress()
    }
}

private fun asciiHex(c: Char): Int = when (c) {
    in '0'..'9' -> c - '0'
    in 'a'..'f' -> c - 'a' + 10
    in 'A'..'F' -> c - 'A' + 10
    else -> -1
}

/** Whether Java reads [s] (what's inside the brackets) as an IPv6 address, a %scope allowed after it. */
private fun isIpv6Literal(s: String): Boolean {
    if (s.length < 2) return false
    val percent = s.indexOf('%')
    if (percent == s.length - 1) return false
    val end = if (percent != -1) percent else s.length
    var i = 0
    var filled = 0 // bytes of the 16 written so far
    var gapAt = -1
    if (s[0] == ':') {
        i = 1
        if (s[1] != ':') return false
    }
    var token = i
    var sawDigit = false
    var group = 0
    while (i < end) {
        val c = s[i++]
        val d = asciiHex(c)
        if (d != -1) {
            group = (group shl 4) or d
            if (group > 0xffff) return false
            sawDigit = true
            continue
        }
        if (c == ':') {
            token = i
            if (!sawDigit) {
                if (gapAt != -1) return false
                gapAt = filled
                continue
            } else if (i == end) {
                return false
            }
            if (filled + 2 > 16) return false
            filled += 2
            sawDigit = false
            group = 0
            continue
        }
        if (c == '.' && filled + 4 <= 16) {
            val v4 = s.substring(token, end)
            if (v4.count { it == '.' } != 3 || !isIpv4Literal(v4)) return false
            filled += 4
            sawDigit = false
            break
        }
        return false
    }
    if (sawDigit) {
        if (filled + 2 > 16) return false
        filled += 2
    }
    if (gapAt != -1) {
        if (filled == 16) return false
        filled = 16
    }
    return filled == 16
}

/** Java's reading of a dotted IPv4 address, short forms (1.2.3, 1.2, 1) included. */
private fun isIpv4Literal(s: String): Boolean {
    if (s.isEmpty() || s.length > 15) return false
    var value = 0L
    var parts = 0
    var newPart = true
    for (c in s) {
        if (c == '.') {
            if (newPart || value > 0xff || parts == 3) return false
            parts++
            value = 0
            newPart = true
        } else {
            if (c !in '0'..'9') return false
            value = value * 10 + (c - '0')
            newPart = false
        }
    }
    return !newPart && value < (1L shl ((4 - parts) * 8))
}
