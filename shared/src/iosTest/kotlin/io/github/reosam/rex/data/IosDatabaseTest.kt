package io.github.reosam.rex.data

import app.cash.sqldelight.db.AfterVersion
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import co.touchlab.sqliter.DatabaseFileContext
import io.github.reosam.rex.db.RexDatabase
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The phone's own SQLite, as the app will use it: a database file from M1 is brought up to date by every
 * migration, keeps its post and reading position, and the FTS4 index (unicode61, accents folded) finds it.
 */
class IosDatabaseTest {
    private val name = "rex-migration-test.db"

    /** M1's database, made from its schema exactly as the JVM's migration test makes it. */
    private val m1 = object : SqlSchema<QueryResult.Value<Unit>> {
        override val version = 1L
        override fun create(driver: SqlDriver): QueryResult.Value<Unit> {
            SCHEMA_V1.lines().joinToString("\n") { it.substringBefore("--") }
                .split(";").map { it.trim() }.filter { it.isNotEmpty() }
                .forEach { driver.execute(null, it, 0) }
            return QueryResult.Unit
        }
        override fun migrate(driver: SqlDriver, oldVersion: Long, newVersion: Long, vararg callbacks: AfterVersion) =
            QueryResult.Unit
    }

    @Test
    fun anM1DatabaseRunsEveryMigrationAndItsPostIsFoundWithOrWithoutAccents() {
        DatabaseFileContext.deleteDatabase(name)
        val old = NativeSqliteDriver(m1, name)
        try {
            old.execute(null, "INSERT INTO Feed(id, title, siteUrl, feedUrl) VALUES (1, 'Blog', '', '')", 0)
            old.execute(null, "INSERT INTO Entry(id, feedId, title, url, published, changedAt) " +
                "VALUES (5, 1, 'Café in Ålesund', '', 1, 1)", 0)
            old.execute(null, "INSERT INTO EntryContent(entryId, content) VALUES (5, '<p>Über die Brücke.</p>')", 0)
            old.execute(null, "INSERT INTO Position(entryId, scrollFraction, updated) VALUES (5, 0.42, 1)", 0)
            assertEquals(1L, userVersion(old))
        } finally {
            old.close()
        }

        val driver = NativeSqliteDriver(RexDatabase.Schema, name)
        try {
            assertEquals(RexDatabase.Schema.version, userVersion(driver), "every migration ran")
            val db = RexDatabase(driver)
            val repo = RexRepository(db)
            assertEquals("Café in Ålesund", repo.post(5)!!.title)
            assertEquals(0.42, repo.position(5), "M1's position kept")

            // Opening Rex after an update indexes the posts it already had
            while (SearchIndex.backfill(db) > 0) Unit
            for (typed in listOf("alesund", "Ålesund", "ALESUND", "cafe", "Café", "uber brucke", "Brücke")) {
                assertEquals(listOf(5L), PostSearch.find(db, typed, 10).map { it.id }, typed)
            }
            assertEquals(emptyList(), PostSearch.find(db, "bergen", 10).map { it.id })
        } finally {
            driver.close()
            DatabaseFileContext.deleteDatabase(name)
        }
    }

    private fun userVersion(driver: SqlDriver): Long =
        driver.executeQuery(null, "PRAGMA user_version", { c -> c.next(); QueryResult.Value(c.getLong(0)!!) }, 0).value
}
