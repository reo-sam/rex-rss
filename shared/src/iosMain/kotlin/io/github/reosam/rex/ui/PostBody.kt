package io.github.reosam.rex.ui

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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import io.github.reosam.rex.article.encodeRexPart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UIScrollView
import platform.UIKit.UIScrollViewDelegateProtocol
import platform.WebKit.WKFindConfiguration
import platform.WebKit.WKWebView
import platform.darwin.NSObject
import kotlin.math.abs
import kotlin.time.TimeSource

/**
 * The reader on iPhone: a WKWebView with page scripts off, the same stylesheet as Android, links handed to
 * the app (notes to the sheet, images to the viewer, places in the post within the page, the rest to
 * Safari), and the reading position read and set through the web view's scroll view, saved every 2 seconds
 * while scrolling and when the post is left. While the post is read aloud, the web view's own find shows the
 * sentence (M7 Part 4).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun PostBody(state: PostBodyState, html: String, background: Color, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val clock = remember { TimeSource.Monotonic.markNow() }
    val saver = remember(state) { PositionSaver(state.savePosition) { clock.elapsedNow().inWholeMilliseconds } }
    val restorer = remember(state) { Restorer(state.initialFraction, scope) { shown(state) } }
    val baseUrl = state.post.url.ifBlank { "about:blank" }
    val jumps = remember(state) { InPageJumps(baseUrl) }
    var loadedHtml by remember(state) { mutableStateOf<String?>(null) }
    // Listening's find waits for the page; finds scroll the page, which mustn't hide the reader's bar
    var pageReady by remember(state) { mutableStateOf(false) }
    val finds = remember(state) { ListenFinds { clock.elapsedNow().inWholeMilliseconds } }

    val webView = remember(state) { readerWebView(background) }
    val delegate = remember(state) {
        ReaderWebDelegate(
            page = { pageKey(jumps.page) },
            onRoute = { url ->
                // Footnotes open a sheet, images the viewer; everything else opens Safari
                routeReaderLink(url, state) { id -> restorer.cancel(); jumps.showAt(webView, id, loadedHtml) }
            },
            onInPage = {
                // A link to a place in the post: the web view scrolls there itself, loading nothing.
                // The place it leaves is kept for the Back chip.
                jumps.noted(webView.scrollView.offsetY)
                restorer.cancel()
            },
            onLoaded = {
                pageReady = true
                restorer.start(webView.scrollView)
                // No saved place: the post is shown once it has loaded
                if (!restorer.active) shown(state)
                // A short post ends on the first screen: the bar stays up
                if (webView.scrollView.atEnd()) state.onScroll(0, true)
                readerPageLoaded?.invoke(webView)
            },
        )
    }
    val scrolling = remember(state) {
        ScrollWatch(
            onScroll = { view, dy ->
                state.seen(view)
                if (!restorer.active) {
                    state.onScroll(if (finds.recent()) 0 else (dy * screenScale).toInt(), view.atEnd())
                    saver.onScroll(view.fraction())
                }
            },
            onTouch = {
                restorer.cancel()
                // Scrolled by hand: Listen starts from the screen, and the place listening stopped stops showing
                state.followsListening = false
                if (state.highlight == null && finds.shown) finds.clear(webView)
            },
        )
    }

    // The page is loaded here, and loaded again when the text options or light/dark mode change: the
    // reader stays at the same place in the post while the new text lays out.
    SideEffect {
        if (loadedHtml == html) return@SideEffect
        if (loadedHtml != null) {
            val here = if (restorer.active) restorer.aim() else webView.scrollView.fraction()
            restorer.rearm(here)
        }
        loadedHtml = html
        pageReady = false
        webView.navigationDelegate = delegate
        webView.UIDelegate = delegate
        webView.scrollView.delegate = scrolling
        webView.setBackground(background)
        webView.loadHTMLString(preparedPage(html), baseURL = NSURL.URLWithString(baseUrl))
    }

    // Leaving Rex for another app or locking the phone writes the place, as leaving the post does
    DisposableEffect(webView) {
        val center = NSNotificationCenter.defaultCenter
        val leaving = listOf(UIApplicationWillResignActiveNotification, UIApplicationDidEnterBackgroundNotification).map { name ->
            center.addObserverForName(name, null, NSOperationQueue.mainQueue) { _ ->
                if (!restorer.active) saver.onScroll(webView.scrollView.fraction())
                saver.flush()
            }
        }
        onDispose {
            leaving.forEach { center.removeObserver(it) }
            if (!restorer.active) saver.onScroll(webView.scrollView.fraction())
            saver.flush()
            restorer.cancel()
            webView.stopLoading()
            webView.scrollView.delegate = null
            webView.navigationDelegate = null
            webView.UIDelegate = null
        }
    }

    // Listening (M7): the place it stopped, once, when the post opens there; then the sentence being read,
    // which the web view's find selects and scrolls to. Text that isn't found shows nothing.
    LaunchedEffect(pageReady) {
        if (!pageReady) return@LaunchedEffect
        state.seen(webView.scrollView)
        val at = state.openAt ?: return@LaunchedEffect
        state.openAt = null
        // Left highlighted until the reader scrolls the page
        if (state.highlight == null) finds.find(webView, at, state)
    }
    LaunchedEffect(state.highlight, pageReady) {
        if (!pageReady) return@LaunchedEffect
        val text = state.highlight
        if (text != null) {
            restorer.cancel()
            finds.find(webView, text, state)
            finds.highlighting = true
        } else if (finds.highlighting) {
            finds.clear(webView)
        }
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
        UIKitView(
            factory = { webView },
            modifier = Modifier.fillMaxSize().testTag("postWebView"),
            properties = UIKitInteropProperties(interactionMode = UIKitInteropInteractionMode.NonCooperative),
        )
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

/** Records the render time (debug builds show it), once. */
private fun shown(state: PostBodyState) {
    if (state.renderMs == null) state.shown()
}

