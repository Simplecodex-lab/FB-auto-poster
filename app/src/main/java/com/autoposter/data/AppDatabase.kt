package com.autoposter.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PosterDao {
    @Query("SELECT * FROM queue ORDER BY position ASC, addedAt ASC") fun observeQueue(): Flow<List<QueueItem>>
    @Query("SELECT * FROM queue WHERE id = :id LIMIT 1") suspend fun getItem(id: Long): QueueItem?
    @Query("SELECT * FROM queue ORDER BY position ASC, addedAt ASC LIMIT 1") suspend fun firstItem(): QueueItem?
    @Insert suspend fun insertItem(item: QueueItem): Long
    @Update suspend fun updateItem(item: QueueItem)
    @Query("DELETE FROM queue WHERE id = :id") suspend fun deleteItem(id: Long)
    @Query("SELECT * FROM settings WHERE id = 1 LIMIT 1") fun observeSettings(): Flow<AppSettings?>
    @Query("SELECT * FROM settings WHERE id = 1 LIMIT 1") suspend fun getSettings(): AppSettings?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveSettings(settings: AppSettings)
    @Query("SELECT * FROM post_logs ORDER BY createdAt DESC") fun observeLogs(): Flow<List<PostLog>>
    @Insert suspend fun insertLog(log: PostLog): Long
    @Query("SELECT EXISTS(SELECT 1 FROM post_logs WHERE slotKey = :slot AND status IN ('SUCCESS', 'DRY RUN'))") suspend fun successfulSlotExists(slot: String): Boolean
}

@Database(entities = [QueueItem::class, AppSettings::class, PostLog::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() { abstract fun dao(): PosterDao }
