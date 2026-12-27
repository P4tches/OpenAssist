package dev.openassist.core.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "threads")
data class ThreadEntity(
    @PrimaryKey val id: String,
    val title: String,
    val profileId: String,
    val updatedAt: Long
)

@Entity(
    tableName = "messages",
    indices = [Index(value = ["threadId"])]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val threadId: String,
    val role: String,
    val content: String,
    val createdAt: Long
)
