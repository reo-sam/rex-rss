package io.github.reosam.rex.ios

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.github.reosam.rex.article.rewritePost
import io.github.reosam.rex.data.ReaderPost
import io.github.reosam.rex.ui.LightPalette
import io.github.reosam.rex.ui.PostBody
import io.github.reosam.rex.ui.PostBodyState
import io.github.reosam.rex.ui.RexTheme
import io.github.reosam.rex.ui.SentenceHighlight
import io.github.reosam.rex.ui.TextOptions
import io.github.reosam.rex.ui.bylineFor
import io.github.reosam.rex.ui.contentHeight
import io.github.reosam.rex.ui.fraction
import io.github.reosam.rex.ui.readerEndHtml
import io.github.reosam.rex.ui.readerHtml
import io.github.reosam.rex.ui.readerHighlightMade
import io.github.reosam.rex.ui.readerPageLoaded
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.delay
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.WebKit.WKFindConfiguration
import platform.WebKit.WKWebView
import platform.posix.fflush
import platform.posix.getenv
import platform.posix.stdout
import kotlin.experimental.ExperimentalNativeApi

/*
 * The simulator check CI runs on debug builds (REX_READER_CHECK=1 in the app's environment): a sample post,
 * made up here, in the real reader, opened at its middle, with lines on standard output that CI reads. The
 * post links nowhere real and its one picture is in the page, so nothing is fetched. Its body ends with a
 * script that would retitle the page; the title staying empty shows that page scripts don't run. Then it
 * highlights a sentence near the end, as while listening, and the next one, takes the highlight off, and
 * selects text as a finger would (M7 Part 4); CI takes a picture of each and checks its colours.
 */

/** True in a debug build started for the reader check. */
@OptIn(ExperimentalNativeApi::class, ExperimentalForeignApi::class)
internal fun readerCheckRequested(): Boolean = Platform.isDebugBinary && getenv("REX_READER_CHECK")?.toKString() == "1"

@OptIn(ExperimentalForeignApi::class)
private fun say(line: String) {
    println("RexReaderCheck $line")
    fflush(stdout)
}

@Composable
internal fun ReaderCheck() {
    RexTheme(LightPalette) {
        val loaded = remember { WebViewHolder() }
        val state = remember {
            PostBodyState(
                post = SAMPLE,
                initialFraction = 0.5,
                savePosition = { say("saved position ${hundredths(it)}") },
                openLink = { say("would open $it") },
                openNote = { say("note $it") },
                openImage = { say("image $it") },
            )
        }
        val html = remember {
            val rewritten = rewritePost(SAMPLE.content, SAMPLE.url)
            say("notes ${rewritten.notes.size}")
            // The script goes in after the reader's cleaning, which would have taken it out
            readerHtml(SAMPLE.copy(content = rewritten.body + "<script>document.title = 'scripts ran'</script>"),
                LightPalette.reader, bylineFor(SAMPLE), TextOptions(), readerEndHtml(SAMPLE.feedTitle, false, null))
        }
        remember { readerPageLoaded = { loaded.view = it; say("page loaded") }; readerHighlightMade = { loaded.highlight = it }; 0 }
        PostBody(state, html, LightPalette.background, Modifier.fillMaxSize())
        LaunchedEffect(state.renderMs) {
            val ms = state.renderMs ?: return@LaunchedEffect
            say("shown at its place in $ms ms")
            delay(1500)
            val v = loaded.view ?: return@LaunchedEffect say("no web view")
            say("position ${hundredths(v.scrollView.fraction())} of a page ${v.scrollView.contentHeight.toInt()} points tall")
            say(if (v.title.isNullOrEmpty()) "scripts off" else "scripts RAN: ${v.title}")
            picture("reader")
            // The sentence being read, further down than the screen shows: found, scrolled to and highlighted
            state.highlight = READ_ALOUD
            until("the sentence was highlighted") { state.findResult != null && loaded.highlight?.tinted == true }
            delay(1500) // the page glides there
            say("highlight ${state.findResult} at ${hundredths(v.scrollView.fraction())}, " +
                "screen top ${state.viewTopPx?.toInt()} of ${v.scrollView.contentHeight.toInt()}")
            picture("highlight")
            // The next one, on the same screen: the highlight moves, the page doesn't
            state.findResult = null
            state.highlight = READ_NEXT
            until("the next sentence was highlighted") { state.findResult != null && loaded.highlight?.tinted == true }
            delay(1500)
            say("next ${state.findResult} at ${hundredths(v.scrollView.fraction())}")
            picture("highlight-next")
            state.highlight = null
            until("the highlight was taken off") { loaded.highlight?.tinted == false }
            delay(500)
            say("highlight cleared at ${hundredths(v.scrollView.fraction())}")
            picture("highlight-off")
            // Text selected by hand, to copy it, must show in iOS's own way: a finger rests, then the selection changes
            loaded.highlight?.pressed()
            var selected = false
            v.findString(READ_ALOUD, WKFindConfiguration()) { selected = true }
            until("text was selected") { selected }
            delay(3000)
            picture("selection")
        }
    }
}

