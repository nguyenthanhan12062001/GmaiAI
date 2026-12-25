package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.EmailValidator
import com.nexo.mailai.core.common.UntrustedTagWrapper
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.MailMergeDao
import com.nexo.mailai.core.database.MailMergeJobEntity
import com.nexo.mailai.core.database.MailMergeRowEntity
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.ComposeDraft
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.feature.compose.api.ComposeRepository
import com.nexo.mailai.feature.thread.api.ThreadRepository
import kotlinx.coroutines.delay
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Workspace file management (create/read/zip/unzip/save_attachment/delete)
 * and safe Tabular + Bulk Mail Merge tools with Room per-row crash recovery.
 */
@Singleton
class TableAndMergeTools @Inject constructor(
  private val workspace: WorkspaceFileManager,
  private val mailMergeDao: MailMergeDao,
  private val accountDao: AccountDao,
  private val composeRepository: ComposeRepository,
  private val threadRepository: ThreadRepository,
  private val json: Json,
) {

  fun schemas(): List<ToolSchema> = listOf(
    ToolSchema(
      name = "list_files",
      description = "List files stored in the current conversation workspace (name, size, type).",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {})
      },
    ),
    ToolSchema(
      name = "read_file",
      description = "Read text slice from a workspace file by fileId/fileName with offset & limit.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("fileId", buildJsonObject { put("type", "string") })
          put("offset", buildJsonObject { put("type", "integer"); put("description", "Char offset, default 0.") })
          put("limit", buildJsonObject { put("type", "integer"); put("description", "Max chars, default 6000.") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("fileId")) })
      },
    ),
    ToolSchema(
      name = "create_file",
      description = "Create a real downloadable file (TXT/MD/CSV/JSON/HTML/XLSX/PDF) and attach a card in chat.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("name", buildJsonObject { put("type", "string") })
          put("format", buildJsonObject { put("type", "string"); put("description", "txt|md|csv|json|html|xlsx|pdf") })
          put("content", buildJsonObject { put("type", "string"); put("description", "Text content for TXT/MD/CSV/JSON/HTML/PDF.") })
          put("sheets", buildJsonObject {
            put("type", "array")
            put("description", "Optional structured sheets [{name, headers[], rows[][]}] for XLSX/CSV.")
            put("items", buildJsonObject {
              put("type", "object")
              put("properties", buildJsonObject {
                put("name", buildJsonObject { put("type", "string") })
                put("headers", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
                put("rows", buildJsonObject {
                  put("type", "array")
                  put("items", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
                })
              })
            })
          })
        })
        put("required", buildJsonArray { add(JsonPrimitive("name")) })
      },
    ),
    ToolSchema(
      name = "unzip_file",
      description = "Safely extract a non-password ZIP file in workspace (blocks ../ traversal).",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("fileId", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("fileId")) })
      },
    ),
    ToolSchema(
      name = "zip_files",
      description = "Compress workspace files into a single ZIP artifact.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("fileIds", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
          put("outputName", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("fileIds")) })
      },
    ),
    ToolSchema(
      name = "save_attachment",
      description = "Download an email attachment into the conversation workspace so it can be inspected/unzipped.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("messageId", buildJsonObject { put("type", "string") })
          put("attachmentId", buildJsonObject { put("type", "string") })
          put("fileName", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("messageId")); add(JsonPrimitive("attachmentId")) })
      },
    ),
    ToolSchema(
      name = "delete_file",
      description = "Delete a file from the conversation workspace (requires approval).",
      tier = ActionTier.SENSITIVE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("fileId", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("fileId")) })
      },
    ),
    ToolSchema(
      name = "inspect_table",
      description = "Inspect CSV/XLSX columns, row count, and masked sample rows without leaking full PII.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("fileId", buildJsonObject { put("type", "string") })
          put("sampleRows", buildJsonObject { put("type", "integer"); put("description", "Default 3, max 5.") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("fileId")) })
      },
    ),
    ToolSchema(
      name = "merge_tables",
      description = "Merge multiple CSV/XLSX files in workspace into one clean CSV with optional column mapping.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("fileIds", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
          put("outputName", buildJsonObject { put("type", "string") })
          put("columnMap", buildJsonObject { put("type", "object"); put("description", "Optional {sourceCol: standardCol}") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("fileIds")) })
      },
    ),
    ToolSchema(
      name = "validate_recipients",
      description = "Validate recipient emails & required fields in a CSV/XLSX file, filtering duplicates/invalid rows.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("fileId", buildJsonObject { put("type", "string") })
          put("emailColumn", buildJsonObject { put("type", "string") })
          put("requiredFields", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
        })
        put("required", buildJsonArray { add(JsonPrimitive("fileId")) })
      },
    ),
    ToolSchema(
      name = "mail_merge_preview",
      description = "Create a Room-persisted mail merge job preview with {{placeholder}} rendering and validation stats.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("fileId", buildJsonObject { put("type", "string") })
          put("subjectTemplate", buildJsonObject { put("type", "string") })
          put("bodyTemplate", buildJsonObject { put("type", "string") })
          put("emailColumn", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray {
          add(JsonPrimitive("fileId"))
          add(JsonPrimitive("subjectTemplate"))
          add(JsonPrimitive("bodyTemplate"))
        })
      },
    ),
    ToolSchema(
      name = "mail_merge_test",
      description = "Send up to 3 sample rendered mail-merge emails to the user's own Gmail address (approval required).",
      tier = ActionTier.SENSITIVE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("jobId", buildJsonObject { put("type", "string") })
          put("sampleCount", buildJsonObject { put("type", "integer"); put("description", "1..3, default 1.") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("jobId")) })
      },
    ),
    ToolSchema(
      name = "mail_merge_send",
      description = "Send approved mail merge individually per recipient with crash-safe Room checkpointing (MANDATORY approval).",
      tier = ActionTier.SENSITIVE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("jobId", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("jobId")) })
      },
    ),
    ToolSchema(
      name = "mail_merge_status",
      description = "Check mail merge job progress, failures, or export CSV report.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("jobId", buildJsonObject { put("type", "string") })
          put("exportCsv", buildJsonObject { put("type", "boolean") })
        })
      },
    ),
  )

  fun friendlyTitle(toolName: String, argsJson: String): String? {
    val obj = runCatching { json.parseToJsonElement(argsJson).jsonObject }.getOrNull()
    return when (toolName) {
      "list_files" -> "Liệt kê tệp trong phiên chat"
      "read_file" -> "Đọc tệp ${obj?.str("fileId").orEmpty().take(28)}"
      "create_file" -> "Tạo tệp ${obj?.str("name").orEmpty().take(28)}"
      "unzip_file" -> "Giải nén ${obj?.str("fileId").orEmpty().take(28)}"
      "zip_files" -> "Nén tệp thành ZIP"
      "save_attachment" -> "Lưu đính kèm ${obj?.str("fileName").orEmpty().take(28)}"
      "delete_file" -> "Chờ duyệt xóa tệp ${obj?.str("fileId").orEmpty().take(28)}"
      "inspect_table" -> "Kiểm tra cấu trúc bảng ${obj?.str("fileId").orEmpty().take(24)}"
      "merge_tables" -> "Gộp nhiều bảng dữ liệu"
      "validate_recipients" -> "Kiểm tra danh sách email người nhận"
      "mail_merge_preview" -> "Xem trước chiến dịch gửi theo mẫu"
      "mail_merge_test" -> "Chờ duyệt gửi thử mail mẫu cho chính bạn"
      "mail_merge_send" -> "Chờ duyệt gửi hàng loạt theo mẫu"
      "mail_merge_status" -> "Xem tiến độ gửi mail theo mẫu"
      else -> null
    }
  }

  suspend fun execute(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
    hasGmailAccount: Boolean,
  ): ToolExecutionResult? = when (call.name) {
    "list_files" -> runListFiles(accountId, conversationId)
    "read_file" -> runReadFile(accountId, conversationId, args)
    "create_file" -> runCreateFile(accountId, conversationId, args)
    "unzip_file" -> runUnzipFile(accountId, conversationId, args)
    "zip_files" -> runZipFiles(accountId, conversationId, args)
    "save_attachment" -> if (!hasGmailAccount) gmailRequired() else runSaveAttachment(accountId, conversationId, args)
    "delete_file" -> runDeleteFile(accountId, conversationId, call, args, approved)
    "inspect_table" -> runInspectTable(accountId, conversationId, args)
    "merge_tables" -> runMergeTables(accountId, conversationId, args)
    "validate_recipients" -> runValidateRecipients(accountId, conversationId, args)
    "mail_merge_preview" -> runMailMergePreview(accountId, conversationId, args)
    "mail_merge_test" -> if (!hasGmailAccount) gmailRequired() else runMailMergeTest(accountId, conversationId, call, args, approved)
    "mail_merge_send" -> if (!hasGmailAccount) gmailRequired() else runMailMergeSend(accountId, conversationId, call, args, approved)
    "mail_merge_status" -> runMailMergeStatus(accountId, conversationId, args)
    else -> null
  }

  private fun runListFiles(accountId: String, conversationId: String): ToolExecutionResult {
    val files = workspace.listFiles(accountId, conversationId)
    if (files.isEmpty()) {
      return ToolExecutionResult("Thư mục làm việc hiện chưa có tệp nào.", "0 tệp")
    }
    val text = files.joinToString("\n") { f ->
      "- fileId=`${f.fileId}` | ${f.fileName} | ${workspace.formatBytes(f.sizeBytes)} | ${f.mimeType}"
    }
    return ToolExecutionResult(text, "Có ${files.size} tệp", text)
  }

  private fun runReadFile(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    if (fileId.isEmpty()) return err("Thiếu fileId.")
    val file = workspace.resolveFile(accountId, conversationId, fileId)
      ?: return err("Không tìm thấy tệp '$fileId' trong thư mục làm việc.")
    val offset = (args["offset"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0)
    val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 6_000).coerceIn(200, 12_000)

    val ext = file.extension.lowercase()
    val rawText = when (ext) {
      "xlsx" -> {
        TabularDataCodec.readAllSheets(file).getOrElse { return err("Lỗi đọc XLSX: ${it.message}") }
          .joinToString("\n\n") { s ->
            buildString {
              appendLine("=== Sheet: ${s.sheetName} (${s.rows.size} dòng) ===")
              appendLine(s.headers.joinToString(" | "))
              s.rows.take(80).forEach { r ->
                appendLine(s.headers.joinToString(" | ") { h -> r[h].orEmpty() })
              }
            }
          }
      }
      "pdf", "docx" -> AttachmentTextExtractor.extract(file.name, file.readBytes())
      else -> runCatching { file.readText(Charsets.UTF_8) }.getOrElse { return err("Không đọc được tệp: ${it.message}") }
    }
    val safeOffset = offset.coerceAtMost(rawText.length)
    val end = (safeOffset + limit).coerceAtMost(rawText.length)
    val slice = rawText.substring(safeOffset, end)
    val header = "[Tệp: ${file.name} | Hiển thị ký tự $safeOffset..$end / ${rawText.length}]"
    val body = UntrustedTagWrapper.wrap("untrusted_email", "$header\n$slice")
    return ToolExecutionResult(body, "Đã đọc ${slice.length} ký tự từ ${file.name}", body)
  }

  private fun runCreateFile(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val name = args.str("name").orEmpty().trim()
    if (name.isEmpty()) return err("Thiếu tên tệp (name).")
    val format = args.str("format")
    val content = args.str("content")
    val sheets = parseSheetsArg(args)
    return workspace.createFile(accountId, conversationId, name, format, content, sheets).fold(
      onSuccess = { (info, artifact) ->
        val out = "Đã tạo tệp `${info.fileName}` (fileId=`${info.fileId}`, dung lượng ${workspace.formatBytes(info.sizeBytes)}). Thẻ mở/tải/gửi đã gắn trong chat."
        ToolExecutionResult(out, "Đã tạo ${info.fileName}", artifacts = listOf(artifact))
      },
      onFailure = { err("Tạo tệp thất bại: ${it.message}") },
    )
  }

  private fun runUnzipFile(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    if (fileId.isEmpty()) return err("Thiếu fileId của tệp ZIP.")
    return workspace.unzipFile(accountId, conversationId, fileId).fold(
      onSuccess = { files ->
        if (files.isEmpty()) return ToolExecutionResult("Tệp ZIP không chứa tệp nào.", "ZIP rỗng")
        val listing = files.joinToString("\n") { f ->
          "- fileId=`${f.fileId}` | ${f.fileName} (${workspace.formatBytes(f.sizeBytes)})"
        }
        ToolExecutionResult("Đã giải nén ${files.size} tệp an toàn:\n$listing", "Đã giải nén ${files.size} tệp", listing)
      },
      onFailure = { err("Giải nén thất bại: ${it.message}") },
    )
  }

  private fun runZipFiles(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileIds = args["fileIds"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
    val outputName = args.str("outputName")?.takeIf { it.isNotBlank() } ?: "mailai_archive.zip"
    if (fileIds.isEmpty()) return err("Thiếu danh sách fileIds để nén.")
    return workspace.zipFiles(accountId, conversationId, fileIds, outputName).fold(
      onSuccess = { (info, artifact) ->
        ToolExecutionResult(
          "Đã nén ${fileIds.size} tệp thành `${info.fileName}` (${workspace.formatBytes(info.sizeBytes)}).",
          "Đã tạo ${info.fileName}",
          artifacts = listOf(artifact),
        )
      },
      onFailure = { err("Nén ZIP thất bại: ${it.message}") },
    )
  }

  private suspend fun runSaveAttachment(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val messageId = args.str("messageId").orEmpty().trim()
    val attachmentId = args.str("attachmentId").orEmpty().trim()
    val fileName = args.str("fileName").orEmpty().ifBlank { "dinh_kem.bin" }
    if (messageId.isEmpty() || attachmentId.isEmpty()) return err("Thiếu messageId hoặc attachmentId.")
    val bytes = threadRepository.downloadAttachment(accountId, messageId, attachmentId).getOrElse {
      return err("Không tải được đính kèm từ Gmail: ${it.message}")
    }
    val ext = fileName.substringAfterLast('.', "").lowercase().takeIf { it.isNotBlank() }
    return workspace.writeVersionedFile(accountId, conversationId, fileName, ext, bytes).fold(
      onSuccess = { info ->
        val artifact = AiArtifact(
          id = safeId("att_${System.nanoTime()}"),
          kind = "file",
          title = info.fileName,
          content = "Đã lưu từ email (${workspace.formatBytes(info.sizeBytes)})",
          fileName = info.fileName,
          filePath = info.absolutePath,
          mimeType = info.mimeType,
          sizeBytes = info.sizeBytes,
        )
        ToolExecutionResult(
          "Đã lưu đính kèm thành `${info.fileName}` (fileId=`${info.fileId}`, ${workspace.formatBytes(info.sizeBytes)}).",
          "Đã lưu ${info.fileName}",
          artifacts = listOf(artifact),
        )
      },
      onFailure = { err("Không lưu được tệp vào phiên làm việc: ${it.message}") },
    )
  }

  private fun runDeleteFile(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    if (fileId.isEmpty()) return err("Thiếu fileId.")
    if (!approved) {
      return ToolExecutionResult(
        outputForModel = "Chưa xóa tệp. Đang chờ người dùng xác nhận trên thẻ duyệt.",
        previewForUi = "Chờ duyệt xóa tệp $fileId",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Xóa tệp khỏi phiên chat",
          summary = "Tệp: $fileId",
          payloadJson = call.argumentsJson,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }
    val ok = workspace.deleteFile(accountId, conversationId, fileId)
    return if (ok) ToolExecutionResult("Đã xóa tệp `$fileId`.", "Đã xóa $fileId")
    else err("Không tìm thấy hoặc không xóa được tệp `$fileId`.")
  }

  private fun runInspectTable(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    if (fileId.isEmpty()) return err("Thiếu fileId.")
    val file = workspace.resolveFile(accountId, conversationId, fileId)
      ?: return err("Không tìm thấy tệp `$fileId`.")
    val sampleCount = (args["sampleRows"]?.jsonPrimitive?.intOrNull ?: 3).coerceIn(1, 5)
    val sheets = TabularDataCodec.readAllSheets(file).getOrElse { return err("Không đọc được bảng: ${it.message}") }
    if (sheets.isEmpty()) return err("Bảng trống hoặc không đọc được sheet.")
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

  private fun runMergeTables(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileIds = args["fileIds"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
    if (fileIds.isEmpty()) return err("Thiếu fileIds.")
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
        ?: return err("Không tìm thấy tệp `$fid` để gộp.")
      val sheets = TabularDataCodec.readAllSheets(f).getOrElse { return err("Lỗi đọc `${f.name}`: ${it.message}") }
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
    if (mergedRows.isEmpty()) return err("Không có dòng dữ liệu nào trong các tệp đã chọn.")
    allHeaders += "_nguon_tep"
    val finalHeaders = allHeaders.toList()
    val matrix = mergedRows.map { r -> finalHeaders.map { h -> r[h].orEmpty() } }
    val bytes = WorkspaceFilePolicy.encodeCsvWithBom(finalHeaders, matrix)
    val saved = workspace.writeVersionedFile(accountId, conversationId, outputName, "csv", bytes).getOrElse {
      return err("Không lưu được bảng gộp: ${it.message}")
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

  private fun runValidateRecipients(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    if (fileId.isEmpty()) return err("Thiếu fileId.")
    val file = workspace.resolveFile(accountId, conversationId, fileId)
      ?: return err("Không tìm thấy tệp `$fileId`.")
    val sheet = TabularDataCodec.readAllSheets(file).getOrElse { return err("Lỗi đọc bảng: ${it.message}") }
      .firstOrNull() ?: return err("Bảng trống.")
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

  private suspend fun runMailMergePreview(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    val subjTpl = args.str("subjectTemplate").orEmpty().trim()
    val bodyTpl = args.str("bodyTemplate").orEmpty()
    if (fileId.isEmpty() || subjTpl.isEmpty() || bodyTpl.isEmpty()) {
      return err("Thiếu fileId, subjectTemplate hoặc bodyTemplate.")
    }
    val file = workspace.resolveFile(accountId, conversationId, fileId)
      ?: return err("Không tìm thấy tệp `$fileId`.")
    val sheet = TabularDataCodec.readAllSheets(file).getOrElse { return err("Lỗi đọc bảng: ${it.message}") }
      .firstOrNull() ?: return err("Bảng trống.")

    val report = TabularDataCodec.validateRecipients(sheet.headers, sheet.rows, args.str("emailColumn"))
    if (report.validRows.isEmpty()) {
      return err("Không có người nhận hợp lệ nào trong `${file.name}` (${report.invalidReasons.size} dòng bị loại).")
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

  private suspend fun runMailMergeTest(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val jobId = args.str("jobId").orEmpty().trim()
    if (jobId.isEmpty()) return err("Thiếu jobId.")
    val job = mailMergeDao.getJob(jobId) ?: return err("Không tìm thấy chiến dịch `$jobId`.")
    val ownEmail = accountDao.getAccounts().firstOrNull { it.accountId == accountId }?.email
      ?.takeIf { EmailValidator.isValid(it) }
      ?: return err("Không xác định được email tài khoản để gửi thử.")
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

  private suspend fun runMailMergeSend(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val jobId = args.str("jobId").orEmpty().trim()
    if (jobId.isEmpty()) return err("Thiếu jobId.")
    val job = mailMergeDao.getJob(jobId) ?: return err("Không tìm thấy chiến dịch `$jobId`.")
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
      if (mailMergeDao.claimRowForSending(row.id) == 0) continue
      val map = runCatching { json.decodeFromString<Map<String, String>>(row.rowDataJson) }.getOrDefault(emptyMap())
      val (subj, _) = TabularDataCodec.renderTemplate(job.subjectTemplate, map)
      val (body, _) = TabularDataCodec.renderTemplate(job.bodyTemplate, map)
      val res = composeRepository.sendEmail(
        ComposeDraft(
          accountId = accountId,
          to = row.recipientEmail,
          subject = subj,
          body = body,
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
      stopReason != null -> "paused"
      failed == 0 -> "completed"
      else -> "completed"
    }
    mailMergeDao.updateJobProgress(jobId, finalStatus, sent, failed, stopReason, System.currentTimeMillis())
    val out = buildString {
      append("Kết quả chiến dịch `$jobId` ($finalStatus): Đã gửi **$sent/${job.totalCount}**, Lỗi **$failed**.")
      if (stopReason != null) append(" $stopReason")
    }
    return ToolExecutionResult(out, "Đã gửi $sent/${job.totalCount} thư")
  }

  private suspend fun runMailMergeStatus(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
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

  private fun parseSheetsArg(args: JsonObject): List<XlsxSheetInput> {
    val arr = args["sheets"]?.jsonArray ?: return emptyList()
    return arr.mapIndexedNotNull { idx, el ->
      val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapIndexedNotNull null
      val sName = obj.str("name")?.takeIf { it.isNotBlank() } ?: "Sheet${idx + 1}"
      val headers = obj["headers"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
      val rows = obj["rows"]?.jsonArray?.map { rowEl ->
        rowEl.jsonArray.map { cell -> cell.jsonPrimitive.contentOrNull.orEmpty() }
      }.orEmpty()
      XlsxSheetInput(sName, headers, rows)
    }
  }

  private fun gmailRequired() = err("Cần kết nối tài khoản Gmail để sử dụng tính năng này.")
  private fun err(msg: String) = ToolExecutionResult(msg, msg, isError = true)
  private fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }
}
