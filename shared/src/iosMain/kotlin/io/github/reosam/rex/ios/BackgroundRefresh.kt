package io.github.reosam.rex.ios

import io.github.reosam.rex.BackgroundSync
import io.github.reosam.rex.RexApp
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import platform.BackgroundTasks.BGAppRefreshTaskRequest
import platform.BackgroundTasks.BGTask
import platform.BackgroundTasks.BGTaskScheduler
import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskIdentifier
import platform.UIKit.UIBackgroundTaskInvalid
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/*
 * Fetching in the background on iPhone (M6 Part 5). iOS runs Rex's refresh task when it chooses, often a few
 * times a day and never once Rex has been swiped away, so Rex also syncs when it opens (MainViewController).
 * Each run sends queued read status and syncs with Miniflux, or fetches the blogs in phone-only mode, as
 * Sync now does, after writing the weekly copy of the settings if that is due. It needs only "fetch" under UIBackgroundModes and the task's name under
 * BGTaskSchedulerPermittedIdentifiers in iosApp's Info.plist: no push, no app group, nothing a free Apple ID lacks.
 */

/** The refresh task's name, as Info.plist lists it. Fixed, not taken from the bundle id, which SideStore changes. */
internal const val REFRESH_TASK_ID = "io.github.reosam.rex.refresh"

/**
 * Called by the Swift entry point before launching finishes, as iOS requires. True when iOS accepted the
 * task's name; a name missing from Info.plist would stop the app here, which CI's start-up check would catch.
 */
@Suppress("unused")
fun registerBackgroundRefresh(): Boolean =
    BGTaskScheduler.sharedScheduler.registerForTaskWithIdentifier(REFRESH_TASK_ID, usingQueue = null) { task ->
        if (task != null) IosApp.refresh.run(SystemRefreshTask(task))
    }

/** One background run as iOS hands it over: told when its time is up, and told once when it is done. */
internal interface RefreshTask {
    fun onExpiry(block: () -> Unit)
    fun finish(success: Boolean)
}

/** Asks iOS for the next run, no sooner than a given number of seconds from now, or withdraws the request. */
internal interface RefreshScheduler {
    fun request(earliestInSeconds: Double)
    fun withdraw()
}

/**
 * When the refresh task is asked for, and what one run does. [networkReady] waits for the phone's first
 * answer on mobile data, since a run may be the first thing Rex does after iOS starts it in the background.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class BackgroundRefresh(
    private val rex: RexApp,
    private val scope: CoroutineScope,
    private val scheduler: RefreshScheduler,
    private val networkReady: suspend () -> Unit = {},
) {
    /** Asks for the next run an hour from now, as Android syncs hourly; withdraws it when nobody is signed in. */
    fun schedule() {
        if (rex.signedIn.value) scheduler.request(INTERVAL_SECONDS) else scheduler.withdraw()
    }

    /** Follows the app: signing in or out asks for or withdraws the run, and each sync that ends asks again. */
    fun follow(): Job = scope.launch {
        launch { rex.signedIn.collect { schedule() } }
        rex.syncsEnding().collect { schedule() }
    }

    /** One run: asks for the next first, so one is always waiting even if iOS cuts this one short. */
    fun run(task: RefreshTask) {
        schedule()
        val finished = AtomicBoolean(false)
        val finish = { success: Boolean -> if (finished.compareAndSet(false, true)) task.finish(success) }
        val job = scope.launch {
            // First, and whatever the network: the weekly copy of the settings, when it is on and a week old
            runCatching { rex.weeklyCopy.writeIfDue() }
            rex.weeklyCopy.share()
            val result = try {
                networkReady()
                rex.backgroundSync()
            } catch (e: CancellationException) {
                finish(false)
                throw e
            }
            finish(result != BackgroundSync.Failed)
        }
        // Out of time: the sync stops where it is (what it stored stays) and the next run carries on
        task.onExpiry {
            job.cancel()
            finish(false)
        }
    }

    companion object {
        const val INTERVAL_SECONDS = 60.0 * 60
    }
}

private class SystemRefreshTask(private val task: BGTask) : RefreshTask {
    override fun onExpiry(block: () -> Unit) {
        task.expirationHandler = block
    }

    override fun finish(success: Boolean) = task.setTaskCompletedWithSuccess(success)
}

internal object SystemRefreshScheduler : RefreshScheduler {
    @OptIn(ExperimentalForeignApi::class)
    override fun request(earliestInSeconds: Double) {
        val request = BGAppRefreshTaskRequest(REFRESH_TASK_ID)
        request.earliestBeginDate = NSDate.dateWithTimeIntervalSinceNow(earliestInSeconds)
        // Replaces any request already waiting. Refused on the simulator, which has no background refresh,
        // and when Background App Refresh is off for Rex in Settings; Rex then syncs when it opens.
        BGTaskScheduler.sharedScheduler.submitTaskRequest(request, null)
    }

    override fun withdraw() = BGTaskScheduler.sharedScheduler.cancelTaskRequestWithIdentifier(REFRESH_TASK_ID)
}

/**
 * Runs [block] in this scope, asking iOS for time to finish it if Rex goes to the background meanwhile
 * (about 30 seconds), as when a post is read just before leaving the app.
 */
@OptIn(ExperimentalAtomicApi::class)
internal fun CoroutineScope.launchFinishingInBackground(name: String, block: suspend () -> Unit) {
    val app = UIApplication.sharedApplication
    val ended = AtomicBoolean(false)
    var id: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid
    val end = { if (ended.compareAndSet(false, true) && id != UIBackgroundTaskInvalid) app.endBackgroundTask(id) }
    val job = launch(start = CoroutineStart.LAZY) {
        try {
            block()
        } finally {
            end()
        }
    }
    id = app.beginBackgroundTaskWithName(name) {
        job.cancel()
        end()
    }
    job.start()
}
