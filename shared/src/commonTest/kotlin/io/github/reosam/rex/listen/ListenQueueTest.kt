package io.github.reosam.rex.listen

import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.Level
import io.github.reosam.rex.data.ListenPosition
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** M7 Part 3's shared logic: the Listen next queue, listening positions, and where Listen starts. */
class ListenQueueTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private suspend fun app(): RexApp = testApp(FakeFeedSource().apply {
        addFeed(1, "Front blog"); addFeed(2, "Shelf blog"); addFeed(3, "Quiet blog")
        addEntry(11, 1, published = now - 1 * hour, content = "<p>One. Two.</p><p>Three.</p>")
        addEntry(12, 1, published = now - 2 * hour)
        addEntry(21, 2, published = now - 3 * hour)
        addEntry(31, 3, published = now - 4 * hour)
    }, now = { now }).also { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() }

    @Test
    fun listenNextQueuesInOrderAndEachPostOnce() = runTest {
        val rex = app()
        rex.listenNext(12); rex.listenNext(21); rex.listenNext(12); rex.listenNext(31)
        assertEquals(listOf(12L, 21L, 31L), rex.listenQueue.value.map { it.entryId })
        assertEquals("Shelf blog", rex.listenQueue.value[1].blogTitle)
        rex.moveInQueue(2, 0)
        assertEquals(listOf(31L, 12L, 21L), rex.listenQueue.value.map { it.entryId })
        rex.moveInQueue(0, 2)
        assertEquals(listOf(12L, 21L, 31L), rex.listenQueue.value.map { it.entryId })
        rex.removeFromQueue(21)
        assertEquals(listOf(12L, 31L), rex.listenQueue.value.map { it.entryId })
        // Starting a queued post takes it off the queue, wherever it was started from
        rex.startedListening(31)
        assertEquals(listOf(12L), rex.listenQueue.value.map { it.entryId })
    }

    @Test
    fun theQueueIsKeptInTheDatabase() = runTest {
        val rex = app()
        rex.listenNext(21); rex.listenNext(11)
        assertEquals(listOf(21L, 11L), rex.repo.listenQueue().map { it.entryId })
    }

    @Test
    fun theNextPostPlaysFromWhereItStoppedOrItsStart() = runTest {
        val rex = app()
        rex.listenNext(11); rex.listenNext(12)
        val first = rex.speechScriptFor(11)!!
        rex.listened(11, 3, full = first.full)
        val (post, from) = rex.nextToListen()!!
        assertEquals(11, post.entryId)
        assertEquals(3, from, "where it stopped")
        assertEquals(listOf(12L), rex.listenQueue.value.map { it.entryId })
        val (second, from2) = rex.nextToListen()!!
        assertEquals(12, second.entryId)
        assertEquals(0, from2, "never listened to: from its start")
        assertNull(rex.nextToListen())
    }

    @Test
    fun withNothingQueuedTheBlogsNextPostPlaysOn() = runTest {
        val rex = app()
        rex.listenNext(21)
        assertEquals(21, rex.nextToListen(finished = 11)!!.first.entryId, "a queued post first, from any blog")
        val (post, from) = rex.nextToListen(finished = 11)!!
        assertEquals(12, post.entryId, "then the next older post of the blog that finished, not of another blog")
        assertEquals(0, from)
        assertNull(rex.nextToListen(finished = 12), "the blog's oldest post: nothing more")
        assertNull(rex.nextToListen(), "nothing finished, nothing queued")
    }

    @Test
    fun theBlogsNextPostPassesOverReadOnes() = runTest {
        val rex = testApp(FakeFeedSource().apply {
            addFeed(1, "A blog")
            addEntry(11, 1, published = now - 1 * hour)
            addEntry(12, 1, published = now - 2 * hour)
            addEntry(13, 1, published = now - 3 * hour)
        }, now = { now }).also { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() }
        rex.repo.setRead(12, true)
        assertEquals(13, rex.nextToListen(finished = 11)!!.first.entryId, "the read post 12 is passed over")
        rex.repo.setRead(13, true)
        assertNull(rex.nextToListen(finished = 11), "only read posts left: nothing plays on")
    }

    @Test
    fun aPostListenedToTheEndStartsAgainAtTheTop() = runTest {
        val rex = app()
        val post = rex.speechScriptFor(11)!!
        rex.listened(11, post.script.size - 1, post.full)
        assertEquals(0, rex.resumeSentence(post))
    }

    @Test
    fun theListeningPositionIsKeptPerVersion() = runTest {
        val rex = app()
        rex.listened(11, 2, full = false)
        assertEquals(ListenPosition(11, 2, false, now), rex.repo.listenPosition(11))
        val post = rex.speechScriptFor(11)!!
        assertEquals(2, ListenStart.resumable(rex.repo.listenPosition(11), post))
        assertNull(ListenStart.resumable(rex.repo.listenPosition(11), post.copy(full = true)), "the full article's sentences differ")
        // The sample is never a post
        rex.listened(SAMPLE_ENTRY, 1, false)
        assertNull(rex.repo.listenPosition(SAMPLE_ENTRY))
    }

    @Test
    fun androidAutoListsTheNewestPostsOfFrontAndShelfBlogs() = runTest {
        val rex = app()
        rex.repo.setLevel(1, Level.Front)
        rex.repo.setLevel(3, Level.Quiet)
        assertEquals(listOf(11L, 12L, 21L), rex.repo.latestForListening(10).map { it.entryId })
        assertEquals(listOf(11L), rex.repo.latestForListening(1).map { it.entryId })
    }

    @Test
    fun theListenButtonIsOffUntilTurnedOnAndSigningOutEmptiesTheQueue() = runTest {
        val rex = app()
        assertFalse(rex.listenButton.value)
        rex.setListenButton(true)
        assertTrue(rex.listenButton.value)
        assertTrue(rex.repo.listenButton)
        rex.listenNext(11)
        rex.listened(11, 1, false)
        rex.signOut()
        assertEquals(emptyList(), rex.listenQueue.value)
        assertEquals(emptyList(), rex.repo.listenQueue())
        assertNull(rex.repo.listenPosition(11))
        assertFalse(rex.listenButton.value)
    }

    private fun item(text: String?, paragraph: Int, onPage: Int? = null) =
        SpeechItem(text, text ?: "by Someone", paragraph, SpeechLanguage.Default, onPage)

    private val script = SpeechScript(listOf(
        item("Title", 0),
        item(null, 1),
        item("a".repeat(45), 2, 0), item("b".repeat(50), 2, 0),
        item(null, 3, 1), // "Table skipped."
        item("c".repeat(100), 4, 2),
        item("d".repeat(300), 5, 3),
    ))

    @Test
    fun listenStartsAtTheFirstParagraphThatBeginsOnScreen() {
        // Made by hand, so laid out from the text alone: the page paragraphs begin at 0, 135, 175 and 315
        // characters (a 40-character gap after each), of 855 with the end of the page
        assertEquals(0, ListenStart.paragraphAt(script, 0.0), "at the top: the title")
        assertEquals(0, ListenStart.paragraphAt(script, 0.004))
        assertEquals(4, ListenStart.paragraphAt(script, 0.15), "inside paragraph 2: not it, the one after")
        assertEquals(6, ListenStart.paragraphAt(script, 0.25))
        assertEquals(6, ListenStart.paragraphAt(script, 0.5), "below the last paragraph's start: the last")
        assertEquals(6, ListenStart.paragraphAt(script, 1.0), "the end: the last paragraph")
        assertEquals(0, ListenStart.paragraphAt(SpeechScript(emptyList()), 0.5))
    }

    @Test
    fun listenResumesOnlyWhileTheReaderShowsWhereListeningStopped() {
        val post = ListenPost(7, "T", "B", script)
        val saved = ListenPosition(7, 5, full = false, at = 1)
        assertEquals(5, ListenStart.inReader(post, saved, followsListening = true, viewTop = 0.9))
        assertEquals(6, ListenStart.inReader(post, saved, followsListening = false, viewTop = 0.9), "scrolled by hand since")
        assertEquals(0, ListenStart.inReader(post, null, followsListening = true, viewTop = 0.0))
        assertEquals(6, ListenStart.inReader(post, saved.copy(sentence = 6), followsListening = true, viewTop = 0.9),
            "stopped at the last sentence: from the screen")
        assertEquals(4, ListenStart.inReader(post, saved.copy(full = true), followsListening = true, viewTop = 0.15),
            "stopped in the other version")
    }
}
