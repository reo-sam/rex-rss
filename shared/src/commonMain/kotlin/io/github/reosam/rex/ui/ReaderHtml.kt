package io.github.reosam.rex.ui

import io.github.reosam.rex.data.ReaderPost

/**
 * Space below the post, in CSS pixels (which equal dp in the WebView), so the floating bar never covers
 * the last lines: the bar is 56 dp tall and sits 12 dp above the bottom.
 */
const val READER_BOTTOM_PADDING_PX = 112

/** The page's padding above the title and at each side, in CSS pixels. */
const val READER_TOP_PADDING_PX = 20
const val READER_SIDE_PADDING_PX = 18

/** Colours for the reader page; each theme's are in its [RexPalette]. */
data class ReaderColors(val background: String, val text: String, val muted: String, val link: String, val rule: String)

val LightReaderColors: ReaderColors get() = LightPalette.reader
val DarkReaderColors: ReaderColors get() = DarkPalette.reader

/**
 * Where the reader's web view finds the bundled fonts. The page's base address is the post's own,
 * so `file://` is out of reach; on Android a `WebViewAssetLoader` answers this host from the app's
 * assets. Elsewhere nothing answers and the font lists fall back to the system's fonts.
 */
const val FONT_BASE_URL = "https://appassets.androidplatform.net/assets/fonts/"

/** One file of a bundled font: a script's worth of glyphs (Latin, Latin Extended or Greek) in one style. */
private data class FontFace(val family: String, val file: String, val style: String, val unicodeRange: String)

/**
 * The bundled fonts, from the Fontsource packages (SIL OFL 1.1): compressed WOFF2 with only the weight
 * axis, cut to Latin, Latin Extended and, where the font has it, Greek. The browser loads a file only when
 * a post uses its characters; anything else, maths operators and other scripts included, falls back to
 * the phone's fonts character by character. Regenerate with `tools/fonts/pick_fonts.py`.
 */
