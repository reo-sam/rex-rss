package io.github.reosam.rex.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The letter a blog without an icon of its own shows, and which files count as icons, before any is decoded. */
class TileLetterTest {
    @Test
    fun theFirstLetterOrDigitOfTheNameInAnyScript() {
        val expected = mapOf(
            "Paper Moon" to "P", "paper moon" to "P", "3 Rivers Review" to "3", "  spaced" to "S",
            "\"Quoted\"" to "Q", "«Обзор»" to "О", "…and so on" to "A", "#hashtag" to "H", "\uD83E\uDD8A Fox Tales" to "F",
            "écrits" to "É", "ßharp" to "ß", "हिन्दी चिट्ठा" to "ह", "اردو بلاگ" to "ا", "日本語" to "日", "ქართული" to "ქ",
        )
        for ((name, letter) in expected) assertEquals(letter, tileLetter(name), name)
    }

    @Test
    fun aNameWithNoLetterGivesItsFirstSignAndABlankOneNothing() {
        assertEquals("\u2605", tileLetter(" \u2605\u2605\u2605"))
        assertEquals("\uD83E\uDD8A", tileLetter("\uD83E\uDD8A\uD83E\uDD8A"))
        assertEquals("", tileLetter("  "))
        assertEquals("", tileLetter(""))
    }

    private fun svg(inside: String, before: String = "") = "$before<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 9 9\">$inside</svg>"

    @Test
    fun iconFilesAreKnownByTheirFirstBytes() {
        fun kind(vararg head: Int) = iconKind(ByteArray(40).also { b -> head.forEachIndexed { i, v -> b[i] = v.toByte() } })
        assertEquals(Sniffed.Raster, kind(0, 0, 1, 0, 1, 0))
        assertEquals(Sniffed.Raster, kind(0x89, 'P'.code, 'N'.code, 'G'.code))
        assertEquals(Sniffed.Raster, kind('B'.code, 'M'.code))
        assertEquals(Sniffed.Unknown, kind(0, 0, 2, 0), "a cursor")
        assertEquals(Sniffed.Svg, iconKind(svg("<circle r='4'/>").encodeToByteArray()))
        assertEquals(Sniffed.Svg, iconKind(svg("<circle r='4'/>", before = "<!-- Drawn by hand -->\n").encodeToByteArray()))
        assertEquals(Sniffed.Unknown, iconKind("<html><body>Not found <svg></svg></body></html>".encodeToByteArray()))
        assertEquals(Sniffed.Unknown, iconKind(ByteArray(0)))
    }

    @Test
    fun anSvgMadeToExhaustWhatDrawsItIsLeftAlone() {
        assertTrue(isPlainSvg(svg("<g><path d='M0 0h9'/><text a=\"1>2\">a</text></g><!-- <g><g> --><style><![CDATA[ g > path {} ]]></style>")))
        assertFalse(isPlainSvg("<!DOCTYPE svg [<!ENTITY a \"aaaa\"><!ENTITY b \"&a;&a;&a;\">]>" + svg("<text>&b;</text>")))
        assertFalse(isPlainSvg(svg("<g>".repeat(5_000) + "</g>".repeat(5_000))))
        assertFalse(isPlainSvg(svg("<g id='a'>" + "<use href='#b'/>".repeat(40) + "</g>")))
        assertFalse(isPlainSvg(svg("<svg:use href='#b'/>".repeat(40))))
        assertFalse(isPlainSvg("<svg><g fill=\"never closed>"))
    }
}
