package io.github.reosam.rex.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The merge of what devices share (M8 Part 3), on its own: no database, no files. */
class SharedMergeTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L
    private val level = SharedKey(SharedKind.Level, "a.example/feed")
    private val rule = SharedKey(SharedKind.Rule, "", "title:open thread")
    private val blog = SharedKey(SharedKind.Blog, "a.example/feed")

    private fun at(time: Long, by: String, value: SharedValue?) = SharedItem(Stamp(time, by), value)
    private fun on(level: Level) = SharedValue.Level(level, byHand = true)
    private val openThread = SharedValue.Rule(RuleKind.TitleContains, "Open Thread", now, false)

    private fun set(device: String, vararg items: Pair<SharedKey, SharedItem>) =
        SharedSet(device).apply { items.forEach { (k, i) -> offer(k, i) } }

    /** Both devices merge the other's file; they must end with the same. */
    private fun both(a: SharedSet, b: SharedSet): SharedSet {
        val atA = mergeShared(a, listOf(b), now)
        val atB = mergeShared(b, listOf(a), now)
        assertEquals(atA.items.toMap(), atB.items.toMap())
        return atA
    }

    @Test
    fun theLaterChangeWinsWhicheverDeviceReadsTheOthers() {
        val merged = both(set("a", level to at(now - 5, "a", on(Level.Front))), set("b", level to at(now - 2, "b", on(Level.Quiet))))
        assertEquals(on(Level.Quiet), merged.items.getValue(level).value)
    }

    @Test
    fun equalTimesGoToTheLargerDeviceId() {
        val merged = both(set("a", level to at(now, "a", on(Level.Front))), set("b", level to at(now, "b", on(Level.Quiet))))
        assertEquals(on(Level.Quiet), merged.items.getValue(level).value)
    }

    @Test
    fun aRemovalSpreadsAndALaterAdditionBringsItBack() {
        val has = set("a", rule to at(now - 10, "a", openThread))
        val removed = both(has, set("b", rule to at(now - 5, "b", null)))
        assertNull(removed.items.getValue(rule).value)
        val again = both(removed, set("b", rule to at(now - 1, "b", openThread)))
        assertEquals(openThread, again.items.getValue(rule).value)
    }

    @Test
    fun aRemovalIsKept90DaysAndLongerWhileItStillHoldsSomethingBack() {
        fun removed(age: Long) = set("a", rule to at(now - age, "a", null))
        assertTrue(rule in mergeShared(removed(90 * day), emptyList(), now).items)
        assertFalse(rule in mergeShared(removed(90 * day + 1), emptyList(), now).items)
        assertFalse(rule in mergeShared(removed(100 * day), listOf(removed(120 * day)), now).items)
        // An old conflicted copy left in the folder still has the rule: dropping the removal would bring it back
        val old = set("b", rule to at(now - 200 * day, "b", openThread))
        assertNull(mergeShared(removed(100 * day), listOf(old), now).items.getValue(rule).value)
        // A blog unsubscribed on a phone alone, and still on another device's Miniflux
        val server = SharedSet("m").apply {
            offer(blog, at(0, "m", SharedValue.Blog))
            offer(blog, at(now - 100 * day, "a", null))
        }
        assertNull(mergeShared(server, emptyList(), now).items.getValue(blog).value)
    }

    @Test
    fun whatThisDeviceWroteAndHasNoMoreIsntSaidAgainButOthersIs() {
        val file = set("a", level to at(now - 5, "a", on(Level.Front)), rule to at(now - 5, "b", openThread))
        val merged = mergeShared(set("a"), listOf(file), now)
        assertEquals(setOf(rule), merged.items.keys)
        assertFalse(merged.addsTo(file), "and that alone is no reason to write")
        // The other device keeps it
        assertEquals(setOf(level, rule), mergeShared(set("c", level to at(now - 5, "a", on(Level.Front))), listOf(file), now).items.keys)
    }

    @Test
    fun aFileIsWrittenOnlyForSomethingItLacks() {
        val file = set("b", level to at(5, "b", on(Level.Front)))
        assertFalse(mergeShared(set("a"), listOf(file), now).addsTo(file))
        assertFalse(mergeShared(set("a", level to at(4, "a", on(Level.Quiet))), listOf(file), now).addsTo(file))
        assertTrue(mergeShared(set("a", level to at(6, "a", on(Level.Quiet))), listOf(file), now).addsTo(file))
        assertTrue(mergeShared(set("a", rule to at(1, "a", null)), listOf(file), 2).addsTo(file))
    }

    @Test
    fun aChangeHereIsAlwaysLaterThanWhatItChanges() {
        assertEquals(now, changeTime(now))
        assertEquals(now, changeTime(now, null, now - 10))
        // The other device's clock is an hour ahead: what is changed here now must not lose to it
        assertEquals(now + 3_600_001, changeTime(now, now + 3_600_000))
    }

    @Test
    fun onlyTheSharedFileAndItsConflictedCopiesCount() {
        for (name in listOf("rex-settings.json", "rex-settings-PC-NAME.json", "rex-settings (1).json",
            "rex-settings.sync-conflict-20261223-101010-ABCDEFG.json", "rex-settings (conflicted copy 2026-12-23 101010).json")) {
            assertTrue(WeeklyCopy.isSharedFile(name), name)
        }
        for (name in listOf("rex-settings-previous.json", "rex-settings-previous-PC-NAME.json", "rex-settings-2026-12-16.json",
            "rex-settings-2026-12-16 (1).json", "rex-settings.json.new", "settings.json", "rex-subscriptions-2026-12-17.opml")) {
            assertFalse(WeeklyCopy.isSharedFile(name), name)
        }
    }

    @Test
    fun theAgeOfTheLastSharingIsSaidInWords() {
        fun said(age: Long) = agoInWords(now, now - age)
        assertEquals("just now", said(59_000))
        assertEquals("just now", said(-5_000), "a clock set back")
        assertEquals("1 minute ago", said(60_000))
        assertEquals("2 minutes ago", said(179_000))
        assertEquals("1 hour ago", said(3_600_000))
        assertEquals("23 hours ago", said(day - 1))
        assertEquals("3 days ago", said(3 * day + 5))
    }
}
