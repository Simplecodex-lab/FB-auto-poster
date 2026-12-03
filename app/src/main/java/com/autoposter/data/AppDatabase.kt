package com.autoposter.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface PosterDao {
    // Scheduled videos first (earliest time on top), drafts at the bottom.
    @Query("SELECT * FROM queue ORDER BY CASE WHEN scheduledAt = 0 THEN 1 ELSE 0 END, scheduledAt ASC, addedAt ASC")
    fun observeQueue(): Flow<List<QueueItem>>
    @Query("SELECT * FROM queue WHERE id = :id LIMIT 1") suspend fun getItem(id: Long): QueueItem?
    @Query("SELECT * FROM queue ORDER BY position ASC, addedAt ASC LIMIT 1") suspend fun firstItem(): QueueItem?
    @Query("SELECT * FROM queue WHERE scheduledAt > 0") suspend fun scheduledItems(): List<QueueItem>
    @Query("SELECT MAX(scheduledAt) FROM queue WHERE pageId = :pageId") suspend fun lastScheduledFor(pageId: String): Long?
    @Insert suspend fun insertItem(item: QueueItem): Long
    @Update suspend fun updateItem(item: QueueItem)
    @Query("DELETE FROM queue WHERE id = :id") suspend fun deleteItem(id: Long)

    @Query("SELECT * FROM settings WHERE id = 1 LIMIT 1") fun observeSettings(): Flow<AppSettings?>
    @Query("SELECT * FROM settings WHERE id = 1 LIMIT 1") suspend fun getSettings(): AppSettings?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveSettings(settings: AppSettings)

    @Query("SELECT * FROM saved_pages ORDER BY name COLLATE NOCASE ASC") fun observePages(): Flow<List<SavedPage>>
    @Query("SELECT * FROM saved_pages WHERE pageId = :pageId LIMIT 1") suspend fun getPage(pageId: String): SavedPage?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun savePage(page: SavedPage)
    @Query("DELETE FROM saved_pages WHERE pageId = :pageId") suspend fun deletePage(pageId: String)

    @Query("SELECT * FROM post_logs ORDER BY createdAt DESC") fun observeLogs(): Flow<List<PostLog>>
    @Insert suspend fun insertLog(log: PostLog): Long
    @Query("SELECT EXISTS(SELECT 1 FROM post_logs WHERE slotKey = :slot AND status IN ('SUCCESS', 'DRY RUN'))") suspend fun successfulSlotExists(slot: String): Boolean
    @Query("SELECT EXISTS(SELECT 1 FROM post_logs WHERE queueItemId = :id AND status = 'FAILED')") suspend fun hasFailed(id: Long): Boolean
}

@Database(entities = [QueueItem::class, AppSettings::class, SavedPage::class, PostLog::class], version = 3, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): PosterDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE queue ADD COLUMN pageId TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE TABLE IF NOT EXISTS saved_pages (pageId TEXT NOT NULL, name TEXT NOT NULL, importedAt INTEGER NOT NULL, PRIMARY KEY(pageId))")
            }
        }
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE queue ADD COLUMN scheduledAt INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}
