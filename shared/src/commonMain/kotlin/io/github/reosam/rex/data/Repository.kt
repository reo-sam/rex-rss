package io.github.reosam.rex.data

import app.cash.sqldelight.coroutines.asFlow
import io.github.reosam.rex.db.Feed
import io.github.reosam.rex.ui.TextOptions
import io.github.reosam.rex.ui.ThemeChoice
import io.github.reosam.rex.db.RexDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.yield
import kotlin.random.Random
import kotlin.time.Clock

/**
 * A post on Home. [length] in words: the longer of the feed's text and a stored full article (see
 * [RexRepository.postLength]).
 */
data class HomePost(
    val id: Long,
    val title: String,
    val published: Long,
    val read: Boolean,
    val length: Long = 0,
)

data class HomeBlog(
    val feedId: Long,
    val title: String,
    val siteUrl: String,
    /** Newest post no rule hides, including posts Miniflux has deleted; null when the blog has none. */
    val lastPublished: Long?,
    val posts: List<HomePost>,
    /** Front (pinned), the recency list, or the collapsed Older section. */
    val section: HomeSection = HomeSection.Recent,
    /** Its own icon, for [RexRepository.iconData]; null when it has none that tells it apart. */
    val icon: Long? = null,
)

data class BlogPost(
    val id: Long,
    val title: String,
    val published: Long,
    val read: Boolean,
    val serverGone: Boolean,
    /** In words; see [RexRepository.postLength]. */
    val length: Long = 0,
)

/** A post on a blog page's Filtered section and the rule that hides it. */
data class FilteredPost(val post: BlogPost, val rule: Rule)

data class ReaderPost(
    val id: Long,
    val feedId: Long,
    val feedTitle: String,
    val title: String,
    val url: String,
    val author: String,
    val published: Long,
    val read: Boolean,
    val starred: Boolean,
    val content: String,
)

/** A post's full article as fetched through Miniflux, and whether it is the version showing. */
data class FullArticle(val content: String, val showing: Boolean)

/** The list the reader was opened from, which its Next button walks. */
sealed interface ReaderOrigin {
    /** Home, in Home's order: blogs by last post, each with its latest titles. */
    data object Home : ReaderOrigin

    /** One blog's page: newest first, so Next is the next older post. */
    data class Blog(val feedId: Long) : ReaderOrigin

    /** The Digest issue of the week starting at [weekStart], in the issue's order. */
    data class Digest(val weekStart: Long) : ReaderOrigin

    /** The Everything view: every post, newest first, so Next is the next older post of any blog. */
    data object Everything : ReaderOrigin
}

data class DigestPost(val id: Long, val title: String, val published: Long, val read: Boolean, val length: Long = 0)

data class DigestBlog(val feedId: Long, val title: String, val posts: List<DigestPost>, /** As [HomeBlog.icon]. */ val icon: Long? = null)

/** One week's Digest: Monday 00:00 to the next Monday 00:00, posts grouped by blog, newest blog first. */
data class DigestIssue(val weekStart: Long, val weekEnd: Long, val blogs: List<DigestBlog>) {
    val postIds: List<Long> get() = blogs.flatMap { b -> b.posts.map { it.id } }
}

/**
 * Everything the screens read and write, all from the local database. Nothing here waits on the network.
 */
