package com.autoposter.scheduler

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.guava.await
import com.autoposter.PosterApplication
import com.autoposter.R
import com.autoposter.data.PostLog
import com.autoposter.data.TokenStore
import com.autoposter.graph.GraphApi
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class PublishWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val KEY_ITEM_ID = "queue_item_id"
        const val KEY_SCHEDULED = "scheduled"
        const val KEY_SLOT = "slot_key"
        private const val CHANNEL_ID = "publishing"
    }

    override suspend fun doWork(): Result {
        val dao = (applicationContext as PosterApplication).database.dao()
        val scheduled = inputData.getBoolean(KEY_SCHEDULED, false)
        val slot = inputData.getString(KEY_SLOT)
        val itemId = inputData.getLong(KEY_ITEM_ID, -1L)
        if (scheduled && !slot.isNullOrBlank() && dao.successfulSlotExists(slot)) {
            PosterScheduler.scheduleNext(applicationContext)
            return Result.success()
        }
        val item = if (itemId > 0) dao.getItem(itemId) else dao.firstItem()
        if (item == null) {
            if (scheduled) PosterScheduler.scheduleNext(applicationContext)
            return Result.success()
        }
        val attempt = if (scheduled) "Scheduled" else "Manual"
        try {
            setForegroundAsync(createForeground("Publishing ${item.displayName}")).await()
            val settings = dao.getSettings()
            val dryRun = settings?.dryRun ?: true
            if (dryRun) {
                dao.insertLog(PostLog(queueItemId = item.id, itemName = item.displayName, attemptType = attempt,
                    status = "DRY RUN", message = "Simulated only; nothing was sent to Facebook.", slotKey = slot))
                dao.deleteItem(item.id)
            } else {
                val pageId = settings?.pageId.orEmpty()
                val token = TokenStore(applicationContext).getToken()
                require(pageId.isNotBlank()) { "Enter a Facebook Page ID in Settings." }
                require(token.isNotBlank()) { "Save a Page Access Token in Settings." }
                val api = GraphApi(applicationContext.contentResolver)
                val result = if (item.postType.equals("Reel", ignoreCase = true)) {
                    api.publishReel(pageId, token, Uri.parse(item.uri), item.description)
                } else {
                    api.publishStandard(pageId, token, Uri.parse(item.uri), item.title, item.description)
                }
                dao.insertLog(PostLog(queueItemId = item.id, itemName = item.displayName, attemptType = attempt,
                    status = "SUCCESS", facebookId = result.id, message = result.message, slotKey = slot))
                dao.deleteItem(item.id)
            }
            return Result.success()
        } catch (e: Exception) {
            val message = e.message ?: e.javaClass.simpleName
            dao.insertLog(PostLog(queueItemId = item.id, itemName = item.displayName, attemptType = attempt,
                status = "FAILED", message = message, slotKey = slot))
            return if (runAttemptCount < 3) Result.retry() else Result.failure()
        } finally {
            if (scheduled) PosterScheduler.scheduleNext(applicationContext)
        }
    }

    private fun createForeground(text: String): ForegroundInfo {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Video publishing", NotificationManager.IMPORTANCE_LOW))
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Page Auto Poster")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(42, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(42, notification)
    }
}
