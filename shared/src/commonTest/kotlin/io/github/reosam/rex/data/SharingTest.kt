package io.github.reosam.rex.data

import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.MemoryFolders
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.WeeklyCopy.Companion.FILE_NAME
import io.github.reosam.rex.data.WeeklyCopy.Companion.PREVIOUS_NAME
import io.github.reosam.rex.local.FeedFetcher
import io.github.reosam.rex.local.FeedResponse
import io.github.reosam.rex.local.LocalStore
import io.github.reosam.rex.source.RemoteFeed
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import io.github.reosam.rex.ui.ReaderFont
import io.github.reosam.rex.ui.TextOptions
import io.github.reosam.rex.ui.ThemeChoice
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Share levels and rules through this folder" (M8 Part 3): devices with one folder between them, as a sync tool keeps it. */
class SharingTest {
    private val minute = 60_000L
    private val day = 86_400_000L
    private var now = 1_800_000_000_000L
    private val folders = MemoryFolders()
    private fun file(name: String = FILE_NAME) = folders.files.getValue("f")[name]

    private val feed = """<?xml version="1.0"?><rss version="2.0"><channel><title>T</title><link>https://x.example/</link>
        <item><title>One</title><link>https://x.example/1</link><guid>1</guid><description>Words</description></item></channel></rss>"""
    private val fetcher = FeedFetcher { url, _, _ -> FeedResponse.Fetched(url, null, null, null, feed.encodeToByteArray()) }

    /** A phone-only Rex following [blogs], each with one post. */
    private fun phone(vararg blogs: String): RexApp = testApp(now = { now }, folders = folders, feeds = fetcher).also { rex ->
        rex.startOnThisPhone()
        blogs.forEach { LocalStore(rex.db) { now }.subscribe("https://$it.example/feed", it) }
        runBlocking { rex.sync() }
    }

    /** A Rex on a Miniflux with [blogs]; its numbers start at [from], as two servers' would differ. */
    private fun miniflux(vararg blogs: String, from: Long = 100): Pair<RexApp, FakeFeedSource> {
        val server = FakeFeedSource()
        server.feeds += blogs.mapIndexed { i, b -> RemoteFeed(from + i, b, "https://$b.example/", "http://www.$b.example/feed/", 1) }
        val rex = testApp(server, now = { now }, folders = folders)
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        return rex to server
    }

    private fun RexApp.id(blog: String): Long = assertNotNull(followedFeed("https://$blog.example/feed"), blog).id
    private fun RexApp.level(blog: String) = repo.level(id(blog))
    private fun RexApp.share() = runBlocking { shareSettings() }
    private fun RexApp.join() = runBlocking { weeklyCopy.start("f", "Rex"); weeklyCopy.startSharing(); shareSettings() }
    private val RexApp.sharing get() = weeklyCopy.state.value?.sharing

    private fun later(ms: Long = minute) { now += ms }

    @Test
    fun twoDevicesEachChangingALevelAndARuleEndEqual() {
        val a = phone("one", "two", "three")
        val b = phone("one", "two", "three")
        a.join(); later(); b.join()
        a.repo.setLevel(a.id("one"), Level.Quiet)
        a.repo.addRule(a.id("two"), RuleKind.TitleContains, "Open Thread")
        later()
        b.repo.setLevel(b.id("two"), Level.Front)
        b.repo.setLevel(b.id("one"), Level.Digest) // later than a's
        b.repo.addRule(null, RuleKind.Under, "100")
        b.repo.setAlwaysFull(b.id("three"), true)
        later()
        a.share(); b.share(); a.share()
        for (rex in listOf(a, b)) {
            assertEquals(listOf(Level.Digest, Level.Front, Level.Shelf), listOf("one", "two", "three").map { rex.level(it) })
            assertEquals(setOf("title contains Open Thread", "under 100 words"), rex.repo.rules().map { it.label }.toSet())
            assertTrue(rex.repo.alwaysFull(rex.id("three")))
        }
        // Settled: nothing more to write, however often they meet
        val writes = folders.writes
        repeat(3) { later(); a.share(); b.share() }
        assertEquals(writes, folders.writes)
        assertEquals(now, a.sharing?.last)
        assertNull(a.sharing?.trouble)
    }

