package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase
import io.github.reosam.rex.ui.ReaderFont
import io.github.reosam.rex.ui.TextOptions
import io.github.reosam.rex.ui.ThemeChoice
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Rex's settings as a JSON file, to move them to another device or keep a backup. The file holds what
 * Miniflux doesn't: levels, per-blog choices, text and theme, suggestion history, the record of posts
 * opened in Rex, and (from 0.4) rules, thumbs-downs and answered rule suggestions. It never holds the API
 * key, and nothing in it is sent to Miniflux. Version 1 throughout: the newer fields are optional, so
 * files from 0.3 still import.
 */
@Serializable
data class SettingsFile(
    val format: String = FORMAT,
    val version: Int = VERSION,
    /** When the file was written, in milliseconds since 1970 (UTC). */
    val exportedAt: Long,
    /** The Miniflux address the settings were made with; for the reader of the file, not used on import. */
    val server: String = "",
    /** "miniflux" or "phone": the mode the file was made in. Files from both list [subscriptions]. */
    val mode: String = MODE_MINIFLUX,
    /** Phone-only mode: every blog subscribed to, so another phone-only Rex can subscribe to them. */
    val subscriptions: List<Subscription> = emptyList(),
    val display: Display = Display(),
    /** Settings → Listening (from 0.6). Absent in older files, which leave this device's choices alone. */
    val listening: Listening? = null,
    /** Since when Rex has recorded opened posts; suggestions wait 30 days from this. */
    val recordingSince: Long? = null,
    val blogs: List<Blog> = emptyList(),
    val suggestions: List<Suggestion> = emptyList(),
    val opens: List<Open> = emptyList(),
    val rules: List<FileRule> = emptyList(),
    val dislikes: List<FileDislike> = emptyList(),
    val ruleSuggestions: List<FileRuleSuggestion> = emptyList(),
) {
    @Serializable
    data class Display(
        val theme: String = ThemeChoice.System.key,
        val font: String = ReaderFont.Literata.key,
        /** 0 (smallest) to 4. */
        val textSize: Int = TextOptions.DEFAULT_SIZE,
        /** "tight", "normal" or "loose". */
        val lineSpacing: String = "normal",
        val postsPerBlog: Int = 2,
        /** The level newly subscribed blogs start on: "front", "shelf", "digest" or "quiet". */
        val newBlogLevel: String = "shelf",
        /** How often a Digest issue comes out: "weekly", "fortnightly" or "monthly". */
        val digestPeriod: String = "weekly",
    )

    /**
     * Listening: [voice] is the installed voice's name, null for the system's default; a phone without
     * that voice uses its default. [speed] is 0.75 to 2.
     */
    @Serializable
    data class Listening(
        val voice: String? = null,
        val speed: Double = 1.0,
        val readFootnotes: Boolean = false,
        /** The reader's Listen button and the post menu's Listen next (from Rex 0.6's third listening part). */
        val listenButton: Boolean = false,
        /** The silence between sentences: short, medium or long. */
        val pause: String = "medium",
    )

    /** A blog subscribed to in phone-only mode. */
    @Serializable
    data class Subscription(val feedUrl: String, val title: String = "")

    /** A blog's choices, found again on import by its feed address. */
    @Serializable
    data class Blog(
        val feedUrl: String,
        /** For the reader of the file only. */
        val title: String = "",
        /** "front", "shelf", "digest" or "quiet". */
        val level: String = "shelf",
        val setByHand: Boolean = false,
        val frontOrder: Long = 0,
        val alwaysFullArticle: Boolean = false,
    )

    /** A suggestion already decided: accepted, dismissed or undone. Waiting ones are worked out afresh. */
    @Serializable
    data class Suggestion(
        val feedUrl: String,
        val from: String,
        val to: String,
        val createdAt: Long,
        /** "accepted", "dismissed" or "undone". */
        val state: String,
        val decidedAt: Long? = null,
    )

    /** A post opened in Rex, found again by its link within its blog. */
    @Serializable
    data class Open(
        val feedUrl: String,
        @SerialName("postUrl") val postUrl: String,
        val opened: Long,
        val furthest: Double = 0.0,
        val timeSpent: Long = 0,
    )

    /** A rule. [feedUrl] null: a rule for every blog. */
    @Serializable
    data class FileRule(
        val feedUrl: String? = null,
        /** For the reader of the file only. */
        val blog: String = "",
        /** "title" (the title contains [value]), "under" or "over" (word counts), or "tag". */
        val kind: String,
        val value: String,
        val createdAt: Long = 0,
        val fromSuggestion: Boolean = false,
    )

    /** A post given a thumbs-down, found again by its link within its blog. */
    @Serializable
    data class FileDislike(val feedUrl: String, val postUrl: String, val at: Long)

    /** A rule suggestion already answered, so it isn't offered again. */
    @Serializable
    data class FileRuleSuggestion(
        val feedUrl: String,
        val kind: String,
        val value: String,
        val createdAt: Long,
        /** "accepted" or "declined". */
        val state: String,
        val decidedAt: Long? = null,
    )

    companion object {
        const val FORMAT = "rex-settings"
        const val VERSION = 1
        const val MODE_MINIFLUX = "miniflux"
        const val MODE_PHONE = "phone"
    }
}

