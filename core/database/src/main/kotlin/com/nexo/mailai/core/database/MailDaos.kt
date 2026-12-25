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

  @Query("UPDATE user_skills SET accountId = :toAccountId WHERE accountId = :fromAccountId")
  suspend fun migrateUserSkillsAccount(fromAccountId: String, toAccountId: String)

  @Query("UPDATE contact_profiles SET accountId = :toAccountId WHERE accountId = :fromAccountId")
  suspend fun migrateContactProfilesAccount(fromAccountId: String, toAccountId: String)

  @Query("UPDATE recurring_tasks SET accountId = :toAccountId WHERE accountId = :fromAccountId")
  suspend fun migrateRecurringTasksAccount(fromAccountId: String, toAccountId: String)

  @Query("UPDATE mcp_servers SET accountId = :toAccountId WHERE accountId = :fromAccountId")
  suspend fun migrateMcpServersAccount(fromAccountId: String, toAccountId: String)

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
      migrateUserSkillsAccount(guestAccountId, account.accountId)
      migrateContactProfilesAccount(guestAccountId, account.accountId)
      migrateRecurringTasksAccount(guestAccountId, account.accountId)
      migrateMcpServersAccount(guestAccountId, account.accountId)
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
interface AttachmentSaveRuleDao {
  @Query("SELECT * FROM attachment_save_rules WHERE accountId = :accountId ORDER BY createdAtMs DESC")
  suspend fun list(accountId: String): List<AttachmentSaveRuleEntity>

  @Query("SELECT * FROM attachment_save_rules WHERE accountId = :accountId AND enabled = 1")
  suspend fun getEnabled(accountId: String): List<AttachmentSaveRuleEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: AttachmentSaveRuleEntity)

  @Query("DELETE FROM attachment_save_rules WHERE id = :id")
  suspend fun deleteById(id: String): Int
}
