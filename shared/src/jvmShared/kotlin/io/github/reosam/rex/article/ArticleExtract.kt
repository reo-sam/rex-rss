package io.github.reosam.rex.article

import net.dankito.readability4j.extended.Readability4JExtended
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.safety.Cleaner
import org.jsoup.safety.Safelist

// Compiled into both the Android and the desktop app (see shared/build.gradle.kts): Readability4J and
// jsoup are Java libraries, which the common code can't call.

private val articleSafelist: Safelist = Safelist.relaxed()
    .addTags("figure", "figcaption", "picture", "source", "hr", "s", "del", "ins", "mark", "abbr", "time",
        "section", "article", "aside", "header", "footer")
    .addAttributes("img", "srcset", "sizes")
    .addAttributes("source", "srcset", "sizes", "media", "type")
    .addAttributes(":all", "id")
    // A player on the page keeps its address, which the reader turns into a card that opens it elsewhere
    .addTags("iframe").addAttributes("iframe", "src").addProtocols("iframe", "src", "http", "https")
    // Formulas, as the reader keeps them; the reader's own cleaning checks them again
    .addTags(*MATHML_TAGS).addAttributes("math", "xmlns", "display")

actual fun extractArticle(html: String, pageUrl: String): PageArticle? {
    val page = Jsoup.parse(html, pageUrl)
    val leadImage = page.selectFirst("meta[property=og:image], meta[name=twitter:image]")
        ?.absUrl("content")?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

    // Readability changes the document it reads, so it gets its own copy
    val article = Readability4JExtended(pageUrl, html).parse()
    val content = article.articleContent ?: return null
    lazyImagesToSrc(content)
    // KaTeX's drawn copy of each formula, before the classes that mark it are cleaned away
    content.select(".katex-html").remove()

    val dirty = Jsoup.parseBodyFragment(content.outerHtml(), pageUrl)
    val clean = Cleaner(articleSafelist).clean(dirty)
    clean.outputSettings().prettyPrint(false)
    val body = clean.body().html().trim()
    if (body.isEmpty()) return null
    return PageArticle(body, leadImage)
}

/** Images that load only by script keep their address in data-src; the reader runs no script. */
private fun lazyImagesToSrc(article: Element) {
    for (img in article.select("img[data-src]")) {
        if (img.attr("src").isBlank() || img.attr("src").startsWith("data:")) img.attr("src", img.attr("data-src"))
    }
}