/** Where the top of the screen is in the page, for where Listen starts (ListenStart); points are CSS pixels here. */
private fun PostBodyState.seen(view: UIScrollView) {
    val y = view.offsetY.coerceAtLeast(0.0)
    val height = view.contentHeight
    viewTop = if (height <= 0) 0.0 else (y / height).coerceAtMost(1.0)
    viewTopPx = y
    viewWidthPx = view.viewWidth
}

/**
 * Listening's highlight, by the web view's own find, with no script in the page. iPhone's find selects the
 * next match after the one selected and scrolls to it; the selection is drawn only while the web view has
 * the focus, so it takes it. (Nothing in the reader types, so no keyboard shows or hides.) Unlike Android's
 * find, only one copy of a sentence that appears twice lights up: the next one down the page.
 */
private class ListenFinds(private val nowMs: () -> Long) {
    private var at: Long? = null

    /** The find showing is the sentence being read, cleared when listening stops. */
    var highlighting = false

    /** A find of Rex's is showing on the page. */
    var shown = false
        private set

    fun find(view: WKWebView, text: String, state: PostBodyState) {
        at = nowMs()
        shown = true
        state.followsListening = true
        view.becomeFirstResponder()
        view.findString(text, WKFindConfiguration()) { result ->
            state.findResult = if (result?.matchFound == true) "found" else "none"
        }
    }

    /** Takes the highlight off: a find for text no page has drops the selection the last one made. */
    fun clear(view: WKWebView) {
        shown = false
        highlighting = false
        view.findString(NOWHERE, WKFindConfiguration()) {}
        view.resignFirstResponder()
    }

    /** A find was made in the last moment: the page may still be scrolling to it. */
    fun recent(): Boolean = at?.let { nowMs() - it < FIND_SCROLL_MS } == true

