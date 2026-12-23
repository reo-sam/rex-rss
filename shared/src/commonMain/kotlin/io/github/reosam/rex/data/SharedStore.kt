package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase
import io.github.reosam.rex.db.RexQueries
import io.github.reosam.rex.local.LocalStore
import io.github.reosam.rex.local.stableHash

/** What taking in another device's changes did here: whether anything [changed], and whether some of it waits for a blog or a post this device doesn't have ([waiting]). */
internal data class Taken(val changed: Boolean = false, val waiting: Boolean = false)

/** The shared settings in this device's database (M8 Part 3): what it has of them, and taking in a merge. */
internal class SharedStore(private val db: RexDatabase, private val repo: RexRepository, private val now: () -> Long) {
    private val q get() = db.rexQueries

    /** The blogs followed here by [feedKey]; without Miniflux, those not fetched yet too. */
    private fun followed(): Map<String, Long> =
        if (repo.phoneOnly) q.localFeeds().executeAsList().associate { feedKey(it.feedUrl) to it.id }
        else q.allFeeds().executeAsList().filter { it.removed == 0L && it.feedUrl.isNotBlank() }.associate { feedKey(it.feedUrl) to it.id }

    /** Everything this device shares. Call inside a transaction, with [apply]. */
    fun own(): SharedSet {
        val me = repo.deviceId
        val out = SharedSet(me)
        fun stamp(at: Long, by: String) = Stamp(at, by.ifEmpty { me })

        // The blogs followed, which alone have levels to share; rules and answers can be older than a blog's removal
        val here = HashMap<Long, String>()
        if (repo.phoneOnly) {
            for (f in q.localFeeds().executeAsList()) {
                val key = feedKey(f.feedUrl)
                here[f.id] = key
                out.names[key] = FeedName(f.feedUrl, f.title)
                out.offer(SharedKey(SharedKind.Blog, key), SharedItem(stamp(f.addedAt, f.changedBy), SharedValue.Blog))
            }
        }
        val known = HashMap(here)
        for (f in q.allFeeds().executeAsList()) {
            val key = feedKey(f.feedUrl).ifEmpty { null } ?: continue
            if (f.id !in known) known[f.id] = key
            if (key !in out.names || f.removed == 0L && !repo.phoneOnly) out.names[key] = FeedName(f.feedUrl, f.title)
            if (repo.phoneOnly || f.removed != 0L) continue
            here[f.id] = key
            out.offer(SharedKey(SharedKind.Blog, key), SharedItem(stamp(f.addedAt, ""), SharedValue.Blog))
        }

        val levels = q.sharedLevels().executeAsList()
        for (l in levels) {
            val feed = here[l.feedId] ?: continue
            // Shelf that nobody chose is where a blog is with nothing said about it
            if (l.changedAt == 0L && l.byHand == 0L && l.level == Level.Shelf.code) continue
            out.offer(SharedKey(SharedKind.Level, feed), SharedItem(stamp(l.changedAt, l.changedBy), SharedValue.Level(Level.fromCode(l.level), l.byHand != 0L)))
        }
        for (l in levels) {
            val feed = here[l.feedId] ?: continue
            if (l.level != Level.Front.code && l.orderAt == 0L) continue
            out.offer(SharedKey(SharedKind.FrontOrder, feed), SharedItem(stamp(l.orderAt, l.orderBy), SharedValue.FrontOrder(l.frontOrder)))
        }
        for (s in q.sharedFeedSettings().executeAsList()) {
            val feed = here[s.feedId] ?: continue
            out.offer(SharedKey(SharedKind.AlwaysFull, feed), SharedItem(stamp(s.changedAt, s.changedBy), SharedValue.AlwaysFull(s.alwaysFull != 0L)))
        }
        for (r in q.allRules().executeAsList()) {
            val feed = if (r.feedId == null) "" else known[r.feedId] ?: continue
            val kind = RuleKind.fromCode(r.kind)
            out.offer(SharedKey(SharedKind.Rule, feed, ruleDetail(kind, r.value_)),
                SharedItem(stamp(r.changedAt, r.changedBy), SharedValue.Rule(kind, r.value_, r.createdAt, r.fromSuggestion != 0L)))
        }
        for (d in q.sharedDislikes().executeAsList()) {
            val feed = known[d.feedId] ?: continue
            if (d.url.isBlank()) continue
            out.offer(SharedKey(SharedKind.Dislike, feed, d.url), SharedItem(stamp(d.at, d.changedBy), SharedValue.Dislike))
        }
        for (s in q.sharedLevelAnswers().executeAsList()) {
            val feed = known[s.feedId] ?: continue
            out.offer(SharedKey(SharedKind.LevelAnswer, feed, s.createdAt.toString()), SharedItem(stamp(s.decidedAt ?: s.createdAt, s.changedBy),
                SharedValue.LevelAnswer(Level.fromCode(s.fromLevel), Level.fromCode(s.toLevel), s.createdAt, s.state)))
        }
        for (s in q.sharedRuleAnswers().executeAsList()) {
            val feed = known[s.feedId] ?: continue
            val kind = RuleKind.fromCode(s.kind)
            out.offer(SharedKey(SharedKind.RuleAnswer, feed, ruleDetail(kind, s.value_)), SharedItem(stamp(s.decidedAt ?: s.createdAt, s.changedBy),
                SharedValue.RuleAnswer(kind, s.value_, s.createdAt, s.state)))
        }
        for (s in SharedSetting.entries) {
            val chosen = repo.settingStamp(s) ?: continue
            out.offer(SharedKey(SharedKind.Setting, "", s.key), SharedItem(stamp(chosen.at, chosen.by), SharedValue.Setting(repo.display().of(s))))
        }
        for (r in q.removedItems().executeAsList()) {
            val kind = SharedKind.from(r.kind) ?: continue
            out.offer(SharedKey(kind, r.feed, r.detail), SharedItem(stamp(r.at, r.changedBy), null, r.movedTo))
        }
        return out
    }

