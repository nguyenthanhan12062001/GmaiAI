package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.DraftEditPatternDao
import com.nexo.mailai.core.database.DraftEditPatternEntity
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.ComposeDraft
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.feature.assistant.impl.TableAndMergeSchemas.str
import com.nexo.mailai.feature.compose.api.ComposeRepository
import com.nexo.mailai.feature.inbox.api.MailRepository
import com.nexo.mailai.feature.thread.api.ThreadRepository
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap

/**
 * Draft creation, email sending, thread flag updates, trash, and draft-edit pattern learning (§9.8).
 */
internal class DraftAndSendTools(
  private val mailRepository: MailRepository,
  private val threadRepository: ThreadRepository,
  private val composeRepository: ComposeRepository,
  private val draftEditPatternDao: DraftEditPatternDao,
) {
  /** Tracks AI-generated draft bodies in RAM by draftId to detect recurring user edit habits (§9.8). */
  private val aiDraftBodies = ConcurrentHashMap<String, String>()

  private suspend fun resolveInReplyToHeader(accountId: String, threadId: String?): String? {
    val tid = threadId?.takeIf { it.isNotBlank() } ?: return null
    return threadRepository.getThreadDetail(accountId, tid).getOrNull()
      ?.messages
      ?.lastOrNull { !it.rfcMessageId.isNullOrBlank() }
      ?.rfcMessageId
  }

  suspend fun runCreateDraft(accountId: String, args: JsonObject): ToolExecutionResult {
    val to = args.str("to").orEmpty().trim()
    val subject = args.str("subject").orEmpty().trim()
    val body = args.str("body").orEmpty()
    val replyThread = args.str("replyToThreadId")?.takeIf { it.isNotBlank() }
    val inReplyTo = resolveInReplyToHeader(accountId, replyThread)
    val draft = ComposeDraft(
      accountId = accountId,
      to = to,
      subject = subject,
      body = body,
      replyToThreadId = replyThread,
      inReplyToHeader = inReplyTo,
    )
    return composeRepository.saveDraft(draft).fold(
      onSuccess = { draftId ->
        aiDraftBodies[draftId] = body
        val artifact = AiArtifact(
          id = safeId("draft_$draftId"),
          kind = "draft",
          title = "Bản nháp: $subject",
          content = body,
          toEmail = to,
          subject = subject,
          replyToThreadId = replyThread,
          draftId = draftId,
        )
        val threadDetail = replyThread?.let { tid -> threadRepository.getThreadDetail(accountId, tid).getOrNull() }
        val sourceText = threadDetail?.messages?.joinToString("\n") { "${it.subject}\n${it.plainText}" }.orEmpty()
        val knownEmails = threadDetail?.messages?.flatMap {
          listOfNotNull(it.fromEmail, it.replyToEmail) +
            it.toList.flatMap { addr -> DraftSelfCheck.extractEmails(addr) } +
            it.ccList.flatMap { addr -> DraftSelfCheck.extractEmails(addr) }
        }?.map { it.lowercase() }?.toSet().orEmpty()
        val selfWarnings = DraftSelfCheck.checkDraft(
          to = to,
          subject = subject,
          body = body,
          hasAttachments = false,
          knownEmails = knownEmails,
          sourceContextText = sourceText,
        )
        val outMsg = buildString {
          append("Đã tạo bản nháp thành công (draftId=$draftId).")
          if (selfWarnings.isNotEmpty()) append("\n").append(DraftSelfCheck.formatDraftWarnings(selfWarnings))
        }
        ToolExecutionResult(
          outputForModel = outMsg,
          previewForUi = if (selfWarnings.isNotEmpty()) "Đã lưu nháp (${selfWarnings.size} lưu ý)" else "Đã lưu bản nháp gửi $to",
          artifacts = listOf(artifact),
        )
      },
      onFailure = { toolErr("Tạo bản nháp thất bại: ${it.message}") },
    )
  }

  suspend fun runSetFlags(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val ids = args["threadIds"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
    val action = args.str("action").orEmpty().lowercase()
    if (ids.isEmpty()) return toolErr("Danh sách threadIds rỗng.")
    if (ids.size > 3 && !approved) {
      return ToolExecutionResult(
        outputForModel = "Đang chờ người dùng phê duyệt thao tác hàng loạt trên ${ids.size} chuỗi thư.",
        previewForUi = "Cần duyệt ($action ${ids.size} thư)",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.LIGHT_WRITE,
          title = "Cập nhật hàng loạt ${ids.size} thư",
          summary = "Thao tác: $action trên ${ids.size} chuỗi thư.",
          payloadJson = call.argumentsJson,
          affectedCount = ids.size,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }
    var ok = 0
    ids.forEach { tid ->
      val res = when (action) {
        "mark_read" -> mailRepository.setUnread(accountId, tid, false)
        "mark_unread" -> mailRepository.setUnread(accountId, tid, true)
        "star" -> mailRepository.setStarred(accountId, tid, true)
        "unstar" -> mailRepository.setStarred(accountId, tid, false)
        "archive" -> mailRepository.archiveThread(accountId, tid)
        else -> return toolErr("Hành động không hợp lệ: $action")
      }
      if (res.isSuccess) ok++
    }
    return ToolExecutionResult("Đã thực hiện '$action' cho $ok/${ids.size} chuỗi thư.", "Đã cập nhật $ok/${ids.size} thư")
  }

  suspend fun runSendEmail(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val to = args.str("to").orEmpty().trim()
    val subject = args.str("subject").orEmpty().trim()
    val body = args.str("body").orEmpty()
    if (to.isBlank() || subject.isBlank()) return toolErr("Thiếu người nhận hoặc tiêu đề email.")
    if (!approved) {
      val replyThread = args.str("replyToThreadId")?.takeIf { it.isNotBlank() }
      val detail = replyThread?.let { tid -> threadRepository.getThreadDetail(accountId, tid).getOrNull() }
      val sourceText = detail?.messages?.joinToString("\n") { "${it.subject}\n${it.plainText}" }.orEmpty()
      val knownEmails = detail?.messages?.flatMap {
        listOfNotNull(it.fromEmail, it.replyToEmail) +
          it.toList.flatMap { addr -> DraftSelfCheck.extractEmails(addr) } +
          it.ccList.flatMap { addr -> DraftSelfCheck.extractEmails(addr) }
      }?.map { it.lowercase() }?.toSet().orEmpty()
      val selfWarnings = DraftSelfCheck.checkDraft(
        to = to,
        cc = args.str("cc").orEmpty(),
        bcc = args.str("bcc").orEmpty(),
        subject = subject,
        body = body,
        hasAttachments = false,
        knownEmails = knownEmails,
        sourceContextText = sourceText,
      )
      val replyToWarn = detail?.messages?.lastOrNull()?.let { lastMsg ->
        if (MailSafetyGuards.isReplyToMismatch(lastMsg.fromEmail, lastMsg.replyToEmail)) {
          "Cảnh báo bảo mật: Reply-To (${lastMsg.replyToEmail}) khác From (${lastMsg.fromEmail})."
        } else null
      }
      val allWarnings = buildList {
        addAll(selfWarnings)
        if (replyToWarn != null) add(replyToWarn)
      }
      val warnings = if (allWarnings.isNotEmpty()) "\n" + DraftSelfCheck.formatDraftWarnings(allWarnings) else ""
      return ToolExecutionResult(
        outputForModel = "Chưa gửi. Đang chờ người dùng xác nhận trên thẻ phê duyệt.$warnings",
        previewForUi = if (allWarnings.isNotEmpty()) "Chờ duyệt gửi (${allWarnings.size} cảnh báo)" else "Chờ duyệt gửi tới $to",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Xác nhận gửi email",
          summary = "Tới: $to\nTiêu đề: $subject$warnings\n\n${body.take(260)}",
          payloadJson = call.argumentsJson,
          affectedCount = 1,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }
    val replyThread = args.str("replyToThreadId")?.takeIf { it.isNotBlank() }
    val inReplyTo = resolveInReplyToHeader(accountId, replyThread)
    val cc = args.str("cc").orEmpty()
    val bcc = args.str("bcc").orEmpty()
    val attachmentUris = runCatching {
      args["attachmentUris"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }?.filter { it.isNotBlank() }
    }.getOrNull().orEmpty()
    val draft = ComposeDraft(
      accountId = accountId,
      to = to,
      cc = cc,
      bcc = bcc,
      subject = subject,
      body = body,
      replyToThreadId = replyThread,
      inReplyToHeader = inReplyTo,
      attachmentUris = attachmentUris,
    )
    return composeRepository.sendEmail(draft).fold(
      onSuccess = { ToolExecutionResult("Đã gửi email thành công tới $to.", "Đã gửi email tới $to") },
      onFailure = { toolErr("Gửi email thất bại: ${it.message}") },
    )
  }

  suspend fun runSendDraft(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val draftId = args.str("draftId").orEmpty().trim()
    if (draftId.isEmpty()) return toolErr("Thiếu draftId.")
    if (!approved) {
      val preview = composeRepository.getDraftPreview(accountId, draftId).getOrNull()
      val summary = if (preview != null) {
        buildString {
          appendLine("Tới: ${preview.to.ifBlank { "(Chưa rõ)" }}")
          if (preview.cc.isNotBlank()) appendLine("Cc: ${preview.cc}")
          appendLine("Tiêu đề: ${preview.subject.ifBlank { "(Không có tiêu đề)" }}")
          if (preview.bodyPreview.isNotBlank()) {
            appendLine()
            append(preview.bodyPreview.take(300))
          }
        }.trim()
      } else {
        "Mã bản nháp: $draftId\n⚠ Không tải được nội dung xem trước của bản nháp này."
      }
      val previewLabel = if (preview?.to?.isNotBlank() == true) {
        "Chờ duyệt gửi nháp tới ${preview.to}"
      } else {
        "Chờ duyệt gửi bản nháp $draftId"
      }
      return ToolExecutionResult(
        outputForModel = "Chưa gửi bản nháp. Đang chờ người dùng xác nhận trên thẻ phê duyệt.",
        previewForUi = previewLabel,
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Xác nhận gửi bản nháp",
          summary = summary,
          payloadJson = call.argumentsJson,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }
    val originalAiBody = aiDraftBodies.remove(draftId)
    val sentPreview = if (originalAiBody != null) {
      composeRepository.getDraftPreview(accountId, draftId).getOrNull()?.bodyPreview.orEmpty()
    } else ""
    return composeRepository.sendDraft(accountId, draftId).fold(
      onSuccess = {
        val learnedHint = if (!originalAiBody.isNullOrBlank() && sentPreview.isNotBlank()) {
          recordDraftEditPatterns(accountId, originalAiBody, sentPreview)
        } else ""
        ToolExecutionResult("Đã gửi bản nháp $draftId.$learnedHint", "Đã gửi bản nháp")
      },
      onFailure = { toolErr("Gửi bản nháp thất bại: ${it.message}") },
    )
  }

  private suspend fun recordDraftEditPatterns(accountId: String, aiDraft: String, sentBody: String): String {
    val detected = DraftEditLearner.analyzeDiff(aiDraft, sentBody)
    if (detected.isEmpty()) return ""
    val now = System.currentTimeMillis()
    val suggestions = mutableListOf<String>()
    for (pattern in detected) {
      val existing = runCatching { draftEditPatternDao.get(accountId, pattern.key) }.getOrNull()
      val nextCount = (existing?.count ?: 0) + 1
      val curStatus = existing?.status ?: "tracking"
      val nextStatus = if (curStatus == "tracking" && nextCount >= DraftEditLearner.SUGGEST_THRESHOLD) "suggested" else curStatus
      runCatching {
        draftEditPatternDao.upsert(
          DraftEditPatternEntity(
            accountId = accountId,
            patternKey = pattern.key,
            labelVi = pattern.labelVi,
            count = nextCount,
            status = nextStatus,
            updatedAtMs = now,
          ),
        )
      }
      if (nextStatus == "suggested" && curStatus != "accepted" && curStatus != "dismissed") {
        suggestions += pattern.labelVi
      }
    }
    return if (suggestions.isNotEmpty()) {
      "\n[Học phong cách (§9.8): Phát hiện bạn thường chỉnh bản nháp theo hướng: ${suggestions.joinToString("; ")}. Gợi ý hỏi người dùng xem có muốn lưu thành sở thích viết email không.]"
    } else ""
  }

  suspend fun runTrashThreads(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val ids = args["threadIds"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
    if (ids.isEmpty()) return toolErr("Danh sách threadIds rỗng.")
    if (!approved) {
      return ToolExecutionResult(
        outputForModel = "Chưa chuyển vào Thùng rác. Đang chờ người dùng phê duyệt.",
        previewForUi = "Chờ duyệt chuyển ${ids.size} thư vào Thùng rác",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Chuyển ${ids.size} thư vào Thùng rác",
          summary = "Các thư sẽ được chuyển vào Thùng rác Gmail (có thể khôi phục trong 30 ngày).",
          payloadJson = call.argumentsJson,
          affectedCount = ids.size,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }
    var ok = 0
    ids.forEach { tid ->
      if (mailRepository.trashThread(accountId, tid).isSuccess) ok++
    }
    return ToolExecutionResult("Đã chuyển $ok/${ids.size} thư vào Thùng rác.", "Đã xóa tạm $ok/${ids.size} thư")
  }
}
