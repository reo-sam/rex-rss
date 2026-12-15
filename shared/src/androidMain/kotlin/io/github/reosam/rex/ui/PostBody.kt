package io.github.reosam.rex.ui

import android.annotation.SuppressLint
import android.os.SystemClock
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.abs

/**
 * The reader on Android: a WebView with JavaScript off, the app's stylesheet, links opened in the
 * browser, and the reading position saved every 2 seconds while scrolling and when the post is left.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
actual fun PostBody(state: PostBodyState, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val saver = remember(state) { PositionSaver(state.savePosition) { SystemClock.elapsedRealtime() } }
    val restorer = remember(state) { Restorer(state.initialFraction) }
    val background = rexColorScheme(state.dark).background.toArgb()
    val baseUrl = state.post.url.ifBlank { "about:blank" }

    val webView = remember(state) {
        WebView(context).apply {
            setBackgroundColor(background)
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
            loadDataWithBaseURL(baseUrl, state.html, "text/html", "utf-8", null)
        }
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

private fun WebView.contentPixels(): Int = (contentHeight * resources.displayMetrics.density).toInt()

/** True when the last lines of the post are on screen. */
private fun WebView.atEnd(): Boolean = scrollY + height >= contentPixels() - (8 * resources.displayMetrics.density).toInt()

private fun WebView.currentFraction(): Double = ReadingPosition.fraction(scrollY, contentPixels(), height)

/**
 * Scrolls back to the saved place once the page has laid out. Images load late and push text down,
 * so it keeps re-aiming until the page height has held still for a moment, or until the reader touches
 * the screen.
 */
private class Restorer(private val fraction: Double?) {
    var active = fraction != null && fraction > 0.0
        private set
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
