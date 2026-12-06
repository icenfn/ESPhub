package io.esphub.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [QuickCommand::class, MonitorLog::class],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun quickCommandDao(): QuickCommandDao
    abstract fun monitorLogDao(): MonitorLogDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "esphub.db",
            ).fallbackToDestructiveMigration().build().also { instance = it }
        }
    }
}
