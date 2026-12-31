package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase
import java.nio.file.Files
import java.sql.DriverManager
import kotlinx.coroutines.runBlocking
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

    /** The owner's phone has M1.1's database (schema 3); M2 must open it with every blog at Shelf. */
    @Test
    fun anM11DatabaseOpensWithEveryBlogAtShelfAndItsDataKept() {
        val file = Files.createTempFile("rex-v3", ".db").toFile().also { it.delete(); it.deleteOnExit() }
        val v3 = javaClass.getResource("/schema-v3.sql")!!.readText()
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use { st ->
                v3.lines().joinToString("\n") { it.substringBefore("--") }
                    .split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach { st.execute(it) }
                st.execute("INSERT INTO Feed(id, title, siteUrl, feedUrl, lastPublished) VALUES (1, 'Blog', '', '', 1)")
                st.execute("INSERT INTO Feed(id, title, siteUrl, feedUrl) VALUES (2, 'Empty', '', '')")
                st.execute("INSERT INTO Entry(id, feedId, title, url, published, changedAt, read) VALUES (5, 1, 'Post', '', 1, 1, 1)")
                st.execute("INSERT INTO Position(entryId, full, scrollFraction, updated) VALUES (5, 1, 0.42, 1)")
                st.execute("INSERT INTO FullContent(entryId, content, fetchedAt) VALUES (5, '<p>all</p>', 1)")
                st.execute("INSERT INTO FeedSetting(feedId, alwaysFull) VALUES (1, 1)")
                st.execute("INSERT INTO StarOutbox(entryId, starred, queuedAt) VALUES (5, 1, 1)")
                st.execute("INSERT INTO KeyValue(key, value) VALUES ('serverUrl', 'http://100.64.0.1')")
                st.execute("PRAGMA user_version = 3")
            }
        }

        val db = jvmDatabase(file.path)
        val repo = RexRepository(db)
        assertEquals(10L, RexDatabase.Schema.version)
        assertEquals(RexDatabase.Schema.version, DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use { it.executeQuery("PRAGMA user_version").getLong(1) }
        })
        assertEquals("Post", repo.post(5)!!.title)
        assertEquals(0.42, repo.position(5, full = true))
        assertEquals(true, repo.opensFull(5, 1))
        assertEquals(1, repo.pendingOutboxCount())
        assertEquals("http://100.64.0.1", repo.value("serverUrl"))
        assertEquals(listOf(Level.Shelf, Level.Shelf), repo.levels().map { it.level })
        assertEquals(listOf(false, false), repo.levels().map { it.byHand })
        // The new tables work
        repo.setLevel(2, Level.Quiet)
        repo.recordOpen(5)
        assertEquals(1, repo.readEvents(5).size)
        assertEquals(Level.Quiet, repo.level(2))
        // M4's phone-only tables exist and start empty
        assertEquals(0, db.rexQueries.localFeeds().executeAsList().size)
        val id = io.github.reosam.rex.local.LocalStore(db).subscribe("https://b.example/feed", "b.example")
        assertEquals("https://b.example/feed", db.rexQueries.localFeedById(id).executeAsOne().feedUrl)
    }

    /** The owner's phone has M4's database (schema 5); M5 must add tags, rules and search without losing anything. */
    @Test
    fun anM4DatabaseGetsTheNewTablesAndItsPostsBecomeSearchable() {
        val file = Files.createTempFile("rex-v5", ".db").toFile().also { it.delete(); it.deleteOnExit() }
        val v5 = javaClass.getResource("/schema-v5.sql")!!.readText()
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use { st ->
                v5.lines().joinToString("\n") { it.substringBefore("--") }
                    .split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach { st.execute(it) }
                st.execute("INSERT INTO Feed(id, title, siteUrl, feedUrl) VALUES (1, 'Blog', '', 'https://b.example/feed')")
                st.execute("INSERT INTO Entry(id, feedId, title, url, published, changedAt) VALUES (5, 1, 'Dynamos at dusk', '', 1, 1)")
                st.execute("INSERT INTO EntryContent(entryId, content) VALUES (5, '<p>A note on <b>café</b> wiring &amp; quokkas.</p>')")
                st.execute("INSERT INTO Entry(id, feedId, title, url, published, changedAt) VALUES (6, 1, 'Second', '', 2, 2)")
                st.execute("INSERT INTO EntryContent(entryId, content) VALUES (6, '<p>Short.</p>')")
                st.execute("INSERT INTO FullContent(entryId, content, fetchedAt) VALUES (6, '<p>Only the full article mentions zebus.</p>', 1)")
                st.execute("INSERT INTO LocalFeed(id, feedUrl, title, addedAt, etag, lastModified) VALUES (1, 'https://b.example/feed', 'Blog', 1, 'W/\"x\"', 'Mon')")
                st.execute("PRAGMA user_version = 5")
            }
        }

        val db = jvmDatabase(file.path)
        val q = db.rexQueries
        assertEquals(10L, RexDatabase.Schema.version)
        assertEquals(RexDatabase.Schema.version, DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use { it.executeQuery("PRAGMA user_version").getLong(1) }
        })
        // Old posts get their tags from the next sync (Miniflux) or the next whole fetch (phone-only)
        assertEquals("1", q.getValue(SearchIndex.KEY_TAGS_BACKFILL).executeAsOneOrNull())
        val local = q.localFeedById(1).executeAsOne()
        assertEquals(null, local.etag)
        assertEquals(null, local.lastModified)
        // and are added to the search index in the background
        assertEquals(true, SearchIndex.backfillPending(db))
        assertEquals(0L, q.indexedCount().executeAsOne())
        assertEquals(2, SearchIndex.backfill(db))
        assertEquals(0, SearchIndex.backfill(db))
        assertEquals(false, SearchIndex.backfillPending(db))
        fun search(words: String) = DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.prepareStatement("SELECT rowid FROM EntrySearch WHERE EntrySearch MATCH ? ORDER BY rowid").use { st ->
                st.setString(1, words)
                st.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.getLong(1)) } }
            }
        }
        assertEquals(listOf(5L), search("dynamos"))
        assertEquals(listOf(5L), search("quokkas"))
        assertEquals(listOf(5L), search("cafe"), "accents are ignored")
        assertEquals(listOf(6L), search("zebus"), "the full article's text is searched too")
        // The new tables work
        q.setTags(5, listOf(" Physics ", "physics", "", "Long   read"))
        assertEquals(listOf("Long read", "Physics"), q.tagsOf(5).executeAsList())
        // M6.1: the stored full article has no word count until it is counted once in the background
        val repo = RexRepository(db)
        assertEquals(0L, repo.postLength(6))
        runBlocking { repo.countFullArticleWordsOnce() }
        assertEquals(6L, repo.postLength(6), "the full article's six words")
        assertEquals(0L, repo.postLength(5), "no full article; the old row's own count stays as it was")
        repo.saveFullArticle(5, "<p>Now a full article of eight words here.</p>")
        assertEquals(8L, repo.postLength(5))
    }

    /** The owner's phone has M6.1's database (schema 7); M7 Part 3 adds listening positions and the queue. */
    @Test
    fun anM61DatabaseGetsListeningPositionsAndTheQueue() {
        val file = Files.createTempFile("rex-v7", ".db").toFile().also { it.delete(); it.deleteOnExit() }
        val v7 = javaClass.getResource("/schema-v7.sql")!!.readText()
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use { st ->
                v7.lines().joinToString("\n") { it.substringBefore("--") }
                    .split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach { st.execute(it) }
                st.execute("INSERT INTO Feed(id, title, siteUrl, feedUrl) VALUES (1, 'Blog', '', 'https://b.example/feed')")
                st.execute("INSERT INTO Entry(id, feedId, title, url, published, changedAt) VALUES (5, 1, 'Post', '', 1, 1)")
                st.execute("INSERT INTO Entry(id, feedId, title, url, published, changedAt) VALUES (6, 1, 'Next', '', 2, 2)")
                st.execute("INSERT INTO Position(entryId, full, scrollFraction, updated) VALUES (5, 0, 0.42, 1000)")
                st.execute("INSERT INTO KeyValue(key, value) VALUES ('listening', '1.5;1;')")
                st.execute("PRAGMA user_version = 7")
            }
        }

        val db = jvmDatabase(file.path)
        val repo = RexRepository(db) { 2000L }
        assertEquals(10L, RexDatabase.Schema.version)
        assertEquals(RexDatabase.Schema.version, DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use { it.executeQuery("PRAGMA user_version").getLong(1) }
        })
        // Everything kept, the new tables empty and the switch off
        assertEquals("Post", repo.post(5)!!.title)
        assertEquals(0.42, repo.position(5))
        assertEquals(1000L, repo.positionUpdated(5))
        assertEquals(1.5f, repo.listenSettings.speed)
        assertEquals(null, repo.listenPosition(5))
        assertEquals(emptyList(), repo.listenQueue())
        assertEquals(false, repo.listenButton)
        // and work
        repo.saveListenPosition(5, 12, full = false)
        assertEquals(ListenPosition(5, 12, false, 2000L), repo.listenPosition(5))
        repo.enqueue(6); repo.enqueue(5)
        assertEquals(listOf(6L, 5L), repo.listenQueue().map { it.entryId })
        assertEquals(6L, repo.takeNextQueued())
        assertEquals(listOf(5L), repo.listenQueue().map { it.entryId })
    }

    /** The owner's phone has M8 Part 2's database (schema 8); M8 Part 3 dates what devices share. */
    @Test
    fun anM8DatabaseGetsTimesForWhatIsSharedAndLosesNothing() {
        val file = Files.createTempFile("rex-v8", ".db").toFile().also { it.delete(); it.deleteOnExit() }
        val v8 = javaClass.getResource("/schema-v8.sql")!!.readText()
        val before = System.currentTimeMillis() / 1000 * 1000
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use { st ->
                v8.lines().joinToString("\n") { it.substringBefore("--") }
                    .split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach { st.execute(it) }
                for (id in 1..5) st.execute("INSERT INTO Feed(id, title, siteUrl, feedUrl) VALUES ($id, 'Blog $id', '', 'https://b$id.example/feed')")
                st.execute("INSERT INTO Entry(id, feedId, title, url, published, changedAt) VALUES (7, 1, 'Open Thread 9', 'https://b1.example/7', 1, 1)")
                // Front by hand; Digest after a suggestion; Quiet, where new blogs started; Shelf with no row
                st.execute("INSERT INTO FeedLevel(feedId, level, byHand, frontOrder, changedAt) VALUES (1, 0, 1, 1, 1000)")
                st.execute("INSERT INTO FeedLevel(feedId, level, byHand, frontOrder, changedAt) VALUES (2, 2, 0, 0, 2000)")
                st.execute("INSERT INTO LevelChange(feedId, fromLevel, toLevel, at, automatic) VALUES (2, 1, 2, 2000, 1)")
                st.execute("INSERT INTO FeedLevel(feedId, level, byHand, frontOrder, changedAt) VALUES (3, 3, 0, 0, 3000)")
                st.execute("INSERT INTO FeedLevel(feedId, level, byHand, frontOrder, changedAt) VALUES (5, 0, 1, 0, 5000)")
                st.execute("INSERT INTO FeedSetting(feedId, alwaysFull) VALUES (4, 1)")
                st.execute("INSERT INTO Rule(id, feedId, kind, value, createdAt, fromSuggestion) VALUES (1, 1, 0, 'Open Thread', 4000, 1)")
                st.execute("INSERT INTO EntryHidden(entryId, ruleId) VALUES (7, 1)")
                st.execute("INSERT INTO Dislike(entryId, at) VALUES (7, 6000)")
                st.execute("INSERT INTO LevelSuggestion(feedId, fromLevel, toLevel, createdAt, state, decidedAt) VALUES (2, 1, 2, 1500, 1, 2000)")
                st.execute("INSERT INTO RuleSuggestion(feedId, kind, value, createdAt, state, decidedAt) VALUES (1, 3, 'ads', 1500, 2, 2500)")
                st.execute("INSERT INTO LocalFeed(id, feedUrl, title, addedAt) VALUES (9, 'https://b9.example/feed', 'Nine', 900)")
                st.execute("PRAGMA user_version = 8")
            }
        }

        val db = jvmDatabase(file.path)
        val repo = RexRepository(db)
        assertEquals(10L, RexDatabase.Schema.version)
        assertEquals(RexDatabase.Schema.version, DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use { it.executeQuery("PRAGMA user_version").getLong(1) }
        })
        // As it was
        assertEquals(listOf(Level.Front, Level.Digest, Level.Quiet, Level.Shelf, Level.Front), (1L..5L).map { repo.level(it) })
        assertEquals(listOf(5L, 1L), repo.levels().filter { it.level == Level.Front }.map { it.feedId })
        assertEquals(true, repo.alwaysFull(4))
        assertEquals("title contains Open Thread", repo.rules().single().label)
        assertEquals(1L, repo.hidingRule(7)?.id)
        assertEquals(true, repo.isDisliked(7))

        // Dated as the database already knew; this update's time only for what had none, and 0 for a level nobody chose
        val own = SettingsTransfer(db, repo) { 0 }.shared.own()
        fun at(kind: SharedKind, feed: String, detail: String = "") = own.items[SharedKey(kind, feed, detail)]?.stamp?.at
        assertEquals(listOf(1000L, 2000L, 0L, null, 5000L), (1..5).map { at(SharedKind.Level, "b$it.example/feed") })
        assertEquals(4000L, at(SharedKind.Rule, "b1.example/feed", "title:open thread"))
        assertEquals(6000L, at(SharedKind.Dislike, "b1.example/feed", "https://b1.example/7"))
        assertEquals(2000L, at(SharedKind.LevelAnswer, "b2.example/feed", "1500"))
        assertEquals(2500L, at(SharedKind.RuleAnswer, "b1.example/feed", "tag:ads"))
        val update = at(SharedKind.AlwaysFull, "b4.example/feed")!!
        assertEquals(true, update in before..System.currentTimeMillis(), "$update")
        assertEquals(true, at(SharedKind.FrontOrder, "b1.example/feed")!! in before..System.currentTimeMillis())
        assertEquals(null, at(SharedKind.FrontOrder, "b2.example/feed"))
        assertEquals(900L, db.rexQueries.localFeedById(9).executeAsOne().addedAt)
        assertEquals(own.device, own.items.values.map { it.stamp.by }.distinct().single(), "all this device's")
        // The table of removals works
        repo.deleteRule(1)
        assertEquals(1, db.rexQueries.removedItems().executeAsList().size)
    }

    /** The owner's phone has 0.7.0's database (schema 9), which knew no icons. */
    @Test
    fun a070DatabaseGetsRoomForIconsAndKeepsItsBlogs() {
        val file = Files.createTempFile("rex-v9", ".db").toFile().also { it.delete(); it.deleteOnExit() }
        val v9 = javaClass.getResource("/schema-v9.sql")!!.readText()
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use { st ->
                v9.lines().joinToString("\n") { it.substringBefore("--") }
                    .split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach { st.execute(it) }
                st.execute("INSERT INTO Feed(id, title, siteUrl, feedUrl, addedAt) VALUES (1, 'Blog', 'https://b1.example', 'https://b1.example/feed', 77)")
                st.execute("INSERT INTO LocalFeed(id, feedUrl, title, addedAt, changedBy) VALUES (1, 'https://b1.example/feed', 'Blog', 77, 'x')")
                st.execute("PRAGMA user_version = 9")
            }
        }

        val q = jvmDatabase(file.path).rexQueries
        assertEquals(10L, RexDatabase.Schema.version)
        val feed = q.feedById(1).executeAsOne()
        assertEquals("Blog", feed.title)
        assertEquals(77L, feed.addedAt)
        assertEquals(null, feed.icon)
        val local = q.localFeedById(1).executeAsOne()
        assertEquals("x", local.changedBy)
        assertEquals(null, local.icon)
        assertEquals("" to 0L, local.feedIcon to local.iconNext, "one is looked for after the next refresh")
        // and the table works
        q.setFeedIcon("miniflux-3", 1)
        assertEquals(listOf("miniflux-3"), q.iconsWanted().executeAsList())
        q.putIcon("miniflux-3", byteArrayOf(1, 2))
        assertEquals(emptyList(), q.iconsWanted().executeAsList())
        val use = q.iconUses().executeAsOne()
        assertEquals(1L, use.feedId)
        assertEquals(listOf<Byte>(1, 2), q.iconData(use.iconId).executeAsOne().toList())
    }
}
