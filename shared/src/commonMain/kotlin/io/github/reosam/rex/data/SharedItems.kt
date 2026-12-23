package io.github.reosam.rex.data

import io.github.reosam.rex.ui.ThemeChoice

/*
 * Levels and rules shared between devices (M8 Part 3): what is shared, as one map from a thing two devices can
 * both change to its latest state, and the merge. The later change of each thing wins, so devices that have seen
 * the same changes hold the same map, in whatever order they saw them.
 */

/** When something last changed (this device's clock, in milliseconds) and the id of the device that changed it. */
internal data class Stamp(val at: Long, val by: String) : Comparable<Stamp> {
    /** The later time wins; equal times go to the larger device id, so every device reaches the same answer. */
    override fun compareTo(other: Stamp): Int = if (at != other.at) at.compareTo(other.at) else by.compareTo(other.by)
}

/** In the order they are taken in: a blog before its level, a level before its place on Front. */
internal enum class SharedKind(val key: String) {
    /** A subscription; only a device without Miniflux takes these in. */
    Blog("blog"),
    Level("level"),
    FrontOrder("order"),
    AlwaysFull("full"),
    Rule("rule"),
    Dislike("dislike"),
    LevelAnswer("levelAnswer"),
    RuleAnswer("ruleAnswer"),
    /** One of [SharedSetting]; the key's detail says which. */
    Setting("setting");

    companion object {
        fun from(key: String): SharedKind? = entries.firstOrNull { it.key == key }
    }
}

/**
 * The choices in Settings that devices share; font, text size, line spacing and Listening's stay each device's
 * own. [key] is the choice's name in the database and in [SettingsFile.Display.changed].
 */
enum class SharedSetting(val key: String) {
    Theme(RexRepository.KEY_THEME),
    PostsPerBlog(RexRepository.KEY_POSTS_PER_BLOG),
    /** Where blogs added from now on start; the blogs followed already stay where they are. */
    NewBlogLevel(RexRepository.KEY_NEW_BLOG_LEVEL),
    DigestPeriod(RexRepository.KEY_DIGEST_PERIOD);

    /** Where the database keeps when it was chosen and by which device, as "time device"; absent when that isn't known. */
    internal val stampKey get() = "$key.at"

    /** What the database holds for [written], the choice as the file has it; null for one this Rex doesn't know. */
    internal fun stored(written: String): String? = when (this) {
        Theme -> ThemeChoice.entries.firstOrNull { it.key == written }?.key
        PostsPerBlog -> written.takeIf { it == "2" || it == "3" }
        NewBlogLevel -> levelFrom(written)?.code?.toString()
        DigestPeriod -> io.github.reosam.rex.data.DigestPeriod.entries.firstOrNull { it.key == written }?.key
    }
}

/** What an item is about: [feed] is the blog's [feedKey] (empty for a rule for every blog, or a setting), [detail] tells apart the rules or posts of one blog. */
internal data class SharedKey(val kind: SharedKind, val feed: String, val detail: String = "")

internal sealed interface SharedValue {
    data object Blog : SharedValue
    data class Level(val level: io.github.reosam.rex.data.Level, val byHand: Boolean) : SharedValue
    data class FrontOrder(val index: Long) : SharedValue
    data class AlwaysFull(val on: Boolean) : SharedValue
    data class Rule(val kind: RuleKind, val value: String, val createdAt: Long, val fromSuggestion: Boolean) : SharedValue
    data object Dislike : SharedValue
    data class LevelAnswer(val from: io.github.reosam.rex.data.Level, val to: io.github.reosam.rex.data.Level, val createdAt: Long, val state: Long) : SharedValue
    data class RuleAnswer(val kind: RuleKind, val value: String, val createdAt: Long, val state: Long) : SharedValue

    /** [value] as the file writes it, which may be one only a newer Rex knows. */
    data class Setting(val value: String) : SharedValue
}

/** [value] null: removed. [movedTo]: the new address of a blog whose feed moved, which looks like a removal and a new blog. */
internal data class SharedItem(val stamp: Stamp, val value: SharedValue?, val movedTo: String? = null)

/** A blog as people write it, for a [feedKey]. */
internal data class FeedName(val feedUrl: String, val title: String)

/** Everything shared, as [device] has it or as a file it wrote holds it. */
internal class SharedSet(val device: String) {
    val items = LinkedHashMap<SharedKey, SharedItem>()
    val names = LinkedHashMap<String, FeedName>()

    /** What a removal in [items] holds back: without that removal, it would be back. */
    val heldBack = HashSet<SharedKey>()

    /** Takes [item] if nothing later is known about [key]. */
    fun offer(key: SharedKey, item: SharedItem) {
        val have = items[key]
        if (have != null && (have.value == null) != (item.value == null)) heldBack += key
        if (have == null || item.stamp > have.stamp) items[key] = item
    }

