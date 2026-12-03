package com.autoposter.scheduler

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.autoposter.data.PosterDao
import java.util.concurrent.TimeUnit

/**
 * Every video gets its own one-time job that fires at that video's own date/time.
 * Jobs are persisted by WorkManager, so they survive app close and phone restart.
 */
object PosterScheduler {
    private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    private fun scheduledName(id: Long) = "publish_scheduled_$id"
    private fun nowName(id: Long) = "publish_now_$id"

    fun enqueueNow(context: Context, itemId: Long) {
        val request = OneTimeWorkRequestBuilder<PublishWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(PublishWorker.KEY_ITEM_ID to itemId, PublishWorker.KEY_SCHEDULED to false))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(nowName(itemId), ExistingWorkPolicy.REPLACE, request)
    }

    fun schedule(context: Context, itemId: Long, atMillis: Long, replace: Boolean = true) {
        val delay = (atMillis - System.currentTimeMillis()).coerceAtLeast(0L)
        val request = OneTimeWorkRequestBuilder<PublishWorker>()
            .setConstraints(constraints)
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(PublishWorker.KEY_ITEM_ID to itemId, PublishWorker.KEY_SCHEDULED to true))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            scheduledName(itemId),
            if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun cancel(context: Context, itemId: Long) {
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(scheduledName(itemId))
        manager.cancelUniqueWork(nowName(itemId))
    }

    /** Called when the app opens: makes sure every scheduled video still has its job. */
    suspend fun restoreAll(context: Context, dao: PosterDao) {
        dao.scheduledItems().forEach { item ->
            if (!dao.hasFailed(item.id)) schedule(context, item.id, item.scheduledAt, replace = false)
        }
    }
}
