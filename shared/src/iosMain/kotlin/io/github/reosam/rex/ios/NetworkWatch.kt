package io.github.reosam.rex.ios

import platform.Network.nw_path_is_expensive
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.darwin.dispatch_get_main_queue
import kotlin.concurrent.Volatile

/**
 * Whether the phone is on mobile data (or a hotspot), which phone-only mode's "Fetch on mobile data"
 * follows, as Android's metered networks do. Watched from first use for the life of the app.
 */
internal object NetworkWatch {
    @Volatile
    var expensive: Boolean = false
        private set

    private val monitor = nw_path_monitor_create()

    init {
        nw_path_monitor_set_update_handler(monitor) { path -> expensive = nw_path_is_expensive(path) }
        nw_path_monitor_set_queue(monitor, dispatch_get_main_queue())
        nw_path_monitor_start(monitor)
    }

    /** Starts watching, so the first answer is ready before the first fetch asks. */
    fun start() {}
}
