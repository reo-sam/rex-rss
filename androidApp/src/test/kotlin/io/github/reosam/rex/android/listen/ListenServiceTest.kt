package io.github.reosam.rex.android.listen

import android.os.Bundle
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import io.github.reosam.rex.data.QueuedPost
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
import org.robolectric.android.controller.ServiceController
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

    /**
     * Runs the main thread's waiting tasks, at most [max] of them. Not ShadowLooper.idle(): with a player on
     * an auto-advancing fake clock, idle() runs for as long as the player has work, which can be for ever.
     */
    private fun settle(max: Int = 2_000) {
        val looper = shadowOf(Looper.getMainLooper())
        repeat(max) {
            if (looper.isIdle) return
            looper.runOneTask()
        }
    }

    /**
     * The service, created as Android creates it. Not ServiceController.create(), which then idles the main
     * thread: a player's fake clock, this test's or one left by the test before, can keep that going for ever.
     */
    private fun created(): ServiceController<ListenService> =
        Robolectric.buildService(ListenService::class.java).also { it.get().onCreate() }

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
        val service = created()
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
        val service = created()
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

    private fun controller(packageName: String, uid: Int, trusted: Boolean = false) =
        MediaSession.ControllerInfo.createTestOnlyControllerInfo(packageName, 4242, uid,
            MediaLibraryInfo.VERSION_INT, MediaSession.ControllerInfo.LEGACY_CONTROLLER_INTERFACE_VERSION,
            trusted, Bundle.EMPTY, /* isPackageNameVerified = */ true)

    @Test
    fun onlyRexTheSystemAndAndroidAutoMayConnect() {
        val service = created().get()
        try {
            val session = service.session!!
            // Robolectric has no platform key: a made-up system app stands in for the phone's own apps
            service.isPlatformSigned = { it == "com.example.platformapp" }
            fun accepted(info: MediaSession.ControllerInfo) = service.callback.onConnect(session, info).isAccepted
            // Another app on the phone, which would read the queue's titles
            assertFalse(accepted(controller("com.example.reader", 10_123)))
            // Android Auto
            assertTrue(accepted(controller("com.google.android.projection.gearhead", 10_124)))
            // System UI and the system
            assertTrue(accepted(controller("com.android.systemui", 10_125)))
            assertTrue(accepted(controller("com.example.anything", android.os.Process.SYSTEM_UID)))
            assertTrue(accepted(controller("com.example.platformapp", 10_127)))
            // A controller Media3 trusts (it may control media for the system)
            assertTrue(accepted(controller("com.example.trusted", 10_126, trusted = true)))
            // Rex itself
            assertTrue(accepted(controller(service.packageName, android.os.Process.myUid())))
            // Only Rex itself may start a post or the sample
            val auto = service.callback.onConnect(session, controller("com.google.android.projection.gearhead", 10_124))
            assertFalse(auto.availableSessionCommands.contains(ListenService.COMMAND_LISTEN))
            assertTrue(auto.availableSessionCommands.contains(ListenService.COMMAND_PARAGRAPH_FORWARD))
        } finally {
            stop(service)
        }
    }

    @Test
    fun androidAutoBrowsesTheQueueAndTheLatestPostsAndPlaysOne() {
        val service = created().get()
        try {
            val app = service.application as ListenTestApp
            app.engine.canWriteFiles = false
            app.queued = listOf(QueuedPost(2, "A longer post", "A blog"))
            app.latest = listOf(QueuedPost(1, "A short post", "A blog"), QueuedPost(2, "A longer post", "A blog"))
            val session = service.session!!
            val auto = controller("com.google.android.projection.gearhead", 10_124)
            val root = service.callback.onGetLibraryRoot(session, auto, null).get().value!!
            assertEquals(ListenService.ROOT_ID, root.mediaId)
            val lists = service.callback.onGetChildren(session, auto, root.mediaId, 0, 10, null).get().value!!
            assertEquals(listOf("Listen next", "Latest posts"), lists.map { it.mediaMetadata.title.toString() })
            assertTrue(lists.all { it.mediaMetadata.isBrowsable == true })
            val queue = service.callback.onGetChildren(session, auto, ListenService.QUEUE_ID, 0, 10, null).get().value!!
            assertEquals(listOf("A longer post"), queue.map { it.mediaMetadata.title.toString() })
            val latest = service.callback.onGetChildren(session, auto, ListenService.LATEST_ID, 0, 1, null).get().value!!
            assertEquals("a page of one", listOf(ListenService.postMediaId(1)), latest.map { it.mediaId })
            assertTrue(latest.single().mediaMetadata.isPlayable == true)
            assertTrue("the post's picture is Rex's icon", latest.single().mediaMetadata.artworkData?.isNotEmpty() == true)
            // Choosing a post plays it, marked read like any other start. (Not run on: the fake engine speaks the
            // whole post at once when the main thread runs.)
            val player = service.player
            player.setMediaItem(queue.single())
            assertEquals(2L, app.listenState.now.value?.entryId)
            assertEquals(listOf(2L), app.started)
            assertTrue(player.mediaMetadata.artworkData?.isNotEmpty() == true)
            // Anything that isn't a post is refused
            assertTrue(runCatching { service.callback.onAddMediaItems(session, auto, mutableListOf(androidx.media3.common.MediaItem.fromUri("https://example.com/a.mp3"))).get() }.isFailure)
        } finally {
            stop(service)
        }
    }

    @Test
    fun anEngineThatCantWriteFilesSpeaksLiveWithTheSameSentences() {
        val service = created()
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
        val service = created()
        val app = service.get().application as ListenTestApp
        app.engine.canWriteFiles = false // live, so the sentence changes only when asked
        val player = service.get().player
        service.get().command(ListenService.ACTION_LISTEN, listen(2, sentence = 3))
        player.pause()
        settle()
        assertEquals(3, player.currentMediaItemIndex) // "Three."
        player.seekToNext()
        assertEquals(4, player.currentMediaItemIndex)
        // Each sentence is the same track to the system: one id and the same title, so no phone wakes for it
        assertEquals(ListenService.postMediaId(2), player.currentMediaItem?.mediaId)
        assertEquals(player.getMediaItemAt(3).mediaId, player.getMediaItemAt(4).mediaId)
        assertEquals(player.getMediaItemAt(3).mediaMetadata, player.getMediaItemAt(4).mediaMetadata)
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
        settle()
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertNull(app.listenState.now.value)
        stop(service.get())
    }

    @Test
    fun aMissingVoiceIsReportedForTheReader() {
        val service = created()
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
