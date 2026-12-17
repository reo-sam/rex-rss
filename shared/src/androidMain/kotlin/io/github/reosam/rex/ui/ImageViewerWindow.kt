package io.github.reosam.rex.ui

import android.graphics.Color as AndroidColor
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * A WebView with zoom on and JavaScript off, showing only the image on the reader's background: it renders
 * every format the reader does (SVG, WebP, GIF, AVIF) and pinches and pans without a library. It is drawn
 * over the reader in the same window. When the image fails to load it says so and offers the browser.
 */
@Composable
actual fun ImageViewer(
    url: String,
    baseUrl: String,
    background: String,
    onDismiss: () -> Unit,
    onOpenInBrowser: (String) -> Unit,
    showReport: Boolean,
) {
    val context = LocalContext.current
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    // What happened while loading: shown at the top in debug builds, to find out why an image doesn't show
    val report = remember(url) { mutableStateListOf<String>() }
    var failed by remember(url) { mutableStateOf(false) }
    val view = remember(url) {
        WebView(context).apply {
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            fun note(line: String) { main.post { if (report.size < 12) report += line } }
            setBackgroundColor(runCatching { AndroidColor.parseColor(background) }.getOrDefault(AndroidColor.BLACK))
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
                note("images blocked: ${blockNetworkImage}, loads automatically: ${loadsImagesAutomatically}")
            }
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> note("viewer is ${v.width}×${v.height} px") }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    // The only link is the image's own, which closes the viewer
                    currentOnDismiss()
                    return true
                }

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    note("asked for ${if (request.isForMainFrame) "the page" else request.url.toString().take(60)}")
                    return null
                }

                override fun onPageFinished(view: WebView, url: String?) { note("page finished") }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    note("error ${error.errorCode} (${error.description}) for ${if (request.isForMainFrame) "the page" else "the image"}")
                    main.post { failed = true }
                }

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    note("HTTP ${response.statusCode} for ${if (request.isForMainFrame) "the page" else "the image"}")
                    if (response.statusCode >= 400) main.post { failed = true }
                }
            }
            note("image: ${url.take(70)}")
            loadDataWithBaseURL(baseUrl, imageViewerHtml(url, background), "text/html", "utf-8", null)
        }
    }
    DisposableEffect(view) { onDispose { view.destroy() } }
    PlatformBackHandler(enabled = true) { currentOnDismiss() }
    val backdrop = remember(background) {
        runCatching { Color(AndroidColor.parseColor(background)) }.getOrDefault(Color.Black)
    }
    Box(Modifier.fillMaxSize().background(backdrop).testTag("imageViewer")) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        if (failed) {
            Column(
                Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("This image couldn't be loaded.", color = MaterialTheme.colorScheme.onSurface)
                OutlinedButton(onClick = { onOpenInBrowser(url) }) { Text("Open in browser") }
            }
        }
        if (showReport && report.isNotEmpty()) {
            Surface(
                color = Color(0xCC000000),
                contentColor = Color.White,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().testTag("imageViewerReport"),
            ) {
                Column(Modifier.padding(10.dp)) {
                    report.forEach { Text(it, style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
    }
}
