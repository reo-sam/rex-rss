package io.github.reosam.rex.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class ImageSniffTest {
    private fun bytes(vararg head: Int, text: String = "") = head.map { it.toByte() }.toByteArray() + text.encodeToByteArray()

    @Test
    fun rasterFormatsAreKnownByTheirFirstBytesWhateverFollows() {
        // A PNG whose metadata mentions SVG is still a PNG (a phone showed one taken for SVG)
        assertEquals(Sniffed.Raster, sniff(bytes(0x89, text = "PNG\r\n\u001a\n...iTXt <svg xmlns=...> made in a vector app")))
        assertEquals(Sniffed.Raster, sniff(bytes(0xFF, 0xD8, 0xFF, 0xE0)))
        assertEquals(Sniffed.Raster, sniff("GIF89a".encodeToByteArray()))
        assertEquals(Sniffed.Raster, sniff("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".encodeToByteArray()))
        assertEquals(Sniffed.Raster, sniff(bytes(0, 0, 0, 0x1c, text = "ftypavif")))
    }

    @Test
    fun svgIsKnownByHowItsTextStarts() {
        assertEquals(Sniffed.Svg, sniff("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 4 2\"/>".encodeToByteArray()))
        assertEquals(Sniffed.Svg, sniff("\uFEFF\n  <?xml version=\"1.0\"?>\n<svg viewBox=\"0 0 1 1\"/>".encodeToByteArray()))
        assertEquals(Sniffed.Unknown, sniff("<html><body>Not found</body></html>".encodeToByteArray()))
        assertEquals(Sniffed.Unknown, sniff(ByteArray(0)))
    }
}
