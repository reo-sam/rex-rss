package io.github.reosam.rex.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTimedValue

/**
 * The spec's speed gate: Home must build from the local database in under 300 ms with 300 blogs and
 * 30,000 posts. Measures the first, cold call (query plus building the list) and the slowest of the
 * next five.
 */
class HomePerformanceTest {
    @Test
    fun homeWith300BlogsAnd30000PostsUnder300ms() {
        val db = jvmDatabase(null)
        val q = db.rexQueries
        val now = 1_800_000_000_000L
        db.transaction {
            for (f in 1L..300L) {
                // 20 blogs have no posts at all
                q.upsertFeed(f, "Blog $f", "https://blog$f.example", "https://blog$f.example/feed", 1, f)
            }
            var id = 1L
            for (f in 1L..280L) {
                val posts = if (f <= 40) 300 else 75 // a few prolific blogs, the rest smaller
                for (i in 0 until posts) {
                    if (id > 30_000) break
                    q.upsertEntry(id, f, "Post $id of blog $f", "https://blog$f.example/$id", "",
                        now - (f * 7_919L + i * 3_600_000L) % (400L * 86_400_000L), now, 1000, (id % 3 == 0L).let { if (it) 1L else 0L }, 0)
                    q.upsertContent(id, "<p>" + "word ".repeat(200) + "</p>")
                    id++
                }
            }
            q.refreshLastPublished()
        }
        assertEquals(30_000L, q.entryCount().executeAsOne())
        val repo = RexRepository(db) { now }

        val (first, cold) = measureTimedValue { repo.home(3) }
        val warm = (1..5).maxOf { measureTimedValue { repo.home(2) }.duration }
        println("Home with 300 blogs and 30,000 posts: first call $cold, slowest of next five $warm")

        assertEquals(300, first.size)
        assertTrue(first.take(280).all { it.posts.size == 3 })
        assertTrue(first.takeLast(20).all { it.posts.isEmpty() && it.lastPublished == null })
        assertTrue(first.zipWithNext().take(279).all { (a, b) -> a.lastPublished!! >= b.lastPublished!! })
        assertTrue(cold.inWholeMilliseconds < 300, "first Home build took $cold")
        assertTrue(warm.inWholeMilliseconds < 300, "Home build took $warm")
    }
}
