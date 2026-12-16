package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase

/** A local database with blogs and posts written straight in, and a clock the test moves. */
class LevelTestData(var now: Long = 1_800_000_000_000L) {
    val db: RexDatabase = jvmDatabase(null)
    val q = db.rexQueries
    val repo = RexRepository(db) { now }
    private var nextId = 1L

    fun blog(id: Long, title: String = "Blog $id") {
        q.upsertFeed(id, title, "https://blog$id.example", "https://blog$id.example/feed", 1, id)
    }

    /** Adds a post to [feedId] published [ageMs] before now; returns its id. */
    fun post(feedId: Long, ageMs: Long, read: Boolean = false): Long {
        val id = nextId++
        q.upsertEntry(id, feedId, "Post $id", "https://blog$feedId.example/$id", "", now - ageMs, now, 100,
            if (read) 1 else 0, 0)
        q.refreshLastPublished()
        return id
    }

    /** Rex opened [entryId] (as the reader does). */
    fun open(entryId: Long) {
        repo.recordOpen(entryId)
    }
}

const val HOUR_MS = 3_600_000L
