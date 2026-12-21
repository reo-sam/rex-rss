package io.github.reosam.rex.ui

import android.annotation.SuppressLint
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.article.encodeRexPart
import io.github.reosam.rex.listen.PARAGRAPH_MARK
import io.github.reosam.rex.listen.TOP_MARK
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebViewAssetLoader
import kotlin.math.abs

/**
 * The reader on Android: a WebView with JavaScript off, the app's stylesheet, links opened in the
 * browser, and the reading position saved every 2 seconds while scrolling and when the post is left.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
actual fun PostBody(state: PostBodyState, html: String, background: Color, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val saver = remember(state) { PositionSaver(state.savePosition) { SystemClock.elapsedRealtime() } }
    val restorer = remember(state) { Restorer(state.initialFraction) { view -> drawnThen(view) { shown(state) } } }
    val backgroundArgb = background.toArgb()
    val fonts = remember(context) { fontLoader(context) }
    val baseUrl = state.post.url.ifBlank { "about:blank" }
    val jumps = remember(state) { InPageJumps(baseUrl) }
    var loadedHtml by remember(state) { mutableStateOf<String?>(null) }
    // Listening's find highlight waits for the page; finds scroll the page, which mustn't hide the reader's bar
    var pageReady by remember(state) { mutableStateOf(false) }
    val finds = remember(state) { FindScrolls() }

    val webView = remember(state) {
        WebView(context).apply {
            setBackgroundColor(backgroundArgb)
            settings.apply {
                javaScriptEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                domStorageEnabled = false
                builtInZoomControls = false
                loadWithOverviewMode = false
                useWideViewPort = false
                cacheMode = WebSettings.LOAD_DEFAULT
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            }
            webViewClient = object : WebViewClient() {
                // The bundled fonts, at the address the stylesheet names (FONT_BASE_URL)
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    fontResponse(fonts, request) ?: noFavicon(request)

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    // A link to a place in the post: the WebView scrolls there itself, loading nothing.
                    // The place it leaves is kept for the Back chip.
                    if (url.substringBefore('#') == baseUrl.substringBefore('#') && url.contains('#')) {
                        jumps.noted(view.scrollY)
                        restorer.cancel()
                        return false
                    }
                    // Footnotes open a sheet, images the viewer; everything else opens the browser
                    routeReaderLink(url, state) { id -> restorer.cancel(); jumps.showAt(view, id, loadedHtml) }
                    return true
                }

                // Some WebViews scroll to a same-page link without asking shouldOverrideUrlLoading; the history
                // entry it adds still shows the jump, and the place before it is where the finger came down
                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                    val y = jumps.touchY ?: return
                    if (url != null && url.contains('#') && url.substringBefore('#') == baseUrl.substringBefore('#')) {
                        jumps.touchY = null
                        jumps.noted(y)
                        restorer.cancel()
                    }
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    pageReady = true
                    restorer.start(view)
                    // No saved place: the post is shown once its first screen is drawn
                    if (!restorer.active) drawnThen(view) { shown(state) }
                    // A short post ends on the first screen: the bar stays up
                    view.post { if (view.atEnd()) state.onScroll(0, true) }
                }
            }
            setOnScrollChangeListener { v, _, scrollY, _, oldScrollY ->
                val wv = v as WebView
                state.viewTop = wv.topFraction()
                if (restorer.active) return@setOnScrollChangeListener
                state.onScroll(if (finds.recent()) 0 else scrollY - oldScrollY, wv.atEnd())
                saver.onScroll(ReadingPosition.fraction(scrollY, wv.contentPixels(), wv.height))
            }
            setOnTouchListener { v, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    restorer.cancel()
                    jumps.touchY = v.scrollY
                    // Scrolled by hand: Listen starts from the screen, and the place listening stopped stops showing
                    state.followsListening = false
                    // Clears only a find Rex showed: a clear with no find showing can leave the WebView's find
                    // session so that later finds highlight nothing
                    if (state.highlight == null && finds.shown) finds.clear(v as WebView)
                }
                false
            }
        }
    }

    // The page is loaded here, and loaded again when the text options or light/dark mode change: the
    // reader stays at the same place in the post while the new text lays out.
    SideEffect {
        if (loadedHtml == html) return@SideEffect
        if (loadedHtml != null) {
            val here = if (restorer.active) restorer.aim() else webView.currentFraction()
            restorer.rearm(here)
        }
        loadedHtml = html
        pageReady = false
        webView.setBackgroundColor(backgroundArgb)
        webView.loadDataWithBaseURL(baseUrl, html, "text/html", "utf-8", null)
    }

    DisposableEffect(webView, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                if (!restorer.active) saver.onScroll(webView.currentFraction())
                saver.flush()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (!restorer.active) saver.onScroll(webView.currentFraction())
            saver.flush()
            restorer.cancel()
            webView.destroy()
        }
    }

    // Listening (M7): the place it stopped, once, when the post opens there; then the sentence being read,
    // which the web view's find highlights and scrolls to. Text that isn't found shows nothing.
    LaunchedEffect(pageReady) {
        if (!pageReady) return@LaunchedEffect
        val at = state.openAt ?: return@LaunchedEffect
        state.openAt = null
        // Left highlighted until the reader touches the page
        if (state.highlight == null) finds.find(webView, at, state, listening = false)
    }
    LaunchedEffect(state.highlight, pageReady, state.findAgain) {
        if (!pageReady) return@LaunchedEffect
        val text = state.highlight
        if (text != null) {
            restorer.cancel()
            finds.find(webView, text, state, listening = true)
        } else if (finds.highlighting) {
            finds.highlighting = false
            finds.clear(webView)
        }
    }

    // Listen starting from the screen asks which paragraph mark is the first on it (M7 Part 3.1)
    DisposableEffect(state, webView) {
        state.firstMarkOnScreen = { marks -> if (pageReady) finds.firstMark(webView, marks) else null }
        onDispose { state.firstMarkOnScreen = null }
    }

    // A link in a note sheet that goes to a place in the post
    LaunchedEffect(state.pendingJump) {
        val id = state.pendingJump ?: return@LaunchedEffect
        state.pendingJump = null
        restorer.cancel()
        jumps.showAt(webView, id, loadedHtml)
    }
    // The Back chip stays a few seconds after each jump
    LaunchedEffect(jumps.count) {
        if (jumps.count == 0) return@LaunchedEffect
        delay(BACK_CHIP_MS)
        jumps.backTo = null
    }

    Box(modifier) {
        AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
        AnimatedVisibility(
            visible = jumps.backTo != null,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
        ) {
            Surface(
                onClick = { jumps.goBack(webView) },
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 4.dp,
                modifier = Modifier.testTag("jumpBack"),
            ) {
                Text("Back", modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
            }
        }
    }
}

private const val BACK_CHIP_MS = 6_000L

/** Listening's finds: when the last one was made, so the scrolling it causes isn't taken for the reader's. */
private class FindScrolls {
    private var at = Long.MIN_VALUE
    var highlighting = false

