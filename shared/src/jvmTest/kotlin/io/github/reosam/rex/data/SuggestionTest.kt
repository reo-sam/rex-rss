package io.github.reosam.rex.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Every level-suggestion rule from M2 step 1. */
class SuggestionTest {
    private val day = DAY_MS
    private val now = 1_800_000_000_000L

    // The rule itself

    @Test
    fun shelfToDigestUnder20PercentOpened() {
        assertEquals(Level.Digest, suggestedLevel(Level.Shelf, now, posts = 10, opened = 1, now = now))
        assertNull(suggestedLevel(Level.Shelf, now, posts = 10, opened = 2, now = now), "exactly 20% is not under")
        assertEquals(Level.Digest, suggestedLevel(Level.Shelf, now, posts = 50, opened = 9, now = now))
    }

    @Test
    fun digestToShelfOver60PercentOpened() {
        assertEquals(Level.Shelf, suggestedLevel(Level.Digest, now, posts = 10, opened = 7, now = now))
        assertNull(suggestedLevel(Level.Digest, now, posts = 10, opened = 6, now = now), "exactly 60% is not over")
    }

    @Test
    fun noShareSuggestionUnderTenPosts() {
        assertNull(suggestedLevel(Level.Shelf, now, posts = 9, opened = 0, now = now))
        assertNull(suggestedLevel(Level.Digest, now, posts = 9, opened = 9, now = now))
    }

    @Test
    fun otherLevelsGetNoShareSuggestion() {
        assertNull(suggestedLevel(Level.Front, now, posts = 100, opened = 0, now = now))
        assertNull(suggestedLevel(Level.Quiet, now, posts = 100, opened = 100, now = now))
        assertNull(suggestedLevel(Level.Shelf, now, posts = 100, opened = 100, now = now))
        assertNull(suggestedLevel(Level.Digest, now, posts = 100, opened = 0, now = now))
    }

    @Test
    fun quietAfterAYearWithoutAPost() {
        assertEquals(Level.Quiet, suggestedLevel(Level.Shelf, now - 366 * day, posts = 0, opened = 0, now = now))
        assertEquals(Level.Quiet, suggestedLevel(Level.Digest, now - 366 * day, posts = 0, opened = 0, now = now))
        assertNull(suggestedLevel(Level.Shelf, now - 364 * day, posts = 0, opened = 0, now = now))
        assertNull(suggestedLevel(Level.Quiet, now - 900 * day, posts = 0, opened = 0, now = now))
        assertNull(suggestedLevel(Level.Shelf, null, posts = 0, opened = 0, now = now), "a blog with no known post isn't judged")
    }

    // Through the repository, with its exemptions

    /** Rex in use for [inUse]; blog 1 has [posts] posts, each a week or more old, [opened] of them opened. */
    private fun setup(posts: Int = 12, opened: Int = 1, inUse: Long = 40 * day): LevelTestData {
        val t = LevelTestData(now - inUse)
        t.repo.inUseSince()
        t.now = now
        t.blog(1, "Alice")
        val ids = (0 until posts).map { t.post(1, 8 * day + it * day) }
        ids.take(opened).forEach(t::open)
        return t
    }

    @Test
    fun aBlogSilentForAYearIsSuggestedForQuietFromTheFirstDay() {
        val t = LevelTestData(now - 1 * day)
        t.repo.inUseSince()
        t.now = now
        t.blog(2, "Dormant")
        t.post(2, 400 * day)
        t.blog(3, "Active")
        repeat(12) { t.post(3, it * HOUR_MS) } // posting, and none opened: nothing yet, and never Quiet
        assertEquals(listOf(2L to Level.Quiet), t.repo.refreshSuggestions().map { it.feedId to it.to })
        // A blog set by hand still gets nothing
        t.repo.setLevel(2, Level.Front)
        assertTrue(t.repo.refreshSuggestions().isEmpty())
    }

    @Test
    fun noShareBasedSuggestionBeforeThirtyDaysOfUse() {
        assertTrue(setup(inUse = 29 * day).repo.refreshSuggestions().isEmpty())
        assertEquals(Level.Digest, setup(inUse = 30 * day).repo.refreshSuggestions().single().to)
    }

    @Test
    fun theOpenedShareComesFromRexNotMinifluxReadStatus() {
        val t = setup(opened = 0)
        // "Mark all as read" in Miniflux: every post read, none opened in Rex
        t.q.allEntryIds().executeAsList().forEach { t.q.setRead(1, it) }
        assertEquals(Level.Digest, t.repo.refreshSuggestions().single().to)
    }

    @Test
    fun postsFromBeforeRexWasInUseOrUnderAWeekOldDontCount() {
        val t = setup(posts = 9, opened = 0)
        t.post(1, 41 * day)  // before Rex was in use
        t.post(1, 2 * day)   // too new to judge
        assertTrue(t.repo.refreshSuggestions().isEmpty(), "still only nine posts count")
        t.post(1, 10 * day)
        assertEquals(1, t.repo.refreshSuggestions().size)
    }

