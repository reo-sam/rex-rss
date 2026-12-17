package io.github.reosam.rex.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.testApp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SignInTest {
    @Test
    fun wrongKeyIsExplainedAndNothingSaved() = runComposeUiTest {
        val rex = testApp()
        setContent { App(rex, RecordingPlatform()) }
        onNodeWithTag("useMiniflux").performClick()
        onNodeWithTag("server").performTextInput("http://100.64.0.1:8080")
        onNodeWithTag("apiKey").performTextInput("wrong")
        onNodeWithTag("signIn").performClick()
        waitUntil { runCatching { onNodeWithTag("signInError").assertExists() }.isSuccess }
        onNodeWithTag("signInError").assertTextContains("didn't accept this API key", substring = true)
        assertFalse(rex.signedIn.value)
        assertNull(rex.serverUrl)
    }

    @Test
    fun unreachableServerIsExplained() = runComposeUiTest {
        val rex = testApp()
        setContent { App(rex, RecordingPlatform()) }
        onNodeWithTag("useMiniflux").performClick()
        onNodeWithTag("server").performTextInput("http://unreachable.lan")
        onNodeWithTag("apiKey").performTextInput(GOOD_KEY)
        onNodeWithTag("signIn").performClick()
        waitUntil { runCatching { onNodeWithTag("signInError").assertExists() }.isSuccess }
        onNodeWithTag("signInError").assertTextContains("Couldn't reach the server", substring = true)
    }

    @Test
    fun goodKeySignsInAndStartsBackgroundSync() = runComposeUiTest {
        val rex = testApp()
        val platform = RecordingPlatform()
        setContent { App(rex, platform) }
        onNodeWithTag("useMiniflux").performClick()
        onNodeWithTag("server").performTextInput("100.64.0.1:8080")
        onNodeWithTag("apiKey").performTextInput(GOOD_KEY)
        onNodeWithTag("signIn").performClick()
        waitUntil { rex.signedIn.value }
        waitForIdle()
        onNodeWithTag("settings").assertExists()
        assertEquals("http://100.64.0.1:8080", rex.serverUrl)
        assertEquals(1, platform.signedIn)
    }

    @Test
    fun httpWarningOnlyForPublicAddresses() = runComposeUiTest {
        setContent { RexTheme { SignInScreen("", onSignIn = { _, _ -> }) } }
        onNodeWithTag("server").performTextInput("http://100.101.102.103:8080")
        onNodeWithTag("httpWarning").assertDoesNotExist()
        onNodeWithTag("server").performTextReplacement("http://rss.example.org")
        onNodeWithTag("httpWarning").assertExists()
        onNodeWithTag("server").performTextReplacement("https://rss.example.org")
        onNodeWithTag("httpWarning").assertDoesNotExist()
    }

    @Test
    fun signOutAsksFirstThenClearsEverything() = runComposeUiTest {
        val server = io.github.reosam.rex.sync.FakeFeedSource().apply { addFeed(1); addEntry(1, 1, published = 1) }
        val rex = testApp(server)
        val platform = RecordingPlatform()
        kotlinx.coroutines.runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY); rex.sync() }
        setContent { App(rex, platform) }
        onNodeWithTag("settings").performClick()
        onNodeWithTag("signOut").performScrollTo().performClick()
        onNodeWithText("Sign out?").assertExists()
        assertTrue(rex.signedIn.value)
        onNodeWithTag("confirmSignOut").performClick()
        waitForIdle()
        assertFalse(rex.signedIn.value)
        assertEquals(0L, rex.db.rexQueries.entryCount().executeAsOne())
        assertEquals(1, platform.signedOut)
        onNodeWithTag("useMiniflux").assertExists()
    }
}
