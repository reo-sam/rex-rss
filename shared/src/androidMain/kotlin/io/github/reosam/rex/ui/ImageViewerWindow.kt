package io.github.reosam.rex.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.ImageDecoder
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.caverock.androidsvg.SVG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer

/**
 * The image full screen, drawn natively: Rex downloads it and Android decodes it (JPEG, PNG, WebP, GIF,
 * HEIF, and AVIF from Android 12), or AndroidSVG draws it if it's an SVG. Pinch to zoom, drag to pan,
 * double-tap to zoom in or out, a single tap or Back to close.
 *
 * An image with transparent parts (most charts are dark lines on nothing) sits on a white card, as on the
 * blog's own page; on a dark theme it would otherwise vanish. If the image can't be fetched or decoded the
 * viewer says so and offers the browser.
 *
 * Not a WebView: a second WebView laid over the reader's fetched images but drew nothing on a phone.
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
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val configuration = LocalConfiguration.current
    val screenPx = with(LocalDensity.current) {
        maxOf(configuration.screenWidthDp, configuration.screenHeightDp).dp.roundToPx()
    }
    val result by produceState<ViewerImage>(ViewerImage.Loading, url) {
        value = withContext(Dispatchers.IO) { loadImage(url, baseUrl) { bytes, type -> decode(bytes, type, url, screenPx * 2) } }
    }
    PlatformBackHandler(enabled = true) { currentOnDismiss() }
    val backdrop = remember(background) {
        runCatching { Color(AndroidColor.parseColor(background)) }.getOrDefault(Color.Black)
    }
    ImageViewerScreen(result, url, backdrop, onDismiss = { currentOnDismiss() }, onOpenInBrowser, showReport)
}

private fun decode(bytes: ByteArray, type: String, url: String, longSidePx: Int): ViewerImage {
    val kb = bytes.size / 1024
    return decodeEither(bytes, type, url,
        raster = { decodeRaster(bytes, type, kb, longSidePx) },
        svg = { decodeSvg(bytes, kb, longSidePx) })
}

private fun decodeRaster(bytes: ByteArray, type: String, kb: Int, longSidePx: Int): ViewerImage {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        // Very large images are decoded smaller: twice the screen is enough to zoom into
        val long = maxOf(info.size.width, info.size.height)
        if (long > longSidePx * 2) decoder.setTargetSampleSize(long / (longSidePx * 2))
    }
    return ViewerImage.Shown(bitmap.asImageBitmap(), bitmap.width, bitmap.height, onCard = bitmap.hasAlpha(),
        report = "${type.ifBlank { "image" }}, $kb KB, ${bitmap.width}×${bitmap.height}")
}

private fun decodeSvg(bytes: ByteArray, kb: Int, longSidePx: Int): ViewerImage {
    val bitmap = renderSvg(bytes.decodeToString(), longSidePx)
    return ViewerImage.Shown(bitmap.asImageBitmap(), bitmap.width, bitmap.height, onCard = true,
        report = "SVG, $kb KB, drawn at ${bitmap.width}×${bitmap.height}")
}

/** Draws an SVG at [longSidePx] on its long side, keeping its proportions; a size-less one gets a default box. */
internal fun renderSvg(text: String, longSidePx: Int): Bitmap {
    val svg = SVG.getFromString(text)
    val box = svg.documentViewBox
        ?: RectF(0f, 0f, svg.documentWidth.takeIf { it > 0 } ?: 800f, svg.documentHeight.takeIf { it > 0 } ?: 600f)
    val ratio = box.width() / box.height()
    val (w, h) = if (ratio >= 1) longSidePx to (longSidePx / ratio).toInt() else (longSidePx * ratio).toInt() to longSidePx
    if (svg.documentViewBox == null) svg.setDocumentViewBox(box.left, box.top, box.width(), box.height())
    svg.setDocumentWidth("100%")
    svg.setDocumentHeight("100%")
    val bitmap = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    svg.renderToCanvas(Canvas(bitmap), RectF(0f, 0f, w.toFloat(), h.toFloat()))
    return bitmap
}
