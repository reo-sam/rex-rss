package io.github.reosam.rex.ui

import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.ByteArrayOutputStream

/** Icons drawn for the tests; none is any site's. */
internal object MadeUpIcons {
    const val ORANGE = 0xFFE8792B.toInt()
    const val NAVY = 0xFF101050.toInt()

    fun png(w: Int = 32, h: Int = 32, draw: (Canvas) -> Unit): ByteArray {
        val surface = Surface.makeRasterN32Premul(w, h)
        draw(surface.canvas)
        return surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    private fun paint(ink: Int) = Paint().apply { color = ink; isAntiAlias = true }

    /** A white disc on a square of [ink]: an icon that brings its own ground. */
    fun square(ink: Int = ORANGE, size: Int = 32) = png(size, size) {
        it.clear(ink)
        it.drawCircle(size / 2f, size / 2f, size / 4f, paint(Color.WHITE))
    }

    /** A thick ring of [ink] on nothing, as many sites' drawings for white pages are. */
    fun ring(ink: Int) = png {
        it.drawCircle(16f, 16f, 12f, paint(ink).apply { mode = PaintMode.STROKE; strokeWidth = 6f })
    }

    const val STAR_SVG = "<!-- Drawn for a test --><svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\">" +
        "<path fill=\"#2a9d5c\" d=\"M12 1l3.4 7 7.6 1.1-5.5 5.4 1.3 7.6L12 18.5 5.2 22.1l1.3-7.6L1 9.1 8.6 8z\"/></svg>"

    private fun ByteArrayOutputStream.little(value: Int, bytes: Int) = repeat(bytes) { write(value ushr (8 * it) and 0xff) }

    /** An .ico of one size, holding [picture] as it is: a PNG, or a bitmap from [bitmap]. */
    fun ico(size: Int, picture: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        little(0, 2); little(1, 2); little(1, 2)
        write(size); write(size); write(0); write(0)
        little(1, 2); little(32, 2); little(picture.size, 4); little(22, 4)
        write(picture)
    }.toByteArray()

    /** The older kind of picture inside an .ico: 32 bits a dot from the bottom up, then a mask, here all clear. */
    fun bitmap(size: Int, ink: Int): ByteArray = ByteArrayOutputStream().apply {
        little(40, 4); little(size, 4); little(size * 2, 4); little(1, 2); little(32, 2)
        repeat(6) { little(0, 4) }
        repeat(size * size) { little(ink, 4) }
        repeat(size * ((size + 31) / 32 * 4)) { write(0) }
    }.toByteArray()

    val banner = png(120, 30) { it.drawRect(Rect.makeWH(120f, 30f), paint(ORANGE)) }
    val dot = png(1, 1) { it.clear(ORANGE) }
    val blank = png { }
}
