package io.github.reosam.rex.listen

import kotlin.test.Test
import kotlin.test.assertEquals

class SentencePauseTest {
    private fun item(spoken: String, paragraph: Int) = SpeechItem(spoken, spoken, paragraph, SpeechLanguage.Default)

    private val script = SpeechScript(listOf(
        item("First sentence.", 0),
        item("A long sentence cut at a comma,", 0),
        item("and its end!", 0),
        item("He said “yes.”", 1),
        item("यह दूसरा वाक्य है।", 2),
        item("Last.", 2),
    ))

    @Test
    fun pausesBySentenceParagraphAndCut() {
        val p = SentencePause.MEDIUM
        assertEquals(500, script.pauseAfterMs(0, p))      // a sentence
        assertEquals(166, script.pauseAfterMs(1, p))      // a long sentence cut at a comma
        assertEquals(1000, script.pauseAfterMs(2, p))     // the end of a paragraph
        assertEquals(1000, script.pauseAfterMs(3, p))     // a quote closing a paragraph
        assertEquals(500, script.pauseAfterMs(4, p))      // the Hindi full stop
        assertEquals(0, script.pauseAfterMs(5, p))        // nothing after the last
        assertEquals(1800, script.pauseAfterMs(2, SentencePause.LONG))
    }

    @Test
    fun settingsKeepThePauseAndReadOlderLines() {
        val s = ListenSettings(voice = "hi-in-x-hic;local", speed = 1.25f, readFootnotes = true, pause = SentencePause.LONG)
        assertEquals(s, ListenSettings.decode(s.encode()))
        // Saved before the pause setting: speed;footnotes;voice
        assertEquals(ListenSettings(voice = "en-gb-x-gba-local", speed = 1.5f), ListenSettings.decode("1.5;0;en-gb-x-gba-local"))
        assertEquals(SentencePause.MEDIUM, ListenSettings.decode("1;0;").pause)
    }
}
