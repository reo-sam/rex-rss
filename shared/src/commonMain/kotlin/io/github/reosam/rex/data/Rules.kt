package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase
import io.github.reosam.rex.db.RexQueries

/** The three kinds of rule, with the code each has in the database. */
enum class RuleKind(val code: Long) {
    /** The title holds a phrase, as whole words. */
    TitleContains(0),
    /** Under N words. */
    Under(1),
    /** Over N words. */
    Over(2),
    /** Tagged. */
    Tagged(3);

    companion object {
        fun fromCode(code: Long): RuleKind = entries.firstOrNull { it.code == code } ?: TitleContains
    }
}

/**
 * A rule that hides posts in Rex: never deleted, never marked read, nothing sent to the server.
 * [feedId] null: every blog. [value]: the phrase, the number of words or the tag.
 */
data class Rule(
    val id: Long,
    val feedId: Long?,
    val kind: RuleKind,
    val value: String,
    val createdAt: Long = 0,
    val fromSuggestion: Boolean = false,
) {
    /** The number of words, for the two length kinds. */
    val words: Long get() = value.trim().toLongOrNull() ?: 0

    /** What the chip on a hidden post says: "title contains Open Thread", "under 150 words", "tagged podcast". */
    val label: String get() = ruleLabel(kind, value)

    /** Whether this rule hides a post of blog [postFeedId] with this title, length and tags. */
    fun matches(postFeedId: Long, title: String, wordCount: Long, tags: List<String>): Boolean {
        if (feedId != null && feedId != postFeedId) return false
        return matchesPost(title, wordCount, tags)
    }

    /** [matches] without the blog. */
    fun matchesPost(title: String, wordCount: Long, tags: List<String>): Boolean = when (kind) {
        RuleKind.TitleContains -> titleContains(title, value)
        RuleKind.Under -> words > 0 && wordCount < words
        RuleKind.Over -> words > 0 && wordCount > words
        RuleKind.Tagged -> value.trim().let { want -> want.isNotEmpty() && tags.any { sameTag(it, want) } }
    }
}

fun ruleLabel(kind: RuleKind, value: String): String = when (kind) {
    RuleKind.TitleContains -> "title contains ${value.trim()}"
    RuleKind.Under -> "under ${groupDigits(value.trim())} words"
    RuleKind.Over -> "over ${groupDigits(value.trim())} words"
    RuleKind.Tagged -> "tagged ${value.trim()}"
}

private fun groupDigits(n: String): String = n.toLongOrNull()?.let { v ->
    v.toString().reversed().chunked(3).joinToString(",").reversed()
} ?: n

private val apostrophes = Regex("['\u2019\u02BC]")
private val nonWord = Regex("[^\\p{L}\\p{M}\\p{N}]+")

/**
 * The words of a title or phrase for matching: lower case, common accents removed as search removes them
 * (so "cafe" matches "Café"), apostrophes dropped (so "don't" is one word), and everything else that isn't
 * a letter, a digit or a mark belonging to a letter a break. "Open Thread #42" is open, thread, 42; the
 * vowel signs of Hindi or Urdu stay inside their word.
 */
fun matchWords(text: String): List<String> =
    fold(text).replace(apostrophes, "").split(nonWord).filter { it.isNotEmpty() }

/** Whether [title] holds [phrase] as whole words, in order, ignoring case and punctuation. */
fun titleContains(title: String, phrase: String): Boolean {
    val want = matchWords(phrase)
    if (want.isEmpty()) return false
    val have = matchWords(title)
    if (have.size < want.size) return false
    for (start in 0..have.size - want.size) {
        if (want.indices.all { have[start + it] == want[it] }) return true
    }
    return false
}

/** Tags are compared without regard to case or spacing. */
fun sameTag(a: String, b: String): Boolean =
    a.trim().replace(Regex("\\s+"), " ").equals(b.trim().replace(Regex("\\s+"), " "), ignoreCase = true)

/**
 * Keeps EntryHidden, the record of which rule hides which post, in step with the rules and the posts,
 * so lists leave hidden posts out with one lookup.
 */
object RuleEngine {
    fun rules(q: RexQueries): List<Rule> = q.allRules().executeAsList().map { it.toRule() }

    /** Which posts [rule] hides, from scratch. Call inside a transaction. */
    fun apply(q: RexQueries, rule: Rule) {
        q.unhideRule(rule.id)
        for (id in matching(q, rule)) q.hide(id, rule.id)
    }

    /** The ids of the stored posts [rule] would hide, for saving it or for saying how many before it is saved. */
    fun matching(q: RexQueries, rule: Rule): List<Long> {
        val tags = if (rule.kind == RuleKind.Tagged) {
            val byPost = HashMap<Long, MutableList<String>>()
            q.tagsInReach(rule.feedId).executeAsList().forEach { byPost.getOrPut(it.entryId) { mutableListOf() } += it.tag }
            byPost
        } else emptyMap()
        if (rule.kind == RuleKind.Tagged) {
            return tags.filter { (_, t) -> rule.matchesPost("", 0, t) }.keys.sorted()
        }
        return q.ruleCandidates(rule.feedId).executeAsList()
            .filter { rule.matchesPost(it.title, it.wordCount, emptyList()) }
            .map { it.id }
    }

    /**
     * Brings one post's hidden state up to date after it was stored or its tags changed. [rules] once per
     * batch from [rules]. Call inside a transaction.
     */
    fun refresh(q: RexQueries, rules: List<Rule>, entryId: Long, feedId: Long, title: String, wordCount: Long, tags: List<String>?) {
        q.unhideEntry(entryId)
        if (rules.isEmpty()) return
        val t = tags ?: q.tagsOf(entryId).executeAsList()
        for (r in rules) if (r.matches(feedId, title, wordCount, t)) q.hide(entryId, r.id)
    }