    @Test
    fun removalsSpreadAndDontComeBack() {
        val a = phone("one", "two")
        val b = phone("one")
        a.join(); later(); b.join()
        assertNotNull(b.followedFeed("https://two.example/feed"))
        val (rule, _) = a.repo.addRule(null, RuleKind.Tagged, "podcast")
        val post = a.repo.blogPage(a.id("one"), 1, 0).single().id
        a.repo.toggleDislike(post)
        later(); a.share(); b.share()
        val same = b.repo.blogPage(b.id("one"), 1, 0).single().id
        assertTrue(b.repo.isDisliked(same))
        assertEquals(1, b.repo.rules().size)

        later()
        b.repo.deleteRule(b.repo.rules().single().id)
        b.repo.toggleDislike(same)
        b.unsubscribe(b.id("two"))
        later(); b.share(); a.share(); b.share(); a.share()
        for (rex in listOf(a, b)) {
            assertTrue(rex.repo.rules().isEmpty())
            assertNull(rex.followedFeed("https://two.example/feed"))
        }
        assertFalse(a.repo.isDisliked(post))
        // Made again, it is back on both
        later()
        a.repo.addRule(null, rule.kind, rule.value)
        a.share(); b.share()
        assertEquals(1, b.repo.rules().size)
    }

    @Test
    fun undoingAnUnsubscribeTheOtherDeviceHasHeardOfBringsTheBlogBackThereToo() {
        val a = phone("one"); val b = phone("one")
        a.join(); later(); b.join()
        val id = a.id("one")
        a.unsubscribe(id)
        later(); a.share(); b.share()
        assertNull(b.followedFeed("https://one.example/feed"))
        a.undoUnsubscribe(id)
        a.share(); b.share()
        assertNotNull(b.followedFeed("https://one.example/feed"))
        assertNotNull(a.followedFeed("https://one.example/feed"))
    }

    @Test
    fun anEditedRuleReplacesTheOldOneOnTheOtherDevice() {
        val a = phone("one"); val b = phone("one")
        a.join(); later(); b.join()
        val (rule, _) = a.repo.addRule(null, RuleKind.Under, "100")
        a.share(); b.share(); later()
        a.repo.updateRule(rule.id, null, RuleKind.Under, "200")
        a.share(); b.share(); a.share()
        assertEquals(listOf("200"), a.repo.rules().map { it.value })
        assertEquals(listOf("200"), b.repo.rules().map { it.value })
    }

    @Test
    fun theOrderOfFrontIsTheLaterDragWhole() {
        val a = phone("one", "two", "three"); val b = phone("one", "two", "three")
        for (blog in listOf("one", "two", "three")) a.repo.setLevel(a.id(blog), Level.Front)
        a.join(); later(); b.join()
        fun RexApp.front() = repo.levels().filter { it.level == Level.Front }.map { b -> listOf("one", "two", "three").first { id(it) == b.feedId } }
        assertEquals(listOf("one", "two", "three"), b.front())
        a.repo.moveInFront(a.id("three"), 0); later()
        b.repo.moveInFront(b.id("one"), 2); later()
        a.share(); b.share(); a.share()
        assertEquals(listOf("two", "three", "one"), a.front())
        assertEquals(a.front(), b.front())
    }

