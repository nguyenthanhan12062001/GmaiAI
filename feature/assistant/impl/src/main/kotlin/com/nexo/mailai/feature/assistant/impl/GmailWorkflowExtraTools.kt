package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.common.UntrustedTagWrapper
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.IndexedAttachmentEntity
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.EmailCitation
import com.nexo.mailai.core.model.MailFolder
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.PendingAction
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal suspend fun GmailWorkflowTools.runSenderCleanupReport(
  accountId: String,
  args: JsonObject,
): ToolExecutionResult {
  val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 10).coerceIn(1, 20)
  mailRepository.refreshFolder(accountId, MailFolder.PROMOTIONS)
  val cached = mailDao.getRecentCachedThreads(accountId, 160).map { e ->
    MailThreadSummary(
      accountId = e.accountId,
      threadId = e.threadId,
      senderName = e.senderName,
      senderEmail = e.senderEmail,
      subject = e.subject,
      snippet = e.snippet,
      timestampMs = e.timestampMs,
      isUnread = e.isUnread,
      isStarred = e.isStarred,
      isImportant = e.isImportant,
      hasAttachments = e.hasAttachments,
      labelIds = emptyList(),
      messageCount = e.messageCount,
      avatarColorIndex = e.avatarColorIndex,
    )
  }
  val ranked = GmailWorkflowParsers.rankCleanupSenders(cached, limit)
  if (ranked.isEmpty()) {
    return ToolExecutionResult("Chưa có đủ dữ liệu thư đã đồng bộ để thống kê người gửi.", "0 thống kê")
  }
  val inner = buildString {
    appendLine("Top ${ranked.size} người gửi chiếm nhiều thư nhất (từ ${cached.size} thư đã đồng bộ):")
    ranked.forEachIndexed { idx, s ->
      appendLine("${idx + 1}. **${s.senderName}** <${s.senderEmail}> — Tổng: ${s.totalThreads}, Chưa đọc: ${s.unreadThreads} | Mẫu: ${s.sampleSubject}")
    }
    appendLine("\nGợi ý: Bạn có thể dùng `unsubscribe_candidates` để lấy link hủy đăng ký, `batch_email_action` để lưu trữ hàng loạt, hoặc `rule_suggest` để tự động lọc.")
  }.trimEnd()
  val wrapped = UntrustedTagWrapper.wrap("untrusted_email_list", inner)
  return ToolExecutionResult(wrapped, "Thống kê ${ranked.size} người gửi", wrapped)
}

internal suspend fun GmailWorkflowTools.runAnalyzeWritingStyle(
  accountId: String,
  conversationId: String,
  call: LlmToolCall,
  args: JsonObject,
  approved: Boolean,
): ToolExecutionResult {
  val saveToMemory = args["saveToMemory"]?.jsonPrimitive?.booleanOrNull ?: false
  val customSummary = args.str("customStyleSummary")?.trim().orEmpty()

  if (approved && customSummary.isNotEmpty()) {
    assistantRepository.remember(accountId, "Phong cách viết email cá nhân: $customSummary", "style")
    return ToolExecutionResult("Đã lưu phong cách viết vào Memory để dùng khi soạn nháp.", "Đã lưu văn phong vào Memory")
  }

  val sentThreads = mailRepository.searchThreads(accountId, "in:sent", 10).getOrDefault(emptyList())
  val myEmail = accountDao.getAccounts().firstOrNull { it.accountId == accountId }?.email.orEmpty()
  val sentBodies = mutableListOf<String>()
  for (t in sentThreads.take(8)) {
    val detail = threadRepository.getThreadDetail(accountId, t.threadId).getOrNull() ?: continue
    detail.messages
      .filter { myEmail.isBlank() || it.fromEmail.equals(myEmail, ignoreCase = true) }
      .forEach { m ->
        val txt = m.plainText.ifBlank { EmailTextSanitizer.toCleanPlainText(m.htmlBody.orEmpty(), 1200) }
        if (txt.isNotBlank()) sentBodies += txt
      }
  }

  val profile = GmailWorkflowParsers.analyzeWritingStyleFromSentBodies(sentBodies)
  val finalText = customSummary.ifBlank { profile.summaryLine }

  if (saveToMemory && !approved && profile.sampleCount > 0) {
    val payload = buildJsonObject {
      put("saveToMemory", true)
      put("customStyleSummary", finalText)
    }.toString()
    return ToolExecutionResult(
      outputForModel = "Đã phân tích ${profile.sampleCount} thư đã gửi. Đang chờ người dùng xem trước và xác nhận lưu vào Memory.",
      previewForUi = "Chờ duyệt lưu phong cách viết",
      pendingAction = PendingAction(
        id = safeId("pa_${call.id}"),
        conversationId = conversationId,
        toolCallId = call.id,
        toolName = call.name,
        tier = ActionTier.LIGHT_WRITE,
        title = "Lưu phong cách viết của bạn vào Memory",
        summary = finalText,
        payloadJson = payload,
        createdAtMs = System.currentTimeMillis(),
      ),
    )
  }

  return ToolExecutionResult(
    "Phân tích ${profile.sampleCount} thư đã gửi:\n$finalText\n(Gọi lại với `saveToMemory=true` nếu bạn muốn lưu vào Memory.)",
    "Phân tích ${profile.sampleCount} thư đã gửi",
  )
}

