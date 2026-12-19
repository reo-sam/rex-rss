package io.github.reosam.rex.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.source.defaultHttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException

/**
 * An image full screen on the reader's background ([background], a CSS colour), with pinch-to-zoom,
 * panning and double-tap zoom. Back or a tap on the image closes it. If the image can't be loaded it says so and offers
 * [onOpenInBrowser]. With [showReport] (debug builds) a failure also says why, at the top.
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

/** The image the viewer shows, or why it can't. */
internal sealed interface ViewerImage {
    data object Loading : ViewerImage
    class Shown(val bitmap: ImageBitmap, val width: Int, val height: Int, val onCard: Boolean, val report: String) : ViewerImage
    class Failed(val report: String) : ViewerImage
}

/** At most this much is downloaded for one image. */
internal const val MAX_IMAGE_BYTES = 40 * 1024 * 1024

/**
 * Downloads [url], with the post's address as the referrer as the blog's own page would send, and hands the
 * bytes and the server's content type to [decode].
 */
internal suspend fun loadImage(url: String, referer: String, decode: (ByteArray, String) -> ViewerImage): ViewerImage {
    val client = defaultHttpClient()
    return try {
        val response = client.get(url) {
            header(HttpHeaders.Accept, "image/avif,image/webp,image/png,image/svg+xml,image/*;q=0.8,*/*;q=0.5")
            if (referer.startsWith("http")) header(HttpHeaders.Referrer, referer)
        }
        if (!response.status.isSuccess()) {
            ViewerImage.Failed("HTTP ${response.status.value} for ${url.take(70)}")
        } else {
            val type = response.headers[HttpHeaders.ContentType].orEmpty()
            val body = response.bodyAsBytes()
            if (body.size > MAX_IMAGE_BYTES) ViewerImage.Failed("too large: ${body.size / 1024} KB")
            else decode(body, type)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ViewerImage.Failed("download failed: ${e::class.simpleName}")
    } finally {
        client.close()
    }
}

/**
 * Decodes an image as a picture ([raster]) or as an SVG ([svg]). The file's first bytes say which it is;
 * the server's [type] and the address come next. Whichever is tried first, the other is tried if it fails.
 */
internal fun decodeEither(bytes: ByteArray, type: String, url: String, raster: () -> ViewerImage, svg: () -> ViewerImage): ViewerImage {
    val kb = bytes.size / 1024
    val first = when (sniff(bytes)) {
        Sniffed.Raster -> raster
        Sniffed.Svg -> svg
        Sniffed.Unknown -> if ("svg" in type || url.substringBefore('?').endsWith(".svg", ignoreCase = true)) svg else raster
    }
    val second = if (first === raster) svg else raster
    return try {
        first()
    } catch (e: Exception) {
        try {
            second()
        } catch (e2: Exception) {
            ViewerImage.Failed("couldn't decode (${type.ifBlank { "no type" }}, $kb KB): ${e::class.simpleName}, then ${e2::class.simpleName}")
        }
    }
}

/**
 * The viewer's screen: [result] on [backdrop], fitted with zoom and pan once loaded, or a failure with an
 * Open in browser button. With [showReport] (debug builds) a failure also says why, at the top.
 */
@Composable
internal fun ImageViewerScreen(
    result: ViewerImage,
    url: String,
    backdrop: Color,
    onDismiss: () -> Unit,
    onOpenInBrowser: (String) -> Unit,
    showReport: Boolean,
) {
    Box(Modifier.fillMaxSize().background(backdrop).testTag("imageViewer"), contentAlignment = Alignment.Center) {
        when (result) {
            is ViewerImage.Loading -> CircularProgressIndicator()
            is ViewerImage.Shown -> ZoomableImage(result, onTap = onDismiss)
            is ViewerImage.Failed -> Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("This image couldn't be loaded.", color = MaterialTheme.colorScheme.onSurface)
                OutlinedButton(onClick = { onOpenInBrowser(url) }) { Text("Open in browser") }
            }
        }
        // Debug builds, when an image fails: why, to tell a failed download from a file the phone can't decode
        val failure = result as? ViewerImage.Failed
        if (showReport && failure != null) {
            Surface(
                color = Color(0xCC000000),
                contentColor = Color.White,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().testTag("imageViewerReport"),
            ) {
                Text(failure.report, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(10.dp))
            }
        }
    }
}

/** The image fitted to the screen, with pinch, pan and double-tap zoom; a single tap closes. */
@Composable
private fun ZoomableImage(image: ViewerImage.Shown, onTap: () -> Unit) {
    val currentOnTap by rememberUpdatedState(onTap)
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 8f)
                    offset = if (scale == 1f) Offset.Zero else offset + pan
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { currentOnTap() },
                    onDoubleTap = {
                        if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = image.bitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .aspectRatio(image.width.toFloat() / image.height.coerceAtLeast(1))
                .graphicsLayer {
                    scaleX = scale; scaleY = scale
                    translationX = offset.x; translationY = offset.y
                }
                .then(if (image.onCard) Modifier.background(Color.White) else Modifier)
                .testTag("imageViewerImage"),
        )
    }
}

/** A CSS colour as the reader's palette writes it (#rgb or #rrggbb), or black. */
internal fun cssColor(css: String): Color {
    val hex = css.trim().removePrefix("#")
    val full = when (hex.length) {
        3 -> hex.map { "$it$it" }.joinToString("")
        6 -> hex
        else -> return Color.Black
    }
    val rgb = full.toLongOrNull(16) ?: return Color.Black
    return Color(0xFF000000 or rgb)
}
