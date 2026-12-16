package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase

/** A local database with blogs and posts written straight in, and a clock the test moves. */
class LevelTestData(var now: Long = 1_800_000_000_000L, zoneId: String? = "UTC") {
    val db: RexDatabase = jvmDatabase(null)
    val q = db.rexQueries
    val repo = RexRepository(db, zoneId) { now }
    private var nextId = 1L

    fun blog(id: Long, title: String = "Blog $id") {
        q.upsertFeed(id, title, "https://blog$id.example", "https://blog$id.example/feed", 1, id)
    }

    /** Adds a post to [feedId] published [ageMs] before now; returns its id. */
    fun post(feedId: Long, ageMs: Long, read: Boolean = false): Long = postAt(feedId, now - ageMs, read)

    /** Adds a post to [feedId] published at [published]; returns its id. */
    fun postAt(feedId: Long, published: Long, read: Boolean = false): Long {
        val id = nextId++
        q.upsertEntry(id, feedId, "Post $id", "https://blog$feedId.example/$id", "", published, now, 100,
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