    /** Whether this holds something [other] lacks or has an earlier state of. */
    fun addsTo(other: SharedSet): Boolean = items.any { (key, item) ->
        val theirs = other.items[key]
        theirs == null || theirs.stamp < item.stamp
    }
}

/** How long a removal is kept: a device that hasn't met the others for longer can bring back what they removed. */
internal const val REMOVED_KEPT_MS = 90L * 24 * 60 * 60 * 1000

/**
 * [own], what this device has, together with [files], what the files in the folder hold. A removal older than
 * [REMOVED_KEPT_MS] goes, unless something here would come back without it (a blog another device still has on
 * its Miniflux, or an old conflicted copy left in the folder).
 */
internal fun mergeShared(own: SharedSet, files: List<SharedSet>, now: Long): SharedSet {
    val out = SharedSet(own.device)
    out.items += own.items
    out.names += own.names
    out.heldBack += own.heldBack
    for (file in files) {
        for ((key, name) in file.names) if (key !in out.names) out.names[key] = name
        for ((key, item) in file.items) {
            // This device wrote it and has it no more, though nobody removed it: its blog is gone from Miniflux, or
            // its post from this device. It isn't said again; a device that took it in still has it and will
            if (item.value != null && item.stamp.by == own.device && key !in own.items) continue
            out.offer(key, item)
        }
    }
    val old = out.items.filter { (key, item) -> item.value == null && now - item.stamp.at > REMOVED_KEPT_MS && key !in out.heldBack }
    old.keys.forEach { out.items.remove(it) }
    return out
}

/**
 * The time to give a change made here now: later than the times [before] of what it changes, so a clock that is
 * behind another device's never lets the older setting win.
 */
internal fun changeTime(now: Long, vararg before: Long?): Long = maxOf(now, (before.filterNotNull().maxOrNull() ?: Long.MIN_VALUE / 2) + 1)

/** Which rule, for matching between devices: its kind and its value, whatever the case. */
internal fun ruleDetail(kind: RuleKind, value: String): String = "${RULE_KINDS.getValue(kind)}:${value.trim().lowercase()}"

// Between the settings file and the map

/** What the file shares, or null when it was written by a Rex that kept no times (before M8 Part 3). */
internal fun SettingsFile.shared(): SharedSet? {
    if (device.isEmpty()) return null
    val out = SharedSet(device)
    fun named(url: String?, title: String): String? {
        if (url == null) return ""
        val key = feedKey(url).ifEmpty { return null }
        val have = out.names[key]
        if (have == null || have.title.isEmpty()) out.names[key] = FeedName(url, title)
        return key
    }
    for (s in subscriptions) named(s.feedUrl, s.title)?.let { out.offer(SharedKey(SharedKind.Blog, it), SharedItem(Stamp(s.at ?: 0, s.by), SharedValue.Blog)) }
    for (b in blogs) {
        val feed = named(b.feedUrl, b.title) ?: continue
        val level = levelFrom(b.level)
        if (b.levelAt != null && level != null) {
            out.offer(SharedKey(SharedKind.Level, feed), SharedItem(Stamp(b.levelAt, b.levelBy), SharedValue.Level(level, b.setByHand)))
        }
        if (b.orderAt != null) out.offer(SharedKey(SharedKind.FrontOrder, feed), SharedItem(Stamp(b.orderAt, b.orderBy), SharedValue.FrontOrder(b.frontOrder)))
        if (b.fullAt != null) out.offer(SharedKey(SharedKind.AlwaysFull, feed), SharedItem(Stamp(b.fullAt, b.fullBy), SharedValue.AlwaysFull(b.alwaysFullArticle)))
    }
    for (r in rules) {
        val feed = named(r.feedUrl, r.blog) ?: continue
        val kind = ruleKindFrom(r.kind) ?: continue
        if (!validRule(kind, r.value)) continue
        out.offer(SharedKey(SharedKind.Rule, feed, ruleDetail(kind, r.value)),
            SharedItem(Stamp(r.at ?: r.createdAt, r.by), SharedValue.Rule(kind, r.value.trim(), r.createdAt, r.fromSuggestion)))
    }
    for (d in dislikes) {
        val feed = named(d.feedUrl, "") ?: continue
        out.offer(SharedKey(SharedKind.Dislike, feed, d.postUrl), SharedItem(Stamp(d.at, d.by), SharedValue.Dislike))
    }
    for (s in suggestions) {
        val feed = named(s.feedUrl, "") ?: continue
        val state = stateFrom(s.state) ?: continue
        val from = levelFrom(s.from) ?: continue
        val to = levelFrom(s.to) ?: continue
        out.offer(SharedKey(SharedKind.LevelAnswer, feed, s.createdAt.toString()),
            SharedItem(Stamp(s.decidedAt ?: s.createdAt, s.by), SharedValue.LevelAnswer(from, to, s.createdAt, state)))
    }
    for (s in ruleSuggestions) {
        val feed = named(s.feedUrl, "") ?: continue
        val kind = ruleKindFrom(s.kind) ?: continue
        val state = ruleStateFrom(s.state) ?: continue
        out.offer(SharedKey(SharedKind.RuleAnswer, feed, ruleDetail(kind, s.value)),
            SharedItem(Stamp(s.decidedAt ?: s.createdAt, s.by), SharedValue.RuleAnswer(kind, s.value, s.createdAt, state)))
    }
    for (s in SharedSetting.entries) {
        val changed = display.changed[s.key] ?: continue
        out.offer(SharedKey(SharedKind.Setting, "", s.key), SharedItem(Stamp(changed.at, changed.by), SharedValue.Setting(display.of(s))))
    }
    for (r in removed) {
        val kind = SharedKind.from(r.kind) ?: continue
        out.offer(SharedKey(kind, r.feed, r.detail), SharedItem(Stamp(r.at, r.by), null, r.movedTo))
    }
    return out
}

