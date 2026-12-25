package com.nexo.mailai.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
  @Query("SELECT * FROM accounts ORDER BY addedAt ASC")
  fun observeAccounts(): Flow<List<AccountEntity>>

  @Query("SELECT * FROM accounts ORDER BY addedAt ASC")
  suspend fun getAccounts(): List<AccountEntity>

  @Query("SELECT * FROM accounts WHERE isActive = 1 LIMIT 1")
  fun observeActiveAccount(): Flow<AccountEntity?>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(account: AccountEntity)

  @Query("UPDATE accounts SET isActive = (accountId = :accountId)")
  suspend fun setActive(accountId: String)

  @Query("DELETE FROM accounts WHERE accountId = :accountId")
  suspend fun deleteById(accountId: String)

  @Query("UPDATE chat_conversations SET accountId = :toAccountId WHERE accountId = :fromAccountId")
  suspend fun migrateConversationsAccount(fromAccountId: String, toAccountId: String)

  @Query("UPDATE chat_messages SET accountId = :toAccountId WHERE accountId = :fromAccountId")
  suspend fun migrateMessagesAccount(fromAccountId: String, toAccountId: String)

  @Query("UPDATE ai_memories SET accountId = :toAccountId WHERE accountId = :fromAccountId")
  suspend fun migrateMemoriesAccount(fromAccountId: String, toAccountId: String)

  @Query("UPDATE reminders SET accountId = :toAccountId WHERE accountId = :fromAccountId")
  suspend fun migrateRemindersAccount(fromAccountId: String, toAccountId: String)

  @Query("UPDATE prompt_templates SET accountId = :toAccountId WHERE accountId = :fromAccountId")
  suspend fun migratePromptTemplatesAccount(fromAccountId: String, toAccountId: String)

  @Query("UPDATE tracked_records SET accountId = :toAccountId WHERE accountId = :fromAccountId")
  suspend fun migrateTrackedRecordsAccount(fromAccountId: String, toAccountId: String)

  @Query("UPDATE mail_merge_jobs SET accountId = :toAccountId WHERE accountId = :fromAccountId")
  suspend fun migrateMailMergeJobsAccount(fromAccountId: String, toAccountId: String)

  @Transaction
  suspend fun upsertAndMigrateGuestData(
    account: AccountEntity,
    makeActive: Boolean,
    guestAccountId: String,
  ) {
    if (account.accountId != guestAccountId) {
      migrateConversationsAccount(guestAccountId, account.accountId)
      migrateMessagesAccount(guestAccountId, account.accountId)
      migrateMemoriesAccount(guestAccountId, account.accountId)
      migrateRemindersAccount(guestAccountId, account.accountId)
      migratePromptTemplatesAccount(guestAccountId, account.accountId)
      migrateTrackedRecordsAccount(guestAccountId, account.accountId)
      migrateMailMergeJobsAccount(guestAccountId, account.accountId)
    }
    upsert(account)
    if (makeActive) {
      setActive(account.accountId)
    }
  }
}

@Dao
interface MailDao {
  @Query(
    """SELECT * FROM mail_threads WHERE accountId = :accountId AND folderKey = :folderKey
       ORDER BY timestampMs DESC""",
  )
  fun observeThreads(accountId: String, folderKey: String): Flow<List<MailThreadEntity>>

  @Query(
    """SELECT * FROM mail_threads WHERE accountId = :accountId
       ORDER BY timestampMs DESC""",
  )
  fun observeAllThreads(accountId: String): Flow<List<MailThreadEntity>>

  @Query(
    """SELECT * FROM mail_threads WHERE accountId = :accountId AND threadId = :threadId LIMIT 1""",
  )
  suspend fun getThread(accountId: String, threadId: String): MailThreadEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertThreads(threads: List<MailThreadEntity>)

  @Query("DELETE FROM mail_threads WHERE accountId = :accountId AND folderKey = :folderKey")
  suspend fun clearFolder(accountId: String, folderKey: String)

  @Query("DELETE FROM mail_threads WHERE accountId = :accountId")
  suspend fun clearAccount(accountId: String)

  @Query(
    """UPDATE mail_threads SET isUnread = :isUnread
       WHERE accountId = :accountId AND threadId = :threadId""",
  )
  suspend fun setUnread(accountId: String, threadId: String, isUnread: Boolean)

  @Query(
    """UPDATE mail_threads SET isStarred = :isStarred
       WHERE accountId = :accountId AND threadId = :threadId""",
  )
  suspend fun setStarred(accountId: String, threadId: String, isStarred: Boolean)

  @Query(
    """UPDATE mail_threads SET cachedAiSummary = :summary, cachedAiSummaryAtMs = :timestampMs
       WHERE accountId = :accountId AND threadId = :threadId""",
  )
  suspend fun saveAiSummary(accountId: String, threadId: String, summary: String, timestampMs: Long)

