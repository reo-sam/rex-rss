package io.github.reosam.rex.android

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Writes the weekly copy of the settings. A copy that fails says so in Settings and nowhere else. */
class CopyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val copy = applicationContext.rex.weeklyCopy
        if (copy.state.value == null || copy.write()) return Result.success()
        // A passing fault gets two more tries; after that, the next is in a week
        return if (runAttemptCount < 2) Result.retry() else Result.failure()
    }
}

object CopyScheduler {
    internal const val WEEKLY = "rex-weekly-copy"

    /** Once a week from now on, when the phone is idle. The first copy is written as the switch goes on, not here. */
    fun start(context: Context) = enqueue(context, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE)

    /** As Rex starts: makes sure the week's copy is still planned, without moving it. */
    fun keep(context: Context) = enqueue(context, ExistingPeriodicWorkPolicy.KEEP)

    fun stop(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WEEKLY)
    }

    private fun enqueue(context: Context, policy: ExistingPeriodicWorkPolicy) {
        val request = PeriodicWorkRequestBuilder<CopyWorker>(7, TimeUnit.DAYS)
            .setInitialDelay(7, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiresDeviceIdle(true).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WEEKLY, policy, request)
    }
}
