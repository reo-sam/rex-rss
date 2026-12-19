package io.github.reosam.rex.data

import platform.Foundation.NSTemporaryDirectory
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosCrashLogTest {
    private val dir = NSTemporaryDirectory() + "rex-crash-test-${Random.nextInt(1_000_000)}"
    private val info = CrashInfo("0.5.0", "17.0", "iPhone")
    private var time = 1_800_000_000_000L
    private val log = IosCrashLog(dir, keep = 3, now = { time })

    @AfterTest
    fun cleanUp() = log.deleteAll()

    @Test
    fun aCrashIsSavedWithItsTypesAndNoMessage() {
        log.record(IllegalStateException("https://private.example/post", RuntimeException("Secret title")), info)
        val report = log.list().single()
        assertEquals(time, report.time)
        assertEquals("kotlin.IllegalStateException", report.summary)
        assertTrue(report.text.contains("iOS version: 17.0"), report.text)
        assertTrue(report.text.contains("Device model: iPhone"))
        assertTrue(report.text.contains("Caused by: kotlin.RuntimeException"), report.text)
        assertFalse(report.text.contains("private.example"), "messages are left out")
        assertFalse(report.text.contains("Secret title"), "messages are left out")
    }

    @Test
    fun theNewestAreKeptAndDeleteAllEmptiesTheList() {
        repeat(5) { time += 1000; log.record(IllegalArgumentException(), info) }
        assertEquals(listOf(time, time - 1000, time - 2000), log.list().map { it.time }, "newest first, three kept")
        log.deleteAll()
        assertEquals(emptyList(), log.list())
    }
}