/** What a settings file would change here, shown before it is applied. */
data class ImportPreview(
    val file: SettingsFile,
    /** Blogs in the file that are subscribed here. */
    val blogsFound: Int,
    /** Blogs in the file that aren't subscribed here; their settings are skipped. */
    val blogsMissing: Int,
    /**
     * Phone-only mode, from a phone-only file: the blogs in its subscription list that aren't subscribed
     * here, which the import can subscribe to. Always empty with Miniflux, where levels alone apply.
     */
    val toSubscribe: List<SettingsFile.Subscription> = emptyList(),
    /** Rules in the file that aren't here yet and have their blog here (or are for every blog). */
    val rulesToAdd: Int = 0,
)

/** What an import did. */
data class ImportResult(
    val blogsApplied: Int,
    val blogsMissing: Int,
    val opensAdded: Int,
    val subscribed: Int = 0,
    val rulesAdded: Int = 0,
    val dislikesAdded: Int = 0,
)

/** A file that isn't a Rex settings file, or is from a newer Rex. */
class SettingsFileException(message: String) : Exception(message)

private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

private val LEVEL_NAMES = mapOf(Level.Front to "front", Level.Shelf to "shelf", Level.Digest to "digest", Level.Quiet to "quiet")
private val STATE_NAMES = mapOf(1L to "accepted", 2L to "dismissed", 3L to "undone")
private val SPACING = listOf("tight", "normal", "loose")

private val RULE_KINDS = mapOf(RuleKind.TitleContains to "title", RuleKind.Under to "under", RuleKind.Over to "over", RuleKind.Tagged to "tag")
private val RULE_SUGGESTION_STATES = mapOf(1L to "accepted", 2L to "declined")

private fun ruleKindFrom(name: String): RuleKind? = RULE_KINDS.entries.firstOrNull { it.value == name }?.key

private fun levelName(code: Long) = LEVEL_NAMES.getValue(Level.fromCode(code))
private fun levelFrom(name: String): Level? = LEVEL_NAMES.entries.firstOrNull { it.value == name }?.key

/** Feed addresses compared without scheme, case or trailing slash: http/https and "/feed" vs "/feed/" match. */
internal fun feedKey(url: String): String =
    url.trim().lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

class SettingsTransfer(private val db: RexDatabase, private val repo: RexRepository, private val now: () -> Long) {
    private val q get() = db.rexQueries
    private val phoneOnly get() = repo.value(RexRepository.KEY_MODE) == RexRepository.MODE_LOCAL

