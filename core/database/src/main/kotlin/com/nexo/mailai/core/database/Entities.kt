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