    /** Saves a new rule and hides what it matches. Returns the rule with its id and how many posts it hides. */
    fun add(db: RexDatabase, feedId: Long?, kind: RuleKind, value: String, now: Long, fromSuggestion: Boolean = false): Pair<Rule, Int> =
        db.transactionWithResult {
            val q = db.rexQueries
            // Deleted before, here or on another device: made again after that
            val feed = q.feedKeyOf(feedId)
            val at = changeTime(now, feed?.let { q.removedAt(SharedKind.Rule, it, ruleDetail(kind, value)) })
            if (feed != null) q.forgetRemoved(SharedKind.Rule, feed, ruleDetail(kind, value))
            insert(db, feedId, kind, value, now, fromSuggestion, Stamp(at, ""))
        }

    internal fun insert(db: RexDatabase, feedId: Long?, kind: RuleKind, value: String, createdAt: Long, fromSuggestion: Boolean, stamp: Stamp): Pair<Rule, Int> =
        db.transactionWithResult {
            val q = db.rexQueries
            q.insertRule(feedId, kind.code, value.trim(), createdAt, if (fromSuggestion) 1 else 0, stamp.at, stamp.by)
            val rule = Rule(q.lastInsertedId().executeAsOne(), feedId, kind, value.trim(), createdAt, fromSuggestion)
            apply(q, rule)
            rule to q.countHiddenBy(rule.id).executeAsOne().toInt()
        }

    /** Changes a rule and re-applies it: posts it no longer matches come back at once. */
    fun update(db: RexDatabase, id: Long, feedId: Long?, kind: RuleKind, value: String, now: Long) = db.transaction {
        val q = db.rexQueries
        val old = q.ruleById(id).executeAsOneOrNull() ?: return@transaction
        val rule = old.toRule().copy(feedId = feedId, kind = kind, value = value.trim())
        val feed = q.feedKeyOf(feedId)
        val at = changeTime(now, old.changedAt, feed?.let { q.removedAt(SharedKind.Rule, it, ruleDetail(kind, value)) })
        q.updateRule(feedId, kind.code, value.trim(), at, "", id)
        if (feed != null) q.forgetRemoved(SharedKind.Rule, feed, ruleDetail(kind, value))
        remember(q, old.toRule(), at)
        apply(q, rule)
    }

    /** Deletes a rule; its posts return to where they belong at once. */
    fun delete(db: RexDatabase, id: Long, now: Long) = db.transaction {
        val q = db.rexQueries
        val old = q.ruleById(id).executeAsOneOrNull() ?: return@transaction
        q.unhideRule(id)
        q.deleteRule(id)
        remember(q, old.toRule(), changeTime(now, old.changedAt))
    }

    /** [gone] is no longer a rule here, nor any like it: the devices sharing with this one drop it too. */
    private fun remember(q: RexQueries, gone: Rule, at: Long) {
        val feed = q.feedKeyOf(gone.feedId) ?: return
        val detail = ruleDetail(gone.kind, gone.value)
        if (rules(q).none { it.feedId == gone.feedId && ruleDetail(it.kind, it.value) == detail }) q.rememberRemoved(SharedKind.Rule, feed, detail, at)
    }
}

fun io.github.reosam.rex.db.Rule.toRule() =
    Rule(id, feedId, RuleKind.fromCode(kind), value_, createdAt, fromSuggestion != 0L)

/** What "Hide posts like this…" starts from: the post's blog, title, length and tags. */
/**
 * What "Hide posts like this…" starts from. [wordCount] is the feed text's, which length rules match on;
 * [length] is the post's length as lists show it, the longer of that and a stored full article.
 */
data class RuleSeed(
    val entryId: Long,
    val feedId: Long,
    val title: String,
    val wordCount: Long,
    val tags: List<String>,
    val length: Long = wordCount,
)

/**
 * A post's length rounded to a number a person would write, for a rule that still hides that post:
 * for "under", the next round number above it; for "over", the round number below it (null when there
 * is none, or the post has no words to count).
 */
fun roundedLength(words: Long, under: Boolean): Long? {
    if (words <= 0) return null
    val step = when {
        words < 200 -> 50L
        words < 1_000 -> 100L
        words < 5_000 -> 500L
        else -> 1_000L
    }
    return if (under) (words / step + 1) * step
    else ((words - 1) / step * step).takeIf { it > 0 }
}

/**
 * The words of a title as they read, for choosing a phrase by tapping: split at spaces, with the
 * punctuation around each word taken off. Words with no letter or digit (a dash, an ampersand) are left out.
 */
fun titleTokens(title: String): List<String> =
    title.split(Regex("\\s+"))
        .map { it.trim { c -> !c.isWordChar() } }
        .filter { t -> t.any { it.isLetterOrDigit() } }

/** A letter, a digit, or a mark that belongs to a letter, such as a Hindi or Urdu vowel sign. */
private fun Char.isWordChar(): Boolean = isLetterOrDigit() || category == CharCategory.NON_SPACING_MARK ||
    category == CharCategory.COMBINING_SPACING_MARK || category == CharCategory.ENCLOSING_MARK

/**
 * Tapping a word of the title: the chosen words stay one run, since a phrase matches only as words in a row.
 * A word next to the run joins it; a word at either end of it leaves; any other word starts a new run.
 */
fun tapTitleWord(run: IntRange?, at: Int): IntRange? = when {
    run == null || run.isEmpty() -> at..at
    at == run.first - 1 -> at..run.last
    at == run.last + 1 -> run.first..at
    at == run.first && at == run.last -> null
    at == run.first -> (at + 1)..run.last
    at == run.last -> run.first until at
    else -> at..at
}
