package dev.openassist.core.data

import android.content.Context
import androidx.room.withTransaction
import dev.openassist.core.data.db.AppDatabase
import dev.openassist.core.data.db.MessageEntity
import dev.openassist.core.data.db.ThreadEntity
import dev.openassist.core.model.ChatMessage
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

class ConversationRepository(
    context: Context,
    private val db: AppDatabase = AppDatabase.create(context)
) {
    private val dao = db.chatDao()

    val threads: Flow<List<ThreadEntity>> = dao.threads()

    fun messages(threadId: String): Flow<List<MessageEntity>> = dao.messages(threadId)

    suspend fun createThread(profileId: String, initialTitle: String = "New chat"): ThreadEntity {
        val thread = ThreadEntity(
            id = UUID.randomUUID().toString(),
            title = initialTitle,
            profileId = profileId,
            updatedAt = System.currentTimeMillis()
        )
        dao.upsertThread(thread)
        return thread
    }

    suspend fun addMessage(threadId: String, role: String, content: String): MessageEntity {
        val now = System.currentTimeMillis()
        val message = MessageEntity(
            threadId = threadId,
            role = role,
            content = content,
            createdAt = now
        )
        val id = dao.insertMessage(message)
        dao.touchThread(threadId, now)
        return message.copy(id = id)
    }

    suspend fun updateMessage(id: Long, content: String) {
        dao.updateMessageContent(id, content)
    }

    suspend fun deleteMessage(id: Long) {
        dao.deleteMessage(id)
    }

    suspend fun touchThread(threadId: String) {
        dao.touchThread(threadId, System.currentTimeMillis())
    }

    suspend fun renameThreadIfNeeded(threadId: String, userText: String) {
        val thread = dao.threadById(threadId) ?: return
        if (thread.title == "New chat") {
            val title = userText.trim().replace(Regex("\\s+"), " ").take(60).ifBlank { "New chat" }
            dao.updateThreadTitle(threadId, title, System.currentTimeMillis())
        }
    }

    suspend fun deleteThread(threadId: String) {
        db.withTransaction {
            dao.deleteMessages(threadId)
            dao.deleteThread(threadId)
        }
    }

    suspend fun clearAll() {
        db.withTransaction {
            dao.clearMessages()
            dao.clearThreads()
        }
    }

    suspend fun loadChatMessages(threadId: String): List<ChatMessage> =
        dao.messagesList(threadId)
            .filterNot { it.role == "assistant" && it.content.isBlank() }
            .map { ChatMessage(it.role, it.content) }

    suspend fun hasThread(threadId: String): Boolean = dao.threadById(threadId) != null

    suspend fun thread(threadId: String): ThreadEntity? = dao.threadById(threadId)

    suspend fun mostRecentThread(): ThreadEntity? = dao.threadsList().firstOrNull()

    suspend fun firstThreadId(): String? = dao.threads().first().firstOrNull()?.id
}
