package com.nexo.mailai.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "accounts")
data class AccountEntity(
  @PrimaryKey val accountId: String,
  val email: String,
  val displayName: String,
  val avatarUrl: String?,
  val isActive: Boolean,
  val addedAt: Long,
)

@Entity(
  tableName = "mail_threads",
  primaryKeys = ["accountId", "threadId"],
  indices = [Index(value = ["accountId", "folderKey", "timestampMs"])],
)
data class MailThreadEntity(
  val accountId: String,
  val threadId: String,
  val folderKey: String,
  val senderName: String,
  val senderEmail: String,
  val subject: String,
  val snippet: String,
  val timestampMs: Long,
  val isUnread: Boolean,
  val isStarred: Boolean,
  val isImportant: Boolean,
  val hasAttachments: Boolean,
  val labelIdsJson: String,
  val messageCount: Int,
  val avatarColorIndex: Int,
  val cachedAiSummary: String? = null,
  val cachedAiSummaryAtMs: Long = 0L,
)

@Entity(
  tableName = "mail_labels",
  primaryKeys = ["accountId", "id"],
)
data class MailLabelEntity(
  val accountId: String,
  val id: String,
  val name: String,
  val type: String,
  val unreadCount: Int,
  val totalCount: Int,
)

@Entity(
  tableName = "outbox",
  indices = [Index(value = ["accountId", "createdAtMs"])],
)
data class OutboxEntity(
  @PrimaryKey val id: String,
  val accountId: String,
  val toJson: String,
  val ccJson: String,
  val bccJson: String,
  val subject: String,
  val body: String,
  val replyToThreadId: String?,
  val inReplyToHeader: String?,
  val attachmentUrisJson: String,
  val status: String,
  val lastError: String?,
  val createdAtMs: Long,
  val retryCount: Int,
  val htmlBody: String? = null,
  val scheduledAtMs: Long = 0L,
)

@Entity(
  tableName = "chat_conversations",
  indices = [Index(value = ["accountId", "isPinned", "updatedAtMs"])],
)
data class ChatConversationEntity(
  @PrimaryKey val id: String,
  val accountId: String,
  val title: String,
  val createdAtMs: Long,
  val updatedAtMs: Long,
  val isPinned: Boolean,
  val providerId: String,
  val modelId: String,
  val personaId: String,
  val personaSnapshotJson: String,
  val useMemory: Boolean,
  val attachedThreadId: String?,
  val attachedThreadSubject: String?,
  val compactSummary: String?,
  val taskStatus: String = "idle",
  val taskPauseReason: String? = null,
  val folder: String? = null,
  val tagsJson: String = "[]",
  val parentConversationId: String? = null,
  val forkedFromMessageId: String? = null,
)

@Entity(
  tableName = "chat_messages",
  indices = [Index(value = ["conversationId", "createdAtMs"])],
)
data class ChatMessageEntity(
  @PrimaryKey val id: String,
  val conversationId: String,
  val accountId: String,
  val role: String,
  val content: String,
  val createdAtMs: Long,
  val stepsJson: String,
  val citationsJson: String,
  val pendingActionsJson: String,
  val artifactsJson: String,
  val errorTitle: String?,
  val errorMessage: String?,
  val isAuthError: Boolean,
  val isQuotaExhausted: Boolean,
  val providerLabel: String?,
  val modelId: String?,
  val durationMs: Long,
  val waitedMs: Long,
  val isSystemNotice: Boolean,
  val chatHistoryMatchesJson: String = "[]",
  val memoryReceiptsJson: String = "[]",
  val webSourcesJson: String = "[]",
  val isPinned: Boolean = false,
  val feedback: String? = null,
  val promptTokens: Int = 0,
  val completionTokens: Int = 0,
  val cachedInputTokens: Int = 0,
  val cacheWriteTokens: Int = 0,
  val cacheReported: Boolean = false,
  val reasoningContent: String? = null,
  val contextSummary: String? = null,
  val variantsJson: String = "[]",
  val activeVariantIndex: Int = 0,
)

@Entity(
  tableName = "ai_memories",
  indices = [Index(value = ["accountId", "updatedAtMs"])],
)
data class AiMemoryEntity(
  @PrimaryKey val id: String,
  val accountId: String,
  val content: String,
  val category: String,
  val updatedAtMs: Long,
  val accessCount: Int,
  val keywords: String = "",
  val triggerOnly: Boolean = false,
  val folder: String = "general",
  val isPinned: Boolean = false,
  val isEnabled: Boolean = true,
  val lastUsedAtMs: Long = 0L,
)

