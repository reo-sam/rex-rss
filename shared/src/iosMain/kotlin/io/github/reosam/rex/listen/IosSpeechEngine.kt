package io.github.reosam.rex.listen

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.AVFAudio.AVAudioBuffer
import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesisVoice
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechSynthesizerDelegateProtocol
import platform.AVFAudio.AVSpeechUtterance
import platform.AVFAudio.AVSpeechUtteranceDefaultSpeechRate
import platform.Foundation.NSLocale
import platform.Foundation.NSLock
import platform.Foundation.currentLocale
import platform.Foundation.localizedStringForLocaleIdentifier
import platform.darwin.NSObject
import kotlin.time.TimeSource

/**
 * iOS's own voices (M7 Part 4): each sentence written to a WAV file from the buffers AVSpeechSynthesizer
 * hands over, or spoken live. All of them work without the network; more, and better ones, are downloaded in
 * the iPhone's Settings. Call from the main thread; the buffers come on the synthesizer's own.
 */
internal class IosSpeechEngine : SpeechEngine {
    override var voiceName: String? = null

    /** Writes files. Made afresh after a sentence is cut short, whose last buffers could reach the next one. */
    private var writer: AVSpeechSynthesizer? = null

    /** The synthesizers hold their delegates only weakly. */
    private var writerDelegate: SpeechDelegate? = null
    private var speaker: AVSpeechSynthesizer? = null
    private var speakerDelegate: SpeechDelegate? = null

    /** The voice for each language, looked up once a post. */
    private val voices = mutableMapOf<String, AVSpeechSynthesisVoice?>()

    override suspend fun ready(): Boolean {
        voices.clear()
        // Listing the voices takes a moment the first time
        return withContext(Dispatchers.Default) { AVSpeechSynthesisVoice.speechVoices().isNotEmpty() }
    }

    private fun voiceFor(language: SpeechLanguage): AVSpeechSynthesisVoice? {
        val tag = language.tag ?: return defaultVoice()
        return voices.getOrPut(tag) { REGIONS[tag].orEmpty().firstNotNullOfOrNull { AVSpeechSynthesisVoice.voiceWithLanguage(it) } }
    }

    /** The voice chosen in Settings when it is installed, else iOS's own for the iPhone's language. */
    private fun defaultVoice(): AVSpeechSynthesisVoice? = voices.getOrPut(voiceName.orEmpty()) {
        voiceName?.let { AVSpeechSynthesisVoice.voiceWithIdentifier(it) } ?: AVSpeechSynthesisVoice.voiceWithLanguage(null)
    }

    override fun missingVoices(languages: Set<SpeechLanguage>): Set<SpeechLanguage> =
        languages.filter { it.tag != null && voiceFor(it) == null }.toSet()

    private fun utterance(item: SpeechItem) = AVSpeechUtterance(string = item.spoken).apply {
        voice = voiceFor(item.language) ?: defaultVoice()
    }

