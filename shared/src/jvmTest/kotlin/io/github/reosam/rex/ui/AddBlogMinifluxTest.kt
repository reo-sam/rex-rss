package io.github.reosam.rex.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.Level
import io.github.reosam.rex.source.RemoteCategory
import io.github.reosam.rex.source.RemoteFoundFeed
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** Add a blog with Miniflux: the server looks for the feeds and subscribes. */
@OptIn(ExperimentalTestApi::class)
class AddBlogMinifluxTest {
    private val server = FakeFeedSource().apply {
        addFeed(1, "Followed", feedUrl = "https://followed.example/feed")
        addEntry(1, 1, published = 1_799_000_000_000L)
        serverCategories.clear()
        serverCategories += listOf(RemoteCategory(7, "Essays"), RemoteCategory(3, "News"))
        discoverable["https://new.example/a-post"] = listOf(
            RemoteFoundFeed("https://new.example/feed", "New blog"),
            RemoteFoundFeed("https://new.example/comments/feed", "New blog's comments"),
        )
        discoverable["https://nothing.example"] = emptyList()
    }

    private fun signedIn(): RexApp = testApp(server).also { rex ->
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
    }

    private fun ComposeUiTest.waitFor(tag: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.lookFor(address: String) {
        onNodeWithTag("addBlogAddress").performTextClearance()
        onNodeWithTag("addBlogAddress").performTextInput(address)
        onNodeWithTag("addBlogFind").performClick()
    }

    @Test
    fun theServerFindsTheFeedAndSubscribesInItsFirstCategory() = runComposeUiTest {
        val rex = signedIn()
        rex.repo.newBlogLevel = Level.Quiet
        setContent { App(rex, RecordingPlatform()) }
        onNodeWithTag("settings").performClick()
        onNodeWithTag("addBlog").performScrollTo().performClick()
        onNodeWithTag("sharingHint").assertExists()
        lookFor("https://new.example/a-post")
        waitFor("foundFeed-0")
        onNodeWithText("New blog").assertExists()
        // The comments feed is left out, as on the phone; no newest post is claimed, since the server gives none
        onNodeWithTag("foundFeed-1").assertDoesNotExist()
        onNodeWithText("No posts yet").assertDoesNotExist()
        onNodeWithTag("addBlogCategoryValue", useUnmergedTree = true).assertTextEquals("Essays")
        onNodeWithTag("subscribe-0").performClick()

        // Its page opens, with its posts, on the level for new blogs
        waitFor("blogLevel")
        assertEquals(listOf<Pair<String, Long?>>("https://new.example/feed" to 7L), server.created)
        val id = rex.followedBlog("https://new.example/feed")!!.id
        assertEquals("New blog", rex.repo.feed(id)?.title)
        assertEquals(Level.Quiet, rex.repo.level(id))
        assertEquals(1, rex.repo.blogPage(id, 50, 0).size)
        assertEquals(Level.Shelf, rex.repo.level(1), "the blogs already followed stay where they are")
    }

    @Test
    fun anotherCategoryCanBePicked() = runComposeUiTest {
        val rex = signedIn()
        setContent { AddBlogScreen(rex, onAdded = { }, onOpenBlog = { }, initialAddress = "https://new.example/a-post") }
        waitFor("addBlogCategory")
        onNodeWithTag("addBlogCategory").performClick()
        onNodeWithTag("addBlogCategory-3").performClick()
        onNodeWithTag("addBlogCategoryValue", useUnmergedTree = true).assertTextEquals("News")
        onNodeWithTag("subscribe-0").performClick()
        waitUntil(timeoutMillis = 5_000) { server.created.isNotEmpty() }
        assertEquals(3L, server.created.single().second)
    }

    @Test
    fun aBlogFollowedOnTheServerIsKnownEvenWhenRexHasNotSyncedIt() = runComposeUiTest {
        val rex = signedIn()
        // Added on Miniflux's own pages since the last sync
        server.addFeed(9, "Added there", feedUrl = "https://there.example/feed")
        var opened: Long? = null
        setContent { AddBlogScreen(rex, onAdded = { }, onOpenBlog = { opened = it }, initialAddress = "http://www.there.example/feed/") }
        waitFor("followed")
        onNodeWithText("You follow this blog").assertExists()
        onNodeWithText("Added there").assertExists()
        onNodeWithTag("openFollowed").performClick()
        assertEquals(9L, opened)
        assertEquals("Added there", rex.repo.feed(9)?.title)
        assertEquals(emptyList(), server.discoveries)
        assertEquals(emptyList(), server.created)
    }

    @Test
    fun theServersErrorsAreShownInItsOwnWords() = runComposeUiTest {
        val rex = signedIn()
        setContent { AddBlogScreen(rex, onAdded = { }, onOpenBlog = { }) }
        lookFor("gone.example")
        waitFor("addBlogError")
        onNodeWithTag("addBlogError").assertTextEquals("Your server says: unable to open the page (Status Code = 404)")
        assertEquals(listOf("https://gone.example", "https://www.gone.example"), server.discoveries)

        lookFor("nothing.example")
        waitUntil(timeoutMillis = 5_000) { server.discoveries.size == 3 }
        waitFor("addBlogError")
        onNodeWithTag("addBlogError").assertTextEquals("Found no feed at that address.")

        // Refused at the last moment: someone else added it on the server while Rex showed it
        lookFor("https://new.example/a-post")
        waitFor("subscribe-0")
        server.addFeed(9, "New blog", feedUrl = "https://new.example/feed")
        onNodeWithTag("subscribe-0").performClick()
        waitFor("addBlogError")
        onNodeWithTag("addBlogError").assertTextEquals("Your server says: This feed already exists.")

        server.offline = true
        lookFor("https://new.example/other")
        waitFor("addBlogError")
        onNodeWithTag("addBlogError").assertTextContains("Couldn't reach the server.")
    }

    @Test
    fun whenTheSyncAfterItFailsTheBlogIsSaidToComeLater() = runComposeUiTest {
        val rex = signedIn()
        setContent { AddBlogScreen(rex, onAdded = { error("not on the device yet") }, onOpenBlog = { }, initialAddress = "https://new.example/a-post") }
        waitFor("subscribe-0")
        server.offlineAfterCreating = true
        onNodeWithTag("subscribe-0").performClick()
        waitFor("addBlogNotice")
        onNodeWithTag("addBlogNotice").assertTextContains("It appears here with the next sync.", substring = true)
        server.offline = false
        runBlocking { rex.sync() }
        assertEquals("New blog", rex.followedBlog("https://new.example/feed")?.title)
    }
}
