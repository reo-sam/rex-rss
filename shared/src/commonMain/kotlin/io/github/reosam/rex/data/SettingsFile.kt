package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase
import io.github.reosam.rex.ui.ReaderFont
import io.github.reosam.rex.ui.TextOptions
import io.github.reosam.rex.ui.ThemeChoice
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Rex's settings as a JSON file, to move them to another device or keep a backup. The file holds what
 * Miniflux doesn't: levels, per-blog choices, text and theme, suggestion history and the record of
 * posts opened in Rex. It never holds the API key, and nothing in it is sent to Miniflux.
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
    /** Since when Rex has recorded opened posts; suggestions wait 30 days from this. */
    val recordingSince: Long? = null,
    val blogs: List<Blog> = emptyList(),
    val suggestions: List<Suggestion> = emptyList(),
    val opens: List<Open> = emptyList(),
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
)

/** What an import did. */
data class ImportResult(val blogsApplied: Int, val blogsMissing: Int, val opensAdded: Int, val subscribed: Int = 0)

/** A file that isn't a Rex settings file, or is from a newer Rex. */
class SettingsFileException(message: String) : Exception(message)

private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

private val LEVEL_NAMES = mapOf(Level.Front to "front", Level.Shelf to "shelf", Level.Digest to "digest", Level.Quiet to "quiet")
private val STATE_NAMES = mapOf(1L to "accepted", 2L to "dismissed", 3L to "undone")
private val SPACING = listOf("tight", "normal", "loose")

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
            recordingSince = repo.value(RexRepository.KEY_IN_USE_SINCE)?.toLongOrNull(),
            blogs = blogs,
            suggestions = q.exportDecidedSuggestions().executeAsList().mapNotNull { s ->
                STATE_NAMES[s.state]?.let { SettingsFile.Suggestion(s.feedUrl, levelName(s.fromLevel), levelName(s.toLevel), s.createdAt, it, s.decidedAt) }
            },
            opens = q.exportOpens().executeAsList().map { SettingsFile.Open(it.feedUrl, it.url, it.opened, it.furthest, it.timeSpent) },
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
        return ImportPreview(file, found, file.blogs.size - found - canFind, toSubscribe)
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
        return ImportResult(applied, file.blogs.size - applied, opensAdded, subscribedCount)
    }

    /** Blogs subscribed here by feed address: the synced ones, and in phone-only mode those not yet fetched. */
    private fun subscribed(): Map<String, Long> =
        q.subscribedFeedUrls().executeAsList().associate { feedKey(it.feedUrl) to it.id } +
            (if (phoneOnly) q.localFeeds().executeAsList().associate { feedKey(it.feedUrl) to it.id } else emptyMap())

    companion object {
        /** A file name such as rex-settings-2026-12-16.json. */
        fun fileName(dateIso: String) = "rex-settings-$dateIso.json"
    }
}
