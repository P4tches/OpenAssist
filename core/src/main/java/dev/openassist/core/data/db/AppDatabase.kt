package dev.openassist.core.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
    @Query("SELECT * FROM threads ORDER BY updatedAt DESC")
    fun threads(): Flow<List<ThreadEntity>>

    @Query("SELECT * FROM threads ORDER BY updatedAt DESC")
    suspend fun threadsList(): List<ThreadEntity>

    @Query("SELECT * FROM threads WHERE id = :threadId LIMIT 1")
    suspend fun threadById(threadId: String): ThreadEntity?

    @Query("SELECT * FROM messages WHERE threadId = :threadId ORDER BY id ASC")
    fun messages(threadId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE threadId = :threadId ORDER BY id ASC")
    suspend fun messagesList(threadId: String): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertThread(thread: ThreadEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(messages: List<MessageEntity>)

    @Update
    suspend fun updateMessage(message: MessageEntity)

    @Query("UPDATE messages SET content = :content WHERE id = :id")
    suspend fun updateMessageContent(id: Long, content: String)

    @Query("UPDATE threads SET title = :title, updatedAt = :updatedAt WHERE id = :threadId")
    suspend fun updateThreadTitle(threadId: String, title: String, updatedAt: Long)

    @Query("UPDATE threads SET updatedAt = :updatedAt WHERE id = :threadId")
    suspend fun touchThread(threadId: String, updatedAt: Long)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteMessage(id: Long)

    @Query("DELETE FROM messages WHERE threadId = :threadId")
    suspend fun deleteMessages(threadId: String)

    @Query("DELETE FROM threads WHERE id = :threadId")
    suspend fun deleteThread(threadId: String)

    @Query("DELETE FROM messages")
    suspend fun clearMessages()

    @Query("DELETE FROM threads")
    suspend fun clearThreads()

    @Transaction
    suspend fun replaceThreadMessages(threadId: String, messages: List<MessageEntity>) {
        deleteMessages(threadId)
        insertMessages(messages)
    }
}

@Database(entities = [ThreadEntity::class, MessageEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "openassist.db")
                .fallbackToDestructiveMigration()
                .build()
    }
}
