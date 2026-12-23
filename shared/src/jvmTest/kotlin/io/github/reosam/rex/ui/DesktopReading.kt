package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import io.github.reosam.rex.article.rewritePost
import io.github.reosam.rex.data.ReaderPost
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * The desktop's reader drawing whole posts into memory, one after another, as its window does: for timing it and
 * for looking at what it drew. No picture loads (there is no store), so nothing is fetched.
 */
internal class DesktopReading : AutoCloseable {
    private var post by mutableStateOf<PostBodyState?>(null)
    private var saved: Double? = null
    private val started = TimeSource.Monotonic.markNow()
    private val scene = ImageComposeScene(WIDTH, HEIGHT, Density(1f)) {
        RexTheme(LightPalette) {
            CompositionLocalProvider(LocalReaderText provides TextOptions(), LocalReaderEnd provides ReaderEnd("A blog")) {
                post?.let { key(it) { PostBody(it, "", LightPalette.background, Modifier.fillMaxSize()) } }
            }
        }
    }

    private fun frame(): Image = scene.render(started.elapsedNow().inWholeNanoseconds)

    /** Shows [p] at [place], from the cleaning to the frame that has it on screen, and says how many milliseconds that took. */
    fun open(p: ReaderPost, place: Double?): Double {
        close(saving = false)
        val from = TimeSource.Monotonic.markNow()
        val state = PostBodyState(p, place, { saved = it }, {}, startedAt = from, article = rewritePost(p.content, p.url))
        post = state
        var frames = 0
        do frame().close() while (state.renderMs == null && ++frames < 20)
        check(state.renderMs != null) { "not shown after $frames frames" }
        frame().close()
        return from.elapsedNow() / 1.milliseconds
    }

    /** What the window shows once it has settled. */
    fun picture(): Bitmap {
        repeat(4) { frame().close() }
        return frame().use { image -> Bitmap().also { it.allocPixels(image.imageInfo); image.readPixels(it) } }
    }

    /** Leaves the post, after a click beside the text, and gives the place it saved. */
    fun leave(): Double {
        val beside = Offset(2f, HEIGHT / 2f)
        scene.sendPointerEvent(PointerEventType.Press, beside)
        scene.sendPointerEvent(PointerEventType.Release, beside)
        saved = null
        close(saving = true)
        return checkNotNull(saved) { "no place was saved" }
    }

    private fun close(saving: Boolean) {
        if (post == null) return
        post = null
        frame().close()
        if (!saving) saved = null
    }

    override fun close() = scene.close()

    companion object {
        const val WIDTH = 800
        const val HEIGHT = 700

        /** Whether [a] and [b] show the same, one of them a pixel higher or lower at most. */
        fun same(a: Bitmap, b: Bitmap): Boolean {
            val row = a.rowBytes
            val (x, y) = a.readPixels()!! to b.readPixels()!!
            return (-1..1).any { off ->
                (1 until HEIGHT - 1).all { r ->
                    java.util.Arrays.equals(x, r * row, (r + 1) * row, y, (r + off) * row, (r + off + 1) * row)
                }
            }
        }
    }
}
