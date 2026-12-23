package io.github.reosam.rex.data

import io.github.reosam.rex.testApp
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The weekly copy's folder on iPhone (M8 Part 2), with real files. */
@OptIn(ExperimentalForeignApi::class)
class FilesAppFolderTest {
    private val dir = NSTemporaryDirectory() + "rex-copy-test-${Random.nextInt(1_000_000)}"
    private val folder = FilesAppFolder(dir)

    @BeforeTest
    fun make() {
        NSFileManager.defaultManager.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
    }

    @AfterTest
    fun cleanUp() {
        NSFileManager.defaultManager.removeItemAtPath(dir, null)
    }

    @Test
    fun aFileIsWrittenReadBackAndReplaced() {
        assertNull(folder.read("a.json"))
        folder.write("a.json", "A longer text, with हिन्दी, اردو and 🦖")
        assertEquals("A longer text, with हिन्दी, اردو and 🦖", folder.read("a.json"))
        folder.write("a.json", "short")
        assertEquals("short", folder.read("a.json"))
        val listed = folder.list().single()
        assertEquals("a.json" to 5L, listed.name to listed.size)
        assertTrue(listed.modified > 1_700_000_000_000L, "${listed.modified}")
    }

    @Test
    fun aFolderThatIsGoneFails() {
        val gone = FilesAppFolder("$dir/gone")
        assertNull(gone.read("a.json"))
        assertFailsWith<IllegalStateException> { gone.write("a.json", "x") }
    }

    @Test
    fun theWeeklyCopyIsTheExportedFileAndTheOneBeforeIsKept() = runBlocking {
        var now = 1_800_000_000_000L
        val rex = testApp(now = { now }, folders = { folder })
        rex.startOnThisPhone()
        assertTrue(rex.weeklyCopy.start("files", "the Files app"))
        val first = rex.exportSettings()
        assertEquals(first, folder.read(WeeklyCopy.FILE_NAME))
        now += WeeklyCopy.WEEK_MS - 1
        assertFalse(rex.weeklyCopy.writeIfDue())
        now += 1
        assertTrue(rex.weeklyCopy.writeIfDue())
        assertEquals(rex.exportSettings(), folder.read(WeeklyCopy.FILE_NAME))
        assertEquals(first, folder.read(WeeklyCopy.PREVIOUS_NAME))
    }
}
