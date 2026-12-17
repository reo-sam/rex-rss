package io.github.reosam.rex.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.ImageDecoder
import android.graphics.RectF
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.caverock.androidsvg.SVG
import io.github.reosam.rex.source.defaultHttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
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
        value = withContext(Dispatchers.IO) { loadImage(url, baseUrl, screenPx * 2) }
    }
    PlatformBackHandler(enabled = true) { currentOnDismiss() }
    val backdrop = remember(background) {
        runCatching { Color(AndroidColor.parseColor(background)) }.getOrDefault(Color.Black)
    }
    Box(Modifier.fillMaxSize().background(backdrop).testTag("imageViewer"), contentAlignment = Alignment.Center) {
        when (val r = result) {
            is ViewerImage.Loading -> CircularProgressIndicator()
            is ViewerImage.Shown -> ZoomableImage(r, onTap = { currentOnDismiss() })
            is ViewerImage.Failed -> Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("This image couldn't be loaded.", color = MaterialTheme.colorScheme.onSurface)
                OutlinedButton(onClick = { onOpenInBrowser(url) }) { Text("Open in browser") }
            }
        }
        // Debug builds: what happened, to tell a failed download from an image Android can't decode
        if (showReport) {
            val report = when (val r = result) {
                is ViewerImage.Loading -> "loading ${url.take(70)}"
                is ViewerImage.Shown -> r.report
                is ViewerImage.Failed -> r.report
            }
            Surface(
                color = Color(0xCC000000),
                contentColor = Color.White,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().testTag("imageViewerReport"),
            ) {
                Text(report, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(10.dp))
            }
        }
    }
}

private sealed interface ViewerImage {
    data object Loading : ViewerImage
    class Shown(val bitmap: ImageBitmap, val width: Int, val height: Int, val onCard: Boolean, val report: String) : ViewerImage
    class Failed(val report: String) : ViewerImage
}

/** At most this much is downloaded for one image. */
private const val MAX_IMAGE_BYTES = 40 * 1024 * 1024

private suspend fun loadImage(url: String, referer: String, longSidePx: Int): ViewerImage {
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
            else decode(body, type, url, longSidePx)
        }
    } catch (e: Exception) {
        ViewerImage.Failed("download failed: ${e::class.simpleName}")
    } finally {
        client.close()
    }
}

private fun decode(bytes: ByteArray, type: String, url: String, longSidePx: Int): ViewerImage {
    val kb = bytes.size / 1024
    val raster = { decodeRaster(bytes, type, kb, longSidePx) }
    val svg = { decodeSvg(bytes, kb, longSidePx) }
    // A file's first bytes say what it is; the server's type and the address come next. Whichever is
    // tried first, the other is tried if it fails.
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
private fun renderSvg(text: String, longSidePx: Int): Bitmap {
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

/** The image fitted to the screen, with pinch, pan and double-tap zoom; a single tap closes. */
@Composable
private fun ZoomableImage(image: ViewerImage.Shown, onTap: () -> Unit) {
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
                    onTap = { onTap() },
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
