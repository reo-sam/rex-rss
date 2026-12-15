package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals

/** The owner's phone has M1's database; M1.1 must open it without losing posts or reading positions. */
class MigrationTest {
    @Test
    fun anM1DatabaseOpensWithItsDataKept() {
        val file = Files.createTempFile("rex-v1", ".db").toFile().also { it.delete(); it.deleteOnExit() }
        val v1 = javaClass.getResource("/schema-v1.sql")!!.readText()
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use { st ->
                v1.lines().joinToString("\n") { it.substringBefore("--") }
                    .split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach { st.execute(it) }
                st.execute("INSERT INTO Feed(id, title, siteUrl, feedUrl) VALUES (1, 'Blog', '', '')")
                st.execute("INSERT INTO Entry(id, feedId, title, url, published, changedAt) VALUES (5, 1, 'Post', '', 1, 1)")
                st.execute("INSERT INTO Position(entryId, scrollFraction, updated) VALUES (5, 0.42, 1)")
                st.execute("PRAGMA user_version = 1")
            }
        }

        val db = jvmDatabase(file.path)
        val repo = RexRepository(db)
        assertEquals(RexDatabase.Schema.version, DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use { it.executeQuery("PRAGMA user_version").getLong(1) }
        })
        assertEquals("Post", repo.post(5)!!.title)
        assertEquals(0.42, repo.position(5), "M1's position belongs to the feed version")
        assertEquals(null, repo.position(5, full = true))
        repo.saveFullArticle(5, "<p>all</p>")
        repo.setAlwaysFull(1, true)
        assertEquals(true, repo.opensFull(5, 1))
    }
}
