package com.nexo.mailai.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
  @Query(
    """SELECT * FROM chat_conversations WHERE accountId = :accountId
       ORDER BY isPinned DESC, updatedAtMs DESC""",
  )
  fun observeConversations(accountId: String): Flow<List<ChatConversationEntity>>

  @Query(
    """SELECT * FROM chat_conversations WHERE accountId = :accountId
       ORDER BY updatedAtMs DESC LIMIT :limit""",
  )
  suspend fun getRecentConversations(accountId: String, limit: Int): List<ChatConversationEntity>

  @Query(
    """SELECT * FROM chat_conversations WHERE accountId = :accountId
       AND title LIKE '%' || :query || '%' ESCAPE '\'
       ORDER BY updatedAtMs DESC LIMIT :limit""",
  )
  suspend fun searchConversationsByTitle(accountId: String, query: String, limit: Int): List<ChatConversationEntity>

  @Query(
    """SELECT * FROM chat_messages WHERE accountId = :accountId
       AND isSystemNotice = 0 AND content LIKE '%' || :query || '%' ESCAPE '\'
       ORDER BY createdAtMs DESC LIMIT :limit""",
  )
  suspend fun searchMessagesByContent(accountId: String, query: String, limit: Int): List<ChatMessageEntity>

  @Query("SELECT * FROM chat_conversations WHERE id = :id LIMIT 1")
  suspend fun getConversation(id: String): ChatConversationEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertConversation(entity: ChatConversationEntity)

  @Query("UPDATE chat_conversations SET title = :title, updatedAtMs = :updatedAtMs WHERE id = :id")
  suspend fun renameConversation(id: String, title: String, updatedAtMs: Long)

  @Query("UPDATE chat_conversations SET isPinned = :pinned WHERE id = :id")
  suspend fun setPinned(id: String, pinned: Boolean)

  @Query("UPDATE chat_conversations SET folder = :folder, updatedAtMs = :updatedAtMs WHERE id = :id")
  suspend fun updateConversationFolder(id: String, folder: String?, updatedAtMs: Long)

  @Query("UPDATE chat_conversations SET tagsJson = :tagsJson, updatedAtMs = :updatedAtMs WHERE id = :id")
  suspend fun updateConversationTags(id: String, tagsJson: String, updatedAtMs: Long)

  @Query("UPDATE chat_conversations SET compactSummary = :summary WHERE id = :id")
  suspend fun saveCompactSummary(id: String, summary: String)

  @Query("UPDATE chat_conversations SET taskStatus = :status, taskPauseReason = :reason WHERE id = :id")
  suspend fun updateTaskState(id: String, status: String, reason: String?)

  @Query("UPDATE chat_conversations SET taskStatus = 'interrupted', taskPauseReason = 'Tác vụ bị gián đoạn trước khi hoàn tất.' WHERE taskStatus = 'running'")
  suspend fun markRunningTasksInterrupted()

  @Query("DELETE FROM chat_conversations WHERE id = :id")
  suspend fun deleteConversation(id: String)

  @Query("DELETE FROM chat_messages WHERE conversationId = :conversationId")
  suspend fun deleteMessagesForConversation(conversationId: String)

  @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY createdAtMs ASC")
  fun observeMessages(conversationId: String): Flow<List<ChatMessageEntity>>

  @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY createdAtMs ASC")
  suspend fun getMessages(conversationId: String): List<ChatMessageEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertMessage(entity: ChatMessageEntity)

  @Query("UPDATE chat_messages SET isPinned = :pinned WHERE id = :id")
  suspend fun setMessagePinned(id: String, pinned: Boolean)

  @Query("UPDATE chat_messages SET feedback = :feedback WHERE id = :id")
  suspend fun setMessageFeedback(id: String, feedback: String?)

  @Query(
    """UPDATE chat_messages SET content = :content, reasoningContent = :reasoningContent,
       modelId = :modelId, variantsJson = :variantsJson, activeVariantIndex = :activeVariantIndex
       WHERE id = :id""",
  )
  suspend fun updateMessageVariantSelection(
    id: String,
    content: String,
    reasoningContent: String?,
    modelId: String?,
    variantsJson: String,
    activeVariantIndex: Int,
  )

  @Query("DELETE FROM chat_messages WHERE id = :id")
  suspend fun deleteMessage(id: String)

  @Query("DELETE FROM chat_messages WHERE conversationId = :conversationId AND createdAtMs >= :fromMs")
  suspend fun deleteMessagesFrom(conversationId: String, fromMs: Long)

  @Query("SELECT DISTINCT conversationId FROM chat_messages WHERE accountId = :accountId AND isSystemNotice = 0 AND content LIKE '%' || :query || '%' ESCAPE '\\'")
  suspend fun findConversationIdsMatchingContent(accountId: String, query: String): List<String>

  @Query("SELECT * FROM ai_memories WHERE accountId = :accountId ORDER BY isPinned DESC, isEnabled DESC, updatedAtMs DESC")
  fun observeMemories(accountId: String): Flow<List<AiMemoryEntity>>

  @Query("SELECT * FROM ai_memories WHERE accountId = :accountId ORDER BY isPinned DESC, isEnabled DESC, updatedAtMs DESC")
  suspend fun getMemories(accountId: String): List<AiMemoryEntity>

  @Query("SELECT * FROM ai_memories WHERE id = :id LIMIT 1")
  suspend fun getMemory(id: String): AiMemoryEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertMemory(memory: AiMemoryEntity)

  @Query("UPDATE ai_memories SET isEnabled = :enabled WHERE id = :id")
  suspend fun setMemoryEnabled(id: String, enabled: Boolean)

  @Query("UPDATE ai_memories SET isPinned = :pinned WHERE id = :id")
  suspend fun setMemoryPinned(id: String, pinned: Boolean)

  @Query("UPDATE ai_memories SET lastUsedAtMs = :usedAtMs, accessCount = accessCount + 1 WHERE id = :id")
  suspend fun touchMemoryUsed(id: String, usedAtMs: Long)

  @Query("DELETE FROM ai_memories WHERE id = :id")
  suspend fun deleteMemory(id: String)

  @Query("DELETE FROM ai_memories WHERE accountId = :accountId")
  suspend fun clearMemories(accountId: String)

  @Query("SELECT * FROM queued_messages WHERE conversationId = :conversationId ORDER BY createdAtMs ASC")
  fun observeQueued(conversationId: String): Flow<List<QueuedMessageEntity>>

  @Query("SELECT * FROM queued_messages WHERE conversationId = :conversationId ORDER BY createdAtMs ASC")
  suspend fun getQueued(conversationId: String): List<QueuedMessageEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertQueued(item: QueuedMessageEntity)

  @Query("UPDATE queued_messages SET text = :text WHERE id = :id")
  suspend fun updateQueuedText(id: String, text: String)

  @Query("UPDATE queued_messages SET createdAtMs = :createdAtMs WHERE id = :id")
  suspend fun updateQueuedOrder(id: String, createdAtMs: Long)

  @Query("DELETE FROM queued_messages WHERE id = :id")
  suspend fun deleteQueued(id: String)
}

