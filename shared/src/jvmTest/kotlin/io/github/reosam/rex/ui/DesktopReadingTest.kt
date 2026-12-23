package io.github.reosam.rex.ui

import io.github.reosam.rex.data.ReaderPost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What CI's test-server job asks of the desktop's reader over the real posts (RealPostsTest), on made-up ones. */
class DesktopReadingTest {
    private val words = "A sentence of the post, with <b>weight</b> and <a href=\"https://a.example\">a link</a> in it. "
    private val parts = listOf(
        "<p>%d. ${words.repeat(4)}</p>", "<h2>Part %d</h2>", "<p>%d. $words</p>",
        "<ul><li>One, %d</li><li>${words.repeat(2)}</li></ul>", "<blockquote><p>%d. ${words.repeat(3)}</p></blockquote>",
        "<img src=\"https://i.example/%d.png\" alt=\"A picture\" width=\"900\" height=\"600\">",
        "<table><tr><th>A</th><th>B %d</th></tr><tr><td>1</td><td>$words</td></tr></table>", "<pre>line\nline %d\nline</pre>",
    )

    private fun post(id: Long, length: Int) = ReaderPost(id, 1, "A blog", "A post", "https://a.example/$id", "Someone",
        1_800_000_000_000L, false, false, (1..length).joinToString("") { parts[it % parts.size].format(it) })

    @Test
    fun aPostIsLeftAndFoundAgainAtTheSamePixels() = DesktopReading().use { reading ->
        for ((id, length) in listOf(1, 9, 60, 400).withIndex()) for (place in listOf(0.0, 0.3, 0.77, 1.0)) {
            val p = post(id.toLong(), length)
            val what = "a post of $length blocks at $place"
            reading.open(p, place)
            val before = reading.picture()
            val left = reading.leave()
            // One that fits the window has no other place than its top
            if (length > 9) assertEquals(place, left, 0.01, what) else assertTrue(left in 0.0..1.0, what)
            reading.open(p, left)
            assertTrue(DesktopReading.same(before, reading.picture()), "$what, left at $left, opens elsewhere")
            if (length == 400) {
                reading.open(p, left + if (left > 0.5) -0.01 else 0.01)
                assertFalse(DesktopReading.same(before, reading.picture()), "the pictures tell one place from another")
            }
        }
    }

    /** The window's top or bottom then stands in the space above the title or under the last line, where no words tell one place from another. */
    @Test
    fun aPostHardlyLongerThanTheWindowIsFoundAgainToo() = DesktopReading().use { reading ->
        var scrolled = 0
        for (length in 9..14) for (place in listOf(0.1, 0.5, 0.9)) {
            val p = post(1, 0).copy(content = "<p>A line.</p>".repeat(length))
            reading.open(p, place)
            val before = reading.picture()
            val left = reading.leave()
            if (left > 0.0) scrolled++
            reading.open(p, left)
            assertTrue(DesktopReading.same(before, reading.picture()), "$length lines at $place, left at $left, open elsewhere")
        }
        assertTrue(scrolled in 1..17, "some of them fit and some don't: $scrolled")
    }
}
