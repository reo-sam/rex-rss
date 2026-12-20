package io.github.reosam.rex.listen

// How Listening cuts text into sentences and picks a voice for each (M7 Part 1). Common code with no
// platform calls, so the Android and iPhone players speak the same items and the reader highlights them.

/** The most characters one item may hold: text-to-speech engines take about this much at a time. */
const val SPEECH_LIMIT = 300

/**
 * Which voice reads a sentence, by its script: Devanagari is read in Hindi, the Arabic script in Urdu, and
 * everything else by the voice the user chose (or the phone's own). [tag] is the BCP 47 language, or null
 * for the chosen voice.
 */
enum class SpeechLanguage(val tag: String?) {
    Default(null),
    Hindi("hi"),
    Urdu("ur"),
}

/** The language [text] is read in: whichever script holds most of its letters, with ties to the default. */
fun speechLanguageOf(text: String): SpeechLanguage {
    var devanagari = 0
    var arabic = 0
    var other = 0
    for (c in text) {
        when {
            isDevanagari(c) -> devanagari++
            isArabicScript(c) -> arabic++
            c.isLetter() -> other++
        }
    }
    return when {
        devanagari > arabic && devanagari > other -> SpeechLanguage.Hindi
        arabic > devanagari && arabic > other -> SpeechLanguage.Urdu
        else -> SpeechLanguage.Default
    }
}

private fun isDevanagari(c: Char): Boolean = c in '\u0900'..'\u097F' || c in '\uA8E0'..'\uA8FF'

private fun isArabicScript(c: Char): Boolean =
    c in '\u0600'..'\u06FF' || c in '\u0750'..'\u077F' || c in '\u08A0'..'\u08FF' ||
        c in '\uFB50'..'\uFDFF' || c in '\uFE70'..'\uFEFF'

/**
 * What ends a sentence: the full stop, question and exclamation marks, the ellipsis, the Hindi danda and
 * double danda, and the Urdu full stop and question mark. A run of them ("?!", "...", "॥") counts as one.
 */
private const val ENDINGS = ".?!…।॥۔؟"

/** Closing quotes and brackets that belong to the sentence they end. */
private const val CLOSERS = "\"'”’»›)]}"

/** Opening quotes and brackets before a word, looked past when checking for an abbreviation. */
private const val OPENERS = "\"'“‘«‹([{"

/**
 * Words whose full stop doesn't end a sentence, compared without case or their last dot. Single capital
 * letters (the initials in "J. R. R. Tolkien") are treated the same way.
 */
private val ABBREVIATIONS = setOf(
    "dr", "mr", "mrs", "ms", "st", "prof", "jr", "sr", "vs", "cf", "e.g", "i.e", "u.s", "u.k",
)

/**
 * Where [text] splits into sentences, as ranges of [text] with no space at either end. A sentence ends after
 * its ending marks and any closing quotes, and only where a space or the end of the text follows, so "3.5",
 * "example.com" and the dots inside an ellipsis never split; nor does the full stop of an abbreviation.
 * A sentence longer than [limit] is split again by [withinLimit].
 */
fun sentenceRanges(text: String, limit: Int = SPEECH_LIMIT): List<IntRange> {
    val out = mutableListOf<IntRange>()
    var start = 0
    var i = 0
    val n = text.length
    fun add(from: Int, to: Int) { // to is exclusive
        var a = from
        var b = to
        while (a < b && text[a].isWhitespace()) a++
        while (b > a && text[b - 1].isWhitespace()) b--
        if (a < b) out += withinLimit(text, a, b, limit)
    }
    while (i < n) {
        if (text[i] !in ENDINGS) { i++; continue }
        var j = i
        while (j < n && text[j] in ENDINGS) j++
        var k = j
        while (k < n && text[k] in CLOSERS) k++
        val ends = k == n || text[k].isWhitespace()
        if (ends && !(j - i == 1 && text[i] == '.' && isAbbreviation(text, start, i))) {
            add(start, k)
            start = k
        }
        i = k
    }
    add(start, n)
    return out
}

/** Whether the word before the full stop at [dot] (from [start] on) is an abbreviation or an initial. */
private fun isAbbreviation(text: String, start: Int, dot: Int): Boolean {
    var a = dot
    while (a > start && !text[a - 1].isWhitespace()) a--
    while (a < dot && text[a] in OPENERS) a++
    val word = text.substring(a, dot)
    if (word.length == 1 && word[0] in 'A'..'Z') return true
    return word.lowercase() in ABBREVIATIONS
}

/**
 * [from] until [to] in pieces of at most [limit] characters: each cut after the last comma before the limit
 * when that comma is in the second half of the piece (so no piece is a stub), and otherwise at the last space.
 * A piece with neither is cut at the limit, never inside a surrogate pair.
 */
internal fun withinLimit(text: String, from: Int, to: Int, limit: Int): List<IntRange> {
    val out = mutableListOf<IntRange>()
    var a = from
    while (to - a > limit) {
        val window = a + limit // exclusive end of the longest allowed piece
        val comma = text.lastIndexOf(',', window - 1).takeIf { it >= a + limit / 2 }
        val space = (window downTo a + 1).firstOrNull { text[it].isWhitespace() }
        var cut = when {
            comma != null -> comma + 1
            space != null -> space
            else -> window
        }
        if (cut < to && text[cut].isLowSurrogate() && text[cut - 1].isHighSurrogate()) cut--
        var end = cut
        while (end > a && text[end - 1].isWhitespace()) end--
        if (end > a) out += a until end
        a = cut
        while (a < to && text[a].isWhitespace()) a++
    }
    if (a < to) out += a until to
    return out
}

/** The sentences of [text] as strings; see [sentenceRanges]. */
fun sentences(text: String, limit: Int = SPEECH_LIMIT): List<String> = sentenceRanges(text, limit).map { text.substring(it) }
