package com.nexo.mailai.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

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

@Dao
interface UserSkillDao {
  @Query("SELECT * FROM user_skills WHERE accountId = :accountId ORDER BY updatedAtMs DESC")
  suspend fun list(accountId: String): List<UserSkillEntity>

  @Query("SELECT * FROM user_skills WHERE accountId = :accountId ORDER BY updatedAtMs DESC")
  fun observe(accountId: String): Flow<List<UserSkillEntity>>

  @Query("SELECT * FROM user_skills WHERE accountId = :accountId AND lower(name) = lower(:name) LIMIT 1")
  suspend fun getByName(accountId: String, name: String): UserSkillEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: UserSkillEntity)

  @Query("DELETE FROM user_skills WHERE accountId = :accountId AND lower(name) = lower(:name)")
  suspend fun deleteByName(accountId: String, name: String): Int
}

@Dao
interface ContactProfileDao {
  @Query("SELECT * FROM contact_profiles WHERE accountId = :accountId ORDER BY updatedAtMs DESC")
  suspend fun list(accountId: String): List<ContactProfileEntity>

  @Query("SELECT * FROM contact_profiles WHERE accountId = :accountId AND lower(email) = lower(:email) LIMIT 1")
  suspend fun getByEmail(accountId: String, email: String): ContactProfileEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: ContactProfileEntity)

  @Query("DELETE FROM contact_profiles WHERE accountId = :accountId AND lower(email) = lower(:email)")
  suspend fun deleteByEmail(accountId: String, email: String): Int
}

@Dao
interface DraftEditPatternDao {
  @Query("SELECT * FROM draft_edit_patterns WHERE accountId = :accountId ORDER BY count DESC, updatedAtMs DESC")
  suspend fun list(accountId: String): List<DraftEditPatternEntity>

  @Query("SELECT * FROM draft_edit_patterns WHERE accountId = :accountId AND patternKey = :patternKey LIMIT 1")
  suspend fun get(accountId: String, patternKey: String): DraftEditPatternEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: DraftEditPatternEntity)

  @Query("UPDATE draft_edit_patterns SET status = :status, updatedAtMs = :updatedAtMs WHERE accountId = :accountId AND patternKey = :patternKey")
  suspend fun updateStatus(accountId: String, patternKey: String, status: String, updatedAtMs: Long)
}

@Dao
interface RecurringTaskDao {
  @Query("SELECT * FROM recurring_tasks WHERE accountId = :accountId ORDER BY createdAtMs DESC")
  suspend fun list(accountId: String): List<RecurringTaskEntity>

  @Query("SELECT * FROM recurring_tasks WHERE enabled = 1 AND nextRunAtMs > 0 AND nextRunAtMs <= :nowMs")
  suspend fun getDue(nowMs: Long): List<RecurringTaskEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: RecurringTaskEntity)

  @Query("UPDATE recurring_tasks SET lastRunAtMs = :lastRunAtMs, nextRunAtMs = :nextRunAtMs WHERE id = :id")
  suspend fun markRan(id: String, lastRunAtMs: Long, nextRunAtMs: Long)

  @Query("DELETE FROM recurring_tasks WHERE id = :id")
  suspend fun deleteById(id: String): Int
}

@Dao
interface McpServerDao {
  @Query("SELECT * FROM mcp_servers WHERE accountId = :accountId ORDER BY createdAtMs DESC")
  suspend fun list(accountId: String): List<McpServerEntity>

  @Query("SELECT * FROM mcp_servers WHERE id = :id OR (accountId = :accountId AND lower(name) = lower(:id)) LIMIT 1")
  suspend fun find(accountId: String, id: String): McpServerEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: McpServerEntity)

  @Query("DELETE FROM mcp_servers WHERE id = :id")
  suspend fun deleteById(id: String): Int
}

@Dao
interface EmailEmbeddingDao {
  @Query("SELECT * FROM email_embeddings WHERE accountId = :accountId ORDER BY updatedAtMs DESC LIMIT :limit")
  suspend fun list(accountId: String, limit: Int = 500): List<EmailEmbeddingEntity>

  @Query("SELECT COUNT(*) FROM email_embeddings WHERE accountId = :accountId")
  suspend fun count(accountId: String): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(items: List<EmailEmbeddingEntity>)

  @Query("DELETE FROM email_embeddings WHERE accountId = :accountId")
  suspend fun clearAccount(accountId: String)
}
