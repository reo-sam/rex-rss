package io.github.reosam.rex.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import org.jetbrains.skia.svg.SVGDOM
import org.jetbrains.skia.svg.SVGLength
import org.jetbrains.skia.svg.SVGLengthUnit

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

/** Decodes [bytes] as a picture or an SVG, at most twice [longSidePx] on the long side. */
internal fun decodeImage(bytes: ByteArray, type: String, url: String, longSidePx: Int): ViewerImage {
    val kb = bytes.size / 1024
    return decodeEither(bytes, type, url,
        raster = { decodeRaster(bytes, type, kb, longSidePx) },
        svg = { decodeSvg(bytes, kb, longSidePx) })
}

/** Larger than this many pixels, an image isn't decoded on the phone: it would take too much memory. */
private const val MAX_PIXELS = 64L * 1024 * 1024

private fun decodeRaster(bytes: ByteArray, type: String, kb: Int, longSidePx: Int): ViewerImage {
    val data = Data.makeFromBytes(bytes)
    val codec = Codec.makeFromData(data)
    if (codec.width.toLong() * codec.height > MAX_PIXELS) {
        return ViewerImage.Failed("too large to show: ${codec.width}×${codec.height}")
    }
    var image = Image.makeFromEncoded(bytes)
    val onCard = !image.imageInfo.isOpaque
    // Very large images are drawn smaller: twice the screen is enough to zoom into
    val long = maxOf(image.width, image.height)
    if (long > longSidePx * 2) {
        val ratio = (longSidePx * 2).toFloat() / long
        image = scaled(image, (image.width * ratio).toInt().coerceAtLeast(1), (image.height * ratio).toInt().coerceAtLeast(1))
    }
    return ViewerImage.Shown(image.toComposeImageBitmap(), image.width, image.height, onCard = onCard,
        report = "${type.ifBlank { "image" }}, $kb KB, ${image.width}×${image.height}")
}

private fun scaled(image: Image, w: Int, h: Int): Image {
    val surface = Surface.makeRasterN32Premul(w, h)
    surface.canvas.drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
        Rect.makeWH(w.toFloat(), h.toFloat()), FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true)
    return surface.makeImageSnapshot()
}

private fun decodeSvg(bytes: ByteArray, kb: Int, longSidePx: Int): ViewerImage {
    val image = renderSvg(bytes, longSidePx)
    return ViewerImage.Shown(image.toComposeImageBitmap(), image.width, image.height, onCard = true,
        report = "SVG, $kb KB, drawn at ${image.width}×${image.height}")
}

/** Draws an SVG at [longSidePx] on its long side, keeping its proportions; a size-less one gets a default box. */
internal fun renderSvg(bytes: ByteArray, longSidePx: Int): Image {
    val dom = SVGDOM(Data.makeFromBytes(bytes))
    val root = dom.root ?: throw IllegalArgumentException("no SVG root")
    fun px(length: SVGLength, fallback: Float) =
        if (length.unit == SVGLengthUnit.NUMBER || length.unit == SVGLengthUnit.PX) length.value.takeIf { it > 0f } ?: fallback else fallback
    val box = root.viewBox ?: Rect.makeWH(px(root.width, 800f), px(root.height, 600f))
    if (box.width <= 0f || box.height <= 0f) throw IllegalArgumentException("empty SVG box")
    val ratio = box.width / box.height
    val (w, h) = if (ratio >= 1) longSidePx to (longSidePx / ratio).toInt() else (longSidePx * ratio).toInt() to longSidePx
    if (root.viewBox == null) root.viewBox = box
    root.width = SVGLength(100f, SVGLengthUnit.PERCENTAGE)
    root.height = SVGLength(100f, SVGLengthUnit.PERCENTAGE)
    val surface = Surface.makeRasterN32Premul(w.coerceAtLeast(1), h.coerceAtLeast(1))
    dom.setContainerSize(w.toFloat(), h.toFloat())
    dom.render(surface.canvas)
    return surface.makeImageSnapshot()
}
