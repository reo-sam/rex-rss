package io.github.reosam.rex

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class HomeScreenTest {
    @Test
    fun homeShowsTitleRex() = runComposeUiTest {
        setContent { App() }
        onNodeWithText("Rex").assertExists()
    }
}
