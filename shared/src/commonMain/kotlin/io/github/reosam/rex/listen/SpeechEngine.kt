package io.github.reosam.rex.listen

/**
 * The phone's text-to-speech as Listening uses it: sentences written to audio files, or spoken live when the
 * engine can't write files. Each sentence is read by the voice for its script (SpeechLanguage): Hindi and
 * Urdu by a Hindi or Urdu voice when one is installed, everything else by the chosen voice.
 */
interface SpeechEngine : SpeechSynthesizer {
    /** Waits for the engine to start; false when there is none or it failed to start. */
    suspend fun ready(): Boolean

    /** The voice for the default language, by name; null (or a name not installed) for the system's. */
    var voiceName: String?

    /** Of [languages], those with no installed voice: they are read by the default voice. */
    fun missingVoices(languages: Set<SpeechLanguage>): Set<SpeechLanguage>

    /** Speaks [item] live at [rate], calling [done] when it has been spoken or [failed] when it can't be. */
    fun speak(item: SpeechItem, rate: Float, done: () -> Unit, failed: () -> Unit)

    /** Stops what [speak] is saying, without calling its done. */
    fun stopSpeaking()

    fun release()
}
