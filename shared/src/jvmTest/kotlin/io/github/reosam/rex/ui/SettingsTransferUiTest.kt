package io.github.reosam.rex.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.MemoryFolders
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.data.DigestPeriod
import io.github.reosam.rex.data.Level
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SettingsTransferUiTest {
    @Test
    fun settingsAreExportedAndImportedFromTheSettingsScreen() = runComposeUiTest {
        val rex = testApp()
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY) }
        val platform = RecordingPlatform()
        setContent { App(rex, platform) }
        onNodeWithTag("settings").performClick()

        onNodeWithTag("exportSettings").performScrollTo().performClick()
        val (name, text) = platform.savedFiles.single()
        assertTrue(Regex("rex-settings-\\d{4}-\\d{2}-\\d{2}\\.json").matches(name), name)
        assertFalse(GOOD_KEY in text, "the key never leaves the device")
        onNodeWithTag("transferMessage").assertTextContains("Settings exported.")

        // A file of the right kind asks first, then applies
        rex.setTheme(ThemeChoice.Dark)
        platform.fileToOpen = text.replace("\"theme\": \"system\"", "\"theme\": \"sepia\"")
        onNodeWithTag("importSettings").performScrollTo().performClick()
        onNodeWithTag("importSummary").assertTextContains("Text, theme and posts per blog are replaced", substring = true)
        onNodeWithTag("confirmImport").performClick()
        assertEquals(ThemeChoice.Sepia, rex.theme.value)
        onNodeWithTag("transferMessage").assertTextContains("Imported settings for", substring = true)

        // Anything else is refused with a reason
        platform.fileToOpen = "{\"hello\": 1}"
        onNodeWithTag("importSettings").performScrollTo().performClick()
        onNodeWithTag("transferMessage").assertTextContains("This isn't a Rex settings file.")
    }

    @Test
    fun theWeeklyCopyIsSwitchedOnShowsItsAgeAndSaysWhenItFails() = runComposeUiTest {
        val folders = MemoryFolders()
        var now = 1_800_000_000_000L
        val rex = testApp(now = { now }, folders = folders)
        rex.startOnThisPhone()
        // The folder the picker gives; null as if it was closed without choosing
        var chosen: String? = null
        val platform = RecordingPlatform()
        platform.copies = object : WeeklyCopyControls {
            override fun start() { chosen?.let { runBlocking { rex.weeklyCopy.start(it, "Backups") } } }
            override fun stop() = rex.weeklyCopy.stop()
            override fun startSharing() = runBlocking { rex.startSharing() }
            override fun stopSharing() = rex.weeklyCopy.stopSharing()
        }
        setContent { App(rex, platform) }
        onNodeWithTag("settings").performClick()

        onNodeWithTag("weeklyCopy").performScrollTo().assertIsOff()
        onNodeWithTag("weeklyCopyStatus").assertDoesNotExist()
        onNodeWithTag("weeklyCopy").performClick()
        onNodeWithTag("weeklyCopy").assertIsOff()

        chosen = "a"
        onNodeWithTag("weeklyCopy").performClick()
        onNodeWithTag("weeklyCopy").assertIsOn().assertTextContains("in Backups.", substring = true)
        onNodeWithTag("weeklyCopyStatus").assertTextEquals("Last copy: today")
        onNodeWithTag("weeklyCopyAgain").assertDoesNotExist()

        now += 3 * 86_400_000L
        folders.gone += "a"
        runBlocking { rex.weeklyCopy.write() }
        onNodeWithTag("weeklyCopyStatus").assertTextEquals("Rex couldn't write the copy. Last copy: 3 days ago.")
        chosen = "b"
        onNodeWithTag("weeklyCopyAgain").performScrollTo().assertTextEquals("Choose the folder again").performClick()
        onNodeWithTag("weeklyCopyStatus").assertTextEquals("Last copy: today")

        onNodeWithTag("weeklyCopy").performScrollTo().performClick()
        onNodeWithTag("weeklyCopy").assertIsOff()
        onNodeWithTag("weeklyCopyStatus").assertDoesNotExist()
    }

    @Test
    fun anotherDevicesThemeAndChoicesShowOnTheOpenScreens() = runComposeUiTest {
        val folders = MemoryFolders()
        val now = 1_800_000_000_000L
        val (rex, other) = List(2) {
            testApp(FakeFeedSource().apply {
                addFeed(1, "One")
                for (i in 0L..2L) addEntry(10 + i, 1, published = now - (i + 1) * 3_600_000)
            }, now = { now }, folders = folders).also { runBlocking { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() } }
        }
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("post-11").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-12").assertDoesNotExist()
        other.setTheme(ThemeChoice.GruvboxDark)
        other.repo.postsPerBlog = 3
        other.repo.newBlogLevel = Level.Quiet
        other.repo.digestPeriod = DigestPeriod.Monthly
        runBlocking { other.weeklyCopy.start("a", "Backups", share = true); rex.weeklyCopy.start("a", "Backups", share = true) }
        // Home, open all along, shows the third post, and the theme is on every screen
        waitUntil { onAllNodesWithTag("post-12").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(ThemeChoice.GruvboxDark, rex.theme.value)
        onNodeWithTag("tabDigest").performClick()
        waitUntil { onAllNodesWithTag("digestThisWeek").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("digestThisWeek").assertTextContains("This month", substring = true)
        // and while Digest is open
        other.repo.digestPeriod = DigestPeriod.Weekly
        runBlocking { other.shareSettings(); rex.shareSettings() }
        waitForIdle()
        onNodeWithTag("digestThisWeek").assertTextContains("This week", substring = true)
        onNodeWithTag("settings").performClick()
        onNodeWithTag("theme-gruvbox-dark").performScrollTo().assertIsSelected()
        onNodeWithTag("newBlogLevel-Quiet").performScrollTo().assertIsSelected()
        onNodeWithTag("digestPeriod-weekly").performScrollTo().assertIsSelected()
    }

    @Test
    fun sharingIsOfferedWhileTheCopyIsOnAndSaysHowItStands() = runComposeUiTest {
        val folders = MemoryFolders()
        var now = 1_800_000_000_000L
        val rex = testApp(now = { now }, folders = folders)
        rex.startOnThisPhone()
        val other = testApp(now = { now }, folders = folders)
        other.startOnThisPhone()
        val platform = RecordingPlatform()
        platform.copies = object : WeeklyCopyControls {
            override fun start() = runBlocking { rex.weeklyCopy.start("a", "Backups"); Unit }
            override fun stop() = rex.weeklyCopy.stop()
            override fun startSharing() = runBlocking { rex.startSharing() }
            override fun stopSharing() = rex.weeklyCopy.stopSharing()
        }
        setContent { App(rex, platform) }
        onNodeWithTag("settings").performClick()
        onNodeWithTag("shareSettings").assertDoesNotExist()
        onNodeWithTag("weeklyCopy").performScrollTo().performClick()
        onNodeWithTag("shareSettings").performScrollTo().assertIsOff()
        onNodeWithTag("sharingStatus").assertDoesNotExist()

        onNodeWithTag("shareSettings").performClick()
        onNodeWithTag("shareSettings").assertIsOn().assertTextContains("follow the same blogs", substring = true)
        onNodeWithTag("sharingStatus").assertTextEquals("Shared just now.")

        // Another device adds a rule; this one takes it in the next time they meet
        runBlocking { other.weeklyCopy.start("a", "Backups", share = true) }
        other.repo.addRule(null, io.github.reosam.rex.data.RuleKind.Under, "50")
        runBlocking { other.shareSettings() }
        now += 60 * 60_000L
        runBlocking { rex.shareSettings() }
        now += 2 * 60_000L
        runBlocking { rex.shareSettings() }
        onNodeWithTag("sharingStatus").assertTextEquals("Shared just now. Changes from another device taken 2 minutes ago.")

        folders.put("a", "rex-settings-PC-NAME.json", "{ \"half")
        runBlocking { rex.shareSettings() }
        onNodeWithTag("sharingStatus").assertTextContains("Rex can't read a file in the folder.", substring = true)
        folders.gone += "a"
        runBlocking { rex.shareSettings() }
        onNodeWithTag("sharingStatus").assertTextContains("Rex can't use the folder just now.", substring = true)
        onNodeWithTag("sharingAgain").assertTextEquals("Choose the folder again")
        folders.gone -= "a"

        onNodeWithTag("shareSettings").performScrollTo().performClick()
        onNodeWithTag("shareSettings").assertIsOff()
        onNodeWithTag("sharingStatus").assertDoesNotExist()
    }

    @Test
    fun whereRexCantKeepOneTheSwitchIsNotShown() = runComposeUiTest {
        val rex = testApp()
        rex.startOnThisPhone()
        setContent { App(rex, RecordingPlatform()) }
        onNodeWithTag("settings").performClick()
        onNodeWithTag("weeklyCopy").assertDoesNotExist()
    }
}
