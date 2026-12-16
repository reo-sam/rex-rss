package io.github.reosam.rex.ui

import io.github.reosam.rex.data.ReaderPost

/**
 * Space below the post, in CSS pixels (which equal dp in the WebView), so the floating bar never covers
 * the last lines: the bar is 56 dp tall and sits 12 dp above the bottom.
 */
const val READER_BOTTOM_PADDING_PX = 112

/** Colours for the reader page; taken from the app's colour scheme. */
data class ReaderColors(val background: String, val text: String, val muted: String, val link: String, val rule: String)

val LightReaderColors = ReaderColors("#FBFAF7", "#1B1B1A", "#5F5E59", "#2F5C93", "#E2DFD8")
val DarkReaderColors = ReaderColors("#151514", "#E6E4DF", "#A8A6A0", "#A9C7F0", "#33332F")

/**
 * The reader's stylesheet: readable body size, images at most the screen's width, and wide tables
 * and code scrolling sideways in their own box rather than squeezing the text. No script: the
 * WebView runs with JavaScript off, because post bodies are untrusted HTML.
 */
fun readerCss(c: ReaderColors, text: TextOptions = TextOptions()): String = """
    html { -webkit-text-size-adjust: 100%; }
    body { margin: 0; padding: 20px 18px ${READER_BOTTOM_PADDING_PX}px; background: ${c.background}; color: ${c.text};
           font: ${text.sizePx}px/${text.lineHeight} ${text.fontFamily}; overflow-wrap: break-word; }
    main { max-width: 40em; margin: 0 auto; }
    header { margin-bottom: 1.6em; }
    h1.rex-title { font: 600 1.45em/1.25 system-ui, sans-serif; margin: 0 0 .35em; }
    h1.rex-title a { color: inherit; text-decoration: none; }
    .rex-byline { font: .8em/1.4 system-ui, sans-serif; color: ${c.muted}; }
    h1, h2, h3, h4 { line-height: 1.3; }
    a { color: ${c.link}; }
    img, video, svg, picture, iframe, embed, object { max-width: 100% !important; height: auto; }
    iframe { aspect-ratio: 16 / 9; width: 100%; border: 0; }
    figure { margin: 1.2em 0; }
    figcaption { font-size: .85em; color: ${c.muted}; }
    blockquote { margin: 1.2em 0; padding: 0 0 0 1em; border-left: 3px solid ${c.rule}; color: ${c.muted}; }
    pre { overflow-x: auto; padding: .8em; background: ${c.rule}; font-size: .85em; line-height: 1.45; }
    code { font-size: .9em; }
    table { display: block; overflow-x: auto; max-width: 100%; border-collapse: collapse; margin: 1.2em 0;
            font-size: .95em; }
    th, td { border: 1px solid ${c.rule}; padding: .35em .6em; vertical-align: top; min-width: 4em; }
    hr { border: 0; border-top: 1px solid ${c.rule}; margin: 2em 0; }
    p.rex-continues { margin-top: 2em; }
""".trimIndent()

fun escapeHtml(s: String): String = buildString(s.length) {
    for (ch in s) when (ch) {
        '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;"); '"' -> append("&quot;")
        else -> append(ch)
    }
}

/** The post's title; a link to the original when it has one, so tapping it opens the browser. */
private fun titleHtml(post: ReaderPost): String {
    val title = escapeHtml(post.title.ifBlank { "(untitled)" })
    val url = post.url.trim()
    val safe = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
    return if (safe) """<a class="rex-title-link" href="${escapeHtml(url)}">$title</a>""" else title
}

/** The complete page shown in the reader: title, byline, then the post body as Miniflux stored it. */
fun readerHtml(post: ReaderPost, colors: ReaderColors, byline: String, text: TextOptions = TextOptions()): String = """
    <!DOCTYPE html>
    <html><head><meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <style>${readerCss(colors, text)}</style></head>
    <body><main>
    <header><h1 class="rex-title">${titleHtml(post)}</h1>
    <div class="rex-byline">${escapeHtml(byline)}</div></header>
    <article>
""".trimIndent() + "\n" + post.content + "\n</article></main></body></html>"
