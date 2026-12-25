package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.feature.assistant.impl.TableAndMergeSchemas.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Tabular data tools: inspect, merge, validate recipients, paginate, filter, dedupe, summarize, map columns.
 */
internal class TabularOpsTools(
  private val workspace: WorkspaceFileManager,
) {
  fun runInspectTable(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    if (fileId.isEmpty()) return toolErr("Thiếu fileId.")
    val file = workspace.resolveFile(accountId, conversationId, fileId)
      ?: return toolErr("Không tìm thấy tệp `$fileId`.")
    val sampleCount = (args["sampleRows"]?.jsonPrimitive?.intOrNull ?: 3).coerceIn(1, 5)
    val sheets = TabularDataCodec.readAllSheets(file).getOrElse { return toolErr("Không đọc được bảng: ${it.message}") }
    if (sheets.isEmpty()) return toolErr("Bảng trống hoặc không đọc được sheet.")
    val summary = buildString {
      appendLine("Tệp: `${file.name}` | Số sheet: ${sheets.size}")
      sheets.forEach { s ->
        appendLine("• Sheet `${s.sheetName}`: ${s.rows.size} dòng | Cột: ${s.headers.joinToString(", ")}")
        s.rows.take(sampleCount).forEachIndexed { idx, row ->
          val masked = s.headers.joinToString(" | ") { h ->
            "$h=${TabularDataCodec.maskCellForModel(h, row[h].orEmpty())}"
          }
          appendLine("  Mẫu ${idx + 1}: $masked")
        }
      }
    }.trimEnd()
    return ToolExecutionResult(summary, "Đã phân tích ${sheets.sumOf { it.rows.size }} dòng", summary)
  }

  fun runMergeTables(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileIds = args["fileIds"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
    if (fileIds.isEmpty()) return toolErr("Thiếu fileIds.")
    val colMap = args["columnMap"]?.let { el ->
      runCatching {
        el.jsonObject.entries.associate { (k, v) -> k to v.jsonPrimitive.content }
      }.getOrDefault(emptyMap())
    }.orEmpty()
    val outputName = args.str("outputName")?.takeIf { it.isNotBlank() } ?: "bang_gop.csv"

    val allHeaders = linkedSetOf<String>()
    val mergedRows = mutableListOf<Map<String, String>>()
    val loadedSources = mutableListOf<String>()

    for (fid in fileIds) {
      val f = workspace.resolveFile(accountId, conversationId, fid)
        ?: return toolErr("Không tìm thấy tệp `$fid` để gộp.")
      val sheets = TabularDataCodec.readAllSheets(f).getOrElse { return toolErr("Lỗi đọc `${f.name}`: ${it.message}") }
      sheets.forEach { sheet ->
        sheet.headers.forEach { h ->
          val mapped = colMap[h] ?: h
          allHeaders += mapped
        }
        sheet.rows.forEach { row ->
          val mappedRow = linkedMapOf<String, String>()
          row.forEach { (k, v) ->
            val targetKey = colMap[k] ?: k
            if (mappedRow[targetKey].isNullOrBlank()) mappedRow[targetKey] = v
          }
          mappedRow["_nguon_tep"] = "${f.name}/${sheet.sheetName}"
          mergedRows += mappedRow
        }
      }
      loadedSources += f.name
    }
    if (mergedRows.isEmpty()) return toolErr("Không có dòng dữ liệu nào trong các tệp đã chọn.")
    allHeaders += "_nguon_tep"
    val finalHeaders = allHeaders.toList()
    val matrix = mergedRows.map { r -> finalHeaders.map { h -> r[h].orEmpty() } }
    val bytes = WorkspaceFilePolicy.encodeCsvWithBom(finalHeaders, matrix)
    val saved = workspace.writeVersionedFile(accountId, conversationId, outputName, "csv", bytes).getOrElse {
      return toolErr("Không lưu được bảng gộp: ${it.message}")
    }
    val artifact = AiArtifact(
      id = safeId("merge_${System.nanoTime()}"),
      kind = "file",
      title = saved.fileName,
      content = "Đã gộp ${loadedSources.size} tệp (${mergedRows.size} dòng)",
      fileName = saved.fileName,
      filePath = saved.absolutePath,
      mimeType = "text/csv",
      sizeBytes = saved.sizeBytes,
    )
    return ToolExecutionResult(
      "Đã gộp ${loadedSources.joinToString(", ")} thành `${saved.fileName}` (fileId=`${saved.fileId}`): ${mergedRows.size} dòng, ${finalHeaders.size} cột (${finalHeaders.joinToString(", ")}).",
      "Gộp ${mergedRows.size} dòng -> ${saved.fileName}",
      artifacts = listOf(artifact),
    )
  }

  fun runValidateRecipients(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    if (fileId.isEmpty()) return toolErr("Thiếu fileId.")
    val file = workspace.resolveFile(accountId, conversationId, fileId)
      ?: return toolErr("Không tìm thấy tệp `$fileId`.")
    val sheet = TabularDataCodec.readAllSheets(file).getOrElse { return toolErr("Lỗi đọc bảng: ${it.message}") }
      .firstOrNull() ?: return toolErr("Bảng trống.")
    val reqFields = args["requiredFields"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
    val report = TabularDataCodec.validateRecipients(
      headers = sheet.headers,
      rows = sheet.rows,
      explicitEmailCol = args.str("emailColumn"),
      requiredFields = reqFields,
    )
    val text = buildString {
      appendLine("Kiểm tra `${file.name}` (cột email: `${report.emailColumn}`):")
      appendLine("- Hợp lệ (không trùng): **${report.validRows.size}** người nhận")
      appendLine("- Bị loại: **${report.invalidReasons.size}** dòng (trùng email: ${report.duplicateEmails.size})")
      if (report.invalidReasons.isNotEmpty()) {
        appendLine("Chi tiết tối đa 10 dòng bị loại:")
        report.invalidReasons.take(10).forEach { (rowNum, reason) ->
          appendLine("  • Dòng $rowNum: $reason")
        }
      }
    }.trimEnd()
    return ToolExecutionResult(text, "${report.validRows.size} hợp lệ / ${report.invalidReasons.size} loại", text)
  }

  private fun loadSheet(
    accountId: String,
    conversationId: String,
    fileId: String,
    sheetName: String? = null,
  ): Result<ParsedSheet> = runCatching {
    val file = workspace.resolveFile(accountId, conversationId, fileId)
      ?: error("Không tìm thấy tệp `$fileId`.")
    val sheets = TabularDataCodec.readAllSheets(file).getOrElse { error("Lỗi đọc bảng: ${it.message}") }
    if (sheets.isEmpty()) error("Bảng trống.")
    if (!sheetName.isNullOrBlank()) {
      sheets.firstOrNull { it.sheetName.equals(sheetName, ignoreCase = true) }
        ?: error("Không tìm thấy sheet '$sheetName'. Có: ${sheets.joinToString(", ") { it.sheetName }}")
    } else {
      sheets.first()
    }
  }

  fun runReadTable(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    if (fileId.isEmpty()) return toolErr("Thiếu fileId.")
    val sheet = loadSheet(accountId, conversationId, fileId, args.str("sheetName"))
      .getOrElse { return toolErr(it.message ?: "Lỗi đọc bảng.") }
    val offset = args["offset"]?.jsonPrimitive?.intOrNull ?: 0
    val limit = args["limit"]?.jsonPrimitive?.intOrNull ?: 30
    val slice = AdvancedTableOps.sliceRows(sheet, offset, limit)
    val text = buildString {
      appendLine("Bảng `${sheet.fileName}` / `${sheet.sheetName}` | Dòng ${slice.offset + 1}..${slice.offset + slice.rows.size} / ${slice.totalRows}")
      appendLine(slice.headers.joinToString(" | "))
      slice.rows.forEachIndexed { i, row ->
        appendLine("${slice.offset + i + 1}. " + slice.headers.joinToString(" | ") { h -> row[h].orEmpty() })
      }
      if (slice.hasMore) appendLine("(Còn dòng tiếp theo — tăng `offset=${slice.offset + slice.rows.size}`)")
    }.trimEnd()
    return ToolExecutionResult(text, "Đọc ${slice.rows.size}/${slice.totalRows} dòng", text)
  }

  fun runFilterRows(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    val column = args.str("column").orEmpty().trim()
    val op = args.str("op").orEmpty().trim()
    val value = args.str("value").orEmpty()
    if (fileId.isEmpty() || column.isEmpty() || op.isEmpty()) return toolErr("Thiếu fileId, column hoặc op.")
    val sheet = loadSheet(accountId, conversationId, fileId).getOrElse { return toolErr(it.message ?: "Lỗi đọc bảng.") }
    val filtered = AdvancedTableOps.filterRows(sheet, column, op, value)
      .getOrElse { return toolErr(it.message ?: "Lỗi lọc bảng.") }
    val outputName = args.str("outputName")?.takeIf { it.isNotBlank() } ?: "loc_${sheet.fileName.substringBeforeLast('.')}.csv"
    val matrix = filtered.map { r -> sheet.headers.map { h -> r[h].orEmpty() } }
    val saved = workspace.writeVersionedFile(
      accountId,
      conversationId,
      outputName,
      "csv",
      WorkspaceFilePolicy.encodeCsvWithBom(sheet.headers, matrix),
    ).getOrElse { return toolErr("Không lưu được tệp kết quả: ${it.message}") }
    val artifact = AiArtifact(
      id = safeId("flt_${System.nanoTime()}"),
      kind = "file",
      title = saved.fileName,
      content = "Lọc còn ${filtered.size}/${sheet.rows.size} dòng",
      fileName = saved.fileName,
      filePath = saved.absolutePath,
      mimeType = "text/csv",
      sizeBytes = saved.sizeBytes,
    )
    return ToolExecutionResult(
      "Đã lọc `${sheet.fileName}` ($column $op '$value'): còn **${filtered.size}/${sheet.rows.size}** dòng -> `${saved.fileName}` (fileId=`${saved.fileId}`).",
      "Lọc ${filtered.size}/${sheet.rows.size} dòng",
      artifacts = listOf(artifact),
    )
  }

  fun runDedupeRows(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    val keyColumn = args.str("keyColumn").orEmpty().trim()
    val keep = args.str("keep") ?: "first"
    if (fileId.isEmpty() || keyColumn.isEmpty()) return toolErr("Thiếu fileId hoặc keyColumn.")
    val sheet = loadSheet(accountId, conversationId, fileId).getOrElse { return toolErr(it.message ?: "Lỗi đọc bảng.") }
    val res = AdvancedTableOps.dedupeRows(sheet, keyColumn, keep)
      .getOrElse { return toolErr(it.message ?: "Lỗi loại trùng.") }
    val outputName = args.str("outputName")?.takeIf { it.isNotBlank() } ?: "sach_trung_${sheet.fileName.substringBeforeLast('.')}.csv"
    val matrix = res.keptRows.map { r -> res.headers.map { h -> r[h].orEmpty() } }
    val saved = workspace.writeVersionedFile(
      accountId,
      conversationId,
      outputName,
      "csv",
      WorkspaceFilePolicy.encodeCsvWithBom(res.headers, matrix),
    ).getOrElse { return toolErr("Không lưu được tệp kết quả: ${it.message}") }
    val artifact = AiArtifact(
      id = safeId("ddp_${System.nanoTime()}"),
      kind = "file",
      title = saved.fileName,
      content = "Đã bỏ ${res.removedCount} dòng trùng, còn ${res.keptRows.size} dòng",
      fileName = saved.fileName,
      filePath = saved.absolutePath,
      mimeType = "text/csv",
      sizeBytes = saved.sizeBytes,
    )
    return ToolExecutionResult(
      "Đã loại **${res.removedCount}** dòng trùng theo cột `$keyColumn` (giữ `$keep`): còn **${res.keptRows.size}** dòng -> `${saved.fileName}` (fileId=`${saved.fileId}`).",
      "Loại ${res.removedCount} dòng trùng",
      artifacts = listOf(artifact),
    )
  }

  fun runSummarizeTable(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    if (fileId.isEmpty()) return toolErr("Thiếu fileId.")
    val sheet = loadSheet(accountId, conversationId, fileId).getOrElse { return toolErr(it.message ?: "Lỗi đọc bảng.") }
    val summary = AdvancedTableOps.summarizeTable(sheet, args.str("groupByColumn"), args.str("valueColumn"))
      .getOrElse { return toolErr(it.message ?: "Lỗi thống kê bảng.") }
    val text = buildString {
      appendLine("Thống kê `${sheet.fileName}`: **${summary.totalRows}** dòng, **${summary.columnCount}** cột.")
      summary.numericStats?.let { st ->
        appendLine("• Cột `${st.valueColumn}`: hợp lệ=${st.numericCount}, bỏ qua=${st.skippedCount}")
        appendLine("  Tổng: **${AdvancedTableOps.formatBigDecimal(st.sum)}** | TB: **${AdvancedTableOps.formatBigDecimal(st.avg)}** | Min: ${AdvancedTableOps.formatBigDecimal(st.min)} | Max: ${AdvancedTableOps.formatBigDecimal(st.max)}")
      }
      if (summary.groups.isNotEmpty()) {
        appendLine("• Phân nhóm (tối đa 15 nhóm):")
        summary.groups.take(15).forEach { g ->
          val sumPart = g.sum?.let { " | Tổng: ${AdvancedTableOps.formatBigDecimal(it)}" }.orEmpty()
          appendLine("  - ${g.groupKey}: ${g.rowCount} dòng$sumPart")
        }
      }
    }.trimEnd()
    return ToolExecutionResult(text, "Thống kê ${summary.totalRows} dòng", text)
  }

  fun runMapColumns(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    val colMap = args["columnMap"]?.let { el ->
      runCatching { el.jsonObject.entries.associate { (k, v) -> k to v.jsonPrimitive.content } }.getOrDefault(emptyMap())
    }.orEmpty()
    if (fileId.isEmpty() || colMap.isEmpty()) return toolErr("Thiếu fileId hoặc columnMap.")
    if (!approved) {
      val preview = colMap.entries.joinToString("\n") { (k, v) -> "- `$k` → `$v`" }
      return ToolExecutionResult(
        outputForModel = "Chưa đổi tên cột. Đang chờ người dùng xác nhận trên thẻ duyệt.",
        previewForUi = "Chờ duyệt chuẩn hóa ${colMap.size} cột",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Chuẩn hóa cột bảng $fileId",
          summary = "Sẽ tạo tệp CSV mới với ánh xạ cột:\n$preview",
          payloadJson = call.argumentsJson,
          affectedCount = colMap.size,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }
    val sheet = loadSheet(accountId, conversationId, fileId).getOrElse { return toolErr(it.message ?: "Lỗi đọc bảng.") }
    val (newHeaders, newRows) = AdvancedTableOps.applyColumnMapping(sheet, colMap)
    val outputName = args.str("outputName")?.takeIf { it.isNotBlank() } ?: "chuan_hoa_${sheet.fileName.substringBeforeLast('.')}.csv"
    val matrix = newRows.map { r -> newHeaders.map { h -> r[h].orEmpty() } }
    val saved = workspace.writeVersionedFile(
      accountId,
      conversationId,
      outputName,
      "csv",
      WorkspaceFilePolicy.encodeCsvWithBom(newHeaders, matrix),
    ).getOrElse { return toolErr("Không lưu được tệp kết quả: ${it.message}") }
    val artifact = AiArtifact(
      id = safeId("map_${System.nanoTime()}"),
      kind = "file",
      title = saved.fileName,
      content = "Đã chuẩn hóa ${colMap.size} cột (${newRows.size} dòng)",
      fileName = saved.fileName,
      filePath = saved.absolutePath,
      mimeType = "text/csv",
      sizeBytes = saved.sizeBytes,
    )
    return ToolExecutionResult(
      "Đã chuẩn hóa cột thành `${saved.fileName}` (fileId=`${saved.fileId}`): ${newHeaders.joinToString(", ")}.",
      "Chuẩn hóa -> ${saved.fileName}",
      artifacts = listOf(artifact),
    )
  }
}
