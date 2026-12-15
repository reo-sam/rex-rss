package io.github.reosam.rex.ui

import io.github.reosam.rex.source.normalizeServerUrl

/**
 * True when [url] is plain http:// to an address that isn't private or on Tailscale, so the key and
 * posts would cross the internet unencrypted. Private ranges, Tailscale's 100.64.0.0/10, local names
 * and single-label names (Tailscale MagicDNS short names, home network names) don't warn.
 */
fun needsUnencryptedWarning(url: String): Boolean {
    if (url.isBlank()) return false
    val normalized = normalizeServerUrl(url)
    if (!normalized.startsWith("http://", ignoreCase = true)) return false
    val host = hostOf(normalized) ?: return false
    return !isPrivateOrTailscale(host)
}

internal fun hostOf(url: String): String? {
    val rest = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
    val hostPort = rest.substringAfterLast('@')
    if (hostPort.startsWith("[")) return hostPort.substringAfter('[').substringBefore(']').lowercase()
    return hostPort.substringBefore(':').lowercase().takeIf { it.isNotEmpty() }
}

fun isPrivateOrTailscale(host: String): Boolean {
    val h = host.lowercase().trimEnd('.')
    ipv4(h)?.let { (a, b) ->
        return a == 10 || a == 127 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254) ||
            (a == 100 && b in 64..127) // Tailscale CGNAT range 100.64.0.0/10
    }
    if (h.contains(':')) {
        // IPv6: loopback, unique local (fc00::/7, includes Tailscale's fd7a:115c:a1e0::/48), link local
        return h == "::1" || h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe8") ||
            h.startsWith("fe9") || h.startsWith("fea") || h.startsWith("feb")
    }
    if (h == "localhost" || !h.contains('.')) return true
    val localSuffixes = listOf(".local", ".lan", ".home", ".internal", ".home.arpa", ".ts.net", ".localhost")
    return localSuffixes.any { h.endsWith(it) }
}

private fun ipv4(h: String): Pair<Int, Int>? {
    val parts = h.split('.')
    if (parts.size != 4) return null
    val nums = parts.map { p -> p.toIntOrNull()?.takeIf { it in 0..255 && p.isNotEmpty() } ?: return null }
    return nums[0] to nums[1]
}