    /** The settings file for this device, as pretty-printed JSON. */
    fun export(server: String): String {
        val full = q.exportAlwaysFull().executeAsList().toSet()
        val levels = q.exportLevels().executeAsList()
        val withLevel = levels.map { it.feedUrl }.toSet()
        val blogs = levels.map {
            SettingsFile.Blog(it.feedUrl, it.title, levelName(it.level), it.byHand != 0L, it.frontOrder, it.feedUrl in full)
        } + (full - withLevel).map { SettingsFile.Blog(it, alwaysFullArticle = true) }
        val text = repo.textOptions
        val file = SettingsFile(
            exportedAt = now(),
            server = server,
            mode = if (phoneOnly) SettingsFile.MODE_PHONE else SettingsFile.MODE_MINIFLUX,
            // Both modes list the subscriptions, so one file can set up Rex again with or without Miniflux
            subscriptions = if (phoneOnly) q.localFeeds().executeAsList().map { SettingsFile.Subscription(it.feedUrl, it.title) }
                else q.allFeeds().executeAsList().filter { it.removed == 0L }.map { SettingsFile.Subscription(it.feedUrl, it.title) },
            display = SettingsFile.Display(repo.theme.key, text.font.key, text.size, SPACING[text.spacing.coerceIn(SPACING.indices)],
                repo.postsPerBlog, LEVEL_NAMES.getValue(repo.newBlogLevel), repo.digestPeriod.key),
            listening = repo.listenSettings.let { SettingsFile.Listening(it.voice, it.speed.toDouble(), it.readFootnotes, repo.listenButton, it.pause.key) },
            recordingSince = repo.value(RexRepository.KEY_IN_USE_SINCE)?.toLongOrNull(),
            blogs = blogs,
            suggestions = q.exportDecidedSuggestions().executeAsList().mapNotNull { s ->
                STATE_NAMES[s.state]?.let { SettingsFile.Suggestion(s.feedUrl, levelName(s.fromLevel), levelName(s.toLevel), s.createdAt, it, s.decidedAt) }
            },
            opens = q.exportOpens().executeAsList().map { SettingsFile.Open(it.feedUrl, it.url, it.opened, it.furthest, it.timeSpent) },
            rules = q.exportRules().executeAsList().mapNotNull { r ->
                // A blog rule whose blog is gone has nowhere to go
                if (r.feedId != null && r.feedUrl == null) return@mapNotNull null
                SettingsFile.FileRule(r.feedUrl, r.title.orEmpty(), RULE_KINDS.getValue(RuleKind.fromCode(r.kind)), r.value_,
                    r.createdAt, r.fromSuggestion != 0L)
            },
            dislikes = q.exportDislikes().executeAsList().map { SettingsFile.FileDislike(it.feedUrl, it.url, it.at) },
            ruleSuggestions = q.exportRuleSuggestions().executeAsList().mapNotNull { s ->
                RULE_SUGGESTION_STATES[s.state]?.let {
                    SettingsFile.FileRuleSuggestion(s.feedUrl, RULE_KINDS.getValue(RuleKind.fromCode(s.kind)), s.value_, s.createdAt, it, s.decidedAt)
                }
            },
        )
        return json.encodeToString(SettingsFile.serializer(), file)
    }

    /** Reads a settings file and counts what it would change, without changing anything. */
    fun preview(text: String): ImportPreview {
        val file = try {
            json.decodeFromString(SettingsFile.serializer(), text)
        } catch (e: Exception) {
            throw SettingsFileException("This isn't a Rex settings file.")
        }
        if (file.format != SettingsFile.FORMAT) throw SettingsFileException("This isn't a Rex settings file.")
        if (file.version > SettingsFile.VERSION) throw SettingsFileException("This file is from a newer Rex. Update Rex, then import it.")
        val here = subscribed()
        val toSubscribe = if (!phoneOnly) emptyList() else
            file.subscriptions.filter { it.feedUrl.startsWith("http", ignoreCase = true) && feedKey(it.feedUrl) !in here }
                .distinctBy { feedKey(it.feedUrl) }
        val missingKeys = toSubscribe.map { feedKey(it.feedUrl) }.toSet()
        val found = file.blogs.count { feedKey(it.feedUrl) in here }
        val canFind = file.blogs.count { feedKey(it.feedUrl) in missingKeys }
        val rules = newRules(file, here + missingKeys.associateWith { -1L }).size
        return ImportPreview(file, found, file.blogs.size - found - canFind, toSubscribe, rules)
    }