    override suspend fun synthesize(item: SpeechItem, path: String): Boolean {
        val take = SpeechTake()
        val synthesizer = writer ?: AVSpeechSynthesizer().also { writer = it }
        writerDelegate = SpeechDelegate { take.spoken.complete(Unit) }.also { synthesizer.delegate = it }
        val finished = try {
            withTimeoutOrNull(SENTENCE_TIMEOUT_MS) {
                synthesizer.writeUtterance(utterance(item)) { buffer -> take.add(buffer) }
                take.await()
            } ?: false
        } catch (e: CancellationException) {
            abandonWriter()
            throw e
        }
        if (!finished) {
            abandonWriter()
            return false
        }
        val parts = take.parts
        if (parts.isEmpty()) {
            // Nothing to say (a line of asterisks, say): a moment of silence. Words with no sound: a failure.
            if (item.spoken.any { it.isLetterOrDigit() }) return false
            return writeWav(path, SILENT_RATE, listOf(ByteArray(SILENT_RATE / 10 * 2)))
        }
        return writeWav(path, take.rate, parts)
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun abandonWriter() {
        writer?.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
        writer = null
        writerDelegate = null
    }

    override fun speak(item: SpeechItem, rate: Float, done: () -> Unit, failed: () -> Unit) {
        // Voices never fail aloud on iOS; with none at all there is nothing to wait for
        if (AVSpeechSynthesisVoice.speechVoices().isEmpty()) return failed()
        val synthesizer = speaker ?: AVSpeechSynthesizer().also { speaker = it }
        stopSpeaking()
        speakerDelegate = SpeechDelegate(done).also { synthesizer.delegate = it }
        synthesizer.speakUtterance(utterance(item).apply { this.rate = liveRate(rate) })
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun stopSpeaking() {
        speakerDelegate = null
        speaker?.delegate = null
        speaker?.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
    }

    override fun release() {
        stopSpeaking()
        abandonWriter()
    }

    companion object {
        /** An utterance that hasn't been written in this long never will be. */
        const val SENTENCE_TIMEOUT_MS = 30_000L
        private const val SILENT_RATE = 22_050

        /** The regions iOS may have a language's voice under, first choice first; it looks voices up by region. */
        private val REGIONS = mapOf("hi" to listOf("hi-IN"), "ur" to listOf("ur-PK", "ur-IN"))

        /**
         * iOS's rate for a speed, live only (files play at any speed exactly): its scale runs from 0 to 1 with
         * the voice's own speed at a half, and rises faster than the number does.
         */
        fun liveRate(speed: Float): Float =
            if (speed <= 1f) AVSpeechUtteranceDefaultSpeechRate * speed
            else AVSpeechUtteranceDefaultSpeechRate + (speed - 1f) * 0.15f
    }
}

/** One sentence's audio as it arrives, on the synthesizer's thread. */
private class SpeechTake {
    private val lock = NSLock()
    private val got = mutableListOf<ByteArray>()
    private var lastAt = TimeSource.Monotonic.markNow()

    /** The audio is all here: iOS marks the end with an empty buffer. */
    private val ended = CompletableDeferred<Unit>()

    /** The synthesizer says it has finished, which it may say before the last buffers arrive. */
    val spoken = CompletableDeferred<Unit>()

    var rate = 0
        private set

    val parts: List<ByteArray> get() = locked { got.toList() }

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try { return block() } finally { lock.unlock() }
    }

    fun add(buffer: AVAudioBuffer?) {
        val samples = buffer?.samples()
        if (samples == null) {
            ended.complete(Unit)
            return
        }
        locked {
            rate = samples.rate
            got += samples.bytes
            lastAt = TimeSource.Monotonic.markNow()
        }
    }

    /** Waits for the end; without the empty buffer, for a second without another after the synthesizer has finished. */
    suspend fun await(): Boolean {
        select {
            ended.onAwait {}
            spoken.onAwait {}
        }
        while (!ended.isCompleted && locked { lastAt.elapsedNow().inWholeMilliseconds } < QUIET_MS) delay(50)
        return true
    }

    private companion object {
        const val QUIET_MS = 1_000L
    }
}

private class SpeechDelegate(private val finished: () -> Unit) : NSObject(), AVSpeechSynthesizerDelegateProtocol {
    @ObjCSignatureOverride
    override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didFinishSpeechUtterance: AVSpeechUtterance) = finished()
}

/** The voices offered in Settings, by language and then name; the joke voices are left out. */
internal fun iosVoices(): List<SpeechVoice> {
    val locale = NSLocale.currentLocale
    return AVSpeechSynthesisVoice.speechVoices().filterIsInstance<AVSpeechSynthesisVoice>()
        .filterNot { isNovelty(it.identifier) }
        .map { SpeechVoice(it.identifier, "${locale.localizedStringForLocaleIdentifier(it.language)} · ${it.name}") }
        .sortedBy { it.label }
}

/** Bells, Bubbles, Zarvox and the like, by the names iOS gives them. */
internal fun isNovelty(identifier: String): Boolean = identifier.startsWith("com.apple.speech.synthesis.voice.")
