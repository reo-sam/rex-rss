package io.github.reosam.rex.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.Level
import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.SettingsFile
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.local.FeedFetchException
import io.github.reosam.rex.local.FeedFetcher
import io.github.reosam.rex.local.FeedResponse
import io.github.reosam.rex.local.LocalStore
import io.github.reosam.rex.source.FetchedPage
import io.github.reosam.rex.source.PageFetcher
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The first screen's two modes, and what phone-only mode changes in the rest of Rex. */
@OptIn(ExperimentalTestApi::class)
class ModeTest {
    private val clock = 1_800_000_000_000L

    private val fetcher = FeedFetcher { url, _, _ ->
        val n = when (url) {
            "https://one.example/feed" -> "One"
            "https://two.example/feed" -> "Two"
            "https://three.example/feed" -> "Three"
            else -> throw FeedFetchException("the site answered 404")
        }
        FeedResponse.Fetched(url, null, null, null, ("<rss version=\"2.0\"><channel><title>$n</title>" +
            "<item><guid>$n-1</guid><title>$n post</title><link>https://$n.example/1</link>" +
            "<description>Short $n text</description><pubDate>Mon, 11 Jan 2027 10:00:00 GMT</pubDate></item>" +
            "</channel></rss>").encodeToByteArray())
    }

    private fun phoneRex(pages: PageFetcher = PageFetcher { throw Exception("no pages") }) =
        RexApp(jvmDatabase(null), MemorySecretStore(), { clock }, pageFetcher = pages, feedFetcher = fetcher)

    private val opml = """<opml version="2.0"><body>
        <outline text="One" xmlUrl="https://one.example/feed"/><outline text="Two" xmlUrl="https://two.example/feed"/>
        </body></opml>"""

    @Test
    fun startOnThisPhoneAsksTheLevelThenImportsOpml() = runComposeUiTest {
        val rex = phoneRex()
        val platform = RecordingPlatform()
        setContent { App(rex, platform) }
        onNodeWithTag("privacyNote").assertTextContains("each blog's server sees your phone's internet address", substring = true)
        onNodeWithTag("startOnPhone").performClick()
        onNodeWithTag("startLevel-Quiet").performClick()
        onNodeWithTag("startLevelNext").performClick()
        platform.fileToOpen = "this is not OPML"
        onNodeWithTag("startImportOpml").performClick()
        onNodeWithTag("welcomeError").assertTextContains("isn't an OPML", substring = true)
        assertFalse(rex.signedIn.value, "nothing starts until a good file is picked")

        platform.fileToOpen = opml
        onNodeWithTag("startImportOpml").performClick()
        waitUntil(timeoutMillis = 5_000) { rex.signedIn.value }
        assertTrue(rex.isPhoneOnly)
        assertEquals(Level.Quiet, rex.repo.newBlogLevel)
        assertEquals(1, platform.signedIn)
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Added 2 blogs.", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        // Both blogs fetched on the first sync, and on Quiet as chosen
        waitUntil(timeoutMillis = 5_000) { rex.repo.feed(rex.subscribedAt("https://two.example/feed")!!) != null }
        assertEquals(Level.Quiet, rex.repo.level(rex.subscribedAt("https://one.example/feed")!!))

        // Settings say which mode, show Add a blog and Import OPML, and no server or key
        onNodeWithTag("settings").performClick()
        onNodeWithTag("mode").assertTextContains("On this phone")
        onNodeWithTag("addBlog").assertExists()
        onNodeWithTag("importOpml").assertExists()
        onNodeWithTag("serverUrl").assertDoesNotExist()
        onNodeWithTag("changeServer").assertDoesNotExist()
    }

