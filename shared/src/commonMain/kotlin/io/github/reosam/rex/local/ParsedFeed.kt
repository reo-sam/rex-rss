package io.github.reosam.rex.local

/** Which kind of feed a document was. */
enum class FeedFormat { Rss2, Rss1, Atom, JsonFeed }

/**
 * A feed as Rex read it on this device: no ids yet. [LocalStore] gives each post a stable local id and
 * turns these into the same rows a Miniflux sync writes.
 */
data class ParsedFeed(
    val format: FeedFormat,
    val title: String,
    /** The blog's own site, absolute; empty when the feed names none. */
    val siteUrl: String,
    val entries: List<ParsedEntry>,
)

data class ParsedEntry(
    /**
     * What makes this post the same post next time: `guid:` and its GUID or Atom id, else `link:` and its
     * link, else `hash:` and a hash of its title and date. Unique within one feed.
     */
    val key: String,
    /** Plain text. */
    val title: String,
    /** Absolute; empty when the post has no link. */
    val url: String,
    /** The post's own author, else the feed's; empty when neither is named. */
    val author: String,
    /** Epoch milliseconds: published, else updated; null when the feed gives neither. */
    val published: Long?,
    /** Cleaned HTML: the full content where the feed has it, else the summary. */
    val content: String,
    /** The post's categories or tags as the feed gives them. */
    val tags: List<String> = emptyList(),
)

/** The address answered, but with something that isn't RSS, Atom or a JSON Feed. */
class NotAFeedException(message: String = "not a feed") : Exception(message)

/**
 * Reads RSS 2.0, RSS 1.0 (RDF), Atom or a JSON Feed. [url] is where the document came from, after
 * redirects; relative links are resolved against it (or the feed's own `xml:base`). Throws
 * [NotAFeedException] for anything else, such as a web page.
 */
expect fun parseFeed(body: ByteArray, url: String): ParsedFeed

/** 64-bit FNV-1a of [text], in hex: stable across runs and platforms, for post keys and change checks. */
fun stableHash(text: String): String {
    var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
    for (c in text) {
        h = h xor (c.code.toLong() and 0xff)
        h *= 0x100000001b3L
        h = h xor (c.code.toLong() ushr 8)
        h *= 0x100000001b3L
    }
    return h.toULong().toString(16).padStart(16, '0')
}
