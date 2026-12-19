package io.github.reosam.rex.data

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PostLengthTest {
    private fun words(n: Int) = "<p>" + List(n) { "word" }.joinToString(" ") + "</p>"

    @Test
    fun aPostsLengthIsTheLongerOfItsFeedTextAndItsFullArticle() {
        val t = LevelTestData()
        t.blog(1)
        val id = t.post(1, HOUR_MS) // 100 words in the feed
        assertEquals(100, t.repo.postLength(id), "no full article: the feed's count")
        t.repo.saveFullArticle(id, words(4_000))
        assertEquals(4_000, t.repo.postLength(id), "the full article's count, stored when it was saved")
        t.repo.setShowingFull(id, false)
        assertEquals(4_000, t.repo.postLength(id), "whether or not the full article is showing")
        t.repo.saveFullArticle(id, words(40))
        assertEquals(100, t.repo.postLength(id), "a shorter (paywalled) extraction doesn't shorten the post")
        assertEquals(0, t.repo.postLength(999), "no such post")
    }

    @Test
    fun fullArticlesStoredBeforeTheUpdateAreCountedOnce() = runTest {
        val t = LevelTestData()
        t.blog(1)
        val ids = List(120) { t.post(1, HOUR_MS) }
        // As stored before the column existed: no count
        for (id in ids) t.q.saveFullContent(id, words(500 + id.toInt()), t.now, 1, 0)
        t.repo.countFullArticleWordsOnce(batch = 50)
        for (id in ids) assertEquals(500L + id, t.repo.postLength(id))
        assertEquals("1", t.repo.value(RexRepository.KEY_FULL_WORDS_COUNTED))
        // Only once
        t.q.setFullContentWordCount(0, ids.first())
        t.repo.countFullArticleWordsOnce()
        assertEquals(100, t.repo.postLength(ids.first()))
    }

    @Test
    fun readingTimeIsRoundedAndOnlyForLongPosts() {
        assertEquals(10, readingMinutes(2_261), "9.5 minutes rounds up")
        assertEquals(9, readingMinutes(2_260))
        assertEquals(0, readingMinutes(0))
        assertEquals(13, readingMinutes(3_000))
        assertEquals(17, readingMinutes(4_000))
        assertEquals("10 min", readingTimeLabel(2_261))
        assertNull(readingTimeLabel(2_260), "under 10 minutes: nothing")
        assertNull(readingTimeLabel(0))
        assertEquals(10, LONG_READ_MINUTES)
    }

    /** Every list that shows a reading time gets the post's length from its query, full article included. */
    @Test
    fun everyPostListCarriesTheLength() {
        val t = LevelTestData()
        t.blog(1)
        val long = t.post(1, HOUR_MS)
        val short = t.post(1, 2 * HOUR_MS)
        t.q.updateEntryText("Zebu long read", "", "", t.now - HOUR_MS, t.now, 3_000, long)
        t.q.upsertContent(long, "<p>zebu</p>")
        SearchIndex.reindex(t.q, long)
        t.repo.saveFullArticle(short, words(4_000)) // the feed's 100 words, a full article of 4,000

        val home = t.repo.home(5).single().posts.associate { it.id to it.length }
        assertEquals(mapOf(long to 3_000L, short to 4_000L), home)
        assertEquals(mapOf(long to 3_000L, short to 4_000L), t.repo.blogPage(1, 10, 0).associate { it.id to it.length })
        assertEquals(mapOf(long to 3_000L, short to 4_000L), t.repo.everything(10).associate { it.id to it.length })
        assertEquals(3_000L, t.repo.searchPosts("zebu", 10).single().length)
        t.repo.setLevel(1, Level.Front)
        assertEquals(mapOf(long to 3_000L, short to 4_000L),
            t.repo.home(5).single().posts.associate { it.id to it.length }, "Front's unread posts too")
        t.repo.setLevel(1, Level.Digest)
        assertEquals(mapOf(long to 3_000L, short to 4_000L),
            t.repo.digest().first().blogs.single().posts.associate { it.id to it.length })
        t.repo.addRule(1, RuleKind.TitleContains, "zebu")
        assertEquals(3_000L, t.repo.filteredPosts(1).single().post.length)
        assertEquals(4_000L, t.repo.ruleSeed(short)!!.length, "the post menu's caption")
        assertEquals(100L, t.repo.ruleSeed(short)!!.wordCount, "length rules still match the feed's count")
    }
}
