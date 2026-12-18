package io.github.reosam.rex.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTimedValue

/**
 * The spec's speed gate: Home must build from the local database in under 300 ms with 300 blogs and
 * 30,000 posts. Measures the first, cold call (query plus building the list) and the slowest of the
 * next five. The second test runs the same with levels set: Front blogs pinned, Digest and Quiet blogs off
 * Home, dormant Shelf blogs in the Older section.
 */
class HomePerformanceTest {
    private val now = 1_800_000_000_000L

    private fun bigDatabase(): io.github.reosam.rex.db.RexDatabase {
        val db = jvmDatabase(null)
        val q = db.rexQueries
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
        return db
    }

    @Test
    fun homeWith300BlogsAnd30000PostsUnder300ms() {
        val repo = RexRepository(bigDatabase()) { now }

        val (first, cold) = measureTimedValue { repo.home(3) }
        val warm = (1..5).maxOf { measureTimedValue { repo.home(2) }.duration }
        println("Home with 300 blogs and 30,000 posts: first call $cold, slowest of next five $warm")

        assertEquals(300, first.size)
        assertTrue(first.take(280).all { it.posts.size == 3 })
        assertTrue(first.takeLast(20).all { it.posts.isEmpty() && it.lastPublished == null })
        assertTrue(first.zipWithNext().take(279).all { (a, b) -> a.lastPublished!! >= b.lastPublished!! })
        assertTrue(first.all { it.section != HomeSection.Front })
        assertTrue(cold.inWholeMilliseconds < 300, "first Home build took $cold")
        assertTrue(warm.inWholeMilliseconds < 300, "Home build took $warm")
    }

    @Test
    fun homeWithLevelsStaysUnder300ms() {
        val repo = RexRepository(bigDatabase()) { now }
        // 12 Front (a few prolific), 40 Digest, 20 Quiet, the rest Shelf
        for (f in 1L..300L) when {
            f % 25 == 0L -> repo.setLevel(f, Level.Front)
            f % 7 == 0L -> repo.setLevel(f, Level.Digest)
            f % 13 == 0L && f < 270 -> repo.setLevel(f, Level.Quiet)
        }
        repo.moveInFront(300, 0)

        val (first, cold) = measureTimedValue { repo.home(3) }
        val warm = (1..5).maxOf { measureTimedValue { repo.home(2) }.duration }
        println("Home with levels, 300 blogs and 30,000 posts: first call $cold, slowest of next five $warm")

        val levels = repo.levels().associate { it.feedId to it.level }
        val front = first.takeWhile { it.section == HomeSection.Front }
        assertEquals(12, front.size)
        assertEquals(300L, front.first().feedId, "Front keeps the dragged order")
        assertTrue(first.none { levels[it.feedId] == Level.Digest || levels[it.feedId] == Level.Quiet })
        val older = first.filter { it.section == HomeSection.Older }
        assertTrue(older.isNotEmpty() && older.all { it.lastPublished == null || now - it.lastPublished!! >= OLDER_AFTER_MS })
        assertEquals(first.dropWhile { it.section != HomeSection.Older }, older, "Older sits at the bottom")
        assertTrue(first.filter { it.section == HomeSection.Recent }.all { now - it.lastPublished!! < OLDER_AFTER_MS })
        assertTrue(cold.inWholeMilliseconds < 300, "first Home build with levels took $cold")
        assertTrue(warm.inWholeMilliseconds < 300, "Home build with levels took $warm")
    }

    /** M5: with rules hiding a third of the posts (and every newest post of 100 blogs), Home stays as fast. */
    @Test
    fun homeWithRulesHidingPostsStaysUnder300ms() {
        val db = bigDatabase()
        val q = db.rexQueries
        db.transaction {
            q.allEntryIds().executeAsList().forEach { id -> if (id % 3 == 1L) q.updateWordCount(40, id) }
        }
        val repo = RexRepository(db) { now }
        val (_, hidden) = repo.addRule(null, RuleKind.Under, "150")
        assertEquals(10_000, hidden)
        repo.addRule(null, RuleKind.TitleContains, "blog 7")

        val (first, cold) = measureTimedValue { repo.home(3) }
        val warm = (1..5).maxOf { measureTimedValue { repo.home(3) }.duration }
        println("Home with rules hiding 10,000 of 30,000 posts: first call $cold, slowest of next five $warm")
        val hiddenIds = q.allEntryIds().executeAsList().filter { q.hidingRule(it).executeAsOne().ruleId != null }.toSet()
        assertTrue(first.flatMap { it.posts }.none { it.id in hiddenIds })
        assertTrue(first.zipWithNext().filter { (a, b) -> a.lastPublished != null && b.lastPublished != null }
            .all { (a, b) -> a.lastPublished!! >= b.lastPublished!! })
        assertTrue(cold.inWholeMilliseconds < 300, "first Home build took $cold")
        assertTrue(warm.inWholeMilliseconds < 300, "Home build took $warm")
    }
}
