package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.jetbrains.skia.EncodedImageFormat
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A made-up GIF's frame: [w] by [h] at [x], [y], each pixel "." for see-through, or "r", "g" or "b", row after row. */
internal class GifFrame(val pixels: String, val hundredths: Int, val w: Int, val h: Int, val x: Int = 0, val y: Int = 0, val then: Int = KEEP) {
    companion object {
        /** What becomes of the frame before the next one: it stays, its place is cleared, or it's as if it had never been. */
        const val KEEP = 1
        const val CLEAR = 2
        const val UNDO = 3
    }
}

/** A GIF of [frames], [w] by [h]. [again] is how often it's to play after the first time: 0 for ever, null when it doesn't say. */
internal fun testGif(w: Int, h: Int, vararg frames: GifFrame, again: Int? = 0): ByteArray {
    val out = ByteArrayOutputStream()
    fun bytes(vararg b: Int) = b.forEach(out::write)
    fun pair(n: Int) = bytes(n and 0xff, n shr 8)
    out.write("GIF89a".encodeToByteArray())
    pair(w); pair(h)
    bytes(0xF1, 0, 0)
    bytes(0, 0, 0, 255, 0, 0, 0, 255, 0, 0, 0, 255)
    if (again != null) {
        bytes(0x21, 0xFF, 11); out.write("NETSCAPE2.0".encodeToByteArray()); bytes(3, 1); pair(again); bytes(0)
    }
    for (f in frames) {
        check(f.pixels.length == f.w * f.h)
        bytes(0x21, 0xF9, 4, (f.then shl 2) or 1); pair(f.hundredths); bytes(0, 0)
        bytes(0x2C); pair(f.x); pair(f.y); pair(f.w); pair(f.h); bytes(0)
        // Packed without packing: the table is cleared every two pixels, so each code stays 3 bits long
        val codes = f.pixels.map { ".rgb".indexOf(it) }.chunked(2).flatMap { listOf(4) + it } + 5
        val packed = ByteArrayOutputStream()
        var held = 0
        var bits = 0
        for (c in codes) {
            held = held or (c shl bits); bits += 3
            while (bits >= 8) { packed.write(held and 0xff); held = held shr 8; bits -= 8 }
        }
        if (bits > 0) packed.write(held)
        bytes(2)
        for (block in packed.toByteArray().toList().chunked(255)) { bytes(block.size); out.write(block.toByteArray()) }
        bytes(0)
    }
    bytes(0x3B)
    return out.toByteArray()
}

/** A GIF of one colour after another, each [hundredths] long. */
internal fun flashing(colours: String, hundredths: Int, again: Int? = 0, w: Int = 40, h: Int = 20): ByteArray =
    testGif(w, h, *colours.map { GifFrame("$it".repeat(w * h), hundredths, w, h) }.toTypedArray(), again = again)

/** The colour of the middle of a picture, as in [GifFrame.pixels]. */
internal fun ImageBitmap.middle(): Char = colours(width / 2, height / 2, 1, 1).single()

private fun ImageBitmap.colours(x: Int = 0, y: Int = 0, w: Int = width, h: Int = height): String =
    IntArray(w * h).also { readPixels(it, x, y, w, h) }.map { c ->
        val (a, r, g) = listOf(c ushr 24, c shr 16 and 0xff, c shr 8 and 0xff)
        val b = c and 0xff
        when {
            a < 128 -> '.'
            r > 180 && g < 80 && b < 80 -> 'r'
            g > 180 && r < 80 && b < 80 -> 'g'
            b > 180 && r < 80 && g < 80 -> 'b'
            else -> '?'
        }
    }.joinToString("")

