package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.ActionTier
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Tool JSON schemas and Vietnamese display titles for workspace files, tabular ops, and mail merge.
 */
internal object TableAndMergeSchemas {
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
      description = "Create a real downloadable file (TXT/MD/CSV/JSON/HTML/XLSX/DOCX/PDF) and attach a card in chat.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("name", buildJsonObject { put("type", "string") })
          put("format", buildJsonObject { put("type", "string"); put("description", "txt|md|csv|json|html|xlsx|docx|pdf") })
          put("content", buildJsonObject { put("type", "string"); put("description", "Text/Markdown content for TXT/MD/CSV/JSON/HTML/DOCX/PDF.") })
          put("sheets", buildJsonObject {
            put("type", "array")
            put("description", "Optional structured sheets [{name, headers[], rows[][]}] for XLSX/CSV/DOCX tables.")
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
    ToolSchema(
      name = "read_table",
      description = "Read paginated rows from a CSV/XLSX table in workspace.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("fileId", buildJsonObject { put("type", "string") })
          put("sheetName", buildJsonObject { put("type", "string") })
          put("offset", buildJsonObject { put("type", "integer"); put("description", "Row offset, default 0.") })
          put("limit", buildJsonObject { put("type", "integer"); put("description", "Max rows (1..200, default 30).") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("fileId")) })
      },
    ),
    ToolSchema(
      name = "filter_rows",
      description = "Filter rows of a CSV/XLSX table by condition and save filtered result to a new CSV.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("fileId", buildJsonObject { put("type", "string") })
          put("column", buildJsonObject { put("type", "string") })
          put("op", buildJsonObject { put("type", "string"); put("description", "equals|not_equals|contains|not_contains|starts_with|ends_with|gt|gte|lt|lte|empty|not_empty") })
          put("value", buildJsonObject { put("type", "string") })
          put("outputName", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("fileId")); add(JsonPrimitive("column")); add(JsonPrimitive("op")) })
      },
    ),
    ToolSchema(
      name = "dedupe_rows",
      description = "Remove duplicate rows by key column from CSV/XLSX and save clean CSV.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("fileId", buildJsonObject { put("type", "string") })
          put("keyColumn", buildJsonObject { put("type", "string") })
          put("keep", buildJsonObject { put("type", "string"); put("description", "first|last (default first).") })
          put("outputName", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("fileId")); add(JsonPrimitive("keyColumn")) })
      },
    ),
    ToolSchema(
      name = "summarize_table",
      description = "Compute exact BigDecimal count/sum/avg/min/max and optional group-by totals on CSV/XLSX.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("fileId", buildJsonObject { put("type", "string") })
          put("groupByColumn", buildJsonObject { put("type", "string") })
          put("valueColumn", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("fileId")) })
      },
    ),
    ToolSchema(
      name = "map_columns",
      description = "Rename/standardize columns in a CSV/XLSX table into a new CSV (requires approval).",
      tier = ActionTier.SENSITIVE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("fileId", buildJsonObject { put("type", "string") })
          put("columnMap", buildJsonObject { put("type", "object"); put("description", "{oldColumn: newColumn}") })
          put("outputName", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("fileId")); add(JsonPrimitive("columnMap")) })
      },
    ),
    ToolSchema(
      name = "mail_merge_pause",
      description = "Pause a running or preview mail merge job so it stops cleanly before the next recipient.",
      tier = ActionTier.LIGHT_WRITE,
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
      name = "mail_merge_resume",
      description = "Resume a paused mail merge job (MANDATORY approval card before sending remaining rows).",
      tier = ActionTier.SENSITIVE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("jobId", buildJsonObject { put("type", "string") })
          put("retryFailed", buildJsonObject { put("type", "boolean"); put("description", "Re-queue failed rows before resuming.") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("jobId")) })
      },
    ),
    ToolSchema(
      name = "mail_merge_cancel",
      description = "Cancel a mail merge job and mark remaining pending rows as cancelled.",
      tier = ActionTier.LIGHT_WRITE,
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
      name = "check_bounces",
      description = "Search Gmail for mailer-daemon/postmaster bounce notices matching recipients of a mail merge job.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("jobId", buildJsonObject { put("type", "string") })
          put("days", buildJsonObject { put("type", "integer"); put("description", "Lookback days, default 30.") })
        })
      },
    ),
    ToolSchema(
      name = "check_replies",
      description = "Check Gmail for replies from recipients of a mail merge job after sending.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("jobId", buildJsonObject { put("type", "string") })
          put("maxCheck", buildJsonObject { put("type", "integer"); put("description", "Max recipients to check (1..20, default 10).") })
        })
      },
    ),
    ToolSchema(
      name = "export_report",
      description = "Export a mail merge job report as CSV (UTF-8 BOM) or XLSX artifact.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("jobId", buildJsonObject { put("type", "string") })
          put("format", buildJsonObject { put("type", "string"); put("description", "csv|xlsx (default csv).") })
        })
      },
    ),
    ToolSchema(
      name = "match_attachments",
      description = "Match workspace files to each recipient row of a mail merge job by customer code, email prefix, or matchColumn (requires approval).",
      tier = ActionTier.SENSITIVE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("jobId", buildJsonObject { put("type", "string") })
          put("matchColumn", buildJsonObject { put("type", "string"); put("description", "Optional row column (e.g. ma_kh, id) whose value appears in file name.") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("jobId")) })
      },
    ),
  )

  fun friendlyTitle(toolName: String, argsJson: String, json: Json): String? {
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
      "read_table" -> "Đọc bảng ${obj?.str("fileId").orEmpty().take(24)}"
      "filter_rows" -> "Lọc dòng bảng theo điều kiện"
      "dedupe_rows" -> "Loại bỏ dòng trùng lặp"
      "summarize_table" -> "Thống kê số liệu bảng"
      "map_columns" -> "Chờ duyệt chuẩn hóa cột bảng"
      "validate_recipients" -> "Kiểm tra danh sách email người nhận"
      "mail_merge_preview" -> "Xem trước chiến dịch gửi theo mẫu"
      "mail_merge_test" -> "Chờ duyệt gửi thử mail mẫu cho chính bạn"
      "mail_merge_send" -> "Chờ duyệt gửi hàng loạt theo mẫu"
      "mail_merge_status" -> "Xem tiến độ gửi mail theo mẫu"
      "mail_merge_pause" -> "Tạm dừng chiến dịch gửi mail"
      "mail_merge_resume" -> "Chờ duyệt tiếp tục gửi mail hàng loạt"
      "mail_merge_cancel" -> "Hủy chiến dịch gửi mail"
      "check_bounces" -> "Kiểm tra email bị trả lại (bounce)"
      "check_replies" -> "Kiểm tra phản hồi từ người nhận"
      "export_report" -> "Xuất báo cáo chiến dịch gửi mail"
      "match_attachments" -> "Chờ duyệt ghép tệp đính kèm theo từng khách"
      else -> null
    }
  }

  internal fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }
}
