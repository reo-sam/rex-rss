package io.github.reosam.rex.ui

import androidx.compose.runtime.Composable

/**
 * An image full screen on the reader's background ([background], a CSS colour), with pinch-to-zoom,
 * panning and double-tap zoom. Back or a tap on the image closes it. If the image can't be loaded it says so and offers
 * [onOpenInBrowser]. With [showReport] (debug builds) it lists what happened while loading, at the top.
 */
@Composable
expect fun ImageViewer(
    url: String,
    baseUrl: String,
    background: String,
    onDismiss: () -> Unit,
    onOpenInBrowser: (String) -> Unit = {},
    showReport: Boolean = false,
)

/** What an image file is, by its first bytes. */
internal enum class Sniffed { Raster, Svg, Unknown }

/** What the file's first bytes say it is: the signatures of PNG, JPEG, GIF, WebP and HEIF/AVIF, or SVG text. */
internal fun sniff(bytes: ByteArray): Sniffed {
    fun at(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xff else -1
    fun ascii(from: Int, s: String) = s.indices.all { at(from + it) == s[it].code }
    return when {
        at(0) == 0x89 && ascii(1, "PNG") -> Sniffed.Raster
        at(0) == 0xFF && at(1) == 0xD8 -> Sniffed.Raster
        ascii(0, "GIF8") -> Sniffed.Raster
        ascii(0, "RIFF") && ascii(8, "WEBP") -> Sniffed.Raster
        ascii(4, "ftyp") -> Sniffed.Raster // HEIF, HEIC and AVIF
        else -> {
            // Text: skip a byte-order mark and white space, then look for an XML or SVG start
            val head = bytes.copyOfRange(0, minOf(bytes.size, 256)).decodeToString().trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            if (head.startsWith("<svg") || (head.startsWith("<?xml") && "<svg" in bytes.copyOfRange(0, minOf(bytes.size, 4096)).decodeToString()) ||
                head.startsWith("<!DOCTYPE svg")) Sniffed.Svg else Sniffed.Unknown
        }
    }
}