    @Test
    fun aPhoneAloneFollowsTheOthersBlogsAndTheirLevelsAndFetchesThemAtOnce() {
        val a = phone("one", "two")
        a.repo.setLevel(a.id("two"), Level.Quiet)
        a.join(); later()
        // A new device where new blogs start on Digest: "one", on Shelf with nothing said, stays on Shelf
        val b = testApp(now = { now }, folders = folders, feeds = fetcher)
        b.startOnThisPhone(Level.Digest)
        b.join()
        assertEquals(Level.Shelf, b.level("one"))
        assertEquals(Level.Quiet, b.level("two"))
        assertEquals(1, b.repo.blogPage(b.id("one"), 5, 0).size, "fetched")
        assertEquals(now, b.sharing?.taken)
        later(); b.share(); a.share()
        assertEquals(Level.Shelf, a.level("one"))
    }

    @Test
    fun aMinifluxDeviceAndAPhoneAloneShareLevelsButTheServerKeepsItsSubscriptions() {
        val (m, _) = miniflux("one", "two")
        val p = phone("two", "three")
        m.repo.setLevel(m.id("two"), Level.Front)
        m.join(); later(); p.join(); later(); m.share()
        assertEquals(Level.Front, p.level("two"))
        assertNotNull(p.followedFeed("https://one.example/feed"), "the phone follows the server's blogs")
        assertNull(m.followedFeed("https://three.example/feed"), "the server's blogs are the server's to say")
        // Unsubscribed on the phone: gone from it for good, and still on the server
        p.unsubscribe(p.id("one"))
        later(); p.share(); m.share(); later(200 * day); m.share(); p.share(); m.share(); p.share()
        assertNull(p.followedFeed("https://one.example/feed"))
        assertNotNull(m.followedFeed("https://one.example/feed"))
        // A level for a blog the server doesn't have waits in the file, and is taken when the server gets it
        p.repo.setLevel(p.id("three"), Level.Digest)
        p.share(); m.share()
        val (m2, server2) = miniflux("two", from = 500)
        m2.join()
        assertEquals(Level.Front, m2.level("two"))
        server2.feeds += RemoteFeed(777, "three", "https://three.example/", "https://three.example/feed", 1)
        runBlocking { m2.sync() }
        m2.share()
        assertEquals(Level.Digest, m2.level("three"))
    }

    @Test
    fun aBlogUnsubscribedOnAMinifluxDeviceGoesFromTheOthersOnceTheServerHasDeletedIt() {
        val (m, server) = miniflux("one", "two")
        val p = phone("two")
        m.join(); later(); p.join()
        val one = m.id("one")
        assertNotNull(p.followedFeed("https://one.example/feed"))
        // While Undo is offered, and when the server can't be reached, the others hear nothing
        m.startUnsubscribing(one)
        later(); m.share(); p.share()
        assertNotNull(p.followedFeed("https://one.example/feed"))
        server.offline = true
        assertNotNull(runBlocking { m.finishUnsubscribing(one) })
        later(); m.share(); p.share(); m.share()
        assertNotNull(p.followedFeed("https://one.example/feed"))
        assertNotNull(m.followedFeed("https://one.example/feed"))

        server.offline = false
        m.startUnsubscribing(m.id("one"))
        assertNull(runBlocking { m.finishUnsubscribing(one) })
        repeat(3) { later(); m.share(); p.share() }
        for (rex in listOf(m, p)) {
            assertNull(rex.followedFeed("https://one.example/feed"))
            assertNotNull(rex.followedFeed("https://two.example/feed"))
        }
        // Nor does it come back once the removal is forgotten
        repeat(3) { later(100 * day); m.share(); p.share() }
        assertNull(p.followedFeed("https://one.example/feed"))

        // Subscribed to again on the server, it is on both
        server.feeds += RemoteFeed(900, "one", "https://one.example/", "https://one.example/feed", 1)
        runBlocking { m.sync() }
        later(); m.share(); p.share()
        assertNotNull(m.followedFeed("https://one.example/feed"))
        assertNotNull(p.followedFeed("https://one.example/feed"))
    }