  @Query("DELETE FROM mail_threads WHERE accountId = :accountId AND threadId = :threadId")
  suspend fun deleteThread(accountId: String, threadId: String)

  @Query("SELECT * FROM mail_labels WHERE accountId = :accountId ORDER BY type DESC, name ASC")
  fun observeLabels(accountId: String): Flow<List<MailLabelEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertLabels(labels: List<MailLabelEntity>)

  @Query("DELETE FROM mail_labels WHERE accountId = :accountId")
  suspend fun clearLabels(accountId: String)

  @Query("SELECT COUNT(*) FROM mail_threads WHERE accountId = :accountId AND folderKey = 'INBOX' AND isUnread = 1")
  suspend fun getUnreadInboxCount(accountId: String): Int

  @Query("SELECT * FROM mail_threads WHERE accountId = :accountId AND folderKey = 'INBOX' ORDER BY isImportant DESC, isUnread DESC, timestampMs DESC LIMIT :limit")
  suspend fun getTopInboxThreads(accountId: String, limit: Int): List<MailThreadEntity>

  @Query("SELECT * FROM mail_threads WHERE accountId = :accountId AND (senderEmail LIKE '%' || :query || '%' ESCAPE '\\' OR senderName LIKE '%' || :query || '%' ESCAPE '\\') GROUP BY senderEmail ORDER BY MAX(timestampMs) DESC LIMIT :limit")
  suspend fun searchSenders(accountId: String, query: String, limit: Int): List<MailThreadEntity>

  @Query("SELECT * FROM mail_threads WHERE accountId = :accountId ORDER BY timestampMs DESC LIMIT :limit")
  suspend fun getRecentCachedThreads(accountId: String, limit: Int): List<MailThreadEntity>
}

@Dao
interface OutboxDao {
  @Query("SELECT * FROM outbox WHERE accountId = :accountId ORDER BY createdAtMs DESC")
  fun observeOutbox(accountId: String): Flow<List<OutboxEntity>>

  @Query("SELECT COUNT(*) FROM outbox WHERE accountId = :accountId AND status != 'SENT'")
  fun observePendingCount(accountId: String): Flow<Int>

  @Query("SELECT * FROM outbox WHERE accountId = :accountId AND status IN ('PENDING', 'FAILED') ORDER BY createdAtMs ASC")
  suspend fun getPendingItems(accountId: String): List<OutboxEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(item: OutboxEntity)

  @Query("DELETE FROM outbox WHERE id = :id")
  suspend fun deleteById(id: String)

  @Query("DELETE FROM outbox WHERE accountId = :accountId")
  suspend fun clearAccount(accountId: String)

  @Query("SELECT * FROM outbox WHERE id = :id LIMIT 1")
  suspend fun getById(id: String): OutboxEntity?

  @Query("UPDATE outbox SET status = 'SENDING' WHERE id = :id AND status IN ('PENDING', 'FAILED')")
  suspend fun claimForSending(id: String): Int

  @Query("SELECT * FROM outbox WHERE status = 'PENDING' AND scheduledAtMs > 0 AND scheduledAtMs <= :nowMs ORDER BY scheduledAtMs ASC")
  suspend fun getDueScheduledItems(nowMs: Long): List<OutboxEntity>

  @Query("SELECT * FROM outbox WHERE status IN ('PENDING', 'FAILED') AND (scheduledAtMs = 0 OR scheduledAtMs <= :nowMs) ORDER BY createdAtMs ASC")
  suspend fun getDueItems(nowMs: Long): List<OutboxEntity>
}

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
interface EmailTemplateDao {
  @Query("SELECT * FROM email_templates WHERE accountId = :accountId ORDER BY updatedAtMs DESC")
  fun observeTemplates(accountId: String): Flow<List<EmailTemplateEntity>>

  @Query("SELECT * FROM email_templates WHERE accountId = :accountId ORDER BY updatedAtMs DESC")
  suspend fun getTemplates(accountId: String): List<EmailTemplateEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: EmailTemplateEntity)

  @Query("DELETE FROM email_templates WHERE id = :id")
  suspend fun deleteById(id: String)
}

@Dao
interface LocalRuleDao {
  @Query("SELECT * FROM local_rules WHERE accountId = :accountId ORDER BY createdAtMs DESC")
  fun observeRules(accountId: String): Flow<List<LocalRuleEntity>>

  @Query("SELECT * FROM local_rules WHERE accountId = :accountId AND enabled = 1 ORDER BY createdAtMs ASC")
  suspend fun getEnabledRules(accountId: String): List<LocalRuleEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: LocalRuleEntity)

  @Query("UPDATE local_rules SET enabled = :enabled WHERE id = :id")
  suspend fun setEnabled(id: String, enabled: Boolean)

  @Query("DELETE FROM local_rules WHERE id = :id")
  suspend fun deleteById(id: String)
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

