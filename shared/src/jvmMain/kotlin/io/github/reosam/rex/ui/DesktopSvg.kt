package io.github.reosam.rex.ui

import com.github.weisj.jsvg.parser.DocumentLimits
import com.github.weisj.jsvg.parser.LoaderContext
import com.github.weisj.jsvg.parser.SVGLoader
import com.github.weisj.jsvg.parser.resources.ResourcePolicy
import com.github.weisj.jsvg.view.ViewBox
import org.jetbrains.skia.Image
import org.jetbrains.skiko.toImage
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import kotlin.math.roundToInt

/**
 * Draws an SVG at [longSidePx] on its long side with JSVG, which sets its text and follows its styles where
 * Skia's own SVG draws only the shapes: a chart keeps its labels. Nothing the file points to is fetched, and it
 * runs no scripts. A file JSVG can't take is left to Skia.
 */
internal fun drawSvg(bytes: ByteArray, longSidePx: Int): Image = try {
    val size = pictureSize(bytes, SVG_NAME)
    val ratio = longSidePx / maxOf(size.width, size.height)
    val (w, h) = (size.width * ratio).roundToInt().coerceAtLeast(1) to (size.height * ratio).roundToInt().coerceAtLeast(1)
    val nothingFetched = LoaderContext.builder().externalResourcePolicy(ResourcePolicy.DENY_EXTERNAL)
        .documentLimits(DocumentLimits(NESTING, DocumentLimits.DEFAULT_MAX_USE_NESTING_DEPTH, PATHS)).build()
    val document = SVGLoader().load(fontsSpelledOut(bytes).inputStream(), null, nothingFetched) ?: throw ImageProblem("not an SVG")
    val canvas = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
    val g = canvas.createGraphics()
    try {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        document.render(null as java.awt.Component?, g, ViewBox(0f, 0f, w.toFloat(), h.toFloat()))
    } finally {
        g.dispose()
    }
    canvas.toImage()
} catch (e: Exception) {
    renderSvg(bytes, longSidePx)
} catch (e: LinkageError) {
    // No fonts for Java to set text with, on a very bare Linux
    renderSvg(bytes, longSidePx)
}

private const val SVG_NAME = "a.svg"

/** How deep an SVG may nest and how many paths it may have: a busy chart has thousands, more than JSVG's own limit. */
private const val NESTING = 100
private const val PATHS = 50_000

/**
 * The same SVG with each `font: bold 10px sans-serif` in its styles written as the size, family and weight it
 * stands for: JSVG knows those and not the short form, which many charts use.
 */
internal fun fontsSpelledOut(svg: ByteArray): ByteArray {
    // Byte for byte, whatever the file's own character set
    val text = svg.toString(Charsets.ISO_8859_1)
    if (!SHORT_FONT.containsMatchIn(text)) return svg
    return SHORT_FONT.replace(text) { m ->
        val (before, size, family) = m.destructured
        val words = before.lowercase().split(Regex("\\s+"))
        val weight = words.firstOrNull { it.startsWith("bold") || it == "lighter" || it.toIntOrNull() != null } ?: "normal"
        val style = words.firstOrNull { it == "italic" || it == "oblique" } ?: "normal"
        "font-style:$style;font-weight:$weight;font-size:$size;font-family:$family"
    }.toByteArray(Charsets.ISO_8859_1)
}

private val SHORT_FONT = Regex("(?i)(?<![-\\w])font\\s*:\\s*((?:[a-z-]+\\s+|\\d00\\s+)*)([\\d.]+(?:px|pt|em|rem|%))(?:\\s*/\\s*[\\w.%]+)?\\s+([^;}<]+?)(?=\\s*[;}<\"])")