    /** Whether anything shared changed since [own] gave the same answer, in a few characters. [waiting]: new posts count too, since one may be what a change waits for. */
    fun print(own: SharedSet, waiting: Boolean): String = stableHash(buildString {
        // What is shared, by number: a Rex that shares more than the one before it reads the files again
        append("2\n")
        for ((key, item) in own.items) {
            append(key.kind.key).append(' ').append(key.feed).append(' ').append(key.detail).append(' ')
            append(item.stamp.at).append(' ').append(item.stamp.by).append(if (item.value == null) " -\n" else "\n")
        }
        if (waiting) append(q.maxEntryId().executeAsOne().maxId)
    })

    /**
     * Brings the database in line with [merged], a merge that [own] went into. Takes in everything later than what
     * is here, but for blogs and posts this device doesn't have (which the file keeps) and, with Miniflux, for
     * subscriptions, which are the server's. Call inside the transaction [own] was read in.
     */
    fun apply(own: SharedSet, merged: SharedSet): Taken {
        // Removals kept long enough
        for ((key, item) in own.items) if (item.value == null && key !in merged.items) q.deleteRemoved(key.kind.key, key.feed, key.detail)

        val news = merged.items.entries.filter { (key, item) -> own.items[key].let { it == null || it.stamp < item.stamp } }
            .sortedBy { it.key.kind.ordinal }
        if (news.isEmpty()) return Taken()
        val here = HashMap(followed())
        var changed = false
        var waiting = false
        val added = mutableListOf<Long>()
        if (repo.phoneOnly) changed = follow(news.map { it.key to it.value }, merged, here)
        for ((key, item) in news) {
            val (at, by) = item.stamp
            val value = item.value
            val id = here[key.feed]
            if (value == null) {
                if (remove(key, id, at)) changed = true
                q.putRemoved(key.kind.key, key.feed, key.detail, at, by, item.movedTo)
                continue
            }
            if (value is SharedValue.Blog) {
                if (!repo.phoneOnly) continue
                val name = merged.names[key.feed] ?: continue
                if (id == null) {
                    if (!name.feedUrl.startsWith("http", ignoreCase = true)) continue
                    val new = LocalStore(db, now).subscribe(name.feedUrl, name.title.ifBlank { name.feedUrl })
                    here[key.feed] = new
                    added += new
                    changed = true
                }
                q.setLocalFeedAdded(at, by, here.getValue(key.feed))
                q.deleteRemoved(key.kind.key, key.feed, key.detail)
                continue
            }
            if (id == null && key.feed.isNotEmpty()) {
                waiting = true
                continue
            }
            val done = when (value) {
                is SharedValue.Blog -> false
                is SharedValue.Level -> level(id!!, value, item.stamp)
                is SharedValue.FrontOrder -> frontOrder(id!!, value, item.stamp)
                is SharedValue.AlwaysFull -> {
                    val before = repo.alwaysFull(id!!)
                    q.setAlwaysFull(id, if (value.on) 1 else 0, at, by)
                    before != value.on
                }
                is SharedValue.Rule -> rule(id, key, value, item.stamp)
                is SharedValue.Dislike -> {
                    val entry = q.entryIdByUrl(id!!, key.detail).executeAsOneOrNull()
                    if (entry == null) {
                        waiting = true
                        continue
                    }
                    val new = q.isDisliked(entry).executeAsOne() == 0L
                    q.addDislike(entry, at, by)
                    new
                }
                is SharedValue.LevelAnswer -> levelAnswer(id!!, value, item.stamp)
                is SharedValue.RuleAnswer -> ruleAnswer(id!!, value, item.stamp)
                is SharedValue.Setting -> {
                    val setting = SharedSetting.entries.firstOrNull { it.key == key.detail } ?: continue
                    val before = repo.display().of(setting)
                    repo.putSetting(setting, value.value, item.stamp) && before != value.value
                }
            }
            if (done) changed = true
            q.deleteRemoved(key.kind.key, key.feed, key.detail)
        }
        // A blog with no level in the file is on Shelf there, and starts on Shelf here whatever new blogs start on
        for (id in added) if (q.feedLevel(id).executeAsOneOrNull() == null) q.setLevel(id, Level.Shelf.code, 0, 0, 0, "", 0, "")
        return Taken(changed, waiting)
    }