private val FONT_FACES = listOf(
    FontFace("Literata", "literata-greek-wght-normal.woff2", "normal", "U+0370-0377,U+037A-037F,U+0384-038A,U+038C,U+038E-03A1,U+03A3-03FF"),
    FontFace("Literata", "literata-latin-ext-wght-normal.woff2", "normal", "U+0100-02BA,U+02BD-02C5,U+02C7-02CC,U+02CE-02D7,U+02DD-02FF,U+0304,U+0308,U+0329,U+1D00-1DBF,U+1E00-1E9F,U+1EF2-1EFF,U+2020,U+20A0-20AB,U+20AD-20C0,U+2113,U+2C60-2C7F,U+A720-A7FF"),
    FontFace("Literata", "literata-latin-wght-normal.woff2", "normal", "U+0000-00FF,U+0131,U+0152-0153,U+02BB-02BC,U+02C6,U+02DA,U+02DC,U+0304,U+0308,U+0329,U+2000-206F,U+20AC,U+2122,U+2191,U+2193,U+2212,U+2215,U+FEFF,U+FFFD"),
    FontFace("Literata", "literata-greek-wght-italic.woff2", "italic", "U+0370-0377,U+037A-037F,U+0384-038A,U+038C,U+038E-03A1,U+03A3-03FF"),
    FontFace("Literata", "literata-latin-ext-wght-italic.woff2", "italic", "U+0100-02BA,U+02BD-02C5,U+02C7-02CC,U+02CE-02D7,U+02DD-02FF,U+0304,U+0308,U+0329,U+1D00-1DBF,U+1E00-1E9F,U+1EF2-1EFF,U+2020,U+20A0-20AB,U+20AD-20C0,U+2113,U+2C60-2C7F,U+A720-A7FF"),
    FontFace("Literata", "literata-latin-wght-italic.woff2", "italic", "U+0000-00FF,U+0131,U+0152-0153,U+02BB-02BC,U+02C6,U+02DA,U+02DC,U+0304,U+0308,U+0329,U+2000-206F,U+20AC,U+2122,U+2191,U+2193,U+2212,U+2215,U+FEFF,U+FFFD"),
    FontFace("Source Sans 3", "source-sans-3-greek-wght-normal.woff2", "normal", "U+0370-0377,U+037A-037F,U+0384-038A,U+038C,U+038E-03A1,U+03A3-03FF"),
    FontFace("Source Sans 3", "source-sans-3-latin-ext-wght-normal.woff2", "normal", "U+0100-02BA,U+02BD-02C5,U+02C7-02CC,U+02CE-02D7,U+02DD-02FF,U+0304,U+0308,U+0329,U+1D00-1DBF,U+1E00-1E9F,U+1EF2-1EFF,U+2020,U+20A0-20AB,U+20AD-20C4,U+2113,U+2C60-2C7F,U+A720-A7FF"),
    FontFace("Source Sans 3", "source-sans-3-latin-wght-normal.woff2", "normal", "U+0000-00FF,U+0131,U+0152-0153,U+02BB-02BC,U+02C6,U+02DA,U+02DC,U+0304,U+0308,U+0329,U+2000-206F,U+20AC,U+2122,U+2191,U+2193,U+2212,U+2215,U+FEFF,U+FFFD"),
    FontFace("Source Sans 3", "source-sans-3-greek-wght-italic.woff2", "italic", "U+0370-0377,U+037A-037F,U+0384-038A,U+038C,U+038E-03A1,U+03A3-03FF"),
    FontFace("Source Sans 3", "source-sans-3-latin-ext-wght-italic.woff2", "italic", "U+0100-02BA,U+02BD-02C5,U+02C7-02CC,U+02CE-02D7,U+02DD-02FF,U+0304,U+0308,U+0329,U+1D00-1DBF,U+1E00-1E9F,U+1EF2-1EFF,U+2020,U+20A0-20AB,U+20AD-20C4,U+2113,U+2C60-2C7F,U+A720-A7FF"),
    FontFace("Source Sans 3", "source-sans-3-latin-wght-italic.woff2", "italic", "U+0000-00FF,U+0131,U+0152-0153,U+02BB-02BC,U+02C6,U+02DA,U+02DC,U+0304,U+0308,U+0329,U+2000-206F,U+20AC,U+2122,U+2191,U+2193,U+2212,U+2215,U+FEFF,U+FFFD"),
    FontFace("Atkinson Hyperlegible Next", "atkinson-hyperlegible-next-latin-ext-wght-normal.woff2", "normal", "U+0100-02BA,U+02BD-02C5,U+02C7-02CC,U+02CE-02D7,U+02DD-02FF,U+0304,U+0308,U+0329,U+1D00-1DBF,U+1E00-1E9F,U+1EF2-1EFF,U+2020,U+20A0-20AB,U+20AD-20C0,U+2113,U+2C60-2C7F,U+A720-A7FF"),
    FontFace("Atkinson Hyperlegible Next", "atkinson-hyperlegible-next-latin-wght-normal.woff2", "normal", "U+0000-00FF,U+0131,U+0152-0153,U+02BB-02BC,U+02C6,U+02DA,U+02DC,U+0304,U+0308,U+0329,U+2000-206F,U+20AC,U+2122,U+2191,U+2193,U+2212,U+2215,U+FEFF,U+FFFD"),
    FontFace("Atkinson Hyperlegible Next", "atkinson-hyperlegible-next-latin-ext-wght-italic.woff2", "italic", "U+0100-02BA,U+02BD-02C5,U+02C7-02CC,U+02CE-02D7,U+02DD-02FF,U+0304,U+0308,U+0329,U+1D00-1DBF,U+1E00-1E9F,U+1EF2-1EFF,U+2020,U+20A0-20AB,U+20AD-20C0,U+2113,U+2C60-2C7F,U+A720-A7FF"),
    FontFace("Atkinson Hyperlegible Next", "atkinson-hyperlegible-next-latin-wght-italic.woff2", "italic", "U+0000-00FF,U+0131,U+0152-0153,U+02BB-02BC,U+02C6,U+02DA,U+02DC,U+0304,U+0308,U+0329,U+2000-206F,U+20AC,U+2122,U+2191,U+2193,U+2212,U+2215,U+FEFF,U+FFFD"),
    FontFace("Source Code Pro", "source-code-pro-greek-wght-normal.woff2", "normal", "U+0370-0377,U+037A-037F,U+0384-038A,U+038C,U+038E-03A1,U+03A3-03FF"),
    FontFace("Source Code Pro", "source-code-pro-latin-ext-wght-normal.woff2", "normal", "U+0100-02BA,U+02BD-02C5,U+02C7-02CC,U+02CE-02D7,U+02DD-02FF,U+0304,U+0308,U+0329,U+1D00-1DBF,U+1E00-1E9F,U+1EF2-1EFF,U+2020,U+20A0-20AB,U+20AD-20C4,U+2113,U+2C60-2C7F,U+A720-A7FF"),
    FontFace("Source Code Pro", "source-code-pro-latin-wght-normal.woff2", "normal", "U+0000-00FF,U+0131,U+0152-0153,U+02BB-02BC,U+02C6,U+02DA,U+02DC,U+0304,U+0308,U+0329,U+2000-206F,U+20AC,U+2122,U+2191,U+2193,U+2212,U+2215,U+FEFF,U+FFFD"),
)

