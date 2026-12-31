package io.github.reosam.rex.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LevelsTest {
    private val day = DAY_MS

    @Test
    fun everyBlogStartsAtShelf() {
        val t = LevelTestData()
        t.blog(1); t.blog(2)
        assertEquals(listOf(Level.Shelf, Level.Shelf), t.repo.levels().map { it.level })
        assertEquals(Level.Shelf, t.repo.level(1))
        assertFalse(t.repo.levels().first().byHand)
    }

    @Test
    fun homeHasFrontPinnedThenShelfByRecencyThenOlder_DigestAndQuietOff() {
        val t = LevelTestData()
        for (i in 1L..7L) t.blog(i)
        t.post(1, 1 * HOUR_MS)      // Shelf, newest
        t.post(2, 5 * day)          // will be Front
        t.post(3, 2 * HOUR_MS)      // will be Front, newer
        t.post(4, 3 * HOUR_MS)      // Digest
        t.post(5, 4 * HOUR_MS)      // Quiet
        t.post(6, 40 * day)         // Shelf, dormant: Older
        // blog 7: no posts at all: Older
        t.repo.setLevel(2, Level.Front)
        t.repo.setLevel(3, Level.Front)
        t.repo.setLevel(4, Level.Digest)
        t.repo.setLevel(5, Level.Quiet)

        val home = t.repo.home(2)
        assertEquals(listOf(2L, 3L, 1L, 6L, 7L), home.map { it.feedId }, "Front in dragged order, not by recency")
        assertEquals(listOf(HomeSection.Front, HomeSection.Front, HomeSection.Recent, HomeSection.Older, HomeSection.Older),
            home.map { it.section })

        // Dragging blog 3 above blog 2
        t.repo.moveInFront(3, 0)
        assertEquals(listOf(3L, 2L), t.repo.home(2).filter { it.section == HomeSection.Front }.map { it.feedId })
    }

    @Test
    fun aShelfBlogMovesToOlderAfter30DaysWithoutAPost() {
        val t = LevelTestData()
        t.blog(1)
        t.post(1, 29 * day)
        assertEquals(HomeSection.Recent, t.repo.home(2).single().section)
        t.now += 2 * day
        assertEquals(HomeSection.Older, t.repo.home(2).single().section)
        // A Front blog never goes to Older
        t.repo.setLevel(1, Level.Front)
        assertEquals(HomeSection.Front, t.repo.home(2).single().section)
    }

    @Test
    fun anOldPostIsReadOnHomeOnlyOnceOpened() {
        val t = LevelTestData()
        t.blog(1); t.blog(2)
        t.repo.setLevel(2, Level.Front)
        t.post(1, 1 * day)
        val shelfOld = t.post(1, 20 * day)
        val frontOld = t.post(2, 20 * day)
        fun onHome(feedId: Long, id: Long) = t.repo.home(2).single { it.feedId == feedId }.posts.single { it.id == id }.read
        fun onItsPage(feedId: Long, id: Long) = t.repo.blogPage(feedId, 50, 0).single { it.id == id }.read
        // Home and the blog's page dim by the same thing, so a post never looks read on one and unread on the other
        for ((feedId, id) in listOf(1L to shelfOld, 2L to frontOld)) {
            assertFalse(onHome(feedId, id))
            assertFalse(onItsPage(feedId, id))
            t.repo.setRead(id, true)
            assertTrue(onHome(feedId, id))
            assertTrue(onItsPage(feedId, id))
        }
    }

    @Test
    fun aFrontBlogsUnopenedPostStaysOnItsCardUntilOpenedInDateOrder() {
        val t = LevelTestData()
        t.blog(1)
        val waiting = t.post(1, 3 * day)
        val newer1 = t.post(1, 2 * day, read = true)
        val newer2 = t.post(1, 1 * day, read = true)
        t.repo.setLevel(1, Level.Front)
        // The unopened post keeps its place on the card, but the card stays newest first
        assertEquals(listOf(newer2, waiting), t.repo.home(2).single().posts.map { it.id })
        assertEquals(listOf(newer2, newer1, waiting), t.repo.home(3).single().posts.map { it.id })
        // On Shelf the same blog shows its newest two
        t.repo.setLevel(1, Level.Shelf)
        assertEquals(listOf(newer2, newer1), t.repo.home(2).single().posts.map { it.id })
        t.repo.setLevel(1, Level.Front)
        t.repo.setRead(waiting, true)
        assertEquals(listOf(newer2, newer1), t.repo.home(2).single().posts.map { it.id })
    }

    @Test
    fun aFrontCardShowsThePostsPerBlogFromSettings_EvenWithManyUnopenedPosts() {
        val t = LevelTestData()
        t.blog(1)
        // Twelve unopened posts this month, one a day: more than any setting shows
        val posts = (1..12).map { t.post(1, it * day) }
        t.repo.setLevel(1, Level.Front)
        assertEquals(posts.take(2), t.repo.home(2).single().posts.map { it.id })
        assertEquals(posts.take(3), t.repo.home(3).single().posts.map { it.id })
        // Reading the newest lets the next unopened one take its place; the count stays the same
        t.repo.setRead(posts[0], true)
        assertEquals(listOf(posts[1], posts[2]), t.repo.home(2).single().posts.map { it.id })
        assertEquals(listOf(posts[1], posts[2], posts[3]), t.repo.home(3).single().posts.map { it.id })
    }

    @Test
    fun movingToFrontAppendsOrInsertsAtTheDroppedPlace() {
        val t = LevelTestData()
        for (i in 1L..4L) t.blog(i)
        t.repo.setLevel(1, Level.Front)
        t.repo.setLevel(2, Level.Front)
        t.repo.setLevel(3, Level.Front, frontIndex = 0)
        assertEquals(listOf(3L, 1L, 2L), t.repo.levels().filter { it.level == Level.Front }.map { it.feedId })
        t.repo.setLevel(4, Level.Front, frontIndex = 2)
        assertEquals(listOf(3L, 1L, 4L, 2L), t.repo.levels().filter { it.level == Level.Front }.map { it.feedId })
        // Out and back in again goes to the end
        t.repo.setLevel(3, Level.Shelf)
        t.repo.setLevel(3, Level.Front)
        assertEquals(listOf(1L, 4L, 2L, 3L), t.repo.levels().filter { it.level == Level.Front }.map { it.feedId })
    }

    @Test
    fun aLevelChangeByHandIsLoggedAndMarked() {
        val t = LevelTestData()
        t.blog(1)
        t.repo.setLevel(1, Level.Digest)
        assertTrue(t.repo.levels().single().byHand)
        val log = t.q.levelChangesFor(1).executeAsList().single()
        assertEquals(Level.Shelf.code to Level.Digest.code, log.fromLevel to log.toLevel)
        assertEquals(0L, log.automatic)
        // Choosing the level a blog is already at also counts as choosing it by hand
        t.blog(2)
        t.repo.setLevel(2, Level.Shelf)
        assertTrue(t.repo.levels().single { it.feedId == 2L }.byHand)
    }

    @Test
    fun levelsAreNeverTouchedBySyncRewritingTheFeed() {
        val t = LevelTestData()
        t.blog(1)
        t.repo.setLevel(1, Level.Quiet)
        t.blog(1) // a sync rewrites the Feed row
        assertEquals(Level.Quiet, t.repo.level(1))
        assertTrue(t.repo.home(2).isEmpty())
    }

    @Test
    fun nextFromHomeSkipsTheOlderSectionAndOffHomeBlogs() {
        val t = LevelTestData()
        t.blog(1); t.blog(2); t.blog(3); t.blog(4)
        val a = t.post(1, 1 * HOUR_MS)
        val b = t.post(2, 2 * HOUR_MS)
        val c = t.post(3, 3 * HOUR_MS)
        t.post(4, 50 * day)
        t.repo.setLevel(2, Level.Digest)
        t.repo.setLevel(3, Level.Front)
        assertEquals(a, t.repo.nextPost(c, ReaderOrigin.Home))
        assertNull(t.repo.nextPost(a, ReaderOrigin.Home))
        assertNull(t.repo.nextPost(b, ReaderOrigin.Home))
    }

    @Test
    fun openingAPostRecordsAReadEvent() {
        val t = LevelTestData()
        t.blog(1)
        val p = t.post(1, HOUR_MS)
        val event = t.repo.recordOpen(p)!!
        t.repo.updateReadEvent(event, 0.6, 30_000)
        t.repo.updateReadEvent(event, 0.2, 45_000) // scrolling back up keeps the furthest point
        val e = t.repo.readEvents(p).single()
        assertEquals(0.6, e.furthest)
        assertEquals(45_000L, e.timeSpent)
        assertEquals(1L, e.feedId)
        assertNull(t.repo.recordOpen(999))
    }

    @Test
    fun signingOutForgetsLevelsAndEvents() {
        val t = LevelTestData()
        t.blog(1)
        t.open(t.post(1, HOUR_MS))
        t.repo.setLevel(1, Level.Digest)
        t.repo.clearAll()
        assertTrue(t.q.allLevels().executeAsList().isEmpty())
        assertTrue(t.repo.readEvents(1).isEmpty())
    }
}
