package io.github.reosam.rex.listen

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionModeSpokenAudio
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.AVFoundation.AVAudioTimePitchAlgorithmTimeDomain
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVQueuePlayer
import platform.AVFoundation.audioTimePitchAlgorithm
import platform.AVFoundation.automaticallyWaitsToMinimizeStalling
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.pause
import platform.AVFoundation.rate
import platform.AVFoundation.seekToTime
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMake
import platform.Foundation.NSNotification
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL

/**
 * Sentences' files in an AVQueuePlayer, and the phone's sound: the playback kind of audio session, which goes
 * on with the screen off and the ring switch on silent, pauses for calls and alarms, and pauses when
 * headphones are unplugged. One for the app's life, on the main thread, as [scope] is.
 */
@OptIn(ExperimentalForeignApi::class)
internal class QueuePlayerAudio(private val scope: CoroutineScope) : SentenceAudio {
    override var listener: SentenceAudio.Listener? = null

    /** Plays each file at once: they are whole, on the phone, so there is nothing to wait for. */
    private val player = AVQueuePlayer().apply { automaticallyWaitsToMinimizeStalling = false }

    /** The files in the player, the one playing first. */
    private val items = ArrayDeque<Pair<Int, AVPlayerItem>>()
    private var playing = false
    private var watch: Job? = null

    init {
        observe(AVPlayerItemDidPlayToEndTimeNotification) { note -> ended(note?.`object`) }
        observe(AVPlayerItemFailedToPlayToEndTimeNotification) { note ->
            if (items.any { it.second == note?.`object` }) listener?.failed()
        }
        observe(AVAudioSessionInterruptionNotification) { note ->
            if (note.number(AVAudioSessionInterruptionTypeKey) == AVAudioSessionInterruptionTypeBegan) {
                listener?.interrupted(mayResume = true)
            } else if ((note.number(AVAudioSessionInterruptionOptionKey) ?: 0uL) and AVAudioSessionInterruptionOptionShouldResume != 0uL) {
                listener?.interruptionOver()
            }
        }
        observe(AVAudioSessionRouteChangeNotification) { note ->
            if (note.number(AVAudioSessionRouteChangeReasonKey) == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) {
                listener?.interrupted(mayResume = false)
            }
        }
    }

    private fun observe(name: String?, block: (NSNotification?) -> Unit) {
        NSNotificationCenter.defaultCenter.addObserverForName(name, null, NSOperationQueue.mainQueue) { block(it) }
    }

    /** The player goes on to the next file by itself. */
    private fun ended(item: Any?) {
        val sentence = items.firstOrNull { it.second == item }?.first ?: return
        while (items.isNotEmpty() && items.first().first <= sentence) items.removeFirst()
        listener?.ended(sentence)
    }

    override var speed: Float = 1f
        set(value) {
            field = value
            if (playing && player.rate != 0f) player.rate = value
        }

    override val positionMs: Long
        get() = CMTimeGetSeconds(player.currentTime()).let { if (it.isNaN()) 0 else (it * 1000).toLong() }

    override fun activate() {
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryPlayback, mode = AVAudioSessionModeSpokenAudio, options = 0u, error = null)
        session.setActive(true, null)
    }

    override fun deactivate() {
        AVAudioSession.sharedInstance().setActive(false, AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, null)
    }

    override fun add(sentence: Int, path: String, silenceMs: Int) {
        appendSilence(path, silenceMs)
        val item = AVPlayerItem.playerItemWithURL(NSURL.fileURLWithPath(path))
        // Speech keeps its pitch at every speed
        item.audioTimePitchAlgorithm = AVAudioTimePitchAlgorithmTimeDomain
        items += sentence to item
        player.insertItem(item, afterItem = null)
        // An empty player stops; what it is given then has to be started
        if (playing && player.rate == 0f) player.rate = speed
    }

    override fun setPlaying(playing: Boolean) {
        this.playing = playing
        if (playing) player.rate = speed else player.pause()
        watch?.cancel()
        // A file that can't be opened says so only in the item's status, which nothing announces
        watch = if (!playing) null else scope.launch {
            while (true) {
                delay(1_000)
                if (player.currentItem?.status == AVPlayerItemStatusFailed) listener?.failed()
            }
        }
    }

    override fun restart() = player.seekToTime(CMTimeMake(0, 1))

    override fun skipTo(sentence: Int) {
        while (items.isNotEmpty() && items.first().first < sentence) {
            items.removeFirst()
            player.advanceToNextItem()
        }
    }

    override fun clear() {
        items.clear()
        player.removeAllItems()
    }
}

/** A number in a notification's details. */
private fun NSNotification?.number(key: String?): ULong? = when (val value = this?.userInfo?.get(key)) {
    is NSNumber -> value.unsignedLongLongValue
    is Number -> value.toLong().toULong()
    else -> null
}
