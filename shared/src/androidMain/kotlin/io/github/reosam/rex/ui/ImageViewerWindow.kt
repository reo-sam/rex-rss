package io.github.reosam.rex.ui

import android.graphics.Color as AndroidColor
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView

/**
 * A black WebView with zoom on and JavaScript off, showing only the image: it renders every format the
 * reader does (SVG, WebP, GIF, AVIF) and pinches and pans without a library. It is drawn over the reader in
 * the same window, not in a dialog: a WebView in a dialog window showed only black on a phone.
 */
@Composable
actual fun ImageViewer(url: String, baseUrl: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val view = remember(url) {
        WebView(context).apply {
            setBackgroundColor(AndroidColor.BLACK)
            settings.apply {
                javaScriptEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                domStorageEnabled = false
                // As in the reader: the page's own viewport, the WebView's own pinch and pan
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                useWideViewPort = false
                loadWithOverviewMode = false
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    // The only link is the image's own, which closes the viewer
                    currentOnDismiss()
                    return true
                }
            }
            loadDataWithBaseURL(baseUrl, imageViewerHtml(url), "text/html", "utf-8", null)
        }
    }
    DisposableEffect(view) { onDispose { view.destroy() } }
    PlatformBackHandler(enabled = true) { currentOnDismiss() }
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("imageViewer")) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
    }
}
