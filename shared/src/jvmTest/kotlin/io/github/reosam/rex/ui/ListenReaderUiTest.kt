package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.listen.ListenControls
import io.github.reosam.rex.listen.NowListening
import io.github.reosam.rex.listen.SpeechVoice
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** M7 Part 3 in the screens: the switch, the reader's Listen button, the now-playing bar and opening where listening stopped. */
@OptIn(ExperimentalTestApi::class)
class ListenReaderUiTest {
    private val hour = 3_600_000L
    private var now = 1_800_000_000_000L

    /** A player that only records what the screens ask of it, and says it plays what it was asked to. */
    private class FakeListen(val rex: RexApp) : ListenControls {
        val started = mutableListOf<Triple<Long, Int, Boolean?>>()
        val playing = mutableListOf<Boolean>()
        override fun listen(entryId: Long, sentence: Int, full: Boolean?) {
            started += Triple(entryId, sentence, full)
            rex.listening.update(NowListening(entryId, rex.repo.post(entryId)!!.title, sentence, playing = true))
        }
        override fun setPlaying(play: Boolean) {
            playing += play
            rex.listening.now.value?.let { rex.listening.update(it.copy(playing = play)) }
        }
        override fun playSample() {}
        override fun stop() { rex.listening.update(null) }
        override suspend fun voices() = listOf(SpeechVoice("en", "English"))
        override fun openVoiceSettings() {}
    }

