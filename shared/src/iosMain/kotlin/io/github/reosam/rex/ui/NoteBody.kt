package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import io.github.reosam.rex.article.PostNote
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.Foundation.NSURL

/**
 * A footnote in the sheet: a small web view like the reader's, page scripts off, as tall as the note up to
 * the sheet's limit (taller notes scroll inside it). Every tapped link goes to [onLink].
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun NoteBody(note: PostNote, html: String, baseUrl: String, background: Color, onLink: (String) -> Unit, modifier: Modifier) {
    val currentOnLink by rememberUpdatedState(onLink)
    val scope = rememberCoroutineScope()
    var heightPt by remember { mutableStateOf(48.0) }
    val view = remember { readerWebView(background) }
    var measuring by remember { mutableStateOf<Job?>(null) }
    val delegate = remember {
        ReaderWebDelegate(
            page = { pageKey(baseUrl) },
            onRoute = { url -> currentOnLink(url) },
            onLoaded = {
                // Fonts and images can change the height after the load: measured for a few seconds
                measuring?.cancel()
                measuring = scope.launch {
                    repeat(30) {
                        val h = view.scrollView.contentHeight
                        if (h > 0 && h != heightPt) heightPt = h
                        delay(100)
                    }
                }
            },
        )
    }
    var loaded by remember { mutableStateOf<String?>(null) }
    SideEffect {
        if (loaded == html) return@SideEffect
        loaded = html
        view.navigationDelegate = delegate
        view.UIDelegate = delegate
        view.setBackground(background)
        view.loadHTMLString(preparedPage(html), baseURL = NSURL.URLWithString(baseUrl))
    }
    DisposableEffect(view) {
        onDispose {
            measuring?.cancel()
            view.stopLoading()
            view.navigationDelegate = null
            view.UIDelegate = null
        }
    }
    UIKitView(
        factory = { view },
        modifier = modifier.height(heightPt.dp).testTag("noteWebView"),
        properties = UIKitInteropProperties(interactionMode = UIKitInteropInteractionMode.NonCooperative),
    )
}
