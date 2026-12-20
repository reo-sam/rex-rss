package io.github.reosam.rex.android.listen

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.reosam.rex.listen.samplePost
import java.io.File

/**
 * Listening's media service (M7): a Media3 library session around [ListenPlayer], so a post read aloud goes
 * on with the screen off and shows on the lock screen and in the notification, with Media3's own controls
 * and two of Rex's: back and forward a paragraph. Rex's screens start a post with [COMMAND_LISTEN].
 */
@UnstableApi
class ListenService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null

    /** The player, for the service's test. */
    internal lateinit var player: ListenPlayer
        private set

    private val host: ListenHost get() = application as ListenHost

    override fun onCreate() {
        super.onCreate()
        val cache = SpeechCache(File(cacheDir, "speech"))
        // Files left by a listening that ended without cleaning up (the app stopped, say)
        cache.deleteAll()
        player = ListenPlayer(host, host.speechEngine(this), cache, host.exoPlayer(this))
        val builder = MediaLibrarySession.Builder(this, player, Callback())
            .setMediaButtonPreferences(listOf(PARAGRAPH_BACK_BUTTON, PARAGRAPH_FORWARD_BUTTON))
        // Tapping the notification opens Rex
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            builder.setSessionActivity(PendingIntent.getActivity(this, 0, launch,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        session = builder.build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    /** Runs one of Rex's commands; the session's callback and the test call it. */
    internal fun command(action: String, args: Bundle): Boolean {
        when (action) {
            ACTION_LISTEN -> {
                val entryId = args.getLong(ARG_ENTRY, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE } ?: return false
                val full = when (args.getInt(ARG_FULL, -1)) { 0 -> false; 1 -> true; else -> null }
                val post = host.listenPost(entryId, full) ?: return false
                host.startedListening(entryId)
                player.open(post, args.getInt(ARG_SENTENCE, 0))
            }
            ACTION_SAMPLE -> player.open(samplePost())
            ACTION_PARAGRAPH_BACK -> player.paragraph(forward = false)
            ACTION_PARAGRAPH_FORWARD -> player.paragraph(forward = true)
            ACTION_STOP -> player.stop()
            else -> return false
        }
        return true
    }

    private inner class Callback : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(COMMAND_PARAGRAPH_BACK)
                .add(COMMAND_PARAGRAPH_FORWARD)
            // Starting a post, the sample and stopping are for Rex's own screens
            if (controller.packageName == packageName) {
                commands.add(COMMAND_LISTEN).add(COMMAND_SAMPLE).add(COMMAND_STOP)
            }
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands.build())
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> = Futures.immediateFuture(
            SessionResult(if (command(customCommand.customAction, args)) SessionResult.RESULT_SUCCESS else SessionResult.RESULT_ERROR_BAD_VALUE),
        )
    }

    companion object {
        const val ACTION_LISTEN = "io.github.reosam.rex.LISTEN"
        const val ACTION_SAMPLE = "io.github.reosam.rex.LISTEN_SAMPLE"
        const val ACTION_STOP = "io.github.reosam.rex.LISTEN_STOP"
        const val ACTION_PARAGRAPH_BACK = "io.github.reosam.rex.PARAGRAPH_BACK"
        const val ACTION_PARAGRAPH_FORWARD = "io.github.reosam.rex.PARAGRAPH_FORWARD"

        /** [ACTION_LISTEN]'s arguments: the post, the sentence to start at, and 1 for the full article, 0 for the feed's. */
        const val ARG_ENTRY = "entry"
        const val ARG_SENTENCE = "sentence"
        const val ARG_FULL = "full"

        val COMMAND_LISTEN = SessionCommand(ACTION_LISTEN, Bundle.EMPTY)
        val COMMAND_SAMPLE = SessionCommand(ACTION_SAMPLE, Bundle.EMPTY)
        val COMMAND_STOP = SessionCommand(ACTION_STOP, Bundle.EMPTY)
        val COMMAND_PARAGRAPH_BACK = SessionCommand(ACTION_PARAGRAPH_BACK, Bundle.EMPTY)
        val COMMAND_PARAGRAPH_FORWARD = SessionCommand(ACTION_PARAGRAPH_FORWARD, Bundle.EMPTY)

        private val PARAGRAPH_BACK_BUTTON = CommandButton.Builder(CommandButton.ICON_REWIND)
            .setDisplayName("Back a paragraph")
            .setSessionCommand(COMMAND_PARAGRAPH_BACK)
            .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build()

        private val PARAGRAPH_FORWARD_BUTTON = CommandButton.Builder(CommandButton.ICON_FAST_FORWARD)
            .setDisplayName("Forward a paragraph")
            .setSessionCommand(COMMAND_PARAGRAPH_FORWARD)
            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build()
    }
}
