package io.github.reosam.rex.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.local.FeedFetchException
import io.github.reosam.rex.local.FeedFetcher
import io.github.reosam.rex.local.FeedResponse
import io.github.reosam.rex.local.parseOpml
import io.github.reosam.rex.source.SourceException
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SubscriptionsUiTest {
    /** Two made-up blogs, answered from memory. */
    private val fetcher = FeedFetcher { url, _, _ ->
        val body = when (url) {
            "https://cats.example" -> """<html><head><link rel="alternate" type="application/rss+xml" href="/rss"></head></html>"""
            "https://cats.example/rss" -> rss("Cats weekly", "On whiskers")
            "https://dogs.example/feed" -> rss("Dogs daily", "On tails")
            else -> throw FeedFetchException("the site answered 404")
        }
        FeedResponse.Fetched(url, null, null, null, body.encodeToByteArray())
    }

    private fun rss(title: String, post: String) =
        "<rss version=\"2.0\"><channel><title>$title</title><link>https://example/</link>" +
            "<item><guid>1</guid><title>$post</title><link>https://example/1</link>" +
            "<pubDate>Mon, 11 Jan 2027 10:00:00 GMT</pubDate></item></channel></rss>"

    @Test
    fun addABlogAndImportAndExportOpml() = runComposeUiTest {
        val rex = RexApp(jvmDatabase(null), MemorySecretStore(), { 1_800_000_000_000L }, feedFetcher = fetcher)
        rex.startOnThisPhone()
        val platform = RecordingPlatform()
        setContent { App(rex, platform) }
        onNodeWithTag("settings").performClick()

        // Import OPML says what it did
        platform.fileToOpen = """<opml version="2.0"><body><outline text="Dogs daily" xmlUrl="https://dogs.example/feed"/></body></opml>"""
        onNodeWithTag("importOpml").performScrollTo().performClick()
        onNodeWithTag("opmlMessage").assertTextContains("Added 1 blog.", substring = true)
        onNodeWithTag("importOpml").performScrollTo().performClick()
        onNodeWithTag("opmlMessage").assertTextContains("Added 0 blogs. 1 was already subscribed.")

        // Add a blog by its site address: the feed is found and shown with its newest post
        onNodeWithTag("addBlog").performScrollTo().performClick()
        onNodeWithTag("addBlogAddress").performTextInput("cats.example")
        onNodeWithTag("addBlogFind").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("foundFeed-0") }
        onNodeWithText("Cats weekly").assertExists()
        onNodeWithText("Newest: On whiskers", substring = true).assertExists()
        onNodeWithTag("subscribe-0").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("unsubscribe") }
        val cats = rex.subscribedAt("https://cats.example/rss")!!
        assertEquals("Cats weekly", rex.repo.feed(cats)?.title)

        // Exported subscriptions hold both blogs
        onNodeWithTag("back").performClick()
        onNodeWithTag("exportOpml").performScrollTo().performClick()
        val (name, text) = platform.savedFiles.last()
        assertTrue(name.endsWith(".opml"), name)
        assertEquals(setOf("https://cats.example/rss", "https://dogs.example/feed"),
            parseOpml(text.encodeToByteArray()).map { it.feedUrl }.toSet())

        // Looking it up again says you follow it, with the way to its page; nothing is subscribed
        onNodeWithTag("addBlog").performScrollTo().performClick()
        onNodeWithTag("addBlogAddress").performTextInput("cats.example")
        onNodeWithTag("addBlogFind").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("foundFeed-0") }
        onNodeWithText("You follow this blog").assertExists()
        onNodeWithTag("subscribe-0").assertDoesNotExist()
        onNodeWithTag("openFollowed-0").performClick()
        onNodeWithTag("blogLevel").assertExists()
        // Back goes to Settings, where Add a blog was opened
        onNodeWithTag("back").performClick()
        onNodeWithTag("mode").assertExists()
    }

    @Test
    fun aFollowedBlogsSiteSaysSoWithoutFetchingAndItsOtherFeedsCanStillBeFound() = runComposeUiTest {
        val asked = mutableListOf<String>()
        val feeds = FeedFetcher { url, _, _ ->
            asked += url
            val body = when (url) {
                "https://two-feeds.example/" -> """<html><head><link rel="alternate" type="application/rss+xml" href="/essays">
                    <link rel="alternate" type="application/rss+xml" href="/links"></head></html>"""
                "https://two-feeds.example/essays" -> rss("Essays", "A long one").replace("https://example/", "https://www.two-feeds.example/")
                "https://two-feeds.example/links" -> rss("Links", "A short one").replace("https://example/", "https://www.two-feeds.example/")
                else -> throw FeedFetchException("the site answered 404")
            }
            FeedResponse.Fetched(url, null, null, null, body.encodeToByteArray())
        }
        val rex = RexApp(jvmDatabase(null), MemorySecretStore(), { 1_800_000_000_000L }, feedFetcher = feeds)
        rex.startOnThisPhone()
        val essays = runBlocking { rex.addBlog(rex.findFeeds("https://two-feeds.example/essays").single()) }
        asked.clear()
        var opened: Long? = null
        // As a page shared with Rex arrives: the address is filled in and looked up at once
        setContent { AddBlogScreen(rex, onAdded = { }, onOpenBlog = { opened = it }, initialAddress = "https://two-feeds.example/") }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("followed") }
        onNodeWithTag("addBlogAddress").assertTextContains("https://two-feeds.example/")
        onNodeWithText("You follow this blog").assertExists()
        assertEquals(emptyList(), asked, "nothing is fetched for a blog you follow")
        onNodeWithTag("openFollowed").performClick()
        assertEquals(essays, opened)

        onNodeWithTag("otherFeeds").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("foundFeed-1") }
        onNodeWithTag("openFollowed-0").assertExists()
        onNodeWithTag("subscribe-0").assertDoesNotExist()
        onNodeWithTag("subscribe-1").assertExists()
    }

    @Test
    fun unsubscribeOffersUndo() = runComposeUiTest {
        val rex = RexApp(jvmDatabase(null), MemorySecretStore(), { 1_800_000_000_000L }, feedFetcher = fetcher)
        rex.startOnThisPhone()
        val dogs = runBlocking { rex.addBlog(rex.findFeeds("https://dogs.example/feed").single()) }
        val platform = RecordingPlatform()
        setContent { App(rex, platform) }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(androidx.compose.ui.test.hasText("Dogs daily")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Dogs daily").performClick()
        onNodeWithTag("unsubscribe").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagExists("snackbar") && runCatching { onNodeWithText("Undo").assertExists() }.isSuccess }
        onNodeWithText("Unsubscribed from Dogs daily").assertExists()
        assertTrue(rex.repo.home(3).none { it.title == "Dogs daily" })
        onNodeWithText("Undo").performClick()
        waitUntil(timeoutMillis = 5_000) { rex.repo.home(3).any { it.title == "Dogs daily" } }
        assertEquals(dogs, rex.subscribedAt("https://dogs.example/feed"))
    }

    private val server = FakeFeedSource().apply {
        addFeed(1, "Dogs daily"); addEntry(1, 1, published = 1_799_000_000_000L, starred = true)
        addFeed(2, "Cats weekly"); addEntry(2, 2, published = 1_799_000_000_000L)
    }

    private fun withMiniflux(): RexApp = testApp(server).also { rex ->
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.waitForText(text: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodes(androidx.compose.ui.test.hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun androidx.compose.ui.test.ComposeUiTest.unsubscribeFromDogs() {
        onNodeWithTag("unsubscribe").performClick()
        waitForText("Its 1 saved post goes too, on your server as well.")
        onNodeWithTag("confirmUnsubscribe").performClick()
        waitForText("Unsubscribing from Dogs daily")
    }

    @Test
    fun withMinifluxUnsubscribeAsksWhenSavedPostsWouldGoAndOffersUndo() = runComposeUiTest {
        val rex = withMiniflux()
        setContent { App(rex, RecordingPlatform()) }
        waitForText("Dogs daily")
        onNodeWithText("Dogs daily").performClick()
        // Cancelled: nothing happens
        onNodeWithTag("unsubscribe").performClick()
        waitForText("Its 1 saved post goes too")
        onNodeWithText("Cancel").performClick()
        onNodeWithTag("confirmUnsubscribe").assertDoesNotExist()
        assertTrue(rex.repo.home(3).any { it.title == "Dogs daily" })

        unsubscribeFromDogs()
        assertTrue(rex.repo.home(3).none { it.title == "Dogs daily" })
        assertEquals(emptyList(), server.deletions)
        onNodeWithText("Undo").performClick()
        waitUntil(timeoutMillis = 5_000) { rex.repo.home(3).any { it.title == "Dogs daily" } }
        mainClock.advanceTimeBy(60_000)
        waitForIdle()
        assertEquals(emptyList(), server.deletions)
    }

    @Test
    fun withMinifluxAndNoSavedPostsThereIsNoQuestion() = runComposeUiTest {
        val rex = withMiniflux()
        setContent { App(rex, RecordingPlatform()) }
        waitForText("Cats weekly")
        onNodeWithText("Cats weekly").performClick()
        onNodeWithTag("unsubscribe").performClick()
        waitForText("Unsubscribing from Cats weekly")
        onNodeWithTag("confirmUnsubscribe").assertDoesNotExist()
        mainClock.advanceTimeBy(11_000)
        waitUntil(timeoutMillis = 5_000) { server.deletions == listOf(2L) && rex.repo.feed(2) == null }
        onNodeWithText("Dogs daily").assertExists()
    }

    @Test
    fun withMinifluxOfflineTheBlogStaysHiddenAndTheScreenSaysSo() = runComposeUiTest {
        val rex = withMiniflux()
        setContent { App(rex, RecordingPlatform()) }
        waitForText("Dogs daily")
        // From one of its posts: with the blog leaving, Back would have nothing to show, so Home is next
        onNodeWithText("Post 1").performClick()
        onNodeWithTag("readerBlogName").performClick()
        server.offline = true
        unsubscribeFromDogs()
        onNodeWithTag("tabHome").assertExists()
        mainClock.advanceTimeBy(11_000)
        waitForText("Your server hasn't deleted Dogs daily yet. Rex tries again at every sync.")
        onNodeWithText("Dogs daily").assertDoesNotExist()
        server.offline = false
        runBlocking { rex.sync() }
        assertEquals(listOf(1L), server.deletions)
    }

    @Test
    fun withMinifluxARefusalIsSaidOnceAndTheBlogIsBack() = runComposeUiTest {
        val rex = withMiniflux()
        server.refusal = SourceException.Unauthorized()
        rex.startUnsubscribing(1)
        // As in a sync nobody watched
        runBlocking { rex.finishUnsubscribing(1) }
        setContent { App(rex, RecordingPlatform()) }
        waitForText("Couldn't unsubscribe from Dogs daily, so it's back in Rex. The server refused the API key.")
        onNodeWithText("Dogs daily").assertExists()
        mainClock.advanceTimeBy(11_000)
        waitUntil(timeoutMillis = 5_000) { runBlocking { rex.notUnsubscribed.first() }.isEmpty() }
    }

    @Test
    fun withMinifluxARexClosedBeforeUndoRanOutOffersItAgain() = runComposeUiTest {
        val rex = withMiniflux()
        rex.startUnsubscribing(1)
        setContent { App(rex, RecordingPlatform()) }
        waitForText("Unsubscribing from Dogs daily")
        assertEquals(emptyList(), server.deletions)
        onNodeWithText("Undo").performClick()
        waitForText("Dogs daily")
        assertEquals(emptyList(), server.deletions)
    }

    @Test
    fun onTheDesktopWithMinifluxABlogCanBeAddedAndExportStays() = runComposeUiTest {
        val rex = testApp()
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        val platform = RecordingPlatform(desktop = true)
        setContent { App(rex, platform) }
        onNodeWithTag("settings").performClick()
        onNodeWithTag("importOpml").assertDoesNotExist()
        onNodeWithTag("exportOpml").performScrollTo().performClick()
        assertTrue(platform.savedFiles.last().first.endsWith(".opml"))
        onNodeWithTag("addBlog").performScrollTo().performClick()
        onNodeWithTag("addBlogAddress").assertExists()
        // Only Android has a share sheet to mention
        onNodeWithTag("sharingHint").assertDoesNotExist()
    }
}

@OptIn(ExperimentalTestApi::class)
private fun androidx.compose.ui.test.ComposeUiTest.onAllNodesWithTagExists(tag: String): Boolean =
    onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
