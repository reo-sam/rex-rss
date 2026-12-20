package io.github.reosam.rex.android.listen

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import io.github.reosam.rex.listen.SpeechItem
import io.github.reosam.rex.listen.SpeechLanguage
import io.github.reosam.rex.listen.SpeechSynthesizer
import io.github.reosam.rex.listen.SpeechVoice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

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

/** Every installed voice that needs no network, for Settings → Listening; names sorted as shown. */
fun offlineVoices(tts: TextToSpeech): List<SpeechVoice> {
    val voices = runCatching { tts.voices }.getOrNull().orEmpty().filter { it.isOffline() }
    // Engines name voices in their own code ("en-gb-x-gba-local"): the language and country make the label,
    // numbered within each language so voices of one language can be told apart
    return voices.groupBy { it.locale.displayName }.toSortedMap().flatMap { (language, group) ->
        group.sortedBy { it.name }.mapIndexed { i, v ->
            SpeechVoice(v.name, if (group.size == 1) language else "$language · ${i + 1}")
        }
    }
}

private fun Voice.isOffline(): Boolean =
    !isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features.orEmpty()

/** Android's TextToSpeech. Call from the main thread; the engine's own callbacks come on its threads. */
class TtsSpeechEngine(context: Context) : SpeechEngine {
    private val started = CompletableDeferred<Boolean>()
    private val tts = TextToSpeech(context.applicationContext) { status -> started.complete(status == TextToSpeech.SUCCESS) }
    private val ids = AtomicInteger()

    /** Utterances waiting for the engine: true when written or spoken, false when it failed. */
    private val waiting = ConcurrentHashMap<String, (Boolean) -> Unit>()

    override var voiceName: String? = null

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) {}
            override fun onDone(utteranceId: String) { waiting.remove(utteranceId)?.invoke(true) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) { waiting.remove(utteranceId)?.invoke(false) }
            override fun onError(utteranceId: String, errorCode: Int) { waiting.remove(utteranceId)?.invoke(false) }
            override fun onStop(utteranceId: String, interrupted: Boolean) { waiting.remove(utteranceId) }
        })
    }

    override suspend fun ready(): Boolean = withTimeoutOrNull(START_TIMEOUT_MS) { started.await() } ?: false

    private val offline: List<Voice> by lazy { runCatching { tts.voices }.getOrNull().orEmpty().filter { it.isOffline() } }

    /** The best installed voice for [language], or null when there is none. */
    private fun voiceFor(language: String): Voice? =
        offline.filter { it.locale.language == Locale(language).language }.maxByOrNull { it.quality }

    /** The voice for the default language: the chosen one when installed, else the system's (or a local one like it). */
    private fun defaultVoice(): Voice? {
        voiceName?.let { name -> offline.firstOrNull { it.name == name }?.let { return it } }
        val system = runCatching { tts.defaultVoice }.getOrNull() ?: return null
        if (system.isOffline()) return system
        return offline.filter { it.locale == system.locale }.maxByOrNull { it.quality }
            ?: offline.filter { it.locale.language == system.locale.language }.maxByOrNull { it.quality }
            ?: system
    }

    private var current: Voice? = null

    private fun useVoiceFor(item: SpeechItem) {
        val voice = item.language.tag?.let { voiceFor(it) } ?: defaultVoice() ?: return
        if (voice != current) {
            runCatching { tts.voice = voice }
            current = voice
        }
    }

    override fun missingVoices(languages: Set<SpeechLanguage>): Set<SpeechLanguage> =
        languages.filter { lang -> lang.tag != null && voiceFor(lang.tag!!) == null }.toSet()

    override suspend fun synthesize(item: SpeechItem, path: String): Boolean {
        if (!ready()) return false
        useVoiceFor(item)
        tts.setSpeechRate(1f)
        val file = File(path)
        file.delete()
        val id = "file-${ids.incrementAndGet()}"
        val ok = withTimeoutOrNull(SENTENCE_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                waiting[id] = { ok -> if (cont.isActive) cont.resume(ok) }
                cont.invokeOnCancellation { waiting.remove(id); tts.stop() }
                if (tts.synthesizeToFile(item.spoken, Bundle(), file, id) != TextToSpeech.SUCCESS) {
                    waiting.remove(id)
                    cont.resume(false)
                }
            }
        } ?: false
        // A file the engine said it wrote but left empty (or only a header) can't be played either
        return ok && file.length() > WAV_HEADER_BYTES
    }

    override fun speak(item: SpeechItem, rate: Float, done: () -> Unit, failed: () -> Unit) {
        useVoiceFor(item)
        tts.setSpeechRate(rate)
        val id = "live-${ids.incrementAndGet()}"
        waiting[id] = { ok -> if (ok) done() else failed() }
        if (tts.speak(item.spoken, TextToSpeech.QUEUE_FLUSH, Bundle(), id) != TextToSpeech.SUCCESS) {
            waiting.remove(id)
            failed()
        }
    }

    override fun stopSpeaking() {
        waiting.keys.filter { it.startsWith("live-") }.forEach { waiting.remove(it) }
        tts.stop()
    }

    override fun release() {
        waiting.clear()
        runCatching { tts.stop() }
        runCatching { tts.shutdown() }
    }

    companion object {
        const val START_TIMEOUT_MS = 10_000L

        /** An engine that hasn't written a sentence in this long has stopped answering. */
        const val SENTENCE_TIMEOUT_MS = 30_000L

        /** A WAV file's header; a file no longer than this has no sound in it. */
        const val WAV_HEADER_BYTES = 44L
    }
}
