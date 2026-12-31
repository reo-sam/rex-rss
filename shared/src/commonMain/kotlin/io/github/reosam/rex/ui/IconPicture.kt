package io.github.reosam.rex.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import io.github.reosam.rex.data.MAX_ICON_BYTES
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Icons are drawn from pictures at most this large: twice what the sharpest phones show beside a name. */
internal const val ICON_PX = 96

/** One larger than this on a side isn't decoded at all. */
internal const val MAX_ICON_SIDE = 2048

/** An icon file as the platform decoded it: [bitmap] at most [ICON_PX] on a side, and the file's own size. */
internal class DecodedIcon(val bitmap: ImageBitmap, val width: Int, val height: Int)

/** Decodes an icon, or draws it when it's an SVG; throws when it can't, or when it is over [MAX_ICON_SIDE]. */
internal expect fun decodeIcon(bytes: ByteArray, svg: Boolean): DecodedIcon

/** A blog's icon, ready to draw. */
internal class IconPicture(val bitmap: ImageBitmap, private val ink: IntArray) {
    /**
     * Whether it can be seen on [background] as it is: some of what it draws stands out. A black drawing on
     * nothing, which most sites' white pages suit, can't on a dark theme.
     */
    fun showsOn(background: Color): Boolean {
        val light = background.luminance() > 0.5f
        var all = 0f
        var seen = 0f
        for (argb in ink) {
            val c = Color(argb)
            all += c.alpha
            val solid = c.copy(alpha = 1f)
            // Yellow on white has little contrast and is plain to see; navy on black isn't
            val apart = light && max(max(abs(c.red - background.red), abs(c.green - background.green)), abs(c.blue - background.blue)) >= 0.5f
            if (apart || contrastRatio(solid, background) >= 1.7f) seen += c.alpha
        }
        return seen >= all * 0.15f
    }
}

/** The colours of a picture that can't be seen, taken most of the way to [text], which can. */
internal fun towards(text: Color): ColorFilter {
    val own = 0.35f
    fun row(at: Int, c: Float) = FloatArray(5).also { it[at] = own; it[4] = c * (1 - own) * 255 }
    return ColorFilter.colorMatrix(ColorMatrix(row(0, text.red) + row(1, text.green) + row(2, text.blue) + floatArrayOf(0f, 0f, 0f, 1f, 0f)))
}

/**
 * The icon in [bytes], a file a stranger made; null for anything that wouldn't do as one: not a picture, too
 * large, a dot, a banner (its long side over [longest] times the short one), or blank.
 */
internal fun iconPicture(bytes: ByteArray, longest: Float = 2f): IconPicture? {
    if (bytes.isEmpty() || bytes.size > MAX_ICON_BYTES) return null
    val svg = when (iconKind(bytes)) {
        Sniffed.Raster -> false
        Sniffed.Svg -> true
        Sniffed.Unknown -> return null
    }
    val icon = try {
        decodeIcon(bytes, svg)
    } catch (e: Exception) {
        return null
    }
    val short = min(icon.width, icon.height)
    if (short < 8 || max(icon.width, icon.height) > short * longest) return null
    val pixels = icon.bitmap.toPixelMap()
    // Every second dot each way says enough
    val step = if (min(pixels.width, pixels.height) >= 32) 2 else 1
    val ink = ArrayList<Int>()
    var looked = 0
    for (y in 0 until pixels.height step step) for (x in 0 until pixels.width step step) {
        looked++
        val argb = pixels.buffer[pixels.bufferOffset + y * pixels.stride + x]
        if (argb ushr 24 >= 64) ink += argb
    }
    if (ink.size < looked * 0.02) return null
    return IconPicture(icon.bitmap, ink.toIntArray())
}

/** What an icon file is, by its first bytes: as [sniff], and .ico and .bmp, which sites still use for these. */
internal fun iconKind(bytes: ByteArray): Sniffed {
    fun starts(vararg head: Int) = bytes.size > head.size && head.indices.all { bytes[it].toInt() and 0xff == head[it] }
    if (starts(0, 0, 1, 0) || starts('B'.code, 'M'.code)) return Sniffed.Raster
    val kind = sniff(bytes)
    if (kind == Sniffed.Raster) return kind
    // An SVG may begin with a comment, which programs that draw them leave
    val text = bytes.decodeToString()
    val isSvg = kind == Sniffed.Svg || text.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("<!--") && "<svg" in text.take(4096)
    return if (isSvg && isPlainSvg(text)) Sniffed.Svg else Sniffed.Unknown
}

/**
 * Whether an SVG is as simple as an icon is. A few lines can stand for millions of shapes, or nest deep enough
 * to bring down what draws them, so one that names its own entities, reuses its parts often or nests deeply is
 * left alone.
 */
internal fun isPlainSvg(text: String): Boolean {
    if (text.contains("<!ENTITY", ignoreCase = true)) return false
    var uses = 0
    var depth = 0
    var i = text.indexOf('<')
    while (i >= 0) {
        val end = when {
            text.startsWith("<!--", i) -> text.indexOf("-->", i + 4)
            text.startsWith("<![CDATA[", i) -> text.indexOf("]]>", i + 9)
            else -> tagEnd(text, i + 1)
        }
        if (end < 0) return false
        when (text.getOrNull(i + 1)) {
            '!', '?' -> Unit
            '/' -> depth--
            else -> {
                if (text[end - 1] != '/' && ++depth > 30) return false
                val name = text.substring(i + 1, end).takeWhile { !it.isWhitespace() && it != '/' }
                if (name.substringAfter(':') == "use" && ++uses > 16) return false
            }
        }
        i = text.indexOf('<', end)
    }
    return true
}

/** Where the tag whose name starts at [from] ends: its ">", outside any quotes. */
private fun tagEnd(text: String, from: Int): Int {
    var quote: Char? = null
    for (i in from until text.length) {
        val c = text[i]
        when {
            quote != null -> if (c == quote) quote = null
            c == '"' || c == '\'' -> quote = c
            c == '>' -> return i
        }
    }
    return -1
}
