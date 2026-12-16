package io.github.reosam.rex.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.data.CrashInfo
import io.github.reosam.rex.data.FileCrashLog
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class CrashReportsUiTest {
    @Test
    fun reportsAreFoundReadSharedAndDeletedFromSettings() = runComposeUiTest {
        val dir = Files.createTempDirectory("rex-crashes").toFile().apply { deleteOnExit() }
        val log = FileCrashLog(dir, now = { 1_800_000_000_000L })
        log.record(IllegalStateException("private"), CrashInfo("0.0.1 (57)", "Android 14 (API 34)", "Pixel 8"))
        val rex = testApp(crashes = log)
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY) }
        val platform = RecordingPlatform()
        setContent { App(rex, platform) }

        onNodeWithTag("settings").performClick()
        onNodeWithTag("crashReportsButton").performScrollTo().performClick()
        val id = log.list().single().id
        onNodeWithTag("crash-$id").performClick()
        onNodeWithTag("crashText", useUnmergedTree = true).assertExists()
        onNodeWithTag("shareCrash-$id").performClick()
        assertEquals(1, platform.sharedText.size)
        assertTrue(platform.sharedText.single().first.startsWith("Rex crash report"))
        assertEquals(log.list().single().text, platform.sharedText.single().second)
        // No "Crash now" in a release build
        assertTrue(onAllNodesWithTag("crashNow").fetchSemanticsNodes().isEmpty())

        onNodeWithTag("deleteAllCrashes").performClick()
        onNodeWithTag("confirmDeleteCrashes").performClick()
        onNodeWithTag("noCrashReports").assertExists()
        assertEquals(emptyList(), log.list())
    }

    @Test
    fun debugBuildsOfferCrashNow() = runComposeUiTest {
        val rex = testApp()
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY) }
        setContent { App(rex, RecordingPlatform().apply { debug = true }) }
        onNodeWithTag("settings").performClick()
        onNodeWithTag("crashReportsButton").performScrollTo().performClick()
        onNodeWithTag("noCrashReports").assertExists()
        onNodeWithTag("crashNow").assertExists()
    }
}
