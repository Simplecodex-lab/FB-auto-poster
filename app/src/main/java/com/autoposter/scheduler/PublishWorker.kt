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
import com.autoposter.PosterApplication
import com.autoposter.data.PostLog
import com.autoposter.data.TokenStore
import com.autoposter.graph.GraphApi
import kotlinx.coroutines.guava.await

class PublishWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val KEY_ITEM_ID = "queue_item_id"
        const val KEY_SCHEDULED = "scheduled"
        private const val CHANNEL_ID = "publishing"
    }

    override suspend fun doWork(): Result {
        val dao = (applicationContext as PosterApplication).database.dao()
        val scheduled = inputData.getBoolean(KEY_SCHEDULED, false)
        val itemId = inputData.getLong(KEY_ITEM_ID, -1L)
        val item = (if (itemId > 0) dao.getItem(itemId) else null) ?: return Result.success() // already posted or removed

        val slot = if (scheduled) "item_${item.id}_${item.scheduledAt}" else null
        if (slot != null && dao.successfulSlotExists(slot)) return Result.success()

        val attempt = if (scheduled) "Scheduled" else "Manual"
        try {
            runCatching { setForegroundAsync(createForeground("Publishing ${item.displayName}")).await() }
            val settings = dao.getSettings()
            if (settings?.dryRun != false) {
                val selectedPage = if (item.pageId.isBlank()) null else dao.getPage(item.pageId)
                val destination = selectedPage?.name ?: "Page not selected"
                dao.insertLog(PostLog(queueItemId = item.id, itemName = item.displayName, attemptType = attempt,
                    status = "DRY RUN", message = "Simulated only; nothing was sent to Facebook. Target: $destination.", slotKey = slot))
                dao.deleteItem(item.id)
            } else {
                require(item.pageId.isNotBlank()) { "Choose a Facebook Page for this video." }
                val page = dao.getPage(item.pageId) ?: error("The selected Page is not saved. Add the Page again in the Pages tab.")
                val token = TokenStore(applicationContext).getPageToken(page.pageId)
                require(token.isNotBlank()) { "No encrypted Page token was saved for ${page.name}. Re-import Pages." }
                val api = GraphApi(applicationContext.contentResolver)
                val result = if (item.postType.equals("Reel", ignoreCase = true)) {
                    api.publishReel(page.pageId, token, Uri.parse(item.uri), item.description)
                } else {
                    api.publishStandard(page.pageId, token, Uri.parse(item.uri), item.title, item.description)
                }
                dao.insertLog(PostLog(queueItemId = item.id, itemName = item.displayName, attemptType = attempt,
                    status = "SUCCESS", facebookId = result.id, message = "${result.message} · Page: ${page.name} (${page.pageId})", slotKey = slot))
                dao.deleteItem(item.id)
            }
            return Result.success()
        } catch (e: Exception) {
            val message = e.message ?: e.javaClass.simpleName
            val target = if (item.pageId.isBlank()) "No target Page selected" else "Target Page ID ${item.pageId}"
            dao.insertLog(PostLog(queueItemId = item.id, itemName = item.displayName, attemptType = attempt,
                status = "FAILED", message = "$target · $message", slotKey = slot))
            return if (runAttemptCount < 3) Result.retry() else Result.failure()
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