@Entity(
  tableName = "queued_messages",
  indices = [Index(value = ["conversationId", "createdAtMs"])],
)
data class QueuedMessageEntity(
  @PrimaryKey val id: String,
  val conversationId: String,
  val text: String,
  val steerImmediately: Boolean,
  val createdAtMs: Long,
)

@Entity(
  tableName = "reminders",
  indices = [Index(value = ["accountId", "isCancelled", "triggerAtMs"])],
)
data class ReminderEntity(
  @PrimaryKey val id: String,
  val accountId: String,
  val conversationId: String,
  val text: String,
  val triggerAtMs: Long,
  val repeat: String = "NONE",
  val isCancelled: Boolean = false,
  val createdAtMs: Long,
)

@Entity(
  tableName = "email_templates",
  indices = [Index(value = ["accountId", "updatedAtMs"])],
)
data class EmailTemplateEntity(
  @PrimaryKey val id: String,
  val accountId: String,
  val name: String,
  val body: String,
  val shortcut: String = "",
  val updatedAtMs: Long,
)

@Entity(
  tableName = "local_rules",
  indices = [Index(value = ["accountId", "enabled"])],
)
data class LocalRuleEntity(
  @PrimaryKey val id: String,
  val accountId: String,
  val name: String,
  val fromContains: String = "",
  val subjectContains: String = "",
  val action: String = "MARK_READ",
  val labelId: String? = null,
  val enabled: Boolean = true,
  val createdAtMs: Long,
)

@Entity(
  tableName = "chat_folders",
  indices = [Index(value = ["accountId", "createdAtMs"])],
)
data class ChatFolderEntity(
  @PrimaryKey val id: String,
  val accountId: String,
  val name: String,
  val colorHex: String = "#7B8CFF",
  val iconKey: String = "folder",
  val createdAtMs: Long,
)

@Entity(tableName = "usage_stats")
data class UsageStatEntity(
  @PrimaryKey val statKey: String,
  val count: Int,
  val updatedAtMs: Long,
)

@Entity(
  tableName = "usage_events",
  indices = [
    Index(value = ["conversationId", "createdAtMs"]),
    Index(value = ["createdAtMs"]),
  ],
)
data class UsageEventEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val conversationId: String,
  val turnId: String,
  val providerName: String,
  val model: String,
  val inputTokens: Long,
  val outputTokens: Long,
  val cachedTokens: Long = 0L,
  val cacheWriteTokens: Long = 0L,
  val reasoningTokens: Long? = null,
  val cacheReported: Boolean = false,
  val createdAtMs: Long,
)

@Entity(
  tableName = "thread_ai_cache",
  primaryKeys = ["accountId", "threadId", "kind"],
  indices = [Index(value = ["accountId", "updatedAtMs"])],
)
data class ThreadAiCacheEntity(
  val accountId: String,
  val threadId: String,
  val kind: String, // "phishing" | "smart_card" | "smart_replies" | "translate"
  val lastMessageKey: String,
  val payloadJson: String,
  val updatedAtMs: Long,
)

@Entity(
  tableName = "prompt_templates",
  indices = [Index(value = ["accountId", "updatedAtMs"])],
)
data class PromptTemplateEntity(
  @PrimaryKey val id: String,
  val accountId: String,
  val title: String,
  val content: String,
  val category: String = "general",
  val updatedAtMs: Long,
)

@Entity(
  tableName = "tracked_records",
  indices = [
    Index(value = ["accountId", "type", "status"]),
    Index(value = ["accountId", "threadId"]),
  ],
)
data class TrackedRecordEntity(
  @PrimaryKey val id: String,
  val accountId: String,
  val type: String, // "commitment" | "expense" | "waiting_reply"
  val title: String,
  val counterparty: String = "",
  val amount: String = "",
  val currency: String = "",
  val dueAtMs: Long = 0L,
  val status: String = "open", // "open" | "done" | "dismissed"
  val threadId: String = "",
  val messageId: String = "",
  val notes: String = "",
  val createdAtMs: Long,
  val updatedAtMs: Long,
)

