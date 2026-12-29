package io.github.reosam.rex.ui

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.github.reosam.rex.article.Inline
import io.github.reosam.rex.article.PictureSource
import io.github.reosam.rex.article.ReaderBlock
import io.github.reosam.rex.article.RichText
import io.github.reosam.rex.article.sourceFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image
import org.jetbrains.skia.svg.SVGDOM
import kotlin.math.roundToInt

/** What is known of a picture: its own size once it's here, and whether it may be one that moves, or that it can't be shown. */
internal sealed interface PictureState {
    data class Here(val size: Size, val mayMove: Boolean) : PictureState
    data object Missing : PictureState
}

/**
 * One post's pictures while it is open. A picture is first fetched and measured ([find]), a little ahead of
 * the reader, so that its place has the right height by the time it's reached; it is decoded, at the size it's
 * drawn, only once it is near the window ([bitmap]).
 */
internal class PostPictures(
    private val store: PictureStore?,
    /** The post's address, sent along as the blog's own page would. */
    private val referer: String,
    /** The widest a picture gets in this post, in pixels, and the screen's pixels to a CSS pixel. */
    private val columnPx: Int,
    private val density: Float,
) {
    private val states = mutableStateMapOf<String, PictureState>()

    /** Whether something is over the post, a note or the viewer: its moving pictures stop meanwhile. */
    var covered by mutableStateOf(false)

    /** Those drawn lately, the newest last. */
    private val drawn = LinkedHashMap<Pair<String, Int>, ImageBitmap>(16, 0.75f, true)

    /** The file for [image]: the same wherever in the post it stands, so that none is fetched in two sizes. */
    fun source(image: ReaderBlock.Image): PictureSource = image.sourceFor(columnPx, density)

    /** Null while it isn't known yet. */
    fun state(url: String): PictureState? = if (url.isEmpty()) PictureState.Missing else states[url]

    /** Fetches the picture and measures it, unless that is done already. A failure stays until the post is opened again. */
    suspend fun find(url: String) {
        if (url.isEmpty() || url in states) return
        states[url] = try {
            val bytes = store?.bytes(url, referer) ?: throw ImageProblem("no pictures here")
            PictureState.Here(withContext(Dispatchers.Default) { pictureSize(bytes, url) }, MovingPicture.mayMove(bytes))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PictureState.Missing
        }
    }

    /** The picture drawn [widthPx] wide, if it was lately. */
    fun ready(url: String, widthPx: Int): ImageBitmap? = drawn[url to widthPx]

    /** The picture to draw [widthPx] wide: no larger than that, and no larger than it is. Null when it can't be decoded. */
    suspend fun bitmap(url: String, widthPx: Int): ImageBitmap? {
        ready(url, widthPx)?.let { return it }
        return try {
            val bytes = store?.bytes(url, referer) ?: return null
            withContext(Dispatchers.Default) { drawPicture(bytes, url, widthPx) }.also { keep(url to widthPx, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            states[url] = PictureState.Missing
            null
        }
    }

    /**
     * Plays the picture, if it's one that moves, in frames [widthPx] wide, while [seen] lets it; [bitmap] has given
     * its first. One that can't be played stays on that.
     */
    suspend fun play(url: String, widthPx: Int, seen: suspend () -> Unit, show: (ImageBitmap) -> Unit) {
        seen()
        try {
            val bytes = store?.bytes(url, referer) ?: return
            withContext(Dispatchers.Default) { MovingPicture.of(bytes, widthPx) }?.use { it.play(seen, show = show) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
    }

    private fun keep(key: Pair<String, Int>, picture: ImageBitmap) {
        drawn[key] = picture
        var pixels = drawn.values.sumOf { it.width.toLong() * it.height }
        val oldest = drawn.entries.iterator()
        while (pixels > PIXELS_KEPT && oldest.hasNext()) {
            val e = oldest.next()
            if (e.key == key) break
            pixels -= e.value.width.toLong() * e.value.height
            oldest.remove()
        }
    }

    private companion object {
        /** About 100 MB. */
        const val PIXELS_KEPT = 25_000_000L
    }
}

/** The pictures of the post, or the note, being drawn. */
internal val LocalPostPictures = compositionLocalOf { PostPictures(null, "", 1, 1f) }

/** Whether [bytes] are an SVG: by how they begin, or else by the address. */
private fun isSvg(bytes: ByteArray, url: String): Boolean = when (sniff(bytes)) {
    Sniffed.Svg -> true
    Sniffed.Raster -> false
    Sniffed.Unknown -> url.startsWith("data:image/svg", ignoreCase = true) || url.substringBefore('?').endsWith(".svg", ignoreCase = true)
}

/** A picture's own size. An SVG that gives only its proportions is as wide as there is room for, as in a browser. */
internal fun pictureSize(bytes: ByteArray, url: String): Size {
    if (!isSvg(bytes, url)) {
        return Image.makeFromEncoded(bytes).let { i ->
            if (i.width.toLong() * i.height > MAX_PIXELS) throw ImageProblem("too large to show: ${i.width}×${i.height}")
            Size(i.width.toFloat(), i.height.toFloat()).also { i.close() }
        }
    }
    val root = SVGDOM(Data.makeFromBytes(bytes)).root ?: throw ImageProblem("no SVG root")
    val (w, h) = root.width.px() to root.height.px()
    val box = root.viewBox?.takeIf { it.width > 0 && it.height > 0 }
    return when {
        w != null && h != null -> Size(w, h)
        box == null -> Size(w ?: 800f, h ?: 600f)
        w != null -> Size(w, w * box.height / box.width)
        h != null -> Size(h * box.width / box.height, h)
        else -> Size(WIDE, WIDE * box.height / box.width)
    }
}

private const val WIDE = 4_000f

private fun drawPicture(bytes: ByteArray, url: String, widthPx: Int): ImageBitmap {
    val image = if (isSvg(bytes, url)) {
        val size = pictureSize(bytes, url)
        drawSvg(bytes, (widthPx * maxOf(1f, size.height / size.width)).roundToInt())
    } else {
        val whole = Image.makeFromEncoded(bytes)
        if (whole.width <= widthPx) whole
        else scaled(whole, widthPx, (whole.height.toFloat() * widthPx / whole.width).roundToInt().coerceAtLeast(1)).also { whole.close() }
    }
    return image.toComposeImageBitmap().also { image.close() }
}

/**
 * How large a picture is drawn in a column [column] wide, in CSS pixels: as large as the post says or else as
 * it is, and never wider than the column, keeping its shape. [own] is its own size, null until it's here: its
 * place is then kept by what the post says, or by a guess.
 */
internal fun pictureBox(width: Int?, height: Int?, own: Size?, column: Float): Size {
    val shape = when {
        own != null -> own.height / own.width
        width != null && height != null -> height.toFloat() / width
        else -> USUAL_SHAPE
    }
    val wide = width?.toFloat() ?: height?.let { it / shape } ?: own?.width ?: column
    val w = minOf(wide, column)
    return Size(w, w * shape)
}

/** A photograph's height to its width, for a picture nothing is known of yet. */
private const val USUAL_SHAPE = 2f / 3f

/** The pictures in a block, in order; those in a closed box wait until it's opened. */
internal fun ReaderBlock.pictures(): List<ReaderBlock.Image> = when (this) {
    is ReaderBlock.Image -> listOf(this) + caption?.pictures().orEmpty()
    is ReaderBlock.Paragraph -> text.pictures()
    is ReaderBlock.Heading -> text.pictures()
    is ReaderBlock.Code -> text.pictures()
    is ReaderBlock.Table -> rows.flatMap { r -> r.cells.flatMap { c -> c.blocks.flatMap { it.pictures() } } }
    is ReaderBlock.ListBlock -> items.flatMap { i -> i.blocks.flatMap { it.pictures() } }
    is ReaderBlock.Quote -> blocks.flatMap { it.pictures() }
    is ReaderBlock.EmbedCard -> listOfNotNull(thumbnail?.let { ReaderBlock.Image(it, "") })
    is ReaderBlock.Details -> summary.pictures()
    is ReaderBlock.Rule, is ReaderBlock.Formula, is ReaderBlock.Anchor -> emptyList()
}

private fun RichText.pictures() = parts.mapNotNull { (it as? Inline.Picture)?.image }