    private fun app(): RexApp = testApp(FakeFeedSource().apply {
        addFeed(1, "Blog one"); addFeed(2, "Blog two")
        addEntry(11, 1, published = now - 1 * hour, title = "Eleven", content = "<p>First line. Second line.</p><p>Another paragraph.</p>")
        addEntry(21, 2, published = now - 5 * hour, title = "Twenty-one")
    }, now = { now }).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }

    private fun phone(listen: ListenControls) = object : RexPlatform by RecordingPlatform() {
        override val listen: ListenControls = listen
    }

    private val five = listOf("readToggle", "starToggle", "nextPost", "fullArticle", "share")

    @Test
    fun theSwitchInSettingsIsOffUntilTurnedOn() = runComposeUiTest {
        val rex = app()
        setContent { ListeningSection(rex, FakeListen(rex)) }
        onNodeWithTag("listenButtonSwitch").assertIsOff().performClick()
        onNodeWithTag("listenButtonSwitch").assertIsOn()
        assertTrue(rex.repo.listenButton)
        assertTrue(rex.listenButton.value)
    }

    @Test
    fun theSwitchAddsListenBetweenFullArticleAndShare() = runComposeUiTest {
        val rex = app()
        val listen = FakeListen(rex)
        setContent { Box(Modifier.requiredWidth(360.dp).height(720.dp)) { App(rex, phone(listen)) } }
        waitUntil { onAllNodesWithTag("post-11").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-11").performClick()
        waitUntil { onAllNodesWithTag("readerBar").fetchSemanticsNodes().isNotEmpty() }
        // Off, as in 0.5.0: five buttons
        five.forEach { onNodeWithTag(it).assertExists() }
        onNodeWithTag("listen").assertDoesNotExist()
        // On: six, Listen between Full article and Share, still one row that fits a narrow phone
        rex.setListenButton(true)
        waitUntil { onAllNodesWithTag("listen").fetchSemanticsNodes().isNotEmpty() }
        val six = listOf("readToggle", "starToggle", "nextPost", "fullArticle", "listen", "share")
        val bounds = six.map { onNodeWithTag(it, useUnmergedTree = true).getBoundsInRoot() }
        assertTrue(bounds.all { it.top == bounds[0].top }, "one row: $bounds")
        assertTrue(bounds.zipWithNext().all { (a, b) -> a.right <= b.left }, "in order: $bounds")
        assertTrue(onNodeWithTag("readerBar").getBoundsInRoot().right <= 360.dp)
        // and off again
        rex.setListenButton(false)
        waitUntil { onAllNodesWithTag("listen").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun listenStartsAtTheTopThenPausesAndPlays() = runComposeUiTest {
        val rex = app()
        rex.setListenButton(true)
        val listen = FakeListen(rex)
        setContent { App(rex, phone(listen)) }
        waitUntil { onAllNodesWithTag("post-11").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-11").performClick()
        assertEquals("Listen", description("listen"))
        onNodeWithTag("listen").performClick()
        assertEquals(listOf(Triple<Long, Int, Boolean?>(11L, 0, false)), listen.started, "the reader is at the top: from the start")
        waitForIdle()
        assertEquals("Pause", description("listen"))
        onNodeWithTag("listen").performClick()
        assertEquals(listOf(false), listen.playing)
        assertEquals("Play", description("listen"))
        onNodeWithTag("listen").performClick()
        assertEquals(listOf(false, true), listen.playing)
        assertEquals(1, listen.started.size, "pause and play don't start the post again")
        // In the reader there's no now-playing bar: the reader's own button shows play or pause
        onNodeWithTag("nowPlaying").assertDoesNotExist()
        // Another post's Listen button starts that post instead
        onNodeWithTag("back").performClick()
        waitUntil { onAllNodesWithTag("post-21").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-21").performClick()
        assertEquals("Listen", description("listen"))
        onNodeWithTag("listen").performClick()
        assertEquals(21L, listen.started.last().first)
    }

    @Test
    fun debugBuildsSayHowListenChoseWhereToStart() = runComposeUiTest {
        val rex = app()
        rex.setListenButton(true)
        val listen = FakeListen(rex)
        val debug = object : RexPlatform by phone(listen) { override val isDebugBuild = true }
        setContent { App(rex, debug) }
        waitUntil { onAllNodesWithTag("post-11").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-11").performClick()
        onNodeWithTag("listenStart").assertDoesNotExist()
        onNodeWithTag("listen").performClick()
        waitUntil { onAllNodesWithTag("listenStart").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("listenStart").assertTextEquals("Start: the top · 0% down, ? px")
    }

    @Test
    fun theNowPlayingBarShowsOnTheListsAndOpensThePost() = runComposeUiTest {
        val rex = app()
        val listen = FakeListen(rex)
        setContent { App(rex, phone(listen)) }
        waitUntil { onAllNodesWithTag("post-11").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("nowPlaying").assertDoesNotExist()
        // Started from the notification or a headset: the bar shows whatever the switch says
        rex.listening.update(NowListening(11, "Eleven", 2, playing = true))
        waitForIdle()
        onNodeWithTag("nowPlayingTitle", useUnmergedTree = true).assertExists()
        assertEquals("Pause", description("nowPlayingToggle"))
        onNodeWithTag("nowPlayingToggle").performClick()
        assertEquals(listOf(false), listen.playing)
        onNodeWithTag("tabDigest").performClick()
        onNodeWithTag("nowPlaying").assertExists()
        onNodeWithTag("searchButton").performClick()
        onNodeWithTag("nowPlaying").assertExists()
        onNodeWithTag("back").performClick()
        onNodeWithTag("tabHome").performClick()
        onNodeWithTag("nowPlaying").performClick()
        onNodeWithTag("readerBlogName").assertExists()
        onNodeWithTag("nowPlaying").assertDoesNotExist()
        onNodeWithTag("back").performClick()
        rex.listening.update(null)
        waitForIdle()
        onNodeWithTag("nowPlaying").assertDoesNotExist()
    }

    @Test
    fun theDesktopHasNoListening() = runComposeUiTest {
        val rex = app()
        rex.setListenButton(true)
        rex.listening.update(NowListening(11, "Eleven", 0, playing = true))
        setContent { App(rex, RecordingPlatform(desktop = true)) }
        waitUntil { onAllNodesWithTag("post-11").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("nowPlaying").assertDoesNotExist()
        onNodeWithTag("post-11").performClick()
        onNodeWithTag("listen").assertDoesNotExist()
    }

    @Test
    fun thePostOpensWhereListeningStoppedWhenThatIsNewer() {
        val rex = app()
        // Scrolled at 10:00, listened at 10:05: open at the sentence
        rex.repo.savePosition(11, 0.3)
        now += 5 * 60_000
        rex.listened(11, 3, full = false)
        assertEquals("Second line.", listenPlaceToOpen(rex, 11, full = false))
        assertNull(listenPlaceToOpen(rex, 11, full = true), "listened in the feed's version only")
        // Scrolled again later: the scroll position wins
        now += 60_000
        rex.repo.savePosition(11, 0.6)
        assertNull(listenPlaceToOpen(rex, 11, full = false))
        // Stopped at Rex's own words (the byline): the page text before them, the title
        now += 60_000
        rex.listened(11, 1, full = false)
        assertEquals("Eleven", listenPlaceToOpen(rex, 11, full = false))
        assertNull(listenPlaceToOpen(rex, 21, full = false), "never listened to")
    }

    private fun androidx.compose.ui.test.ComposeUiTest.description(tag: String): String? =
        onNodeWithTag(tag).fetchSemanticsNode().let { n ->
            n.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
                ?: n.children.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() }
        }

    @Test
    fun listenNextIsInThePostMenusOnlyWhenTheSwitchIsOn() = runComposeUiTest {
        val rex = app()
        rex.repo.setLevel(2, io.github.reosam.rex.data.Level.Digest)
        val listen = FakeListen(rex)
        setContent { App(rex, phone(listen)) }
        waitUntil { onAllNodesWithTag("post-11").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-11").performTouchInput { longClick() }
        onNodeWithTag("hideLikeThis").assertExists()
        onNodeWithTag("listenNext").assertDoesNotExist()
        // Switched on (with the menu still open), and something plays: Listen next queues the post after it
        rex.listening.update(NowListening(12, "Twelve", 0, playing = true))
        rex.setListenButton(true)
        waitForIdle()
        onNodeWithTag("listenNext").performClick()
        assertEquals(listOf(11L), rex.listenQueue.value.map { it.entryId })
        assertTrue(listen.started.isEmpty())
        // On Digest too
        onNodeWithTag("tabDigest").performClick()
        waitUntil { onAllNodesWithTag("digestPost-21").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("digestPost-21").performTouchInput { longClick() }
        onNodeWithTag("listenNext").performClick()
        assertEquals(listOf(11L, 21L), rex.listenQueue.value.map { it.entryId })
        // Nothing plays: it starts now
        rex.listening.update(null)
        waitForIdle()
        onNodeWithTag("tabHome").performClick()
        onNodeWithTag("post-11").performTouchInput { longClick() }
        onNodeWithTag("listenNext").performClick()
        assertEquals(11L, listen.started.single().first)
    }

    @Test
    fun theQueueSheetRemovesAndReorders() = runComposeUiTest {
        val rex = app()
        rex.setListenButton(true)
        val listen = FakeListen(rex)
        rex.listenNext(21); rex.listenNext(11)
        rex.listening.update(NowListening(99, "Playing now", 0, playing = true))
        setContent { App(rex, phone(listen)) }
        waitUntil { onAllNodesWithTag("nowPlaying").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("nowPlaying").performTouchInput { longClick() }
        onNodeWithTag("listenQueue").assertExists()
        onNodeWithTag("queuePlaying", useUnmergedTree = true).assertExists()
        onNodeWithTag("queued-21").assertExists()
        // Move down, as a screen reader offers; dragging the handle does the same
        onNodeWithTag("queued-21").performCustomAccessibilityActionWithLabel("Move down")
        assertEquals(listOf(11L, 21L), rex.listenQueue.value.map { it.entryId })
        onNodeWithTag("queueHandle-21", useUnmergedTree = true).performTouchInput {
            down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, -height * 1.2f)); up()
        }
        assertEquals(listOf(21L, 11L), rex.listenQueue.value.map { it.entryId })
        onNodeWithTag("queueRemove-21", useUnmergedTree = true).performClick()
        assertEquals(listOf(11L), rex.listenQueue.value.map { it.entryId })
        onNodeWithTag("queued-21").assertDoesNotExist()
    }

    @Test
    fun aLongPressOnTheReadersListenButtonShowsTheQueue() = runComposeUiTest {
        val rex = app()
        rex.setListenButton(true)
        setContent { App(rex, phone(FakeListen(rex))) }
        waitUntil { onAllNodesWithTag("post-11").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-11").performClick()
        onNodeWithTag("listen").performTouchInput { longClick() }
        onNodeWithTag("queueEmpty", useUnmergedTree = true).assertExists()
    }
}
