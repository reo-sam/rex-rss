package io.github.reosam.rex.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/**
 * The image full screen on iPhone, drawn natively as on Android: Rex downloads it and Skia decodes it
 * (JPEG, PNG, WebP, GIF), or draws it with Skia's SVG support if it's an SVG. Pinch to zoom, drag to pan,
 * double-tap to zoom in or out, a single tap or the back arrow to close. An image with transparent parts sits
 * on a white card. If the image can't be fetched or decoded the viewer says so and offers Safari.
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
    val result by produceState<ViewerImage>(ViewerImage.Loading, url) {
        value = withContext(Dispatchers.IO) { loadImage(url, baseUrl) { bytes, type -> decodeImage(bytes, type, url, screenPx * 2) } }
    }
    PlatformBackHandler(enabled = true) { currentOnDismiss() }
    val backdrop = remember(background) { cssColor(background) }
    ImageViewerScreen(result, url, backdrop, onDismiss = { currentOnDismiss() }, onOpenInBrowser, showReport)
}
