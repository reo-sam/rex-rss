package io.github.reosam.rex.android.listen

import android.content.Context
import androidx.media3.common.util.Clock
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.wav.WavExtractor
import io.github.reosam.rex.data.QueuedPost
import io.github.reosam.rex.listen.SpeechEngine
import io.github.reosam.rex.listen.ListenPost
import io.github.reosam.rex.listen.ListenSettings
import io.github.reosam.rex.listen.ListenState

/**
 * What the listening service needs from the app: the application implements it (RexApplication), and the
 * service's test supplies a fake engine and player through it.
 */
interface ListenHost {
    /** Where the service says what is playing, for the screens. */
    val listenState: ListenState

    /** Settings → Listening, read when listening starts. */
    val listenSettings: ListenSettings

    /** Keeps a speed chosen from the notification, a headset or a car as the new default. */
    fun speedChanged(speed: Float)

    /** The script for post [entryId] (the full article when [full], or as the reader would open it). */
    fun listenPost(entryId: Long, full: Boolean?): ListenPost?

    /** Listening started on [entryId]: mark it read, as opening it does. */
    fun startedListening(entryId: Long)

    /** Listening reached [sentence] of [entryId] (of its full article when [full]): where the reader picks up. */
    fun listened(entryId: Long, sentence: Int, full: Boolean) {}

    /** The queued post to play when one ends, taken off the queue, and the sentence to start at; null when none. */
    fun nextToListen(finished: Long?): Pair<ListenPost, Int>? = null

    /** Where listening to [post] picks up when it is chosen in the car: where it stopped, or its start. */
    fun resumeSentence(post: ListenPost): Int = 0

    /** Android Auto's lists: the Listen next queue, and the newest posts of Front and Shelf blogs. */
    fun queuedPosts(): List<QueuedPost> = emptyList()

    fun latestPosts(): List<QueuedPost> = emptyList()

    /** The picture the lock screen, the notification and the car show: Rex's icon, as a PNG. */
    fun artwork(context: Context): ByteArray? = iconPng(context)

    fun speechEngine(context: Context): SpeechEngine = TtsSpeechEngine(context)

    fun exoPlayer(context: Context): ExoPlayer = speechExoPlayer(context)
}

/**
 * An ExoPlayer for the speech files alone: WAV files on the device, played by the audio renderer. Leaving out
 * the video, text and other renderers, the other containers and the network keeps them out of the APK.
 */
fun speechExoPlayer(
    context: Context,
    clock: Clock = Clock.DEFAULT,
    audioOnly: RenderersFactory = RenderersFactory { handler, _, audioListener, _, _ ->
        arrayOf(MediaCodecAudioRenderer(context, MediaCodecSelector.DEFAULT, handler, audioListener))
    },
): ExoPlayer {
    val wavFiles = ProgressiveMediaSource.Factory(FileDataSource.Factory(), WavExtractor.FACTORY)
    return ExoPlayer.Builder(context, audioOnly, wavFiles).setClock(clock).build()
}

/** Rex's launcher icon drawn at [size] pixels as a PNG; null if it can't be drawn. */
fun iconPng(context: Context, size: Int = 256): ByteArray? = runCatching {
    val icon = context.packageManager.getApplicationIcon(context.applicationInfo)
    val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    icon.setBounds(0, 0, size, size)
    icon.draw(canvas)
    java.io.ByteArrayOutputStream().use { out ->
        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        out.toByteArray()
    }
}.getOrNull()
