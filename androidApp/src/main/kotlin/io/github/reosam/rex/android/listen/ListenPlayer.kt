package io.github.reosam.rex.android.listen

import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.reosam.rex.listen.SpeechEngine
import io.github.reosam.rex.listen.ListenPost
import io.github.reosam.rex.listen.ListenSettings
import io.github.reosam.rex.listen.SentencePause
import io.github.reosam.rex.listen.pauseAfterMs
import io.github.reosam.rex.listen.NowListening
import io.github.reosam.rex.listen.SAMPLE_ENTRY
import io.github.reosam.rex.listen.SpeechFiles
import io.github.reosam.rex.listen.SpeechPlaylist
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/**
 * The player the media session shows: one post, one playlist item per sentence, so the session's previous
 * and next go back and forward by sentence and the item index is the sentence for the reader's highlight.
 *
 * Underneath, sentences are written to audio files a few ahead (SpeechPlaylist) and played by an ExoPlayer,
 * whose playlist gets each file as it is ready and drops it once played; ExoPlayer brings audio focus,
 * pausing when headphones are unplugged, and speed without a change of pitch. When the engine can't write
 * files, the rest of the post is spoken live with the engine's own speak(), keeping the same sentence index;
 * pausing then stops the voice, and playing starts that sentence again.
 */