@Dao
interface ReminderDao {
  @Query("SELECT * FROM reminders WHERE accountId = :accountId AND isCancelled = 0 ORDER BY triggerAtMs ASC")
  fun observeActiveReminders(accountId: String): Flow<List<ReminderEntity>>

  @Query("SELECT * FROM reminders WHERE accountId = :accountId AND isCancelled = 0 ORDER BY triggerAtMs ASC")
  suspend fun getActiveReminders(accountId: String): List<ReminderEntity>

  @Query("SELECT * FROM reminders WHERE isCancelled = 0 ORDER BY triggerAtMs ASC")
  suspend fun getAllActiveReminders(): List<ReminderEntity>

  @Query("SELECT * FROM reminders WHERE id = :id LIMIT 1")
  suspend fun getReminder(id: String): ReminderEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertReminder(entity: ReminderEntity)

  @Query("UPDATE reminders SET isCancelled = 1 WHERE id = :id")
  suspend fun cancelReminder(id: String)
}

@Dao
interface ChatFolderDao {
  @Query("SELECT * FROM chat_folders WHERE accountId = :accountId ORDER BY createdAtMs ASC")
  fun observeFolders(accountId: String): Flow<List<ChatFolderEntity>>

  @Query("SELECT * FROM chat_folders WHERE accountId = :accountId ORDER BY createdAtMs ASC")
  suspend fun getFolders(accountId: String): List<ChatFolderEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: ChatFolderEntity)

  @Query("DELETE FROM chat_folders WHERE id = :id")
  suspend fun deleteById(id: String)
}

