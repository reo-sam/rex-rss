package io.github.reosam.rex.data

import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The weekly copy's folder on Windows and Linux (M8 Part 2), with real files; CI runs it on both. */
class FileCopyFolderTest {
    private val base = createTempDirectory("rex-copy").toFile()
    private val dir = File(base, "Rex").apply { mkdirs() }
    private val folder = FileCopyFolder(dir)

    @AfterTest
    fun cleanUp() {
        base.deleteRecursively()
    }

    @Test
    fun aFileIsWrittenReadBackAndReplacedWithNothingLeftBeside() {
        assertNull(folder.read("a.json"))
        folder.write("a.json", "A longer text, with हिन्दी, اردو and 🦖")
        assertEquals("A longer text, with हिन्दी, اردو and 🦖", folder.read("a.json"))
        folder.write("a.json", "short")
        assertEquals("short", File(dir, "a.json").readText())
        assertEquals(listOf("a.json"), dir.list()!!.toList())
        assertEquals(listOf(CopyFile("a.json", File(dir, "a.json").lastModified(), 5)), folder.list())
    }

    @Test
    fun aFolderThatIsGoneFailsAndIsNotMadeAgain() {
        dir.delete()
        assertFailsWith<IOException> { folder.read("a.json") }
        assertFailsWith<IOException> { folder.write("a.json", "x") }
        assertFalse(dir.exists())
    }

    @Test
    fun theWeeklyCopyIsTheExportedFileAndTheOneBeforeIsKept() = runBlocking {
        var now = 1_800_000_000_000L
        val rex = testApp(now = { now }, folders = { FileCopyFolder(File(it)) })
        rex.startOnThisPhone()
        assertTrue(rex.weeklyCopy.start(dir.path, dir.path))
        val first = rex.exportSettings()
        assertEquals(first, folder.read(WeeklyCopy.FILE_NAME))
        now += WeeklyCopy.WEEK_MS
        assertTrue(rex.weeklyCopy.writeIfDue())
        assertEquals(rex.exportSettings(), folder.read(WeeklyCopy.FILE_NAME))
        assertEquals(first, folder.read(WeeklyCopy.PREVIOUS_NAME))

        dir.deleteRecursively()
        assertFalse(rex.weeklyCopy.write())
        assertEquals(true, rex.weeklyCopy.state.value?.failed)
    }

    @Test
    fun documentsIsTheFolderLinuxNamesOrElseDocuments() {
        val config = File(base, "config").apply { mkdirs() }
        fun found() = documentsDir(windows = false, home = base, config = config)
        assertEquals(File(base, "Documents"), found())
        File(config, "user-dirs.dirs").writeText("# made by the desktop\nXDG_DOCUMENTS_DIR=\"\$HOME/Dokumente\"\n")
        assertEquals(File(base, "Documents"), found(), "a folder that isn't there isn't suggested")
        val named = File(base, "Dokumente").apply { mkdirs() }
        // By where they lead: Windows would write the name with another slash
        assertEquals(named.canonicalFile, found().canonicalFile)
    }

    @Test
    fun documentsIsFoundOnThisComputer() {
        assertTrue(documentsDir().isAbsolute)
    }
}
