package io.github.reosam.rex.listen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SentencesTest {
    @Test
    fun endsAtFullStopsQuestionAndExclamationMarks() {
        assertEquals(
            listOf("One thing.", "Is it two?", "Three!", "Four"),
            sentences("One thing. Is it two? Three! Four"),
        )
    }

    @Test
    fun aRunOfMarksIsOneEnding() {
        assertEquals(listOf("Really?!", "Yes."), sentences("Really?! Yes."))
    }

    @Test
    fun theEllipsisEndsASentenceButIsNeverSplitInside() {
        assertEquals(listOf("Wait…", "what?"), sentences("Wait… what?"))
        assertEquals(listOf("Wait...", "then it came."), sentences("Wait... then it came."))
        // The dots of an ellipsis with spaces between them stay together only as far as they touch
        assertEquals(listOf("It went on...and on."), sentences("It went on...and on."))
    }

    @Test
    fun closingQuotesAndBracketsBelongToTheSentenceTheyEnd() {
        assertEquals(
            listOf("He said “stop.”", "(It was late.)", "Then ‘go!’", "she said."),
            sentences("He said “stop.” (It was late.) Then ‘go!’ she said."),
        )
    }

    @Test
    fun abbreviationsDoNotEndASentence() {
        assertEquals(
            listOf("Dr. Smith met Mr. Jones and Mrs. Patel on St. Mark's Road.", "They left."),
            sentences("Dr. Smith met Mr. Jones and Mrs. Patel on St. Mark's Road. They left."),
        )
        assertEquals(
            listOf("Some fruit, e.g. apples, i.e. the red ones, vs. pears.", "Done."),
            sentences("Some fruit, e.g. apples, i.e. the red ones, vs. pears. Done."),
        )
        assertEquals(listOf("She moved to the U.S. in 1990."), sentences("She moved to the U.S. in 1990."))
        assertEquals(listOf("Capitals too: Vs. and E.g. stay whole."), sentences("Capitals too: Vs. and E.g. stay whole."))
        assertEquals(listOf("(Dr. Who) is here."), sentences("(Dr. Who) is here."))
    }

    @Test
    fun initialsDoNotEndASentence() {
        assertEquals(listOf("J. R. R. Tolkien wrote it.", "Yes."), sentences("J. R. R. Tolkien wrote it. Yes."))
    }

    @Test
    fun numbersAndAddressesDoNotSplit() {
        assertEquals(
            listOf("It costs 3.5 dollars, or 1,000.25 rupees, at example.com today.", "Fine."),
            sentences("It costs 3.5 dollars, or 1,000.25 rupees, at example.com today. Fine."),
        )
    }

    @Test
    fun aFullStopWithNoSpaceAfterItDoesNotSplit() {
        assertEquals(listOf("one.two three."), sentences("one.two three."))
    }

    @Test
    fun hindiDandaAndDoubleDanda() {
        assertEquals(
            listOf("राम घर गया।", "वह खुश था॥", "क्या तुम आओगे?"),
            sentences("राम घर गया। वह खुश था॥ क्या तुम आओगे?"),
        )
    }

    @Test
    fun urduFullStopAndQuestionMark() {
        assertEquals(
            listOf("یہ کتاب اچھی ہے۔", "کیا آپ آئیں گے؟", "جی ہاں۔"),
            sentences("یہ کتاب اچھی ہے۔ کیا آپ آئیں گے؟ جی ہاں۔"),
        )
    }

    @Test
    fun spacesAreTrimmedAndEmptyTextHasNoSentences() {
        assertEquals(listOf("Go.", "Then next."), sentences("  Go.   Then next.  "))
        assertEquals(emptyList(), sentences(""))
        assertEquals(emptyList(), sentences("   "))
    }

    @Test
    fun aLongSentenceSplitsAtItsLastCommaBeforeTheLimit() {
        val first = "word ".repeat(40) + "end of the first part," // 222 characters with the comma
        val second = "word ".repeat(30) + "end."
        val parts = sentences("$first $second")
        assertEquals(listOf(first, second), parts)
        assertTrue(parts.all { it.length <= SPEECH_LIMIT })
    }

    @Test
    fun aLongSentenceWithoutALateCommaSplitsAtTheLastSpace() {
        // A comma early on would leave a stub; the last space before the limit is used instead
        val text = "Yes, " + "abcd ".repeat(100) + "end."
        val parts = sentences(text)
        assertTrue(parts.size >= 2, "split")
        assertTrue(parts.all { it.length <= SPEECH_LIMIT && it.isNotBlank() }, "within the limit")
        assertTrue(parts.first().length > SPEECH_LIMIT / 2, "no stub")
        assertEquals(text.split(Regex("\\s+")), parts.joinToString(" ").split(Regex("\\s+")), "no word lost")
    }

    @Test
    fun aLongRunWithoutSpacesIsCutAtTheLimit() {
        val text = "x".repeat(700)
        val parts = sentences(text)
        assertEquals(listOf(300, 300, 100), parts.map { it.length })
    }

    @Test
    fun aCutNeverSplitsASurrogatePair() {
        val text = "a".repeat(299) + "😀" + "b".repeat(10)
        val parts = sentences(text)
        assertEquals(text, parts.joinToString(""))
        assertTrue(parts.none { it.first().isLowSurrogate() || it.last().isHighSurrogate() })
    }

    @Test
    fun languageByScript() {
        assertEquals(SpeechLanguage.Default, speechLanguageOf("An English sentence."))
        assertEquals(SpeechLanguage.Hindi, speechLanguageOf("राम घर गया।"))
        assertEquals(SpeechLanguage.Urdu, speechLanguageOf("یہ کتاب اچھی ہے۔"))
        // Mostly one script with a word of another: the script with most letters wins
        assertEquals(SpeechLanguage.Hindi, speechLanguageOf("मैंने एक नया laptop खरीदा।"))
        assertEquals(SpeechLanguage.Default, speechLanguageOf("The word नमस्ते means hello in Hindi."))
        // Numbers and marks alone: the chosen voice
        assertEquals(SpeechLanguage.Default, speechLanguageOf("1990."))
        assertEquals(SpeechLanguage.Default, speechLanguageOf(""))
        assertEquals("hi", SpeechLanguage.Hindi.tag)
        assertEquals("ur", SpeechLanguage.Urdu.tag)
    }
}