    @Test
    fun startOnThisPhoneFromASettingsFileBringsTheBlogsAndTheirLevels() = runComposeUiTest {
        val rex = phoneRex()
        val platform = RecordingPlatform()
        setContent { App(rex, platform) }
        onNodeWithTag("startOnPhone").performClick()
        onNodeWithTag("startLevelNext").performClick()
        platform.fileToOpen = "{\"hello\": 1}"
        onNodeWithTag("startImportSettings").performClick()
        onNodeWithTag("welcomeError").assertTextContains("This isn't a Rex settings file.")
        assertFalse(rex.signedIn.value, "nothing starts until a good file is picked")

        // A file saved in Miniflux mode: it lists the subscriptions, and One was on Front
        val file = SettingsFile(
            exportedAt = clock - 86_400_000L,
            mode = SettingsFile.MODE_MINIFLUX,
            subscriptions = listOf(SettingsFile.Subscription("https://one.example/feed", "One"),
                SettingsFile.Subscription("https://two.example/feed", "Two")),
            display = SettingsFile.Display(newBlogLevel = "digest"),
            blogs = listOf(SettingsFile.Blog("https://one.example/feed", "One", level = "front", setByHand = true, frontOrder = 1)),
        )
        platform.fileToOpen = Json.encodeToString(SettingsFile.serializer(), file)
        onNodeWithTag("startImportSettings").performClick()
        waitUntil(timeoutMillis = 5_000) { rex.signedIn.value }
        assertTrue(rex.isPhoneOnly)
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Added 2 blogs from your settings file", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(Level.Front, rex.repo.level(rex.subscribedAt("https://one.example/feed")!!))
        // The file's own choice of where new blogs start is kept
        assertEquals(Level.Digest, rex.repo.newBlogLevel)
        waitUntil(timeoutMillis = 5_000) { rex.repo.feed(rex.subscribedAt("https://two.example/feed")!!) != null }
    }

    @Test
    fun startOnThisPhoneWithAddABlogOpensIt() = runComposeUiTest {
        val rex = phoneRex()
        setContent { App(rex, RecordingPlatform()) }
        onNodeWithTag("startOnPhone").performClick()
        onNodeWithTag("startLevelNext").performClick()
        onNodeWithTag("startAddBlog").performClick()
        waitUntil(timeoutMillis = 5_000) { rex.signedIn.value }
        onNodeWithTag("addBlogAddress").assertExists()
        assertEquals(Level.Shelf, rex.repo.newBlogLevel)
        // Back goes to an empty Home that says what to do
        onNodeWithTag("back").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Add a blog or import OPML", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun theDesktopHasTheSameFirstScreenWordedForAComputer() = runComposeUiTest {
        val rex = phoneRex()
        val platform = RecordingPlatform(desktop = true)
        setContent { App(rex, platform) }
        onNodeWithTag("startOnPhone").assertTextContains("Start on this computer")
        onNodeWithTag("privacyNote").assertTextContains("each blog's server sees your computer's internet address", substring = true)
        onNodeWithTag("useMiniflux").assertExists()
        onNodeWithTag("startOnPhone").performClick()
        onNodeWithTag("startLevelNext").performClick()
        platform.fileToOpen = opml
        onNodeWithTag("startImportOpml").performClick()
        waitUntil(timeoutMillis = 5_000) { rex.signedIn.value }
        assertTrue(rex.isPhoneOnly)
        // The first sync fetches the blogs while the app is open
        waitUntil(timeoutMillis = 5_000) { rex.repo.feed(rex.subscribedAt("https://two.example/feed")!!) != null }

        // No mobile data to save on a computer, and the mode says where blogs are fetched
        onNodeWithTag("settings").performClick()
        onNodeWithTag("mode").assertTextContains("On this computer")
        onNodeWithTag("fetchOnMobileData").assertDoesNotExist()

        // The bar offers the post on its own site there
        onNodeWithTag("back").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("One post")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("One post").performClick()
        // "Added 2 blogs" is still showing over the bar
        waitUntil(timeoutMillis = 30_000) { onAllNodes(hasText("Added", substring = true)).fetchSemanticsNodes().isEmpty() }
        onNodeWithTag("openInBrowser").performClick()
        assertEquals("https://One.example/1", platform.opened.single())
    }