/** This file with the shared settings of [set] in place of its own. */
internal fun SettingsFile.withShared(set: SharedSet): SettingsFile {
    val subscriptions = mutableListOf<SettingsFile.Subscription>()
    val blogs = LinkedHashMap<String, SettingsFile.Blog>()
    val rules = mutableListOf<SettingsFile.FileRule>()
    val dislikes = mutableListOf<SettingsFile.FileDislike>()
    val levelAnswers = mutableListOf<SettingsFile.Suggestion>()
    val ruleAnswers = mutableListOf<SettingsFile.FileRuleSuggestion>()
    val removed = mutableListOf<SettingsFile.FileRemoved>()
    var display = display
    for ((key, item) in set.items) {
        val (at, by) = item.stamp
        val value = item.value
        if (value == null) {
            removed += SettingsFile.FileRemoved(key.kind.key, key.feed, key.detail, at, by, item.movedTo)
            continue
        }
        val name = set.names[key.feed]
        val url = name?.feedUrl ?: key.feed
        val title = name?.title.orEmpty()
        fun blog(change: SettingsFile.Blog.() -> SettingsFile.Blog) {
            blogs[key.feed] = (blogs[key.feed] ?: SettingsFile.Blog(url, title)).change()
        }
        when (value) {
            is SharedValue.Blog -> subscriptions += SettingsFile.Subscription(url, title, at, by)
            is SharedValue.Level -> blog { copy(level = levelName(value.level), setByHand = value.byHand, levelAt = at, levelBy = by) }
            is SharedValue.FrontOrder -> blog { copy(frontOrder = value.index, orderAt = at, orderBy = by) }
            is SharedValue.AlwaysFull -> blog { copy(alwaysFullArticle = value.on, fullAt = at, fullBy = by) }
            is SharedValue.Rule -> rules += SettingsFile.FileRule(if (key.feed.isEmpty()) null else url, title,
                RULE_KINDS.getValue(value.kind), value.value, value.createdAt, value.fromSuggestion, at, by)
            is SharedValue.Dislike -> dislikes += SettingsFile.FileDislike(url, key.detail, at, by)
            is SharedValue.LevelAnswer -> levelAnswers += SettingsFile.Suggestion(url, levelName(value.from), levelName(value.to),
                value.createdAt, STATE_NAMES.getValue(value.state), at, by)
            is SharedValue.RuleAnswer -> ruleAnswers += SettingsFile.FileRuleSuggestion(url, RULE_KINDS.getValue(value.kind),
                value.value, value.createdAt, RULE_SUGGESTION_STATES.getValue(value.state), at, by)
            is SharedValue.Setting -> display = display.with(key.detail, value.value, SettingsFile.Changed(at, by))
        }
    }
    return copy(device = set.device, display = display, subscriptions = subscriptions, blogs = blogs.values.toList(), suggestions = levelAnswers,
        rules = rules, dislikes = dislikes, ruleSuggestions = ruleAnswers, removed = removed)
}

/** The choice of [setting] as the file writes it. */
internal fun SettingsFile.Display.of(setting: SharedSetting): String = when (setting) {
    SharedSetting.Theme -> theme
    SharedSetting.PostsPerBlog -> postsPerBlog.toString()
    SharedSetting.NewBlogLevel -> newBlogLevel
    SharedSetting.DigestPeriod -> digestPeriod
}

private fun SettingsFile.Display.with(key: String, value: String, change: SettingsFile.Changed): SettingsFile.Display {
    val to = when (SharedSetting.entries.firstOrNull { it.key == key } ?: return this) {
        SharedSetting.Theme -> copy(theme = value)
        SharedSetting.PostsPerBlog -> copy(postsPerBlog = value.toIntOrNull() ?: return this)
        SharedSetting.NewBlogLevel -> copy(newBlogLevel = value)
        SharedSetting.DigestPeriod -> copy(digestPeriod = value)
    }
    return to.copy(changed = to.changed + (key to change))
}
