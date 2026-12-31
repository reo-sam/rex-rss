package io.github.reosam.rex.local

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Where phone-only mode looks for a blog's icon, and in what order. Every page here is made up. */
class IconFinderTest {
    private fun page(head: String) = "<!doctype html><html><head>$head</head><body>Hello</body></html>".encodeToByteArray()

    private fun links(head: String, url: String = "https://blog.example/a/post") = iconLinksInPage(page(head), url)

    @Test
    fun aPagesIconsBestForASmallPlaceFirst() {
        assertEquals(
            listOf("https://blog.example/64.png", "https://blog.example/32.png", "https://blog.example/192.png", "https://blog.example/any.svg",
                "https://blog.example/touch.png", "https://blog.example/plain.ico", "https://blog.example/16.png", "https://blog.example/512.png"),
            links("""<link rel="shortcut icon" href="/plain.ico"><link rel="icon" sizes="16x16" href="/16.png">
                <link rel="apple-touch-icon" sizes="180x180" href="/touch.png"><link rel="icon" sizes="512x512" href="/512.png">
                <link rel="icon" sizes="192x192" href="/192.png"><link rel="ICON" type="image/svg+xml" href="/any.svg">
                <link rel="icon" sizes="32x32" href="/32.png"><link rel="icon" sizes="16x16 64x64" href="/64.png">"""),
        )
    }

    @Test
    fun otherLinksAreNoIconsAndOneForDarkFramesComesLast() {
        assertEquals(
            listOf("https://blog.example/a/day.png", "https://blog.example/a/night.png"),
            links("""<link rel="mask-icon" href="/mask.svg"><link rel="stylesheet" href="/icon.css"><link rel="icon" href="">
                <link rel="icon" href="javascript:alert(1)"><link rel="icon" sizes="32x32" media="(prefers-color-scheme: dark)" href="night.png">
                <link rel="icon" sizes="32x32" href="day.png"><link rel="icon" sizes="32x32" href="day.png">"""),
        )
        assertEquals(listOf("https://cdn.example/i/x.png"), links("<base href=\"https://cdn.example/i/\"><link rel=\"icon\" href=\"x.png\">"))
        assertEquals(listOf("data:image/png;base64,AQ=="), links("<link rel=\"icon\" href=\"data:image/png;base64,AQ==\">"))
        assertEquals(emptyList(), iconLinksInPage("not a page".encodeToByteArray(), "https://blog.example/"))
    }

    // Found where

    private val asked = mutableListOf<String>()
    private val site = mutableMapOf<String, ByteArray>()
    private var offline = false

    private val fetcher = FeedFetcher { url, _, _ ->
        asked += url
        if (offline) throw FeedFetchException("couldn't reach the site", noNetwork = true)
        FeedResponse.Fetched(url, null, null, null, site[url] ?: throw FeedFetchException("the site answered 404"))
    }

    // Stands for the decoder: a picture starts with a 1 and a wide one with a 2
    private val finder = IconFinder(fetcher, fetcher) { bytes, longest -> bytes.first() == 1.toByte() || bytes.first() == 2.toByte() && longest > 1.5f }

    private fun find(feedIcon: String = "", inPage: List<String> = emptyList(), siteUrl: String = "https://blog.example/") =
        runBlocking { finder.find(siteUrl, "https://feeds.example/blog.xml", feedIcon, inPage) }

    private fun found(result: IconFinder.Result) = assertIs<IconFinder.Result.Found>(result).picture.last().toInt()

    @Test
    fun thePageInHandThenTheFeedsOwnThenTheSitesPageThenItsFavicon() {
        site["https://blog.example/in-hand.png"] = byteArrayOf(1, 10)
        site["https://blog.example/feed.png"] = byteArrayOf(1, 20)
        site["https://blog.example/"] = page("<link rel=\"icon\" href=\"/page.png\">")
        site["https://blog.example/page.png"] = byteArrayOf(1, 30)
        site["https://blog.example/favicon.ico"] = byteArrayOf(1, 40)

        assertEquals(10, found(find("https://blog.example/feed.png", listOf("https://blog.example/in-hand.png"))))
        assertEquals(listOf("https://blog.example/in-hand.png"), asked, "the page isn't asked for again")
        assertEquals(20, found(find("https://blog.example/feed.png", listOf("https://blog.example/gone.png"))))
        assertEquals(30, found(find()))
        site["https://blog.example/page.png"] = "<html>".encodeToByteArray()
        assertEquals(40, found(find()))
    }

    @Test
    fun aFeedsWideLogoIsPassedOver() {
        site["https://blog.example/logo.png"] = byteArrayOf(2, 20)
        site["https://blog.example/"] = page("")
        site["https://blog.example/favicon.ico"] = byteArrayOf(1, 40)
        assertEquals(40, found(find("https://blog.example/logo.png")))
    }

    @Test
    fun aPictureWrittenIntoThePageNeedsNoRequest() {
        assertEquals(7, found(find(inPage = listOf("data:image/png;base64,AQc="))))
        assertEquals(emptyList(), asked)
    }

    @Test
    fun aFeedWithoutASiteIsLookedForWhereTheFeedIs() {
        site["https://feeds.example/favicon.ico"] = byteArrayOf(1, 40)
        assertEquals(40, found(find(siteUrl = "")))
    }

    @Test
    fun noneIsOneThingAndNotKnowingAnother() {
        site["https://blog.example/"] = page("<link rel=\"icon\" href=\"/gone.png\">")
        assertIs<IconFinder.Result.None>(find())
        site.clear()
        assertIs<IconFinder.Result.Trouble>(find())
        offline = true
        asked.clear()
        assertIs<IconFinder.Result.Trouble>(find())
        assertEquals(1, asked.size, "nothing more is asked of a site nothing answers from")
    }

    @Test
    fun onlyAFewOfAPagesIconsAreTried() {
        find(inPage = (1..9).map { "https://blog.example/$it.png" })
        assertEquals(3, asked.count { it.endsWith(".png") })
    }
}