/**
 * Keeps what is on screen until CI has its picture, [name], and says so with a file of that name in the app's
 * temporary folder: a picture can take many seconds on a busy machine.
 */
private suspend fun picture(name: String) {
    say("picture $name")
    repeat(PICTURE_WAITS) {
        if (NSFileManager.defaultManager.fileExistsAtPath(NSTemporaryDirectory().trimEnd('/') + "/picture-$name")) return
        delay(500)
    }
    say("no picture of $name was taken")
}

private const val PICTURE_WAITS = 120

/** Waits for [done], as long as a busy machine may take, and says so if it never comes. */
private suspend fun until(what: String, done: () -> Boolean) {
    repeat(300) {
        if (done()) return
        delay(100)
    }
    say("gave up waiting until $what")
}

private const val READ_ALOUD = "This one sentence stands for the one being read aloud."
private const val READ_NEXT = "Another follows it."

private class WebViewHolder {
    var view: WKWebView? = null
    var highlight: SentenceHighlight? = null
}

private fun hundredths(x: Double): String = ((x * 100).toInt() / 100.0).toString()

private val PARAGRAPH = "<p>This paragraph is here to make the sample post long enough to scroll, so that the reader can " +
    "open it at its middle the way it reopens a post where you left off. It says nothing in particular, at " +
    "about the length of a paragraph in a long essay, with a <em>little emphasis</em> and a <strong>bold word</strong>.</p>"

private val SAMPLE_BODY = buildString {
    append("<p>A sample post for checking the reader on iPhone. It has a footnote<sup id=\"fnref:1\"><a href=\"#fn:1\">1</a></sup>, ")
    append("a link to <a href=\"#later\">a later section</a>, a table, a formula and a picture.</p>")
    append("<table><thead><tr><th>Column one</th><th>Column two</th><th>Column three</th><th>Column four</th><th>Column five</th></tr></thead>")
    append("<tbody><tr><td>1</td><td>2</td><td>3</td><td>4</td><td>5</td></tr><tr><td>6</td><td>7</td><td>8</td><td>9</td><td>10</td></tr></tbody></table>")
    append("<p><math display=\"block\"><mrow><mi>e</mi><mo>=</mo><munderover><mo>∑</mo><mrow><mi>n</mi><mo>=</mo><mn>0</mn></mrow>")
    append("<mi>∞</mi></munderover><mfrac><mn>1</mn><mrow><mi>n</mi><mo>!</mo></mrow></mfrac></mrow></math></p>")
    append("<p><img alt=\"A drawn square\" width=\"200\" height=\"120\" src=\"data:image/svg+xml;base64,")
    append(kotlin.io.encoding.Base64.encode("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 200 120'><rect x='10' y='10' width='180' height='100' fill='#4a7fb5'/></svg>".encodeToByteArray()))
    append("\"></p>")
    repeat(12) { append(PARAGRAPH) }
    append("<h2 id=\"later\">A later section</h2>")
    repeat(9) { append(PARAGRAPH) }
    append("<p>A paragraph for listening. This one <em>sentence</em> stands for the one being read aloud. Another follows it.</p>")
    repeat(3) { append(PARAGRAPH) }
    append("<div class=\"footnotes\"><ol><li id=\"fn:1\"><p>The footnote's text, shown in a sheet. <a href=\"#fnref:1\">↩</a></p></li></ol></div>")
}

private val SAMPLE = ReaderPost(
    id = 1, feedId = 1, feedTitle = "Sample blog", title = "A sample post for the reader check",
    url = "https://rex.invalid/sample-post", author = "Rex", published = 0, read = false, starred = false,
    content = SAMPLE_BODY,
)
