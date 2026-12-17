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
private val nonWord = Regex("[^\\p{L}\\p{N}]+")

/**
 * The words of a title or phrase for matching: lower case, apostrophes dropped (so "don't" is one word),
 * everything else that isn't a letter or digit a break. "Open Thread #42" is open, thread, 42.
 */
fun matchWords(text: String): List<String> =
    text.lowercase().replace(apostrophes, "").split(nonWord).filter { it.isNotEmpty() }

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
            q.insertRule(feedId, kind.code, value.trim(), now, if (fromSuggestion) 1 else 0)
            val rule = Rule(q.lastInsertedId().executeAsOne(), feedId, kind, value.trim(), now, fromSuggestion)
            apply(q, rule)
            rule to q.countHiddenBy(rule.id).executeAsOne().toInt()
        }

    /** Changes a rule and re-applies it: posts it no longer matches come back at once. */
    fun update(db: RexDatabase, id: Long, feedId: Long?, kind: RuleKind, value: String) = db.transaction {
        val q = db.rexQueries
        val old = q.ruleById(id).executeAsOneOrNull() ?: return@transaction
        q.updateRule(feedId, kind.code, value.trim(), id)
        apply(q, old.toRule().copy(feedId = feedId, kind = kind, value = value.trim()))
    }

    /** Deletes a rule; its posts return to where they belong at once. */
    fun delete(db: RexDatabase, id: Long) = db.transaction {
        db.rexQueries.unhideRule(id)
        db.rexQueries.deleteRule(id)
    }
}

fun io.github.reosam.rex.db.Rule.toRule() =
    Rule(id, feedId, RuleKind.fromCode(kind), value_, createdAt, fromSuggestion != 0L)
