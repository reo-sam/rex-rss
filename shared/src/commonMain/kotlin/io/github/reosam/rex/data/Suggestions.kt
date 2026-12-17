package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase
import io.github.reosam.rex.db.RexQueries

/** A rule Rex offers after thumbs-downs, waiting for Hide or No. [count]: the disliked posts it covers. */
data class RuleSuggestion(
    val id: Long,
    val feedId: Long,
    val kind: RuleKind,
    val value: String,
    val count: Int,
    val blogTitle: String,
) {
    /** "You've disliked 3 posts titled Open Thread from Alice's blog. Hide these?" */
    val message: String get() {
        val what = when (kind) {
            RuleKind.TitleContains -> "titled $value"
            RuleKind.Tagged -> "tagged $value"
            else -> ruleLabel(kind, value)
        }
        val from = if (blogTitle.isBlank()) "" else " from $blogTitle"
        return "You've disliked $count posts $what$from. Hide these?"
    }
}

/** What the finder proposes, before it is stored. */
data class SuggestedRule(val kind: RuleKind, val value: String, val count: Int)

/** A disliked post, as the finder sees it. */
data class DislikedPost(val id: Long, val title: String, val wordCount: Long, val tags: List<String>)

/** Words a title phrase may hold but neither start nor end with, and that don't count towards its length. */
val STOP_WORDS: Set<String> = setOf(
    "a", "an", "and", "are", "as", "at", "be", "but", "by", "for", "from", "has", "have", "how", "i", "if", "in",
    "into", "is", "it", "its", "my", "no", "not", "of", "on", "or", "our", "so", "than", "that", "the", "their",
    "this", "to", "vs", "was", "we", "what", "when", "why", "with", "you", "your",
)

/**
 * Rules suggested from thumbs-downs. After a thumbs-down, a blog's disliked posts from the last 180 days are
 * looked at; when three or more share a title phrase, a tag or a length, one rule is offered, unless it would
 * hide a post read to the end in the last 180 days (other than the disliked posts themselves, which the
 * thumbs-down at their end means were scrolled to the end), or more than half of the blog's posts from the
 * last 90 days, or the same suggestion was offered before.
 */
object SuggestionFinder {
    const val DAY = 86_400_000L
    const val LOOK_BACK_DAYS = 180
    const val RECENT_DAYS = 90
    const val AT_LEAST = 3
    const val SHORT = 300L
    const val LONG = 3_000L
    private const val MAX_PHRASE = 4

    /**
     * The rules the dislikes suggest, best first: the longest shared title phrase, then a shared tag, then a
     * length. Only what the posts share; the checks against reading and the blog's other posts come after.
     */
    fun candidates(disliked: List<DislikedPost>): List<SuggestedRule> {
        if (disliked.size < AT_LEAST) return emptyList()
        val out = mutableListOf<SuggestedRule>()

        // Title phrases: runs of one to four words, not starting or ending with a stop word, in three or more titles
        val phrases = HashMap<String, Int>()
        val shown = HashMap<String, String>()
        for (post in disliked) {
            val words = matchWords(post.title)
            val seen = HashSet<String>()
            for (start in words.indices) {
                if (words[start] in STOP_WORDS) continue
                for (end in start until words.size) {
                    val run = words.subList(start, end + 1)
                    if (run.count { it !in STOP_WORDS } > MAX_PHRASE) break
                    if (run.last() in STOP_WORDS) continue
                    if (run.filter { it !in STOP_WORDS }.all { w -> w.all { it.isDigit() } }) continue
                    val key = run.joinToString(" ")
                    if (seen.add(key)) {
                        phrases[key] = (phrases[key] ?: 0) + 1
                        if (key !in shown) shown[key] = asWritten(post.title, run) ?: key
                    }
                }
            }
        }
        phrases.filter { it.value >= AT_LEAST }.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { e -> e.key.split(' ').count { it !in STOP_WORDS } }
                .thenByDescending { it.value }.thenBy { it.key })
            // A shorter phrase inside a longer one that covers the same posts says less
            .fold(mutableListOf<Map.Entry<String, Int>>()) { kept, e ->
                if (kept.none { k -> k.value == e.value && " ${k.key} ".contains(" ${e.key} ") }) kept += e
                kept
            }
            .forEach { out += SuggestedRule(RuleKind.TitleContains, shown[it.key]!!, it.value) }

