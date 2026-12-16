package io.github.reosam.rex.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.MemorySecretStore
import io.github.reosam.rex.data.ReaderPost
import io.github.reosam.rex.data.jvmDatabase
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TextOptionsTest {
    private val post = ReaderPost(1, 2, "Blog", "Title", "https://blog.example/p", "", 0, false, false, "<p>x</p>")

    @Test
    fun optionsSetTheBodyTextOfEveryPost() {
        val plain = readerHtml(post, LightReaderColors, "")
        assertTrue(plain.contains("font: 18px/1.6 Georgia"), "M1's look stays the default")
        val chosen = readerHtml(post.copy(id = 9), LightReaderColors, "", TextOptions(size = 4, serif = false, spacing = 2))
        assertTrue(chosen.contains("font: 23px/1.85 system-ui"))
        assertEquals(TextOptions(4, false, 2), TextOptions.decode(TextOptions(4, false, 2).encode()))
        assertEquals(TextOptions(), TextOptions.decode("nonsense"))
        assertEquals(TextOptions(), TextOptions.decode(null))
    }

    @Test
    fun choicesInTheSheetAreSavedAndSurviveARestart() = runComposeUiTest {
        val file = Files.createTempFile("rex", ".db").toFile().also { it.delete(); it.deleteOnExit() }
        val server = FakeFeedSource().apply { addFeed(1, "Blog"); addEntry(5, 1, published = 1_800_000_000_000L - 3_600_000L) }
        val secrets = MemorySecretStore()
        val rex = RexApp(jvmDatabase(file.path), secrets, { 1_800_000_000_000L }) { _, _ -> server }
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        setContent { App(rex, RecordingPlatform()) }
        waitUntil { onAllNodesWithTag("post-5").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("post-5").performClick()
        onNodeWithTag("textOptionsButton").performClick()
        waitUntil { onAllNodesWithTag("typeface-Sans").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("typeface-Sans").performClick()
        onNodeWithTag("spacing-Loose").performClick()
        onNodeWithTag("textSize").performSemanticsAction(SemanticsActions.SetProgress) { it(4f) }
        waitForIdle()
        assertEquals(TextOptions(size = 4, serif = false, spacing = 2), rex.repo.textOptions)

        // A restart: a new app on the same database file
        val again = RexApp(jvmDatabase(file.path), secrets, { 1_800_000_000_000L }) { _, _ -> server }
        assertEquals(TextOptions(size = 4, serif = false, spacing = 2), again.repo.textOptions)
    }
}
