package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.EmailValidator
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.MailMergeDao
import com.nexo.mailai.core.database.MailMergeJobEntity
import com.nexo.mailai.core.database.MailMergeRowEntity
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.ComposeDraft
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.feature.assistant.impl.TableAndMergeSchemas.str
import com.nexo.mailai.feature.compose.api.ComposeRepository
import kotlinx.coroutines.delay
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Core mail-merge execution tools: preview, test send, Room-checkpointed bulk send, and status.
 */
internal class MailMergeCoreTools(
  private val workspace: WorkspaceFileManager,
  private val mailMergeDao: MailMergeDao,
  private val accountDao: AccountDao,
  private val composeRepository: ComposeRepository,
  private val json: Json,
) {
  suspend fun runMailMergePreview(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    val subjTpl = args.str("subjectTemplate").orEmpty().trim()
    val bodyTpl = args.str("bodyTemplate").orEmpty()
    if (fileId.isEmpty() || subjTpl.isEmpty() || bodyTpl.isEmpty()) {
      return toolErr("Thiếu fileId, subjectTemplate hoặc bodyTemplate.")
    }
    val file = workspace.resolveFile(accountId, conversationId, fileId)
      ?: return toolErr("Không tìm thấy tệp `$fileId`.")
    val sheet = TabularDataCodec.readAllSheets(file).getOrElse { return toolErr("Lỗi đọc bảng: ${it.message}") }
      .firstOrNull() ?: return toolErr("Bảng trống.")

    val report = TabularDataCodec.validateRecipients(sheet.headers, sheet.rows, args.str("emailColumn"))
    if (report.validRows.isEmpty()) {
      return toolErr("Không có người nhận hợp lệ nào trong `${file.name}` (${report.invalidReasons.size} dòng bị loại).")
    }

    val now = System.currentTimeMillis()
    val jobId = safeId("mm_$now")
    val missingKeys = linkedSetOf<String>()
    val rowEntities = report.validRows.mapIndexed { idx, row ->
      val email = row[report.emailColumn].orEmpty().trim()
      val (_, missSubj) = TabularDataCodec.renderTemplate(subjTpl, row)
      val (_, missBody) = TabularDataCodec.renderTemplate(bodyTpl, row)
      missingKeys += missSubj
      missingKeys += missBody
      MailMergeRowEntity(
        id = "${jobId}_r$idx",
        jobId = jobId,
        rowIndex = idx,
        recipientEmail = email,
        rowDataJson = json.encodeToString(row),
        status = "pending",
      )
    }

    mailMergeDao.upsertJob(
      MailMergeJobEntity(
        id = jobId,
        accountId = accountId,
        conversationId = conversationId,
        subjectTemplate = subjTpl,
        bodyTemplate = bodyTpl,
        sourceFilesJson = json.encodeToString(listOf(file.name)),
        status = "preview",
        totalCount = rowEntities.size,
        sentCount = 0,
        failedCount = 0,
        createdAtMs = now,
        updatedAtMs = now,
      ),
    )
    mailMergeDao.upsertRows(rowEntities)

    val firstRow = report.validRows.first()
    val (sampleSubj, _) = TabularDataCodec.renderTemplate(subjTpl, firstRow)
    val (sampleBody, _) = TabularDataCodec.renderTemplate(bodyTpl, firstRow)
    val sampleEmailMasked = TabularDataCodec.maskCellForModel("email", firstRow[report.emailColumn].orEmpty())

    val summary = buildString {
      appendLine("Đã tạo bản xem trước Mail Merge `jobId=$jobId` từ `${file.name}`:")
      appendLine("- Hợp lệ để gửi riêng từng người: **${rowEntities.size}** người")
      appendLine("- Bị loại do lỗi/trùng/thiếu email: **${report.invalidReasons.size}** dòng")
      if (missingKeys.isNotEmpty()) appendLine("- ⚠ Biến thiếu dữ liệu ở một số dòng: ${missingKeys.joinToString(", ")}")
      appendLine()
      appendLine("Mẫu dòng 1 (gửi tới `$sampleEmailMasked`):")
      appendLine("Tiêu đề: $sampleSubj")
      appendLine(sampleBody.take(350))
      appendLine()
      appendLine("Gợi ý: Có thể chạy `mail_merge_test(jobId=\"$jobId\")` để gửi thử cho chính mình trước khi chạy `mail_merge_send(jobId=\"$jobId\")`.")
    }.trimEnd()

    val artifact = AiArtifact(
      id = safeId("mm_preview_$jobId"),
      kind = "digest",
      title = "Xem trước gửi hàng loạt (${rowEntities.size} người)",
      content = summary,
    )
    return ToolExecutionResult(summary, "Xem trước ${rowEntities.size} người nhận", summary, artifacts = listOf(artifact))
  }

  suspend fun runMailMergeTest(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val jobId = args.str("jobId").orEmpty().trim()
    if (jobId.isEmpty()) return toolErr("Thiếu jobId.")
    val job = mailMergeDao.getJob(jobId) ?: return toolErr("Không tìm thấy chiến dịch `$jobId`.")
    val ownEmail = accountDao.getAccounts().firstOrNull { it.accountId == accountId }?.email
      ?.takeIf { EmailValidator.isValid(it) }
      ?: return toolErr("Không xác định được email tài khoản để gửi thử.")
    val sampleCount = (args["sampleCount"]?.jsonPrimitive?.intOrNull ?: 1).coerceIn(1, 3)

    if (!approved) {
      return ToolExecutionResult(
        outputForModel = "Chưa gửi thử. Đang chờ người dùng xác nhận trên thẻ duyệt.",
        previewForUi = "Chờ duyệt gửi thử $sampleCount thư cho $ownEmail",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Gửi thử $sampleCount thư cho chính bạn",
          summary = "Sẽ gửi $sampleCount email mẫu tới $ownEmail (không gửi cho khách hàng).",
          payloadJson = call.argumentsJson,
          affectedCount = sampleCount,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }

    val rows = mailMergeDao.getRows(jobId).take(sampleCount)
    var ok = 0
    rows.forEach { row ->
      val map = runCatching { json.decodeFromString<Map<String, String>>(row.rowDataJson) }.getOrDefault(emptyMap())
      val (subj, _) = TabularDataCodec.renderTemplate(job.subjectTemplate, map)
      val (body, _) = TabularDataCodec.renderTemplate(job.bodyTemplate, map)
      val res = composeRepository.sendEmail(
        ComposeDraft(
          accountId = accountId,
          to = ownEmail,
          subject = "[THỬ NGHIỆM] $subj",
          body = "$body\n\n---\n[Email thử nghiệm Mail Merge · Người nhận thật dòng #${row.rowIndex + 1}: ${row.recipientEmail}]",
        ),
      )
      if (res.isSuccess) ok++
    }
    return ToolExecutionResult("Đã gửi $ok/${rows.size} email thử nghiệm tới $ownEmail.", "Đã gửi thử $ok thư")
  }

  suspend fun runMailMergeSend(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val jobId = args.str("jobId").orEmpty().trim()
    if (jobId.isEmpty()) return toolErr("Thiếu jobId.")
    val job = mailMergeDao.getJob(jobId) ?: return toolErr("Không tìm thấy chiến dịch `$jobId`.")
    val pending = mailMergeDao.getPendingRows(jobId)
    if (pending.isEmpty()) {
      return ToolExecutionResult("Chiến dịch `$jobId` không còn dòng nào ở trạng thái chờ gửi (trạng thái hiện tại: ${job.status}).", "Không còn dòng chờ gửi")
    }

    if (!approved) {
      val firstSample = pending.firstOrNull()?.let { r ->
        val map = runCatching { json.decodeFromString<Map<String, String>>(r.rowDataJson) }.getOrDefault(emptyMap())
        val (s, _) = TabularDataCodec.renderTemplate(job.subjectTemplate, map)
        val (b, _) = TabularDataCodec.renderTemplate(job.bodyTemplate, map)
        "Mẫu thư đầu tiên tới ${r.recipientEmail}:\nTiêu đề: $s\n${b.take(180)}"
      }.orEmpty()
      return ToolExecutionResult(
        outputForModel = "Chưa gửi hàng loạt. BẮT BUỘC người dùng bấm Xác nhận trên thẻ duyệt.",
        previewForUi = "Chờ duyệt gửi ${pending.size} email riêng lẻ",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Xác nhận gửi riêng ${pending.size} email",
          summary = "Chiến dịch: $jobId\nMỗi người nhận một thư riêng (không gộp To/Cc).\n$firstSample",
          payloadJson = call.argumentsJson,
          affectedCount = pending.size,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }

    var sent = job.sentCount
    var failed = job.failedCount
    var stopReason: String? = null
    mailMergeDao.updateJobProgress(jobId, "running", sent, failed, null, System.currentTimeMillis())

    for (row in pending) {
      val freshStatus = mailMergeDao.getJob(jobId)?.status
      if (freshStatus == "paused" || freshStatus == "cancelled") {
        stopReason = if (freshStatus == "cancelled") "Đã hủy theo yêu cầu người dùng." else "Đã tạm dừng theo yêu cầu người dùng."
        break
      }
      if (mailMergeDao.claimRowForSending(row.id) == 0) continue
      val map = runCatching { json.decodeFromString<Map<String, String>>(row.rowDataJson) }.getOrDefault(emptyMap())
      val (subj, _) = TabularDataCodec.renderTemplate(job.subjectTemplate, map)
      val (body, _) = TabularDataCodec.renderTemplate(job.bodyTemplate, map)
      val attachedPaths = map["_attachment_paths"]
        ?.split("|")
        ?.map { it.trim() }
        ?.filter { it.isNotBlank() && java.io.File(it).isFile }
        ?.map { android.net.Uri.fromFile(java.io.File(it)).toString() }
        .orEmpty()
      val res = composeRepository.sendEmail(
        ComposeDraft(
          accountId = accountId,
          to = row.recipientEmail,
          subject = subj,
          body = body,
          attachmentUris = attachedPaths,
        ),
      )
      if (res.isSuccess) {
        sent++
        mailMergeDao.upsertRow(row.copy(status = "sent", sentAtMs = System.currentTimeMillis()))
      } else {
        failed++
        val msg = res.exceptionOrNull()?.message ?: "Lỗi gửi"
        mailMergeDao.upsertRow(row.copy(status = "failed", error = msg))
        val isRateLimit = listOf("limit", "quota", "429", "4.7.", "5.4.5", "giới hạn").any { it in msg.lowercase() }
        if (isRateLimit) {
          stopReason = "Đã dừng vì Gmail báo giới hạn gửi: $msg"
          break
        }
        if (failed >= 5 && sent == 0) {
          stopReason = "Đã dừng sớm vì 5 thư đầu đều lỗi: $msg"
          break
        }
      }
      mailMergeDao.updateJobProgress(jobId, "running", sent, failed, stopReason, System.currentTimeMillis())
      delay(350L)
    }

    val finalStatus = when {
      mailMergeDao.getJob(jobId)?.status == "cancelled" -> "cancelled"
      stopReason != null -> "paused"
      else -> "completed"
    }
    mailMergeDao.updateJobProgress(jobId, finalStatus, sent, failed, stopReason, System.currentTimeMillis())
    val out = buildString {
      append("Kết quả chiến dịch `$jobId` ($finalStatus): Đã gửi **$sent/${job.totalCount}**, Lỗi **$failed**.")
      if (stopReason != null) append(" $stopReason")
    }
    return ToolExecutionResult(out, "Đã gửi $sent/${job.totalCount} thư")
  }

  suspend fun runMailMergeStatus(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val jobId = args.str("jobId")?.takeIf { it.isNotBlank() }
    val job = if (jobId != null) {
      mailMergeDao.getJob(jobId)
    } else {
      mailMergeDao.getJobsForConversation(conversationId, 1).firstOrNull()
    } ?: return ToolExecutionResult("Chưa có chiến dịch Mail Merge nào trong cuộc trò chuyện này.", "0 chiến dịch")

    val rows = mailMergeDao.getRows(job.id)
    val exportCsv = args["exportCsv"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
    val artifacts = mutableListOf<AiArtifact>()
    var fileNote = ""

    if (exportCsv && rows.isNotEmpty()) {
      val headers = listOf("STT", "Email", "Trang_thai", "Loi")
      val matrix = rows.map { r -> listOf((r.rowIndex + 1).toString(), r.recipientEmail, r.status, r.error.orEmpty()) }
      val csvBytes = WorkspaceFilePolicy.encodeCsvWithBom(headers, matrix)
      workspace.writeVersionedFile(accountId, conversationId, "bao_cao_${job.id}.csv", "csv", csvBytes).onSuccess { saved ->
        artifacts += AiArtifact(
          id = safeId("mm_rep_${System.nanoTime()}"),
          kind = "file",
          title = saved.fileName,
          content = "Báo cáo Mail Merge (${rows.size} dòng)",
          fileName = saved.fileName,
          filePath = saved.absolutePath,
          mimeType = "text/csv",
          sizeBytes = saved.sizeBytes,
        )
        fileNote = "\nĐã xuất báo cáo `${saved.fileName}`."
      }
    }

    val text = buildString {
      append("Chiến dịch `${job.id}` | Trạng thái: **${job.status}** | Đã gửi: **${job.sentCount}/${job.totalCount}** | Lỗi: **${job.failedCount}**")
      job.lastError?.let { append("\nGhi chú dừng: $it") }
      val failedRows = rows.filter { it.status == "failed" }.take(5)
      if (failedRows.isNotEmpty()) {
        appendLine("\nCác dòng lỗi mẫu:")
        failedRows.forEach { r -> appendLine("- ${r.recipientEmail}: ${r.error}") }
      }
      append(fileNote)
    }
    return ToolExecutionResult(text, "Tiến độ: ${job.sentCount}/${job.totalCount}", text, artifacts = artifacts)
  }
}