    /** Blogs whose feed moved to another address: this device's keeps its posts and moves too. */
    private fun follow(news: List<Pair<SharedKey, SharedItem>>, merged: SharedSet, here: HashMap<String, Long>): Boolean {
        var changed = false
        for ((key, item) in news) {
            if (key.kind != SharedKind.Blog || item.value != null) continue
            val to = item.movedTo ?: continue
            val id = here[key.feed] ?: continue
            val there = SharedKey(SharedKind.Blog, feedKey(to))
            if (there.feed in here || merged.items[there]?.value == null || q.localFeedByUrl(to).executeAsOneOrNull() != null) continue
            q.moveLocalFeed(to, id)
            here.remove(key.feed)
            here[there.feed] = id
            changed = true
        }
        return changed
    }

    private fun remove(key: SharedKey, feedId: Long?, at: Long): Boolean = when (key.kind) {
        SharedKind.Blog -> if (feedId != null && repo.phoneOnly) {
            // As Unsubscribe does: hidden now, its posts deleted at the next sync
            q.setLocalFeedRemoved(minOf(at, now()), feedId)
            q.setFeedRemoved(1, feedId)
            true
        } else false
        SharedKind.Rule -> {
            val same = RuleEngine.rules(q).filter { q.feedKeyOf(it.feedId) == key.feed && ruleDetail(it.kind, it.value) == key.detail }
            same.forEach { q.unhideRule(it.id); q.deleteRule(it.id) }
            same.isNotEmpty()
        }
        SharedKind.Dislike -> if (feedId == null) false else {
            val had = q.entryIdByUrl(feedId, key.detail).executeAsOneOrNull()?.let { q.isDisliked(it).executeAsOne() > 0 } ?: false
            q.removeDislikesOf(feedId, key.detail)
            had
        }
        // Nothing removes these
        else -> false
    }

