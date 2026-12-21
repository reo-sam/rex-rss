package io.github.reosam.rex.listen

/**
 * How long Listening stays silent between sentences. Each sentence is spoken as its own file, so without
 * this the voice runs one sentence into the next. The voices pause at commas by themselves; Rex adds the
 * pause after a sentence, twice that after a paragraph, and a third of it where a long sentence was cut.
 */
enum class SentencePause(val key: String, val label: String, val sentenceMs: Int) {
    SHORT("short", "Short", 250),
    MEDIUM("medium", "Medium", 500),
    LONG("long", "Long", 900);

    val paragraphMs: Int get() = sentenceMs * 2

    companion object {
        fun decode(key: String?): SentencePause? = entries.firstOrNull { it.key == key }
    }
}

/** What may end a sentence, with any closing quote or bracket after it. */
private const val SENTENCE_ENDS = ".?!…।॥۔؟\"'”’)]"

/** The silence after item [index], in milliseconds at 1× speed; none after the last item. */
fun SpeechScript.pauseAfterMs(index: Int, pause: SentencePause): Int {
    val item = items.getOrNull(index) ?: return 0
    val next = items.getOrNull(index + 1) ?: return 0
    if (next.paragraph != item.paragraph) return pause.paragraphMs
    val end = item.spoken.trimEnd().lastOrNull() ?: return 0
    return if (end in SENTENCE_ENDS) pause.sentenceMs else pause.sentenceMs / 3
}
