package io.github.reosam.rex

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class HomeScreenTest {
    @Test
    fun homeAndDigestShowTheWordmark() = runComposeUiTest {
        val rex = testApp()
        runBlocking { rex.signIn("http://100.64.0.1:8080", GOOD_KEY) }
        setContent { App(rex, RecordingPlatform()) }
        // Drawn, not text: screen readers hear "Rex"
        onNodeWithContentDescription("Rex").assertIsDisplayed()
        onNodeWithTag("settings").performClick()
        onNodeWithTag("wordmark").assertDoesNotExist()
    }
}