    private fun level(id: Long, value: SharedValue.Level, stamp: Stamp): Boolean {
        val row = q.feedLevel(id).executeAsOneOrNull()
        val before = Level.fromCode(row?.level ?: Level.Shelf.code)
        q.setLevel(id, value.level.code, if (value.byHand) 1 else 0, row?.frontOrder ?: 0, stamp.at, stamp.by, row?.orderAt ?: 0, row?.orderBy.orEmpty())
        if (before != value.level) q.logLevelChange(id, before.code, value.level.code, now(), if (value.byHand) 0 else 1)
        if (value.byHand) q.dropWaitingSuggestionsFor(id)
        return before != value.level || (row?.byHand == 1L) != value.byHand
    }

    private fun frontOrder(id: Long, value: SharedValue.FrontOrder, stamp: Stamp): Boolean {
        val row = q.feedLevel(id).executeAsOneOrNull()
        if (row == null) q.setLevel(id, Level.Shelf.code, 0, value.index, 0, "", stamp.at, stamp.by)
        else q.setFrontOrder(value.index, stamp.at, stamp.by, id)
        return row?.level == Level.Front.code && row.frontOrder != value.index
    }

    private fun rule(id: Long?, key: SharedKey, value: SharedValue.Rule, stamp: Stamp): Boolean {
        val mine = RuleEngine.rules(q).firstOrNull { it.feedId == id && ruleDetail(it.kind, it.value) == key.detail }
        if (mine != null) {
            q.setRuleChanged(stamp.at, stamp.by, mine.id)
            return false
        }
        RuleEngine.insert(db, id, value.kind, value.value, value.createdAt, value.fromSuggestion, stamp)
        return true
    }

    private fun levelAnswer(id: Long, value: SharedValue.LevelAnswer, stamp: Stamp): Boolean {
        if (q.suggestionExists(id, value.createdAt).executeAsOne() == 0L) {
            q.importSuggestion(id, value.from.code, value.to.code, value.createdAt, value.state, stamp.at, stamp.by)
        } else {
            q.takeLevelAnswer(value.from.code, value.to.code, value.state, stamp.at, stamp.by, id, value.createdAt)
        }
        // The same move, waiting here, has had its answer
        q.dropWaitingSuggestionsTo(id, value.to.code)
        return true
    }

    private fun ruleAnswer(id: Long, value: SharedValue.RuleAnswer, stamp: Stamp): Boolean {
        val same = q.ruleSuggestionsOf(id).executeAsList()
            .firstOrNull { ruleDetail(RuleKind.fromCode(it.kind), it.value_) == ruleDetail(value.kind, value.value) }
        if (same == null) q.importRuleSuggestion(id, value.kind.code, value.value, value.createdAt, value.state, stamp.at, stamp.by)
        else q.takeRuleAnswer(value.state, stamp.at, stamp.by, same.id)
        return true
    }
}

/** The [feedKey] of blog [feedId], empty for every blog (null); null when the blog isn't known. */
internal fun RexQueries.feedKeyOf(feedId: Long?): String? {
    if (feedId == null) return ""
    val url = localFeedById(feedId).executeAsOneOrNull()?.feedUrl ?: feedById(feedId).executeAsOneOrNull()?.feedUrl ?: return null
    return feedKey(url).ifEmpty { null }
}

/** When [detail] of [kind] was removed from blog [feedId], if that is remembered. */
internal fun RexQueries.removedAt(kind: SharedKind, feed: String, detail: String = ""): Long? =
    removedItem(kind.key, feed, detail).executeAsOneOrNull()

/** Remembers that this device removed something, so it goes from the others too. */
internal fun RexQueries.rememberRemoved(kind: SharedKind, feed: String, detail: String, at: Long, movedTo: String? = null) =
    putRemoved(kind.key, feed, detail, at, "", movedTo)

internal fun RexQueries.forgetRemoved(kind: SharedKind, feed: String, detail: String = "") = deleteRemoved(kind.key, feed, detail)
