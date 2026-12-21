package io.github.reosam.rex.android.listen

import android.app.PendingIntent
import android.content.pm.PackageManager
import android.os.Process
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.LibraryResult
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import io.github.reosam.rex.data.QueuedPost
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
    /** The session, for the service's test. */
    internal var session: MediaLibrarySession? = null
        private set

    /** The session's callback: who may connect, Rex's commands and Android Auto's lists. For the test too. */
    internal val callback = Callback()

    private var artwork: ByteArray? = null

    /** The player, for the service's test. */
    internal lateinit var player: ListenPlayer
        private set

    private val host: ListenHost get() = application as ListenHost

    override fun onCreate() {
        super.onCreate()
        val cache = SpeechCache(File(cacheDir, "speech"))
        // Files left by a listening that ended without cleaning up (the app stopped, say)
        cache.deleteAll()
        artwork = host.artwork(this)
        player = ListenPlayer(host, host.speechEngine(this), cache, host.exoPlayer(this), artwork)
        val builder = MediaLibrarySession.Builder(this, player, callback)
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

    /**
     * Who may connect, now that the session lists post titles (Android Auto's lists, the queue): Rex itself
     * (its screens and its notification), the system (the lock screen, Bluetooth and headsets, through the
     * platform's own apps: Media3's trusted controllers, the platform's signature, `android` and System UI),
     * and Android Auto. Any other app is refused.
     */
    internal fun mayConnect(controller: MediaSession.ControllerInfo): Boolean {
        val uid = controller.uid
        if (uid == Process.myUid() || controller.isTrusted || uid == Process.SYSTEM_UID) return true
        // The controller's packages as the system knows them by its uid, and its name when Media3 checked it
        val packages = buildSet {
            packageManager.getPackagesForUid(uid)?.let { addAll(it) }
            if (controller.isPackageNameVerified) add(controller.packageName)
        }
        return packages.any { it in ALLOWED_PACKAGES || isPlatformSigned(it) }
    }

    /** True for a package signed with the platform's own key, as the phone's system apps are. Replaced in the test. */
    internal var isPlatformSigned: (String) -> Boolean = { pkg ->
        packageManager.checkSignatures("android", pkg) == PackageManager.SIGNATURE_MATCH
    }

    internal inner class Callback : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            if (!mayConnect(controller)) return MediaSession.ConnectionResult.reject()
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

        // Android Auto's lists: titles only, two of them

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(folder(ROOT_ID, "Rex"), params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val children = when (parentId) {
                ROOT_ID -> listOf(folder(QUEUE_ID, "Listen next"), folder(LATEST_ID, "Latest posts"))
                QUEUE_ID -> host.queuedPosts().map(::postItem)
                LATEST_ID -> host.latestPosts().map(::postItem)
                else -> return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            }
            val from = (page.toLong() * pageSize).coerceAtMost(children.size.toLong()).toInt()
            val to = (from.toLong() + pageSize).coerceAtMost(children.size.toLong()).toInt()
            return Futures.immediateFuture(LibraryResult.ofItemList(children.subList(from, to), params))
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val item = when (mediaId) {
                ROOT_ID -> folder(ROOT_ID, "Rex")
                QUEUE_ID -> folder(QUEUE_ID, "Listen next")
                LATEST_ID -> folder(LATEST_ID, "Latest posts")
                else -> entryOf(mediaId)?.let { id -> host.listenPost(id, null) }?.let { postItem(QueuedPost(it.entryId, it.title, it.blogTitle)) }
            } ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            return Futures.immediateFuture(LibraryResult.ofItem(item, null))
        }

        /** A post chosen in the car goes to the player as it is; the player reads it by its id. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            if (mediaItems.all { entryOf(it.mediaId) != null }) Futures.immediateFuture(mediaItems)
            else Futures.immediateFailedFuture(UnsupportedOperationException("Only Rex's posts play here"))

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> = Futures.immediateFuture(
            SessionResult(if (command(customCommand.customAction, args)) SessionResult.RESULT_SUCCESS else SessionResult.RESULT_ERROR_BAD_VALUE),
        )
    }

    private fun folder(id: String, title: String): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build())
        .build()

    private fun postItem(post: QueuedPost): MediaItem = MediaItem.Builder()
        .setMediaId(postMediaId(post.entryId))
        .setMediaMetadata(MediaMetadata.Builder().setTitle(post.title).setArtist(post.blogTitle)
            .setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
            .apply { artwork?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) } }
            .build())
        .build()

    companion object {
        /** The browse tree's ids: the root, its two lists, and posts as "post:<entry id>". */
        const val ROOT_ID = "rex-root"
        const val QUEUE_ID = "rex-queue"
        const val LATEST_ID = "rex-latest"
        private const val POST_PREFIX = "post:"

        fun postMediaId(entryId: Long) = "$POST_PREFIX$entryId"

        /** The post an item id names, or null for anything else. */
        fun entryOf(mediaId: String): Long? = mediaId.takeIf { it.startsWith(POST_PREFIX) }?.removePrefix(POST_PREFIX)?.toLongOrNull()

        /** The system's own apps and Android Auto, besides Rex itself and Media3's trusted controllers. */
        val ALLOWED_PACKAGES = setOf("android", "com.android.systemui", "com.google.android.projection.gearhead")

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
