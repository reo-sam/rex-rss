package io.github.reosam.rex.android.listen

import android.os.Bundle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.RobolectricUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper
import java.io.File

/**
 * The listening service on the computer (Robolectric): it starts, plays a script through a fake engine and
 * ExoPlayer on a fake clock, cleans up its files and stops.
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ListenTestApp::class)
class ListenServiceTest {
    @get:Rule
    val hang = StackDumpOnHang()

    @get:Rule
    val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private fun listen(entryId: Long, sentence: Int = 0) = Bundle().apply {
        putLong(ListenService.ARG_ENTRY, entryId)
        putInt(ListenService.ARG_SENTENCE, sentence)
    }

    /** The sentences the player moved to, in order. */
    private fun sentencesPlayed(player: Player): MutableList<Int> {
        val played = mutableListOf<Int>()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                played += player.currentMediaItemIndex
            }
        })
        return played
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /**
     * Destroys the service as Android would. Called directly: Robolectric's own destroy() then runs the main
     * thread until idle, which the player's fake clock never lets it be.
     */
    private fun stop(service: ListenService) = service.onDestroy()

    /** Runs the main thread, and the player's fake clock with it, until [done] holds; fails after 30 s of player time. */
    private fun runUntil(app: ListenTestApp, done: () -> Boolean) =
        RobolectricUtil.runMainLooperUntil({ done() }, 30_000, app.clock)

    @Test
    fun startsPlaysATwoSentenceScriptToTheEndAndStops() {
        val service = Robolectric.buildService(ListenService::class.java).create()
        val app = service.get().application as ListenTestApp
        val player = service.get().player
        val played = sentencesPlayed(player)
        val speech = File(service.get().cacheDir, "speech")

        assertTrue(service.get().command(ListenService.ACTION_LISTEN, listen(1)))
        runUntil(app) { player.playbackState != Player.STATE_IDLE && app.listenState.now.value != null }
        assertEquals(listOf(1L), app.started) // marked read on starting
        assertEquals(1L, app.listenState.now.value?.entryId)
        assertEquals("A short post", player.mediaMetadata.title)
        assertTrue(player.playWhenReady)

        runUntil(app) { player.playbackState == Player.STATE_ENDED }
        assertEquals(listOf("A short post", "One sentence."), app.engine.written)
        assertTrue("played both sentences: $played", played.contains(1))
        assertEquals(1, player.currentMediaItemIndex)
        assertTrue(app.engine.spokenLive.isEmpty())
        // The end: nothing playing, the post's files gone
        assertNull(app.listenState.now.value)
        assertFalse(File(speech, "1").exists())

        stop(service.get())
        assertTrue(app.engine.released)
        assertNull(app.listenState.now.value)
    }

    @Test
    fun aQueuedPostPlaysOnAndEachSentenceIsSavedAsThePlaceListeningStopped() {
        val service = Robolectric.buildService(ListenService::class.java).create()
        val app = service.get().application as ListenTestApp
        app.engine.canWriteFiles = false // live: one sentence after another, as fast as the test runs
        app.queue += 2L
        val player = service.get().player
        service.get().command(ListenService.ACTION_LISTEN, listen(1))
        runUntil(app) { app.listenState.now.value?.entryId == 2L }
        assertEquals(listOf(1L, 2L), app.started) // the queued post is marked read as it starts
        assertTrue(app.queue.isEmpty())
        runUntil(app) { player.playbackState == Player.STATE_ENDED }
        assertEquals(listOf("A short post", "One sentence.", "A longer post", "One.", "Two.", "Three.", "Four.", "Five.", "Six."),
            app.engine.spokenLive)
        assertEquals(listOf(1L to 0, 1L to 1, 2L to 0, 2L to 1, 2L to 2, 2L to 3, 2L to 4, 2L to 5, 2L to 6), app.positions)
        stop(service.get())
    }

    @Test
    fun anEngineThatCantWriteFilesSpeaksLiveWithTheSameSentences() {
        val service = Robolectric.buildService(ListenService::class.java).create()
        val app = service.get().application as ListenTestApp
        app.engine.canWriteFiles = false
        val player = service.get().player

        service.get().command(ListenService.ACTION_LISTEN, listen(2))
        runUntil(app) { player.playbackState == Player.STATE_ENDED }
        assertEquals(listOf("A longer post", "One.", "Two.", "Three.", "Four.", "Five.", "Six."), app.engine.spokenLive)
        assertEquals(6, player.currentMediaItemIndex)
        stop(service.get())
    }

    @Test
    fun previousNextAndParagraphsMoveBySentenceAndParagraph() {
        val service = Robolectric.buildService(ListenService::class.java).create()
        val app = service.get().application as ListenTestApp
        app.engine.canWriteFiles = false // live, so the sentence changes only when asked
        val player = service.get().player
        service.get().command(ListenService.ACTION_LISTEN, listen(2, sentence = 3))
        player.pause()
        idle()
        assertEquals(3, player.currentMediaItemIndex) // "Three."
        player.seekToNext()
        assertEquals(4, player.currentMediaItemIndex)
        player.seekToPrevious()
        assertEquals(3, player.currentMediaItemIndex)
        service.get().command(ListenService.ACTION_PARAGRAPH_FORWARD, Bundle.EMPTY)
        assertEquals(5, player.currentMediaItemIndex) // "Five."
        service.get().command(ListenService.ACTION_PARAGRAPH_BACK, Bundle.EMPTY)
        assertEquals(3, player.currentMediaItemIndex) // back to the start of the paragraph before
        player.setPlaybackSpeed(1.6f)
        assertEquals(1.5f, player.playbackParameters.speed)
        assertEquals(1.5f, app.listenSettings.speed)
        service.get().command(ListenService.ACTION_STOP, Bundle.EMPTY)
        idle()
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertNull(app.listenState.now.value)
        stop(service.get())
    }

    @Test
    fun aMissingVoiceIsReportedForTheReader() {
        val service = Robolectric.buildService(ListenService::class.java).create()
        val app = service.get().application as ListenTestApp
        app.listenPostOverride = io.github.reosam.rex.listen.ListenPost(3, "हिंदी", "A blog",
            io.github.reosam.rex.listen.speechScript("Title", "", "",
                io.github.reosam.rex.article.RewrittenPost("<p>यह एक वाक्य है।</p>"), readFootnotes = false))
        service.get().command(ListenService.ACTION_LISTEN, listen(3))
        runUntil(app) { app.listenState.missingVoices.value.isNotEmpty() }
        assertEquals(setOf(io.github.reosam.rex.listen.SpeechLanguage.Hindi), app.listenState.missingVoices.value)
        stop(service.get())
    }
}
