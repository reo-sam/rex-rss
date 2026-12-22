package io.github.reosam.rex.ui

import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.github.reosam.rex.article.PostNote

/** A footnote in the sheet: a small WebView like the reader's, JavaScript off, as tall as the note. */
@Composable
actual fun NoteBody(note: PostNote, html: String, baseUrl: String, background: Color, onLink: (String) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val fonts = remember(context) { fontLoader(context) }
    val currentOnLink by rememberUpdatedState(onLink)
    val backgroundArgb = background.toArgb()
    val view = remember {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            settings.apply {
                javaScriptEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                domStorageEnabled = false
            }
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    fontResponse(fonts, request) ?: noFavicon(request)

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    currentOnLink(request.url.toString())
                    return true
                }
            }
        }
    }
    var loaded by remember { mutableStateOf<String?>(null) }
    SideEffect {
        if (loaded == html) return@SideEffect
        loaded = html
        view.setBackgroundColor(backgroundArgb)
        view.loadDataWithBaseURL(baseUrl, html, "text/html", "utf-8", null)
    }
    DisposableEffect(view) { onDispose { view.destroy() } }
    AndroidView(factory = { view }, modifier = modifier)
}