    /** A find of Rex's is showing on the page. */
    var shown = false
        private set

    fun clear(view: WebView) {
        shown = false
        view.clearMatches()
    }

    /** Finds [text]; [listening] marks it as the sentence being read, cleared when listening stops. */
    fun find(view: WebView, text: String, state: PostBodyState, listening: Boolean) {
        at = SystemClock.elapsedRealtime()
        if (listening) highlighting = true
        shown = true
        state.followsListening = true
        view.setFindListener { active, count, done ->
            if (done) state.findResult = if (count == 0) "none" else "${active + 1} of $count"
        }
        view.findAllAsync(text)
    }

    /** A find was made in the last moment: the page may still be scrolling to it. */
    fun recent(): Boolean = SystemClock.elapsedRealtime() - at < FIND_SCROLL_MS

    /**
     * Finds the paragraph marks (M7 Part 3.1). The web view makes the first match at or below the top of
     * the screen the active one, so its number is the first paragraph on screen. It starts from its last
     * match when that is on screen, though, so the top mark ([TOP_MARK]) is found first to put the last
     * match where it does no harm. Answers only when the find counted [marks] matches within [MARK_FIND_MS];
     * null otherwise. The find is cleared straight after, and the page put back if it moved. It replaces any
     * highlight on the page.
     */
    suspend fun firstMark(view: WebView, marks: Int): Int? {
        val y = view.scrollY
        at = SystemClock.elapsedRealtime()
        shown = true
        val top = CompletableDeferred<Unit>()
        view.setFindListener { _, _, done -> if (done) top.complete(Unit) }
        view.findAllAsync(TOP_MARK)
        val topFound = withTimeoutOrNull(TOP_FIND_MS) { top.await() } != null
        val answer = CompletableDeferred<Pair<Int, Int>>()
        view.setFindListener { active, count, done -> if (done) answer.complete(active to count) }
        view.findAllAsync(PARAGRAPH_MARK)
        val result = withTimeoutOrNull(MARK_FIND_MS) { answer.await() }
        // Numbers only, for checking on an emulator or a phone that the web view finds the marks, and where
        // its active match is: the find scrolls to it when it's off screen
        Log.i("RexListen", "paragraph marks${if (topFound) "" else " (top mark unanswered)"}: " +
            "${result?.let { "match ${it.first + 1} of ${it.second}" } ?: "no answer"}, " +
            "the page has $marks, ${SystemClock.elapsedRealtime() - at} ms; screen top at $y, " +
            "after the find at ${view.scrollY}, page ${view.contentPixels()} px")
        view.setFindListener(null)
        highlighting = false
        clear(view)
        if (view.scrollY != y) view.scrollTo(0, y)
        at = SystemClock.elapsedRealtime()
        val (active, count) = result ?: return null
        return active.takeIf { count == marks && it in 0 until marks }
    }
}

