package com.autoposter.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One video waiting to be published.
 * scheduledAt == 0  -> saved as a Draft (no upload time yet)
 * scheduledAt  > 0  -> Scheduled; uploads automatically at that moment (epoch millis)
 */
@Entity(tableName = "queue")
data class QueueItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uri: String,
    val displayName: String,
    val postType: String,
    val title: String,
    val description: String,
    val addedAt: Long = System.currentTimeMillis(),
    val position: Int = 0,
    @ColumnInfo(defaultValue = "''") val pageId: String = "",
    @ColumnInfo(defaultValue = "0") val scheduledAt: Long = 0
)

@Entity(tableName = "settings")
data class AppSettings(
    @PrimaryKey val id: Int = 1,
    val pageId: String = "",
    val autoSchedule: Boolean = false,
    val dailyTime: String = "09:00",
    val defaultPostType: String = "Reel",
    val dryRun: Boolean = true
)

@Entity(tableName = "saved_pages")
data class SavedPage(
    @PrimaryKey val pageId: String,
    val name: String,
    val importedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "post_logs")
data class PostLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val queueItemId: Long? = null,
    val itemName: String,
    val attemptType: String,
    val status: String,
    val createdAt: Long = System.currentTimeMillis(),
    val facebookId: String? = null,
    val message: String = "",
    val slotKey: String? = null
)