    @Test
    fun anotherServersBlogStaysWhenThisOnesIsUnsubscribed() {
        val (m, _) = miniflux("one", "two")
        val (other, otherServer) = miniflux("one", "two", from = 500)
        m.join(); later(); other.join()
        val one = m.id("one")
        m.startUnsubscribing(one)
        assertNull(runBlocking { m.finishUnsubscribing(one) })
        repeat(3) { later(); m.share(); other.share() }
        assertNull(m.followedFeed("https://one.example/feed"))
        assertNotNull(other.followedFeed("https://one.example/feed"), "each server keeps its own subscriptions")
        assertEquals(emptyList(), otherServer.deletions)
    }

    @Test
    fun aStartingLevelNobodyChoseNeverStandsAgainstAChoice() {
        val a = phone("one", "two")
        a.repo.setLevel(a.id("one"), Level.Quiet)
        a.join(); later(30 * day)
        val (m, server) = miniflux()
        m.repo.newBlogLevel = Level.Front
        server.feeds += listOf("one", "two").mapIndexed { i, b -> RemoteFeed(1L + i, b, "", "https://$b.example/feed", 1) }
        runBlocking { m.sync() }
        assertEquals(Level.Front, m.level("one"))
        m.join(); a.share()
        assertEquals(Level.Quiet, m.level("one"))
        assertEquals(Level.Quiet, a.level("one"))
    }

    @Test
    fun aDeclinedSuggestionIsntOfferedOnTheOtherDevice() {
        val (a, server) = miniflux("one"); val (b, _) = miniflux("one", from = 900)
        assertEquals(1, server.feeds.size)
        val old = now - 500 * day
        for (rex in listOf(a, b)) {
            val id = rex.id("one")
            rex.db.rexQueries.upsertEntry(id * 10, id, "Old", "https://one.example/old", "", old, old, 100, 0, 0)
            rex.db.rexQueries.refreshLastPublished()
        }
        a.join(); later(); b.join()
        val offered = a.repo.refreshSuggestions().single()
        later()
        assertEquals(1, b.repo.refreshSuggestions().size, "both were about to ask")
        a.repo.dismissSuggestion(offered.id)
        a.db.rexQueries.addRuleSuggestion(a.id("one"), RuleKind.TitleContains.code, "Links", now)
        a.repo.answerSuggestion(a.repo.waitingSuggestion(a.id("one"))!!.id, hide = false)
        later(); a.share(); b.share()
        assertTrue(b.repo.waitingSuggestions().isEmpty())
        assertTrue(b.repo.refreshSuggestions().isEmpty())
        assertEquals(1L, b.db.rexQueries.ruleSuggestionExists(b.id("one"), RuleKind.TitleContains.code, "links").executeAsOne())
    }

    @Test
    fun aDeviceThatOnlyBacksUpKeepsTheOthersChangeInTheFileAndItsOwnLevelsHere() {
        val a = phone("one", "two"); val b = phone("one", "two")
        a.join(); later()
        runBlocking { b.weeklyCopy.start("f", "Rex") }
        a.repo.setLevel(a.id("one"), Level.Quiet)
        val (rule, _) = a.repo.addRule(null, RuleKind.Under, "50")
        later(); a.share(); later()
        b.repo.setLevel(b.id("two"), Level.Front)
        assertTrue(runBlocking { b.weeklyCopy.write() })
        assertEquals(Level.Shelf, b.level("one"), "nothing taken in")
        assertTrue(b.repo.rules().isEmpty())
        assertNull(b.sharing)
        val inFile = b.previewSettings(file()!!).file
        assertEquals(mapOf("https://one.example/feed" to "quiet", "https://two.example/feed" to "front"),
            inFile.blogs.associate { it.feedUrl to it.level })
        assertEquals(listOf(rule.value), inFile.rules.map { it.value })
        a.share()
        assertEquals(Level.Front, a.level("two"))
        assertEquals(Level.Quiet, a.level("one"))
    }

