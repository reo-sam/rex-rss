package io.github.reosam.rex.data

import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.sync.SyncEngine
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class SearchTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L

    private fun blog(id: Long, title: String, site: String = "https://blog$id.example") = BlogRef(id, title, site)

    @Test
    fun blogsMatchPrefixFirstThenWordsAndAddressesThenAnywhereThenLettersInOrder() {
        val blogs = listOf(
            blog(1, "Astral Codex Ten"),
            blog(2, "The Dynamics Letter"),
            blog(3, "Hydynamo Notes"),
            blog(4, "Dynomight"),
            blog(5, "Plain Words", site = "https://www.dyn.example"),
            blog(6, "Daily Young News"),
            blog(7, "dynamic programming"),
        )
        val got = matchBlogs(blogs, "dyn").map { it.feedId }
        // Titles starting with it, alphabetically; then a word or an address starting with it; then inside; then in order
        assertEquals(listOf(7L, 4L, 5L, 2L, 3L, 6L), got)
        assertEquals(listOf(4L, 7L), matchBlogs(blogs, "DYNOM").map { it.feedId }, "case doesn't matter; d-y-n-o-m in order comes last")
        assertEquals(emptyList(), matchBlogs(blogs, "  "), "nothing typed, nothing listed")
        assertEquals(listOf(1L), matchBlogs(blogs, "codex").map { it.feedId })
        assertEquals(listOf(5L), matchBlogs(blogs, "dyn.ex").map { it.feedId }, "by address, without www.")
        assertEquals(listOf(9L), matchBlogs(listOf(blog(9, "Café Society")), "cafe").map { it.feedId }, "accents ignored")
        assertEquals(emptyList(), matchBlogs(blogs, "dy").filter { it.feedId == 6L }, "two letters are too few for letters in order")
    }

    @Test
    fun blogsMatchWithinAHundredMillisecondsOverThreeHundred() {
        val words = listOf("dynamo", "codex", "letters", "marginal", "slate", "notes", "daily", "review", "astral", "plain")
        val blogs = (1L..300L).map { blog(it, "${words[(it % 10).toInt()]} ${words[((it / 10) % 10).toInt()]} $it") }
        matchBlogs(blogs, "d") // warm up
        val mark = TimeSource.Monotonic.markNow()
        for (typed in listOf("d", "dy", "dyn", "dyna", "dynam")) matchBlogs(blogs, typed)
        val perKeystroke = mark.elapsedNow().inWholeMilliseconds / 5
        assertTrue(perKeystroke < 100, "$perKeystroke ms a keystroke")
    }

    @Test
    fun theQueryBecomesWordsWithTheLastOneAPrefixWhileTyping() {
        assertEquals(SearchExpression("open thr*", "title:open title:thr*"), searchExpression("Open thr"))
        assertEquals("open thread", searchExpression("open thread ")!!.anywhere, "a space ends the word")
        // No operators of Rex's own: quotes, minus and capital OR are words like any other
        assertEquals("and minus quoted or x*", searchExpression("AND -minus \"quoted\" OR x")!!.anywhere)
        assertEquals(listOf("don", "t"), searchWords("Don't"))
        assertNull(searchExpression(" -- "))
        assertNull(searchExpression(""))
    }

    @Test
    fun theSnippetShowsTheTextAroundTheMatch() {
        val text = "Opening words of a long post. " + "Filler sentence here. ".repeat(20) +
            "The bridge was built in Ålesund in 1890, and nobody remembers why. " + "More filler. ".repeat(20)
        val line = snippet(text, listOf("alesund"))
        assertTrue(line.startsWith("\u2026") && line.endsWith("\u2026"), line)
        assertTrue(line.contains("Ålesund in 1890"), line)
        assertTrue(line.length <= 145, "${line.length} characters")
        assertTrue(snippet(text, listOf("nowhere")).startsWith("Opening words"), "no match: the opening")
        assertTrue(snippet(text, listOf("opening")).startsWith("Opening words"), "a match near the start: the opening")
        assertEquals("Short text.", snippet("Short text.", listOf("nothing")))
        assertEquals("", snippet("", listOf("x")))
    }

    private suspend fun db(): RexDatabaseAndRepo {
        val server = FakeFeedSource().apply {
            addFeed(1, "Alice's blog"); addFeed(2, "Bob's blog")
            addEntry(10, 1, published = now - 10 * hour, title = "Bridges of Norway", content = "<p>Ferries mostly.</p>")
            addEntry(11, 1, published = now - 5 * hour, title = "Notes", content = "<p>On the bridge at Ålesund we waited.</p>")
            addEntry(12, 2, published = now - 1 * hour, title = "A bridge too far", content = "<p>Films.</p>", read = true)
            addEntry(13, 2, published = now - 2 * hour, title = "Lunch", content = "<p>Bridgework at the dentist.</p>")
            addEntry(14, 2, published = now - 30 * hour, title = "Open Thread 9", content = "<p>Talk about bridges.</p>")
            addEntry(15, 1, published = now - 3 * hour, title = "Café culture", content = "<p>Coffee.</p>")
        }
        val database = jvmDatabase(null)
        SyncEngine(database).sync(server)
        return RexDatabaseAndRepo(database, RexRepository(database, now = { now }))
    }

    private data class RexDatabaseAndRepo(val db: io.github.reosam.rex.db.RexDatabase, val repo: RexRepository)

    @Test
    fun postsMatchingTheTitleComeFirstThenTheText() = runTest {
        val (_, repo) = db()
        val (rule, _) = repo.addRule(null, RuleKind.TitleContains, "open thread")

        // "bridge" as typed: a prefix, so bridges and Bridgework match too
        val found = repo.searchPosts("bridge", 50)
        assertEquals(listOf(12L, 10L, 13L, 11L, 14L), found.map { it.id }, "titles newest first, then text newest first")
        assertEquals(listOf(true, true, false, false, false), found.map { it.inTitle })
        assertTrue(found.first { it.id == 12L }.read, "read posts are marked, to dim")
        assertEquals(rule.id, found.first { it.id == 14L }.rule?.id, "a hidden post comes with its rule")
        assertNull(found.first { it.id == 10L }.rule)
        assertEquals("Bob's blog", found.first { it.id == 12L }.blogTitle)
        assertTrue(found.first { it.id == 11L }.snippet.contains("bridge at Ålesund"))

        // A finished word matches only itself
        assertEquals(listOf(12L, 11L), repo.searchPosts("bridge ", 50).map { it.id })
        // Every word must be there, in the title or the text
        assertEquals(listOf(11L), repo.searchPosts("bridge alesund", 50).map { it.id }, "accents folded")
        assertEquals(listOf(15L), repo.searchPosts("cafe", 50).map { it.id })
        assertEquals(listOf(12L, 10L), repo.searchPosts("bridge", 2).map { it.id }, "a page at a time")
        assertEquals(listOf(13L), repo.searchPosts("bridge", 1, offset = 2).map { it.id })
        assertEquals(emptyList(), repo.searchPosts("\"-", 50))
    }

    /** After an update, opening Rex indexes the posts it already had, without waiting for a sync. */
    @Test
    fun openingRexAfterAnUpdateIndexesOlderPostsWithoutASync() = kotlinx.coroutines.runBlocking {
        val server = FakeFeedSource()
        server.addFeed(1, "Alice's blog")
        for (i in 1L..120) server.addEntry(i, 1, published = 1_700_000_000_000L + i, title = "Post $i", content = "<p>word$i</p>")
        val rex = io.github.reosam.rex.testApp(server)
        rex.signIn("http://100.64.0.1", io.github.reosam.rex.GOOD_KEY)
        rex.sync()
        // As migration 5 leaves a database from 0.3: no index yet, and the backfill waiting
        rex.db.rexQueries.clearSearch()
        rex.db.rexQueries.putValue(SearchIndex.KEY_SEARCH_BACKFILL, "1")
        assertTrue(rex.searchStillIndexing)
        val syncs = server.queries.size
        rex.syncIfStale()
        assertEquals(syncs, server.queries.size, "the last sync is fresh, so no sync")
        assertEquals(false, rex.searchStillIndexing)
        assertEquals(120L, rex.db.rexQueries.indexedCount().executeAsOne())
        assertEquals(listOf(77L), PostSearch.find(rex.db, "word77", 10).map { it.id })
    }

    @Test
    fun everythingIsEveryPostNewestFirstHiddenOnesIncluded() = runTest {
        val (_, repo) = db()
        repo.addRule(null, RuleKind.TitleContains, "open thread")
        val all = repo.everything(100)
        assertEquals(listOf(12L, 13L, 15L, 11L, 10L, 14L), all.map { it.id })
        assertTrue(all.last().rule != null)
        assertEquals(listOf(15L, 11L), repo.everything(2, offset = 2).map { it.id })
        assertEquals(10L, repo.nextPost(11, ReaderOrigin.Everything))
        assertEquals(14L, repo.nextPost(10, ReaderOrigin.Everything), "hidden posts are in Everything, so Next reaches them")
        assertNull(repo.nextPost(14, ReaderOrigin.Everything))
    }

    @Test
    fun theServerSearchAddsOnlyPostsRexDoesNotHaveFromBlogsItFollows() = runTest {
        val server = FakeFeedSource().apply {
            addFeed(1, "Alice's blog")
            addEntry(10, 1, published = now - 10 * hour, title = "Bridges of Norway")
            addEntry(11, 1, published = now - 20 * hour, title = "Old bridge notes")
        }
        val database = jvmDatabase(null)
        val engine = SyncEngine(database)
        engine.sync(server)
        val repo = RexRepository(database, now = { now })
        // The device dropped post 11; the server still has it, and a post from a blog Rex doesn't follow
        database.rexQueries.deleteEntries(listOf(11L))
        database.rexQueries.unindexEntry(11)
        server.entries[99] = server.entries.getValue(11).copy(id = 99, feedId = 7)

        val found = serverSearch(database, server, "bridge")!!
        assertEquals(listOf(11L), found.map { it.entry.id })
        assertEquals("Alice's blog", found.single().blogTitle)
        assertEquals(listOf("bridge"), server.searches, "sent as typed")

        // Opening it stores it like a synced post: then it's in the blog and in local search
        engine.keep(found.single().entry)
        assertEquals("Old bridge notes", repo.post(11)?.title)
        assertEquals(listOf(10L, 11L), repo.searchPosts("bridge", 50).map { it.id })
        assertEquals(emptyList(), serverSearch(database, server, "bridge"), "nothing more once it's here")

        // Phone-only mode's source has no search of its own
        val local = object : io.github.reosam.rex.source.FeedSource by server {
            override suspend fun search(text: String, limit: Int): List<io.github.reosam.rex.source.RemoteEntry>? = null
        }
        assertNull(serverSearch(database, local, "bridge"))
    }
}