    @Test
    fun theSentenceShowsNoCount() {
        val s = setup().repo.refreshSuggestions().single()
        assertEquals("You rarely open posts from Alice. Move it to Digest?", s.sentence)
        assertFalse(s.sentence.any(Char::isDigit))
    }

    @Test
    fun aBlogSetByHandIsNeverSuggested() {
        val t = setup()
        t.repo.setLevel(1, Level.Shelf) // the owner chose Shelf
        assertTrue(t.repo.refreshSuggestions().isEmpty())
        val t2 = setup()
        assertEquals(1, t2.repo.refreshSuggestions().size)
        t2.repo.setLevel(1, Level.Front) // by hand while one waits: it goes
        assertTrue(t2.repo.waitingSuggestions().isEmpty())
        assertTrue(t2.repo.refreshSuggestions().isEmpty())
    }

    @Test
    fun acceptingMovesTheBlogAndListsItWithUndoFor30Days() {
        val t = setup()
        val s = t.repo.refreshSuggestions().single()
        t.repo.acceptSuggestion(s.id)
        assertEquals(Level.Digest, t.repo.level(1))
        assertFalse(t.repo.levels().single().byHand, "an accepted move isn't a hand-set level")
        assertEquals(1L, t.q.levelChangesFor(1).executeAsList().single().automatic)
        assertEquals("Alice moved to Digest", t.repo.acceptedMoves().single().acceptedLine)
        assertTrue(t.repo.waitingSuggestions().isEmpty())

        t.now += 29 * day
        assertEquals(1, t.repo.acceptedMoves().size)
        t.now += 2 * day
        assertTrue(t.repo.acceptedMoves().isEmpty())
        t.repo.undoAccepted(s.id) // too late
        assertEquals(Level.Digest, t.repo.level(1))
    }

    @Test
    fun undoPutsTheBlogBackAndSilencesTheMoveFor90Days() {
        val t = setup()
        val s = t.repo.refreshSuggestions().single()
        t.repo.acceptSuggestion(s.id)
        t.now += day
        t.repo.undoAccepted(s.id)
        assertEquals(Level.Shelf, t.repo.level(1))
        assertTrue(t.repo.acceptedMoves().isEmpty())
        t.now += 60 * day
        assertTrue(t.repo.refreshSuggestions().isEmpty())
        t.now += 31 * day
        assertEquals(Level.Digest, t.repo.refreshSuggestions().single().to)
    }

    @Test
    fun aDismissedSuggestionIsntRepeatedFor90Days() {
        val t = setup()
        t.repo.dismissSuggestion(t.repo.refreshSuggestions().single().id)
        assertTrue(t.repo.waitingSuggestions().isEmpty())
        t.now += 89 * day
        assertTrue(t.repo.refreshSuggestions().isEmpty())
        t.now += 2 * day
        assertEquals(1, t.repo.refreshSuggestions().size)
    }

    @Test
    fun atMostOneSuggestionPerBlogPerMonth() {
        val t = setup()
        val first = t.repo.refreshSuggestions().single()
        t.repo.acceptSuggestion(first.id)
        // Now at Digest, and every post gets opened: Digest to Shelf would hold, but not within the month
        t.q.allEntryIds().executeAsList().forEach(t::open)
        t.now += 29 * day
        assertTrue(t.repo.refreshSuggestions().isEmpty())
        t.now += 2 * day
        assertEquals(Level.Shelf, t.repo.refreshSuggestions().single().to)
    }

    @Test
    fun aWaitingSuggestionStaysOnceAndIsWithdrawnWhenItNoLongerHolds() {
        val t = setup()
        val s = t.repo.refreshSuggestions().single()
        assertEquals(listOf(s.id), t.repo.refreshSuggestions().map { it.id }, "shown again, not repeated")
        // The owner opens most of the posts: the suggestion goes, and nothing new comes this month
        t.q.allEntryIds().executeAsList().forEach(t::open)
        assertTrue(t.repo.refreshSuggestions().isEmpty())
    }

    @Test
    fun quietIsSuggestedForABlogSilentForAYear() {
        val t = LevelTestData(now - 40 * day)
        t.repo.inUseSince()
        t.now = now
        t.blog(2, "Dormant")
        t.post(2, 400 * day)
        val s = t.repo.refreshSuggestions().single()
        assertEquals(Level.Quiet, s.to)
        assertEquals("Dormant hasn't posted in over a year. Move it to Quiet?", s.sentence)
        t.repo.acceptSuggestion(s.id)
        assertTrue(t.repo.home(2).isEmpty(), "a Quiet blog is off Home")
    }

    @Test
    fun aMoveIsNeverMadeWithoutAcceptance() {
        val t = setup()
        t.repo.refreshSuggestions()
        t.now += 100 * day
        t.repo.refreshSuggestions()
        assertEquals(Level.Shelf, t.repo.level(1))
    }
}
