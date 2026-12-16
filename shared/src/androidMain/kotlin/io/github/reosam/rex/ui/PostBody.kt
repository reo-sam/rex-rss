package io.github.reosam.rex.ui

import android.annotation.SuppressLint
import android.os.SystemClock
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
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
    val restorer = remember(state) { Restorer(state.initialFraction) }
    val backgroundArgb = background.toArgb()
    val fonts = remember(context) { fontLoader(context) }
    val baseUrl = state.post.url.ifBlank { "about:blank" }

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
                    fontResponse(fonts, request)

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    // In-page anchors (footnotes, contents) stay in the reader; everything else opens the browser
                    if (url.substringBefore('#') == baseUrl.substringBefore('#') && url.contains('#')) return false
                    state.openLink(url)
                    return true
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    restorer.start(view)
                    // A short post ends on the first screen: the bar stays up
                    view.post { if (view.atEnd()) state.onScroll(0, true) }
                }
            }
            setOnScrollChangeListener { v, _, scrollY, _, oldScrollY ->
                val wv = v as WebView
                if (restorer.active) return@setOnScrollChangeListener
                state.onScroll(scrollY - oldScrollY, wv.atEnd())
                saver.onScroll(ReadingPosition.fraction(scrollY, wv.contentPixels(), wv.height))
            }
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) restorer.cancel()
                false
            }
        }
    }

    // The page is loaded here, and loaded again when the text options or light/dark mode change: the
    // reader stays at the same place in the post while the new text lays out.
    var loadedHtml by remember(state) { mutableStateOf<String?>(null) }
    SideEffect {
        if (loadedHtml == html) return@SideEffect
        if (loadedHtml != null) {
            val here = if (restorer.active) restorer.aim() else webView.currentFraction()
            restorer.rearm(here)
        }
        loadedHtml = html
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

    AndroidView(factory = { webView }, modifier = modifier)
}

/**
 * Answers https://appassets.androidplatform.net/assets/fonts/ from the app's assets/fonts folder and
 * nothing else: requests outside that folder get no answer here and go to the network as before.
 */
private fun fontLoader(context: android.content.Context): WebViewAssetLoader =
    WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .build()

private fun fontResponse(loader: WebViewAssetLoader, request: WebResourceRequest): WebResourceResponse? {
    if (!request.url.toString().startsWith(FONT_BASE_URL)) return null
    val response = loader.shouldInterceptRequest(request.url) ?: return null
    // The page's origin is the post's site, so the font is a cross-origin load and needs this header
    response.responseHeaders = (response.responseHeaders ?: emptyMap()) + ("Access-Control-Allow-Origin" to "*")
    return response
}

private fun WebView.contentPixels(): Int = (contentHeight * resources.displayMetrics.density).toInt()

/** True when the last lines of the post are on screen. */
private fun WebView.atEnd(): Boolean = scrollY + height >= contentPixels() - (8 * resources.displayMetrics.density).toInt()

private fun WebView.currentFraction(): Double = ReadingPosition.fraction(scrollY, contentPixels(), height)

/**
 * Scrolls back to the saved place once the page has laid out. Images load late and push text down,
 * so it keeps re-aiming until the page height has held still for a moment, or until the reader touches
 * the screen.
 */
private class Restorer(private var fraction: Double?) {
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
    private val tick: Runnable = object : Runnable {
        override fun run() {
            val view = target ?: return
            if (!active) return
            val height = view.contentPixels()
            val y = ReadingPosition.scrollYFor(fraction ?: 0.0, height, view.height)
            if (abs(view.scrollY - y) > 1) view.scrollTo(0, y)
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