    @Test
    fun withNothingChangedOnEitherSideTheFilesArentRead() {
        val a = phone("one"); val b = phone("one")
        a.join(); later(); b.join(); later(); a.share()
        val reads = folders.reads
        later(); a.share(); b.share(); b.share()
        assertEquals(reads, folders.reads)
        assertEquals(now, a.sharing?.last)
        a.repo.setLevel(a.id("one"), Level.Quiet)
        a.share()
        assertTrue(folders.reads > reads)
        b.share()
        assertEquals(Level.Quiet, b.level("one"))
    }

    @Test
    fun aConflictedCopyIsMergedAndLeftWhereItIs() {
        val a = phone("one", "two"); val b = phone("one", "two")
        a.join(); later(); b.join(); later()
        // Both write at once: the sync tool keeps a's as the file and puts b's beside it
        b.repo.setLevel(b.id("two"), Level.Front)
        val before = file()!!
        b.share()
        val conflicted = file()!!
        folders.put("f", FILE_NAME, before)
        folders.put("f", "rex-settings-PC-NAME.json", conflicted)
        a.repo.setLevel(a.id("one"), Level.Quiet)
        a.share()
        assertEquals(Level.Front, a.level("two"))
        assertEquals(conflicted, file("rex-settings-PC-NAME.json"))
        val merged = a.previewSettings(file()!!).file.blogs.associate { it.feedUrl to it.level }
        assertEquals(mapOf("https://one.example/feed" to "quiet", "https://two.example/feed" to "front"), merged)
        b.share()
        assertEquals(Level.Quiet, b.level("one"))
    }

    @Test
    fun aDamagedFileIsSkippedSaidAndReadAgainNextTime() {
        val a = phone("one"); val b = phone("one")
        a.join(); later(); b.join()
        b.repo.setLevel(b.id("one"), Level.Quiet)
        b.share()
        val whole = file()!!
        val half = whole.take(whole.length / 2)
        folders.put("f", FILE_NAME, half)
        a.repo.addRule(null, RuleKind.Under, "50")
        later(); a.share()
        assertEquals(SharingTrouble.Damaged, a.sharing?.trouble)
        assertEquals(half, file(), "half-arrived, so left alone")
        assertEquals(Level.Shelf, a.level("one"))
        folders.put("f", FILE_NAME, whole)
        later(); a.share()
        assertNull(a.sharing?.trouble)
        assertEquals(Level.Quiet, a.level("one"))
        b.share()
        assertEquals(1, b.repo.rules().size)

        // One that stays damaged is written over in the end
        folders.put("f", FILE_NAME, "{ not Rex's }")
        a.share(); later(5 * minute); a.share()
        assertEquals("{ not Rex's }", file())
        later(6 * minute); a.share()
        assertNull(a.sharing?.trouble)
        assertTrue(SettingsTransfer.isSettingsFile(file()!!))
        // From a newer Rex: never written over by this one
        val newer = file()!!.replace("\"version\": 1", "\"version\": 2")
        folders.put("f", FILE_NAME, newer)
        repeat(2) { later(day); a.share() }
        assertEquals(SharingTrouble.Newer, a.sharing?.trouble)
        assertEquals(newer, file())
    }

    @Test
    fun aFolderThatCantBeReachedIsSaidAndTriedAgain() {
        val a = phone("one")
        a.join()
        val shared = now
        folders.gone += "f"
        later(); a.repo.setLevel(a.id("one"), Level.Quiet); a.share()
        assertEquals(SharingState(shared, null, SharingTrouble.Folder), a.sharing)
        folders.gone -= "f"
        a.share()
        assertEquals(SharingState(now, null, null), a.sharing)
        assertTrue("\"quiet\"" in file()!!)
    }

