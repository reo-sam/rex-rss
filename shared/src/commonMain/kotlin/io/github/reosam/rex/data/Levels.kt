package io.github.reosam.rex.data

/** A blog's subscription level. Kept in Rex's own database; Miniflux never sees it. */
enum class Level(val code: Long, val label: String) {
    /** Pinned above the recency list, in the order the owner drags them. */
    Front(0, "Front"),

    /** In Home's recency list; the default for every blog. */
    Shelf(1, "Shelf"),

    /** Off Home; its posts are collected into the weekly Digest. */
    Digest(2, "Digest"),

    /** Off Home; its posts are only on the blog's page. */
    Quiet(3, "Quiet");

    companion object {
        fun fromCode(code: Long): Level = entries.firstOrNull { it.code == code } ?: Shelf
    }
}

/** Where a blog sits on Home. */
enum class HomeSection { Front, Recent, Older }

/** A blog on the Levels screen. */
data class LevelBlog(
    val feedId: Long,
    val title: String,
    val level: Level,
    val lastPublished: Long?,
    /** True when the owner chose the level; Rex then never suggests a move for it. */
    val byHand: Boolean,
)

/** A suggested move, waiting on the Levels screen or accepted (and undoable for [UNDO_FOR_MS]). */
data class LevelSuggestion(
    val id: Long,
    val feedId: Long,
    val blogTitle: String,
    val from: Level,
    val to: Level,
    val createdAt: Long,
    val decidedAt: Long?,
) {
    /** The sentence shown on the Levels screen. No numbers: Rex never shows a count. */
    val sentence: String
        get() = when (to) {
            Level.Digest -> "You rarely open posts from $blogTitle. Move it to Digest?"
            Level.Shelf -> "You open most posts from $blogTitle. Move it back to Shelf?"
            Level.Quiet -> "$blogTitle hasn't posted in over a year. Move it to Quiet?"
            Level.Front -> "Move $blogTitle to Front?"
        }

    /** The line in the list of accepted moves. */
    val acceptedLine: String get() = "$blogTitle moved to ${to.label}"
}

internal const val DAY_MS = 24L * 60 * 60 * 1000

/** Shelf posts dim after this long, read or not. */
const val DIM_AFTER_MS = 7 * DAY_MS

/** A Shelf blog with no post for this long moves to Home's Older section. */
const val OLDER_AFTER_MS = 30 * DAY_MS

/**
 * A Front blog's unread posts from this window keep their place on its card ahead of newer read ones,
 * within the card's posts-per-blog count from Settings.
 */
const val FRONT_PIN_WINDOW_MS = 30 * DAY_MS

/**
 * Suggestions based on the share of posts opened start once Rex has recorded opens for this long.
 * The Quiet suggestion for a blog silent for a year needs no history, so it can come from the first day.
 */
const val SUGGEST_AFTER_IN_USE_MS = 30 * DAY_MS

/** A blog needs this many posts (published while Rex was in use, and old enough to judge) for a share-based suggestion. */
const val SUGGEST_MIN_POSTS = 10

/** A post counts toward the opened share once it is this old, so a post from yesterday isn't counted as ignored. */
const val SUGGEST_POST_MIN_AGE_MS = 7 * DAY_MS

/** At most one suggestion per blog in this long. */
const val SUGGEST_ONCE_PER_MS = 30 * DAY_MS

/** A dismissed (or undone) suggestion isn't repeated for this long. */
const val DISMISSED_SILENCE_MS = 90 * DAY_MS

/** Accepted moves stay listed, with Undo, this long. */
const val UNDO_FOR_MS = 30 * DAY_MS

/** A blog with no post in this long is suggested for Quiet. */
const val QUIET_AFTER_MS = 365 * DAY_MS

internal object SuggestionState {
    const val WAITING = 0L
    const val ACCEPTED = 1L
    const val DISMISSED = 2L
    const val UNDONE = 3L
    /** No longer true when the Levels screen was next opened (the blog changed level, or the posts changed). */
    const val WITHDRAWN = 4L
}

/**
 * The move Rex would suggest for a blog, or null. Pure, so every rule is testable on its own.
 * The exemptions (hand-set level, once a month, 90 days after a dismissal) are applied by the caller.
 *
 * @param posts posts published while Rex was in use and at least [SUGGEST_POST_MIN_AGE_MS] old
 * @param opened how many of those Rex has opened
 */
fun suggestedLevel(level: Level, lastPublished: Long?, posts: Long, opened: Long, now: Long): Level? = when {
    dormantSuggestion(level, lastPublished, now) != null -> Level.Quiet
    posts < SUGGEST_MIN_POSTS -> null
    level == Level.Shelf && opened * 5 < posts -> Level.Digest // under 20%
    level == Level.Digest && opened * 10 > posts * 6 -> Level.Shelf // over 60%
    else -> null
}

/** Quiet, for a blog that hasn't posted in a year; needs no record of opens, so it applies from day one. */
fun dormantSuggestion(level: Level, lastPublished: Long?, now: Long): Level? =
    if (level != Level.Quiet && lastPublished != null && now - lastPublished > QUIET_AFTER_MS) Level.Quiet else null
