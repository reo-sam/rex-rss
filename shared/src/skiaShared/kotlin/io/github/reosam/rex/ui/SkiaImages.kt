package io.github.reosam.rex.ui

import androidx.compose.ui.graphics.toComposeImageBitmap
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

// Pictures decoded with Skia, which draws Compose on the iPhone and the desktop alike: one directory compiled
// into both, as jvmShared is into Android and the desktop.

/** Decodes [bytes] as a picture or, with [drawSvg], an SVG, at most twice [longSidePx] on the long side. */
internal fun decodeImage(bytes: ByteArray, type: String, url: String, longSidePx: Int, drawSvg: (ByteArray, Int) -> Image = ::renderSvg): ViewerImage {
    val kb = bytes.size / 1024
    return decodeEither(bytes, type, url,
        raster = { decodeRaster(bytes, type, kb, longSidePx) },
        svg = { decodeSvg(drawSvg(bytes, longSidePx), kb) })
}

/** Larger than this many pixels, an image isn't decoded: it would take too much memory. */
internal const val MAX_PIXELS = 64L * 1024 * 1024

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

internal fun scaled(image: Image, w: Int, h: Int): Image {
    val surface = Surface.makeRasterN32Premul(w, h)
    surface.canvas.drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
        Rect.makeWH(w.toFloat(), h.toFloat()), FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true)
    return surface.makeImageSnapshot()
}

private fun decodeSvg(image: Image, kb: Int): ViewerImage =
    ViewerImage.Shown(image.toComposeImageBitmap(), image.width, image.height, onCard = true,
        report = "SVG, $kb KB, drawn at ${image.width}×${image.height}")

/**
 * Draws an SVG at [longSidePx] on its long side, keeping its proportions; a size-less one gets a default box.
 * Skia draws an SVG's shapes but not its text.
 */
internal fun renderSvg(bytes: ByteArray, longSidePx: Int): Image {
    val dom = SVGDOM(Data.makeFromBytes(bytes))
    val root = dom.root ?: throw IllegalArgumentException("no SVG root")
    val box = root.viewBox ?: Rect.makeWH(root.width.px() ?: 800f, root.height.px() ?: 600f)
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

/** A length the SVG gives in pixels; null for a percentage or none. */
internal fun SVGLength.px(): Float? = if (unit == SVGLengthUnit.NUMBER || unit == SVGLengthUnit.PX) value.takeIf { it > 0f } else null

/** An icon decoded with Skia, .ico files too, or drawn with [drawSvg]. See [decodeIcon]. */
internal fun decodeIconWithSkia(bytes: ByteArray, svg: Boolean, drawSvg: (ByteArray, Int) -> Image): DecodedIcon {
    if (svg) return drawSvg(bytes, ICON_PX).let { DecodedIcon(it.toComposeImageBitmap(), it.width, it.height) }
    val codec = Codec.makeFromData(Data.makeFromBytes(bytes))
    val width = codec.width
    val height = codec.height
    val long = maxOf(width, height)
    require(long <= MAX_ICON_SIDE) { "too large for an icon" }
    var image = Image.makeFromEncoded(bytes)
    if (long > ICON_PX) image = scaled(image, (width * ICON_PX / long).coerceAtLeast(1), (height * ICON_PX / long).coerceAtLeast(1))
    return DecodedIcon(image.toComposeImageBitmap(), width, height)
}
