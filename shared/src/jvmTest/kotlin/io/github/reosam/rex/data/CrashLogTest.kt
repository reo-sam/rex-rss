package io.github.reosam.rex.data

import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrashLogTest {
    private val info = CrashInfo("0.0.1 (57)", "Android 14 (API 34)", "Google Pixel 8")
    private val dir = Files.createTempDirectory("rex-crashes").toFile().apply { deleteOnExit() }

    /** Throws [error] on its own thread with Rex's crash handler, as an uncaught exception in the app would. */
    private fun crash(log: FileCrashLog, error: Throwable) {
        var passedOn: Throwable? = null
        val thread = Thread { throw error }
        thread.uncaughtExceptionHandler = crashHandler(log, info) { _, e -> passedOn = e }
        thread.start()
        thread.join()
        // The system's own handler still gets it, so the app closes as before
        assertEquals(error, passedOn)
    }

    @Test
    fun aForcedCrashIsSavedWithNoPrivateData() {
        // An app with a server, a key, blogs and posts, whose details end up in an exception's message
        val server = FakeFeedSource().apply {
            addFeed(1, "Money Stuff Private Blog")
            addEntry(5, 1, published = 1_799_999_000_000L)
        }
        val log = FileCrashLog(dir, now = { 1_800_000_000_000L })
        val rex = testApp(server, crashes = log)
        runBlocking { rex.signIn("http://100.101.102.103:8080", GOOD_KEY); rex.sync() }
        val post = rex.repo.post(5)!!
        val privateBits = listOf(
            rex.serverUrl!!, "100.101.102.103", GOOD_KEY, post.title, post.url, post.content, "Words in post 5",
            post.feedTitle, "Money Stuff",
        )
        val error = IllegalStateException(
            "Couldn't show ${post.title} from ${post.feedTitle} at ${post.url}: ${post.content}",
            IOException("${rex.serverUrl} refused key $GOOD_KEY"),
        )
        crash(log, error)

        val reports = rex.crashReports.list()
        assertEquals(1, reports.size)
        val text = reports.single().text
        for (bit in privateBits) assertFalse(bit in text, "\"$bit\" is in the report:\n$text")
        assertTrue("Time: 2027-01-15T08:00:00Z" in text, text)
        assertTrue("App version: 0.0.1 (57)" in text)
        assertTrue("Android version: Android 14 (API 34)" in text)
        assertTrue("Device model: Google Pixel 8" in text)
        assertTrue("java.lang.IllegalStateException" in text)
        assertTrue("Caused by: java.io.IOException" in text)
        assertTrue("at io.github.reosam.rex.data.CrashLogTest" in text, text)
        assertEquals("java.lang.IllegalStateException", reports.single().summary)
    }

    @Test
    fun onlyTheLast20AreKept() {
        var clock = 1_800_000_000_000L
        val log = FileCrashLog(dir, now = { clock })
        repeat(23) { i ->
            clock += 1_000
            log.record(if (i == 22) ArithmeticException() else IllegalArgumentException(), info)
        }
        val reports = log.list()
        assertEquals(20, reports.size)
        // Newest first; the three oldest are gone
        assertEquals("java.lang.ArithmeticException", reports.first().summary)
        assertEquals(1_800_000_000_000L + 4_000, reports.last().time)
        log.deleteAll()
        assertEquals(emptyList(), log.list())
    }
}
