package io.github.reosam.rex.ui

import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A made-up picture, [w] by [h]: nothing in these tests is fetched. */
internal fun testPicture(w: Int, h: Int, format: EncodedImageFormat = EncodedImageFormat.PNG, ink: Int = Color.BLUE): ByteArray {
    val surface = Surface.makeRasterN32Premul(w, h)
    surface.canvas.clear(Color.WHITE)
    surface.canvas.drawRect(Rect.makeXYWH(0f, 0f, w / 2f, h / 2f), Paint().apply { color = ink })
    return surface.makeImageSnapshot().encodeToData(format, 90)!!.bytes
}

/** The desktop's pictures: how large they're drawn, and what is kept on disk. */
class PictureStoreTest {
    private val folder: File = Files.createTempDirectory("rex-pictures").toFile()

    @AfterTest
    fun tidy() { folder.deleteRecursively() }

    // --- Sizes ---

    @Test
    fun aPictureIsItsOwnSizeOrTheColumnsWidthWhicheverIsSmaller() {
        assertEquals(Size(300f, 200f), pictureBox(null, null, Size(300f, 200f), 680f))
        assertEquals(Size(680f, 340f), pictureBox(null, null, Size(2000f, 1000f), 680f))
        // What the post says counts, but the picture keeps its own shape
        assertEquals(Size(150f, 100f), pictureBox(150, 300, Size(1500f, 1000f), 680f))
        assertEquals(Size(300f, 200f), pictureBox(null, 200, Size(1500f, 1000f), 680f))
        assertEquals(Size(680f, 340f), pictureBox(4000, null, Size(400f, 200f), 680f))
    }

    @Test
    fun thePlaceholderIsAsHighAsThePictureWillBe() {
        val sizes = listOf(Triple(1200, 800, 680f), Triple(1200, 800, 300f), Triple(90, 60, 680f), Triple(400, 3000, 680f))
        for ((w, h, column) in sizes) {
            assertEquals(pictureBox(w, h, Size(w.toFloat(), h.toFloat()), column), pictureBox(w, h, null, column), "$w×$h in $column")
        }
        // With no size in the post, room for a photograph the width of the text
        assertEquals(Size(600f, 400f), pictureBox(null, null, null, 600f))
    }

    @Test
    fun everyKindAndroidShowsIsMeasuredAndDrawn() {
        for (format in listOf(EncodedImageFormat.PNG, EncodedImageFormat.JPEG, EncodedImageFormat.WEBP)) {
            assertEquals(Size(60f, 40f), pictureSize(testPicture(60, 40, format), "https://i.example/a"), "$format")
            assertIs<ViewerImage.Shown>(decodeImage(testPicture(60, 40, format), "", "https://i.example/a", 500))
        }
        // Two frames of 2×1, the first red: decoded as a still picture, it is that one. MovingPicture plays the rest
        val gif = Base64.getDecoder().decode(TWO_FRAMES)
        assertEquals(Size(2f, 1f), pictureSize(gif, "https://i.example/a.gif"))
        val shown = assertIs<ViewerImage.Shown>(decodeImage(gif, "", "https://i.example/a.gif", 500))
        val pixel = IntArray(1).also { shown.bitmap.readPixels(it, width = 1, height = 1) }.single()
        assertEquals(0xFFFF0000.toInt(), pixel)
    }

    @Test
    fun anSvgHasItsOwnSizeOrOnlyItsShape() {
        fun svg(attributes: String) = """<svg xmlns="http://www.w3.org/2000/svg" $attributes><rect width="9" height="9"/></svg>""".encodeToByteArray()
        assertEquals(Size(120f, 60f), pictureSize(svg("width=\"120\" height=\"60px\" viewBox=\"0 0 10 5\""), "a"))
        assertEquals(Size(120f, 60f), pictureSize(svg("width=\"120\" viewBox=\"0 0 10 5\""), "a"))
        // As wide as the text, then
        val shape = pictureSize(svg("viewBox=\"0 0 10 5\""), "a")
        assertEquals(Size(680f, 340f), pictureBox(null, null, shape, 680f))
    }

    /** The pixels of an SVG with [inside] and [attributes], drawn 400 wide. */
    private fun drawn(inside: String, attributes: String = "viewBox=\"0 0 200 50\""): Pair<Int, IntArray> {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" $attributes>$inside</svg>""".encodeToByteArray()
        val shown = assertIs<ViewerImage.Shown>(decodeImage(svg, "", "a.svg", 400, ::drawSvg))
        assertEquals(400 to 100, shown.width to shown.height)
        return shown.width to IntArray(shown.width * shown.height).also { shown.bitmap.readPixels(it) }
    }