private val fontFaces = FONT_FACES.joinToString("\n") { f -> faceRule(f, FONT_BASE_URL + f.file) }

/**
 * [html] (a reader or note page) with the bundled fonts it uses written into the page as `data:`
 * addresses, for a web view that can't answer [FONT_BASE_URL] itself (iPhone). Only the families the
 * stylesheet names outside its `@font-face` rules are kept, so a page carries the body font and the code
 * font and no others; [file] gives a font file's bytes, or null if it's missing (that face is left out and
 * the text falls back to the phone's fonts). Nothing in the page points at [FONT_BASE_URL] afterwards.
 */
fun withInlineFonts(html: String, file: (String) -> ByteArray?): String {
    val start = html.indexOf(fontFaces)
    if (start < 0) return html
    val after = start + fontFaces.length
    val styleEnd = html.indexOf("</style>", after).let { if (it < 0) html.length else it }
    val rules = html.substring(after, styleEnd)
    val used = FONT_FACES.filter { it.family in rules }
    val inline = used.mapNotNull { f ->
        val bytes = file(f.file) ?: return@mapNotNull null
        faceRule(f, "data:font/woff2;base64," + kotlin.io.encoding.Base64.encode(bytes))
    }.joinToString("\n")
    return html.substring(0, start) + inline + html.substring(after)
}

private fun faceRule(f: FontFace, src: String): String =
    "@font-face { font-family: \"${f.family}\"; src: url(\"$src\") format(\"woff2\"); " +
        "font-weight: 200 900; font-style: ${f.style}; font-display: swap; unicode-range: ${f.unicodeRange}; }"

/** The bundled font files, for tests and the About screen. */
val BUNDLED_FONT_FILES: List<String> get() = FONT_FACES.map { it.file }

/**
 * The reader's stylesheet: readable body size, images at most the screen's width, and wide tables
 * (in the `rex-scroll` box the rewriting puts round each) and code scrolling sideways in their own box
 * rather than squeezing the text; tables and their cells never set a smaller text size. No script: the
 * WebView runs with JavaScript off, because post bodies are untrusted HTML.
 */
