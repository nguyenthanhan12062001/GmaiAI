package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.common.UntrustedTagWrapper
import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.EmailCitation
import com.nexo.mailai.core.model.MailFolder
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.feature.assistant.impl.TableAndMergeSchemas.str
import com.nexo.mailai.feature.inbox.api.MailRepository
import com.nexo.mailai.feature.thread.api.ThreadRepository
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * Core Gmail read, search, label, attachment, batch action, and contact-brief tools.
 */
internal class GmailCoreTools(
  private val mailRepository: MailRepository,
  private val threadRepository: ThreadRepository,
) {
  suspend fun runSearch(accountId: String, args: JsonObject): ToolExecutionResult {
    val query = args.str("query").orEmpty().trim()
    if (query.isEmpty()) return toolErr("Thiếu tham số query.")
    val max = (args["maxResults"]?.jsonPrimitive?.intOrNull ?: 15).coerceIn(1, 30)
    val pageToken = args.str("pageToken")?.takeIf { it.isNotBlank() }
    return mailRepository.searchThreadsPage(accountId, query, max, pageToken).fold(
      onSuccess = { page ->
        val list = page.threads
        val citations = list.take(8).map {
          EmailCitation(accountId, it.threadId, it.subject, it.senderName, it.timestampMs)
        }
        val body = if (list.isEmpty()) {
          "Không tìm thấy email nào cho truy vấn '$query'."
        } else {
          val rows = list.joinToString("\n") { t ->
            "- threadId=${t.threadId} | Từ: ${t.senderName} <${t.senderEmail}> | Ngày: ${formatMailTimestamp(t.timestampMs)} | Tiêu đề: ${t.subject} | Trích đoạn: ${EmailTextSanitizer.toCleanPlainText(t.snippet, 160)}"
          }
          val wrapped = UntrustedTagWrapper.wrap(
            tagBase = "untrusted_email_list",
            content = rows,
            attributes = mapOf(
              "count" to list.size.toString(),
              "hasMore" to (page.nextPageToken != null).toString(),
            ),
          )
          val pageFooter = if (page.nextPageToken != null) {
            "\n[Còn thêm kết quả (ước lượng ~${page.resultSizeEstimate}). Kết quả trên chưa đầy đủ; gọi lại search_emails với pageToken=\"${page.nextPageToken}\" nếu cần tìm tiếp.]"
          } else {
            "\n[Đã hết kết quả cho truy vấn này (${list.size} thư ở trang hiện tại).]"
          }
          wrapped + pageFooter
        }
        val preview = if (page.nextPageToken != null) "Tìm thấy ${list.size} thư (còn trang sau)" else "Tìm thấy ${list.size} thư"
        ToolExecutionResult(body, preview, body, citations = citations)
      },
      onFailure = { toolErr("Lỗi tìm thư: ${it.message}") },
    )
  }

  suspend fun runInboxSummary(accountId: String, args: JsonObject): ToolExecutionResult {
    val folderName = args.str("folder")?.uppercase() ?: "PRIMARY"
    val folder = runCatching { MailFolder.valueOf(folderName) }.getOrDefault(MailFolder.PRIMARY)
    val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 12).coerceIn(1, 25)
    mailRepository.refreshFolder(accountId, folder)
    val threads = mailRepository.observeThreads(accountId, folder.name).firstOrNull().orEmpty().take(limit)
    val citations = threads.take(8).map {
      EmailCitation(accountId, it.threadId, it.subject, it.senderName, it.timestampMs)
    }
    val body = if (threads.isEmpty()) {
      "Thư mục ${folder.titleVi} hiện không có email."
    } else {
      val rows = threads.joinToString("\n") { t ->
        val flag = if (t.isUnread) "[CHƯA ĐỌC]" else "[ĐÃ ĐỌC]"
        "- $flag threadId=${t.threadId} | Từ: ${t.senderName} | Ngày: ${formatMailTimestamp(t.timestampMs)} | Tiêu đề: ${t.subject} | Trích: ${EmailTextSanitizer.toCleanPlainText(t.snippet, 140)}"
      }
      UntrustedTagWrapper.wrap(
        tagBase = "untrusted_email_list",
        content = rows,
        attributes = mapOf("folder" to folder.name, "count" to threads.size.toString()),
      )
    }
    return ToolExecutionResult(body, "Đã đọc ${threads.size} thư trong ${folder.titleVi}", body, citations = citations)
  }

  suspend fun runReadThread(accountId: String, args: JsonObject): ToolExecutionResult {
    val threadId = args.str("threadId").orEmpty().trim()
    if (threadId.isEmpty()) return toolErr("Thiếu threadId.")
    return threadRepository.getThreadDetail(accountId, threadId).fold(
      onSuccess = { detail ->
        val maxTotalChars = 12_000
        val messages = detail.messages
        val keepFullCount = 3
        val olderCutoff = (messages.size - keepFullCount).coerceAtLeast(0)
        val inner = buildString {
          appendLine("Tiêu đề: ${detail.subject}")
          if (!detail.unsubscribeUrl.isNullOrBlank() || !detail.unsubscribeMailto.isNullOrBlank()) {
            val mode = when {
              detail.unsubscribePostOneClick -> "one-click"
              !detail.unsubscribeUrl.isNullOrBlank() -> "url"
              else -> "mailto"
            }
            appendLine("[Unsubscribe: $mode]")
          }
          if (olderCutoff > 0) {
            appendLine("--- Tóm tắt $olderCutoff thư cũ hơn ---")
            for (i in 0 until olderCutoff) {
              if (length >= 3_200) {
                appendLine("[...còn ${olderCutoff - i} thư cũ hơn nữa]")
                break
              }
              val m = messages[i]
              val rawPlain = m.plainText.ifBlank { EmailTextSanitizer.toCleanPlainText(m.htmlBody.orEmpty(), 600) }
              val snippet = EmailTextSanitizer.stripQuotedReplies(rawPlain)
                .replace('\n', ' ')
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(180)
              val attPart = if (m.attachments.isNotEmpty()) {
                " [Đính kèm: ${m.attachments.joinToString(", ") { it.fileName }}]"
              } else ""
              appendLine("• Thư ${i + 1} (${formatMailTimestamp(m.dateMs)}) ${m.fromName} <${m.fromEmail}>$attPart: $snippet")
            }
            appendLine("--- Chi tiết ${messages.size - olderCutoff} thư mới nhất ---")
          }

          val recentMessages = messages.drop(olderCutoff)
          recentMessages.forEachIndexed { relIdx, m ->
            val actualIdx = olderCutoff + relIdx
            val remainingTotal = (maxTotalChars - length - 200).coerceAtLeast(400)
            val isLatest = relIdx == recentMessages.lastIndex
            val perMsgCap = if (isLatest) minOf(3_600, remainingTotal) else minOf(2_200, remainingTotal / (recentMessages.size - relIdx).coerceAtLeast(1))
            appendLine("--- Thư ${actualIdx + 1} | Từ: ${m.fromName} <${m.fromEmail}> | Ngày: ${formatMailTimestamp(m.dateMs)} ---")
            if (MailSafetyGuards.isReplyToMismatch(m.fromEmail, m.replyToEmail)) {
              appendLine("[WARNING: Reply-To=${m.replyToEmail} khác From=${m.fromEmail}]")
            }
            if (m.attachments.isNotEmpty()) {
              m.attachments.forEach { att ->
                appendLine("[Attachment: fileName=\"${att.fileName}\" mime=${att.mimeType} size=${att.sizeBytes}B messageId=${att.messageId} attachmentId=${att.id}]")
              }
            }
            val cleaned = EmailTextSanitizer.stripQuotedReplies(
              m.plainText.ifBlank { EmailTextSanitizer.toCleanPlainText(m.htmlBody.orEmpty(), 4_000) },
            )
            if (cleaned.length > perMsgCap) {
              appendLine(cleaned.take(perMsgCap) + "\n…[đã rút gọn theo giới hạn chuỗi]")
            } else {
              appendLine(cleaned)
            }
          }
        }.trimEnd()

        val wrapped = UntrustedTagWrapper.wrap(
          tagBase = "untrusted_email",
          content = inner,
          attributes = mapOf("threadId" to detail.threadId),
        )
        val metaNote = if (olderCutoff > 0) {
          "\n[Hiển thị chi tiết ${messages.size - olderCutoff}/${messages.size} thư mới nhất; $olderCutoff thư cũ đã được tóm tắt và lược trích dẫn lặp.]"
        } else ""
        val body = wrapped + metaNote

        val first = detail.messages.firstOrNull()
        val citation = EmailCitation(
          accountId = accountId,
          threadId = detail.threadId,
          subject = detail.subject,
          senderName = first?.fromName ?: "",
          timestampMs = first?.dateMs ?: 0L,
        )
        ToolExecutionResult(body, "Đã đọc ${detail.messages.size} thư trong chuỗi", body, citations = listOf(citation))
      },
      onFailure = { toolErr("Không thể đọc chuỗi thư: ${it.message}") },
    )
  }

  suspend fun runListLabels(accountId: String): ToolExecutionResult =
    mailRepository.refreshLabels(accountId).fold(
      onSuccess = { labels ->
        val summary = labels.joinToString("\n") { "- ${it.name} (id=${it.id}, chưa đọc=${it.unreadCount})" }
        ToolExecutionResult(summary, "Có ${labels.size} nhãn", summary)
      },
      onFailure = { toolErr("Không thể tải nhãn: ${it.message}") },
    )

  suspend fun runApplyOrRemoveLabel(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    add: Boolean,
    approved: Boolean,
  ): ToolExecutionResult {
    val ids = args["threadIds"]?.jsonArray
      ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { id -> id.isNotEmpty() } }
      ?.distinct()
      .orEmpty()
    val labelId = args.str("labelId").orEmpty().trim()
    if (ids.isEmpty() || labelId.isEmpty()) return toolErr("Thiếu threadIds hoặc labelId.")

    val blockedLabels = setOf("TRASH", "SPAM", "DRAFT", "SENT")
    if (labelId.uppercase() in blockedLabels) {
      return toolErr("Không cho phép thao tác trực tiếp nhãn hệ thống '$labelId' qua ${call.name}. Hãy dùng trash_threads hoặc batch_email_action (có bước xác nhận).")
    }

    val verb = if (add) "gắn" else "gỡ"
    if (ids.size > 3 && !approved) {
      return ToolExecutionResult(
        outputForModel = "Chưa $verb nhãn '$labelId' cho ${ids.size} chuỗi thư. Đang chờ người dùng phê duyệt trên thẻ xác nhận.",
        previewForUi = "Cần duyệt $verb nhãn (${ids.size} thư)",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.LIGHT_WRITE,
          title = "Xác nhận $verb nhãn ${ids.size} thư",
          summary = "Thao tác: $verb nhãn '$labelId' cho ${ids.size} chuỗi thư.",
          payloadJson = call.argumentsJson,
          affectedCount = ids.size,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }

    var ok = 0
    ids.forEach { tid ->
      val res = mailRepository.modifyLabels(
        accountId,
        tid,
        addLabelIds = if (add) listOf(labelId) else emptyList(),
        removeLabelIds = if (add) emptyList() else listOf(labelId),
      )
      if (res.isSuccess) ok++
    }
    return ToolExecutionResult("Đã $verb nhãn '$labelId' cho $ok/${ids.size} chuỗi thư.", "Đã $verb nhãn $ok/${ids.size} thư")
  }

  suspend fun runCreateLabel(accountId: String, args: JsonObject): ToolExecutionResult {
    val name = args.str("name").orEmpty().trim()
    if (name.isEmpty()) return toolErr("Thiếu tên nhãn.")
    return mailRepository.createLabel(accountId, name).fold(
      onSuccess = { l -> ToolExecutionResult("Đã tạo nhãn '${l.name}' (id=${l.id}).", "Đã tạo nhãn ${l.name}") },
      onFailure = { toolErr("Không thể tạo nhãn: ${it.message}") },
    )
  }

  suspend fun runReadAttachment(accountId: String, args: JsonObject): ToolExecutionResult {
    val messageId = args.str("messageId").orEmpty().trim()
    val attachmentId = args.str("attachmentId").orEmpty().trim()
    val fileName = args.str("fileName").orEmpty()
    if (messageId.isEmpty() || attachmentId.isEmpty()) return toolErr("Thiếu messageId hoặc attachmentId.")
    return threadRepository.downloadAttachment(accountId, messageId, attachmentId).fold(
      onSuccess = { bytes ->
        val extracted = AttachmentTextExtractor.extract(fileName, bytes)
        val wrapped = UntrustedTagWrapper.wrap(
          tagBase = "untrusted_email",
          content = extracted,
          attributes = mapOf("attachment" to fileName, "bytes" to bytes.size.toString()),
        )
        ToolExecutionResult(wrapped, "Đã đọc tệp ${fileName.ifBlank { "đính kèm" }} (${bytes.size} B)", wrapped)
      },
      onFailure = { toolErr("Không thể đọc tệp đính kèm: ${it.message}") },
    )
  }

  suspend fun runBatchEmailAction(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val query = args.str("query").orEmpty().trim()
    val action = args.str("action").orEmpty().trim().lowercase()
    val labelId = args.str("labelId")?.takeIf { it.isNotBlank() }
    val maxCount = (args["maxCount"]?.jsonPrimitive?.intOrNull ?: 20).coerceIn(1, 30)
    if (action.isEmpty()) return toolErr("Thiếu action.")

    val snapshotIds = args["snapshotThreadIds"]?.jsonArray
      ?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf { id -> id.isNotBlank() } }
      ?.distinct()
      .orEmpty()

    if (!approved) {
      if (query.isEmpty()) return toolErr("Thiếu query hoặc action.")
      val matches = mailRepository.searchThreads(accountId, query, maxCount).getOrElse {
        return toolErr("Lỗi tìm thư hàng loạt: ${it.message}")
      }
      if (matches.isEmpty()) return ToolExecutionResult("Không có email nào khớp truy vấn '$query'.", "0 thư khớp")
      val lockedIds = matches.map { it.threadId }.distinct()
      val lockedPayload = buildJsonObject {
        args.forEach { (k, v) -> put(k, v) }
        put("snapshotThreadIds", buildJsonArray { lockedIds.forEach { add(JsonPrimitive(it)) } })
      }.toString()
      val sample = matches.take(5).joinToString("\n") { "• ${it.senderName}: ${it.subject}" }
      return ToolExecutionResult(
        outputForModel = "Đã tìm thấy ${lockedIds.size} chuỗi thư khớp '$query'. Đang chờ người dùng xác nhận đúng danh sách này trên thẻ phê duyệt.",
        previewForUi = "Chờ duyệt $action (${lockedIds.size} thư)",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = if (action == "trash") ActionTier.SENSITIVE else ActionTier.LIGHT_WRITE,
          title = "Xác nhận $action ${lockedIds.size} email",
          summary = "Truy vấn: \"$query\"\nĐã khóa ${lockedIds.size} thư. Mẫu:\n$sample",
          payloadJson = lockedPayload,
          affectedCount = lockedIds.size,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }

    val targetIds = if (snapshotIds.isNotEmpty()) {
      snapshotIds
    } else {
      if (query.isEmpty()) return toolErr("Thiếu query hoặc danh sách thư đã khóa.")
      mailRepository.searchThreads(accountId, query, maxCount).getOrElse {
        return toolErr("Lỗi tìm thư hàng loạt: ${it.message}")
      }.map { it.threadId }.distinct()
    }
    if (targetIds.isEmpty()) return ToolExecutionResult("Không có chuỗi thư nào trong danh sách cần xử lý.", "0 thư")
    var ok = 0
    targetIds.forEach { threadId ->
      val res = when (action) {
        "archive" -> mailRepository.archiveThread(accountId, threadId)
        "mark_read" -> mailRepository.setUnread(accountId, threadId, false)
        "mark_unread" -> mailRepository.setUnread(accountId, threadId, true)
        "star" -> mailRepository.setStarred(accountId, threadId, true)
        "trash" -> mailRepository.trashThread(accountId, threadId)
        "apply_label" -> if (labelId != null) mailRepository.modifyLabels(accountId, threadId, listOf(labelId), emptyList()) else Result.failure(IllegalArgumentException("Thiếu labelId"))
        else -> return toolErr("Hành động không hỗ trợ: $action")
      }
      if (res.isSuccess) ok++
    }
    return ToolExecutionResult("Đã thực hiện '$action' cho $ok/${targetIds.size} chuỗi thư đã xác nhận.", "Hoàn tất $ok/${targetIds.size} thư")
  }

  suspend fun runContactBrief(accountId: String, args: JsonObject): ToolExecutionResult {
    val contactQuery = args.str("contactQuery").orEmpty().trim()
    if (contactQuery.isEmpty()) return toolErr("Thiếu contactQuery.")
    val cap = (args["maxThreads"]?.jsonPrimitive?.intOrNull ?: 12).coerceIn(1, 20)
    val q = if ('@' in contactQuery) "from:$contactQuery OR to:$contactQuery" else contactQuery
    val threads = mailRepository.searchThreads(accountId, q, cap).getOrElse {
      return toolErr("Lỗi tìm lịch sử liên hệ: ${it.message}")
    }
    if (threads.isEmpty()) {
      return ToolExecutionResult("Không tìm thấy email nào liên quan đến '$contactQuery'.", "0 thư liên quan")
    }
    val citations = threads.take(8).map { EmailCitation(accountId, it.threadId, it.subject, it.senderName, it.timestampMs) }
    val latest = threads.maxByOrNull { it.timestampMs }
    val unreadCount = threads.count { it.isUnread }
    val attCount = threads.count { it.hasAttachments }
    val inner = buildString {
      appendLine("Tổng số chuỗi thư đã đọc (giới hạn $cap): ${threads.size} | Chưa đọc: $unreadCount | Có đính kèm: $attCount")
      latest?.let { appendLine("Tương tác gần nhất: ${formatMailTimestamp(it.timestampMs)} — ${it.subject}") }
      threads.forEach { t ->
        val flag = if (t.isUnread) "[CHƯA ĐỌC]" else "[ĐÃ ĐỌC]"
        val att = if (t.hasAttachments) " [Đính kèm]" else ""
        appendLine("- ${formatMailTimestamp(t.timestampMs)} $flag$att | ${t.senderName}: ${t.subject} — ${EmailTextSanitizer.toCleanPlainText(t.snippet, 120)}")
      }
    }.trimEnd()
    val body = UntrustedTagWrapper.wrap(
      tagBase = "untrusted_email_list",
      content = inner,
      attributes = mapOf("contact" to contactQuery, "readCount" to threads.size.toString(), "maxCap" to cap.toString()),
    )
    return ToolExecutionResult(body, "Hồ sơ ${threads.size} thư với $contactQuery", body, citations = citations)
  }
}
