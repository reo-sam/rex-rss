package io.github.reosam.rex.data

import io.github.reosam.rex.ui.ReaderFont
import io.github.reosam.rex.ui.TextOptions
import io.github.reosam.rex.ui.ThemeChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsFileTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    /** The phone: three blogs with levels, a per-blog choice, text settings, opens and a dismissed suggestion. */
    private fun phone(): LevelTestData {
        val t = LevelTestData(now - 60 * day)
        t.repo.inUseSince()
        t.now = now
        t.blog(1, "Alpha"); t.blog(2, "Beta"); t.blog(3, "Gamma"); t.blog(4, "Delta")
        val a = t.post(1, 2 * day)
        t.post(2, 3 * day)
        t.post(4, 400 * day)
        t.repo.setLevel(1, Level.Front)
        t.repo.setLevel(2, Level.Digest)
        t.repo.setLevel(3, Level.Quiet)
        t.repo.setAlwaysFull(2, true)
        t.open(a)
        val s = t.repo.refreshSuggestions().single { it.feedId == 4L }
        t.repo.dismissSuggestion(s.id)
        t.repo.textOptions = TextOptions(size = 4, font = ReaderFont.Atkinson, spacing = 2)
        t.repo.theme = ThemeChoice.Sepia
        t.repo.postsPerBlog = 3
        t.repo.newBlogLevel = Level.Quiet
        t.repo.digestPeriod = DigestPeriod.Monthly
        t.repo.listenSettings = io.github.reosam.rex.listen.ListenSettings("en-gb-x-gba-local", 1.5f, readFootnotes = true)
        return t
    }

    /** The PC, on a rebuilt server: the same blogs and posts under other numbers, one blog missing. */
    private fun pc(): LevelTestData {
        val t = LevelTestData(now - 2 * day)
        t.repo.inUseSince()
        t.now = now
        val q = t.db.rexQueries
        q.upsertFeed(101, "Alpha", "https://blog1.example", "http://blog1.example/feed/", 1, 101)
        q.upsertFeed(102, "Beta", "https://blog2.example", "https://blog2.example/feed", 1, 102)
        q.upsertFeed(104, "Delta", "https://blog4.example", "https://blog4.example/feed", 1, 104)
        q.upsertEntry(501, 101, "Post", "https://blog1.example/1", "", now - 2 * day, now, 100, 0, 0)
        q.upsertEntry(502, 104, "Old post", "https://blog4.example/3", "", now - 400 * day, now, 100, 0, 0)
        q.refreshLastPublished()
        return t
    }

    private fun transfer(t: LevelTestData) = SettingsTransfer(t.db, t.repo) { t.now }

    @Test
    fun aFileFromThePhoneSetsUpThePcMatchingBlogsByAddress() {
        val json = transfer(phone()).export("https://rss.example.org")
        assertTrue("\"server\": \"https://rss.example.org\"" in json)
        // A Miniflux-mode file lists the subscriptions too, so it can set up a phone-only Rex
        val listed = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString(SettingsFile.serializer(), json).subscriptions.map { it.feedUrl }.toSet()
        assertEquals((1..4).map { "https://blog$it.example/feed" }.toSet(), listed)

        val pc = pc()
        val preview = transfer(pc).preview(json)
        assertEquals(2, preview.blogsFound)   // Alpha and Beta
        assertEquals(1, preview.blogsMissing) // Gamma isn't subscribed on the PC
        val result = transfer(pc).apply(preview)

        assertEquals(Level.Front, pc.repo.level(101))
        assertEquals(Level.Digest, pc.repo.level(102))
        assertTrue(pc.repo.alwaysFull(102))
        assertEquals(TextOptions(size = 4, font = ReaderFont.Atkinson, spacing = 2), pc.repo.textOptions)
        assertEquals(ThemeChoice.Sepia, pc.repo.theme)
        assertEquals(3, pc.repo.postsPerBlog)
        assertEquals(Level.Quiet, pc.repo.newBlogLevel)
        assertEquals(DigestPeriod.Monthly, pc.repo.digestPeriod)
        assertEquals(io.github.reosam.rex.listen.ListenSettings("en-gb-x-gba-local", 1.5f, readFootnotes = true), pc.repo.listenSettings)
        assertEquals(1, result.opensAdded)
        assertEquals(1, pc.repo.readEvents(501).size)
        // The phone started recording earlier, and that date is kept so suggestions needn't wait again
        assertEquals(now - 60 * day, pc.repo.inUseSince())
        assertEquals(1, result.blogsMissing)
        // The dismissed Quiet suggestion stays silenced on the PC, though Delta is a year silent there too
        assertTrue(pc.repo.refreshSuggestions().none { it.feedId == 104L })
    }

    @Test
    fun theFileHoldsNoKeyAndImportingTwiceAddsNothingTwice() {
        val phone = phone()
        phone.repo.putValue("apiKey", "secret-key-123")
        val json = transfer(phone).export("https://rss.example.org")
        assertFalse("secret-key-123" in json)
        val pc = pc()
        transfer(pc).apply(transfer(pc).preview(json))
        val again = transfer(pc).apply(transfer(pc).preview(json))
        assertEquals(0, again.opensAdded)
        assertEquals(1, pc.repo.readEvents(501).size)
    }

    @Test
    fun rulesDislikesAndAnsweredSuggestionsTravelAndImportOnlyAdds() {
        val phone = phone()
        phone.repo.addRule(null, RuleKind.TitleContains, "Open Thread")
        phone.repo.addRule(1, RuleKind.Over, "3000")
        phone.repo.addRule(3, RuleKind.Tagged, "podcast") // Gamma isn't on the PC
        val disliked = phone.q.entryIdByUrl(1, "https://blog1.example/1").executeAsOne()
        phone.repo.toggleDislike(disliked)
        phone.q.addRuleSuggestion(1, RuleKind.TitleContains.code, "Links for", now - day)
        val suggestion = phone.q.allRuleSuggestions().executeAsList().last()
        phone.q.decideRuleSuggestion(2, now, suggestion.id)
        val json = transfer(phone).export("")
        val file = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(SettingsFile.serializer(), json)
        assertEquals(listOf(null, "https://blog1.example/feed", "https://blog3.example/feed"), file.rules.map { it.feedUrl })
        assertEquals(listOf("title", "over", "tag"), file.rules.map { it.kind })
        assertEquals(1, file.dislikes.size)
        assertEquals("declined", file.ruleSuggestions.single().state)

        val pc = pc()
        pc.q.upsertEntry(503, 101, "A long one", "https://blog1.example/9", "", now - day, now, 5000, 0, 0)
        // The PC has rules of its own: one the same as the phone's, whatever the case, and one more
        pc.repo.addRule(null, RuleKind.TitleContains, "open thread")
        val (own, _) = pc.repo.addRule(102, RuleKind.Under, "100")
        val preview = transfer(pc).preview(json)
        assertEquals(1, preview.rulesToAdd, "only Alpha's length rule is new and has its blog here")
        val result = transfer(pc).apply(preview)
        assertEquals(1, result.rulesAdded)
        assertEquals(1, result.dislikesAdded)
        val rules = pc.repo.rules()
        assertEquals(3, rules.size, "nothing deleted, nothing twice")
        assertTrue(rules.any { it.id == own.id })
        val added = rules.single { it.kind == RuleKind.Over }
        assertEquals(101L, added.feedId)
        assertEquals(added.id, pc.q.hidingRule(503).executeAsOne().ruleId, "the rule applies on arrival")
        assertTrue(pc.repo.isDisliked(501), "the thumbs-down found its post by link")
        assertEquals(1L, pc.q.ruleSuggestionExists(101, RuleKind.TitleContains.code, "links for").executeAsOne(),
            "the declined suggestion stays declined")

        val again = transfer(pc).apply(transfer(pc).preview(json))
        assertEquals(0, again.rulesAdded)
        assertEquals(0, again.dislikesAdded)
        assertEquals(3, pc.repo.rules().size)
    }

    @Test
    fun aFileFromVersionZeroPointThreeStillImports() {
        val old = """{"format": "rex-settings", "version": 1, "exportedAt": $now,
            "blogs": [{"feedUrl": "https://blog1.example/feed", "level": "front"}]}"""
        val pc = pc()
        val preview = transfer(pc).preview(old)
        assertEquals(0, preview.rulesToAdd)
        val result = transfer(pc).apply(preview)
        assertEquals(1, result.blogsApplied)
        assertEquals(0, result.rulesAdded)
        assertEquals(Level.Front, pc.repo.level(101))
    }

    @Test
    fun otherFilesAreRefusedWithAPlainReason() {
        val t = pc()
        assertEquals("This isn't a Rex settings file.",
            assertFailsWith<SettingsFileException> { transfer(t).preview("{\"name\": \"something else\"}") }.message)
        assertEquals("This isn't a Rex settings file.",
            assertFailsWith<SettingsFileException> { transfer(t).preview("not json at all") }.message)
        assertEquals("This file is from a newer Rex. Update Rex, then import it.",
            assertFailsWith<SettingsFileException> {
                transfer(t).preview("{\"format\": \"rex-settings\", \"version\": 99, \"exportedAt\": 0}")
            }.message)
    }

    @Test
    fun feedAddressesMatchAcrossSchemeCaseAndTrailingSlash() {
        assertEquals(feedKey("https://Blog.example/feed/"), feedKey("http://blog.example/feed"))
        assertEquals(feedKey("https://www.blog.example/feed"), feedKey("https://blog.example/feed"))
    }

    @Test
    fun homeSaysWhyItIsEmpty() {
        val t = LevelTestData(now - 2 * day)
        assertEquals(EmptyHome.NoBlogs, t.repo.emptyHomeReason())
        t.blog(1, "Alpha"); t.blog(2, "Beta")
        assertEquals(EmptyHome.NoPostsYet, t.repo.emptyHomeReason())
        t.repo.setLevel(1, Level.Quiet); t.repo.setLevel(2, Level.Digest)
        assertEquals(EmptyHome.AllAway, t.repo.emptyHomeReason())
    }

    @Test
    fun aFileWithoutListeningLeavesThisDevicesListeningAlone() {
        val old = transfer(phone()).export("").replace(Regex("\"listening\": \\{[^}]*\\},?"), "")
        assertFalse("listening" in old)
        val pc = pc()
        pc.repo.listenSettings = io.github.reosam.rex.listen.ListenSettings(null, 1.25f, readFootnotes = false)
        transfer(pc).apply(transfer(pc).preview(old))
        assertEquals(io.github.reosam.rex.listen.ListenSettings(null, 1.25f, readFootnotes = false), pc.repo.listenSettings)
    }

    @Test
    fun theListenButtonSwitchTravelsInTheFile() {
        val phone = phone()
        phone.repo.listenButton = true
        val text = transfer(phone).export("")
        assertTrue("\"listenButton\": true" in text)
        val pc = pc()
        assertFalse(pc.repo.listenButton)
        transfer(pc).apply(transfer(pc).preview(text))
        assertTrue(pc.repo.listenButton)
        // A file from before the switch turns it off, as it is off unless turned on
        transfer(pc).apply(transfer(pc).preview(text.replace(Regex(",\\s*\"listenButton\": true"), "")))
        assertFalse(pc.repo.listenButton)
    }
}