private const val FIND_SCROLL_MS = 1_500L

/** How long Listen waits for the paragraph marks' find before it starts by the estimate. */
private const val MARK_FIND_MS = 300L

/** How long it waits for the top mark's find; the paragraph marks are found next either way. */
private const val TOP_FIND_MS = 150L

/**
 * Jumps within the post, and the place to go Back to. A tapped link to a place in the post is a bare
 * fragment the WebView scrolls to itself; this only notes where the reader was. Never `loadUrl` with the
 * post's address: some WebViews fetch the blog's real page for that instead of scrolling.
 */
private class InPageJumps(baseUrl: String) {
    private val page = baseUrl.substringBefore('#')
    var backTo by mutableStateOf<Int?>(null)
    var count by mutableStateOf(0)
        private set
    /** Where the page was when the finger last came down, for a jump the WebView makes on its own. */
    var touchY: Int? = null

    /** A jump is happening from [y]; Back goes to where the reader was before the first of a run of jumps. */
    fun noted(y: Int) {
        if (backTo == null) backTo = y
        count++
    }

    /**
     * Shows the post at [id] when the jump starts outside the page (a link in a note sheet): the same page
     * is laid out again with the place in its base address, which the WebView scrolls to. Nothing is fetched.
     */
    fun showAt(view: WebView, id: String, html: String?) {
        html ?: return
        noted(view.scrollY)
        view.loadDataWithBaseURL(page + "#" + encodeRexPart(id), html, "text/html", "utf-8", null)
    }

    fun goBack(view: WebView) {
        backTo?.let { view.scrollTo(0, it) }
        backTo = null
    }
}

/**
 * Answers https://appassets.androidplatform.net/assets/fonts/ from the app's assets/fonts folder and
 * nothing else: requests outside that folder get no answer here and go to the network as before.
 */
internal fun fontLoader(context: android.content.Context): WebViewAssetLoader =
    WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .build()

/**
 * The WebView asks a page's site for /favicon.ico on its own. Rex never shows that icon, so the request
 * would only tell the site that someone is reading: it is answered here with nothing.
 */
