package io.github.reosam.rex.listen

/**
 * Settings → Listening (M7): the voice for sentences in the default language, the playback speed, and
 * whether footnotes are read. The voice is kept by its name only; on a phone without it the system's own
 * default voice reads instead. They travel in the settings file.
 */
data class ListenSettings(
    /** The installed voice's name, or null for the system's default voice. */
    val voice: String? = null,
    /** One of [SPEEDS]. */
    val speed: Float = 1f,
    val readFootnotes: Boolean = false,
    /** The silence between sentences. */
    val pause: SentencePause = SentencePause.MEDIUM,
) {
    /** One line for storing in the database: speed, footnotes, pause, then the voice's name (which may hold anything). */
    fun encode(): String = "${speedOf(speed)};${if (readFootnotes) 1 else 0};${pause.key};${voice.orEmpty()}"

    companion object {
        /** 0.75× to 2× in quarter steps. */
        val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

        /** The allowed speed nearest [speed]; 1× for anything that isn't a number. */
        fun speedOf(speed: Float): Float =
            if (speed.isNaN()) 1f else SPEEDS.minBy { kotlin.math.abs(it - speed) }

        /** Reads [encode]'s line; the defaults for anything missing or unreadable. */
        fun decode(text: String?): ListenSettings {
            if (text.isNullOrEmpty()) return ListenSettings()
            val parts = text.split(';', limit = 4)
            // Lines saved before the pause setting have the voice third
            val pause = SentencePause.decode(parts.getOrNull(2))
            val voice = if (pause != null) parts.getOrNull(3) else text.split(';', limit = 3).getOrNull(2)
            return ListenSettings(
                voice = voice?.takeIf { it.isNotBlank() },
                speed = speedOf(parts[0].toFloatOrNull() ?: 1f),
                readFootnotes = parts.getOrNull(1) == "1",
                pause = pause ?: SentencePause.MEDIUM,
            )
        }
    }
}

/** "1.25×", as Settings and the speed choice show a speed. */
fun speedLabel(speed: Float): String {
    val hundredths = (speed * 100).toInt()
    val whole = hundredths / 100
    val rest = (hundredths % 100).toString().padStart(2, '0').trimEnd('0')
    return if (rest.isEmpty()) "$whole×" else "$whole.$rest×"
}
