package io.github.reosam.rex.data

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