    @Test
    fun anSvgFillsItsPlaceHoweverItGivesItsSize() {
        for (attributes in listOf("viewBox=\"0 0 200 50\"", "width=\"200\" height=\"50\"", "width=\"40\" height=\"10\" viewBox=\"0 0 200 50\"",
            "width=\"100%\" height=\"100%\" viewBox=\"0 0 200 50\"")) {
            val (w, pixels) = drawn("<rect x=\"190\" y=\"40\" width=\"10\" height=\"10\" fill=\"#ff0000\"/>", attributes)
            assertEquals(0xFFFF0000.toInt(), pixels[95 * w + 395], attributes)
            assertEquals(0, pixels[5 * w + 5], attributes)
        }
    }

    @Test
    fun aChartsWordsAndStylesAreDrawn() {
        fun ink(inside: String) = drawn(inside).second.count { it ushr 24 > 128 }
        assertEquals(0, ink(""))
        assertTrue(ink("<text x=\"10\" y=\"30\" font-size=\"20\" font-family=\"sans-serif\">Label</text>") > 100, "its labels show")
        val (w, pixels) = drawn("<style>.bar { fill: #00ff00 }</style><rect class=\"bar\" width=\"200\" height=\"50\"/>")
        assertEquals(0xFF00FF00.toInt(), pixels[50 * w + 200])
    }

    @Test
    fun nothingAnSvgPointsToIsRead() {
        val file = File(folder, "local.png").apply { writeBytes(testPicture(50, 50, ink = Color.RED)) }
        val (_, pixels) = drawn("<image width=\"50\" height=\"50\" xlink:href=\"${file.toURI()}\"/><image width=\"50\" height=\"50\" href=\"${file.toURI()}\"/>")
        assertEquals(0, pixels.count { it != 0 && it ushr 16 and 0xff > 200 && it and 0xff < 50 })
        // A picture inside the file itself is part of it
        val inside = Base64.getEncoder().encodeToString(file.readBytes())
        assertTrue(drawn("<image width=\"50\" height=\"50\" href=\"data:image/png;base64,$inside\"/>").second.count { it == 0xFFFF0000.toInt() } > 500)
    }

    @Test
    fun aFontInItsShortFormIsSpelledOut() {
        fun spelled(css: String) = fontsSpelledOut(css.encodeToByteArray()).decodeToString()
        assertEquals("<style>.a{font-style:normal;font-weight:bold;font-size:10px;font-family:Arial, 'Noto Sans'}</style>",
            spelled("<style>.a{font: bold 10px/1.4 Arial, 'Noto Sans'}</style>"))
        assertEquals("<g style=\"font-style:italic;font-weight:600;font-size:1.2em;font-family:sans-serif\">é", spelled("<g style=\"font:italic 600 1.2em sans-serif\">é"))
        val none = "<g style=\"font-size: 10px; font-family: a\">font: words</g>"
        assertEquals(none, spelled(none))
        fun ink(style: String) = drawn("<style>text { $style }</style><text x=\"10\" y=\"30\">Label</text>").second.count { it ushr 24 > 128 }
        assertEquals(ink("font-size: 8px; font-family: sans-serif"), ink("font: 8px sans-serif"))
    }

    @Test
    fun aBusyChartIsDrawnWhole() {
        val dots = (0 until 6_000).joinToString("") { "<path d=\"M${it % 200} ${it / 200}h1v1h-1z\" fill=\"#ff0000\"/>" }
        val (w, pixels) = drawn("$dots<text x=\"10\" y=\"45\" font-size=\"10\" fill=\"#0000ff\">Label</text>")
        assertEquals(0xFFFF0000.toInt(), pixels[50 * w + 390])
        assertTrue(pixels.any { it == 0xFF0000FF.toInt() })
    }

    // --- The folder ---

    @Test
    fun theFolderKeepsToItsLimitAndTheOldestGoFirst() {
        var clock = 1_800_000_000_000L
        val kept = ImageFolder(folder, limit = 10_000) { clock }
        fun size() = folder.listFiles()!!.sumOf { it.length() }
        for (i in 1..30) {
            clock += 60_000
            kept.write("https://i.example/$i", ByteArray(1_000) { i.toByte() })
            assertTrue(size() <= 10_000, "after $i: ${size()} bytes")
        }
        assertEquals(null, kept.read("https://i.example/1"))
        assertEquals(null, kept.read("https://i.example/20"))
        for (i in 22..30) assertContentEquals(ByteArray(1_000) { i.toByte() }, assertIs<ImageFolder.Kept>(kept.read("https://i.example/$i")).bytes)
        // Read again and again, the oldest is still the one fetched longest ago
        assertEquals(60_000L * 8, kept.read("https://i.example/22")!!.age)
        // One too large for the whole folder isn't kept, and drives nothing out
        kept.write("https://i.example/huge", ByteArray(10_001))
        assertEquals(null, kept.read("https://i.example/huge"))
        assertTrue(kept.read("https://i.example/30") != null)
        // The same address again takes the place of what was there
        kept.write("https://i.example/30", ByteArray(500))
        assertEquals(500, kept.read("https://i.example/30")!!.bytes.size)
    }

