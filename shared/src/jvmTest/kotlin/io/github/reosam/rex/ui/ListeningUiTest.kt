package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.reosam.rex.App
import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RecordingPlatform
import io.github.reosam.rex.listen.ListenControls
import io.github.reosam.rex.listen.ListenSettings
import io.github.reosam.rex.listen.NowListening
import io.github.reosam.rex.listen.SpeechLanguage
import io.github.reosam.rex.listen.SpeechVoice
import io.github.reosam.rex.testApp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ListeningUiTest {
    private class FakeListen(val installed: List<SpeechVoice>, override val voicesWhere: String? = null) : ListenControls {
        var samples = 0
        var voiceSettings = 0
        override fun listen(entryId: Long, sentence: Int, full: Boolean?) {}
        override fun playSample() { samples++ }
        override fun stop() {}
        override suspend fun voices() = installed
        override fun openVoiceSettings() { voiceSettings++ }
    }

    private val voices = listOf(SpeechVoice("en-gb-x-gba-local", "English (United Kingdom)"), SpeechVoice("hi-in-x-hia-local", "Hindi (India)"))

    @Test
    fun voiceSpeedAndFootnotesAreSavedAtOnceAndTheSamplePlays() = runComposeUiTest {
        val rex = testApp()
        val listen = FakeListen(voices)
        setContent { ListeningSection(rex, listen) }
        onNodeWithTag("listenVoice").assertTextContains("The phone's default voice")
        onNodeWithTag("listenVoice").performClick()
        onNodeWithTag("listenVoice-en-gb-x-gba-local").performClick()
        onNodeWithTag("listenVoice").assertTextContains("English (United Kingdom)")
        onNodeWithTag("listenSpeed-1.5").performClick()
        onNodeWithTag("listenSpeed-1.5").assertIsSelected()
        onNodeWithTag("readFootnotes").performClick()
        onNodeWithTag("readFootnotes").assertIsOn()
        assertEquals(ListenSettings("en-gb-x-gba-local", 1.5f, readFootnotes = true), rex.repo.listenSettings)

        onNodeWithTag("playSample").performClick()
        onNodeWithTag("voiceSettings").performClick()
        assertEquals(1, listen.samples)
        assertEquals(1, listen.voiceSettings)
    }

    @Test
    fun aVoiceThisPhoneLacksIsSaidAndTheDefaultReads() = runComposeUiTest {
        val rex = testApp()
        rex.repo.listenSettings = ListenSettings(voice = "en-us-x-elsewhere")
        setContent { ListeningSection(rex, FakeListen(voices)) }
        onNodeWithTag("voiceNotHere").assertExists()
        onNodeWithTag("listenVoice").assertTextContains("The phone's default voice")
        // Kept by name, for a phone that has it
        assertEquals("en-us-x-elsewhere", rex.repo.listenSettings.voice)
    }

    @Test
    fun aPhoneWhoseVoiceSettingsRexCantOpenSaysWhereTheyAre() = runComposeUiTest {
        val rex = testApp()
        setContent { ListeningSection(rex, FakeListen(voices, voicesWhere = "In Settings, under Voices.")) }
        onNodeWithTag("voicesWhere").assertTextContains("In Settings, under Voices.")
        onNodeWithTag("voiceSettings").assertDoesNotExist()
        onNodeWithTag("playSample").assertExists()
    }

    @Test
    fun noOfflineVoicesSaysWhereToAddOne() = runComposeUiTest {
        setContent { ListeningSection(testApp(), FakeListen(emptyList())) }
        onNodeWithTag("noVoices").assertExists()
    }

    @Test
    fun theReaderSaysOnceThatAPostsLanguageHasNoVoice() = runComposeUiTest {
        val rex = testApp()
        val listen = FakeListen(voices)
        var entry by androidx.compose.runtime.mutableStateOf(5L)
        setContent { Column { ListenNote(rex, entry, listen) } }
        onNodeWithTag("listenNote").assertDoesNotExist()
        // Another post playing: nothing here
        rex.listening.update(NowListening(9, "Other", 0, playing = true))
        rex.listening.setMissingVoices(setOf(SpeechLanguage.Hindi))
        waitForIdle()
        onNodeWithTag("listenNote").assertDoesNotExist()
        // This post
        rex.listening.update(NowListening(5, "This", 0, playing = true))
        rex.listening.setMissingVoices(setOf(SpeechLanguage.Hindi, SpeechLanguage.Urdu))
        waitForIdle()
        onNodeWithText("No Hindi or Urdu voice is installed", substring = true).assertExists()
        onNodeWithTag("listenNoteSettings").performClick()
        assertEquals(1, listen.voiceSettings)
        onNodeWithTag("listenNoteOk").performClick()
        onNodeWithTag("listenNote").assertDoesNotExist()
        assertEquals(setOf("hi", "ur"), rex.repo.voiceNotesSaid)
        // Said once: another Hindi post says nothing
        entry = 6L
        rex.listening.update(NowListening(6, "Next", 0, playing = true))
        rex.listening.setMissingVoices(setOf(SpeechLanguage.Hindi))
        waitForIdle()
        onNodeWithTag("listenNote").assertDoesNotExist()
    }

    @Test
    fun whenNothingCanSpeakTheReaderSaysSo() = runComposeUiTest {
        val rex = testApp()
        setContent { Column { ListenNote(rex, 5, FakeListen(voices)) } }
        rex.listening.setProblem("The phone's text-to-speech couldn't read this post.")
        waitForIdle()
        onNodeWithText("couldn't read this post", substring = true).assertExists()
    }

    @Test
    fun settingsShowListeningOnAPhoneAndNotOnTheDesktop() = runComposeUiTest {
        val rex = testApp()
        runBlocking { rex.signIn("http://100.64.0.1", GOOD_KEY) }
        var desktop by androidx.compose.runtime.mutableStateOf(false)
        val phone = object : RexPlatform by RecordingPlatform() {
            override val listen: ListenControls = FakeListen(voices)
        }
        val computer = RecordingPlatform(desktop = true)
        setContent { App(rex, if (desktop) computer else phone) }
        onNodeWithTag("settings").performClick()
        onNodeWithTag("listenSpeed").performScrollTo().assertExists()
        desktop = true
        waitForIdle()
        onNodeWithTag("listenSpeed").assertDoesNotExist()
    }

    @Test
    fun missingVoiceNotes() {
        assertEquals("No Hindi voice is installed on this phone, so Hindi lines are read by the default voice.",
            missingVoiceNote(listOf(SpeechLanguage.Hindi)))
    }
}
