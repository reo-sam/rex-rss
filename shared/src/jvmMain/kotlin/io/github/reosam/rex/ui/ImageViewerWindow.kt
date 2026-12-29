package io.github.reosam.rex.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The image over the post on the desktop, from the pictures already here or else the web, decoded by
 * Skia as on the iPhone, or drawn by JSVG if it's an SVG. The mouse wheel zooms where the pointer is and dragging looks around; a double click
 * zooms in and out, and a click or Esc closes it. A picture that moves plays here too.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun ImageViewer(
    url: String,
    baseUrl: String,
    background: String,
    onDismiss: () -> Unit,
    onOpenInBrowser: (String) -> Unit,
    showReport: Boolean,
) {
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val window = LocalWindowInfo.current.containerSize
    val screenPx = maxOf(window.width, window.height).coerceAtLeast(1)
    val store = LocalPictureStore.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val result by produceState<ViewerImage>(ViewerImage.Loading, url, store) {
        value = try {
            val bytes = store?.bytes(url, baseUrl) ?: throw ImageProblem("no pictures here")
            val image = withContext(Dispatchers.Default) { decodeImage(bytes, "", url, screenPx * 2, ::drawSvg) }
            value = image
            if (image is ViewerImage.Shown) withContext(Dispatchers.Default) { MovingPicture.of(bytes) }?.use { moving ->
                moving.play(seen = { lifecycle.awaitWindow() }) {
                    value = ViewerImage.Shown(it, image.width, image.height, image.onCard, image.report)
                }
            }
            value
        } catch (e: CancellationException) {
            throw e
        } catch (e: ImageProblem) {
            ViewerImage.Failed(e.report)
        } catch (e: Exception) {
            ViewerImage.Failed("download failed: ${e::class.simpleName}")
        }
    }
    // Esc closes it, wherever the keyboard is, and the post under it doesn't move
    val keyboard = remember { FocusRequester() }
    LaunchedEffect(Unit) { keyboard.requestFocus() }
    DisposableEffect(Unit) {
        val handler = { e: KeyEvent ->
            if (e.key == Key.Escape && e.type == KeyEventType.KeyDown) currentOnDismiss()
            e.key == Key.Escape
        }
        DesktopKeys.viewer = handler
        onDispose { if (DesktopKeys.viewer === handler) DesktopKeys.viewer = null }
    }
    val backdrop = remember(background) { cssColor(background) }
    Box(Modifier.focusRequester(keyboard).focusable()) {
        ImageViewerScreen(result, url, backdrop, onDismiss = { currentOnDismiss() }, onOpenInBrowser, showReport, keepInView = true)
    }
}
