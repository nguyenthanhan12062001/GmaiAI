package com.nexo.mailai.core.model

import kotlinx.serialization.Serializable

@Serializable
data class MailAccount(
  val accountId: String,
  val email: String,
  val displayName: String,
  val avatarUrl: String? = null,
  val isActive: Boolean = false,
  val addedAt: Long = 0L,
) {
  override fun toString(): String = "MailAccount(id=$accountId, active=$isActive)"
}

/** Standard inbox buckets & system folders aligned with Gmail Drawer (excluding Snooze & Scheduled). */
@Serializable
enum class MailFolder(val gmailQuery: String, val labelId: String?, val titleVi: String) {
  ALL_INBOXES("in:inbox", "INBOX", "Tất cả hộp thư đến"),
  PRIMARY("in:inbox category:primary", "INBOX", "Chính"),
  PROMOTIONS("in:inbox category:promotions", "CATEGORY_PROMOTIONS", "Quảng cáo"),
  SOCIAL("in:inbox category:social", "CATEGORY_SOCIAL", "Mạng xã hội"),
  STARRED("is:starred", "STARRED", "Có gắn dấu sao"),
  IMPORTANT("is:important", "IMPORTANT", "Quan trọng"),
  SENT("in:sent", "SENT", "Đã gửi"),
  OUTBOX("", null, "Hộp thư đi"),
  DRAFTS("in:drafts", "DRAFT", "Thư nháp"),
  ALL_MAIL("-in:spam -in:trash", null, "Tất cả thư"),
  SPAM("in:spam", "SPAM", "Thư rác"),
  TRASH("in:trash", "TRASH", "Thùng rác"),
  CUSTOM("", null, "Nhãn tùy chỉnh"),
}

@Serializable
data class MailLabel(
  val accountId: String,
  val id: String,
  val name: String,
  val type: String, // "system" | "user"
  val unreadCount: Int = 0,
  val totalCount: Int = 0,
)

@Serializable
data class MailThreadSummary(
  val accountId: String,
  val threadId: String,
  val senderName: String,
  val senderEmail: String,
  val subject: String,
  val snippet: String,
  val timestampMs: Long,
  val isUnread: Boolean,
  val isStarred: Boolean,
  val isImportant: Boolean,
  val hasAttachments: Boolean,
  val labelIds: List<String> = emptyList(),
  val messageCount: Int = 1,
  val avatarColorIndex: Int = 0,
)

@Serializable
data class MailSearchPage(
  val threads: List<MailThreadSummary>,
  val nextPageToken: String? = null,
  val resultSizeEstimate: Int = 0,
)

@Serializable
data class MailAttachment(
  val id: String,
  val messageId: String,
  val fileName: String,
  val mimeType: String,
  val sizeBytes: Long,
  val localUri: String? = null,
)

@Serializable
data class MailMessage(
  val accountId: String,
  val messageId: String,
  val threadId: String,
  val fromName: String,
  val fromEmail: String,
  val toList: List<String>,
  val ccList: List<String> = emptyList(),
  val subject: String,
  val dateMs: Long,
  val plainText: String,
  val htmlBody: String? = null,
  val rfcMessageId: String? = null,
  val attachments: List<MailAttachment> = emptyList(),
  val isUnread: Boolean = false,
  val isStarred: Boolean = false,
  val unsubscribeUrl: String? = null,
  val unsubscribeMailto: String? = null,
  val unsubscribePostOneClick: Boolean = false,
  val replyToEmail: String? = null,
)

@Serializable
data class ThreadDetail(
  val accountId: String,
  val threadId: String,
  val subject: String,
  val messages: List<MailMessage>,
  val labelIds: List<String> = emptyList(),
  val isStarred: Boolean = false,
  val isImportant: Boolean = false,
  val cachedAiSummary: String? = null,
  val cachedAiSummaryAtMs: Long = 0L,
  val unsubscribeUrl: String? = null,
  val unsubscribeMailto: String? = null,
  val unsubscribePostOneClick: Boolean = false,
)

@Serializable
enum class OutboxStatus { PENDING, SENDING, FAILED, SENT }

@Serializable
data class OutboxItem(
  val id: String,
  val accountId: String,
  val to: List<String>,
  val cc: List<String> = emptyList(),
  val bcc: List<String> = emptyList(),
  val subject: String,
  val body: String,
  val replyToThreadId: String? = null,
  val inReplyToHeader: String? = null,
  val attachmentUris: List<String> = emptyList(),
  val status: OutboxStatus = OutboxStatus.PENDING,
  val lastError: String? = null,
  val createdAtMs: Long = 0L,
  val retryCount: Int = 0,
  val htmlBody: String? = null,
  val scheduledAtMs: Long = 0L,
)

@Serializable
data class ComposeDraft(
  val draftId: String? = null,
  val accountId: String,
  val to: String = "",
  val cc: String = "",
  val bcc: String = "",
  val subject: String = "",
  val body: String = "",
  val htmlBody: String? = null,
  val replyToThreadId: String? = null,
  val inReplyToHeader: String? = null,
  val attachmentUris: List<String> = emptyList(),
)

@Serializable
data class DraftPreview(
  val draftId: String,
  val to: String = "",
  val cc: String = "",
  val subject: String = "",
  val bodyPreview: String = "",
)

@Serializable
data class EmailTemplate(
  val id: String,
  val accountId: String,
  val name: String,
  val body: String,
  val shortcut: String = "",
  val updatedAtMs: Long = 0L,
)

@Serializable
enum class LocalRuleAction(val labelVi: String) {
  MARK_READ("Đánh dấu đã đọc"),
  STAR("Gắn dấu sao"),
  ARCHIVE("Lưu trữ"),
  APPLY_LABEL("Gắn nhãn"),
  MARK_IMPORTANT("Đánh dấu quan trọng"),
  TRASH("Chuyển thùng rác"),
}

@Serializable
data class LocalRule(
  val id: String,
  val accountId: String,
  val name: String,
  val fromContains: String = "",
  val subjectContains: String = "",
  val action: LocalRuleAction = LocalRuleAction.MARK_READ,
  val labelId: String? = null,
  val enabled: Boolean = true,
  val createdAtMs: Long = 0L,
)

@Serializable
enum class SwipeAction(val labelVi: String) {
  ARCHIVE("Lưu trữ"),
  TOGGLE_READ("Đánh dấu đọc/chưa đọc"),
  STAR("Gắn/bỏ dấu sao"),
  TRASH("Chuyển vào thùng rác"),
  NONE("Không làm gì"),
}
