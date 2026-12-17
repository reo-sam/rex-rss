package io.github.reosam.rex.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class HelpTest {
    @Test
    fun theAppCarriesTheRepositoryManualWordForWord() {
        val repoCopy = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "docs/MANUAL.md") }.first { it.exists() }
        assertEquals(repoCopy.readText().replace("\r", ""), MANUAL_MARKDOWN)
    }

    @Test
    fun theManualParsesIntoHeadingsParagraphsAndBullets() {
        val blocks = parseManual("# Title\n\nOne line\nwrapped.\n\n## Part\n\n- **Bold** item\n- Two\n")
        assertEquals(listOf(
            ManualBlock.Heading(1, "Title"),
            ManualBlock.Paragraph("One line wrapped."),
            ManualBlock.Heading(2, "Part"),
            ManualBlock.Bullet("**Bold** item"),
            ManualBlock.Bullet("Two"),
        ), blocks)
        assertEquals("Bold item", inlineMarkdown("**Bold** item").text)
        assertEquals("a ** b", inlineMarkdown("a ** b").text)
        // Every section of the real manual is found, and no stray asterisks reach the screen
        val manual = parseManual(MANUAL_MARKDOWN)
        assertTrue(manual.filterIsInstance<ManualBlock.Heading>().count { it.level == 2 } >= 10)
        manual.filterNot { it is ManualBlock.Heading }.forEach { b ->
            val text = when (b) { is ManualBlock.Paragraph -> b.text; is ManualBlock.Bullet -> b.text; else -> "" }
            assertTrue("**" !in inlineMarkdown(text).text, text)
        }
    }

    @Test
    fun helpOpensFromSettingsAndItsContentsJumpToASection() = runComposeUiTest {
        val rex = testApp()
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY) }
        setContent { App(rex, RecordingPlatform()) }
        onNodeWithTag("settings").performClick()
        onNodeWithTag("helpButton").performScrollTo().performClick()
        onNodeWithText("Rex is a calm reader", substring = true).assertIsDisplayed()
        onNodeWithTag("helpContents-The ideas behind Rex").assertIsDisplayed()
        onNodeWithTag("helpContents-Privacy").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Rex talks only to your Miniflux server", substring = true).assertIsDisplayed()
    }
}