@Dao
interface UsageStatDao {
  @Query("SELECT * FROM usage_stats")
  fun observeAll(): Flow<List<UsageStatEntity>>

  @Query("SELECT * FROM usage_stats")
  suspend fun getAll(): List<UsageStatEntity>

  @Query("SELECT * FROM usage_stats WHERE statKey = :key LIMIT 1")
  suspend fun get(key: String): UsageStatEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: UsageStatEntity)

  @Transaction
  suspend fun increment(key: String, delta: Int = 1, nowMs: Long = System.currentTimeMillis()) {
    val existing = get(key)
    upsert(UsageStatEntity(key, (existing?.count ?: 0) + delta, nowMs))
  }

  @Query("DELETE FROM usage_stats")
  suspend fun clearAll()
}

@Dao
interface UsageEventDao {
  @Insert
  suspend fun insert(entity: UsageEventEntity): Long

  @Query("SELECT * FROM usage_events WHERE conversationId = :conversationId ORDER BY createdAtMs ASC, id ASC")
  fun observeForConversation(conversationId: String): Flow<List<UsageEventEntity>>

  @Query("SELECT * FROM usage_events WHERE conversationId = :conversationId ORDER BY createdAtMs ASC, id ASC")
  suspend fun getForConversation(conversationId: String): List<UsageEventEntity>

  @Query("SELECT * FROM usage_events WHERE createdAtMs >= :sinceMs AND createdAtMs < :untilMs ORDER BY createdAtMs ASC, id ASC")
  fun observeBetween(sinceMs: Long, untilMs: Long): Flow<List<UsageEventEntity>>

  @Query("SELECT * FROM usage_events ORDER BY createdAtMs ASC, id ASC")
  fun observeAll(): Flow<List<UsageEventEntity>>

  @Query("DELETE FROM usage_events WHERE conversationId = :conversationId")
  suspend fun deleteForConversation(conversationId: String)

  @Query("DELETE FROM usage_events")
  suspend fun clearAll()
}

@Dao
interface ThreadAiCacheDao {
  @Query(
    """SELECT * FROM thread_ai_cache
       WHERE accountId = :accountId AND threadId = :threadId AND kind = :kind LIMIT 1""",
  )
  suspend fun get(accountId: String, threadId: String, kind: String): ThreadAiCacheEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: ThreadAiCacheEntity)

  @Query("DELETE FROM thread_ai_cache WHERE accountId = :accountId AND threadId = :threadId")
  suspend fun deleteForThread(accountId: String, threadId: String)

  @Query("DELETE FROM thread_ai_cache WHERE accountId = :accountId")
  suspend fun clearAccount(accountId: String)
}

@Dao
interface PromptTemplateDao {
  @Query("SELECT * FROM prompt_templates WHERE accountId = :accountId ORDER BY updatedAtMs DESC")
  fun observeTemplates(accountId: String): Flow<List<PromptTemplateEntity>>

  @Query("SELECT * FROM prompt_templates WHERE accountId = :accountId ORDER BY updatedAtMs DESC")
  suspend fun getTemplates(accountId: String): List<PromptTemplateEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: PromptTemplateEntity)

  @Query("DELETE FROM prompt_templates WHERE id = :id")
  suspend fun deleteById(id: String)
}