fun readerCss(c: ReaderColors, text: TextOptions = TextOptions()): String = fontFaces + "\n" + """
    html { -webkit-text-size-adjust: 100%; }
    body { margin: 0; padding: ${READER_TOP_PADDING_PX}px ${READER_SIDE_PADDING_PX}px ${READER_BOTTOM_PADDING_PX}px; background: ${c.background}; color: ${c.text};
           font: ${text.sizePx}px/${text.lineHeight} ${text.fontFamily}; overflow-wrap: break-word; }
    main { max-width: 40em; margin: 0 auto; }
    header { margin-bottom: 1.6em; }
    h1.rex-title { font: 600 1.45em/1.25 system-ui, sans-serif; margin: 0 0 .35em; }
    h1.rex-title a { color: inherit; text-decoration: none; }
    .rex-byline { font: .8em/1.4 system-ui, sans-serif; color: ${c.muted}; }
    h1, h2, h3, h4 { line-height: 1.3; }
    a { color: ${c.link}; }
    img, video, svg, picture, iframe, embed, object { max-width: 100% !important; height: auto; }
    a.rex-image { text-decoration: none; -webkit-tap-highlight-color: transparent; }
    iframe { aspect-ratio: 16 / 9; width: 100%; border: 0; }
    video, audio { display: block; width: 100%; margin: 1.2em 0; }
    a.rex-embed { display: block; margin: 1.2em 0; border: 1px solid ${c.rule}; border-radius: 10px; overflow: hidden;
                  color: ${c.text}; text-decoration: none; }
    .rex-embed-thumb { position: relative; display: block; aspect-ratio: 16 / 9; background: ${c.rule}; }
    .rex-embed-thumb img { display: block; width: 100%; height: 100% !important; object-fit: cover; margin: 0; }
    .rex-play { position: absolute; left: 50%; top: 50%; width: 64px; height: 64px; margin: -32px 0 0 -32px;
                border-radius: 50%; background: rgba(0,0,0,.65); }
    .rex-play::after { content: ""; position: absolute; left: 26px; top: 20px; border-style: solid;
                       border-width: 12px 0 12px 20px; border-color: transparent transparent transparent #fff; }
    .rex-embed-label { display: block; padding: .7em .9em; font: 500 .85em/1.3 system-ui, sans-serif; }
    .rex-embed-label::before { content: "\2197\00a0"; color: ${c.muted}; }
    figure { margin: 1.2em 0; }
    figure img, figure picture { display: block; margin: 0 auto; }
    figcaption { margin-top: .45em; font-size: .85em; line-height: 1.4; color: ${c.muted}; }
    blockquote { margin: 1.2em 0; padding: 0 0 0 1em; border-left: 3px solid ${c.rule}; color: ${c.muted}; }
    figure blockquote { margin: 0; padding: 0; border-left: 0; color: inherit; }
    pre { overflow-x: auto; padding: .8em; background: ${c.rule}; border: 1px solid ${c.rule}; border-radius: 6px;
          font-size: .85em; line-height: 1.45; white-space: pre; }
    pre code { font-size: inherit; }
    code { font-size: .9em; }
    pre, code, kbd, samp, tt { font-family: ${TextOptions.CODE}; }
    .rex-scroll { overflow-x: auto; max-width: 100%; margin: 1.2em 0; display: block; }
    table { border-collapse: collapse; margin: 0; }
    th, td { border: 1px solid ${c.rule}; padding: .35em .6em; vertical-align: top; text-align: left;
             min-width: 6em; overflow-wrap: break-word; }
    th { font-weight: 650; }
    thead th, tr:first-child > th { border-bottom: 2px solid ${c.muted}; }
    details { margin: 1.2em 0; padding: .55em .9em; border: 1px solid ${c.rule}; border-radius: 8px; }
    summary { font-weight: 600; list-style: none; cursor: pointer; }
    summary::-webkit-details-marker { display: none; }
    summary::before { content: "\25B8\00a0"; color: ${c.muted}; }
    details[open] > summary { margin-bottom: .5em; }
    details[open] > summary::before { content: "\25BE\00a0"; }
    hr { border: 0; border-top: 1px solid ${c.rule}; margin: 2em 0; }
    p.rex-continues { margin-top: 2em; }
    footer.rex-end { margin-top: 2.4em; padding-top: 1em; border-top: 1px solid ${c.rule};
                     font: .85em/1.5 system-ui, sans-serif; color: ${c.muted}; }
    .rex-end-row { display: flex; justify-content: space-between; align-items: center; gap: 1em; }
    .rex-end a { color: ${c.muted}; text-decoration: none; -webkit-tap-highlight-color: transparent; }
    a.rex-dislike { display: inline-flex; align-items: center; gap: .4em; padding: .35em .1em; }
    a.rex-dislike svg { width: 1.25em; height: 1.25em; fill: none; stroke: currentColor; stroke-width: 1.8;
                        stroke-linejoin: round; stroke-linecap: round; }
    a.rex-dislike.rex-on { color: ${c.text}; }
    a.rex-dislike.rex-on svg { fill: currentColor; }
    a.rex-blog { text-align: right; }
    .rex-suggest { margin-top: .8em; padding: .7em .9em; border: 1px solid ${c.rule}; border-radius: 10px; color: ${c.text}; }
    .rex-suggest a { display: inline-block; margin: .5em 1.4em 0 0; color: ${c.link}; font-weight: 600; }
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

/** Links at the end of a post: the reader acts on them itself (JavaScript stays off). */
const val ACTION_SCHEME = "rex-action:"
const val ACTION_DISLIKE = "dislike"
const val ACTION_BLOG = "blog"
const val ACTION_SUGGEST_HIDE = "suggest-hide-"
const val ACTION_SUGGEST_NO = "suggest-no-"

internal const val THUMBS_DOWN_PATH = "M17 3h3v11h-3zM17 14l-4 7a2.5 2.5 0 0 1-2.4-3.1L11.4 15H5.6a2 2 0 0 1-2-2.4l1.4-7A2 2 0 0 1 7 4h10z"
private const val THUMBS_DOWN_SVG = """<svg viewBox="0 0 24 24" aria-hidden="true"><path d="$THUMBS_DOWN_PATH"/></svg>"""

/** What the end of a post shows, for the desktop, which draws it itself; the phones' page has it from [readerEndHtml]. */
data class ReaderEnd(
    val blogTitle: String,
    val disliked: Boolean = false,
    val suggestion: io.github.reosam.rex.data.RuleSuggestion? = null,
    val note: String? = null,
)

val LocalReaderEnd = androidx.compose.runtime.compositionLocalOf<ReaderEnd?> { null }

/** The words of the link to the blog's page. */
fun moreFrom(blogTitle: String): String = "More from ${blogTitle.ifBlank { "this blog" }}"

/**
 * The end of every post: a quiet "Not for me" thumbs-down beside a link to the blog's page, and under them
 * a rule suggestion waiting for Hide or No, when the thumbs-downs have made one.
 */
fun readerEndHtml(
    blogTitle: String,
    disliked: Boolean,
    suggestion: io.github.reosam.rex.data.RuleSuggestion?,
    /** What became of the suggestion once answered. */
    note: String? = null,
): String {
    val thumb = """<a class="rex-dislike${if (disliked) " rex-on" else ""}" href="$ACTION_SCHEME$ACTION_DISLIKE" """ +
        """aria-pressed="$disliked">$THUMBS_DOWN_SVG<span>Not for me</span></a>"""
    val blog = """<a class="rex-blog" href="$ACTION_SCHEME$ACTION_BLOG">${escapeHtml(moreFrom(blogTitle))}</a>"""
    val suggest = suggestion?.let {
        """<div class="rex-suggest">${escapeHtml(it.message)}<br>""" +
            """<a href="$ACTION_SCHEME$ACTION_SUGGEST_HIDE${it.id}">Hide</a>""" +
            """<a href="$ACTION_SCHEME$ACTION_SUGGEST_NO${it.id}">No</a></div>"""
    } ?: note?.let { """<div class="rex-suggest">${escapeHtml(it)}</div>""" }.orEmpty()
    return """<footer class="rex-end"><div class="rex-end-row">$thumb$blog</div>$suggest</footer>"""
}

/** The complete page shown in the reader: title, byline, then the post body as Miniflux stored it, then [end]. */
fun readerHtml(post: ReaderPost, colors: ReaderColors, byline: String, text: TextOptions = TextOptions(), end: String = ""): String = """
    <!DOCTYPE html>
    <html><head><meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <style>${readerCss(colors, text)}</style></head>
    <body><main>
    <header><h1 class="rex-title">${titleHtml(post)}</h1>
    <div class="rex-byline">${escapeHtml(byline)}</div></header>
    <article>
""".trimIndent() + "\n" + post.content + "\n</article>" + end + "</main></body></html>"
