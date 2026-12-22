package io.github.reosam.rex.listen

import io.github.reosam.rex.GOOD_KEY
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.sync.FakeFeedSource
import io.github.reosam.rex.testApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** M7 Part 4: the iPhone's player, from a post's script to its queue of files, with a fake synthesiser and a fake audio player. */
class SentencePlayerTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    /** The cache as a set of paths. */
    private class FakeFiles : SpeechFiles {
        val files = linkedSetOf<String>()
        override fun path(entryId: Long, sentence: Int) = "speech/$entryId/$sentence.wav"
        override fun delete(path: String) { files.remove(path) }
        override fun deleteEntry(entryId: Long) { files.removeAll { it.startsWith("speech/$entryId/") } }
        override fun totalBytes() = files.size * 1000L
    }

    /** Takes 10 ms a sentence; fails to write the sentences in [failAt], and to speak at all when [mute]. */
    private class FakeEngine(val files: FakeFiles) : SpeechEngine {
        var failAt = setOf<Int>()
        var mute = false
        var installed = SpeechLanguage.entries.toSet()
        val spokenLive = mutableListOf<String>()
        var liveDone: (() -> Unit)? = null
        override var voiceName: String? = null
        override suspend fun ready() = true
        override fun missingVoices(languages: Set<SpeechLanguage>) = languages - installed
        override suspend fun synthesize(item: SpeechItem, path: String): Boolean {
            delay(10)
            if (path.substringAfterLast('/').substringBefore('.').toInt() in failAt) return false
            files.files += path
            return true
        }
        override fun speak(item: SpeechItem, rate: Float, done: () -> Unit, failed: () -> Unit) {
            if (mute) return failed()
            spokenLive += item.spoken
            liveDone = done
        }
        override fun stopSpeaking() { liveDone = null }
        override fun release() {}
    }

    /** Holds the files it is given and plays the first; [finish] ends it. */
    private class FakeAudio : SentenceAudio {
        override var listener: SentenceAudio.Listener? = null
        override var speed = 1f
        override var positionMs = 0L
        val held = mutableListOf<Int>()
        val silences = mutableMapOf<Int, Int>()
        var active = false
        var running = false
        var restarts = 0
        override fun activate() { active = true }
        override fun deactivate() { active = false }
        override fun add(sentence: Int, path: String, silenceMs: Int) { held += sentence; silences[sentence] = silenceMs }
        override fun setPlaying(playing: Boolean) { running = playing }
        override fun restart() { restarts++; positionMs = 0 }
        override fun skipTo(sentence: Int) { while (held.first() < sentence) held.removeAt(0) }
        override fun clear() { held.clear() }

        /** The sentence playing plays to its end. */
        fun finish() {
            check(running) { "paused" }
            listener!!.ended(held.removeAt(0))
        }
    }

    private class Run(val rex: RexApp, val player: SentencePlayer, val audio: FakeAudio, val engine: FakeEngine, val files: FakeFiles, val started: List<Long>) {
        val current get() = rex.listening.now.value
    }

    private suspend fun TestScope.run(prepare: (RexApp) -> Unit = {}): Run {
        val rex = testApp(FakeFeedSource().apply {
            addFeed(1, "A blog"); addFeed(2, "Another blog")
            addEntry(11, 1, published = now - 1 * hour, content = "<p>One. Two.</p><p>Three. Four.</p><p>Five. Six.</p><p>Seven. Eight.</p>")
            addEntry(12, 1, published = now - 2 * hour, content = "<p>An older post.</p>")
            addEntry(21, 2, published = now - 3 * hour, content = "<p>Another blog's post. यह हिन्दी है।</p>")
        }, now = { now }).also { it.signIn("http://100.64.0.1", GOOD_KEY); it.sync() }
        prepare(rex)
        val files = FakeFiles()
        val engine = FakeEngine(files)
        val audio = FakeAudio()
        val started = mutableListOf<Long>()
        val player = SentencePlayer(rex, engine, files, audio, CoroutineScope(StandardTestDispatcher(testScheduler)), onStarted = { started += it })
        return Run(rex, player, audio, engine, files, started)
    }

    @Test
    fun aPostPlaysFromItsScriptAFewSentencesAhead() = runTest {
        val r = run()
        val script = r.rex.speechScriptFor(11)!!.script
        r.player.listen(11)
        assertTrue(r.player.waiting, "nothing to play until the first file is made")
        assertTrue(r.audio.active)
        advanceUntilIdle()
        assertFalse(r.player.waiting)
        assertEquals((0..5).toList(), r.audio.held, "the sentence playing and five ahead")
        assertEquals(6, r.files.files.size)
        assertTrue(r.rex.repo.post(11)!!.read, "marked read as it starts")
        assertEquals(listOf(11L), r.started)
        assertEquals(script.items[0].pageText, r.current!!.pageText)

        r.audio.finish()
        advanceUntilIdle()
        assertEquals(1, r.current!!.sentence)
        assertEquals((1..6).toList(), r.audio.held)
        assertFalse("speech/11/0.wav" in r.files.files, "a file is deleted once it has played")
        assertEquals(1, r.rex.repo.listenPosition(11)!!.sentence)
        // The silence after each sentence, by whether its paragraph ends there
        assertEquals((0..6).map { script.pauseAfterMs(it, SentencePause.MEDIUM) }, (0..6).map { r.audio.silences[it] })
    }

    @Test
    fun aSentenceWaitsForItsFileWhenThePlayerCatchesUp() = runTest {
        val r = run()
        r.player.listen(11)
        advanceTimeBy(11)
        assertEquals(listOf(0), r.audio.held)
        r.audio.finish()
        assertTrue(r.player.waiting)
        assertTrue(r.current!!.playing, "still playing to whoever looks: the file is on its way")
        advanceTimeBy(10)
        assertFalse(r.player.waiting)
        assertEquals(1, r.audio.held.first())
        assertTrue(r.audio.running)
    }

    @Test
    fun atTheEndTheQueuePlaysOnThenTheSameBlogThenItStops() = runTest {
        val r = run { it.listenNext(21) }
        val last = r.rex.speechScriptFor(11)!!.script.size - 1
        r.player.listen(11, last)
        advanceUntilIdle()
        r.audio.finish()
        advanceUntilIdle()
        assertEquals(21, r.current!!.entryId, "the queued post first")
        assertEquals(emptyList(), r.rex.listenQueue.value)
        assertTrue(r.audio.active, "the sound is kept between posts, so iOS lets Rex go on with the screen off")
        r.player.listen(11, last)
        advanceUntilIdle()
        r.audio.finish()
        advanceUntilIdle()
        assertEquals(12, r.current!!.entryId, "then the blog's next older post")
        while (r.current != null) { r.audio.finish(); advanceUntilIdle() }
        assertFalse(r.audio.active, "nothing left: other apps get the sound back")
        assertEquals(emptySet(), r.files.files, "and no files are left")
        assertEquals(listOf(11L, 21L, 11L, 12L), r.started)
    }

    @Test
    fun backAndForwardGoBySentence() = runTest {
        val r = run()
        r.player.listen(11)
        advanceUntilIdle()
        r.player.next()
        advanceUntilIdle()
        assertEquals((1..6).toList(), r.audio.held, "a sentence it holds plays at once")
        r.audio.positionMs = 2_500
        r.player.previous()
        assertEquals(1 to 1, r.audio.restarts to r.current!!.sentence, "well into a sentence: that sentence again")
        r.player.previous()
        assertEquals(0, r.current!!.sentence)
        assertTrue(r.player.waiting, "its file was deleted, so it is made again")
        advanceUntilIdle()
        assertEquals((0..5).toList(), r.audio.held)
        r.player.previous()
        assertEquals(0, r.current!!.sentence)
        val last = r.player.post!!.script.size - 1
        r.player.listen(11, last)
        advanceUntilIdle()
        r.player.next()
        assertEquals(last, r.current!!.sentence, "nothing after the last sentence")
    }

    @Test
    fun pausingWhileTheFileIsMadeStaysPaused() = runTest {
        val r = run()
        r.player.listen(11)
        r.player.setPlaying(false)
        advanceUntilIdle()
        assertFalse(r.audio.running)
        assertFalse(r.current!!.playing)
        r.player.setPlaying(true)
        assertTrue(r.audio.running)
    }

    @Test
    fun aCallPausesAndListeningGoesOnAfterIt() = runTest {
        val r = run()
        r.player.listen(11)
        advanceUntilIdle()
        r.audio.listener!!.interrupted(mayResume = true)
        assertFalse(r.current!!.playing)
        r.audio.listener!!.interruptionOver()
        assertTrue(r.current!!.playing)
        // Paused by hand before or during the call, it stays paused
        r.player.setPlaying(false)
        r.audio.listener!!.interrupted(mayResume = true)
        r.audio.listener!!.interruptionOver()
        assertFalse(r.current!!.playing)
        // Headphones unplugged: paused until played again
        r.player.setPlaying(true)
        r.audio.listener!!.interrupted(mayResume = false)
        r.audio.listener!!.interruptionOver()
        assertFalse(r.current!!.playing)
    }

    @Test
    fun whenAFileCantBeMadeTheRestIsSpokenLive() = runTest {
        val r = run()
        r.engine.failAt = setOf(2)
        val script = r.rex.speechScriptFor(11)!!.script
        r.player.listen(11)
        advanceUntilIdle()
        assertEquals(listOf(0, 1), r.audio.held)
        assertFalse(r.current!!.live, "what was made plays first")
        r.audio.finish(); r.audio.finish()
        assertTrue(r.current!!.live)
        assertEquals(2, r.current!!.sentence)
        r.engine.liveDone!!()
        advanceUntilIdle()
        assertEquals(3, r.current!!.sentence)
        assertEquals(listOf(script.items[2].spoken, script.items[3].spoken), r.engine.spokenLive)
        // Pausing stops the voice; playing starts the sentence again
        r.player.setPlaying(false)
        assertNull(r.engine.liveDone)
        r.player.setPlaying(true)
        assertEquals(script.items[3].spoken, r.engine.spokenLive.last())
        r.player.previous()
        assertEquals(script.items[2].spoken, r.engine.spokenLive.last())
        assertEquals(emptySet(), r.files.files)
    }

    @Test
    fun aFileThatWontPlayIsSpokenLive() = runTest {
        val r = run()
        r.player.listen(11)
        advanceUntilIdle()
        r.audio.listener!!.failed()
        assertTrue(r.current!!.live)
        assertEquals(1, r.engine.spokenLive.size)
        assertEquals(emptyList(), r.audio.held)
    }

    @Test
    fun withNoVoiceAtAllItStopsAndSaysWhy() = runTest {
        val r = run()
        r.engine.failAt = setOf(0)
        r.engine.mute = true
        r.player.listen(11)
        advanceUntilIdle()
        assertNull(r.current)
        assertNotNull(r.rex.listening.problem.value)
        assertFalse(r.audio.active)
    }

    @Test
    fun theVoiceSpeedAndMissingVoicesComeFromSettingsAndThePhone() = runTest {
        val r = run { it.repo.listenSettings = ListenSettings(voice = "a voice", speed = 1.5f) }
        r.engine.installed = setOf(SpeechLanguage.Default)
        r.player.listen(21)
        advanceUntilIdle()
        assertEquals("a voice", r.engine.voiceName)
        assertEquals(1.5f, r.audio.speed)
        assertEquals(setOf(SpeechLanguage.Hindi), r.rex.listening.missingVoices.value)
        r.player.changeSpeed(1.27f)
        assertEquals(1.25f, r.audio.speed)
        assertEquals(1.25f, r.rex.repo.listenSettings.speed)
    }

    @Test
    fun theSampleMarksNothingAndNothingFollowsIt() = runTest {
        val r = run { it.listenNext(21) }
        r.player.open(samplePost())
        advanceUntilIdle()
        while (r.current != null) { r.audio.finish(); advanceUntilIdle() }
        assertEquals(emptyList(), r.started)
        assertEquals(listOf(21L), r.rex.listenQueue.value.map { it.entryId })
    }

    @Test
    fun startingAnotherPostKeepsTheFirstOnesPlace() = runTest {
        val r = run()
        r.player.listen(11, 3)
        advanceUntilIdle()
        r.player.listen(21)
        advanceUntilIdle()
        assertEquals(3, r.rex.repo.listenPosition(11)!!.sentence)
        assertTrue(r.files.files.all { it.startsWith("speech/21/") })
        r.player.stop()
        assertNull(r.current)
        assertEquals(emptySet(), r.files.files)
    }
}