internal fun noFavicon(request: WebResourceRequest): WebResourceResponse? =
    if (!request.isForMainFrame && request.url.path == "/favicon.ico") {
        WebResourceResponse("image/x-icon", null, java.io.ByteArrayInputStream(ByteArray(0)))
    } else null

internal fun fontResponse(loader: WebViewAssetLoader, request: WebResourceRequest): WebResourceResponse? {
    if (!request.url.toString().startsWith(FONT_BASE_URL)) return null
    val response = loader.shouldInterceptRequest(request.url) ?: return null
    // The page's origin is the post's site, so the font is a cross-origin load and needs this header
    response.responseHeaders = (response.responseHeaders ?: emptyMap()) + ("Access-Control-Allow-Origin" to "*")
    return response
}

private fun WebView.contentPixels(): Int = (contentHeight * resources.displayMetrics.density).toInt()

/** True when the last lines of the post are on screen. */
private fun WebView.atEnd(): Boolean = scrollY + height >= contentPixels() - (8 * resources.displayMetrics.density).toInt()

/** The share of the page above the top of the screen. */
private fun WebView.topFraction(): Double {
    val content = contentPixels()
    return if (content <= 0) 0.0 else (scrollY.toDouble() / content).coerceIn(0.0, 1.0)
}

private fun WebView.currentFraction(): Double = ReadingPosition.fraction(scrollY, contentPixels(), height)

/** Records the render time and logs it (an id and a number), for timing on an emulator or a phone. */
private fun shown(state: PostBodyState) {
    if (state.renderMs != null) return
    state.shown()
    Log.i("RexRender", "post ${state.post.id} shown at its place in ${state.renderMs} ms")
}

/**
 * Calls [then] once the WebView has drawn what it holds now. A visual-state callback needs no script: it
 * comes when the frame with the current content reaches the screen.
 */
private fun drawnThen(view: WebView, then: () -> Unit) {
    view.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
        override fun onComplete(requestId: Long) = then()
    })
}

/**
 * Scrolls back to the saved place once the page has laid out. Images load late and push text down,
 * so it keeps re-aiming until the page height has held still for a moment, or until the reader touches
 * the screen.
 */
private class Restorer(private var fraction: Double?, private val onPlaced: (WebView) -> Unit = {}) {
    var active = (fraction ?: 0.0) > 0.0
        private set

    /** Where it is aiming. */
    fun aim(): Double = fraction ?: 0.0

    /** Aims again at [to] for a page that is about to be reloaded. */
    fun rearm(to: Double) {
        target?.removeCallbacks(tick)
        fraction = to
        active = to > 0.0
        lastHeight = -1; stableChecks = 0; elapsed = 0L
    }
    private var lastHeight = -1
    private var stableChecks = 0
    private var elapsed = 0L

    fun start(view: WebView) {
        if (!active) return
        view.removeCallbacks(tick)
        target = view
        view.post(tick)
    }

    fun cancel() {
        active = false
        target?.removeCallbacks(tick)
    }

    private var target: WebView? = null
    private var placed = false
    private val tick: Runnable = object : Runnable {
        override fun run() {
            val view = target ?: return
            if (!active) return
            val height = view.contentPixels()
            val y = ReadingPosition.scrollYFor(fraction ?: 0.0, height, view.height)
            if (abs(view.scrollY - y) > 1) view.scrollTo(0, y)
            // The first time the saved place is on screen, with the page laid out below it
            if (!placed && height > view.height && abs(view.scrollY - y) <= 1) {
                placed = true
                onPlaced(view)
            }
            stableChecks = if (height == lastHeight && height > view.height) stableChecks + 1 else 0
            lastHeight = height
            elapsed += STEP_MS
            if (stableChecks >= STABLE_CHECKS || elapsed >= MAX_MS) active = false else view.postDelayed(this, STEP_MS)
        }
    }

    companion object {
        const val STEP_MS = 100L
        const val STABLE_CHECKS = 8 // 0.8 s with no change in height
        const val MAX_MS = 6_000L
    }
}

/** The web view's find reports which match is active: the reader's page carries paragraph marks. */
internal actual val readerFindsParagraphMarks: Boolean = true