        // Tags three or more posts carry, the most common first
        val tags = HashMap<String, Pair<String, Int>>()
        for (post in disliked) for (tag in post.tags.distinctBy { it.lowercase() }) {
            val k = tag.lowercase()
            tags[k] = (tags[k]?.first ?: tag) to ((tags[k]?.second ?: 0) + 1)
        }
        tags.values.filter { it.second >= AT_LEAST }.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase() })
            .forEach { out += SuggestedRule(RuleKind.Tagged, it.first, it.second) }

        // Lengths: three or more short posts, or three or more long ones
        val short = disliked.filter { it.wordCount < SHORT }
        if (short.size >= AT_LEAST) {
            val n = roundedLength(maxOf(1, short.maxOf { it.wordCount }), under = true)!!
            out += SuggestedRule(RuleKind.Under, n.toString(), short.size)
        }
        val long = disliked.filter { it.wordCount > LONG }
        if (long.size >= AT_LEAST) {
            val n = roundedLength(long.minOf { it.wordCount }, under = false)!!
            out += SuggestedRule(RuleKind.Over, n.toString(), long.size)
        }
        return out
    }

    /** The words of [title] that make up [run], as the title writes them; null if they can't be found. */
    private fun asWritten(title: String, run: List<String>): String? {
        val tokens = titleTokens(title)
        val tokenWords = tokens.map { matchWords(it) }
        for (start in tokens.indices) {
            val got = mutableListOf<String>()
            var end = start
            while (end < tokens.size && got.size < run.size) { got += tokenWords[end]; end++ }
            if (got == run) return tokens.subList(start, end).joinToString(" ")
        }
        return null
    }

    /** The disliked posts of one blog from the last 180 days. */
    fun disliked(q: RexQueries, feedId: Long, now: Long): List<DislikedPost> =
        q.dislikedPosts(feedId, now - LOOK_BACK_DAYS * DAY).executeAsList().map {
            DislikedPost(it.id, it.title, it.wordCount, q.tagsOf(it.id).executeAsList())
        }

    /**
     * Whether [rule] passes the checks: it hides no post read to the end lately, nor most of the blog's recent
     * posts. The [disliked] posts don't count as read: reaching the thumbs-down means reaching the end.
     */
    fun allowed(q: RexQueries, feedId: Long, rule: Rule, now: Long, disliked: Set<Long> = emptySet()): Boolean {
        val hides = RuleEngine.matching(q, rule).toSet()
        val readToEnd = q.readToEnd(feedId, now - LOOK_BACK_DAYS * DAY).executeAsList()
        if (readToEnd.any { it in hides && it !in disliked }) return false
        val recent = q.postsSince(feedId, now - RECENT_DAYS * DAY).executeAsList()
        return recent.count { it in hides } * 2 <= recent.size
    }

    /** Whether the same rule was ever offered for this blog, or already exists. */
    private fun offeredBefore(q: RexQueries, feedId: Long, kind: RuleKind, value: String): Boolean {
        fun same(k: RuleKind, v: String) = k == kind && when (kind) {
            RuleKind.TitleContains -> matchWords(v) == matchWords(value)
            RuleKind.Tagged -> sameTag(v, value)
            else -> v.trim() == value.trim()
        }
        return q.ruleSuggestionsOf(feedId).executeAsList().any { same(RuleKind.fromCode(it.kind), it.value_) } ||
            RuleEngine.rules(q).any { (it.feedId == feedId || it.feedId == null) && same(it.kind, it.value) }
    }

    /** The first suggestion for [feedId] that passes every check, or null. Doesn't store it. */
    fun find(q: RexQueries, feedId: Long, now: Long): SuggestedRule? {
        val disliked = disliked(q, feedId, now)
        val ids = disliked.map { it.id }.toSet()
        return candidates(disliked).firstOrNull { c ->
            !offeredBefore(q, feedId, c.kind, c.value) &&
                allowed(q, feedId, Rule(0, feedId, c.kind, c.value), now, ids)
        }
    }

    /**
     * After a thumbs-down on a post of [feedId]: the suggestion waiting for that blog, or a new one if the
     * dislikes now make one. Null when there is none.
     */
    fun afterDislike(db: RexDatabase, feedId: Long, now: Long): RuleSuggestion? = db.transactionWithResult {
        val q = db.rexQueries
        waiting(q, feedId, now) ?: find(q, feedId, now)?.let { found ->
            q.addRuleSuggestion(feedId, found.kind.code, found.value, now)
            waiting(q, feedId, now)
        }
    }

    /** The suggestion waiting for an answer on [feedId], with how many of the blog's dislikes it covers. */
    fun waiting(q: RexQueries, feedId: Long, now: Long): RuleSuggestion? {
        val s = q.waitingRuleSuggestion(feedId).executeAsOneOrNull() ?: return null
        val kind = RuleKind.fromCode(s.kind)
        val rule = Rule(0, feedId, kind, s.value_)
        val count = disliked(q, feedId, now).count { rule.matchesPost(it.title, it.wordCount, it.tags) }
        val blog = q.feedById(feedId).executeAsOneOrNull()?.title.orEmpty()
        return RuleSuggestion(s.id, feedId, kind, s.value_, count, blog)
    }

    /** Hide: makes the rule for this blog, marked as from a suggestion. No: never offered again for this blog. */
    fun answer(db: RexDatabase, id: Long, hide: Boolean, now: Long): Pair<Rule, Int>? = db.transactionWithResult {
        val q = db.rexQueries
        val s = q.ruleSuggestionById(id).executeAsOneOrNull() ?: return@transactionWithResult null
        if (s.state != 0L) return@transactionWithResult null
        q.decideRuleSuggestion(if (hide) 1 else 2, now, id)
        if (hide) RuleEngine.add(db, s.feedId, RuleKind.fromCode(s.kind), s.value_, now, fromSuggestion = true) else null
    }
}