class RexRepository(
    private val db: RexDatabase,
    /** The time zone Digest weeks are counted in; null is the phone's own. */
    private val zoneId: String? = null,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val q get() = db.rexQueries

    /**
     * Home, top to bottom: Front blogs in their dragged order, then Shelf blogs by when they last published,
     * then Shelf blogs with no post for 30 days (the Older section). Digest and Quiet blogs are not on Home.
     * Each blog comes with [postsPerBlog] posts, Front included. On Shelf they are the latest; on a Front card
     * unread posts of the last 30 days are chosen first, then the latest, and the card lists them newest first.
     */
    fun home(postsPerBlog: Int): List<HomeBlog> {
        val icons = blogIcons()
        val limit = postsPerBlog.toLong()
        val n = now()
        return db.transactionWithResult {
            val rows = q.feedsWithLevels().executeAsList()
            val front = rows.filter { it.level == Level.Front.code }.sortedWith(compareBy({ it.frontOrder }, { feedKey(it.feedUrl) }))
            val shelf = rows.filter { it.level == Level.Shelf.code }
            val (recent, older) = shelf.partition { it.lastShown != null && n - it.lastShown < OLDER_AFTER_MS }

            fun latest(feedId: Long, count: Long) =
                q.latestPosts(feedId, count) { id, title, published, read, length ->
                    HomePost(id, title, published, read != 0L, length ?: 0)
                }.executeAsList()

            front.map { f ->
                val pinned = q.unreadSince(f.id, n - FRONT_PIN_WINDOW_MS, limit) { id, title, published, _, length ->
                    HomePost(id, title, published, read = false, length = length ?: 0)
                }.executeAsList()
                val pinnedIds = pinned.mapTo(HashSet()) { it.id }
                val rest = latest(f.id, limit + pinned.size)
                    .filter { it.id !in pinnedIds }
                    .take((postsPerBlog - pinned.size).coerceAtLeast(0))
                // Which posts: unopened ones of the last 30 days, then the newest, [postsPerBlog] in all.
                // In what order: newest first, always; unopened ones first put old posts above new ones
                // and read as a sorting error.
                HomeBlog(f.id, f.title, f.siteUrl, f.lastShown, (pinned + rest).sortedByDescending { it.published }, HomeSection.Front)
            } + recent.map { f ->
                HomeBlog(f.id, f.title, f.siteUrl, f.lastShown, latest(f.id, limit), HomeSection.Recent)
            } + older.map { f ->
                HomeBlog(f.id, f.title, f.siteUrl, f.lastShown, latest(f.id, limit), HomeSection.Older)
            }
        }.map { it.copy(icon = icons[it.feedId]) }
    }

    /** The icon of each followed blog that has one of its own. Worked out each time, as blogs come and go. */
    private fun blogIcons(): Map<Long, Long> =
        ownIcons(q.iconUses().executeAsList().map { IconUse(it.feedId, it.iconId, it.siteUrl.ifBlank { it.feedUrl }) })

    /** An icon's file, as the blog's site made it. */
    fun iconData(icon: Long): ByteArray? = q.iconData(icon).executeAsOneOrNull()

    /** Emits whenever feeds or posts change, so Home redraws after a sync or after reading. */
    fun homeChanges(): Flow<Unit> =
        combine(q.feedsWithLevels().asFlow(), q.entryChangeMarker().asFlow(), q.allRules().asFlow(),
            q.fullContentChangeMarker().asFlow(), q.iconUses().asFlow()) { _, _, _, _, _ -> }

    fun blogChanges(feedId: Long): Flow<Unit> =
        combine(q.feedById(feedId).asFlow(), q.entryChangeMarker().asFlow(), q.levelFor(feedId).asFlow(),
            q.allRules().asFlow(), q.allRuleSuggestions().asFlow(), q.fullContentChangeMarker().asFlow(), q.feedSetting(feedId).asFlow()) { _ -> }

    /** Emits whenever a level, a blog or a suggestion changes, so the Levels screen redraws. */
    fun levelChanges(): Flow<Unit> =
        combine(q.feedsWithLevels().asFlow(), q.waitingSuggestions().asFlow(), q.acceptedSince(0).asFlow()) { _, _, _ -> }

    fun feed(id: Long): Feed? = q.feedById(id).executeAsOneOrNull()

    fun blogPage(feedId: Long, limit: Int, offset: Int): List<BlogPost> =
        q.blogEntries(feedId, limit.toLong(), offset.toLong()) { id, _, title, published, read, gone, length ->
            BlogPost(id, title, published, read != 0L, gone != 0L, length ?: 0)
        }.executeAsList()

    /** The blog page's Filtered section: posts rules hide, newest first, each with the first rule made that hides it. */
    /** The blogs Rex follows, for matching as a search is typed. */
    fun searchBlogs(): List<BlogRef> = PostSearch.blogs(db)

    /** Posts matching [query]: title matches, then text matches, each newest first. */
    fun searchPosts(query: String, limit: Int, offset: Int = 0): List<FoundPost> = PostSearch.find(db, query, limit, offset)

    /** The Everything view: every stored post, newest first. */
    fun everything(limit: Int, offset: Int = 0): List<FoundPost> = PostSearch.everything(db, limit, offset)

    fun filteredPosts(feedId: Long): List<FilteredPost> {
        val rules = RuleEngine.rules(q).associateBy { it.id }
        return q.filteredEntries(feedId).executeAsList().mapNotNull { row ->
            val rule = row.ruleId?.let { rules[it] } ?: return@mapNotNull null
            FilteredPost(BlogPost(row.id, row.title, row.published, row.read != 0L, row.serverGone != 0L, row.length ?: 0), rule)
        }
    }

    fun filteredCount(feedId: Long): Int = q.filteredCount(feedId).executeAsOne().toInt()

    /** The first rule made that hides [entryId], or null when none does. */
    fun hidingRule(entryId: Long): Rule? =
        q.hidingRule(entryId).executeAsOneOrNull()?.ruleId?.let { q.ruleById(it).executeAsOneOrNull()?.toRule() }

    // Rules

    fun rules(): List<Rule> = RuleEngine.rules(q)

    /**
     * Once, after the update that made title rules ignore accents and keep vowel signs inside words:
     * works out again which posts each title rule hides, so posts stored before it follow the new matching.
     */
    /**
     * Once: takes formatting tags such as `<b>` out of titles stored before Rex removed them from what
     * Miniflux sends, and indexes those posts again. Title rules are matched again after it, as
     * [TITLE_RULE_MATCHING] was raised with this change.
     */
    fun cleanStoredTitlesOnce() {
        if (value(KEY_TITLES_CLEANED) == "1") return
        db.transaction {
            for (row in q.entriesWithAngleInTitle().executeAsList()) {
                val clean = withoutInlineTags(row.title)
                if (clean != row.title) {
                    q.setEntryTitle(clean, row.id)
                    SearchIndex.reindex(q, row.id)
                }
            }
        }
        putValue(KEY_TITLES_CLEANED, "1")
    }

    fun rematchTitleRulesOnce() {
        if (value(KEY_TITLE_RULE_MATCHING) == TITLE_RULE_MATCHING) return
        db.transaction {
            RuleEngine.rules(q).filter { it.kind == RuleKind.TitleContains }.forEach { RuleEngine.apply(q, it) }
        }
        putValue(KEY_TITLE_RULE_MATCHING, TITLE_RULE_MATCHING)
    }

    fun rule(id: Long): Rule? = q.ruleById(id).executeAsOneOrNull()?.toRule()

    /** How many posts each rule hides, by rule id. */
    fun ruleCounts(): Map<Long, Int> = q.ruleHiddenCounts().executeAsList().associate { it.ruleId to it.posts.toInt() }

    /** How many stored posts a rule would hide, before it is saved. */
    fun wouldHide(feedId: Long?, kind: RuleKind, value: String): Int =
        RuleEngine.matching(q, Rule(0, feedId, kind, value.trim())).size

    /** Saves a rule; returns it and how many posts it hides now. */
    fun addRule(feedId: Long?, kind: RuleKind, value: String, fromSuggestion: Boolean = false): Pair<Rule, Int> =
        RuleEngine.add(db, feedId, kind, value, now(), fromSuggestion)

    fun updateRule(id: Long, feedId: Long?, kind: RuleKind, value: String) =
        RuleEngine.update(db, id, feedId, kind, value, now())

    fun deleteRule(id: Long) = RuleEngine.delete(db, id, now())

    fun isDisliked(entryId: Long): Boolean = q.isDisliked(entryId).executeAsOne() > 0

    /**
     * The reader's thumbs-down: records a dislike, or takes it back when there is one. It neither hides the
     * post nor moves the blog. Returns whether the post is now disliked and, after a new dislike, the
     * suggestion waiting for its blog, if the dislikes make one.
     */
    fun toggleDislike(entryId: Long): Pair<Boolean, RuleSuggestion?> {
        val e = q.entryById(entryId).executeAsOneOrNull() ?: return false to null
        val feed = q.feedKeyOf(e.feedId)?.takeIf { e.url.isNotBlank() }
        if (isDisliked(entryId)) {
            db.transaction {
                val at = q.dislikedAt(entryId).executeAsOneOrNull()
                q.removeDislike(entryId)
                if (feed != null) q.rememberRemoved(SharedKind.Dislike, feed, e.url, changeTime(now(), at))
            }
            return false to null
        }
        val n = now()
        db.transaction {
            q.addDislike(entryId, changeTime(n, feed?.let { q.removedAt(SharedKind.Dislike, it, e.url) }), "")
            if (feed != null) q.forgetRemoved(SharedKind.Dislike, feed, e.url)
        }
        return true to SuggestionFinder.afterDislike(db, e.feedId, n)
    }

    /** The suggestion waiting for an answer on this blog, if any. */
    fun waitingSuggestion(feedId: Long): RuleSuggestion? = SuggestionFinder.waiting(q, feedId, now())

    /** Hide (makes the rule, from a suggestion) or No (never offered again for this blog). */
    fun answerSuggestion(id: Long, hide: Boolean): Pair<Rule, Int>? = SuggestionFinder.answer(db, id, hide, now())

    fun suggestionChanges(): Flow<Unit> = q.allRuleSuggestions().asFlow().map { }

    /** What "Hide posts like this…" fills in from a post. */
    fun ruleSeed(entryId: Long): RuleSeed? {
        val e = q.entryById(entryId).executeAsOneOrNull() ?: return null
        return RuleSeed(e.id, e.feedId, e.title, e.wordCount, q.tagsOf(entryId).executeAsList(), postLength(entryId))
    }

    /** Every rule with its blog's name (null for every blog), every-blog rules first, then by blog name. */
    fun rulesByBlog(feedId: Long? = null): List<Pair<String?, List<Rule>>> {
        val all = rules().filter { feedId == null || it.feedId == feedId }
        val names = all.mapNotNull { it.feedId }.distinct().associateWith { feed(it)?.title.orEmpty() }
        val everyBlog = all.filter { it.feedId == null }
        val byBlog = all.filter { it.feedId != null }.groupBy { it.feedId!! }
            .entries.sortedWith(compareBy({ names[it.key]!!.lowercase() }, { it.key }))
            .map { (id, rules) -> names[id] to rules }
        return (if (everyBlog.isEmpty()) emptyList() else listOf(null to everyBlog)) + byBlog
    }

    fun ruleChanges(): Flow<Unit> = combine(q.allRules().asFlow(), q.ruleHiddenCounts().asFlow()) { _, _ -> }

    fun post(id: Long): ReaderPost? {
        val e = q.entryById(id).executeAsOneOrNull() ?: return null
        val feedTitle = q.feedById(e.feedId).executeAsOneOrNull()?.title.orEmpty()
        val content = q.contentById(id).executeAsOneOrNull().orEmpty()
        return ReaderPost(e.id, e.feedId, feedTitle, e.title, e.url, e.author, e.published, e.read != 0L,
            e.starred != 0L, content)
    }

    /** Phone-only mode keeps read and starred here alone, with nothing to send. */
    internal val phoneOnly: Boolean get() = value(KEY_MODE) == MODE_LOCAL

    /**
     * Changes read status here at once and queues it for Miniflux; the next sync sends it. In phone-only
     * mode it is only changed here.
     */
    fun setRead(entryId: Long, read: Boolean) {
        val local = phoneOnly
        db.transaction {
            val current = q.entryById(entryId).executeAsOneOrNull() ?: return@transaction
            val pending = q.outboxFor(entryId).executeAsOneOrNull()
            if ((current.read != 0L) == read && pending == null) return@transaction
            q.setRead(if (read) 1 else 0, entryId)
            if (!local) q.queueStatus(entryId, if (read) 1 else 0, now())
        }
    }

    /** The post after [entryId] in the list the reader was opened from, or null at the end of it. */
    fun nextPost(entryId: Long, origin: ReaderOrigin, postsPerBlog: Int = this.postsPerBlog): Long? = when (origin) {
        ReaderOrigin.Home -> {
            val order = home(postsPerBlog).filter { it.section != HomeSection.Older }
                .flatMap { blog -> blog.posts.map { it.id } }
            val at = order.indexOf(entryId)
            if (at < 0) null else order.getOrNull(at + 1)
        }
        is ReaderOrigin.Digest -> {
            val order = digestIssue(origin.weekStart).postIds
            val at = order.indexOf(entryId)
            if (at < 0) null else order.getOrNull(at + 1)
        }
        is ReaderOrigin.Blog -> {
            val e = q.entryById(entryId).executeAsOneOrNull()
            if (e == null || e.feedId != origin.feedId) null
            else q.nextInBlog(origin.feedId, e.published, e.id).executeAsOneOrNull()
        }
        ReaderOrigin.Everything -> {
            val e = q.entryById(entryId).executeAsOneOrNull()
            if (e == null) null else q.nextInEverything(e.published, e.id).executeAsOneOrNull()
        }
    }

    /** Stars or unstars here at once and queues the wanted state for Miniflux (not in phone-only mode). */
    fun setStarred(entryId: Long, starred: Boolean) {
        val local = phoneOnly
        db.transaction {
            val current = q.entryById(entryId).executeAsOneOrNull() ?: return@transaction
            val pending = q.starOutboxFor(entryId).executeAsOneOrNull()
            if ((current.starred != 0L) == starred && pending == null) return@transaction
            q.setStarred(if (starred) 1 else 0, entryId)
            if (!local) q.queueStar(entryId, if (starred) 1 else 0, now())
        }
    }

    /** Read and star changes still waiting to be sent. */
    fun pendingOutboxCount(): Int =
        q.pendingOutbox().executeAsList().size + q.pendingStars().executeAsList().size

    /** Where the reader left [entryId]'s feed version, or its full article when [full]. */
    fun position(entryId: Long, full: Boolean = false): Double? =
        q.positionFor(entryId, if (full) 1 else 0).executeAsOneOrNull()

    fun savePosition(entryId: Long, fraction: Double, full: Boolean = false) {
        q.savePosition(entryId, if (full) 1 else 0, fraction.coerceIn(0.0, 1.0), now())
    }

    /** When the reader last saved [entryId]'s scroll position in that version; null if never. */
    fun positionUpdated(entryId: Long, full: Boolean = false): Long? =
        q.positionUpdated(entryId, if (full) 1 else 0).executeAsOneOrNull()

    // Listening (M7 Part 3): where listening stopped, and the Listen next queue

    /** The last sentence played of [entryId], or null if it was never listened to. */
    fun listenPosition(entryId: Long): ListenPosition? =
        q.listenPositionFor(entryId).executeAsOneOrNull()?.let { ListenPosition(entryId, it.sentence.toInt(), it.full != 0L, it.at) }

    fun saveListenPosition(entryId: Long, sentence: Int, full: Boolean) {
        q.saveListenPosition(entryId, sentence.toLong(), if (full) 1 else 0, now())
    }

    /** The posts queued with Listen next, in the order they will play. */
    fun listenQueue(): List<QueuedPost> =
        q.listenQueue().executeAsList().map { QueuedPost(it.entryId, it.title, it.blogTitle.orEmpty()) }

    /** Adds [entryId] at the end of the queue; a post already queued keeps its place. */
    fun enqueue(entryId: Long) {
        val next = (q.maxQueuePosition().executeAsOneOrNull()?.MAX ?: -1L) + 1
        q.enqueue(entryId, next)
    }

    fun dequeue(entryId: Long) = q.dequeue(entryId)

    /** Moves the queued post at [from] to [to] (indexes in [listenQueue]'s order). */
    fun moveInQueue(from: Int, to: Int) {
        db.transaction {
            val ids = q.listenQueueIds().executeAsList().toMutableList()
            if (from !in ids.indices || to !in ids.indices || from == to) return@transaction
            ids.add(to, ids.removeAt(from))
            ids.forEachIndexed { i, id -> q.setQueuePosition(i.toLong(), id) }
        }
    }

    /** Takes the first queued post that is still on this device off the queue and returns it; null when none. */
    fun takeNextQueued(): Long? = db.transactionWithResult {
        for (id in q.listenQueueIds().executeAsList()) {
            q.dequeue(id)
            if (q.entryById(id).executeAsOneOrNull() != null) return@transactionWithResult id
        }
        null
    }

    /** The newest posts of Front and Shelf blogs, for Android Auto's list. */
    fun latestForListening(limit: Int): List<QueuedPost> =
        q.latestForListening(limit.toLong()).executeAsList().map { QueuedPost(it.id, it.title, it.blogTitle) }

    /** The full article fetched earlier for [entryId], if any. */
    fun fullArticle(entryId: Long): FullArticle? =
        q.fullContentFor(entryId) { content, showing -> FullArticle(content, showing != 0L) }.executeAsOneOrNull()

    /** Keeps a fetched full article, shown from now on. */
    fun saveFullArticle(entryId: Long, content: String) {
        db.transaction {
            q.saveFullContent(entryId, content, now(), 1, wordCount(content).toLong())
            SearchIndex.reindex(q, entryId)
        }
    }

    /**
     * A post's length in words: its feed text's or its stored full article's, whichever is longer, whether
     * or not the full article is showing. The longer, as a paywalled extraction can be shorter than the feed.
     */
    fun postLength(entryId: Long): Long = q.postLength(entryId).executeAsOneOrNull()?.length ?: 0

    /**
     * Once, after the update that stored full articles' word counts: counts the words of the full articles
     * stored before it, a few at a time with a pause between, so the screen keeps drawing.
     */
    suspend fun countFullArticleWordsOnce(batch: Long = 50) {
        if (value(KEY_FULL_WORDS_COUNTED) == "1") return
        var after = Long.MIN_VALUE
        while (true) {
            val rows = q.fullContentsToCount(after, batch).executeAsList()
            if (rows.isEmpty()) break
            db.transaction { for (row in rows) q.setFullContentWordCount(wordCount(row.content).toLong(), row.entryId) }
            after = rows.last().entryId
            yield()
        }
        putValue(KEY_FULL_WORDS_COUNTED, "1")
    }

    /** Which version the post was last read in, so it reopens in the same one. */
    fun setShowingFull(entryId: Long, showing: Boolean) {
        q.setShowingFull(if (showing) 1 else 0, entryId)
    }

    /** True when posts of [feedId] open in the full article. */
    fun alwaysFull(feedId: Long): Boolean = q.alwaysFullFor(feedId).executeAsOneOrNull() == 1L

    fun setAlwaysFull(feedId: Long, on: Boolean) {
        db.transaction {
            val before = q.feedSetting(feedId).executeAsOneOrNull()
            q.setAlwaysFull(feedId, if (on) 1 else 0, changeTime(now(), before?.changedAt), "")
        }
    }

    /**
     * Whether [entryId] opens in its full article: the version it was last read in, or else the blog's
     * "Always load full article" switch.
     */
    fun opensFull(entryId: Long, feedId: Long): Boolean = fullArticle(entryId)?.showing ?: alwaysFull(feedId)

    // Levels

    fun level(feedId: Long): Level = q.levelFor(feedId).executeAsOneOrNull()?.let { Level.fromCode(it.level) } ?: Level.Shelf

    /** Every blog with its level: Front in its dragged order, the others by when they last published. */
    fun levels(): List<LevelBlog> {
        val rows = q.feedsWithLevels().executeAsList()
        val front = rows.filter { it.level == Level.Front.code }.sortedWith(compareBy({ it.frontOrder }, { feedKey(it.feedUrl) }))
        return (front + rows.filter { it.level != Level.Front.code }).map {
            LevelBlog(it.id, it.title, Level.fromCode(it.level), it.lastPublished, it.byHand != 0L)
        }
    }

    /**
     * Puts [feedId] at [level]. By hand (the default) the blog is never suggested a move again, and any
     * waiting suggestion for it goes. A blog moved to Front goes to the end of Front, or to [frontIndex].
     */
    fun setLevel(feedId: Long, level: Level, byHand: Boolean = true, frontIndex: Int? = null) {
        db.transaction {
            val row = q.feedLevel(feedId).executeAsOneOrNull()
            val current = row?.let { Level.fromCode(it.level) } ?: Level.Shelf
            val wasByHand = row?.byHand == 1L
            val n = now()
            if (current != level || wasByHand != byHand) {
                val toFront = level == Level.Front && current != Level.Front
                q.setLevel(feedId, level.code, if (byHand) 1 else 0,
                    if (toFront) (q.maxFrontOrder().executeAsOne().maxOrder ?: -1L) + 1 else row?.frontOrder ?: 0L,
                    changeTime(n, row?.changedAt), "",
                    if (toFront) changeTime(n, row?.orderAt) else row?.orderAt ?: 0L, if (toFront) "" else row?.orderBy.orEmpty())
                if (current != level) q.logLevelChange(feedId, current.code, level.code, n, if (byHand) 0 else 1)
            }
            if (byHand) q.dropWaitingSuggestionsFor(feedId)
            if (level == Level.Front && frontIndex != null) moveInFront(feedId, frontIndex)
        }
    }

    /** Moves a Front blog to [index] in Front's order. */
    fun moveInFront(feedId: Long, index: Int) {
        db.transaction {
            val before = levels().filter { it.level == Level.Front }.map { it.feedId }
            val front = before.toMutableList()
            if (!front.remove(feedId)) return@transaction
            front.add(index.coerceIn(0, front.size), feedId)
            if (front == before) return@transaction
            // One time for all of Front: devices take the whole order of the later drag, never half of each
            val at = changeTime(now(), *front.map { q.feedLevel(it).executeAsOneOrNull()?.orderAt }.toTypedArray())
            front.forEachIndexed { i, id -> q.setFrontOrder(i.toLong(), at, "", id) }
        }
    }

    // Digest

    /** How often a Digest issue comes out: weekly (the default), every two weeks or monthly. */
    var digestPeriod: DigestPeriod
        get() = DigestPeriod.decode(value(KEY_DIGEST_PERIOD))
        set(v) = choose(SharedSetting.DigestPeriod, v.key)

    /**
     * The start of the current issue, in the phone's time zone: this week's Monday, every other Monday, or
     * the 1st of the month, by [digestPeriod]. (The "week" names below predate the choice of period.)
     */
    fun currentWeekStart(): Long = issueStartOf(now(), digestPeriod, zoneId)

    /** "8 to 14 Dec", "8 to 21 Dec" or "December 2026" for the issue starting at [weekStart]. */
    fun weekLabel(weekStart: Long): String = issueLabel(weekStart, digestPeriod, zoneId)

    /** The current issue first, then the [pastWeeks] issues before it, newest first; past ones may be empty. */
    fun digest(pastWeeks: Int = DIGEST_PAST_WEEKS): List<DigestIssue> {
        val period = digestPeriod
        val current = currentWeekStart()
        val starts = (0..pastWeeks).map { addIssues(current, -it, period, zoneId) }
        val end = addIssues(current, 1, period, zoneId)
        val rows = q.digestEntries(starts.last(), end).executeAsList()
        return starts.mapIndexed { i, start ->
            val weekEnd = if (i == 0) end else starts[i - 1]
            issue(start, weekEnd, rows.filter { it.published in start until weekEnd })
        }
    }

    /** One issue, for the reader's Next. */
    fun digestIssue(weekStart: Long): DigestIssue {
        val end = addIssues(weekStart, 1, digestPeriod, zoneId)
        return issue(weekStart, end, q.digestEntries(weekStart, end).executeAsList())
    }

    private fun issue(start: Long, end: Long, rows: List<io.github.reosam.rex.db.DigestEntries>): DigestIssue {
        // Rows come newest first, so blogs come in the order of their newest post that week
        val icons = if (rows.isEmpty()) emptyMap() else blogIcons()
        val blogs = rows.groupBy { it.feedId }.map { (feedId, posts) ->
            DigestBlog(feedId, posts.first().feedTitle, posts.map { DigestPost(it.id, it.title, it.published, it.read != 0L, it.length ?: 0) }, icons[feedId])
        }
        return DigestIssue(start, end, blogs)
    }

    /** Emits whenever posts or levels change, so Digest redraws. */
    fun digestChanges(): Flow<Unit> = homeChanges()

    // What Rex opened, for suggestions

    /** When Rex began recording opened posts: the clock for "in use for 30 days". Set on first call. */
    fun inUseSince(): Long = value(KEY_IN_USE_SINCE)?.toLongOrNull() ?: now().also { putValue(KEY_IN_USE_SINCE, it.toString()) }

    /** Records that the reader opened [entryId]; returns the event to update as the post is read. */
    fun recordOpen(entryId: Long): Long? {
        inUseSince()
        return db.transactionWithResult {
            val e = q.entryById(entryId).executeAsOneOrNull() ?: return@transactionWithResult null
            q.recordOpen(entryId, e.feedId, now())
            q.lastInsertedId().executeAsOne()
        }
    }

    /** The furthest point read (kept if [furthest] is less) and the time spent so far on a reader visit. */
    fun updateReadEvent(eventId: Long, furthest: Double, timeSpentMs: Long) {
        q.updateReadEvent(furthest.coerceIn(0.0, 1.0), timeSpentMs.coerceAtLeast(0), eventId)
    }

    fun readEvents(entryId: Long) = q.readEventsFor(entryId).executeAsList()

    // Suggestions

    private fun suggestion(row: io.github.reosam.rex.db.WaitingSuggestions) = LevelSuggestion(
        row.id, row.feedId, row.title, Level.fromCode(row.fromLevel), Level.fromCode(row.toLevel), row.createdAt, row.decidedAt,
    )

    /**
     * Brings the suggestions up to date and returns those waiting. Called when the Levels screen opens.
     *
     * Rules: nothing until Rex has been in use for 30 days; Shelf to Digest under 20% of posts opened,
     * Digest to Shelf over 60%, both only once 10 posts count; Quiet after a year without a post. Never for
     * a blog whose level was set by hand; at most one per blog in 30 days; a dismissed or undone move isn't
     * suggested again for 90 days. A waiting suggestion that no longer holds is withdrawn.
     */
    fun refreshSuggestions(): List<LevelSuggestion> {
        val n = now()
        val since = inUseSince()
        db.transaction {
            val ready = n - since >= SUGGEST_AFTER_IN_USE_MS
            val shares = if (!ready) emptyMap() else
                q.openedShare(since, n - SUGGEST_POST_MIN_AGE_MS).executeAsList().associateBy { it.feedId }
            for (row in q.feedsWithLevels().executeAsList()) {
                val level = Level.fromCode(row.level)
                val history = q.suggestionsFor(row.id).executeAsList()
                val share = shares[row.id]
                val target = when {
                    row.byHand != 0L -> null
                    ready -> suggestedLevel(level, row.lastPublished, share?.posts ?: 0, share?.opened ?: 0, n)
                    // Before 30 days of use only the year-without-a-post rule, which needs no history
                    else -> dormantSuggestion(level, row.lastPublished, n)
                }
                val waiting = history.firstOrNull { it.state == SuggestionState.WAITING }
                if (waiting != null) {
                    if (waiting.toLevel == target?.code && waiting.fromLevel == level.code) continue
                    q.decideSuggestion(SuggestionState.WITHDRAWN, n, waiting.id)
                }
                if (target == null) continue
                if (history.any { n - it.createdAt < SUGGEST_ONCE_PER_MS }) continue
                if (history.any {
                        (it.state == SuggestionState.DISMISSED || it.state == SuggestionState.UNDONE) &&
                            it.toLevel == target.code && n - (it.decidedAt ?: it.createdAt) < DISMISSED_SILENCE_MS
                    }) continue
                q.insertSuggestion(row.id, level.code, target.code, n)
            }
        }
        return waitingSuggestions()
    }

    fun waitingSuggestions(): List<LevelSuggestion> = q.waitingSuggestions().executeAsList().map(::suggestion)

    /** Accepted moves of the last 30 days, newest first, each with Undo. */
    fun acceptedMoves(): List<LevelSuggestion> = q.acceptedSince(now() - UNDO_FOR_MS).executeAsList().map {
        LevelSuggestion(it.id, it.feedId, it.title, Level.fromCode(it.fromLevel), Level.fromCode(it.toLevel), it.createdAt, it.decidedAt)
    }

    /** Makes the suggested move. A suggestion that no longer matches the blog's level is withdrawn instead. */
    fun acceptSuggestion(id: Long) {
        db.transaction {
            val s = q.suggestionById(id).executeAsOneOrNull() ?: return@transaction
            if (s.state != SuggestionState.WAITING) return@transaction
            if (level(s.feedId).code != s.fromLevel) {
                q.decideSuggestion(SuggestionState.WITHDRAWN, now(), id)
                return@transaction
            }
            setLevel(s.feedId, Level.fromCode(s.toLevel), byHand = false)
            q.decideSuggestion(SuggestionState.ACCEPTED, now(), id)
        }
    }

    fun dismissSuggestion(id: Long) {
        db.transaction {
            val s = q.suggestionById(id).executeAsOneOrNull() ?: return@transaction
            if (s.state == SuggestionState.WAITING) q.decideSuggestion(SuggestionState.DISMISSED, now(), id)
        }
    }

    /** Puts an accepted move back, within 30 days. The same move isn't suggested again for 90 days. */
    fun undoAccepted(id: Long) {
        db.transaction {
            val s = q.suggestionById(id).executeAsOneOrNull() ?: return@transaction
            if (s.state != SuggestionState.ACCEPTED || now() - (s.decidedAt ?: 0) > UNDO_FOR_MS) return@transaction
            if (level(s.feedId).code == s.toLevel) setLevel(s.feedId, Level.fromCode(s.fromLevel), byHand = false)
            q.decideSuggestion(SuggestionState.UNDONE, changeTime(now(), s.decidedAt), id)
        }
    }

    // Settings and bookkeeping kept in the database

    fun value(key: String): String? = q.getValue(key).executeAsOneOrNull()

    fun putValue(key: String, value: String) {
        q.putValue(key, value)
    }

    /** This device among those sharing its settings: a random id, made once and gone when Rex is emptied. */
    val deviceId: String
        get() = value(KEY_DEVICE_ID) ?: Random.nextLong().toULong().toString(16).padStart(16, '0').also { putValue(KEY_DEVICE_ID, it) }

    /** The user chose [stored] for [setting] here, now: the devices that share settings follow the latest choice. */
    private fun choose(setting: SharedSetting, stored: String) = db.transaction {
        val at = changeTime(now(), settingStamp(setting)?.at)
        putValue(setting.key, stored)
        putValue(setting.stampKey, "$at ")
    }

    /** When [setting] was chosen and by whom (empty: this device); time 0 when it was before Rex kept that, null when nobody has chosen. */
    internal fun settingStamp(setting: SharedSetting): Stamp? {
        if (value(setting.key) == null) return null
        val (at, by) = value(setting.stampKey)?.split(' ', limit = 2)?.takeIf { it.size == 2 } ?: return Stamp(0, "")
        return Stamp(at.toLongOrNull() ?: 0, by)
    }

    /** Takes over a choice made elsewhere, [written] as the file has it. False when this Rex doesn't know it, which leaves this device's. */
    internal fun putSetting(setting: SharedSetting, written: String, stamp: Stamp): Boolean {
        val stored = setting.stored(written) ?: return false
        putValue(setting.key, stored)
        putValue(setting.stampKey, "${stamp.at} ${stamp.by}")
        return true
    }

    /** What the settings file says of the choices in [SharedSetting]. */
    internal fun display() = SettingsFile.Display(theme = theme.key, postsPerBlog = postsPerBlog,
        newBlogLevel = levelName(newBlogLevel), digestPeriod = digestPeriod.key)

    var postsPerBlog: Int
        get() = value(KEY_POSTS_PER_BLOG)?.toIntOrNull()?.takeIf { it in 2..3 } ?: 2
        set(v) = choose(SharedSetting.PostsPerBlog, v.coerceIn(2, 3).toString())

    /** Why Home is empty: no blogs yet, every blog on Digest or Quiet, or blogs on Home with no posts yet. */
    fun emptyHomeReason(): EmptyHome {
        val feeds = q.allFeeds().executeAsList().filter { it.removed == 0L }
        if (feeds.isEmpty()) return EmptyHome.NoBlogs
        return if (feeds.all { level(it.id) == Level.Digest || level(it.id) == Level.Quiet }) EmptyHome.AllAway else EmptyHome.NoPostsYet
    }

    /** The level a newly subscribed blog starts on; Shelf unless changed. Not a choice made by hand. */
    var newBlogLevel: Level
        get() = value(KEY_NEW_BLOG_LEVEL)?.toLongOrNull()?.let { Level.fromCode(it) } ?: Level.Shelf
        set(v) = choose(SharedSetting.NewBlogLevel, v.code.toString())

    /**
     * The first screen's answer for new blogs. It has no time, and Shelf, which is there to begin with, isn't
     * kept at all: setting up another device never changes what was chosen in Settings on the first.
     */
    fun startNewBlogsOn(level: Level) {
        db.rexQueries.deleteValue(SharedSetting.NewBlogLevel.stampKey)
        if (level == Level.Shelf) db.rexQueries.deleteValue(KEY_NEW_BLOG_LEVEL) else putValue(KEY_NEW_BLOG_LEVEL, level.code.toString())
    }

    /** The reader's text size, typeface and line spacing, for every post. */
    var textOptions: TextOptions
        get() = TextOptions.decode(value(KEY_TEXT_OPTIONS))
        set(v) = putValue(KEY_TEXT_OPTIONS, v.encode())

    /** The theme for the app's screens, the reader and the system bars. */
    var theme: ThemeChoice
        get() = ThemeChoice.decode(value(KEY_THEME))
        set(v) = choose(SharedSetting.Theme, v.key)

    /** Settings → Listening: voice, speed and footnotes. */
    var listenSettings: io.github.reosam.rex.listen.ListenSettings
        get() = io.github.reosam.rex.listen.ListenSettings.decode(value(KEY_LISTENING))
        set(v) = putValue(KEY_LISTENING, v.encode())

    /** Settings → Listening → "Listen button": the reader's Listen button and the post menu's Listen next. Off unless turned on. */
    var listenButton: Boolean
        get() = value(KEY_LISTEN_BUTTON) == "1"
        set(v) = putValue(KEY_LISTEN_BUTTON, if (v) "1" else "0")

    /** The languages the reader has already said have no voice on this phone, so it says so once. */
    var voiceNotesSaid: Set<String>
        get() = value(KEY_VOICE_NOTES_SAID)?.split(',')?.filter { it.isNotEmpty() }?.toSet().orEmpty()
        set(v) = putValue(KEY_VOICE_NOTES_SAID, v.sorted().joinToString(","))

    /** Phone-only mode: fetch blogs on mobile data too. On unless turned off. */
    var fetchOnMobileData: Boolean
        get() = value(KEY_FETCH_ON_MOBILE_DATA) != "0"
        set(v) = putValue(KEY_FETCH_ON_MOBILE_DATA, if (v) "1" else "0")

    /**
     * Phone-only mode: why a blog's feed isn't being fetched, such as "Couldn't fetch since 12 Dec: the
     * site answered 404", or null while it works (and always with Miniflux).
     */
    fun fetchProblem(feedId: Long, zoneId: String? = null): String? {
        val f = q.localFeedById(feedId).executeAsOneOrNull() ?: return null
        val since = f.failingSince ?: return null
        val (_, m, d) = localDate(since, zoneId)
        return "Couldn't fetch since $d ${shortMonth(m)}: ${f.lastError ?: "unknown error"}"
    }

    val lastSyncEnd: Long? get() = value(KEY_LAST_SYNC_END)?.toLongOrNull()

    val lastSyncError: String? get() = value(KEY_LAST_SYNC_ERROR)?.takeIf { it.isNotEmpty() }

    /** Sign out: every local table emptied. */
    fun clearAll() {
        db.transaction {
            q.clearCategories(); q.clearFeeds(); q.clearIcons(); q.clearEntries(); q.clearContent()
            q.clearPositions(); q.clearOutbox(); q.clearStarOutbox(); q.clearValues()
            q.clearFullContent(); q.clearFeedSettings()
            q.clearLevels(); q.clearLevelChanges(); q.clearReadEvents(); q.clearSuggestions()
            q.clearLocalFeeds(); q.clearLocalEntries()
            q.clearTags(); q.clearSearch(); q.clearHidden(); q.clearDislikes(); q.clearRules(); q.clearRuleSuggestions(); q.clearRemoved()
            q.clearListenPositions(); q.clearListenQueue()
        }
    }

    companion object {
        const val KEY_DEVICE_ID = "deviceId"
        const val KEY_POSTS_PER_BLOG = "postsPerBlog"
        const val KEY_DIGEST_PERIOD = "digestPeriod"
        const val KEY_NEW_BLOG_LEVEL = "newBlogLevel"
        const val KEY_TEXT_OPTIONS = "textOptions"
        const val KEY_THEME = "theme"
        const val KEY_LISTENING = "listening"
        const val KEY_VOICE_NOTES_SAID = "voiceNotesSaid"
        const val KEY_LISTEN_BUTTON = "listenButton"
        const val KEY_SERVER_URL = "serverUrl"
        /** "local" in phone-only mode; absent with Miniflux (or before either is chosen). */
        const val KEY_MODE = "mode"
        const val MODE_LOCAL = "local"
        const val KEY_FETCH_ON_MOBILE_DATA = "fetchOnMobileData"
        const val KEY_USERNAME = "username"
        /** The address of a page shared with Rex before it was set up, kept until it is. */
        const val KEY_SHARED_ADDRESS = "sharedAddress"
        /** Unsubscribing with Miniflux: see [unsubscribing], [toDelete] and [notDeleted]. */
        const val KEY_UNSUBSCRIBING = "unsubscribing"
        const val KEY_TO_DELETE = "toDelete"
        const val KEY_NOT_DELETED = "notDeleted"
        const val KEY_LAST_SYNC_START = "lastSyncStart"
        const val KEY_LAST_SYNC_END = "lastSyncEnd"
        const val KEY_LAST_FULL_SYNC = "lastFullSync"
        const val KEY_LAST_SYNC_ERROR = "lastSyncError"
        const val KEY_IN_USE_SINCE = "inUseSince"
        const val KEY_TITLE_RULE_MATCHING = "titleRuleMatching"
        /** Raised when title-rule matching changes, so stored posts are matched again once. */
        const val TITLE_RULE_MATCHING = "3"
        const val KEY_TITLES_CLEANED = "titlesCleaned"
        const val KEY_FULL_WORDS_COUNTED = "fullWordsCounted"

        /** Past Digest issues kept on the Digest tab. */
        const val DIGEST_PAST_WEEKS = 12
    }
}

/** Where listening stopped in a post: script item [sentence] of the full article ([full]) or the feed's version, at [at]. */
data class ListenPosition(val entryId: Long, val sentence: Int, val full: Boolean, val at: Long)

/** A post in the Listen next queue, or in Android Auto's lists. */
data class QueuedPost(val entryId: Long, val title: String, val blogTitle: String)

/** Why Home has nothing to show. */
enum class EmptyHome { NoBlogs, AllAway, NoPostsYet }
