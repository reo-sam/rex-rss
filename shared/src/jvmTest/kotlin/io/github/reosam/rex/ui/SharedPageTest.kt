package io.github.reosam.rex.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import io.github.reosam.rex.source.RemoteFoundFeed
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A page shared with Rex from another app (M8), from the moment Android hands over its text. */
@OptIn(ExperimentalTestApi::class)
class SharedPageTest {
    private val asked = mutableListOf<String>()
    private val fetcher = FeedFetcher { url, _, _ ->
        asked += url
        val body = when (url) {
            "https://cats.example/whiskers" -> """<html><head><link rel="alternate" type="application/rss+xml" href="/rss"></head></html>"""
            "https://cats.example/rss" -> rss("Cats weekly", "On whiskers")
            "https://dogs.example/feed" -> rss("Dogs daily", "On tails")
            else -> throw FeedFetchException("the site answered 404")
        }
        FeedResponse.Fetched(url, null, null, null, body.encodeToByteArray())
    }

    private fun rss(title: String, post: String) =
        "<rss version=\"2.0\"><channel><title>$title</title>" +
            "<item><guid>1</guid><title>$post</title><link>https://example/1</link>" +
            "<pubDate>Mon, 11 Jan 2027 10:00:00 GMT</pubDate></item></channel></rss>"

    private fun phoneRex(db: io.github.reosam.rex.db.RexDatabase = jvmDatabase(null)) =
        RexApp(db, MemorySecretStore(), { 1_800_000_000_000L }, feedFetcher = fetcher)

    private fun ComposeUiTest.shows(tag: String) = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.waitFor(tag: String) = waitUntil(timeoutMillis = 5_000) { shows(tag) }

    @Test
    fun aSharedPageOpensAddABlogOverWhatWasShowingAndBackReturnsThere() = runComposeUiTest {
        val rex = phoneRex()
        rex.startOnThisPhone()
        runBlocking { rex.addBlog(rex.findFeeds("https://dogs.example/feed").single()) }
        setContent { App(rex, RecordingPlatform()) }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Dogs daily")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Dogs daily").performClick()
        waitFor("blogList")

        rex.share("On whiskers https://cats.example/whiskers")
        waitFor("foundFeed-0")
        onNodeWithTag("addBlogAddress").assertTextContains("https://cats.example/whiskers")
        onNodeWithTag("sharingHint").assertDoesNotExist() // they know
        onNodeWithText("Cats weekly").assertExists()
        assertNull(rex.sharedPage.value, "opened once")

        // A second share takes the first one's place: one Back returns to the blog that was open
        rex.share("https://dogs.example/feed")
        waitFor("followed")
        onNodeWithTag("addBlogAddress").assertTextContains("https://dogs.example/feed")
        onNodeWithTag("back").performClick()
        waitFor("blogList")
        onNodeWithTag("addBlogAddress").assertDoesNotExist()

        // Subscribing opens the new blog's page, and Back again returns to where the share arrived
        rex.share("https://cats.example/whiskers")
        waitFor("subscribe-0")
        onNodeWithTag("subscribe-0").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("On whiskers")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("back").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("On tails")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun sharedTextWithoutAnAddressSaysSoOnHome() = runComposeUiTest {
        val rex = phoneRex()
        rex.startOnThisPhone()
        setContent { App(rex, RecordingPlatform()) }
        onNodeWithTag("settings").performClick()
        rex.share("Just a thought")
        waitFor("tabHome")
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("What you shared has no web address in it.")).fetchSemanticsNodes().isNotEmpty() }
        assertNull(rex.sharedPage.value)
        assertEquals(emptyList(), asked)
    }

    @Test
    fun beforeRexIsSetUpTheAddressWaitsEvenIfRexIsClosedMeanwhile() = runComposeUiTest {
        val db = jvmDatabase(null)
        phoneRex(db).share("https://cats.example/whiskers")
        // Closed by Android and opened again: the same database, a new process
        val rex = phoneRex(db)
        setContent { App(rex, RecordingPlatform()) }
        onNodeWithTag("sharedWaiting").assertTextContains("https://cats.example/whiskers", substring = true)
        assertEquals(emptyList(), asked, "nothing is fetched before Rex is set up")
        onNodeWithTag("startOnPhone").performClick()
        onNodeWithTag("startLevelNext").performClick()
        onNodeWithTag("startAddBlog").performClick()
        waitFor("foundFeed-0")
        onNodeWithTag("addBlogAddress").assertTextContains("https://cats.example/whiskers")
        // One Add a blog, not two: Back is Home
        onNodeWithTag("back").performClick()
        waitFor("tabHome")
        assertNull(phoneRex(db).sharedPage.value)
    }

    @Test
    fun signingInToMinifluxThenLooksItUpThere() = runComposeUiTest {
        val server = FakeFeedSource().apply {
            discoverable["https://new.example/a-post"] = listOf(RemoteFoundFeed("https://new.example/feed", "New blog"))
        }
        val rex = testApp(server)
        setContent { App(rex, RecordingPlatform()) }
        rex.share("A post https://new.example/a-post")
        waitFor("sharedWaiting")
        onNodeWithTag("useMiniflux").performClick()
        onNodeWithTag("server").performTextInput("http://100.64.0.1")
        onNodeWithTag("apiKey").performTextInput(GOOD_KEY)
        onNodeWithTag("signIn").performClick()
        waitFor("foundFeed-0")
        onNodeWithText("New blog").assertExists()
        assertEquals(listOf("https://new.example/a-post"), server.discoveries)
        onNodeWithTag("back").performClick()
        waitFor("tabHome")
    }
}