@Dao
interface TrackedRecordDao {
  @Query("SELECT * FROM tracked_records WHERE accountId = :accountId AND type = :type ORDER BY CASE WHEN status = 'open' THEN 0 ELSE 1 END, dueAtMs ASC, updatedAtMs DESC")
  fun observeByType(accountId: String, type: String): Flow<List<TrackedRecordEntity>>

  @Query("SELECT * FROM tracked_records WHERE accountId = :accountId AND type = :type ORDER BY CASE WHEN status = 'open' THEN 0 ELSE 1 END, dueAtMs ASC, updatedAtMs DESC")
  suspend fun getByType(accountId: String, type: String): List<TrackedRecordEntity>

  @Query("SELECT * FROM tracked_records WHERE accountId = :accountId AND status = 'open' AND type = :type ORDER BY dueAtMs ASC")
  suspend fun getOpenByType(accountId: String, type: String): List<TrackedRecordEntity>

  @Query("SELECT * FROM tracked_records WHERE type = 'waiting_reply' AND status = 'open' AND dueAtMs > 0 AND dueAtMs <= :nowMs ORDER BY dueAtMs ASC")
  suspend fun getDueWaitingReplies(nowMs: Long): List<TrackedRecordEntity>

  @Query("SELECT * FROM tracked_records WHERE id = :id LIMIT 1")
  suspend fun getById(id: String): TrackedRecordEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: TrackedRecordEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(entities: List<TrackedRecordEntity>)

  @Query("UPDATE tracked_records SET status = :status, updatedAtMs = :updatedAtMs WHERE id = :id")
  suspend fun updateStatus(id: String, status: String, updatedAtMs: Long)

  @Query("DELETE FROM tracked_records WHERE id = :id")
  suspend fun deleteById(id: String)
}

@Dao
interface IndexedAttachmentDao {
  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(items: List<IndexedAttachmentEntity>)

  @Query("SELECT * FROM attachment_index WHERE accountId = :accountId ORDER BY indexedAtMs DESC LIMIT :limit")
  suspend fun listRecent(accountId: String, limit: Int): List<IndexedAttachmentEntity>

  @Query(
    """SELECT * FROM attachment_index WHERE accountId = :accountId
       AND (fileName LIKE '%' || :query || '%' ESCAPE '\'
         OR subject LIKE '%' || :query || '%' ESCAPE '\'
         OR senderName LIKE '%' || :query || '%' ESCAPE '\'
         OR extractedText LIKE '%' || :query || '%' ESCAPE '\')
       ORDER BY indexedAtMs DESC LIMIT :limit""",
  )
  suspend fun search(accountId: String, query: String, limit: Int): List<IndexedAttachmentEntity>

  @Query("SELECT COUNT(*) FROM attachment_index WHERE accountId = :accountId")
  suspend fun countForAccount(accountId: String): Int
}

@Dao
interface MailMergeDao {
  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertJob(job: MailMergeJobEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertRows(rows: List<MailMergeRowEntity>)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertRow(row: MailMergeRowEntity)

  @Query("SELECT * FROM mail_merge_jobs WHERE id = :jobId LIMIT 1")
  suspend fun getJob(jobId: String): MailMergeJobEntity?

  @Query("SELECT * FROM mail_merge_jobs WHERE conversationId = :conversationId ORDER BY updatedAtMs DESC LIMIT :limit")
  suspend fun getJobsForConversation(conversationId: String, limit: Int = 10): List<MailMergeJobEntity>

  @Query("SELECT * FROM mail_merge_rows WHERE jobId = :jobId ORDER BY rowIndex ASC")
  suspend fun getRows(jobId: String): List<MailMergeRowEntity>

  @Query("SELECT * FROM mail_merge_rows WHERE jobId = :jobId AND status = 'pending' ORDER BY rowIndex ASC")
  suspend fun getPendingRows(jobId: String): List<MailMergeRowEntity>

  @Query("UPDATE mail_merge_rows SET status = 'sending' WHERE id = :rowId AND status = 'pending'")
  suspend fun claimRowForSending(rowId: String): Int

  @Query("UPDATE mail_merge_jobs SET status = :status, sentCount = :sentCount, failedCount = :failedCount, lastError = :lastError, updatedAtMs = :updatedAtMs WHERE id = :jobId")
  suspend fun updateJobProgress(
    jobId: String,
    status: String,
    sentCount: Int,
    failedCount: Int,
    lastError: String?,
    updatedAtMs: Long,
  )

  @Query("DELETE FROM mail_merge_rows WHERE jobId IN (SELECT id FROM mail_merge_jobs WHERE conversationId = :conversationId)")
  suspend fun deleteRowsForConversation(conversationId: String)

  @Query("DELETE FROM mail_merge_jobs WHERE conversationId = :conversationId")
  suspend fun deleteJobsForConversation(conversationId: String)
}
