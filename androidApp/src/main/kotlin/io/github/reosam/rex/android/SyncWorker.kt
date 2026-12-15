package io.github.reosam.rex.android

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.reosam.rex.source.SourceException
import java.util.concurrent.TimeUnit

/** Background sync. With `pushOnly`, sends queued read status and nothing else. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.rex
        if (!app.signedIn.value) return Result.success()
        return try {
            if (inputData.getBoolean(KEY_PUSH_ONLY, false)) app.pushOutbox() else app.sync()
            Result.success()
        } catch (e: SourceException.Unauthorized) {
            Result.failure() // a new key is needed; retrying won't help
        } catch (e: Exception) {
            if (runAttemptCount < 10) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_PUSH_ONLY = "pushOnly"
    }
}

object SyncScheduler {
    private const val PERIODIC = "rex-sync-hourly"
    private const val NOW = "rex-sync-now"
    private const val PUSH = "rex-push-status"

    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Hourly sync while signed in. */
    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
            .setConstraints(online)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Sends read status soon, retrying until the phone is online. */
    fun pushSoon(context: Context) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(online)
            .setInputData(workDataOf(SyncWorker.KEY_PUSH_ONLY to true))
            .setInitialDelay(5, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(PUSH, ExistingWorkPolicy.REPLACE, request)
    }

    fun cancelAll(context: Context) {
        WorkManager.getInstance(context).apply {
            cancelUniqueWork(PERIODIC); cancelUniqueWork(NOW); cancelUniqueWork(PUSH)
        }
    }
}