@Entity(
  tableName = "attachment_index",
  indices = [
    Index(value = ["accountId", "indexedAtMs"]),
    Index(value = ["accountId", "threadId"]),
  ],
)
data class IndexedAttachmentEntity(
  @PrimaryKey val id: String,
  val accountId: String,
  val threadId: String,
  val messageId: String,
  val attachmentId: String,
  val fileName: String,
  val senderName: String,
  val subject: String,
  val extractedText: String,
  val indexedAtMs: Long,
)

@Entity(
  tableName = "mail_merge_jobs",
  indices = [
    Index(value = ["accountId", "updatedAtMs"]),
    Index(value = ["conversationId", "updatedAtMs"]),
  ],
)
data class MailMergeJobEntity(
  @PrimaryKey val id: String,
  val accountId: String,
  val conversationId: String,
  val subjectTemplate: String,
  val bodyTemplate: String,
  val sourceFilesJson: String,
  val status: String, // "preview" | "running" | "paused" | "completed" | "cancelled" | "failed"
  val totalCount: Int,
  val sentCount: Int,
  val failedCount: Int,
  val lastError: String? = null,
  val createdAtMs: Long,
  val updatedAtMs: Long,
)

@Entity(
  tableName = "mail_merge_rows",
  indices = [
    Index(value = ["jobId", "status", "rowIndex"]),
  ],
)
data class MailMergeRowEntity(
  @PrimaryKey val id: String,
  val jobId: String,
  val rowIndex: Int,
  val recipientEmail: String,
  val rowDataJson: String,
  val status: String, // "pending" | "sending" | "sent" | "failed" | "skipped" | "cancelled"
  val error: String? = null,
  val sentAtMs: Long = 0L,
)

@Entity(
  tableName = "user_skills",
  primaryKeys = ["accountId", "name"],
  indices = [Index(value = ["accountId", "updatedAtMs"])],
)
data class UserSkillEntity(
  val accountId: String,
  val name: String,
  val summary: String,
  val instructions: String,
  val updatedAtMs: Long,
)

@Entity(
  tableName = "contact_profiles",
  primaryKeys = ["accountId", "email"],
  indices = [Index(value = ["accountId", "updatedAtMs"])],
)
data class ContactProfileEntity(
  val accountId: String,
  val email: String,
  val displayName: String = "",
  val role: String = "",
  val salutation: String = "",
  val language: String = "vi",
  val tone: String = "",
  val notes: String = "",
  val updatedAtMs: Long,
)

@Entity(
  tableName = "draft_edit_patterns",
  primaryKeys = ["accountId", "patternKey"],
)
data class DraftEditPatternEntity(
  val accountId: String,
  val patternKey: String,
  val labelVi: String,
  val count: Int = 0,
  val status: String = "tracking", // "tracking" | "suggested" | "accepted" | "dismissed"
  val updatedAtMs: Long,
)

@Entity(
  tableName = "recurring_tasks",
  indices = [Index(value = ["accountId", "enabled", "nextRunAtMs"])],
)
data class RecurringTaskEntity(
  @PrimaryKey val id: String,
  val accountId: String,
  val title: String,
  val prompt: String,
  val intervalDays: Int = 7,
  val hourOfDay: Int = 9,
  val enabled: Boolean = true,
  val lastRunAtMs: Long = 0L,
  val nextRunAtMs: Long = 0L,
  val createdAtMs: Long,
)

@Entity(
  tableName = "attachment_save_rules",
  indices = [Index(value = ["accountId", "enabled"])],
)
data class AttachmentSaveRuleEntity(
  @PrimaryKey val id: String,
  val accountId: String,
  val name: String,
  val senderContains: String,
  val folderName: String,
  val fileExtFilter: String = "",
  val enabled: Boolean = true,
  val savedKeysJson: String = "[]",
  val createdAtMs: Long,
)

@Entity(
  tableName = "mcp_servers",
  indices = [Index(value = ["accountId", "enabled"])],
)
data class McpServerEntity(
  @PrimaryKey val id: String,
  val accountId: String,
  val name: String,
  val endpointUrl: String,
  val enabled: Boolean = true,
  val createdAtMs: Long,
)

@Entity(
  tableName = "email_embeddings",
  primaryKeys = ["accountId", "threadId"],
  indices = [Index(value = ["accountId", "updatedAtMs"])],
)
data class EmailEmbeddingEntity(
  val accountId: String,
  val threadId: String,
  val subject: String,
  val senderName: String,
  val snippet: String,
  val vectorJson: String,
  val updatedAtMs: Long,
)
