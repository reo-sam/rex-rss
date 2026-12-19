package io.github.reosam.rex.ios

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import platform.Network.nw_path_is_expensive
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.darwin.dispatch_queue_create
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Whether the phone is on mobile data (or a hotspot), which phone-only mode's "Fetch on mobile data"
 * follows, as Android's metered networks do. Watched from first use for the life of the app.
 */
internal object NetworkWatch {
    /** Counts as mobile data until the system's first answer, so no data is spent on a guess. */
    @Volatile
    var expensive: Boolean = true
        private set

    private val answered = CompletableDeferred<Unit>()

    private val monitor = nw_path_monitor_create()

    init {
        nw_path_monitor_set_update_handler(monitor) { path ->
            expensive = nw_path_is_expensive(path)
            answered.complete(Unit)
        }
        // Its own queue: in a background launch, or while the first screen draws, the main queue may be busy
        nw_path_monitor_set_queue(monitor, dispatch_queue_create("io.github.reosam.rex.network", null))
        nw_path_monitor_start(monitor)
    }

    /** Starts watching, so the first answer is ready before the first fetch asks. */
    fun start() {}

    /** Waits up to [limit] for the first answer, which usually comes within milliseconds of [start]. */
    suspend fun awaitFirstAnswer(limit: Duration = 2.seconds) {
        withTimeoutOrNull(limit) { answered.await() }
    }
}
