package io.github.reosam.rex.listen

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// How Listening turns a script into audio (M7 Part 2): one file per sentence, made a few sentences ahead of
// the one playing and handed to the player as each is ready. Common code, so Android and iPhone queue the
// same way; the platform supplies the voice (SpeechSynthesizer), the cache folder (SpeechFiles) and the
// player, which is told of each file through [SpeechPlaylist]'s onReady.

/** The platform's text-to-speech, writing one sentence's audio to a file. */
fun interface SpeechSynthesizer {
    /**
     * Writes [item]'s spoken text, in its language's voice, to the audio file at [path]. False when the
     * engine can't write to a file; the playlist then stops making files and the player speaks live.
     */
    suspend fun synthesize(item: SpeechItem, path: String): Boolean
}

/** The speech cache: `speech/<entry>/<n>.wav` under the app's cache, as the platform keeps it. */
interface SpeechFiles {
    /** Where sentence [sentence] of post [entryId] goes; its folder exists once this returns. */
    fun path(entryId: Long, sentence: Int): String

    fun delete(path: String)

    /** Deletes the post's folder and everything in it. */
    fun deleteEntry(entryId: Long)

    /** Every file in the cache, in bytes. */
    fun totalBytes(): Long
}

/** How many sentences past the one playing are made ready. */
const val SENTENCES_AHEAD = 5

/** The speech cache stops growing past this; only the sentence playing is made then. */
const val SPEECH_CACHE_LIMIT = 50L * 1024 * 1024

/**
 * One post's sentences as audio files, kept [ahead] sentences ahead of the one playing.
 *
 * Every call is made from one thread (the player's), and [scope] runs on it too, so nothing here needs a
 * lock. The player calls [start] to begin at a sentence, [played] as it moves on to a later sentence it was
 * given, and [stop] when listening ends. Files are handed over in order through [onReady]; a file is
 * deleted once the player has moved past it, and the post's folder when it stops. When the engine can't
 * make a file, [onFailed] gets that sentence, once, and no more files are made: the player speaks the rest
 * live from there.
 */
class SpeechPlaylist(
    val entryId: Long,
    val script: SpeechScript,
    private val synthesizer: SpeechSynthesizer,
    private val files: SpeechFiles,
    private val scope: CoroutineScope,
    private val onReady: (sentence: Int, path: String) -> Unit,
    private val onFailed: (sentence: Int) -> Unit,
    private val ahead: Int = SENTENCES_AHEAD,
    private val cacheLimit: Long = SPEECH_CACHE_LIMIT,
) {
    /** The sentence playing, or about to. */
    var playing: Int = 0
        private set

    /** The next sentence to make a file for. */
    private var next: Int = 0

    /** Files handed to the player and not yet played past, in order: the sentence playing first. */
    private val handed = ArrayDeque<Pair<Int, String>>()

    /** The sentence the engine couldn't make, once it has failed. */
    var failedAt: Int? = null
        private set

    private var job: Job? = null

    /** Raised by every [start] and [stop], so a file finished for an earlier start is thrown away. */
    private var generation = 0

    /** The sentences whose files the player holds now, the one playing first. */
    val ready: List<Int> get() = handed.map { it.first }

    /** Whether every sentence from [playing] to the end has been handed over. */
    val allHanded: Boolean get() = next >= script.size

    /** Throws away what was made and starts making files from [sentence]. */
    fun start(sentence: Int) {
        cancel()
        files.deleteEntry(entryId)
        handed.clear()
        playing = sentence.coerceIn(0, maxOf(0, script.size - 1))
        next = playing
        failedAt = null
        fill()
    }

    /**
     * The player has moved on to [sentence], one of the files it holds or the one after the last: the
     * files before it are deleted and more are made.
     */
    fun played(sentence: Int) {
        while (handed.isNotEmpty() && handed.first().first < sentence) files.delete(handed.removeFirst().second)
        playing = sentence
        if (next < sentence) next = sentence
        fill()
    }

    /** Ends listening to this post: stops making files and deletes the post's folder. */
    fun stop() {
        cancel()
        handed.clear()
        files.deleteEntry(entryId)
    }

    private fun cancel() {
        generation++
        job?.cancel()
        job = null
    }

    /** Makes files until [ahead] sentences past the one playing are ready, the script ends or the engine fails. */
    private fun fill() {
        if (job?.isActive == true) return
        val gen = generation
        job = scope.launch {
            while (gen == generation && failedAt == null && next < script.size && next <= playing + ahead) {
                // A full cache makes only the sentence playing, never one ahead
                if (next > playing && files.totalBytes() >= cacheLimit) break
                val sentence = next
                val path = files.path(entryId, sentence)
                val ok = try {
                    synthesizer.synthesize(script.items[sentence], path)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
                if (gen != generation) {
                    files.delete(path)
                    break
                }
                if (!ok) {
                    files.delete(path)
                    failedAt = sentence
                    onFailed(sentence)
                    break
                }
                handed += sentence to path
                next = sentence + 1
                onReady(sentence, path)
            }
        }
    }
}
