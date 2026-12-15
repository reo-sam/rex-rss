package io.github.reosam.rex

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class HomeScreenTest {
    @Test
    fun homeShowsTitleRex() = runComposeUiTest {
        val rex = testApp()
        runBlocking { rex.signIn("http://100.64.0.1:8080", GOOD_KEY) }
        setContent { App(rex, RecordingPlatform()) }
        onNodeWithText("Rex").assertExists()
    }
}
