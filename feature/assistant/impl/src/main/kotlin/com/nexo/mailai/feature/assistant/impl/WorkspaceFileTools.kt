package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.UntrustedTagWrapper
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.feature.assistant.impl.TableAndMergeSchemas.str
import com.nexo.mailai.feature.thread.api.ThreadRepository
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Conversation workspace file tools: list, read, create, zip/unzip, save email attachment, and delete.
 */
internal class WorkspaceFileTools(
  private val workspace: WorkspaceFileManager,
  private val threadRepository: ThreadRepository,
) {
  fun runListFiles(accountId: String, conversationId: String): ToolExecutionResult {
    val files = workspace.listFiles(accountId, conversationId)
    if (files.isEmpty()) {
      return ToolExecutionResult("Thư mục làm việc hiện chưa có tệp nào.", "0 tệp")
    }
    val text = files.joinToString("\n") { f ->
      "- fileId=`${f.fileId}` | ${f.fileName} | ${workspace.formatBytes(f.sizeBytes)} | ${f.mimeType}"
    }
    return ToolExecutionResult(text, "Có ${files.size} tệp", text)
  }

  fun runReadFile(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    if (fileId.isEmpty()) return toolErr("Thiếu fileId.")
    val file = workspace.resolveFile(accountId, conversationId, fileId)
      ?: return toolErr("Không tìm thấy tệp '$fileId' trong thư mục làm việc.")
    val offset = (args["offset"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0)
    val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 6_000).coerceIn(200, 12_000)

    val ext = file.extension.lowercase()
    val rawText = when (ext) {
      "xlsx" -> {
        TabularDataCodec.readAllSheets(file).getOrElse { return toolErr("Lỗi đọc XLSX: ${it.message}") }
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
      else -> runCatching { file.readText(Charsets.UTF_8) }.getOrElse { return toolErr("Không đọc được tệp: ${it.message}") }
    }
    val safeOffset = offset.coerceAtMost(rawText.length)
    val end = (safeOffset + limit).coerceAtMost(rawText.length)
    val slice = rawText.substring(safeOffset, end)
    val header = "[Tệp: ${file.name} | Hiển thị ký tự $safeOffset..$end / ${rawText.length}]"
    val body = UntrustedTagWrapper.wrap("untrusted_email", "$header\n$slice")
    return ToolExecutionResult(body, "Đã đọc ${slice.length} ký tự từ ${file.name}", body)
  }

  fun runCreateFile(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val name = args.str("name").orEmpty().trim()
    if (name.isEmpty()) return toolErr("Thiếu tên tệp (name).")
    val format = args.str("format")
    val content = args.str("content")
    val sheets = parseSheetsArg(args)
    return workspace.createFile(accountId, conversationId, name, format, content, sheets).fold(
      onSuccess = { (info, artifact) ->
        val out = "Đã tạo tệp `${info.fileName}` (fileId=`${info.fileId}`, dung lượng ${workspace.formatBytes(info.sizeBytes)}). Thẻ mở/tải/gửi đã gắn trong chat."
        ToolExecutionResult(out, "Đã tạo ${info.fileName}", artifacts = listOf(artifact))
      },
      onFailure = { toolErr("Tạo tệp thất bại: ${it.message}") },
    )
  }

  fun runUnzipFile(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    if (fileId.isEmpty()) return toolErr("Thiếu fileId của tệp ZIP.")
    return workspace.unzipFile(accountId, conversationId, fileId).fold(
      onSuccess = { files ->
        if (files.isEmpty()) return ToolExecutionResult("Tệp ZIP không chứa tệp nào.", "ZIP rỗng")
        val listing = files.joinToString("\n") { f ->
          "- fileId=`${f.fileId}` | ${f.fileName} (${workspace.formatBytes(f.sizeBytes)})"
        }
        ToolExecutionResult("Đã giải nén ${files.size} tệp an toàn:\n$listing", "Đã giải nén ${files.size} tệp", listing)
      },
      onFailure = { toolErr("Giải nén thất bại: ${it.message}") },
    )
  }

  fun runZipFiles(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val fileIds = args["fileIds"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
    val outputName = args.str("outputName")?.takeIf { it.isNotBlank() } ?: "mailai_archive.zip"
    if (fileIds.isEmpty()) return toolErr("Thiếu danh sách fileIds để nén.")
    return workspace.zipFiles(accountId, conversationId, fileIds, outputName).fold(
      onSuccess = { (info, artifact) ->
        ToolExecutionResult(
          "Đã nén ${fileIds.size} tệp thành `${info.fileName}` (${workspace.formatBytes(info.sizeBytes)}).",
          "Đã tạo ${info.fileName}",
          artifacts = listOf(artifact),
        )
      },
      onFailure = { toolErr("Nén ZIP thất bại: ${it.message}") },
    )
  }

  suspend fun runSaveAttachment(accountId: String, conversationId: String, args: JsonObject): ToolExecutionResult {
    val messageId = args.str("messageId").orEmpty().trim()
    val attachmentId = args.str("attachmentId").orEmpty().trim()
    val fileName = args.str("fileName").orEmpty().ifBlank { "dinh_kem.bin" }
    if (messageId.isEmpty() || attachmentId.isEmpty()) return toolErr("Thiếu messageId hoặc attachmentId.")
    val bytes = threadRepository.downloadAttachment(accountId, messageId, attachmentId).getOrElse {
      return toolErr("Không tải được đính kèm từ Gmail: ${it.message}")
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
      onFailure = { toolErr("Không lưu được tệp vào phiên làm việc: ${it.message}") },
    )
  }

  fun runDeleteFile(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val fileId = args.str("fileId").orEmpty().trim()
    if (fileId.isEmpty()) return toolErr("Thiếu fileId.")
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
    else toolErr("Không tìm thấy hoặc không xóa được tệp `$fileId`.")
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
}

internal fun toolErr(msg: String) = ToolExecutionResult(msg, msg, isError = true)
internal fun gmailRequiredErr() = toolErr("Cần kết nối tài khoản Gmail để sử dụng tính năng này.")
