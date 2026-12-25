package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.ActionTier
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal object GmailWorkflowSchemas {
  fun schemas(): List<ToolSchema> = listOf(
    ToolSchema(
      name = "commitment_scan",
      description = "Scan sent & inbox threads for commitments/promises, auto-close replied items, and list open ledger.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("scanMail", buildJsonObject { put("type", "boolean"); put("description", "Refresh from recent sent/inbox threads (default true).") })
          put("limit", buildJsonObject { put("type", "integer"); put("description", "Max threads per folder (default 8).") })
        })
      },
    ),
    ToolSchema(
      name = "commitment_update",
      description = "Add a manual commitment/promise or mark an existing commitment id as done/dismissed.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("id", buildJsonObject { put("type", "string") })
          put("status", buildJsonObject { put("type", "string"); put("description", "open|done|dismissed") })
          put("title", buildJsonObject { put("type", "string") })
          put("counterparty", buildJsonObject { put("type", "string") })
          put("threadId", buildJsonObject { put("type", "string") })
          put("dueIso", buildJsonObject { put("type", "string") })
        })
      },
    ),
    ToolSchema(
      name = "morning_triage",
      description = "Build interactive morning triage cards for unread inbox threads (summary, priority, quick reply/archive).",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("limit", buildJsonObject { put("type", "integer"); put("description", "Max unread threads, default 6, max 10.") })
        })
      },
    ),
    ToolSchema(
      name = "expense_ledger",
      description = "Scan invoice/bill emails, persist local expense ledger, compute exact BigDecimal totals & optional CSV.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("scanMail", buildJsonObject { put("type", "boolean"); put("description", "Scan recent invoice emails (default true).") })
          put("exportCsv", buildJsonObject { put("type", "boolean"); put("description", "Generate downloadable CSV in workspace.") })
        })
      },
    ),
    ToolSchema(
      name = "propose_meeting_slots",
      description = "Create a reply draft proposing candidate meeting time slots plus a 1-tap Calendar card.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("to", buildJsonObject { put("type", "string") })
          put("subject", buildJsonObject { put("type", "string") })
          put("title", buildJsonObject { put("type", "string") })
          put("slots", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
          put("primaryStartIso", buildJsonObject { put("type", "string") })
          put("location", buildJsonObject { put("type", "string") })
          put("replyToThreadId", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("to")); add(JsonPrimitive("slots")) })
      },
    ),
    ToolSchema(
      name = "watch_thread_reply",
      description = "Watch a thread and notify at due time ONLY if the counterparty still has not replied.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("threadId", buildJsonObject { put("type", "string") })
          put("delayHours", buildJsonObject { put("type", "integer"); put("description", "Hours before checking reply, default 72.") })
          put("note", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("threadId")) })
      },
    ),
    ToolSchema(
      name = "sender_cleanup_report",
      description = "Rank top high-volume unread senders from Inbox/Promotions with List-Unsubscribe status for cleanup.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("limit", buildJsonObject { put("type", "integer"); put("description", "Top N senders, default 10.") })
        })
      },
    ),
    ToolSchema(
      name = "analyze_writing_style",
      description = "Extract user's personal writing style from sent emails and ask confirmation before saving to Memory.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("saveToMemory", buildJsonObject { put("type", "boolean"); put("description", "Request approval card to save style to Memory.") })
          put("customStyleSummary", buildJsonObject { put("type", "string"); put("description", "Edited style summary when user approves.") })
        })
      },
    ),
    ToolSchema(
      name = "index_attachments",
      description = "Extract & index text from recent Gmail email attachments (PDF/DOCX/XLSX/TXT) into local search table.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("query", buildJsonObject { put("type", "string"); put("description", "Gmail query, default has:attachment.") })
          put("maxThreads", buildJsonObject { put("type", "integer"); put("description", "1..15, default 8.") })
        })
      },
    ),
    ToolSchema(
      name = "search_attachments",
      description = "Full-text search inside locally indexed email attachments (auto-indexes latest attachments if empty).",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("query", buildJsonObject { put("type", "string") })
          put("autoIndexIfEmpty", buildJsonObject { put("type", "boolean") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("query")) })
      },
    ),
  )

  fun friendlyTitle(toolName: String, argsJson: String, json: Json): String? {
    val obj = runCatching { json.parseToJsonElement(argsJson).jsonObject }.getOrNull()
    val query = obj?.get("query")?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }.orEmpty()
    return when (toolName) {
      "commitment_scan" -> "Kiểm tra sổ cam kết & việc đang chờ"
      "commitment_update" -> "Cập nhật cam kết"
      "morning_triage" -> "Phân loại nhanh hộp thư cần xử lý"
      "expense_ledger" -> "Tổng hợp sổ chi tiêu & hóa đơn từ email"
      "propose_meeting_slots" -> "Soạn đề xuất khung giờ họp"
      "watch_thread_reply" -> "Theo dõi phản hồi chuỗi thư"
      "sender_cleanup_report" -> "Thống kê người gửi làm đầy hộp thư"
      "analyze_writing_style" -> "Phân tích văn phong từ thư đã gửi"
      "index_attachments" -> "Lập chỉ mục văn bản tệp đính kèm"
      "search_attachments" -> "Tìm trong tệp đính kèm: \"${query.take(24)}\""
      else -> null
    }
  }
}
