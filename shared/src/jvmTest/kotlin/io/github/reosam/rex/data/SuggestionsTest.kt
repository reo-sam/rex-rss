package io.github.reosam.rex.data

import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.sync.SyncEngine
import io.github.reosam.rex.ui.ACTION_DISLIKE
import io.github.reosam.rex.ui.ACTION_SCHEME
import io.github.reosam.rex.ui.readerEndHtml
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SuggestionsTest {
    private var id = 0L
    private fun post(title: String, words: Long = 1_000, tags: List<String> = emptyList()) = DislikedPost(++id, title, words, tags)

    @Test
    fun theLongestPhraseInThreeTitles() {
        val found = SuggestionFinder.candidates(listOf(
            post("Open Thread 12"), post("Open Thread 13"), post("A long essay on trains"), post("Open Thread 14"),
        ))
        assertEquals(SuggestedRule(RuleKind.TitleContains, "Open Thread", 3), found.first())
        // "Open" and "Thread" alone cover the same three posts, so only the phrase is offered
        assertEquals(1, found.count { it.kind == RuleKind.TitleContains })

        val links = SuggestionFinder.candidates(listOf(post("Links for December 1"), post("Links for December 8"), post("Links for December 15")))
        assertEquals("Links for December", links.first().value, "a stop word inside counts as part of the phrase")

        val week = SuggestionFinder.candidates(listOf(post("The best of the week"), post("The worst of the week"), post("The end of the week")))
        assertEquals("week", week.first().value, "a phrase doesn't start or end with the or of")

        val four = SuggestionFinder.candidates(listOf(
            post("Notes on the state of play, part 1"), post("Notes on the state of play, part 2"), post("Notes on the state of play, part 3"),
        ))
        assertEquals("Notes on the state of play part", four.first().value, "four words, not counting on, the and of")
        assertTrue(matchWords(four.first().value).count { it !in STOP_WORDS } <= 4, "at most four words")
    }

    @Test
    fun aTagOrALengthTheyShare() {
        val tagged = SuggestionFinder.candidates(listOf(
            post("One", tags = listOf("Podcast")), post("Two", tags = listOf("podcast", "audio")), post("Three", tags = listOf("PODCAST")),
        ))
        assertEquals(SuggestedRule(RuleKind.Tagged, "Podcast", 3), tagged.single())

        val short = SuggestionFinder.candidates(listOf(post("Alpha", 120), post("Beta", 90), post("Gamma", 142)))
        assertEquals(SuggestedRule(RuleKind.Under, "150", 3), short.single(), "just above the longest of them")

        val long = SuggestionFinder.candidates(listOf(post("Alpha", 3_500), post("Beta", 4_100), post("Gamma", 3_210)))
        assertEquals(SuggestedRule(RuleKind.Over, "3000", 3), long.single())

        assertTrue(SuggestionFinder.candidates(listOf(post("Alpha", 3_500), post("Beta", 1_500), post("Gamma", 3_210))).isEmpty(),
            "two long posts and one middling: nothing")
    }

    @Test
    fun quietWithTwoDislikesOrAPhraseInOnlyTwo() {
        assertTrue(SuggestionFinder.candidates(listOf(post("Open Thread 1", 50), post("Open Thread 2", 50))).isEmpty())
        assertTrue(SuggestionFinder.candidates(listOf(post("Open Thread 1"), post("Open Thread 2"), post("Closed for winter"))).isEmpty())
        assertTrue(SuggestionFinder.candidates(listOf(post("2026 in review"), post("2026 plans"), post("Looking at 2026"))).none {
            it.kind == RuleKind.TitleContains && it.value == "2026"
        }, "a bare number is no phrase")
    }

    // The same blog, in a database: thumbs-downs, the checks and the answers

    private val now0 = 1_800_000_000_000L
    private val day = 86_400_000L

    private class Setup(val repo: RexRepository, val clock: LongArray)

    private suspend fun setup(): Setup {
        val db = jvmDatabase(null)
        val clock = longArrayOf(now0)
        val repo = RexRepository(db) { clock[0] }
        val server = FakeFeedSource()
        server.addFeed(1, "Alice's blog")
        for (i in 1L..4) server.addEntry(i, 1, published = now0 - i * day, title = "Open Thread $i")
        for (i in 5L..14) server.addEntry(i, 1, published = now0 - i * day, title = "Essay number $i on something")
        SyncEngine(db) { clock[0] }.sync(server)
        return Setup(repo, clock)
    }

    @Test
    fun threeThumbsDownSuggestARuleAndHideMakesIt() = runTest {
        val t = setup()
        assertEquals(true to null, t.repo.toggleDislike(1))
        assertEquals(true to null, t.repo.toggleDislike(2))
        val (on, s) = t.repo.toggleDislike(3)
        assertTrue(on)
        assertNotNull(s)
        assertEquals("You've disliked 3 posts titled Open Thread from Alice's blog. Hide these?", s.message)
        // A dislike hides nothing and doesn't move the blog
        assertEquals(14, t.repo.blogPage(1, 50, 0).size)
        assertEquals(Level.Shelf, t.repo.level(1))
        assertEquals(s, t.repo.waitingSuggestion(1), "it waits on the blog's page too")
        val made = t.repo.answerSuggestion(s.id, hide = true)!!
        assertEquals(4, made.second)
        assertTrue(made.first.fromSuggestion)
        assertEquals(1L, made.first.feedId)
        assertNull(t.repo.waitingSuggestion(1))
        assertEquals(10, t.repo.blogPage(1, 50, 0).size)
    }

    @Test
    fun noIsFinalAndTakingADislikeBackWorks() = runTest {
        val t = setup()
        t.repo.toggleDislike(1); t.repo.toggleDislike(2)
        assertEquals(false to null, t.repo.toggleDislike(2), "tapping again takes it back")
        assertFalse(t.repo.isDisliked(2))
        t.repo.toggleDislike(2)
        val s = t.repo.toggleDislike(3).second!!
        assertNull(t.repo.answerSuggestion(s.id, hide = false))
        assertNull(t.repo.waitingSuggestion(1))
        assertNull(t.repo.toggleDislike(4).second, "a declined suggestion is never offered again")
        assertTrue(t.repo.rules().isEmpty())
    }

    @Test
    fun quietWhenTheRuleWouldHideAPostReadToTheEnd() = runTest {
        val t = setup()
        val visit = t.repo.recordOpen(4)!!
        t.repo.updateReadEvent(visit, 0.95, 60_000)
        t.clock[0] += day
        t.repo.toggleDislike(1); t.repo.toggleDislike(2)
        assertNull(t.repo.toggleDislike(3).second)
        // Read to the end more than 180 days ago no longer counts
        t.clock[0] += 181 * day
        // Take the three back and give them again
        t.repo.toggleDislike(3); t.repo.toggleDislike(2); t.repo.toggleDislike(1)
        t.repo.toggleDislike(1); t.repo.toggleDislike(2)
        assertNotNull(t.repo.toggleDislike(3).second)
    }

    /** The thumbs-down sits at the end of the post, so the disliked posts were mostly read to the end. */
    @Test
    fun dislikedPostsReadToTheEndStillBringASuggestion() = runTest {
        val t = setup()
        for (id in 1L..3) t.repo.updateReadEvent(t.repo.recordOpen(id)!!, 1.0, 20_000)
        t.clock[0] += 60_000
        t.repo.toggleDislike(1); t.repo.toggleDislike(2)
        assertNotNull(t.repo.toggleDislike(3).second)
    }

    @Test
    fun quietWhenTheRuleWouldHideMostOfTheBlogsRecentPosts() = runTest {
        val t = setup()
        // Every post here is four words long: "under 50 words" would hide them all
        t.repo.toggleDislike(5); t.repo.toggleDislike(9)
        assertNull(t.repo.toggleDislike(12).second)
        assertTrue(SuggestionFinder.candidates(listOf(
            DislikedPost(5, "Essay number 5 on something", 4, emptyList()),
            DislikedPost(9, "Essay number 9 on something", 4, emptyList()),
            DislikedPost(12, "Essay number 12 on something", 4, emptyList()),
        )).any { it.kind == RuleKind.TitleContains && it.value == "Essay number" }, "there was something to suggest")
    }

    @Test
    fun dislikesOlderThan180DaysDontCount() = runTest {
        val t = setup()
        t.repo.toggleDislike(1); t.repo.toggleDislike(2)
        t.clock[0] += 181 * day
        assertNull(t.repo.toggleDislike(3).second)
    }

    @Test
    fun theEndOfThePostCarriesTheThumbsDownAndTheSuggestion() {
        val s = RuleSuggestion(7, 1, RuleKind.TitleContains, "Open Thread", 3, "Alice & Bob")
        val off = readerEndHtml("Alice & Bob", disliked = false, suggestion = null)
        assertTrue("href=\"$ACTION_SCHEME$ACTION_DISLIKE\"" in off)
        assertTrue("Not for me" in off)
        assertTrue("More from Alice &amp; Bob" in off)
        assertFalse("rex-on" in off)
        val on = readerEndHtml("Alice & Bob", disliked = true, suggestion = s)
        assertTrue("rex-on" in on)
        assertTrue("You've disliked 3 posts titled Open Thread from Alice &amp; Bob. Hide these?" in on)
        assertTrue("rex-action:suggest-hide-7" in on && "rex-action:suggest-no-7" in on)
        assertFalse("<script" in on, "no script: JavaScript stays off")
    }
}
