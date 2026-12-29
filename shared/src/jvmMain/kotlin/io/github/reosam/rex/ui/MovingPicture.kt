package io.github.reosam.rex.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.jetbrains.skia.AnimationDisposalMode
import org.jetbrains.skia.AnimationFrameInfo
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.impl.use
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.nanoseconds

/**
 * A GIF that moves, or a WebP that does, on the desktop, where Rex draws the pictures itself. Each frame is decoded
 * as it comes due and none is kept, so a long one takes no more memory than a short one: the picture whole, once or
 * twice, and two frames as large as they're drawn. [plays] is how many times it runs through; null for ever.
 */
internal class MovingPicture private constructor(
    private val codec: Codec,
    private val frames: Array<AnimationFrameInfo>,
    val plays: Int?,
    private val width: Int,
    private val height: Int,
) : AutoCloseable {
    /** The picture as the last frame that stays left it: most frames change only a part of the one before. */
    private val whole = bitmap(codec.width, codec.height)

    /** The frame [whole] holds, or [NONE]. */
    private var held = NONE

    /** For a frame that is taken away again before the next, so that [whole] stays as it was. */
    private var passing: Bitmap? = null

    /** The frame on screen and the one being made; Compose may draw the first while the second is written to. */
    private val shown = arrayOfNulls<Bitmap>(2)
    private var turn = 0

    val count: Int get() = frames.size

    /** How long [frame] stays. One that gives no time, or next to none, gets a tenth of a second, as in the browsers. */
    fun millis(frame: Int): Int = frames[frame].duration.let { if (it <= 10) 100 else it }

    /** [frame] as it's to be shown, good until the second one after it is drawn. Null when that part of the file is damaged. */
    fun draw(frame: Int): ImageBitmap? {
        val info = frames[frame]
        val passes = info.disposalMethod == AnimationDisposalMode.RESTORE_PREVIOUS
        val prior = if (info.requiredFrame != NONE && held >= info.requiredFrame && held < frame) held else NONE
        val target = if (passes) passing ?: bitmap(codec.width, codec.height).also { passing = it } else whole
        if (prior == NONE) target.erase(0) else if (passes) target.copy(whole)
        if (!passes) held = NONE
        try {
            codec.readPixels(target, frame, prior)
        } catch (e: RuntimeException) {
            return null
        }
        if (!passes) held = frame
        turn = 1 - turn
        val next = shown[turn] ?: bitmap(width, height).also { shown[turn] = it }
        next.copy(target)
        return next.asComposeImageBitmap()
    }

    /**
     * Plays it, from its first frame, which is on screen already: [show] gets each of the others when it's due.
     * It waits for [seen] before it decodes one and before it shows it, so a picture out of sight costs nothing and
     * goes on where it was. A file damaged part of the way plays as far as it is good. Returns after the last time through, the last frame showing.
     */
    suspend fun play(seen: suspend () -> Unit, now: () -> Long = System::nanoTime, show: (ImageBitmap) -> Unit) {
        var good = count
        var time = 1
        var frame = 0
        var since = now()
        while (true) {
            seen()
            // From when the frame was due, not from when it was shown, or each small delay would add to the last
            val due = since + millis(frame) * 1_000_000L
            var next = frame + 1
            var picture = if (next < good) decoded(next) else null
            if (picture == null) {
                good = next
                if (good < 2 || time == plays) return
                time++
                next = 0
                picture = decoded(0) ?: return
            }
            delay((due - now()).nanoseconds)
            seen()
            show(picture)
            frame = next
            // Far behind, as after a while out of sight, it goes on from here rather than race to catch up
            since = now().let { if (it - due > LATE_NS) it else due }
        }
    }

    private suspend fun decoded(frame: Int) = withContext(Dispatchers.Default) { draw(frame) }

    /** The two in [shown] are left for the garbage collector: one of them may still be on screen. */
    override fun close() {
        codec.close()
        whole.close()
        passing?.close()
    }

    companion object {
        /** The moving picture in [bytes], its frames no wider than [widthPx]. Null when it's a still one, or too large to play. */
        fun of(bytes: ByteArray, widthPx: Int = Int.MAX_VALUE): MovingPicture? {
            if (!mayMove(bytes)) return null
            val codec = try {
                Data.makeFromBytes(bytes).use { Codec.makeFromData(it) }
            } catch (e: RuntimeException) {
                return null
            }
            val (w, h) = codec.width to codec.height
            val frames = if (w.toLong() * h > MOST_PIXELS) emptyArray() else codec.framesInfo
            if (frames.size < 2) {
                codec.close()
                return null
            }
            val plays = codec.repetitionCount.let { if (it < 0) null else it + 1 }
            val height = if (w <= widthPx) h else (h.toFloat() * widthPx / w).roundToInt().coerceAtLeast(1)
            return MovingPicture(codec, frames, plays, minOf(w, widthPx), height)
        }

        /** Whether [bytes] are of a kind that can move, told from their start: any GIF, and a WebP that says it does. */
        fun mayMove(bytes: ByteArray): Boolean {
            fun ascii(from: Int, s: String) = bytes.size >= from + s.length && s.indices.all { bytes[from + it].toInt() == s[it].code }
            return ascii(0, "GIF8") || ascii(0, "RIFF") && ascii(8, "WEBPVP8X") && bytes.size > 20 && bytes[20].toInt() and 0x02 != 0
        }

        /** Skia's word for no frame. */
        private const val NONE = -1

        /** Larger than this, 16 MB a frame, it stays on its first picture. */
        private const val MOST_PIXELS = 4L * 1024 * 1024

        private const val LATE_NS = 100_000_000L

        private fun bitmap(w: Int, h: Int) = Bitmap().apply { allocPixels(ImageInfo.makeN32Premul(w, h)) }

        /** Fills this with [from], made smaller as [scaled] does. */
        private fun Bitmap.copy(from: Bitmap) {
            Image.makeFromBitmap(from).use { image ->
                Canvas(this).use { canvas ->
                    canvas.clear(0)
                    canvas.drawImageRect(image, Rect.makeWH(from.width.toFloat(), from.height.toFloat()),
                        Rect.makeWH(width.toFloat(), height.toFloat()), FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true)
                }
            }
            notifyPixelsChanged()
        }
    }
}

/** Waits while the window is minimised. */
internal suspend fun Lifecycle.awaitWindow() {
    currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
}