internal suspend fun GmailWorkflowTools.runIndexAttachments(
  accountId: String,
  args: JsonObject,
): ToolExecutionResult {
  val query = args.str("query")?.takeIf { it.isNotBlank() } ?: "has:attachment"
  val maxThreads = (args["maxThreads"]?.jsonPrimitive?.intOrNull ?: 8).coerceIn(1, 15)
  val threads = mailRepository.searchThreads(accountId, query, maxThreads).getOrElse {
    return err("Lỗi tìm email có đính kèm: ${it.message}")
  }
  var indexedCount = 0
  val toInsert = mutableListOf<IndexedAttachmentEntity>()
  val now = System.currentTimeMillis()

  for (t in threads) {
    val detail = threadRepository.getThreadDetail(accountId, t.threadId).getOrNull() ?: continue
    for (m in detail.messages) {
      for (att in m.attachments) {
        if (att.sizeBytes > 8 * 1024 * 1024L) continue
        val bytes = threadRepository.downloadAttachment(accountId, m.messageId, att.id).getOrNull() ?: continue
        val text = AttachmentTextExtractor.extract(att.fileName, bytes)
        if (text.isBlank()) continue
        toInsert += IndexedAttachmentEntity(
          id = "${accountId}_${m.messageId}_${att.id}",
          accountId = accountId,
          threadId = detail.threadId,
          messageId = m.messageId,
          attachmentId = att.id,
          fileName = att.fileName,
          senderName = m.fromName.ifBlank { m.fromEmail },
          subject = detail.subject,
          extractedText = text.take(24_000),
          indexedAtMs = now,
        )
        indexedCount++
        if (indexedCount >= 20) break
      }
      if (indexedCount >= 20) break
    }
    if (indexedCount >= 20) break
  }

  if (toInsert.isNotEmpty()) indexedAttachmentDao.upsertAll(toInsert)
  return ToolExecutionResult(
    "Đã trích & lập chỉ mục $indexedCount tệp đính kèm từ ${threads.size} chuỗi thư vào CSDL cục bộ.",
    "Đã lập chỉ mục $indexedCount tệp đính kèm",
  )
}

internal suspend fun GmailWorkflowTools.runSearchAttachments(
  accountId: String,
  args: JsonObject,
): ToolExecutionResult {
  val query = args.str("query").orEmpty().trim()
  if (query.isEmpty()) return err("Thiếu từ khóa tìm kiếm trong tệp đính kèm.")
  val autoIndex = args["autoIndexIfEmpty"]?.jsonPrimitive?.booleanOrNull ?: true
  if (autoIndex && indexedAttachmentDao.countForAccount(accountId) == 0) {
    runIndexAttachments(accountId, buildJsonObject { put("maxThreads", 6) })
  }
  val escaped = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
  val hits = indexedAttachmentDao.search(accountId, escaped, 10)
  if (hits.isEmpty()) {
    val total = indexedAttachmentDao.countForAccount(accountId)
    return ToolExecutionResult(
      "Không tìm thấy đoạn văn khớp \"$query\" trong $total tệp đính kèm đã lập chỉ mục. Bạn có thể gọi `index_attachments` với truy vấn hẹp hơn.",
      "0 tệp khớp",
    )
  }
  val citations = hits.take(6).map { EmailCitation(accountId, it.threadId, "${it.subject} (${it.fileName})", it.senderName, it.indexedAtMs) }.distinctBy { it.threadId }
  val inner = hits.joinToString("\n") { h ->
    val snippet = GmailWorkflowParsers.extractMatchingSnippet(h.extractedText, query)
    "- [${h.fileName}] Thư: \"${h.subject}\" (${h.senderName}) | threadId=${h.threadId} | messageId=${h.messageId} attachmentId=${h.attachmentId}\n  Trích đoạn: $snippet"
  }
  val wrapped = UntrustedTagWrapper.wrap("untrusted_email_list", inner)
  return ToolExecutionResult(wrapped, "Tìm thấy ${hits.size} tệp đính kèm khớp", wrapped, citations = citations)
}
