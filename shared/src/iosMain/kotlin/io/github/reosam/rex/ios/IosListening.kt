package io.github.reosam.rex.ios

import io.github.reosam.rex.RexApp
import io.github.reosam.rex.listen.IosSpeechCache
import io.github.reosam.rex.listen.IosSpeechEngine
import io.github.reosam.rex.listen.ListenControls
import io.github.reosam.rex.listen.ListenPost
import io.github.reosam.rex.listen.ListenSettings
import io.github.reosam.rex.listen.QueuePlayerAudio
import io.github.reosam.rex.listen.SentencePlayer
import io.github.reosam.rex.listen.SpeechVoice
import io.github.reosam.rex.listen.iosVoices
import io.github.reosam.rex.listen.samplePost
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import platform.MediaPlayer.MPChangePlaybackRateCommandEvent
import platform.MediaPlayer.MPMediaItemArtwork
import platform.MediaPlayer.MPMediaItemPropertyArtist
import platform.MediaPlayer.MPMediaItemPropertyArtwork
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoPropertyDefaultPlaybackRate
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackRate
import platform.MediaPlayer.MPRemoteCommand
import platform.MediaPlayer.MPRemoteCommandCenter
import platform.MediaPlayer.MPRemoteCommandEvent
import platform.MediaPlayer.MPRemoteCommandHandlerStatusNoActionableNowPlayingItem
import platform.MediaPlayer.MPRemoteCommandHandlerStatusSuccess
import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskIdentifier
import platform.UIKit.UIBackgroundTaskInvalid
import platform.UIKit.UIImage

/**
 * Listening on iPhone (M7 Part 4) for Rex's screens: the shared player over iOS's voices and AVQueuePlayer,
 * and the lock screen. "audio" under UIBackgroundModes in Info.plist lets it go on with the screen off.
 * Everything runs on the main thread. The player is made when something is first played.
 */
internal class IosListening(private val rex: RexApp, private val onStarted: () -> Unit) : ListenControls {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val lockScreen by lazy { LockScreen(player) }

    private val player: SentencePlayer by lazy {
        val cache = IosSpeechCache().apply { deleteAll() }
        SentencePlayer(rex, IosSpeechEngine(), cache, QueuePlayerAudio(scope), scope, onStarted = { onStarted() }, onChange = ::changed)
    }

    override fun listen(entryId: Long, sentence: Int, full: Boolean?) = player.listen(entryId, sentence, full)

    override fun playSample() = play(samplePost())

    /** Reads a post that isn't one of the reader's: the sample, or the simulator check's. */
    fun play(post: ListenPost) = player.open(post)

    override fun stop() = player.stop()

    override fun setPlaying(play: Boolean) = player.setPlaying(play)

    override suspend fun voices(): List<SpeechVoice> = withContext(Dispatchers.Default) { iosVoices() }

    override val voicesWhere: String
        get() = "More voices, and better ones, can be downloaded in the iPhone's Settings, under Accessibility, " +
            "Spoken Content (Read & Speak on newer versions), Voices."

    /** iOS lets no app open that screen; [voicesWhere] says where it is. */
    override fun openVoiceSettings() {}

    private fun changed() {
        lockScreen.update()
        keepAwakeWhileWaiting()
    }

    private var waitingTask: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid

    /**
     * With the screen off, iOS lets Rex run because it is playing. Between two posts, or when the voice falls
     * behind, there is a moment with nothing to play: this asks iOS for the time to make the next sentence.
     */
    private fun keepAwakeWhileWaiting() {
        val app = UIApplication.sharedApplication
        val needed = player.post != null && player.playing && (player.waiting || player.live)
        if (needed && waitingTask == UIBackgroundTaskInvalid) {
            waitingTask = app.beginBackgroundTaskWithName("Listening") { endWaiting() }
        } else if (!needed) {
            endWaiting()
        }
    }

    private fun endWaiting() {
        if (waitingTask == UIBackgroundTaskInvalid) return
        UIApplication.sharedApplication.endBackgroundTask(waitingTask)
        waitingTask = UIBackgroundTaskInvalid
    }
}

/**
 * The lock screen, Control Center and headphones: the post's title, blog and Rex's icon, with play and
 * pause, and back and forward a sentence. The post is one track to iOS however many sentences it has, and
 * is described again only when something shown changes, not at each sentence.
 */
@OptIn(ExperimentalForeignApi::class)
private class LockScreen(private val player: SentencePlayer) {
    private data class Shown(val entryId: Long, val title: String, val blog: String, val playing: Boolean, val speed: Float)

    private val commands = MPRemoteCommandCenter.sharedCommandCenter()
    private var shown: Shown? = null

    private val artwork: MPMediaItemArtwork? by lazy {
        UIImage.imageNamed("ListenArtwork")?.let { image -> MPMediaItemArtwork(boundsSize = image.size) { image } }
    }

    init {
        commands.playCommand.does { player.setPlaying(true) }
        commands.pauseCommand.does { player.setPlaying(false) }
        commands.togglePlayPauseCommand.does { player.setPlaying(!player.playing) }
        commands.stopCommand.does { player.stop() }
        commands.nextTrackCommand.does { player.next() }
        commands.previousTrackCommand.does { player.previous() }
        commands.changePlaybackRateCommand.supportedPlaybackRates = ListenSettings.SPEEDS
        commands.changePlaybackRateCommand.does { event ->
            (event as? MPChangePlaybackRateCommandEvent)?.let { player.changeSpeed(it.playbackRate) }
        }
    }

    private fun MPRemoteCommand.does(action: (MPRemoteCommandEvent?) -> Unit) {
        addTargetWithHandler { event ->
            if (player.post == null) return@addTargetWithHandler MPRemoteCommandHandlerStatusNoActionableNowPlayingItem
            action(event)
            MPRemoteCommandHandlerStatusSuccess
        }
    }

    fun update() {
        val now = player.post?.let { Shown(it.entryId, it.title, it.blogTitle, player.playing, player.speed) }
        if (now == shown) return
        shown = now
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = now?.let {
            buildMap<Any?, Any?> {
                put(MPMediaItemPropertyTitle, it.title.ifBlank { "(untitled)" })
                put(MPMediaItemPropertyArtist, it.blog)
                put(MPNowPlayingInfoPropertyPlaybackRate, if (it.playing) it.speed.toDouble() else 0.0)
                put(MPNowPlayingInfoPropertyDefaultPlaybackRate, it.speed.toDouble())
                artwork?.let { picture -> put(MPMediaItemPropertyArtwork, picture) }
            }
        }
    }
}
