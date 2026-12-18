package io.github.reosam.rex.data

import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.sync.SyncEngine
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RulesTest {
    private fun rule(kind: RuleKind, value: String, feedId: Long? = null) = Rule(1, feedId, kind, value)

    @Test
    fun aTitlePhraseMatchesWholeWordsInAnyCase() {
        val thread = rule(RuleKind.TitleContains, "thread")
        assertTrue(thread.matchesPost("Open Thread #42", 100, emptyList()))
        assertFalse(thread.matchesPost("Threads I liked", 100, emptyList()), "thread doesn't match threads")
        assertFalse(thread.matchesPost("Rethreading", 100, emptyList()))

        val open = rule(RuleKind.TitleContains, "open thread")
        assertTrue(open.matchesPost("open thread #42", 100, emptyList()))
        assertTrue(open.matchesPost("OPEN THREAD", 100, emptyList()))
        assertTrue(open.matchesPost("Weekly: Open-Thread, again", 100, emptyList()), "punctuation is a break")
        assertFalse(open.matchesPost("Thread, open", 100, emptyList()), "in order")
        assertFalse(open.matchesPost("Open the thread", 100, emptyList()), "next to each other")

        assertTrue(rule(RuleKind.TitleContains, "Links for December").matchesPost("Links for December 2026", 1, emptyList()))
        assertTrue(rule(RuleKind.TitleContains, "don't").matchesPost("Why I Don\u2019t Blog", 1, emptyList()), "apostrophes either way")
        assertTrue(rule(RuleKind.TitleContains, "café").matchesPost("Café notes", 1, emptyList()))
        assertTrue(rule(RuleKind.TitleContains, "#42").matchesPost("Open Thread 42", 1, emptyList()))
        assertFalse(rule(RuleKind.TitleContains, "  ").matchesPost("Anything", 1, emptyList()), "an empty phrase hides nothing")
    }

    @Test
    fun titleRulesIgnoreAccentsAndKeepVowelSignsInTheirWord() {
        assertTrue(rule(RuleKind.TitleContains, "cafe").matchesPost("Café notes", 1, emptyList()), "accents ignored, as search ignores them")
        assertTrue(rule(RuleKind.TitleContains, "Café").matchesPost("cafe notes", 1, emptyList()))
        assertEquals(listOf("हिंदी", "दिवस"), matchWords("हिंदी दिवस"), "a vowel sign is part of its word")
        assertTrue(rule(RuleKind.TitleContains, "हिंदी").matchesPost("हिंदी दिवस पर", 1, emptyList()))
        assertFalse(rule(RuleKind.TitleContains, "हिंद").matchesPost("हिंदी दिवस", 1, emptyList()), "whole words only")
        assertTrue(rule(RuleKind.TitleContains, "اردو شاعری").matchesPost("اردو شاعری کی تاریخ", 1, emptyList()))
        assertEquals(listOf("उर्दू", "शायरी"), titleTokens("“उर्दू शायरी!”"), "tapping a word keeps its last vowel sign")
    }

    @Test
    fun titleRulesMadeBeforeTheUpdateAreMatchedAgainOnce() {
        val t = LevelTestData()
        t.blog(1)
        val id = t.post(1, HOUR_MS)
        t.q.updateEntryText("Café notes", "", "", t.now - HOUR_MS, t.now, 500, id)
        val (r, _) = t.repo.addRule(1, RuleKind.TitleContains, "cafe")
        t.q.unhideRule(r.id) // as the old matching, which kept accents, left it
        assertTrue(t.repo.filteredPosts(1).isEmpty())
        t.repo.rematchTitleRulesOnce()
        assertEquals(id, t.repo.filteredPosts(1).single().post.id)
        t.q.unhideRule(r.id)
        t.repo.rematchTitleRulesOnce()
        assertTrue(t.repo.filteredPosts(1).isEmpty(), "only once")
    }

    @Test
    fun lengthsCompareTheWordCount() {
        val under = rule(RuleKind.Under, "150")
        assertTrue(under.matchesPost("Teaser", 149, emptyList()))
        assertFalse(under.matchesPost("Teaser", 150, emptyList()))
        val over = rule(RuleKind.Over, "3000")
        assertTrue(over.matchesPost("Long", 3001, emptyList()))
        assertFalse(over.matchesPost("Long", 3000, emptyList()))
        assertFalse(rule(RuleKind.Under, "many").matchesPost("x", 1, emptyList()))
    }

    @Test
    fun tagsMatchWithoutCase() {
        val podcast = rule(RuleKind.Tagged, "podcast")
        assertTrue(podcast.matchesPost("x", 1, listOf("Essays", "Podcast")))
        assertTrue(rule(RuleKind.Tagged, " long  read ").matchesPost("x", 1, listOf("Long read")))
        assertFalse(podcast.matchesPost("x", 1, listOf("podcasts")))
        assertFalse(podcast.matchesPost("podcast", 1, emptyList()), "the title isn't a tag")
    }

    @Test
    fun aBlogRuleKeepsToItsBlogAndAnEveryBlogRuleReachesAll() {
        val blog = rule(RuleKind.TitleContains, "links", feedId = 1)
        assertTrue(blog.matches(1, "Links", 1, emptyList()))
        assertFalse(blog.matches(2, "Links", 1, emptyList()))
        val every = rule(RuleKind.TitleContains, "links")
        assertTrue(every.matches(2, "Links", 1, emptyList()))
    }

    @Test
    fun labelsNameTheRule() {
        assertEquals("title contains Open Thread", rule(RuleKind.TitleContains, " Open Thread ").label)
        assertEquals("under 150 words", rule(RuleKind.Under, "150").label)
        assertEquals("over 3,000 words", rule(RuleKind.Over, "3000").label)
        assertEquals("tagged podcast", rule(RuleKind.Tagged, "podcast").label)
    }

    /** Home, Front, Digest and the blog page agree after a rule is added, and again after it is deleted. */
    @Test
    fun everyListAgreesWhenARuleComesAndGoes() {
        val t = LevelTestData(zoneId = "UTC")
        t.blog(1, "Alice"); t.blog(2, "Bob"); t.blog(3, "Carol")
        t.repo.setLevel(2, Level.Front)
        t.repo.setLevel(3, Level.Digest)
        fun post(feedId: Long, ageMs: Long, title: String, words: Long = 500): Long {
            val id = t.post(feedId, ageMs)
            t.q.updateEntryText(title, "https://x.example/$id", "", t.now - ageMs, t.now, words, id)
            return id
        }
        val aliceOld = post(1, 3 * HOUR_MS, "A real essay")
        val aliceThread = post(1, 1 * HOUR_MS, "Open Thread #42")
        val bobPost = post(2, 2 * HOUR_MS, "Notes")
        val bobThread = post(2, 30 * 60_000L, "open thread 7")
        val carolThread = post(3, HOUR_MS, "Open thread")
        val carolPost = post(3, 2 * HOUR_MS, "Results")
        // Bob is Front; Alice sorts above Carol's absence on Shelf by her newest post
        fun homeIds() = t.repo.home(5).associate { it.feedId to it.posts.map { p -> p.id } }
        fun digestIds() = t.repo.digestIssue(weekStartOf(t.now, "UTC")).postIds
        assertEquals(listOf(aliceThread, aliceOld), homeIds()[1])
        assertEquals(listOf(bobThread, bobPost), homeIds()[2])
        assertEquals(listOf(carolThread, carolPost), digestIds())

        val (rule, hidden) = t.repo.addRule(null, RuleKind.TitleContains, "Open Thread")
        assertEquals(3, hidden)
        assertEquals(listOf(aliceOld), homeIds()[1])
        assertEquals(listOf(bobPost), homeIds()[2], "gone from Front's card")
        assertEquals(listOf(carolPost), digestIds())
        assertEquals(listOf(aliceOld), t.repo.blogPage(1, 50, 0).map { it.id })
        val filtered = t.repo.filteredPosts(1)
        assertEquals(listOf(aliceThread), filtered.map { it.post.id })
        assertEquals("title contains Open Thread", filtered.single().rule.label)
        assertEquals(1, t.repo.filteredCount(1))
        // Hidden, never changed: still unread, still stored
        assertEquals(false, t.repo.post(aliceThread)!!.read)
        assertEquals(rule.id, t.repo.hidingRule(aliceThread)!!.id)
        // Home's age and order follow the newest post shown
        val alice = t.repo.home(5).single { it.feedId == 1L }
        assertEquals(t.now - 3 * HOUR_MS, alice.lastPublished)
        // Next from the blog page skips it
        assertNull(t.repo.nextPost(aliceOld, ReaderOrigin.Blog(1)))

        t.repo.deleteRule(rule.id)
        assertEquals(listOf(aliceThread, aliceOld), homeIds()[1])
        assertEquals(listOf(bobThread, bobPost), homeIds()[2])
        assertEquals(listOf(carolThread, carolPost), digestIds())
        assertEquals(listOf(aliceThread, aliceOld), t.repo.blogPage(1, 50, 0).map { it.id })
        assertTrue(t.repo.filteredPosts(1).isEmpty())
        assertNull(t.repo.hidingRule(aliceThread))
    }

    @Test
    fun aBlogNeverRisesOnHomeForAHiddenPost() {
        val t = LevelTestData()
        t.blog(1, "Alice"); t.blog(2, "Bob")
        t.post(1, 2 * HOUR_MS)
        val teaser = t.post(2, 3 * HOUR_MS)
        t.post(2, 3 * 24 * HOUR_MS)
        assertEquals(listOf(1L, 2L), t.repo.home(3).map { it.feedId })
        // Bob's newest post becomes a teaser newer than anything of Alice's
        t.q.updateEntryText("Teaser", "", "", t.now - HOUR_MS, t.now, 40, teaser)
        t.q.refreshLastPublished()
        assertEquals(listOf(2L, 1L), t.repo.home(3).map { it.feedId })
        t.repo.addRule(2, RuleKind.Under, "150")
        assertEquals(listOf(1L, 2L), t.repo.home(3).map { it.feedId })
    }

    @Test
    fun theChipNamesTheFirstRuleMadeAndEditingARuleBringsBackWhatItNoLongerMatches() {
        val t = LevelTestData()
        t.blog(1)
        val id = t.post(1, HOUR_MS)
        t.q.updateEntryText("Weekly links", "", "", t.now - HOUR_MS, t.now, 90, id)
        val (first, _) = t.repo.addRule(1, RuleKind.Under, "150")
        t.repo.addRule(null, RuleKind.TitleContains, "links")
        assertEquals(first.id, t.repo.filteredPosts(1).single().rule.id)
        assertEquals(2, t.repo.ruleCounts().values.sum())
        t.repo.updateRule(first.id, 1, RuleKind.Under, "50")
        assertEquals("title contains links", t.repo.filteredPosts(1).single().rule.label)
        assertEquals(1, t.repo.wouldHide(1, RuleKind.Under, "100"))
        assertEquals(0, t.repo.wouldHide(2, RuleKind.Under, "100"))
    }

    /** Posts that arrive after a rule is made are hidden as they are stored, tags included. */
    @Test
    fun newPostsAreHiddenAsTheyArrive() = runTest {
        val db = jvmDatabase(null)
        var now = 1_800_000_000_000L
        val repo = RexRepository(db) { now }
        val server = FakeFeedSource()
        server.addFeed(1)
        server.addEntry(1, 1, published = now - HOUR_MS)
        SyncEngine(db) { now }.sync(server)
        repo.addRule(null, RuleKind.Tagged, "podcast")
        repo.addRule(1, RuleKind.TitleContains, "open thread")
        server.addEntry(2, 1, published = now - 30 * 60_000L, tags = listOf("Podcast"))
        server.addEntry(3, 1, published = now - 20 * 60_000L, title = "Open Thread 3")
        server.addEntry(4, 1, published = now - 10 * 60_000L, title = "Openly threaded")
        now += 60_000
        SyncEngine(db) { now }.sync(server)
        assertEquals(listOf(4L, 1L), repo.blogPage(1, 50, 0).map { it.id })
        assertEquals(listOf(3L, 2L), repo.filteredPosts(1).map { it.post.id })
        assertEquals(listOf("title contains open thread", "tagged podcast"), repo.filteredPosts(1).map { it.rule.label })
    }

    @Test
    fun lengthsAreRoundedSoTheRuleStillHidesThePost() {
        assertEquals(150L, roundedLength(120, under = true))
        assertEquals(100L, roundedLength(120, under = false))
        assertEquals(200L, roundedLength(150, under = true), "under 150 wouldn't hide a post of exactly 150")
        assertEquals(100L, roundedLength(150, under = false))
        assertEquals(50L, roundedLength(4, under = true))
        assertNull(roundedLength(4, under = false), "over 0 would hide nearly everything")
        assertEquals(3_500L, roundedLength(3_210, under = true))
        assertEquals(3_000L, roundedLength(3_210, under = false))
        assertEquals(12_000L, roundedLength(11_400, under = true))
        assertNull(roundedLength(0, under = true), "a post with no words to count")
        for (n in listOf(1L, 49, 50, 51, 199, 200, 999, 1_000, 4_999, 5_000, 20_001)) {
            assertTrue(Rule(1, null, RuleKind.Under, roundedLength(n, true).toString()).matchesPost("x", n, emptyList()), "under, $n")
            roundedLength(n, false)?.let { assertTrue(Rule(1, null, RuleKind.Over, it.toString()).matchesPost("x", n, emptyList()), "over, $n") }
        }
    }

    @Test
    fun titleWordsAreChosenAsOneRun() {
        assertEquals(listOf("Open", "Thread", "42"), titleTokens("Open Thread #42"))
        assertEquals(listOf("Links", "for", "December"), titleTokens("  Links — for December!"))
        assertEquals(listOf("Don’t", "panic"), titleTokens("“Don’t panic”"))
        var run: IntRange? = null
        run = tapTitleWord(run, 1); assertEquals(1..1, run)
        run = tapTitleWord(run, 2); assertEquals(1..2, run, "the next word joins")
        run = tapTitleWord(run, 0); assertEquals(0..2, run, "so does the one before")
        run = tapTitleWord(run, 2); assertEquals(0..1, run, "an end word leaves")
        run = tapTitleWord(run, 0); assertEquals(1..1, run)
        run = tapTitleWord(run, 4); assertEquals(4..4, run, "a word apart starts again")
        run = tapTitleWord(run, 4); assertNull(run, "the last word leaves")
        assertEquals(2..2, tapTitleWord(1..3, 2), "a word in the middle starts again")
    }

    @Test
    fun filtersListEveryBlogRulesFirstThenEachBlogByName() = runTest {
        val db = jvmDatabase(null)
        val server = FakeFeedSource().apply { addFeed(1, "Zebra notes"); addFeed(2, "Aardvark weekly"); addEntry(10, 1, 1000) }
        SyncEngine(db).sync(server)
        val repo = RexRepository(db)
        val z = repo.addRule(1, RuleKind.TitleContains, "zz").first
        val every = repo.addRule(null, RuleKind.Under, "150").first
        val a = repo.addRule(2, RuleKind.Tagged, "podcast").first
        val z2 = repo.addRule(1, RuleKind.Over, "3000").first
        assertEquals(
            listOf<Pair<String?, List<Long>>>(null to listOf(every.id), "Aardvark weekly" to listOf(a.id), "Zebra notes" to listOf(z.id, z2.id)),
            repo.rulesByBlog().map { (name, rules) -> name to rules.map { it.id } },
        )
        assertEquals(listOf<Pair<String?, List<Long>>>("Zebra notes" to listOf(z.id, z2.id)),
            repo.rulesByBlog(1).map { (name, rules) -> name to rules.map { it.id } }, "a blog's own rules only")
        val seed = repo.ruleSeed(10)!!
        assertEquals(1L, seed.feedId)
        assertEquals("Post 10", seed.title)
        assertTrue(seed.wordCount > 0)
    }
}
