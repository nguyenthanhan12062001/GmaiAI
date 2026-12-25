package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.feature.assistant.impl.TableAndMergeSchemas.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Core tool JSON schemas and Vietnamese display titles for Gmail, Memory, and Web tools.
 */
internal object CoreToolSchemas {
  fun schemas(
    useMemory: Boolean,
    searchDepth: SearchDepth,
    hasGmailAccount: Boolean,
  ): List<ToolSchema> = buildList {
    add(ToolSearchTool.schema)
    if (hasGmailAccount) {
      add(
        ToolSchema(
          name = "search_emails",
          description = "Search Gmail using Gmail query syntax with pagination (returns nextPageToken when truncated).",
          tier = ActionTier.READ_ONLY,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("query", buildJsonObject { put("type", "string") })
              put("maxResults", buildJsonObject { put("type", "integer"); put("description", "1..30, default 15.") })
              put("pageToken", buildJsonObject { put("type", "string"); put("description", "Pagination token from previous search_emails.") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("query")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "get_inbox_summary",
          description = "List recent emails in a Gmail folder.",
          tier = ActionTier.READ_ONLY,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("folder", buildJsonObject {
                put("type", "string")
                put("description", "PRIMARY|PROMOTIONS|SOCIAL|STARRED|SENT|DRAFTS|SPAM|TRASH")
              })
              put("limit", buildJsonObject { put("type", "integer"); put("description", "Default 12.") })
            })
          },
        ),
      )
      add(
        ToolSchema(
          name = "read_thread",
          description = "Read thread messages, attachment IDs, Reply-To mismatch & unsubscribe flags.",
          tier = ActionTier.READ_ONLY,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("threadId", buildJsonObject { put("type", "string") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("threadId")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "list_labels",
          description = "List Gmail labels and unread counts.",
          tier = ActionTier.READ_ONLY,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {})
          },
        ),
      )
      add(
        ToolSchema(
          name = "apply_label",
          description = "Add labelId to threadIds.",
          tier = ActionTier.LIGHT_WRITE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("threadIds", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
              put("labelId", buildJsonObject { put("type", "string") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("threadIds")); add(JsonPrimitive("labelId")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "remove_label",
          description = "Remove labelId from threadIds.",
          tier = ActionTier.LIGHT_WRITE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("threadIds", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
              put("labelId", buildJsonObject { put("type", "string") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("threadIds")); add(JsonPrimitive("labelId")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "create_label",
          description = "Create a Gmail label.",
          tier = ActionTier.LIGHT_WRITE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("name", buildJsonObject { put("type", "string") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("name")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "read_attachment",
          description = "Extract text from attachment (TXT/CSV/JSON/MD/HTML/DOCX/XLSX/PDF).",
          tier = ActionTier.READ_ONLY,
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
      )
      add(
        ToolSchema(
          name = "batch_email_action",
          description = "Bulk action by Gmail query (always asks approval).",
          tier = ActionTier.SENSITIVE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("query", buildJsonObject { put("type", "string") })
              put("action", buildJsonObject { put("type", "string"); put("description", "archive|mark_read|mark_unread|star|trash|apply_label") })
              put("labelId", buildJsonObject { put("type", "string") })
              put("maxCount", buildJsonObject { put("type", "integer"); put("description", "Max 30, default 20.") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("query")); add(JsonPrimitive("action")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "contact_brief",
          description = "Summarize email history with a contact (up to 20 threads).",
          tier = ActionTier.READ_ONLY,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("contactQuery", buildJsonObject { put("type", "string") })
              put("maxThreads", buildJsonObject { put("type", "integer"); put("description", "1..20, default 12.") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("contactQuery")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "create_draft",
          description = "Create a Gmail draft (does not send).",
          tier = ActionTier.LIGHT_WRITE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("to", buildJsonObject { put("type", "string") })
              put("subject", buildJsonObject { put("type", "string") })
              put("body", buildJsonObject { put("type", "string") })
              put("replyToThreadId", buildJsonObject { put("type", "string") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("to")); add(JsonPrimitive("subject")); add(JsonPrimitive("body")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "set_thread_flags",
          description = "Update flags (mark_read|mark_unread|star|unstar|archive) for threadIds.",
          tier = ActionTier.LIGHT_WRITE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("threadIds", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
              put("action", buildJsonObject { put("type", "string") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("threadIds")); add(JsonPrimitive("action")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "send_email",
          description = "Send email (approval required).",
          tier = ActionTier.SENSITIVE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("to", buildJsonObject { put("type", "string") })
              put("subject", buildJsonObject { put("type", "string") })
              put("body", buildJsonObject { put("type", "string") })
              put("replyToThreadId", buildJsonObject { put("type", "string") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("to")); add(JsonPrimitive("subject")); add(JsonPrimitive("body")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "send_draft",
          description = "Send saved draft by draftId (approval required).",
          tier = ActionTier.SENSITIVE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("draftId", buildJsonObject { put("type", "string") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("draftId")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "trash_threads",
          description = "Move threads to Trash (approval required).",
          tier = ActionTier.SENSITIVE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("threadIds", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
            })
            put("required", buildJsonArray { add(JsonPrimitive("threadIds")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "template_list",
          description = "List saved reusable email reply templates.",
          tier = ActionTier.READ_ONLY,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {})
          },
        ),
      )
      add(
        ToolSchema(
          name = "template_save",
          description = "Save reusable email template (approval required).",
          tier = ActionTier.SENSITIVE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("name", buildJsonObject { put("type", "string") })
              put("body", buildJsonObject { put("type", "string") })
              put("shortcut", buildJsonObject { put("type", "string") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("name")); add(JsonPrimitive("body")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "rule_suggest",
          description = "Create auto-filter local inbox rule (approval required).",
          tier = ActionTier.SENSITIVE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("name", buildJsonObject { put("type", "string") })
              put("fromContains", buildJsonObject { put("type", "string") })
              put("subjectContains", buildJsonObject { put("type", "string") })
              put("action", buildJsonObject { put("type", "string"); put("description", "MARK_READ|STAR|ARCHIVE|APPLY_LABEL") })
              put("labelId", buildJsonObject { put("type", "string") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("name")); add(JsonPrimitive("action")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "unsubscribe_candidates",
          description = "Scan Promotions/recent mail for List-Unsubscribe newsletter senders.",
          tier = ActionTier.READ_ONLY,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("limit", buildJsonObject { put("type", "integer"); put("description", "Max threads to scan (default 12, max 20).") })
            })
          },
        ),
      )
    }
    if (useMemory) {
      add(
        ToolSchema(
          name = "remember",
          description = "Save/update user preference. Pass memory_id & previous_text when updating.",
          tier = ActionTier.LIGHT_WRITE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("content", buildJsonObject { put("type", "string") })
              put("category", buildJsonObject { put("type", "string"); put("description", "preference|contact|style|general") })
              put("folder", buildJsonObject { put("type", "string") })
              put("keywords", buildJsonObject { put("type", "string"); put("description", "Comma-separated trigger words.") })
              put("trigger_only", buildJsonObject { put("type", "boolean") })
              put("memory_id", buildJsonObject { put("type", "string") })
              put("previous_text", buildJsonObject { put("type", "string") })
              put("allow_similar", buildJsonObject { put("type", "boolean") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("content")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "recall",
          description = "Search saved memories by keyword, folder, or memory_id.",
          tier = ActionTier.READ_ONLY,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("query", buildJsonObject { put("type", "string") })
              put("memory_id", buildJsonObject { put("type", "string") })
              put("folder", buildJsonObject { put("type", "string") })
            })
          },
        ),
      )
    }
    if (searchDepth != SearchDepth.OFF) {
      add(
        ToolSchema(
          name = "web_search",
          description = "Search live web and extract BM25 passages from top pages.",
          tier = ActionTier.READ_ONLY,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("query", buildJsonObject { put("type", "string") })
              put("count", buildJsonObject { put("type", "integer") })
              put("provider", buildJsonObject { put("type", "string"); put("description", "auto|keyless|providerId") })
              put("engine", buildJsonObject { put("type", "string"); put("description", "auto|duckduckgo|bing|brave|google") })
              put("freshness", buildJsonObject { put("type", "string"); put("description", "day|week|month|year") })
              put("language", buildJsonObject { put("type", "string") })
              put("country", buildJsonObject { put("type", "string") })
              put("readCount", buildJsonObject { put("type", "integer"); put("description", "0..6, default 4.") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("query")) })
          },
        ),
      )
    }
    add(
      ToolSchema(
        name = "web_fetch",
        description = "Fetch full text of an http(s) URL (with JS fallback).",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("url", buildJsonObject { put("type", "string") })
            put("maxChars", buildJsonObject { put("type", "integer"); put("description", "Default 20000.") })
          })
          put("required", buildJsonArray { add(JsonPrimitive("url")) })
        },
      ),
    )
    add(
      ToolSchema(
        name = "browser_read",
        description = "Render JS/SPA page in background WebView when web_fetch is blocked.",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("url", buildJsonObject { put("type", "string") })
            put("maxChars", buildJsonObject { put("type", "integer"); put("description", "Default 20000.") })
          })
          put("required", buildJsonArray { add(JsonPrimitive("url")) })
        },
      ),
    )
  }

  fun friendlyTitle(toolName: String, argsJson: String, json: Json): String? {
    val obj = runCatching { json.parseToJsonElement(argsJson).jsonObject }.getOrNull()
    return when (toolName) {
      "search_emails" -> "Tìm thư: \"${obj?.str("query").orEmpty().take(36)}\""
      "get_inbox_summary" -> "Đọc tóm tắt hộp thư ${obj?.str("folder") ?: "PRIMARY"}"
      "read_thread" -> "Đọc chuỗi thư ${obj?.str("threadId").orEmpty().take(12)}"
      "list_labels" -> "Lấy danh sách nhãn"
      "apply_label" -> "Gắn nhãn ${obj?.str("labelId").orEmpty().take(24)}"
      "remove_label" -> "Gỡ nhãn ${obj?.str("labelId").orEmpty().take(24)}"
      "create_label" -> "Tạo nhãn \"${obj?.str("name").orEmpty().take(24)}\""
      "read_attachment" -> "Đọc tệp đính kèm ${obj?.str("fileName").orEmpty().take(28)}"
      "batch_email_action" -> "Chờ duyệt xử lý hàng loạt (${obj?.str("action").orEmpty()})"
      "contact_brief" -> "Tổng hợp hồ sơ liên hệ ${obj?.str("contactQuery").orEmpty().take(28)}"
      "create_draft" -> "Tạo bản nháp gửi ${obj?.str("to").orEmpty().take(30)}"
      "set_thread_flags" -> "Cập nhật trạng thái (${obj?.str("action").orEmpty()})"
      "send_email" -> "Chờ duyệt gửi thư tới ${obj?.str("to").orEmpty().take(30)}"
      "send_draft" -> "Chờ duyệt gửi bản nháp"
      "trash_threads" -> "Chờ duyệt chuyển vào Thùng rác"
      "remember" -> "Lưu ghi nhớ mới"
      "recall" -> "Tra cứu ghi nhớ"
      "consolidate_memories" -> "Gom nhóm ghi nhớ"
      "search_chats" -> "Tìm hội thoại cũ: \"${obj?.str("query").orEmpty().take(28)}\""
      "recent_chats" -> "Xem hội thoại gần đây"
      "read_chat_snippet" -> "Đọc trích đoạn hội thoại cũ"
      "todo_write" -> "Cập nhật danh sách công việc"
      "reminder_set" -> "Chờ duyệt đặt lời nhắc"
      "reminder_list" -> "Xem danh sách lời nhắc"
      "reminder_cancel" -> "Hủy lời nhắc"
      "web_search" -> "Tìm trên web: \"${obj?.str("query").orEmpty().take(36)}\""
      "web_fetch" -> "Đọc trang web: ${obj?.str("url").orEmpty().take(42)}"
      "browser_read" -> "Đọc trang JS: ${obj?.str("url").orEmpty().take(42)}"
      DeferredTools.TOOL_SEARCH_NAME -> "Nạp công cụ: ${obj?.str("query").orEmpty().take(32)}"
      "template_list" -> "Xem mẫu email đã lưu"
      "template_save" -> "Chờ duyệt lưu mẫu email"
      "rule_suggest" -> "Chờ duyệt tạo quy tắc lọc hộp thư"
      "unsubscribe_candidates" -> "Quét bản tin có thể hủy đăng ký"
      "calculate_stats" -> "Tính toán & thống kê số liệu"
      "ask_user" -> "Hỏi ý kiến người dùng"
      MailSkillRegistry.TOOL_NAME -> "Nạp hướng dẫn kỹ năng ${obj?.str("name").orEmpty().take(28)}"
      else -> null
    }
  }
}
