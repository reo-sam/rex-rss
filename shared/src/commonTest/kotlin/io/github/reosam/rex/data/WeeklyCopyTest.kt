package io.github.reosam.rex.data

import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.MemoryFolders
import io.github.reosam.rex.data.WeeklyCopy.Companion.FILE_NAME
import io.github.reosam.rex.data.WeeklyCopy.Companion.PREVIOUS_NAME
import io.github.reosam.rex.testApp
import io.github.reosam.rex.ui.ThemeChoice
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Settings → "Keep a weekly copy" (M8 Part 2): what is written, when, and what is said when it can't be. */
class WeeklyCopyTest {
    private val day = 86_400_000L
    private var now = 1_800_000_000_000L
    private val folders = MemoryFolders()
    private val rex = testApp(now = { now }, folders = folders)
    private val copy = rex.weeklyCopy
    private fun file(name: String, folder: String = "a") = folders.files[folder]?.get(name)

    @Test
    fun itIsOffUntilSwitchedOnAndTheFirstCopyIsWrittenAtOnce() = runBlocking {
        assertNull(copy.state.value)
        assertFalse(copy.writeIfDue())
        assertFalse(copy.write())
        assertEquals(0, folders.writes)

        assertTrue(copy.start("a", "Rex"))
        assertEquals(CopyState("a", "Rex", last = now, failed = false), copy.state.value)
        assertNull(file(PREVIOUS_NAME), "nothing came before the first")
    }

    @Test
    fun theFileIsWhatExportWritesWithoutTheKey() = runBlocking {
        rex.signIn("http://100.64.0.1", GOOD_KEY)
        rex.setTheme(ThemeChoice.Sepia)
        copy.start("a", "Rex")
        assertEquals(rex.exportSettings(), file(FILE_NAME))
        assertFalse(GOOD_KEY in file(FILE_NAME)!!)
        assertFalse("weeklyCopy" in file(FILE_NAME)!!, "the folder stays on this device")
        // And Import takes it
        assertEquals("sepia", rex.previewSettings(file(FILE_NAME)!!).file.display.theme)
    }

    @Test
    fun theCopyBeforeIsKept() = runBlocking {
        copy.start("a", "Rex")
        val first = file(FILE_NAME)
        now += 7 * day
        assertTrue(copy.write())
        val second = file(FILE_NAME)
        assertNotEquals(first, second)
        assertEquals(first, file(PREVIOUS_NAME))
        now += 7 * day
        copy.write()
        assertEquals(second, file(PREVIOUS_NAME))
    }

    @Test
    fun aCopyCutShortNeverReplacesTheGoodOne() = runBlocking {
        copy.start("a", "Rex")
        val good = file(FILE_NAME)
        now += 7 * day
        folders.cutShortAfter = 40
        assertFalse(copy.write())
        assertEquals(good, file(PREVIOUS_NAME))
        assertEquals(40, file(FILE_NAME)!!.length)
        // Tried again and again, the good one stays
        assertFalse(copy.write())
        assertEquals(good, file(PREVIOUS_NAME))
        folders.cutShortAfter = null
        assertTrue(copy.write())
        assertEquals(good, file(PREVIOUS_NAME))
        assertEquals(rex.exportSettings(), file(FILE_NAME))
    }

    /** iPhone and the desktop ask at every start and sync. */
    @Test
    fun askedOftenItIsWrittenOnlyWhenAWeekHasPassed() = runBlocking {
        copy.start("a", "Rex")
        val first = now
        now = first + 7 * day - 1
        assertFalse(copy.writeIfDue())
        assertEquals(first, copy.state.value?.last)
        now = first + 7 * day
        assertTrue(copy.writeIfDue())
        assertEquals(now, copy.state.value?.last)
        assertFalse(copy.writeIfDue())
        // The clock was wrong and has been set back: not months of waiting for that date to come round
        now -= 300 * day
        assertTrue(copy.writeIfDue())
        assertEquals(now, copy.state.value?.last)
    }

    @Test
    fun aFailureIsShownAndClearedByChoosingAFolderAgain() = runBlocking {
        copy.start("a", "Rex")
        val first = now
        folders.gone += "a"
        now += 7 * day
        assertFalse(copy.writeIfDue())
        assertEquals(CopyState("a", "Rex", last = first, failed = true), copy.state.value)

        assertTrue(copy.start("b", "Other"))
        assertEquals(CopyState("b", "Other", last = now, failed = false), copy.state.value)
        assertEquals(rex.exportSettings(), file(FILE_NAME, "b"))

        // A new folder that can't be written has no copy yet, whatever the old one had
        folders.gone += "c"
        assertFalse(copy.start("c", "Third"))
        assertEquals(CopyState("c", "Third", last = null, failed = true), copy.state.value)
        // Once it can be, the next sync writes it without waiting a week
        folders.gone -= "c"
        assertTrue(copy.writeIfDue())
        assertEquals(false, copy.state.value?.failed)
    }

    @Test
    fun switchingOffForgetsTheFolderAndLeavesTheCopies() = runBlocking {
        copy.start("a", "Rex")
        copy.stop()
        assertNull(copy.state.value)
        now += 30 * day
        assertFalse(copy.writeIfDue())
        assertEquals(1, folders.writes)
        assertTrue(file(FILE_NAME) != null)
        assertNull(rex.repo.value(WeeklyCopy.KEY_FOLDER))
    }

    @Test
    fun startingOverSwitchesItOff() = runBlocking {
        rex.startOnThisPhone()
        copy.start("a", "Rex")
        rex.signOut()
        assertNull(copy.state.value)
        assertTrue(file(FILE_NAME) != null, "the copy stays, to restore from")
    }

    @Test
    fun itIsStillOnTheNextTimeRexStarts() = runBlocking {
        copy.start("a", "Rex")
        folders.gone += "a"
        copy.write()
        val restarted = WeeklyCopy(rex.db, rex.repo, folders, { now }, SettingsTransfer(rex.db, rex.repo) { now }) { "" }
        assertEquals(CopyState("a", "Rex", last = now, failed = true), restarted.state.value)
    }

    @Test
    fun aWholeSettingsFileIsToldFromOneCutShort() {
        val whole = rex.exportSettings()
        assertTrue(SettingsTransfer.isSettingsFile(whole))
        assertTrue(SettingsTransfer.isSettingsFile(whole.replace("\"version\": 1", "\"version\": 9")), "a newer Rex's")
        for (text in listOf("", whole.dropLast(20), "[1]", "{\"format\": {}}", "{\"hello\": 1}")) {
            assertFalse(SettingsTransfer.isSettingsFile(text), text.take(30))
        }
    }

    @Test
    fun theDayOfTheLastCopyIsSaidInWords() {
        val noon = 1_797_940_800_000L // 22 December 2026, 12:00 UTC
        val hour = 3_600_000L
        fun said(then: Long) = daysAgo(noon, then, "UTC")
        assertEquals("today", said(noon - 12 * hour))
        assertEquals("yesterday", said(noon - 13 * hour))
        assertEquals("yesterday", said(noon - 36 * hour))
        assertEquals("3 days ago", said(noon - 3 * day))
        assertEquals("21 days ago", said(noon - 21 * day))
        assertEquals("today", said(noon + 2 * day), "a clock set back")
    }
}
