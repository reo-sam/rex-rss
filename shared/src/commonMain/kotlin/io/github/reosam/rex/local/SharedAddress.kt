package io.github.reosam.rex.local

private val webAddress = Regex("""https?://[^\s<>"“”«»]+""", RegexOption.IGNORE_CASE)
private val wwwAddress = Regex("""(?<![\p{L}\p{N}@/.-])www\.[^\s<>"“”«»]+""", RegexOption.IGNORE_CASE)

/**
 * The web address in text another app shared: browsers send the address alone or "Title https://…". The
 * first http or https address counts; only when there is none, the first one written from its www. Its
 * fragment is left off (a browser's "copy link to highlight" adds a long one), and so is punctuation that
 * belongs to the sentence around it. Null when the text has no address.
 */
fun addressInSharedText(text: String): String? =
    (webAddress.findAll(text) + wwwAddress.findAll(text))
        .map { withoutSentenceEnd(it.value.substringBefore('#')) }
        .firstOrNull { FeedDiscovery.normalizeAddress(it) != null }

/** [address] without a full stop, comma or quote at its end, or a closing bracket it never opened. */
private fun withoutSentenceEnd(address: String): String {
    var end = address.length
    while (end > 0) {
        val c = address[end - 1]
        val open = when (c) { ')' -> '('; ']' -> '['; '}' -> '{'; else -> null }
        val drop = if (open == null) c in ".,;:!?'’…*|।" else {
            val before = address.substring(0, end)
            before.count { it == c } > before.count { it == open }
        }
        if (!drop) break
        end--
    }
    return address.substring(0, end)
}

/**
 * What two addresses of the same page have in common, for "do you follow this already?": the host without
 * www., the path without its last slash, and the query. http and https count as the same. Null for
 * anything that isn't a web address.
 */
internal fun addressKey(address: String): String? {
    val a = WebAddress.parse(FeedDiscovery.normalizeAddress(address) ?: return null)
    val host = a.authority?.substringAfterLast('@')?.lowercase()?.removePrefix("www.")
        ?.removeSuffix(":80")?.removeSuffix(":443") ?: return null
    return host + a.rawPath.trimEnd('/') + (a.rawQuery?.let { "?$it" } ?: "")
}
