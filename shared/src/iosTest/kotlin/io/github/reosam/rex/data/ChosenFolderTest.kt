package io.github.reosam.rex.data

import io.github.reosam.rex.testApp
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The folder an iPhone shares through (M8 Part 3), with real files and a bookmark made by iOS. */
@OptIn(ExperimentalForeignApi::class)
class ChosenFolderTest {
    private val dir = NSTemporaryDirectory().trimEnd('/') + "/rex-chosen-test-${Random.nextInt(1_000_000)}"

    @BeforeTest
    fun choose() {
        NSFileManager.defaultManager.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
        val address = assertNotNull(ChosenFolder.keep(NSURL.fileURLWithPath(dir, isDirectory = true)))
        assertTrue(ChosenFolder.isAt(address))
    }

    @AfterTest
    fun cleanUp() {
        NSFileManager.defaultManager.removeItemAtPath(dir, null)
    }

    @Test
    fun filesAreWrittenListedReadAndReplaced() {
        val folder = ChosenFolder()
        assertEquals(emptyList(), folder.list())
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
        NSFileManager.defaultManager.removeItemAtPath(dir, null)
        assertFailsWith<IllegalStateException> { ChosenFolder().list() }
    }

    @Test
    fun twoDevicesShareThroughIt() = runBlocking {
        var now = 1_800_000_000_000L
        val a = testApp(now = { now }, folders = { ChosenFolder() }).also { it.startOnThisPhone() }
        val b = testApp(now = { now }, folders = { ChosenFolder() }).also { it.startOnThisPhone() }
        assertTrue(a.weeklyCopy.start("chosen-folder:1", "Rex", share = true))
        assertTrue(b.weeklyCopy.start("chosen-folder:1", "Rex", share = true))
        now += 60_000
        a.repo.addRule(null, RuleKind.Under, "50")
        a.shareSettings()
        b.shareSettings()
        assertEquals(listOf("50"), b.repo.rules().map { it.value })
        assertNull(b.weeklyCopy.state.value?.sharing?.trouble)
    }

    @Test
    fun aFileStillInICloudIsKnownByItsName() {
        assertEquals("rex-settings.json", ChosenFolder.realName(".rex-settings.json.icloud"))
        assertEquals("rex-settings.json", ChosenFolder.realName("rex-settings.json"))
    }
}