@UnstableApi
class ListenPlayer(
    private val host: ListenHost,
    private val engine: SpeechEngine,
    private val files: SpeechFiles,
    private val exo: ExoPlayer,
    /** Rex's icon, shown as the post's picture on the lock screen, in the notification and in the car. */
    private val artwork: ByteArray? = null,
) : SimpleBasePlayer(Looper.getMainLooper()) {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var post: ListenPost? = null
    private var items: List<MediaItemData> = emptyList()
    private var playlist: SpeechPlaylist? = null

    /** The sentence playing, or waiting to. */
    var sentence = 0
        private set
    private var playWhenReady = false
    private var playWhenReadyReason = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST

    /** Speaking live: the engine couldn't write files. */
    var live = false
        private set

    /** The sentence to play has no file yet. */
    private var waiting = false
    private var ended = false
    private var speed = 1f

    /** The silence between sentences, from Settings when a post starts. */
    private var pause = SentencePause.MEDIUM

    /** Raised whenever live speech is stopped or restarted, so a late "done" from the engine is ignored. */
    private var liveGeneration = 0

    private val exoListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (live || post == null) return
            val n = mediaItem?.mediaId?.toIntOrNull() ?: return
            // The files played are dropped from ExoPlayer's playlist, as the playlist deletes them
            val at = exo.currentMediaItemIndex
            if (at > 0) exo.removeMediaItems(0, at)
            sentence = n
            waiting = false
            playlist?.played(n)
            changed()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED && !live && post != null && exo.mediaItemCount > 0) endOfFiles()
            changed()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Paused by losing audio focus or by headphones being unplugged
            if (live || post == null || playWhenReady == this@ListenPlayer.playWhenReady) return
            this@ListenPlayer.playWhenReady = playWhenReady
            playWhenReadyReason = reason
            changed()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = changed()

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) = changed()

        override fun onPlayerError(error: PlaybackException) {
            // A file ExoPlayer can't play: speak the rest live
            if (post != null && !live) goLive(sentence)
        }
    }

    init {
        exo.setAudioAttributes(AUDIO, true)
        exo.setHandleAudioBecomingNoisy(true)
        exo.setWakeMode(C.WAKE_MODE_LOCAL)
        exo.addListener(exoListener)
    }

    /** The post playing, if any. */
    val playingPost: ListenPost? get() = post

    /** Starts reading [listenPost] aloud from sentence [from], at the speed and with the voice in Settings. */
    fun open(listenPost: ListenPost, from: Int = 0) {
        close()
        val settings = host.listenSettings
        if (listenPost.script.size == 0) return
        host.listenState.setProblem(null)
        post = listenPost
        savedSentence = -1
        items = mediaItems(listenPost, artwork)
        sentence = from.coerceIn(0, listenPost.script.size - 1)
        ended = false
        live = false
        waiting = true
        speed = ListenSettings.speedOf(settings.speed)
        pause = settings.pause
        engine.voiceName = settings.voice
        exo.playbackParameters = PlaybackParameters(speed)
        playWhenReady = true
        playWhenReadyReason = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
        exo.playWhenReady = true
        val p = SpeechPlaylist(listenPost.entryId, listenPost.script, engine, files, scope,
            onReady = { n, path -> fileReady(n, path) },
            onFailed = { n -> if (n == sentence && waiting) goLive(n) })
        playlist = p
        changed()
        // Languages in the post that no installed voice speaks: the reader says so once
        val languages = listenPost.script.items.map { it.language }.toSet()
        scope.launch {
            if (engine.ready() && post === listenPost) host.listenState.setMissingVoices(engine.missingVoices(languages))
        }
        p.start(sentence)
    }

    /** Back ([forward] false) or forward a paragraph, from the notification's buttons. */
    fun paragraph(forward: Boolean) {
        val script = post?.script ?: return
        val target = if (forward) script.nextParagraphStart(sentence) ?: return else script.previousParagraphStart(sentence)
        seekTo(target, 0)
    }

    private fun fileReady(n: Int, path: String) {
        if (live) return
        post?.script?.let { appendSilence(File(path), it.pauseAfterMs(n, pause)) }
        val item = MediaItem.Builder().setUri(Uri.fromFile(File(path))).setMediaId(n.toString()).build()
        if (waiting && n == sentence) {
            exo.setMediaItem(item)
            exo.prepare()
            exo.playWhenReady = playWhenReady
            waiting = false
            changed()
        } else {
            exo.addMediaItem(item)
        }
    }

    /** ExoPlayer has played every file it was given: the next sentence's file isn't ready yet, or the post is over. */
    private fun endOfFiles() {
        val p = post ?: return
        val last = exo.currentMediaItem?.mediaId?.toIntOrNull() ?: sentence
        val next = last + 1
        if (next >= p.script.size) {
            finish()
            return
        }
        sentence = next
        exo.clearMediaItems()
        val list = playlist ?: return
        list.played(next)
        if (list.failedAt == next) goLive(next) else waiting = true
    }

    private fun goLive(from: Int) {
        live = true
        waiting = false
        exo.stop()
        exo.clearMediaItems()
        playlist?.stop()
        sentence = from
        if (playWhenReady) speakSentence()
        changed()
    }

    private fun speakSentence() {
        val p = post ?: return
        val gen = ++liveGeneration
        engine.speak(p.script.items[sentence], speed,
            done = { main.post { if (gen == liveGeneration) liveDone() } },
            failed = { main.post { if (gen == liveGeneration) liveFailed() } })
    }

    private fun liveDone() {
        val p = post ?: return
        if (sentence + 1 >= p.script.size) {
            finish()
            return
        }
        val silence = p.script.pauseAfterMs(sentence, pause)
        sentence++
        changed()
        if (!playWhenReady) return
        // The same pause between sentences as the files carry, scaled to the speed
        val gen = liveGeneration
        main.postDelayed({ if (gen == liveGeneration && post === p && playWhenReady) speakSentence() }, (silence / speed).toLong())
    }

    /** Nothing can speak: no engine, or one that fails even live. Listening stops and says why. */
    private fun liveFailed() {
        host.listenState.setProblem("The phone's text-to-speech couldn't read this post.")
        close()
        changed()
    }

    /** The end of the post: the next post queued with Listen next plays on, if any. */
    private fun finish() {
        val finished = post
        ended = true
        waiting = false
        liveGeneration++
        engine.stopSpeaking()
        playlist?.stop()
        playlist = null
        exo.stop()
        exo.clearMediaItems()
        changed()
        if (finished != null && finished.entryId != SAMPLE_ENTRY) main.post { playNextQueued(finished) }
    }

    private fun playNextQueued(finished: ListenPost) {
        // Something else was started meanwhile
        if (post !== finished || !ended) return
        val (next, from) = host.nextToListen(finished.entryId) ?: return
        host.startedListening(next.entryId)
        open(next, from)
    }

    /** Stops listening to the post, deleting its files. */
    private fun close() {
        liveGeneration++
        if (live) engine.stopSpeaking()
        playlist?.stop()
        playlist = null
        exo.stop()
        exo.clearMediaItems()
        post = null
        items = emptyList()
        live = false
        waiting = false
        ended = false
    }

    /** The sentence last saved as where listening stopped, so each is saved once. */
    private var savedSentence = -1

    private fun changed() {
        invalidateState()
        val p = post
        if (p != null && !ended && sentence != savedSentence) {
            savedSentence = sentence
            host.listened(p.entryId, sentence, p.full)
        }
        host.listenState.update(
            if (p == null || ended) null
            else NowListening(p.entryId, p.title, sentence, playWhenReady, live, p.script.items.getOrNull(sentence)?.pageText, p.full),
        )
    }

    override fun getState(): State {
        val b = State.Builder()
            .setAvailableCommands(COMMANDS)
            .setPlaybackParameters(PlaybackParameters(speed))
            .setAudioAttributes(AUDIO)
            .setMaxSeekToPreviousPositionMs(RESTART_SENTENCE_AFTER_MS)
            .setPlayWhenReady(playWhenReady, playWhenReadyReason)
        val p = post ?: return b.setPlaybackState(Player.STATE_IDLE).build()
        val state = when {
            ended -> Player.STATE_ENDED
            waiting -> Player.STATE_BUFFERING
            live -> Player.STATE_READY
            else -> when (exo.playbackState) {
                Player.STATE_READY -> Player.STATE_READY
                else -> Player.STATE_BUFFERING
            }
        }
        val playingFile = !live && !waiting && !ended && exo.currentMediaItem?.mediaId == sentence.toString()
        return b.setPlaylist(items)
            .setCurrentMediaItemIndex(sentence.coerceIn(0, p.script.size - 1))
            .setPlaybackState(state)
            .setPlaybackSuppressionReason(if (playingFile) exo.playbackSuppressionReason else Player.PLAYBACK_SUPPRESSION_REASON_NONE)
            .setContentPositionMs(if (playingFile) PositionSupplier { exo.currentPosition } else PositionSupplier.ZERO)
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        this.playWhenReady = playWhenReady
        playWhenReadyReason = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
        val p = post
        when {
            p == null -> {}
            ended && playWhenReady -> open(p, 0) // Play after the end starts the post again
            live -> if (playWhenReady) speakSentence() else { liveGeneration++; engine.stopSpeaking() }
            else -> exo.playWhenReady = playWhenReady
        }
        changed()
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val p = post ?: return Futures.immediateVoidFuture()
        val n = mediaItemIndex.coerceIn(0, p.script.size - 1)
        when {
            ended -> {
                open(p, n)
                return Futures.immediateVoidFuture()
            }
            live -> {
                liveGeneration++
                engine.stopSpeaking()
                sentence = n
                if (playWhenReady) speakSentence()
            }
            else -> {
                val at = (0 until exo.mediaItemCount).firstOrNull { exo.getMediaItemAt(it).mediaId == n.toString() }
                if (at != null) {
                    exo.seekTo(at, 0)
                    if (exo.playbackState == Player.STATE_IDLE || exo.playbackState == Player.STATE_ENDED) exo.prepare()
                } else {
                    exo.clearMediaItems()
                    sentence = n
                    waiting = true
                    playlist?.start(n)
                }
            }
        }
        changed()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        speed = ListenSettings.speedOf(playbackParameters.speed)
        exo.playbackParameters = PlaybackParameters(speed)
        host.speedChanged(speed)
        changed()
        return Futures.immediateVoidFuture()
    }

    /**
     * A post chosen from the session's lists (Android Auto): its item's id is [ListenService.postMediaId]. It
     * plays from where its listening stopped, as when it plays on from the queue.
     */
    override fun handleSetMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        val item = mediaItems.getOrNull(startIndex.coerceAtLeast(0)) ?: mediaItems.firstOrNull()
        val entryId = item?.mediaId?.let(ListenService::entryOf)
        val chosen = entryId?.let { host.listenPost(it, null) }
        if (chosen != null) {
            host.startedListening(chosen.entryId)
            open(chosen, host.resumeSentence(chosen))
        }
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleStop(): ListenableFuture<*> {
        close()
        changed()
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        close()
        host.listenState.update(null)
        exo.removeListener(exoListener)
        exo.release()
        engine.release()
        scope.cancel()
        return Futures.immediateVoidFuture()
    }

    companion object {
        private val AUDIO: AudioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        /**
         * Previous within the first two seconds of a sentence goes to the sentence before; later, it starts
         * the sentence again, as podcast players do with episodes.
         */
        const val RESTART_SENTENCE_AFTER_MS = 2_000L

        /**
         * No timeline for controllers: a post's hundreds of sentences would be sent to every controller as a
         * queue. Previous, next and the title work without it.
         */
        private val COMMANDS: Player.Commands = Player.Commands.Builder().addAll(
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_PREPARE,
            Player.COMMAND_STOP,
            Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
            Player.COMMAND_SEEK_TO_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SET_SPEED_AND_PITCH,
            Player.COMMAND_SET_MEDIA_ITEM, // a post chosen in Android Auto's lists
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
            Player.COMMAND_GET_METADATA,
            Player.COMMAND_GET_AUDIO_ATTRIBUTES,
            Player.COMMAND_RELEASE,
        ).build()

        /**
         * One item per sentence, each showing the post's title and blog, all with the post's one id: to the
         * system, to Android Auto and on the lock screen, a new sentence is the same track playing on, not a
         * new track, which some phones light the screen up to show.
         */
        private fun mediaItems(post: ListenPost, artwork: ByteArray?): List<MediaItemData> {
            val metadata = MediaMetadata.Builder()
                .setTitle(post.title)
                .setDisplayTitle(post.title)
                .setArtist(post.blogTitle)
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .apply { if (artwork != null) setArtworkData(artwork, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
                .build()
            return List(post.script.size) { n ->
                MediaItemData.Builder(n)
                    .setMediaItem(MediaItem.Builder().setMediaId(ListenService.postMediaId(post.entryId)).setMediaMetadata(metadata).build())
                    .setMediaMetadata(metadata)
                    .build()
            }
        }
    }
}