    @Test
    fun theWeekOldCopyStaysThroughTheWeeksChanges() {
        val a = phone("one")
        a.join()
        later(7 * day); runBlocking { a.weeklyCopy.writeIfDue() }
        val previous = file(PREVIOUS_NAME)
        a.repo.setLevel(a.id("one"), Level.Quiet); a.share(); later()
        a.repo.setLevel(a.id("one"), Level.Front); a.share()
        assertEquals(previous, file(PREVIOUS_NAME))
        assertFalse(runBlocking { a.weeklyCopy.writeIfDue() }, "the week runs on")
        val week = file()
        later(7 * day); assertTrue(runBlocking { a.weeklyCopy.writeIfDue() })
        assertEquals(week, file(PREVIOUS_NAME))
    }

    @Test
    fun noKeyTextOrReadingHistoryIsTakenAndNoKeyIsWritten() {
        val (a, _) = miniflux("one"); val (b, _) = miniflux("one", from = 300)
        a.repo.textOptions = TextOptions(size = 4, font = ReaderFont.entries.last(), spacing = 2)
        a.join(); later(); b.join(); later(); a.share()
        assertEquals(TextOptions.decode(null), b.repo.textOptions)
        assertFalse(GOOD_KEY in file()!!)
        for (here in listOf("weeklyCopy", "sharedSeen")) assertFalse(here in file()!!)
    }

    private fun RexApp.settings() = listOf(theme.value.key, repo.postsPerBlog, repo.newBlogLevel, repo.digestPeriod)
    private val started = listOf("system", 2, Level.Shelf, DigestPeriod.Weekly)

    @Test
    fun theFourSettingsTravelBothWaysAndTheLaterChoiceWins() {
        val a = phone("one"); val b = phone("one")
        a.join(); later(); b.join()
        a.setTheme(ThemeChoice.Sepia); a.repo.postsPerBlog = 3
        a.repo.newBlogLevel = Level.Quiet; a.repo.digestPeriod = DigestPeriod.Monthly
        a.share(); later()
        val before = b.settingsTaken.value
        b.share()
        assertEquals(listOf("sepia", 3, Level.Quiet, DigestPeriod.Monthly), b.settings())
        assertTrue(b.settingsTaken.value > before, "open screens hear of it")
        assertEquals(now, b.sharing?.taken)
        assertEquals(Level.Shelf, b.level("one"), "a blog followed already stays where it is")
        // Both choose before they meet again; b, whose clock is behind, had seen a's first choice
        now -= 10 * minute
        b.setTheme(ThemeChoice.Dark)
        b.share(); a.share()
        assertEquals(ThemeChoice.Dark, a.theme.value)
        later(day); a.repo.postsPerBlog = 2; later(); b.repo.postsPerBlog = 3; later(); a.share(); b.share(); a.share()
        assertEquals(listOf(3, 3), listOf(a, b).map { it.repo.postsPerBlog })
        // Settled
        val writes = folders.writes
        repeat(3) { later(); a.share(); b.share() }
        assertEquals(writes, folders.writes)
    }

    @Test
    fun aDeviceWhereNobodyChoseTakesTheOthersChoicesAndOverrulesNone() {
        val a = phone("one")
        a.setTheme(ThemeChoice.GruvboxDark); a.repo.postsPerBlog = 3; a.repo.newBlogLevel = Level.Digest
        a.join(); later(day)
        // A new phone, whose first screen asked where blogs start, with Shelf ready to be accepted
        val b = testApp(now = { now }, folders = folders, feeds = fetcher).also { it.startOnThisPhone(Level.Shelf) }
        assertEquals(started, b.settings())
        b.join(); later(); a.share()
        for (rex in listOf(a, b)) assertEquals(listOf(ThemeChoice.GruvboxDark.key, 3, Level.Digest, DigestPeriod.Weekly), rex.settings())
        // Another answer on the first screen has no time, so the choice made in Settings stands
        val c = testApp(now = { now }, folders = folders, feeds = fetcher).also { it.startOnThisPhone(Level.Quiet) }
        c.join(); later(); a.share()
        assertEquals(Level.Digest, a.repo.newBlogLevel)
        assertEquals(Level.Digest, c.repo.newBlogLevel)
    }

