package io.github.reosam.rex.android.listen

import android.app.Application
import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.robolectric.CapturingRenderersFactory
import io.github.reosam.rex.article.RewrittenPost
import io.github.reosam.rex.data.QueuedPost
import io.github.reosam.rex.listen.SpeechEngine
import io.github.reosam.rex.listen.ListenPost
import io.github.reosam.rex.listen.ListenSettings
import io.github.reosam.rex.listen.ListenState
import io.github.reosam.rex.listen.SpeechItem
import io.github.reosam.rex.listen.SpeechLanguage
import io.github.reosam.rex.listen.speechScript
import java.io.File
import java.io.RandomAccessFile

/** The app as the listening service's test sees it: posts made up here, a fake engine, a player on a fake clock. */
@UnstableApi
class ListenTestApp : Application(), ListenHost {
    override val listenState = ListenState()
    override var listenSettings = ListenSettings()
    val engine = FakeEngine()

    /** The speech player's clock, which the test runs the main thread by. */
    lateinit var clock: FakeClock
    val started = mutableListOf<Long>()

    /** Post 1: a title and one sentence. Post 2: a title and six sentences in three paragraphs. */
    var listenPostOverride: ListenPost? = null

    override fun listenPost(entryId: Long, full: Boolean?): ListenPost? = listenPostOverride ?: when (entryId) {
        1L -> ListenPost(1, "A short post", "A blog",
            speechScript("A short post", "", "", RewrittenPost("<p>One sentence.</p>"), readFootnotes = false))
        2L -> ListenPost(2, "A longer post", "A blog", speechScript("A longer post", "", "",
            RewrittenPost("<p>One. Two.</p><p>Three. Four.</p><p>Five. Six.</p>"), readFootnotes = false))
        else -> null
    }

    override fun startedListening(entryId: Long) {
        started += entryId
    }

    /** Listen next: the posts to play after the one playing. */
    val queue = ArrayDeque<Long>()

    /** Each sentence saved as where listening stopped. */
    val positions = mutableListOf<Pair<Long, Int>>()

    override fun listened(entryId: Long, sentence: Int, full: Boolean) {
        positions += entryId to sentence
    }

    /** Android Auto's lists. */
    var queued = listOf<QueuedPost>()
    var latest = listOf<QueuedPost>()
    override fun queuedPosts() = queued
    override fun latestPosts() = latest

    override fun nextToListen(finished: Long?): Pair<ListenPost, Int>? = queue.removeFirstOrNull()?.let { id -> listenPost(id, null)?.let { it to 0 } }

    override fun speedChanged(speed: Float) {
        listenSettings = listenSettings.copy(speed = speed)
    }

    override fun speechEngine(context: Context): SpeechEngine = engine

    override fun exoPlayer(context: Context): ExoPlayer {
        // The speech player as the app builds it, with Media3's test audio output and a clock that runs as fast as the test
        val clock = FakeClock(true).also { this.clock = it }
        return speechExoPlayer(context, clock, CapturingRenderersFactory(context, clock))
    }

    /** Writes a tenth of a second of silence for each sentence, or fails to so the player speaks live. */
    class FakeEngine : SpeechEngine {
        var canWriteFiles = true
        val written = mutableListOf<String>()
        val spokenLive = mutableListOf<String>()
        var released = false
        override var voiceName: String? = null

        override suspend fun ready() = true
        override fun missingVoices(languages: Set<SpeechLanguage>) = languages - SpeechLanguage.Default

        override suspend fun synthesize(item: SpeechItem, path: String): Boolean {
            if (!canWriteFiles) return false
            writeSilence(File(path), millis = 100)
            written += item.spoken
            return true
        }

        override fun speak(item: SpeechItem, rate: Float, done: () -> Unit, failed: () -> Unit) {
            spokenLive += item.spoken
            done()
        }

        override fun stopSpeaking() {}

        override fun release() {
            released = true
        }
    }

    companion object {
        /** A WAV file of [millis] of silence: 16-bit mono at 16 kHz. */
        fun writeSilence(file: File, millis: Int) {
            val rate = 16_000
            val data = rate * 2 * millis / 1000
            RandomAccessFile(file, "rw").use { f ->
                f.setLength(0)
                fun int(v: Int) = f.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
                fun short(v: Int) = f.write(byteArrayOf(v.toByte(), (v shr 8).toByte()))
                f.writeBytes("RIFF"); int(36 + data); f.writeBytes("WAVE")
                f.writeBytes("fmt "); int(16); short(1); short(1); int(rate); int(rate * 2); short(2); short(16)
                f.writeBytes("data"); int(data)
                f.write(ByteArray(data))
            }
        }
    }
}