    @Test
    fun theFolderCountsWhatWasThereBeforeAndClearsOnlyItsOwn() {
        ImageFolder(folder, 10_000).write("https://i.example/a", ByteArray(6_000))
        File(folder, "someone-elses.txt").writeText("not a picture")
        val again = ImageFolder(folder, 10_000)
        again.write("https://i.example/b", ByteArray(6_000))
        assertEquals(1, folder.listFiles()!!.count { it.length() == 6_000L })
        again.clear()
        assertEquals(listOf("someone-elses.txt"), folder.list()!!.toList())
    }

    @Test
    fun aFolderThatCannotBeWrittenKeepsNothingAndStopsNothing() = runBlocking {
        // A file where the folder should be
        val blocked = File(folder, "file").apply { writeText("x") }
        val store = PictureStore(ImageFolder(blocked, 10_000)) { _, _ -> byteArrayOf(1, 2, 3) }
        assertContentEquals(byteArrayOf(1, 2, 3), store.bytes("https://i.example/a", ""))
        store.clear()
        assertTrue(blocked.isFile)
    }

    // --- Fetching ---

    @Test
    fun aPictureIsFetchedOnceThenComesFromTheFolder() = runBlocking {
        val asked = mutableListOf<Pair<String, String>>()
        val gate = CompletableDeferred<Unit>()
        val fetch: suspend (String, String) -> ByteArray = { url, from -> synchronized(asked) { asked += url to from }; gate.await(); byteArrayOf(7) }
        val store = PictureStore(ImageFolder(folder, 10_000), fetch)
        // Asked for twice at the same time, it's one download
        val both = List(2) { async { store.bytes("https://i.example/a", "https://blog.example/p") } }
        yield()
        gate.complete(Unit)
        both.forEach { assertContentEquals(byteArrayOf(7), it.await()) }
        store.bytes("https://i.example/a", "https://blog.example/p")
        // Another run of Rex finds it too
        PictureStore(ImageFolder(folder, 10_000), fetch).bytes("https://i.example/a", "")
        assertEquals(listOf("https://i.example/a" to "https://blog.example/p"), asked)
    }

    @Test
    fun anOldCopyIsFetchedAnewButServesWhenTheWebDoesNot() = runBlocking {
        val url = "https://i.example/a"
        val month = 30L * 24 * 60 * 60 * 1000
        ImageFolder(folder, 10_000) { System.currentTimeMillis() - month }.write(url, byteArrayOf(1))
        val offline = PictureStore(ImageFolder(folder, 10_000)) { _, _ -> throw IOException("offline") }
        assertContentEquals(byteArrayOf(1), offline.bytes(url, ""))
        assertContentEquals(byteArrayOf(2), PictureStore(ImageFolder(folder, 10_000)) { _, _ -> byteArrayOf(2) }.bytes(url, ""))
        assertContentEquals(byteArrayOf(2), offline.bytes(url, ""))
        assertFailsWith<IOException> { offline.bytes("https://i.example/other", "") }
        Unit
    }

    @Test
    fun picturesWrittenIntoThePostAreReadAndNothingButTheWebIsAsked() = runBlocking {
        val store = PictureStore(null) { url, _ -> error("asked for $url") }
        assertContentEquals("a+b c".encodeToByteArray(), store.bytes("data:image/svg+xml,a+b%20c", ""))
        assertContentEquals(byteArrayOf(1, 2, 3), store.bytes("data:image/png;base64,AQID", ""))
        for (url in listOf("file:///etc/passwd", "ftp://i.example/a.png", "data:nothing")) assertFailsWith<ImageProblem>(url) { store.bytes(url, "") }
        Unit
    }

    private companion object {
        /** A GIF of two frames, red then blue, 2×1. */
        const val TWO_FRAMES = "R0lGODlhAgABAPAAAP8AAAAA/yH5BAAKAAAALAAAAAACAAEAAAICBAoAIfkEAAoAAAAsAAAAAAIAAQAAAgJMCgA7"
    }
}