    @Test
    fun choicesFromBeforeTheirTimesWereKeptGiveWayToAnyMadeSince() {
        val a = phone("one"); val b = phone("one")
        // As the Rex before this one left them: a value and no time
        a.repo.putValue(RexRepository.KEY_THEME, "sepia"); b.repo.putValue(RexRepository.KEY_THEME, "dark")
        a.join(); later(); b.join(); later(); a.share()
        assertEquals(a.repo.theme, b.repo.theme, "one of the two, the same on both")
        // Chosen again, even the one already there, it counts from now
        b.repo.putValue(RexRepository.KEY_POSTS_PER_BLOG, "3")
        a.repo.postsPerBlog = 2
        a.share(); b.share(); a.share()
        assertEquals(listOf(2, 2), listOf(a, b).map { it.repo.postsPerBlog })
    }

    @Test
    fun aFileReadByTheRexBeforeThisOneIsReadAgainForWhatThatOneLeft() {
        val a = phone("one"); val b = phone("one")
        a.setTheme(ThemeChoice.Sepia)
        a.join(); later(); b.join()
        // What the earlier Rex would leave on b: the file seen, and no theme taken
        b.db.rexQueries.deleteValue(RexRepository.KEY_THEME); b.db.rexQueries.deleteValue(RexRepository.KEY_THEME + ".at")
        b.repo.putValue(WeeklyCopy.KEY_PRINT, "from the earlier one")
        b.share()
        assertEquals(ThemeChoice.Sepia, b.theme.value)
    }

    @Test
    fun aSettingOnlyANewerRexKnowsStaysInTheFileAndChangesNothingHere() {
        val a = phone("one"); val b = phone("one")
        a.setTheme(ThemeChoice.Sepia)
        a.join()
        folders.files.getValue("f")[FILE_NAME] = file()!!.replace("\"sepia\"", "\"from-a-newer-rex\"")
        later(); b.join()
        assertEquals(ThemeChoice.System, b.theme.value)
        b.repo.setLevel(b.id("one"), Level.Quiet); later(); b.share()
        assertTrue("\"from-a-newer-rex\"" in file()!!)
    }

    @Test
    fun aDeviceThatOnlyBacksUpKeepsItsSettingsAndTheOthersInTheFile() {
        val a = phone("one"); val b = phone("one")
        a.setTheme(ThemeChoice.Sepia); a.join(); later()
        runBlocking { b.weeklyCopy.start("f", "Rex") }
        assertEquals(started, b.settings())
        assertEquals("sepia", a.previewSettings(file()!!).file.display.theme)
    }

    @Test
    fun aRestoredCopyBringsTheTimesOfItsSettings() {
        val a = phone("one"); val b = phone("one")
        a.setTheme(ThemeChoice.Sepia); a.join(); val old = file()!!
        later(day); a.setTheme(ThemeChoice.Dark); a.share(); later(day)
        // A new phone set up from the older copy doesn't undo what was chosen since
        b.importSettings(b.previewSettings(old))
        assertEquals(ThemeChoice.Sepia, b.theme.value)
        b.join(); a.share()
        assertEquals(listOf(ThemeChoice.Dark, ThemeChoice.Dark), listOf(a, b).map { it.theme.value })
        // Imported over a choice made here, it is a change made now
        later(); a.importSettings(a.previewSettings(old)); a.share(); b.share()
        assertEquals(listOf(ThemeChoice.Sepia, ThemeChoice.Sepia), listOf(a, b).map { it.theme.value })
    }

