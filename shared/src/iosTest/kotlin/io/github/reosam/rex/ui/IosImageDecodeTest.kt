package io.github.reosam.rex.ui

import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The iPhone image viewer's decoding, with Skia, on images made here (nothing is fetched). */
class IosImageDecodeTest {
    private fun picture(w: Int, h: Int, format: EncodedImageFormat, transparent: Boolean): ByteArray {
        val surface = Surface.makeRasterN32Premul(w, h)
        if (!transparent) surface.canvas.clear(Color.WHITE)
        surface.canvas.drawRect(Rect.makeXYWH(2f, 2f, w / 2f, h / 2f), Paint().apply { color = Color.RED })
        return surface.makeImageSnapshot().encodeToData(format, 90)!!.bytes
    }

    @Test
    fun aPngWithTransparentPartsSitsOnAWhiteCard() {
        val shown = assertIs<ViewerImage.Shown>(decodeImage(picture(40, 30, EncodedImageFormat.PNG, true), "image/png", "https://i.example/a.png", 1000))
        assertEquals(40, shown.width)
        assertEquals(30, shown.height)
        assertTrue(shown.onCard)
    }

    @Test
    fun aJpegIsShownAsItIsAndAWebpToo() {
        val jpeg = assertIs<ViewerImage.Shown>(decodeImage(picture(64, 48, EncodedImageFormat.JPEG, false), "image/jpeg", "https://i.example/a.jpg", 1000))
        assertFalse(jpeg.onCard)
        assertIs<ViewerImage.Shown>(decodeImage(picture(64, 48, EncodedImageFormat.WEBP, false), "", "https://i.example/a", 1000))
    }

    @Test
    fun aVeryLargeImageIsDrawnAtTwiceTheScreen() {
        val shown = assertIs<ViewerImage.Shown>(decodeImage(picture(2000, 1000, EncodedImageFormat.PNG, false), "image/png", "https://i.example/a.png", 400))
        assertEquals(800, shown.width)
        assertEquals(400, shown.height)
    }

    @Test
    fun anSvgIsDrawnAtTheLongSideOnACardWithOrWithoutAViewBox() {
        val boxed = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 100"><rect width="100" height="50" fill="blue"/></svg>"""
        val shown = assertIs<ViewerImage.Shown>(decodeImage(boxed.encodeToByteArray(), "image/svg+xml", "https://i.example/a.svg", 600))
        assertEquals(600, shown.width)
        assertEquals(300, shown.height)
        assertTrue(shown.onCard)
        val sized = """<?xml version="1.0"?><svg xmlns="http://www.w3.org/2000/svg" width="50" height="100"><circle cx="25" cy="50" r="20"/></svg>"""
        val tall = assertIs<ViewerImage.Shown>(decodeImage(sized.encodeToByteArray(), "text/plain", "https://i.example/b", 600))
        assertEquals(300, tall.width)
        assertEquals(600, tall.height)
    }

    @Test
    fun somethingThatIsNoImageFailsWithAReport() {
        val failed = assertIs<ViewerImage.Failed>(decodeImage("<html>Not found</html>".encodeToByteArray(), "text/html", "https://i.example/a.png", 600))
        assertTrue(failed.report.startsWith("couldn't decode (text/html"), failed.report)
    }

    @Test
    fun cssColoursFromThePaletteAreRead() {
        assertEquals(androidx.compose.ui.graphics.Color(0xFF151514), cssColor("#151514"))
        assertEquals(androidx.compose.ui.graphics.Color(0xFFFFFFFF), cssColor("#fff"))
        assertEquals(androidx.compose.ui.graphics.Color.Black, cssColor("transparent"))
    }
}