    /**
     * The file's rules that would be added: valid ones whose blog is subscribed here ([here], by feed key) or
     * that are for every blog, and that aren't here already (same blog, kind and value, whatever the case).
     */
    private fun newRules(file: SettingsFile, here: Map<String, Long>): List<Triple<Long?, RuleKind, SettingsFile.FileRule>> {
        val existing = RuleEngine.rules(q).map { Triple(it.feedId, it.kind, it.value.trim().lowercase()) }.toMutableSet()
        val out = mutableListOf<Triple<Long?, RuleKind, SettingsFile.FileRule>>()
        for (r in file.rules) {
            val kind = ruleKindFrom(r.kind) ?: continue
            if (r.value.isBlank()) continue
            if (kind == RuleKind.Under || kind == RuleKind.Over) { if (r.value.trim().toLongOrNull()?.takeIf { it > 0 } == null) continue }
            val feedId = if (r.feedUrl == null) null else (here[feedKey(r.feedUrl)] ?: continue)
            if (existing.add(Triple(feedId, kind, r.value.trim().lowercase()))) out += Triple(feedId, kind, r)
        }
        return out
    }

    /**
     * Applies a previewed file: text, theme and posts per blog are replaced; each blog in the file that is
     * subscribed here takes the file's level and choices, and any waiting suggestion for it goes; blogs not
     * in the file keep theirs. Suggestion history and opened posts are added to what is here, without
     * duplicates. The earlier of the two recording dates is kept.
     */
    fun apply(preview: ImportPreview, subscribeMissing: Boolean = true): ImportResult {
        val file = preview.file
        var subscribedCount = 0
        if (phoneOnly && subscribeMissing && preview.toSubscribe.isNotEmpty()) {
            val store = io.github.reosam.rex.local.LocalStore(db, now)
            val here = subscribed()
            db.transaction {
                for (s in preview.toSubscribe) {
                    if (feedKey(s.feedUrl) in here) continue
                    store.subscribe(s.feedUrl, s.title.ifBlank { s.feedUrl }, "")
                    subscribedCount++
                }
            }
        }
        val here = subscribed()
        var applied = 0
        var opensAdded = 0
        val d = file.display
        repo.textOptions = TextOptions(
            size = d.textSize.coerceIn(TextOptions.SIZES_PX.indices),
            font = ReaderFont.decode(d.font),
            spacing = SPACING.indexOf(d.lineSpacing).takeIf { it >= 0 } ?: TextOptions.DEFAULT_SPACING,
        )
        repo.theme = ThemeChoice.decode(d.theme)
        repo.postsPerBlog = d.postsPerBlog
        repo.newBlogLevel = levelFrom(d.newBlogLevel) ?: Level.Shelf
        repo.digestPeriod = DigestPeriod.decode(d.digestPeriod)
        file.listening?.let {
            repo.listenSettings = io.github.reosam.rex.listen.ListenSettings(
                voice = it.voice?.takeIf { v -> v.isNotBlank() },
                speed = io.github.reosam.rex.listen.ListenSettings.speedOf(it.speed.toFloat()),
                readFootnotes = it.readFootnotes,
                pause = io.github.reosam.rex.listen.SentencePause.decode(it.pause) ?: io.github.reosam.rex.listen.SentencePause.MEDIUM,
            )
            repo.listenButton = it.listenButton
        }
        db.transaction {
            for (b in file.blogs) {
                val id = here[feedKey(b.feedUrl)] ?: continue
                val level = levelFrom(b.level) ?: Level.Shelf
                q.setLevel(id, level.code, if (b.setByHand) 1L else 0L, b.frontOrder, now())
                q.dropWaitingSuggestionsFor(id)
                q.setAlwaysFull(id, if (b.alwaysFullArticle) 1L else 0L)
                applied++
            }
            for (s in file.suggestions) {
                val id = here[feedKey(s.feedUrl)] ?: continue
                val state = STATE_NAMES.entries.firstOrNull { it.value == s.state }?.key ?: continue
                val from = levelFrom(s.from) ?: continue
                val to = levelFrom(s.to) ?: continue
                if (q.suggestionExists(id, s.createdAt).executeAsOne() == 0L) {
                    q.importSuggestion(id, from.code, to.code, s.createdAt, state, s.decidedAt)
                }
            }
            for (o in file.opens) {
                val feedId = here[feedKey(o.feedUrl)] ?: continue
                val entryId = q.entryIdByUrl(feedId, o.postUrl).executeAsOneOrNull() ?: continue
                if (q.readEventExists(entryId, o.opened).executeAsOne() == 0L) {
                    q.importReadEvent(entryId, feedId, o.opened, o.furthest, o.timeSpent)
                    opensAdded++
                }
            }
            val mine = repo.value(RexRepository.KEY_IN_USE_SINCE)?.toLongOrNull()
            val theirs = file.recordingSince
            val earliest = listOfNotNull(mine, theirs).minOrNull()
            if (earliest != null) repo.putValue(RexRepository.KEY_IN_USE_SINCE, earliest.toString())
        }
        // Rules are added, never deleted or changed; each hides its posts as it arrives
        var rulesAdded = 0
        for ((feedId, kind, r) in newRules(file, here)) {
            RuleEngine.add(db, feedId, kind, r.value, r.createdAt.takeIf { it > 0 } ?: now(), r.fromSuggestion)
            rulesAdded++
        }
        var dislikesAdded = 0
        db.transaction {
            for (d in file.dislikes) {
                val feedId = here[feedKey(d.feedUrl)] ?: continue
                val entryId = q.entryIdByUrl(feedId, d.postUrl).executeAsOneOrNull() ?: continue
                if (q.isDisliked(entryId).executeAsOne() == 0L) {
                    q.addDislike(entryId, d.at)
                    dislikesAdded++
                }
            }
            for (s in file.ruleSuggestions) {
                val feedId = here[feedKey(s.feedUrl)] ?: continue
                val kind = ruleKindFrom(s.kind) ?: continue
                val state = RULE_SUGGESTION_STATES.entries.firstOrNull { it.value == s.state }?.key ?: continue
                if (q.ruleSuggestionExists(feedId, kind.code, s.value).executeAsOne() == 0L) {
                    q.importRuleSuggestion(feedId, kind.code, s.value, s.createdAt, state, s.decidedAt)
                }
            }
        }
        return ImportResult(applied, file.blogs.size - applied, opensAdded, subscribedCount, rulesAdded, dislikesAdded)
    }

    /** Blogs subscribed here by feed address: the synced ones, and in phone-only mode those not yet fetched. */
    private fun subscribed(): Map<String, Long> =
        q.subscribedFeedUrls().executeAsList().associate { feedKey(it.feedUrl) to it.id } +
            (if (phoneOnly) q.localFeeds().executeAsList().associate { feedKey(it.feedUrl) to it.id } else emptyMap())

    companion object {
        /** A file name such as rex-settings-2026-12-16.json. */
        fun fileName(dateIso: String) = "rex-settings-$dateIso.json"

        /** Whether [text] is a whole settings file, from this Rex or a newer one; false for one cut short. */
        fun isSettingsFile(text: String): Boolean = try {
            json.parseToJsonElement(text).jsonObject["format"]?.jsonPrimitive?.content == SettingsFile.FORMAT
        } catch (e: IllegalArgumentException) { // which kotlinx.serialization's own exception is too
            false
        }
    }
}