    @Test
    fun aChoiceIsSharedSoonAndSharingsOwnNotesArent() = runBlocking {
        val a = phone("one"); a.join()
        var heard = 0
        val job = launch(kotlinx.coroutines.Dispatchers.Unconfined) { a.weeklyCopy.changes().collect { heard++ } }
        val first = heard
        repeat(3) { a.repo.putValue(WeeklyCopy.KEY_SHARED_LAST, "$it"); yield() }
        assertEquals(first, heard)
        a.repo.postsPerBlog = 3; yield()
        assertEquals(first + 1, heard)
        job.cancel()
    }

    @Test
    fun switchedOffThisDeviceKeepsItsLevelsAndMovesNoMore() {
        val a = phone("one"); val b = phone("one")
        a.join(); later(); b.join()
        b.weeklyCopy.stopSharing()
        assertNull(b.sharing)
        a.repo.setLevel(a.id("one"), Level.Quiet); a.share(); b.share()
        assertEquals(Level.Shelf, b.level("one"))
        runBlocking { b.weeklyCopy.startSharing() }
        assertEquals(Level.Quiet, b.level("one"))
        // Off with the copy, too
        b.weeklyCopy.stop()
        assertNull(b.weeklyCopy.state.value)
        runBlocking { b.weeklyCopy.start("f", "Rex") }
        assertNull(b.sharing)
    }

    @Test
    fun aBlogWhoseFeedMovesKeepsItsPostsOnTheOtherDevice() {
        val a = phone("old", "two"); val b = phone("old", "two")
        a.repo.setLevel(a.id("old"), Level.Quiet)
        a.join(); later(); b.join()
        val id = b.id("old")
        val moving = testAppMoving(a)
        runBlocking { moving.fetch() }
        assertNull(a.followedFeed("https://old.example/feed"))
        a.share(); b.share()
        assertEquals(id, b.id("new"), "the same blog, with its posts")
        assertNull(b.followedFeed("https://old.example/feed"))
        assertEquals(Level.Quiet, b.level("new"))
        later(); b.share(); a.share()
        assertEquals(2, a.db.rexQueries.localFeeds().executeAsList().size)
        assertEquals(2, b.db.rexQueries.localFeeds().executeAsList().size)
    }

    /** [rex]'s fetching, where old.example answers with a permanent redirect to new.example. */
    private fun testAppMoving(rex: RexApp) = io.github.reosam.rex.local.LocalFetch(rex.db, { url, _, _ ->
        FeedResponse.Fetched(url, if ("old" in url) "https://new.example/feed" else null, null, null, feed.encodeToByteArray())
    }, { now })

    @Test
    fun aFileFromARexWithoutTimesIsLeftOutOfTheMerge() {
        val a = phone("one")
        a.repo.addRule(null, RuleKind.Under, "50")
        val untimed = a.exportSettings().replace(Regex("\"device\": \"[^\"]*\""), "\"device\": \"\"")
        folders.put("f", FILE_NAME, untimed)
        val b = phone("two")
        b.join()
        assertTrue(b.repo.rules().isEmpty())
        assertEquals(untimed, file(PREVIOUS_NAME), "kept, as any copy before it is")
        assertNull(b.sharing?.trouble)
    }

    @Test
    fun settingUpANewDeviceFromAnOlderCopyUndoesNothingElsewhere() {
        val a = phone("one", "two")
        a.repo.setLevel(a.id("one"), Level.Front)
        a.join()
        val old = file()!!
        later(day)
        a.repo.setLevel(a.id("one"), Level.Quiet); a.share(); later(day)
        val b = testApp(now = { now }, folders = folders, feeds = fetcher)
        b.startOnThisPhone()
        b.importSettings(b.previewSettings(old))
        assertEquals(Level.Front, b.level("one"))
        b.join(); a.share()
        assertEquals(Level.Quiet, a.level("one"))
        assertEquals(Level.Quiet, b.level("one"))
        // An import over what is here is a change made now, and spreads
        later()
        a.importSettings(a.previewSettings(old)); a.share(); b.share()
        assertEquals(Level.Front, b.level("one"))
    }
}
