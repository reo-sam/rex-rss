package io.github.reosam.rex.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReaderNavigationTest {
    private val page = pageKey("https://blog.example/p")

    @Test
    fun theAppsOwnLoadOfThePageIsAllowedWithOrWithoutAPlace() {
        assertEquals(ReaderNav.Load, readerNavigation("https://blog.example/p", tapped = false, mainFrame = true, page = page))
        assertEquals(ReaderNav.Load, readerNavigation("https://blog.example/p#fn%3A1", tapped = false, mainFrame = true, page = page))
        assertEquals(ReaderNav.Load, readerNavigation("about:blank", tapped = false, mainFrame = true, page = page))
    }

    @Test
    fun aTappedLinkToAPlaceInThePostStaysInThePage() {
        assertEquals(ReaderNav.InPage, readerNavigation("https://blog.example/p#section-2", tapped = true, mainFrame = true, page = page))
    }

    @Test
    fun everyOtherTappedLinkGoesToTheApp() {
        for (url in listOf("https://blog.example/p", "https://elsewhere.example/#x", "rex-note:fn1", "rex-image:https%3A%2F%2Fi.example%2Fa.png",
            "rex-action:dislike", "mailto:a@b.example", "tel:123", "javascript:alert(1)")) {
            assertEquals(ReaderNav.Route, readerNavigation(url, tapped = true, mainFrame = true, page = page), url)
        }
        // target="_blank", even to a place in the post
        assertEquals(ReaderNav.Route, readerNavigation("https://blog.example/p#x", tapped = true, mainFrame = false, page = page))
    }

    @Test
    fun aPageNeverNavigatesByItself() {
        // A refresh tag, a form, a frame: none is a tapped link and none is the app's own load
        assertEquals(ReaderNav.Block, readerNavigation("https://elsewhere.example/", tapped = false, mainFrame = true, page = page))
        assertEquals(ReaderNav.Block, readerNavigation("https://blog.example/p", tapped = false, mainFrame = false, page = page))
        assertEquals(ReaderNav.Block, readerNavigation("rex-action:dislike", tapped = false, mainFrame = true, page = page))
    }

    @Test
    fun thePageKeyIsTheAddressAsTheWebViewWritesItWithoutAPlace() {
        assertEquals("https://blog.example/p", pageKey("https://blog.example/p#top"))
        assertEquals("about:blank", pageKey("about:blank"))
    }

    @Test
    fun thePreparedPageHasNoPinchZoom() {
        val post = io.github.reosam.rex.data.ReaderPost(1, 2, "Blog", "T", "https://blog.example/p", "", 0, false, false, "<p>x</p>")
        val page = preparedPage(readerHtml(post, LightReaderColors, ""))
        assertTrue("user-scalable=no" in page)
        assertFalse(FONT_BASE_URL in page)
    }
}
