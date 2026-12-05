package com.opensim.gateway.app.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.opensim.gateway.app.OpenSimApplication
import java.util.concurrent.TimeUnit

/**
 * Periodic maintenance. WorkManager is a safety net behind the foreground
 * service, not a real-time scheduler: it may be deferred by Doze and it never
 * guarantees exact execution.
 */
class QueueTickWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? OpenSimApplication ?: return Result.failure()
        return runCatching {
            app.container.queue.processDue(10)
            app.container.queue.sweepStaleSending()
            Result.success()
        }.getOrElse { Result.retry() }
    }
}

class WebhookRetryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? OpenSimApplication ?: return Result.failure()
        return runCatching {
            app.container.webhooks.retryPending()
            Result.success()
        }.getOrElse { Result.retry() }
    }
}

object WorkScheduler {

    fun schedule(context: Context) {
        val manager = WorkManager.getInstance(context)
        manager.enqueueUniquePeriodicWork(
            "opensim-queue-tick",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<QueueTickWorker>(15, TimeUnit.MINUTES).build(),
        )
        manager.enqueueUniquePeriodicWork(
            "opensim-webhook-retry",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<WebhookRetryWorker>(30, TimeUnit.MINUTES).build(),
        )
    }
}
