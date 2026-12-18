package io.github.reosam.rex.local

import io.github.reosam.rex.article.MATHML_TAGS
import io.github.reosam.rex.article.srcsetCandidates
import io.github.reosam.rex.article.JsoupCheckedSafelist
import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.safety.Cleaner

/**
 * Cleans a post's HTML the way Miniflux's sanitizer cleans its copy (checked against Miniflux 2.3.6), so
 * the reader gets the same kind of HTML in both modes: the same elements and attributes, no scripts, no
 * styles, no event attributes, no `javascript:` or `data:` links, and iframes only from the video and
 * audio players the reader turns into embed cards. Relative addresses are made absolute against [base],
 * except in-page links (`#fn:1`), which the reader's footnotes need as they are. Rex also keeps
 * `details` and `summary`, which the reader shows natively; Miniflux drops those two. MathML is kept as
 * Miniflux keeps it, with no attributes but the MathML namespace and block or inline display.
 */
internal fun cleanPostHtml(html: String, base: String): String {
    if (html.isBlank()) return ""
    val dirty = Ksoup.parseBodyFragment(html, base)
    dirty.select("script, style, noscript, template, object, embed, applet, form, frame, frameset, svg").remove()
    dirty.select("iframe").forEach { f ->
        val src = absolute(f.attr("src"), base)
        if (!allowedFrame(src)) f.remove() else f.attr("src", src)
    }
    for (el in dirty.select("[src], [href], [poster], [srcset]")) {
        for (name in listOf("src", "poster", "href", "srcset")) {
            if (!el.hasAttr(name)) continue
            val value = el.attr(name)
            val fixed = when {
                name == "srcset" -> srcset(value, base)
                name == "href" && value.trim().startsWith("#") -> value.trim()
                else -> absolute(value, base)
            }
            if (fixed.isEmpty()) el.removeAttr(name) else el.attr(name, fixed)
        }
    }
    // Lazy-loaded images keep their address in data-src; the reader runs no script to swap it in
    for (img in dirty.select("img[data-src]")) {
        if (img.attr("src").isBlank() || img.attr("src").startsWith("data:")) img.attr("src", absolute(img.attr("data-src"), base))
    }
    val clean: Document = Cleaner(safelist).clean(dirty)
    // An image whose only address was a script or data address shows nothing
    clean.select("img:not([src]):not([srcset])").remove()
    for (m in clean.select("math[xmlns]")) if (m.attr("xmlns") != "http://www.w3.org/1998/Math/MathML") m.removeAttr("xmlns")
    for (m in clean.select("math[display]")) if (m.attr("display").lowercase() !in setOf("block", "inline")) m.removeAttr("display")
    clean.select("video, audio").forEach { it.attr("controls", "") }
    clean.select("iframe").forEach { it.attr("sandbox", "allow-scripts allow-same-origin allow-popups"); it.attr("loading", "lazy") }
    clean.outputSettings().prettyPrint(false)
    return clean.body().html().trim()
}

private val safelist: JsoupCheckedSafelist = JsoupCheckedSafelist().apply {
    addTags(
        "a", "abbr", "acronym", "aside", "audio", "b", "blockquote", "br", "caption", "cite", "code", "dd",
        "del", "details", "dfn", "dl", "dt", "em", "figcaption", "figure", "h1", "h2", "h3", "h4", "h5", "h6",
        "hr", "i", "iframe", "img", "ins", "kbd", "li", "ol", "p", "picture", "pre", "q", "rp", "rt", "rtc",
        "ruby", "s", "samp", "small", "source", "strike", "strong", "sub", "summary", "sup", "table", "tbody",
        "td", "tfoot", "th", "thead", "time", "tr", "tt", "u", "ul", "var", "video", "wbr",
    )
    .addAttributes("a", "href", "title", "id", "name")
    .addAttributes("abbr", "title").addAttributes("acronym", "title")
    .addAttributes("audio", "src")
    .addAttributes("dd", "id").addAttributes("dl", "id").addAttributes("dt", "id")
    .addAttributes("h1", "id").addAttributes("h2", "id").addAttributes("h3", "id")
    .addAttributes("h4", "id").addAttributes("h5", "id").addAttributes("h6", "id")
    .addAttributes("iframe", "width", "height", "frameborder", "src", "allowfullscreen")
    .addAttributes("img", "alt", "title", "src", "srcset", "sizes", "width", "height")
    .addAttributes("li", "id").addAttributes("ol", "id", "start", "reversed").addAttributes("ul", "id")
    .addAttributes("p", "id").addAttributes("sup", "id").addAttributes("details", "open")
    .addAttributes("q", "cite")
    .addAttributes("source", "src", "type", "srcset", "sizes", "media")
    .addAttributes("td", "rowspan", "colspan").addAttributes("th", "rowspan", "colspan")
    .addTags(*MATHML_TAGS)
    .addAttributes("math", "xmlns", "display")
    .addAttributes("time", "datetime")
    .addAttributes("video", "poster", "height", "width", "src")
    // Protocols are checked against the address made absolute, as jsoup checked them (LinkCheck.kt)
    checkProtocols("a", "href", "http", "https", "mailto")
    checkProtocols("img", "src", "http", "https")
    checkProtocols("iframe", "src", "https")
    checkProtocols("audio", "src", "http", "https")
    checkProtocols("video", "src", "http", "https")
    checkProtocols("video", "poster", "http", "https")
    checkProtocols("source", "src", "http", "https")
    checkProtocols("q", "cite", "http", "https")
    preserveRelativeLinks(true)
}

/** The embedded players Miniflux keeps (and the reader turns into cards). */
private val frameHosts = setOf(
    "www.youtube.com", "youtube.com", "www.youtube-nocookie.com", "youtube-nocookie.com",
    "player.vimeo.com", "w.soundcloud.com", "open.spotify.com", "bandcamp.com", "player.bilibili.com",
    "www.dailymotion.com", "embed.podcasts.apple.com", "cdn.embedly.com",
)

private fun allowedFrame(src: String): Boolean {
    if (!src.startsWith("https://")) return false
    val host = runCatching { Uri.parse(src).host?.lowercase() }.getOrNull() ?: return false
    return host in frameHosts || host.endsWith(".bandcamp.com")
}

private fun absolute(url: String, base: String): String {
    val u = url.trim()
    if (u.isEmpty() || u.startsWith("#")) return u
    if (u.startsWith("data:", true) || u.startsWith("javascript:", true) || u.startsWith("vbscript:", true)) return ""
    if (u.startsWith("mailto:", true)) return u
    return resolve(u, base)
}

/**
 * A srcset with each address made absolute, parsed as the HTML standard says. Not split at every comma:
 * image addresses can hold commas (Substack's do), and a split there broke every image in such posts.
 */
private fun srcset(value: String, base: String): String =
    srcsetCandidates(value).mapNotNull { c ->
        val url = absolute(c.url, base).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        when {
            c.width != null -> "$url ${c.width}w"
            c.density != null -> "$url ${c.density.toString().removeSuffix(".0")}x"
            else -> url
        }
    }.joinToString(", ")