/** GIFs and WebPs that move, on the desktop: every one made here. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MovingPictureTest {
    // --- Frames ---

    /** Each way a frame can build on those before it, in a picture of 3×1. */
    private val layered = testGif(3, 1,
        GifFrame("rrr", 10, 3, 1),
        GifFrame("g", 10, 1, 1, x = 1, then = GifFrame.UNDO),
        GifFrame("b", 10, 1, 1, x = 2, then = GifFrame.CLEAR),
        GifFrame("g.", 10, 2, 1, then = GifFrame.UNDO),
        GifFrame("b", 10, 1, 1, x = 1))

    private val layers = listOf("rrr", "rgr", "rrb", "gr.", "rb.")

    @Test
    fun aFrameBuildsOnThoseBeforeItAndTheSecondTimeThroughIsAsTheFirst() {
        MovingPicture.of(layered)!!.use { m ->
            assertEquals(5, m.count)
            repeat(2) { time -> layers.forEachIndexed { i, look -> assertEquals(look, m.draw(i)!!.colours(), "time $time, frame $i") } }
        }
    }

    @Test
    fun aFrameIsDrawnAsWideAsItIsShown() {
        val gif = flashing("rb", 10, w = 400, h = 200)
        MovingPicture.of(gif, 100)!!.use { m ->
            val drawn = m.draw(1)!!
            assertEquals(100 to 50, drawn.width to drawn.height)
            assertEquals('b', drawn.middle())
        }
        MovingPicture.of(gif, 680)!!.use { assertEquals(400 to 200, it.draw(1)!!.let { d -> d.width to d.height }) }
    }

    @Test
    fun aStillPictureHasNothingToPlay() {
        assertNull(MovingPicture.of(flashing("r", 10)))
        for (format in listOf(EncodedImageFormat.PNG, EncodedImageFormat.JPEG, EncodedImageFormat.WEBP)) assertNull(MovingPicture.of(testPicture(60, 40, format)))
        assertNull(MovingPicture.of("GIF89a and nothing more".encodeToByteArray()))
        assertNull(MovingPicture.of(ByteArray(0)))
    }

    @Test
    fun aWebpThatMovesDoesHereToo() {
        val inks = listOf(org.jetbrains.skia.Color.RED, org.jetbrains.skia.Color.BLUE)
        val webp = movingWebp(64, 64, inks.map { testPicture(64, 64, EncodedImageFormat.WEBP, it) }, millis = 120)
        assertEquals(androidx.compose.ui.geometry.Size(64f, 64f), pictureSize(webp, "https://i.example/a.webp"))
        MovingPicture.of(webp)!!.use { m ->
            assertEquals(2, m.count)
            assertEquals(120, m.millis(0))
            assertNull(m.plays)
            // The top left quarter is the ink's
            assertEquals("rb", (0..1).map { m.draw(it)!!.colours(16, 16, 1, 1) }.joinToString(""))
        }
    }

    // --- Time ---

    /** What [gif] shows and when, in milliseconds, from when its first frame was on screen; [atMost] frames of it. */
    private suspend fun TestScope.played(gif: ByteArray, atMost: Int = 100): List<Pair<Long, Char>> {
        val shown = mutableListOf<Pair<Long, Char>>()
        val enough = CompletableDeferred<Unit>()
        val m = assertNotNull(MovingPicture.of(gif))
        val start = currentTime
        val job = launch {
            m.play(seen = {}, now = { currentTime * 1_000_000 }) {
                shown += currentTime - start to it.middle()
                if (shown.size == atMost) enough.complete(Unit)
            }
            enough.complete(Unit)
        }
        enough.await()
        job.cancel()
        job.join()
        m.close()
        return shown.take(atMost)
    }

    @Test
    fun eachFrameStaysAsLongAsTheGifSaysAndItGoesRoundForEver() = runTest {
        val gif = testGif(1, 1, GifFrame("r", 5, 1, 1), GifFrame("g", 20, 1, 1), GifFrame("b", 100, 1, 1))
        assertEquals(listOf(50L to 'g', 250L to 'b', 1250L to 'r', 1300L to 'g', 1500L to 'b', 2500L to 'r'), played(gif, 6))
    }

    @Test
    fun aFrameThatGivesNoTimeGetsATenthOfASecond() = runTest {
        assertEquals(listOf(100L to 'b', 200L to 'r', 300L to 'b'), played(flashing("rb", 0), 3))
        assertEquals(listOf(100L to 'b', 200L to 'r', 300L to 'b'), played(flashing("rb", 1), 3))
        assertEquals(listOf(20L to 'b', 40L to 'r', 60L to 'b'), played(flashing("rb", 2), 3))
    }

    @Test
    fun itPlaysAsOftenAsTheGifSaysAndEndsOnItsLastFrame() = runTest {
        assertEquals("brbrb", played(flashing("rb", 10, again = 2)).map { it.second }.joinToString(""))
        // One that doesn't say plays once, as in the browsers
        assertEquals("gb", played(flashing("rgb", 10, again = null)).map { it.second }.joinToString(""))
    }

    @Test
    fun aDamagedGifPlaysAsFarAsItIsGoodAndOneWithNoGoodSecondFrameStaysOnItsFirst() = runTest {
        val gif = flashing("rgb", 10, w = 100, h = 100)
        val frame = (gif.size - 40) / 3
        val cutInTheThird = gif.copyOf(gif.size - frame / 2)
        assertEquals("grgr", played(cutInTheThird, 4).map { it.second }.joinToString(""))
        val cutInTheSecond = gif.copyOf(gif.size - frame * 3 / 2)
        assertEquals(androidx.compose.ui.geometry.Size(100f, 100f), pictureSize(cutInTheSecond, "https://i.example/a.gif"))
        MovingPicture.of(cutInTheSecond)?.use { m -> m.play(seen = {}, now = { currentTime * 1_000_000 }) { error("showed a frame") } }
    }

    // --- In sight or not ---

    private class Window : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private fun SemanticsNodeInteraction.colour() = captureToImage().middle()

    /** Shows [gif] at the top of a box 200 high that scrolls, and hands [then] the window and the scroll, 0 being the top. */
    private fun sight(gif: ByteArray, then: ComposeUiTest.(window: Window, pictures: PostPictures, scrollTo: (Int) -> Unit) -> Unit) = runComposeUiTest {
        val url = "https://i.example/a.gif"
        val pictures = PostPictures(PictureStore(null) { _, _ -> gif }, "", 680, 1f)
        val window = Window()
        var at by mutableStateOf(0)
        setContent {
            CompositionLocalProvider(LocalPostPictures provides pictures, LocalLifecycleOwner provides window) {
                val scroll = rememberScrollState()
                LaunchedEffect(at) { scroll.scrollTo(at) }
                LaunchedEffect(Unit) { pictures.find(url) }
                Column(Modifier.requiredSize(200.dp).verticalScroll(scroll)) {
                    Bitmap(url, 40.dp, ReaderLook(LightPalette.reader, TextOptions()), Modifier.size(40.dp, 20.dp), "")
                    Box(Modifier.size(100.dp, 1000.dp))
                }
            }
        }
        waitUntil { onAllNodesWithTag("pictureDrawn").fetchSemanticsNodes().isNotEmpty() }
        then(window, pictures) { at = it }
    }

    /** Lets Rex's clock run far past the end of the GIF's first frame, and gives any decoding the time to happen. */
    private fun ComposeUiTest.aLongWhile() = repeat(20) {
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        Thread.sleep(10)
    }

    /** Red and then green for two seconds each, and then blue for good. */
    private val once = flashing("rgb", 200, again = null)

    /** That [once] was stopped on its red: what was due comes, and then the rest in its own time, not all at once. */
    private fun ComposeUiTest.goesOn() {
        for (c in "gb") waitUntil("it goes on to $c", 10_000) { onNodeWithTag("pictureDrawn").colour() == c }
    }

    @Test
    fun itPlaysWhereItIsShown() = sight(flashing("rgb", 10)) { _, _, _ ->
        val picture = onNodeWithTag("pictureDrawn")
        // Round more than once: each frame is new on screen, though the bitmaps take turns
        for (c in "gbrgbr") waitUntil("it is $c", 10_000) { picture.colour() == c }
    }

    @Test
    fun itStopsWhileScrolledOutOfSightAndGoesOnFromThere() = sight(once) { _, _, scrollTo ->
        scrollTo(500)
        waitForIdle()
        aLongWhile()
        scrollTo(0)
        goesOn()
    }

    @Test
    fun itStopsWhileTheWindowIsMinimisedOrSomethingIsOverThePost() {
        val hide = listOf<(Window, PostPictures, Boolean) -> Unit>(
            { window, _, hidden -> window.lifecycle.currentState = if (hidden) Lifecycle.State.CREATED else Lifecycle.State.RESUMED },
            { _, pictures, hidden -> pictures.covered = hidden },
        )
        for (way in hide) sight(once) { window, pictures, _ ->
            runOnUiThread { way(window, pictures, true) }
            waitForIdle()
            aLongWhile()
            assertEquals('r', onNodeWithTag("pictureDrawn").colour())
            runOnUiThread { way(window, pictures, false) }
            goesOn()
        }
    }

    @Test
    fun aWindowThatIsOnlyBehindAnotherStillPlays() = sight(once) { window, _, _ ->
        runOnUiThread { window.lifecycle.currentState = Lifecycle.State.STARTED }
        waitUntil("it plays", 10_000) { onNodeWithTag("pictureDrawn").colour() == 'b' }
        assertTrue(window.lifecycle.currentState == Lifecycle.State.STARTED)
    }

    /** A WebP that shows [pictures], WebPs themselves, for [millis] each, for ever. */
    private fun movingWebp(w: Int, h: Int, pictures: List<ByteArray>, millis: Int): ByteArray {
        fun le(n: Int, size: Int) = ByteArray(size) { (n shr (8 * it)).toByte() }
        fun chunk(name: String, body: ByteArray) = name.encodeToByteArray() + le(body.size, 4) + body + ByteArray(body.size % 2)
        /** The chunks of [webp] that hold its pixels, as they are. */
        fun pixels(webp: ByteArray): ByteArray {
            var kept = ByteArray(0)
            var at = 12
            while (at + 8 <= webp.size) {
                val size = (0..3).sumOf { (webp[at + 4 + it].toInt() and 0xff) shl (8 * it) }
                val end = minOf(at + 8 + size + size % 2, webp.size)
                if (webp.copyOfRange(at, at + 4).decodeToString() in setOf("ALPH", "VP8 ", "VP8L")) kept += webp.copyOfRange(at, end)
                at = end
            }
            return kept
        }
        val body = chunk("VP8X", le(0x12, 4) + le(w - 1, 3) + le(h - 1, 3)) + chunk("ANIM", le(0, 4) + le(0, 2)) +
            pictures.fold(ByteArray(0)) { all, p -> all + chunk("ANMF", le(0, 6) + le(w - 1, 3) + le(h - 1, 3) + le(millis, 3) + le(0, 1) + pixels(p)) }
        return "RIFF".encodeToByteArray() + le(body.size + 4, 4) + "WEBP".encodeToByteArray() + body
    }
}
