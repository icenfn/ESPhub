package io.esphub.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "quick_commands")
data class QuickCommand(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String,
    val payload: String,
    val hex: Boolean,
    val appendNewline: Boolean = true,
    val sortOrder: Int = 0,
)

@Entity(tableName = "monitor_logs")
data class MonitorLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val content: String,
    val lineCount: Int,
    val createdAt: Long = System.currentTimeMillis(),
)
