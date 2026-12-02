package com.autoposter.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "queue")
data class QueueItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uri: String,
    val displayName: String,
    val postType: String,
    val title: String,
    val description: String,
    val addedAt: Long = System.currentTimeMillis(),
    val position: Int = 0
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
