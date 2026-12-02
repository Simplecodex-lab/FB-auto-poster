package com.autoposter.scheduler

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.autoposter.PosterApplication
import kotlinx.coroutines.runBlocking
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

object PosterScheduler {
    private const val DAILY_TAG = "page-poster-daily"
    private val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd@HH:mm")

    fun update(context: Context, enabled: Boolean) {
        WorkManager.getInstance(context).cancelAllWorkByTag(DAILY_TAG)
        if (enabled) scheduleNext(context)
    }

    fun scheduleNext(context: Context) {
        val settings = runBlocking { (context.applicationContext as PosterApplication).database.dao().getSettings() } ?: return
        if (!settings.autoSchedule) return
        val now = LocalDateTime.now()
        val parts = settings.dailyTime.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull() ?: 9
        val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
        var next = now.toLocalDate().atTime(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
        if (!next.isAfter(now)) next = next.plusDays(1)
        val slot = next.format(formatter)
        val delay = java.time.Duration.between(now, next).toMillis().coerceAtLeast(0)
        val request = OneTimeWorkRequestBuilder<PublishWorker>()
            .setInputData(workDataOf(PublishWorker.KEY_SCHEDULED to true, PublishWorker.KEY_SLOT to slot))
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag(DAILY_TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("$DAILY_TAG-$slot", ExistingWorkPolicy.KEEP, request)
    }

    fun enqueueNow(context: Context, itemId: Long) {
        val request = OneTimeWorkRequestBuilder<PublishWorker>()
            .setInputData(workDataOf(PublishWorker.KEY_ITEM_ID to itemId, PublishWorker.KEY_SCHEDULED to false))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueue(request)
    }
}
