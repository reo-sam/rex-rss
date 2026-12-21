package io.github.reosam.rex.android.listen

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import io.github.reosam.rex.listen.ListenControls
import io.github.reosam.rex.listen.SpeechVoice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Listening for Rex's screens on Android: commands to [ListenService] through a media controller. */
@UnstableApi
class AndroidListenControls(context: Context) : ListenControls {
    private val context = context.applicationContext
    private var controller: ListenableFuture<MediaController>? = null

    /** Connects to the service (starting it) once, then runs [action] on the controller. */
    private fun withController(action: (MediaController) -> Unit) {
        val future = controller?.takeUnless { it.isDone && runCatching { !it.get().isConnected }.getOrDefault(true) }
            ?: MediaController.Builder(context, SessionToken(context, ComponentName(context, ListenService::class.java)))
                .buildAsync().also { controller = it }
        future.addListener({
            runCatching { action(future.get()) }
        }, ContextCompat.getMainExecutor(context))
    }

    /** Sends one of Rex's commands to the service. */
    private fun send(command: SessionCommand, args: Bundle = Bundle.EMPTY) = withController { it.sendCustomCommand(command, args) }

    override fun setPlaying(play: Boolean) = withController { if (play) it.play() else it.pause() }

    override fun listen(entryId: Long, sentence: Int, full: Boolean?) {
        send(ListenService.COMMAND_LISTEN, Bundle().apply {
            putLong(ListenService.ARG_ENTRY, entryId)
            putInt(ListenService.ARG_SENTENCE, sentence)
            putInt(ListenService.ARG_FULL, when (full) { null -> -1; false -> 0; true -> 1 })
        })
    }

    override fun playSample() = send(ListenService.COMMAND_SAMPLE)

    override fun stop() = send(ListenService.COMMAND_STOP)

    override suspend fun voices(): List<SpeechVoice> {
        val started = CompletableDeferred<Boolean>()
        val tts = TextToSpeech(context) { started.complete(it == TextToSpeech.SUCCESS) }
        return try {
            if (withTimeoutOrNull(TtsSpeechEngine.START_TIMEOUT_MS) { started.await() } == true) offlineVoices(tts) else emptyList()
        } finally {
            tts.shutdown()
        }
    }

    override fun openVoiceSettings() {
        try {
            context.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            // Phones without that screen: the general settings
            runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}