    private companion object {
        const val FIND_SCROLL_MS = 1_500L
        const val NOWHERE = "\u2042rex\u2042"
    }
}

/** The scroll view's delegate: how far each scroll moved, in points, and when a finger starts a drag. */
private class ScrollWatch(
    private val onScroll: (UIScrollView, Double) -> Unit,
    private val onTouch: () -> Unit,
) : NSObject(), UIScrollViewDelegateProtocol {
    private var lastY = 0.0

    override fun scrollViewDidScroll(scrollView: UIScrollView) {
        val y = scrollView.offsetY
        val dy = y - lastY
        lastY = y
        onScroll(scrollView, dy)
    }

    override fun scrollViewWillBeginDragging(scrollView: UIScrollView) = onTouch()

    // A tap on the status bar
    override fun scrollViewDidScrollToTop(scrollView: UIScrollView) = onTouch()
}

/**
 * Jumps within the post, and the place to go Back to. A tapped link to a place in the post is a bare
 * fragment the web view scrolls to itself; this only notes where the reader was.
 */
private class InPageJumps(baseUrl: String) {
    /** The page's address without a place in it. */
    val page = baseUrl.substringBefore('#')
    var backTo by mutableStateOf<Double?>(null)
    var count by mutableStateOf(0)
        private set

    /** A jump is happening from [y]; Back goes to where the reader was before the first of a run of jumps. */
    fun noted(y: Double) {
        if (backTo == null) backTo = y
        count++
    }

    /**
     * Shows the post at [id] when the jump starts outside the page (a link in a note sheet): the same page
     * is laid out again with the place in its base address, which the web view scrolls to. Nothing is fetched.
     */
    fun showAt(view: WKWebView, id: String, html: String?) {
        html ?: return
        noted(view.scrollView.offsetY)
        view.loadHTMLString(preparedPage(html), baseURL = NSURL.URLWithString(page + "#" + encodeRexPart(id)))
    }

    fun goBack(view: WKWebView) {
        backTo?.let { view.scrollView.scrollToY(it) }
        backTo = null
    }
}

/**
 * Scrolls back to the saved place once the page has laid out. Images load late and push text down, so it
 * keeps re-aiming until the page height has held still for a moment, or until the reader touches the screen.
 */
private class Restorer(
    private var fraction: Double?,
    private val scope: CoroutineScope,
    private val onPlaced: () -> Unit,
) {
    var active = (fraction ?: 0.0) > 0.0
        private set
    private var job: Job? = null

    /** Where it is aiming. */
    fun aim(): Double = fraction ?: 0.0

    /** Aims again at [to] for a page that is about to be reloaded. */
    fun rearm(to: Double) {
        job?.cancel()
        fraction = to
        active = to > 0.0
    }

    fun cancel() {
        active = false
        job?.cancel()
    }

    fun start(view: UIScrollView) {
        if (!active) return
        job?.cancel()
        job = scope.launch {
            var lastHeight = -1.0
            var stableChecks = 0
            var elapsed = 0L
            var placed = false
            while (active) {
                val height = view.contentHeight
                val y = ReadingPosition.scrollYFor(fraction ?: 0.0, height.toInt(), view.viewHeight.toInt()).toDouble()
                if (abs(view.offsetY - y) > 1) view.scrollToY(y)
                // The first time the saved place is on screen, with the page laid out below it
                if (!placed && height > view.viewHeight && abs(view.offsetY - y) <= 1) {
                    placed = true
                    onPlaced()
                }
                stableChecks = if (height == lastHeight && height > view.viewHeight) stableChecks + 1 else 0
                lastHeight = height
                elapsed += STEP_MS
                if (stableChecks >= STABLE_CHECKS || elapsed >= MAX_MS) active = false else delay(STEP_MS)
            }
        }
    }

    companion object {
        const val STEP_MS = 100L
        const val STABLE_CHECKS = 8 // 0.8 s with no change in height
        const val MAX_MS = 6_000L
    }
}
