package io.github.reosam.rex.local

import io.github.reosam.rex.data.RexRepository
import io.github.reosam.rex.data.jvmDatabase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LocalStoreTest {
    private var clock = 1_000_000L
    private val db = jvmDatabase(null)
    private val store = LocalStore(db) { clock }
    private val q = db.rexQueries

    private fun rss(vararg items: String) = parseFeed(
        """<rss version="2.0"><channel><title>Blog</title><link>https://b.example/</link>${items.joinToString("")}</channel></rss>"""
            .encodeToByteArray(), "https://b.example/feed",
    )

    private fun item(guid: String, title: String, text: String, date: String? = "Mon, 15 Dec 2026 10:00:00 GMT") =
        "<item><guid>$guid</guid><title>$title</title><link>https://b.example/$guid</link>" +
            (date?.let { "<pubDate>$it</pubDate>" } ?: "") + "<description>$text</description></item>"

    @Test
    fun eachPostGetsOneStableIdAndChangedTextUpdatesIt() {
        val feedId = store.subscribe("https://b.example/feed", "b.example")
        assertEquals(feedId, store.subscribe("https://b.example/feed", "again"), "subscribing twice is one blog")

        val first = store.store(feedId, rss(item("2", "Two", "second"), item("1", "One", "first")))
        assertEquals(StoreResult(2, 0, 0), first)
        assertEquals("Blog", q.localFeedById(feedId).executeAsOne().title, "the feed's own title replaces the address")
        val ids = q.allEntryIds().executeAsList().sorted()
        val one = q.entryById(ids[0]).executeAsOne()
        assertEquals("One", one.title, "older posts get smaller ids")

        // Read and starred in Rex, then the feed re-sends post 1 with new text and adds post 3
        RexRepository(db).apply { setRead(one.id, true); setStarred(one.id, true) }
        clock += 60_000
        val second = store.store(feedId, rss(item("3", "Three", "third"), item("2", "Two", "second"), item("1", "One, revised", "first, edited")))
        assertEquals(StoreResult(1, 1, 1), second)
        assertEquals(3L, q.entryCount().executeAsOne(), "never duplicated")
        val revised = q.entryById(one.id).executeAsOne()
        assertEquals("One, revised", revised.title)
        assertEquals("first, edited", q.contentById(one.id).executeAsOne())
        assertEquals(1L, revised.read, "read status kept")
        assertEquals(1L, revised.starred, "star kept")
        assertEquals(clock, revised.changedAt, "the change is dated, so a sync picks it up")

        assertEquals(StoreResult(0, 0, 3), store.store(feedId, rss(item("3", "Three", "third"), item("2", "Two", "second"), item("1", "One, revised", "first, edited"))))
    }

    @Test
    fun aPostWithNoDateIsDatedWhenFirstSeenAndKeepsThatDate() {
        val feedId = store.subscribe("https://b.example/feed", "b")
        store.store(feedId, rss(item("x", "Undated", "a", date = null)))
        val id = q.allEntryIds().executeAsOne()
        assertEquals(1_000_000L, q.entryById(id).executeAsOne().published)
        clock += 3_600_000
        store.store(feedId, rss(item("x", "Undated", "b", date = null)))
        assertEquals(1_000_000L, q.entryById(id).executeAsOne().published, "still first seen")
    }

    @Test
    fun theSameGuidInTwoBlogsIsTwoPosts() {
        val a = store.store(store.subscribe("https://a.example/feed", "a"), rss(item("1", "A", "a")))
        val b = store.store(store.subscribe("https://b.example/feed", "b"), rss(item("1", "B", "b")))
        assertEquals(1, a.added); assertEquals(1, b.added)
        assertTrue(q.allEntryIds().executeAsList().distinct().size == 2)
    }

    @Test
    fun tagsAreKeptAndFilledInForPostsStoredBeforeRexKeptThem() {
        val feedId = store.subscribe("https://b.example/feed", "b.example")
        val tagged = "<item><guid>1</guid><title>One</title><description>first</description><category>Maps</category></item>"
        store.store(feedId, rss(tagged))
        val id = q.allEntryIds().executeAsOne()
        assertEquals(listOf("Maps"), q.tagsOf(id).executeAsList())
        assertEquals(1L, q.indexedCount().executeAsOne())
        // Stored by an older Rex: same post, no tags yet. The whole feed fetched again fills them in.
        q.deleteTagsOf(id)
        assertEquals(StoreResult(0, 0, 1), store.store(feedId, rss(tagged)))
        assertEquals(listOf("Maps"), q.tagsOf(id).executeAsList())
    }
}
