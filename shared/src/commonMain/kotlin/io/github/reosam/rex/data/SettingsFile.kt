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
 *
 * What devices share through the weekly copy's folder (M8 Part 3; see SharedItems.kt) carries when it last
 * changed, in milliseconds since 1970, and the [device] that changed it, in fields named after `at` and `by`.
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
    /** The Rex that wrote the file: a random id made once on each device. Empty from a Rex that kept no times. */
    val device: String = "",
    /** What was removed, so it goes from the other devices and doesn't come back from them; kept 90 days. */
    val removed: List<FileRemoved> = emptyList(),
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
        /**
         * When "theme", "postsPerBlog", "newBlogLevel" and "digestPeriod" were chosen, for those that were: one
         * missing here is only the value Rex starts with. 0: chosen, but nobody knows when.
         */
        val changed: Map<String, Changed> = emptyMap(),
    )

    @Serializable
    data class Changed(val at: Long, val by: String = "")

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

    /** A blog subscribed to; [at] is when, 0 for those already there on Rex's first sync with Miniflux. */
    @Serializable
    data class Subscription(val feedUrl: String, val title: String = "", val at: Long? = null, val by: String = "")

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
        /** For [level] and [setByHand]; 0 for the level new blogs start on, null when the blog has none of its own. */
        val levelAt: Long? = null,
        val levelBy: String = "",
        /** For [frontOrder]; null for a blog that was never on Front. */
        val orderAt: Long? = null,
        val orderBy: String = "",
        /** For [alwaysFullArticle]; null when the switch was never used. */
        val fullAt: Long? = null,
        val fullBy: String = "",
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
        val by: String = "",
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
        /** When it was made or last edited. */
        val at: Long? = null,
        val by: String = "",
    )

    /** A post given a thumbs-down, found again by its link within its blog. */
    @Serializable
    data class FileDislike(val feedUrl: String, val postUrl: String, val at: Long, val by: String = "")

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
        val by: String = "",
    )

    /**
     * Something removed: a "blog" unsubscribed without Miniflux, a "rule" deleted or a "dislike" taken back.
     * [feed] is the blog's address without scheme, www. or closing slash, in lower case; empty for a rule for
     * every blog. [detail] is the rule (such as "title:open thread") or the post's link.
     */
    @Serializable
    data class FileRemoved(
        val kind: String,
        val feed: String = "",
        val detail: String = "",
        val at: Long,
        val by: String = "",
        /** For a blog whose feed only moved: its new address. */
        val movedTo: String? = null,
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

internal val LEVEL_NAMES = mapOf(Level.Front to "front", Level.Shelf to "shelf", Level.Digest to "digest", Level.Quiet to "quiet")
internal val STATE_NAMES = mapOf(1L to "accepted", 2L to "dismissed", 3L to "undone")
private val SPACING = listOf("tight", "normal", "loose")

internal val RULE_KINDS = mapOf(RuleKind.TitleContains to "title", RuleKind.Under to "under", RuleKind.Over to "over", RuleKind.Tagged to "tag")
internal val RULE_SUGGESTION_STATES = mapOf(1L to "accepted", 2L to "declined")

internal fun ruleKindFrom(name: String): RuleKind? = RULE_KINDS.entries.firstOrNull { it.value == name }?.key

internal fun levelName(level: Level) = LEVEL_NAMES.getValue(level)
internal fun levelFrom(name: String): Level? = LEVEL_NAMES.entries.firstOrNull { it.value == name }?.key

internal fun stateFrom(name: String): Long? = STATE_NAMES.entries.firstOrNull { it.value == name }?.key
internal fun ruleStateFrom(name: String): Long? = RULE_SUGGESTION_STATES.entries.firstOrNull { it.value == name }?.key

/** A rule with something to match on: words, a tag, or a number of words above 0. */
internal fun validRule(kind: RuleKind, value: String): Boolean = when (kind) {
    RuleKind.Under, RuleKind.Over -> (value.trim().toLongOrNull() ?: 0) > 0
    else -> value.isNotBlank()
}

/** Feed addresses compared without scheme, case or trailing slash: http/https and "/feed" vs "/feed/" match. */
internal fun feedKey(url: String): String =
    url.trim().lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

class SettingsTransfer(private val db: RexDatabase, private val repo: RexRepository, private val now: () -> Long) {
    private val q get() = db.rexQueries
    private val phoneOnly get() = repo.value(RexRepository.KEY_MODE) == RexRepository.MODE_LOCAL

    internal val shared = SharedStore(db, repo, now)

    /**
     * The settings file for this device, as pretty-printed JSON. [merged]: what the shared parts hold instead of
     * this device's own, when other devices' changes go into the file too.
     */
    fun export(server: String): String = export(server, null)

    internal fun export(server: String, merged: SharedSet?): String {
        val text = repo.textOptions
        val file = SettingsFile(
            exportedAt = now(),
            server = server,
            mode = if (phoneOnly) SettingsFile.MODE_PHONE else SettingsFile.MODE_MINIFLUX,
            display = repo.display().copy(font = text.font.key, textSize = text.size, lineSpacing = SPACING[text.spacing.coerceIn(SPACING.indices)]),
            listening = repo.listenSettings.let { SettingsFile.Listening(it.voice, it.speed.toDouble(), it.readFootnotes, repo.listenButton, it.pause.key) },
            recordingSince = repo.value(RexRepository.KEY_IN_USE_SINCE)?.toLongOrNull(),
            opens = q.exportOpens().executeAsList().map { SettingsFile.Open(it.feedUrl, it.url, it.opened, it.furthest, it.timeSpent) },
        ).withShared(merged ?: db.transactionWithResult { shared.own() })
        return json.encodeToString(SettingsFile.serializer(), file)
    }

    /** A file in the weekly copy's folder, as far as sharing goes. */
    internal sealed interface FolderFile {
        class Shared(val set: SharedSet) : FolderFile

        /** A settings file from a Rex that kept no times, so there's no telling what in it is newer. */
        data object WithoutTimes : FolderFile

        /** From a newer Rex: read and written again by this one it could lose what it can't hold. */
        data object Newer : FolderFile

        /** Not a whole settings file: cut short, or not Rex's. */
        data object Damaged : FolderFile
    }

    internal fun readFolderFile(text: String): FolderFile {
        val file = try {
            json.decodeFromString(SettingsFile.serializer(), text)
        } catch (e: Exception) {
            // A newer Rex's may not even read as this one's
            return if (isSettingsFile(text) && version(text) > SettingsFile.VERSION) FolderFile.Newer else FolderFile.Damaged
        }
        return when {
            file.format != SettingsFile.FORMAT || !isSettingsFile(text) -> FolderFile.Damaged
            file.version > SettingsFile.VERSION -> FolderFile.Newer
            else -> file.shared()?.let { FolderFile.Shared(it) } ?: FolderFile.WithoutTimes
        }
    }

    private fun version(text: String): Int =
        runCatching { json.parseToJsonElement(text).jsonObject["version"]?.jsonPrimitive?.content?.toInt() }.getOrNull() ?: 0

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
            if (!validRule(kind, r.value)) continue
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
     *
     * What is new here keeps the time it has in the file, so setting up a device from an older copy never undoes
     * what other devices changed since; what replaces something else here is a change made here, now.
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
                    val before = q.removedAt(SharedKind.Blog, feedKey(s.feedUrl))
                    val id = store.subscribe(s.feedUrl, s.title.ifBlank { s.feedUrl }, "")
                    if (before == null && s.at != null) q.setLocalFeedAdded(s.at, s.by, id)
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
        val shown = repo.display()
        for (s in SharedSetting.entries) {
            val written = d.of(s)
            val chosen = d.changed[s.key]
            val stampHere = repo.settingStamp(s)
            if (written == shown.of(s)) {
                if ((stampHere?.at ?: 0) == 0L && chosen != null) repo.putSetting(s, written, Stamp(chosen.at, chosen.by))
                continue
            }
            // A value this Rex doesn't know becomes the one it starts with, as it always has
            val known = written.takeIf { s.stored(it) != null } ?: SettingsFile.Display().of(s)
            repo.putSetting(s, known, importStamp(stampHere?.at, chosen?.at ?: file.exportedAt, chosen?.by.orEmpty()))
        }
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
                importLevel(file, id, b)
                q.dropWaitingSuggestionsFor(id)
                val full = q.feedSetting(id).executeAsOneOrNull()
                if ((full?.alwaysFull == 1L) != b.alwaysFullArticle) {
                    val at = importStamp(full?.changedAt, b.fullAt ?: file.exportedAt, b.fullBy)
                    q.setAlwaysFull(id, if (b.alwaysFullArticle) 1L else 0L, at.at, at.by)
                }
                applied++
            }
            for (s in file.suggestions) {
                val id = here[feedKey(s.feedUrl)] ?: continue
                val state = STATE_NAMES.entries.firstOrNull { it.value == s.state }?.key ?: continue
                val from = levelFrom(s.from) ?: continue
                val to = levelFrom(s.to) ?: continue
                if (q.suggestionExists(id, s.createdAt).executeAsOne() == 0L) {
                    q.importSuggestion(id, from.code, to.code, s.createdAt, state, s.decidedAt, s.by)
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
            val feed = q.feedKeyOf(feedId)
            val stamp = importStamp(feed?.let { q.removedAt(SharedKind.Rule, it, ruleDetail(kind, r.value)) }, r.at ?: r.createdAt.takeIf { it > 0 } ?: now(), r.by)
            RuleEngine.insert(db, feedId, kind, r.value, r.createdAt.takeIf { it > 0 } ?: now(), r.fromSuggestion, stamp)
            if (feed != null) q.forgetRemoved(SharedKind.Rule, feed, ruleDetail(kind, r.value))
            rulesAdded++
        }
        var dislikesAdded = 0
        db.transaction {
            for (d in file.dislikes) {
                val feedId = here[feedKey(d.feedUrl)] ?: continue
                val entryId = q.entryIdByUrl(feedId, d.postUrl).executeAsOneOrNull() ?: continue
                if (q.isDisliked(entryId).executeAsOne() == 0L) {
                    val feed = feedKey(d.feedUrl)
                    val stamp = importStamp(q.removedAt(SharedKind.Dislike, feed, d.postUrl), d.at, d.by)
                    q.addDislike(entryId, stamp.at, stamp.by)
                    q.forgetRemoved(SharedKind.Dislike, feed, d.postUrl)
                    dislikesAdded++
                }
            }
            for (s in file.ruleSuggestions) {
                val feedId = here[feedKey(s.feedUrl)] ?: continue
                val kind = ruleKindFrom(s.kind) ?: continue
                val state = RULE_SUGGESTION_STATES.entries.firstOrNull { it.value == s.state }?.key ?: continue
                if (q.ruleSuggestionExists(feedId, kind.code, s.value).executeAsOne() == 0L) {
                    q.importRuleSuggestion(feedId, kind.code, s.value, s.createdAt, state, s.decidedAt, s.by)
                }
            }
        }
        return ImportResult(applied, file.blogs.size - applied, opensAdded, subscribedCount, rulesAdded, dislikesAdded)
    }

    /** The stamp of something an import brings: as in the file ([at], [by]), or a change made now to what is [here] already (its time, null or 0 when there's nothing anyone chose). */
    private fun importStamp(here: Long?, at: Long, by: String): Stamp =
        if (here == null || here == 0L) Stamp(at, by) else Stamp(changeTime(now(), here), "")

    /** Gives blog [id] the level and place on Front that [b] has in [file]. */
    private fun importLevel(file: SettingsFile, id: Long, b: SettingsFile.Blog) {
        // Listed for another choice only, by a Rex that says so
        if (b.levelAt == null && file.device.isNotEmpty()) return
        val row = q.feedLevel(id).executeAsOneOrNull()
        val level = levelFrom(b.level) ?: Level.Shelf
        val byHand = if (b.setByHand) 1L else 0L
        var changed = Stamp(row?.changedAt ?: 0, row?.changedBy.orEmpty())
        if (row == null || row.level != level.code || row.byHand != byHand) changed = importStamp(row?.changedAt, b.levelAt ?: file.exportedAt, b.levelBy)
        var order = Stamp(row?.orderAt ?: 0, row?.orderBy.orEmpty())
        if (level == Level.Front && (row?.level != level.code || row.frontOrder != b.frontOrder)) {
            order = importStamp(row?.orderAt, b.orderAt ?: file.exportedAt, b.orderBy)
        }
        q.setLevel(id, level.code, byHand, b.frontOrder, changed.at, changed.by, order.at, order.by)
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
