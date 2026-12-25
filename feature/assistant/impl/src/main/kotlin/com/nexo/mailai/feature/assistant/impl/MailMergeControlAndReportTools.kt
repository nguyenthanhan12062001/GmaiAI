package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.MailMergeDao
import com.nexo.mailai.core.database.MailMergeJobEntity
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.feature.assistant.impl.TableAndMergeSchemas.str
import com.nexo.mailai.feature.inbox.api.MailRepository
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Mail-merge lifecycle controls (pause/resume/cancel), post-send checks (bounces/replies),
 * CSV/XLSX reporting, and per-recipient attachment matching.
 */
internal class MailMergeControlAndReportTools(
  private val workspace: WorkspaceFileManager,
  private val mailMergeDao: MailMergeDao,
  private val mailRepository: MailRepository,
  private val mailMergeCoreTools: MailMergeCoreTools,
  private val json: Json,
) {
  private suspend fun resolveMergeJob(conversationId: String, jobIdArg: String?): MailMergeJobEntity? =
    if (!jobIdArg.isNullOrBlank()) mailMergeDao.getJob(jobIdArg.trim())
    else mailMergeDao.getJobsForConversation(conversationId, 1).firstOrNull()

  suspend fun runMailMergePause(args: JsonObject): ToolExecutionResult {
    val jobId = args.str("jobId").orEmpty().trim()
    if (jobId.isEmpty()) return toolErr("Thiếu jobId.")
    val job = mailMergeDao.getJob(jobId) ?: return toolErr("Không tìm thấy chiến dịch `$jobId`.")
    if (job.status == "completed" || job.status == "cancelled") {
      return ToolExecutionResult("Chiến dịch `$jobId` đã ở trạng thái `${job.status}`, không cần tạm dừng.", "Không cần tạm dừng")
    }
    mailMergeDao.updateJobProgress(jobId, "paused", job.sentCount, job.failedCount, "Tạm dừng bởi người dùng", System.currentTimeMillis())
    return ToolExecutionResult("Đã đánh dấu tạm dừng chiến dịch `$jobId`.", "Đã tạm dừng $jobId")
  }

  suspend fun runMailMergeResume(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val jobId = args.str("jobId").orEmpty().trim()
    if (jobId.isEmpty()) return toolErr("Thiếu jobId.")
    mailMergeDao.getJob(jobId) ?: return toolErr("Không tìm thấy chiến dịch `$jobId`.")
    val retryFailed = args["retryFailed"]?.jsonPrimitive?.booleanOrNull ?: false
    if (retryFailed && approved) {
      val failedRows = mailMergeDao.getRows(jobId).filter { it.status == "failed" }
      failedRows.forEach { mailMergeDao.upsertRow(it.copy(status = "pending", error = null)) }
    }
    val remaining = mailMergeDao.getPendingRows(jobId).size +
      (if (retryFailed && !approved) mailMergeDao.getRows(jobId).count { it.status == "failed" } else 0)
    if (remaining == 0) {
      return ToolExecutionResult("Chiến dịch `$jobId` không còn dòng chờ gửi để tiếp tục.", "Không còn dòng chờ gửi")
    }
    if (!approved) {
      return ToolExecutionResult(
        outputForModel = "Chưa tiếp tục gửi. BẮT BUỘC người dùng xác nhận trên thẻ duyệt.",
        previewForUi = "Chờ duyệt gửi tiếp $remaining email",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Tiếp tục gửi $remaining email",
          summary = "Chiến dịch: $jobId\nSẽ gửi tiếp $remaining người nhận còn lại${if (retryFailed) " (gồm cả dòng lỗi)" else ""}.",
          payloadJson = call.argumentsJson,
          affectedCount = remaining,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }
    return mailMergeCoreTools.runMailMergeSend(accountId, conversationId, call, args, approved = true)
  }

  suspend fun runMailMergeCancel(args: JsonObject): ToolExecutionResult {
    val jobId = args.str("jobId").orEmpty().trim()
    if (jobId.isEmpty()) return toolErr("Thiếu jobId.")
    val job = mailMergeDao.getJob(jobId) ?: return toolErr("Không tìm thấy chiến dịch `$jobId`.")
    val pending = mailMergeDao.getPendingRows(jobId)
    pending.forEach { mailMergeDao.upsertRow(it.copy(status = "cancelled", error = "Đã hủy chiến dịch")) }
    mailMergeDao.updateJobProgress(jobId, "cancelled", job.sentCount, job.failedCount, "Đã hủy bởi người dùng", System.currentTimeMillis())
    return ToolExecutionResult(
      "Đã hủy chiến dịch `$jobId` (${pending.size} dòng chưa gửi chuyển sang `cancelled`, đã gửi trước đó: ${job.sentCount}).",
      "Đã hủy $jobId",
    )
  }

  suspend fun runCheckBounces(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val job = resolveMergeJob(conversationId, args.str("jobId"))
      ?: return toolErr("Không tìm thấy chiến dịch Mail Merge để kiểm tra bounce.")
    val days = (args["days"]?.jsonPrimitive?.intOrNull ?: 30).coerceIn(1, 180)
    val rows = mailMergeDao.getRows(job.id)
    val recipientSet = rows.mapTo(mutableSetOf()) { it.recipientEmail.trim().lowercase() }
    val threads = mailRepository.searchThreads(accountId, "from:(mailer-daemon OR postmaster) newer_than:${days}d", 30)
      .getOrElse { return toolErr("Lỗi tìm email bounce: ${it.message}") }
    val matched = mutableListOf<String>()
    val bounceEmailRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    for (t in threads) {
      val hay = "${t.subject} ${t.snippet}"
      val found = bounceEmailRegex.findAll(hay).map { it.value.lowercase() }.filter { it in recipientSet }.distinct().toList()
      if (found.isNotEmpty()) {
        matched += "• ${found.joinToString(", ")} — ${t.subject.take(60)}"
      }
    }
    val text = if (matched.isEmpty()) {
      "Không phát hiện thư bounce khớp người nhận của chiến dịch `${job.id}` trong $days ngày qua (đã quét ${threads.size} thư hệ thống)."
    } else {
      "Phát hiện **${matched.size}** thông báo bounce khớp chiến dịch `${job.id}`:\n" + matched.joinToString("\n")
    }
    return ToolExecutionResult(text, "Bounce khớp: ${matched.size}", text)
  }

  suspend fun runCheckReplies(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val job = resolveMergeJob(conversationId, args.str("jobId"))
      ?: return toolErr("Không tìm thấy chiến dịch Mail Merge để kiểm tra phản hồi.")
    val maxCheck = (args["maxCheck"]?.jsonPrimitive?.intOrNull ?: 10).coerceIn(1, 20)
    val sentRows = mailMergeDao.getRows(job.id).filter { it.status == "sent" }.take(maxCheck)
    if (sentRows.isEmpty()) {
      return ToolExecutionResult("Chiến dịch `${job.id}` chưa có dòng nào ở trạng thái `sent`.", "0 thư đã gửi")
    }
    val replied = mutableListOf<String>()
    for (row in sentRows) {
      val query = "from:${row.recipientEmail} newer_than:30d"
      val hits = mailRepository.searchThreads(accountId, query, 3).getOrDefault(emptyList())
      val afterSent = hits.filter { row.sentAtMs <= 0L || it.timestampMs >= row.sentAtMs - 60_000L }
      if (afterSent.isNotEmpty()) {
        replied += "• ${row.recipientEmail} — \"${afterSent.first().subject.take(55)}\""
      }
    }
    val text = if (replied.isEmpty()) {
      "Chưa thấy phản hồi mới từ ${sentRows.size} người nhận đầu tiên của chiến dịch `${job.id}`."
    } else {
      "Có **${replied.size}/${sentRows.size}** người nhận đã phản hồi chiến dịch `${job.id}`:\n" + replied.joinToString("\n")
    }
    return ToolExecutionResult(text, "Phản hồi: ${replied.size}/${sentRows.size}", text)
  }

  suspend fun runExportReport(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val job = resolveMergeJob(conversationId, args.str("jobId"))
      ?: return toolErr("Không tìm thấy chiến dịch Mail Merge để xuất báo cáo.")
    val rows = mailMergeDao.getRows(job.id)
    if (rows.isEmpty()) return toolErr("Chiến dịch `${job.id}` không có dữ liệu dòng.")
    val format = if (args.str("format")?.trim()?.lowercase() == "xlsx") "xlsx" else "csv"
    val headers = listOf("STT", "Email", "Trang_thai", "Thoi_gian_gui_ms", "Loi")
    val matrix = rows.map { r ->
      listOf((r.rowIndex + 1).toString(), r.recipientEmail, r.status, if (r.sentAtMs > 0L) r.sentAtMs.toString() else "", r.error.orEmpty())
    }
    val bytes = if (format == "xlsx") {
      WorkspaceFilePolicy.buildXlsxBytes(listOf(XlsxSheetInput("BaoCao_${job.id.take(16)}", headers, matrix)))
    } else {
      WorkspaceFilePolicy.encodeCsvWithBom(headers, matrix)
    }
    val fileName = "bao_cao_${job.id}.$format"
    val saved = workspace.writeVersionedFile(accountId, conversationId, fileName, format, bytes)
      .getOrElse { return toolErr("Không xuất được báo cáo: ${it.message}") }
    val artifact = AiArtifact(
      id = safeId("rep_${System.nanoTime()}"),
      kind = "file",
      title = saved.fileName,
      content = "Báo cáo chiến dịch ${job.id} (${rows.size} dòng, ${job.sentCount} đã gửi)",
      fileName = saved.fileName,
      filePath = saved.absolutePath,
      mimeType = WorkspaceFilePolicy.mimeTypeForExtension(format),
      sizeBytes = saved.sizeBytes,
    )
    return ToolExecutionResult(
      "Đã xuất báo cáo `${saved.fileName}` (fileId=`${saved.fileId}`, ${rows.size} dòng).",
      "Đã xuất ${saved.fileName}",
      artifacts = listOf(artifact),
    )
  }

  suspend fun runMatchAttachments(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val jobId = args.str("jobId").orEmpty().trim()
    if (jobId.isEmpty()) return toolErr("Thiếu jobId.")
    mailMergeDao.getJob(jobId) ?: return toolErr("Không tìm thấy chiến dịch `$jobId`.")
    val rows = mailMergeDao.getRows(jobId)
    val files = workspace.listFiles(accountId, conversationId)
    if (files.isEmpty()) return toolErr("Thư mục làm việc chưa có tệp nào để ghép.")
    val matchColumn = args.str("matchColumn")?.trim().orEmpty()

    val matches = rows.mapNotNull { row ->
      val map = runCatching { json.decodeFromString<Map<String, String>>(row.rowDataJson) }.getOrDefault(emptyMap())
      val key = when {
        matchColumn.isNotBlank() -> map.entries.firstOrNull { it.key.equals(matchColumn, ignoreCase = true) }?.value.orEmpty()
        else -> row.recipientEmail.substringBefore('@')
      }.trim().lowercase()
      if (key.length < 2) return@mapNotNull null
      val hitFiles = files.filter { f -> f.fileName.lowercase().contains(key) }
      if (hitFiles.isEmpty()) null else Triple(row, map, hitFiles)
    }

    if (matches.isEmpty()) {
      return ToolExecutionResult(
        "Không tìm thấy tệp nào khớp với mã/email người nhận trong chiến dịch `$jobId`.",
        "0 tệp khớp",
      )
    }

    if (!approved) {
      val preview = matches.take(8).joinToString("\n") { (r, _, fs) ->
        "- ${r.recipientEmail} → ${fs.joinToString(", ") { it.fileName }}"
      }
      return ToolExecutionResult(
        outputForModel = "Chưa gắn tệp vào chiến dịch. Chờ người dùng xác nhận ghép ${matches.size} dòng.",
        previewForUi = "Chờ duyệt ghép tệp cho ${matches.size} khách",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Ghép tệp đính kèm cho ${matches.size} người nhận",
          summary = "Chiến dịch: $jobId\n$preview",
          payloadJson = call.argumentsJson,
          affectedCount = matches.size,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }

    matches.forEach { (row, map, hitFiles) ->
      val updatedMap = map.toMutableMap().apply {
        put("_attachment_paths", hitFiles.joinToString("|") { it.absolutePath })
        put("_attachment_names", hitFiles.joinToString(", ") { it.fileName })
      }
      mailMergeDao.upsertRow(row.copy(rowDataJson = json.encodeToString(updatedMap)))
    }
    val summary = "Đã ghép tệp riêng cho **${matches.size}/${rows.size}** người nhận trong chiến dịch `$jobId`."
    return ToolExecutionResult(summary, "Đã ghép ${matches.size} dòng")
  }
}
