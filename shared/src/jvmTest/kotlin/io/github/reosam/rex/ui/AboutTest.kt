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

@OptIn(ExperimentalTestApi::class)
class AboutTest {
    @Test
    fun aboutListsTheBundledFontsWithTheirLicences() = runComposeUiTest {
        val rex = testApp()
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY) }
        // The Android app reads the licence files from its assets; here, from the same files on disk
        val platform = object : io.github.reosam.rex.ui.RexPlatform by RecordingPlatform() {
            override fun licenceText(path: String) = File("../androidApp/src/main/assets", path).readText()
        }
        setContent { App(rex, platform) }
        onNodeWithTag("settings").performClick()
        onNodeWithTag("aboutButton").performScrollTo().performClick()
        BUNDLED_FONTS.forEach { onNodeWithTag("font-credit-${it.name}").performScrollTo().assertIsDisplayed() }
        onNodeWithTag("licence-Literata").performScrollTo().performClick()
        onNodeWithText("SIL OPEN FONT LICENSE Version 1.1", substring = true).assertExists()
    }

    @Test
    fun aboutOffersTheSponsorPageAndOpensItInTheBrowser() = runComposeUiTest {
        val rex = testApp()
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY) }
        val opened = mutableListOf<String>()
        val platform = object : io.github.reosam.rex.ui.RexPlatform by RecordingPlatform() {
            override fun openUrl(url: String) { opened += url }
        }
        setContent { App(rex, platform) }
        onNodeWithTag("settings").performClick()
        onNodeWithTag("aboutButton").performScrollTo().performClick()
        // The copy's version, under the name (a test app's is "dev")
        onNodeWithText("Version dev").assertIsDisplayed()
        onNodeWithTag("sponsor").performScrollTo().performClick()
        kotlin.test.assertEquals(listOf("https://github.com/sponsors/reo-sam"), opened)
    }
}