    @Test
    fun anEmptyDesktopHomePointsToSyncNow() = runComposeUiTest {
        val rex = phoneRex()
        rex.startOnThisPhone(Level.Shelf)
        setContent { App(rex, RecordingPlatform(desktop = true)) }
        waitUntil(timeoutMillis = 5_000) {
            onAllNodes(hasText("then use Sync now in Settings to fetch", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun startOverSaysWhatGoesOffersExportAndReturnsToTheFirstScreen() = runComposeUiTest {
        val rex = phoneRex()
        rex.startOnThisPhone(Level.Digest)
        rex.importOpml(opml)
        runBlocking { rex.sync() }
        val platform = RecordingPlatform()
        setContent { App(rex, platform) }
        onNodeWithTag("settings").performClick()
        onNodeWithTag("signOut").performScrollTo().assertTextContains("Start over").performClick()
        onNodeWithText("Start over?").assertExists()
        onNodeWithTag("signOutText").assertTextContains("the blogs you subscribe to", substring = true)
        onNodeWithTag("exportFirst").performClick()
        onNodeWithTag("exportFirst").assertTextContains("Settings exported")
        val file = Json { ignoreUnknownKeys = true }.decodeFromString(SettingsFile.serializer(), platform.savedFiles.single().second)
        assertEquals("phone", file.mode)
        assertEquals(setOf("https://one.example/feed", "https://two.example/feed"), file.subscriptions.map { it.feedUrl }.toSet())

        onNodeWithTag("confirmSignOut").performClick()
        waitForIdle()
        assertFalse(rex.signedIn.value)
        assertFalse(rex.isPhoneOnly)
        assertEquals(0L, rex.db.rexQueries.entryCount().executeAsOne())
        assertTrue(rex.db.rexQueries.localFeeds().executeAsList().isEmpty())
        assertEquals(1, platform.signedOut)
        onNodeWithTag("startOnPhone").assertExists()
    }

    @Test
    fun minifluxSettingsShowTheServerAndSignOut() = runComposeUiTest {
        val rex = testApp()
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY) }
        setContent { App(rex, RecordingPlatform()) }
        onNodeWithTag("settings").performClick()
        onNodeWithTag("mode").assertTextContains("Miniflux")
        onNodeWithTag("serverUrl").assertTextContains("http://100.64.0.1")
        onNodeWithTag("addBlog").assertExists()
        // Miniflux imports OPML itself
        onNodeWithTag("importOpml").assertDoesNotExist()
        onNodeWithTag("signOut").performScrollTo().assertTextContains("Sign out").performClick()
        onNodeWithTag("signOutText").assertTextContains("Nothing changes on the server", substring = true)
    }

    @Test
    fun phoneOnlyReadAndStarredNeedNoOutbox() = runBlocking {
        val rex = phoneRex()
        rex.startOnThisPhone()
        rex.importOpml(opml)
        rex.sync()
        val post = rex.repo.home(2).first().posts.first().id
        rex.repo.setRead(post, true)
        rex.repo.setStarred(post, true)
        assertEquals(0, rex.repo.pendingOutboxCount())
        val e = rex.db.rexQueries.entryById(post).executeAsOne()
        assertEquals(1L, e.read)
        assertEquals(1L, e.starred)
        // A sync doesn't undo them
        rex.sync()
        assertEquals(1L, rex.db.rexQueries.entryById(post).executeAsOne().read)
    }

    @Test
    fun phoneOnlyFullArticleGoesStraightToThePage() = runBlocking {
        val asked = mutableListOf<String>()
        val rex = phoneRex(PageFetcher { url ->
            asked += url
            FetchedPage(url, "<html><head><title>One post</title></head><body><article><h1>One post</h1>" +
                "<p>" + "The whole article is here, much longer than the feed's short text. ".repeat(20) + "</p></article></body></html>")
        })
        rex.startOnThisPhone()
        rex.importOpml(opml)
        rex.sync()
        val post = rex.repo.home(2).first { it.title == "One" }.posts.first().id
        val text = rex.loadFullArticle(post)
        assertEquals(listOf("https://One.example/1"), asked)
        assertTrue("The whole article is here" in text)
    }

    /** M5's gate: a settings file brings its rules to a new phone-only Rex, and they hide posts as they arrive. */
    @Test
    fun rulesInASettingsFileArriveOnANewPhoneAndApply() = runBlocking {
        val first = phoneRex()
        first.startOnThisPhone()
        first.importOpml(opml)
        first.sync()
        val two = first.subscribedAt("https://two.example/feed")!!
        first.repo.addRule(two, io.github.reosam.rex.data.RuleKind.TitleContains, "Two post")
        first.repo.addRule(null, io.github.reosam.rex.data.RuleKind.Under, "2")
        val text = first.exportSettings()

        val second = phoneRex()
        second.startOnThisPhone()
        val preview = second.previewSettings(text)
        assertEquals(2, preview.rulesToAdd, "the blog's rule counts, since the import subscribes to its blog")
        val result = second.importSettings(preview, subscribeMissing = true)
        assertEquals(2, result.subscribed)
        assertEquals(2, result.rulesAdded)
        second.sync()
        val twoHere = second.subscribedAt("https://two.example/feed")!!
        assertEquals(twoHere, second.repo.rules().single { it.feedId != null }.feedId)
        val shown = second.repo.home(2).flatMap { b -> b.posts.map { it.title } }
        assertEquals(listOf("One post"), shown, "Two's post is hidden by the rule that came in the file")
        assertEquals(1, second.repo.filteredPosts(twoHere).size)
    }

    @Test
    fun aPhoneOnlySettingsFileOffersItsBlogsToAnotherPhoneButOnlyLevelsToMiniflux() = runBlocking {
        val first = phoneRex()
        first.startOnThisPhone()
        first.importOpml(opml)
        first.sync()
        val two = first.subscribedAt("https://two.example/feed")!!
        first.repo.setLevel(two, Level.Front)
        val text = first.exportSettings()

        // Another phone-only Rex with one of the two blogs: it offers the other, and both get their levels
        val second = phoneRex()
        second.startOnThisPhone()
        LocalStore(second.db) { clock }.subscribe("https://one.example/feed", "One")
        val preview = second.previewSettings(text)
        assertEquals(listOf("https://two.example/feed"), preview.toSubscribe.map { it.feedUrl })
        val result = second.importSettings(preview, subscribeMissing = true)
        assertEquals(1, result.subscribed)
        val twoHere = second.subscribedAt("https://two.example/feed")!!
        assertEquals(Level.Front, second.repo.level(twoHere))
        second.sync()
        assertEquals("Two", second.repo.feed(twoHere)?.title)
        assertEquals(Level.Front, second.repo.level(twoHere), "the first sync keeps the imported level")

        // Declining subscribes to nothing
        val third = phoneRex()
        third.startOnThisPhone()
        val declined = third.importSettings(third.previewSettings(text), subscribeMissing = false)
        assertEquals(0, declined.subscribed)
        assertNull(third.subscribedAt("https://two.example/feed"))

        // A Miniflux Rex applies levels to the blogs it has, and offers nothing to subscribe to
        val server = FakeFeedSource().apply {
            addFeed(5, feedUrl = "https://two.example/feed")
        }
        val miniflux = testApp(server)
        miniflux.signIn("http://100.64.0.1", GOOD_KEY)
        miniflux.sync()
        val p = miniflux.previewSettings(text)
        assertTrue(p.toSubscribe.isEmpty())
        miniflux.importSettings(p)
        assertEquals(Level.Front, miniflux.repo.level(5))
        assertTrue(miniflux.db.rexQueries.localFeeds().executeAsList().isEmpty())
    }
}
