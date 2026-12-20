package io.github.reosam.rex.listen

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpeechPlaylistTest {
    /** The cache as a map of paths to sizes. */
    private class FakeFiles : SpeechFiles {
        val files = linkedMapOf<String, Long>()
        val deletedEntries = mutableListOf<Long>()
        override fun path(entryId: Long, sentence: Int) = "speech/$entryId/$sentence.wav"
        override fun delete(path: String) { files.remove(path) }
        override fun deleteEntry(entryId: Long) {
            deletedEntries += entryId
            files.keys.removeAll { it.startsWith("speech/$entryId/") }
        }
        override fun totalBytes() = files.values.sum()
    }

    /** An engine that takes 10 ms a sentence and writes [bytes] bytes, failing at the sentences in [failAt]. */
    private class FakeEngine(val files: FakeFiles, val bytes: Long = 1000, val failAt: Set<Int> = emptySet()) : SpeechSynthesizer {
        val spoken = mutableListOf<String>()
        override suspend fun synthesize(item: SpeechItem, path: String): Boolean {
            delay(10)
            val n = path.substringAfterLast('/').substringBefore('.').toInt()
            if (n in failAt) return false
            spoken += item.spoken
            files.files[path] = bytes
            return true
        }
    }

    private fun script(n: Int) = SpeechScript((0 until n).map { SpeechItem("Sentence $it.", "Sentence $it.", it / 3, SpeechLanguage.Default) })

    private class Run(val playlist: SpeechPlaylist, val files: FakeFiles, val engine: FakeEngine) {
        val ready = mutableListOf<Int>()
        val failed = mutableListOf<Int>()
    }

    private fun TestScope.playlist(
        sentences: Int,
        bytes: Long = 1000,
        failAt: Set<Int> = emptySet(),
        limit: Long = SPEECH_CACHE_LIMIT,
    ): Run {
        val files = FakeFiles()
        val engine = FakeEngine(files, bytes, failAt)
        lateinit var run: Run
        val playlist = SpeechPlaylist(
            7, script(sentences), engine, files, CoroutineScope(StandardTestDispatcher(testScheduler)),
            onReady = { n, path ->
                assertTrue(path in files.files, "the file is written before the player gets it")
                run.ready += n
            },
            onFailed = { run.failed += it },
            cacheLimit = limit,
        )
        run = Run(playlist, files, engine)
        return run
    }

    @Test
    fun makesTheSentencePlayingAndFiveAheadInOrder() = runTest {
        val r = playlist(20)
        r.playlist.start(0)
        advanceUntilIdle()
        assertEquals((0..5).toList(), r.ready)
        assertEquals((0..5).map { "speech/7/$it.wav" }, r.files.files.keys.toList())
        assertEquals((0..5).map { "Sentence $it." }, r.engine.spoken)
    }

    @Test
    fun aPlayedFileIsDeletedAndTheNextOneMade() = runTest {
        val r = playlist(20)
        r.playlist.start(0)
        advanceUntilIdle()
        r.playlist.played(1)
        advanceUntilIdle()
        assertEquals((0..6).toList(), r.ready)
        assertEquals((1..6).map { "speech/7/$it.wav" }, r.files.files.keys.toList())
        assertEquals((1..6).toList(), r.playlist.ready)
        // Skipping ahead within the files the player holds drops the ones passed over
        r.playlist.played(4)
        advanceUntilIdle()
        assertEquals((4..9).toList(), r.playlist.ready)
        assertEquals((4..9).map { "speech/7/$it.wav" }, r.files.files.keys.toList())
    }

    @Test
    fun theLastSentencesAreMadeAndNothingBeyond() = runTest {
        val r = playlist(4)
        r.playlist.start(0)
        advanceUntilIdle()
        assertEquals(listOf(0, 1, 2, 3), r.ready)
        assertTrue(r.playlist.allHanded)
        r.playlist.played(3)
        r.playlist.played(4) // past the end
        advanceUntilIdle()
        assertTrue(r.files.files.isEmpty())
        assertEquals(listOf(0, 1, 2, 3), r.ready)
    }

    @Test
    fun startingElsewhereThrowsAwayWhatWasMade() = runTest {
        val r = playlist(30)
        r.playlist.start(0)
        advanceUntilIdle()
        r.ready.clear()
        r.playlist.start(20)
        advanceUntilIdle()
        assertEquals((20..25).toList(), r.ready)
        assertEquals((20..25).map { "speech/7/$it.wav" }, r.files.files.keys.toList())
        assertEquals(20, r.playlist.playing)
    }

    @Test
    fun aStartWhileAFileIsBeingMadeDropsThatFile() = runTest {
        val r = playlist(30)
        r.playlist.start(0)
        // Halfway through the first sentence's 10 ms
        testScheduler.advanceTimeBy(5)
        r.playlist.start(10)
        advanceUntilIdle()
        assertEquals((10..15).toList(), r.ready)
        assertTrue(r.files.files.keys.none { it == "speech/7/0.wav" })
    }

    @Test
    fun stoppingDeletesThePostsFolder() = runTest {
        val r = playlist(20)
        r.playlist.start(3)
        advanceUntilIdle()
        r.playlist.stop()
        advanceUntilIdle()
        assertTrue(r.files.files.isEmpty())
        assertEquals(listOf(7L, 7L), r.files.deletedEntries) // once on starting, once on stopping
        assertTrue(r.playlist.ready.isEmpty())
    }

    @Test
    fun aFullCacheMakesOnlyTheSentencePlaying() = runTest {
        // 1 MB a sentence against a 3 MB limit: three files, then only the one playing
        val r = playlist(20, bytes = 1_000_000, limit = 3_000_000)
        r.playlist.start(0)
        advanceUntilIdle()
        assertEquals(listOf(0, 1, 2), r.ready)
        r.playlist.played(1)
        advanceUntilIdle()
        assertEquals(listOf(0, 1, 2, 3), r.ready)
        assertTrue(r.files.totalBytes() <= 3_000_000)
        // Jumping past what is ready, with the cache full of another post's files, still makes the one to play
        r.files.files["speech/8/0.wav"] = 5_000_000
        r.playlist.start(10)
        advanceUntilIdle()
        assertEquals(10, r.ready.last())
        assertEquals(listOf("speech/8/0.wav", "speech/7/10.wav"), r.files.files.keys.toList())
    }

    @Test
    fun anEngineThatCantWriteFilesIsReportedOnceAndNothingMoreIsMade() = runTest {
        val r = playlist(20, failAt = setOf(3))
        r.playlist.start(0)
        advanceUntilIdle()
        assertEquals(listOf(0, 1, 2), r.ready)
        assertEquals(listOf(3), r.failed)
        assertEquals(3, r.playlist.failedAt)
        r.playlist.played(2)
        advanceUntilIdle()
        assertEquals(listOf(3), r.failed)
        assertEquals(listOf(0, 1, 2), r.ready)
        assertTrue("speech/7/3.wav" !in r.files.files)
        // A new start tries files again
        r.playlist.start(5)
        advanceUntilIdle()
        assertNull(r.playlist.failedAt)
        assertEquals((5..10).toList(), r.ready.drop(3))
    }

    @Test
    fun anEngineThatThrowsCountsAsOneThatCant() = runTest {
        val files = FakeFiles()
        val failed = CompletableDeferred<Int>()
        val p = SpeechPlaylist(1, script(3), { _, _ -> error("engine gone") }, files, backgroundScope,
            onReady = { _, _ -> }, onFailed = { failed.complete(it) })
        p.start(0)
        assertEquals(0, failed.await())
    }

    @Test
    fun speedsAndSettingsLines() {
        assertEquals(1.25f, ListenSettings.speedOf(1.3f))
        assertEquals(2f, ListenSettings.speedOf(5f))
        assertEquals(0.75f, ListenSettings.speedOf(0f))
        assertEquals(listOf("0.75×", "1×", "1.25×", "1.5×", "1.75×", "2×"), ListenSettings.SPEEDS.map(::speedLabel))
        val s = ListenSettings(voice = "hi-in-x-hic;local", speed = 1.5f, readFootnotes = true)
        assertEquals(s, ListenSettings.decode(s.encode()))
        assertEquals(ListenSettings(), ListenSettings.decode(null))
        assertEquals(ListenSettings(), ListenSettings.decode("nonsense"))
        assertEquals(ListenSettings(speed = 1.75f), ListenSettings.decode("1.75;0;"))
    }

    @Test
    fun theSampleHasATitleAndSentences() {
        val s = sampleScript()
        assertEquals("Listening in Rex", s.items.first().spoken)
        assertTrue(s.size >= 3)
        assertTrue(s.items.all { it.spoken.isNotBlank() && it.spoken.length <= SPEECH_LIMIT })
    }
}
