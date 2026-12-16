package io.esphub.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface QuickCommandDao {
    @Query("SELECT * FROM quick_commands ORDER BY sortOrder ASC, id ASC")
    fun observeAll(): Flow<List<QuickCommand>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(command: QuickCommand): Long

    @Query("DELETE FROM quick_commands WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COUNT(*) FROM quick_commands")
    suspend fun count(): Int
}

@Dao
interface MonitorLogDao {
    @Query("SELECT * FROM monitor_logs ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<MonitorLog>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: MonitorLog): Long

    @Query("DELETE FROM monitor_logs WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM monitor_logs")
    suspend fun clear()
}
