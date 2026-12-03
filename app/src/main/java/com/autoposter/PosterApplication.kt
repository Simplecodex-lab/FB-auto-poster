package com.autoposter

import android.app.Application
import androidx.room.Room
import com.autoposter.data.AppDatabase

class PosterApplication : Application() {
    val database: AppDatabase by lazy {
        Room.databaseBuilder(this, AppDatabase::class.java, "page_poster.db")
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
            .build()
    }
}
