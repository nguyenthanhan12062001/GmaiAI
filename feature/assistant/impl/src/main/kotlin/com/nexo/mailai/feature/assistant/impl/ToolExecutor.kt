package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.common.UntrustedTagWrapper
import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.common.isGuestAccountId
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.EmailTemplateDao
import com.nexo.mailai.core.database.EmailTemplateEntity
import com.nexo.mailai.core.database.LocalRuleDao
import com.nexo.mailai.core.database.LocalRuleEntity
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.LocalRuleAction
import com.nexo.mailai.core.model.ChatHistoryMatch
import com.nexo.mailai.core.model.ChatMemoryReceipt
import com.nexo.mailai.core.model.ComposeDraft
import com.nexo.mailai.core.model.EmailCitation
import com.nexo.mailai.core.model.MailFolder
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.WebSourceReceipt
import com.nexo.mailai.feature.compose.api.ComposeRepository
import com.nexo.mailai.feature.inbox.api.MailRepository
import com.nexo.mailai.feature.thread.api.ThreadRepository
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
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

data class ToolExecutionResult(
  val outputForModel: String,
  val previewForUi: String,
  val fullOutput: String? = null,
  val isError: Boolean = false,
  val citations: List<EmailCitation> = emptyList(),
  val webSources: List<WebSourceReceipt> = emptyList(),
  val artifacts: List<AiArtifact> = emptyList(),
  val chatHistoryMatches: List<ChatHistoryMatch> = emptyList(),
  val memoryReceipts: List<ChatMemoryReceipt> = emptyList(),
  val todoUpdated: Boolean = false,
  val pendingAction: PendingAction? = null,
)

/**
 * 3-tier Gmail, Web Search/Reading, Cross-Chat Recall, Memory, Todo & Reminder tool registry
 * enforcing explicit user approval for sensitive actions.
 */
@Singleton
class ToolExecutor @Inject constructor(
  private val mailRepository: MailRepository,
  private val threadRepository: ThreadRepository,
  private val composeRepository: ComposeRepository,
  private val assistantRepository: AssistantRepositoryImpl,
  private val todoStore: TodoStore,
  private val reminderScheduler: ReminderScheduler,
  private val webTools: WebTools,
  private val emailTemplateDao: EmailTemplateDao,
  private val localRuleDao: LocalRuleDao,
  private val tableAndMergeTools: TableAndMergeTools,
  private val chartAndContextTools: ChartAndContextTools,
  private val gmailWorkflowTools: GmailWorkflowTools,
  private val json: Json,
) {

  fun toolSchemas(
    useMemory: Boolean,
    searchDepth: SearchDepth = SearchDepth.STANDARD,
    hasGmailAccount: Boolean = true,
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
    addAll(AssistantExtraTools.schemas(useMemory))
    addAll(tableAndMergeTools.schemas())
    addAll(chartAndContextTools.schemas(hasGmailAccount))
    if (hasGmailAccount) {
      addAll(gmailWorkflowTools.schemas())
    }
  }

  fun schemaFor(
    name: String,
    useMemory: Boolean,
    searchDepth: SearchDepth = SearchDepth.STANDARD,
    hasGmailAccount: Boolean = true,
  ): ToolSchema? = toolSchemas(useMemory, searchDepth, hasGmailAccount).firstOrNull { it.name == name }

  fun friendlyTitle(toolName: String, argsJson: String): String {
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
      else -> tableAndMergeTools.friendlyTitle(toolName, argsJson)
        ?: chartAndContextTools.friendlyTitle(toolName, argsJson)
        ?: gmailWorkflowTools.friendlyTitle(toolName, argsJson)
        ?: toolName
    }
  }

  /** Executes a tool call, checking [RecoveryLedger] for completed writes and gating sensitive calls. */
  internal suspend fun executeOrRequestApproval(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    approved: Boolean,
    useMemory: Boolean,
    ledger: RecoveryLedger = RecoveryLedger.EMPTY,
    searchDepth: SearchDepth = SearchDepth.STANDARD,
    searchBudget: SearchSourceBudget? = null,
    hasUntrustedEmailContext: Boolean = false,
    userProvidedUrls: Set<String> = emptySet(),
  ): ToolExecutionResult {
    if (!approved) {
      ledger.findCompleted(call.name, call.argumentsJson)?.let { prior ->
        return ToolExecutionResult(
          outputForModel = "Bỏ qua lặp lại (đã hoàn tất trước khi gián đoạn): $prior",
          previewForUi = "Đã thực hiện trước đó",
        )
      }
    }

    val args = runCatching { json.parseToJsonElement(call.argumentsJson).jsonObject }.getOrNull()
      ?: buildJsonObject {}

    val gmailGuestError = "Chưa đăng nhập Gmail. Hãy kết nối tài khoản Google ở tab Hộp thư hoặc biểu tượng tài khoản để dùng công cụ email."
    assistantRepository.recordStat("tool_calls_total")
    assistantRepository.recordStat("tool:${call.name}")
    if (call.name == "web_search") assistantRepository.recordStat("web_search_calls")

    return when (call.name) {
      DeferredTools.TOOL_SEARCH_NAME -> ToolSearchTool.execute(
        availableTools = toolSchemas(useMemory, searchDepth, hasGmailAccount = !isGuestAccountId(accountId)),
        args = args,
      )
      "search_emails" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runSearch(accountId, args)
      "get_inbox_summary" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runInboxSummary(accountId, args)
      "read_thread" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runReadThread(accountId, args)
      "list_labels" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runListLabels(accountId)
      "apply_label" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runApplyOrRemoveLabel(accountId, conversationId, call, args, add = true, approved = approved)
      "remove_label" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runApplyOrRemoveLabel(accountId, conversationId, call, args, add = false, approved = approved)
      "create_label" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runCreateLabel(accountId, args)
      "read_attachment" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runReadAttachment(accountId, args)
      "batch_email_action" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runBatchEmailAction(accountId, conversationId, call, args, approved)
      "contact_brief" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runContactBrief(accountId, args)
      "create_draft" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runCreateDraft(accountId, args)
      "set_thread_flags" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runSetFlags(accountId, conversationId, call, args, approved)
      "send_email" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runSendEmail(accountId, conversationId, call, args, approved)
      "send_draft" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runSendDraft(accountId, conversationId, call, args, approved)
      "trash_threads" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runTrashThreads(accountId, conversationId, call, args, approved)
      "template_list" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runTemplateList(accountId)
      "template_save" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runTemplateSave(accountId, conversationId, call, args, approved)
      "rule_suggest" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runRuleSuggest(accountId, conversationId, call, args, approved)
      "unsubscribe_candidates" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runUnsubscribeCandidates(accountId, args)
      "calculate_stats" -> MathAndStatsTool.execute(args)
      "ask_user" -> AssistantExtraTools.runAskUser(conversationId, call, args, approved)
      "search_chats" -> AssistantExtraTools.runSearchChats(assistantRepository, accountId, conversationId, args)
      "recent_chats" -> AssistantExtraTools.runRecentChats(assistantRepository, accountId, conversationId, args)
      "read_chat_snippet" -> AssistantExtraTools.runReadChatSnippet(assistantRepository, accountId, args)
      "todo_write" -> AssistantExtraTools.runTodoWrite(todoStore, conversationId, args)
      "reminder_set" -> AssistantExtraTools.runReminderSet(assistantRepository, reminderScheduler, accountId, conversationId, call, args, approved)
      "reminder_list" -> AssistantExtraTools.runReminderList(assistantRepository, accountId)
      "reminder_cancel" -> AssistantExtraTools.runReminderCancel(assistantRepository, reminderScheduler, accountId, args)
      "remember" -> if (!useMemory) errorResult("Tính năng trí nhớ đang tắt trong cuộc trò chuyện này.")
      else AssistantExtraTools.runRemember(assistantRepository, accountId, args)
      "recall" -> if (!useMemory) errorResult("Tính năng trí nhớ đang tắt trong cuộc trò chuyện này.")
      else AssistantExtraTools.runRecall(assistantRepository, accountId, args)
      "consolidate_memories" -> if (!useMemory) errorResult("Tính năng trí nhớ đang tắt trong cuộc trò chuyện này.")
      else AssistantExtraTools.runConsolidateMemories(assistantRepository, accountId)
      "web_search" -> runWebSearch(args, searchDepth, searchBudget)
      "web_fetch" -> runWebFetch(conversationId, call, args, searchBudget, approved, hasUntrustedEmailContext, userProvidedUrls)
      "browser_read" -> runBrowserRead(conversationId, call, args, searchBudget, approved, hasUntrustedEmailContext, userProvidedUrls)
      else -> {
        val hasGmail = !isGuestAccountId(accountId)
        tableAndMergeTools.execute(accountId, conversationId, call, args, approved, hasGmail)
          ?: chartAndContextTools.execute(accountId, call, args, hasGmail)
          ?: (if (hasGmail) gmailWorkflowTools.execute(accountId, conversationId, call, args, approved) else null)
          ?: errorResult("Công cụ không tồn tại: ${call.name}")
      }
    }
  }

  private suspend fun runWebSearch(
    args: JsonObject,
    depth: SearchDepth,
    budget: SearchSourceBudget?,
  ): ToolExecutionResult {
    val query = args.str("query").orEmpty().trim()
    if (query.isEmpty()) return errorResult("Thiếu tham số query.")
    val res = webTools.search(
      query = query,
      count = args["count"]?.jsonPrimitive?.intOrNull,
      provider = args.str("provider") ?: "auto",
      engine = args.str("engine") ?: "auto",
      freshness = args.str("freshness"),
      language = args.str("language"),
      country = args.str("country"),
      readCount = args["readCount"]?.jsonPrimitive?.intOrNull,
      depth = depth,
      budget = budget,
    )
    return ToolExecutionResult(
      outputForModel = res.output,
      previewForUi = if (res.ok) "Tìm thấy ${res.sources.size} nguồn web" else res.output.take(120),
      fullOutput = res.output,
      isError = !res.ok,
      webSources = res.sources,
    )
  }

  private suspend fun runWebFetch(
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    budget: SearchSourceBudget?,
    approved: Boolean,
    hasUntrustedEmailContext: Boolean,
    userProvidedUrls: Set<String>,
  ): ToolExecutionResult {
    val url = args.str("url").orEmpty().trim()
    if (url.isEmpty()) return errorResult("Thiếu tham số url.")
    if (!approved && hasUntrustedEmailContext && !UrlSecurityHelper.isUrlUserProvided(url, userProvidedUrls)) {
      return urlApprovalPendingResult(conversationId, call, url)
    }
    val maxChars = args["maxChars"]?.jsonPrimitive?.intOrNull ?: 20_000
    val res = webTools.fetchPage(url, maxChars = maxChars, budget = budget)
    return ToolExecutionResult(
      outputForModel = res.output,
      previewForUi = if (res.ok) "Đã đọc ${res.sources.firstOrNull()?.domain ?: "trang web"}" else res.output.take(120),
      fullOutput = res.output,
      isError = !res.ok,
      webSources = res.sources,
    )
  }

  private suspend fun runBrowserRead(
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    budget: SearchSourceBudget?,
    approved: Boolean,
    hasUntrustedEmailContext: Boolean,
    userProvidedUrls: Set<String>,
  ): ToolExecutionResult {
    val url = args.str("url").orEmpty().trim()
    if (url.isEmpty()) return errorResult("Thiếu tham số url.")
    if (!approved && hasUntrustedEmailContext && !UrlSecurityHelper.isUrlUserProvided(url, userProvidedUrls)) {
      return urlApprovalPendingResult(conversationId, call, url)
    }
    val maxChars = args["maxChars"]?.jsonPrimitive?.intOrNull ?: 20_000
    val res = webTools.browserRead(url, maxChars = maxChars, budget = budget)
    return ToolExecutionResult(
      outputForModel = res.output,
      previewForUi = if (res.ok) "Đã render & đọc ${res.sources.firstOrNull()?.domain ?: "trang JS"}" else res.output.take(120),
      fullOutput = res.output,
      isError = !res.ok,
      webSources = res.sources,
    )
  }

  private fun urlApprovalPendingResult(conversationId: String, call: LlmToolCall, url: String): ToolExecutionResult =
    ToolExecutionResult(
      outputForModel = "Chưa mở liên kết vì lượt này có nội dung email (dữ liệu không tin cậy) và URL không do người dùng nhập trực tiếp. Đang chờ xác nhận trên thẻ phê duyệt.",
      previewForUi = "Chờ duyệt mở liên kết",
      pendingAction = PendingAction(
        id = safeId("pa_${call.id}"),
        conversationId = conversationId,
        toolCallId = call.id,
        toolName = call.name,
        tier = ActionTier.SENSITIVE,
        title = "Xác nhận mở liên kết web",
        summary = "Phát hiện yêu cầu mở URL ngoài sau khi đọc email (đề phòng chỉ dẫn độc lộ dữ liệu):\n$url",
        payloadJson = call.argumentsJson,
        affectedCount = 1,
        createdAtMs = System.currentTimeMillis(),
      ),
    )

  private suspend fun runSearch(accountId: String, args: JsonObject): ToolExecutionResult {
    val query = args.str("query").orEmpty().trim()
    if (query.isEmpty()) return errorResult("Thiếu tham số query.")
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
      onFailure = { errorResult("Lỗi tìm thư: ${it.message}") },
    )
  }

  private suspend fun runInboxSummary(accountId: String, args: JsonObject): ToolExecutionResult {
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

  private suspend fun runReadThread(accountId: String, args: JsonObject): ToolExecutionResult {
    val threadId = args.str("threadId").orEmpty().trim()
    if (threadId.isEmpty()) return errorResult("Thiếu threadId.")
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
          // Budget newest message most generously (~3,600 chars), others dynamically within remaining 12k thread cap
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
      onFailure = { errorResult("Không thể đọc chuỗi thư: ${it.message}") },
    )
  }

  private suspend fun runListLabels(accountId: String): ToolExecutionResult =
    mailRepository.refreshLabels(accountId).fold(
      onSuccess = { labels ->
        val summary = labels.joinToString("\n") { "- ${it.name} (id=${it.id}, chưa đọc=${it.unreadCount})" }
        ToolExecutionResult(summary, "Có ${labels.size} nhãn", summary)
      },
      onFailure = { errorResult("Không thể tải nhãn: ${it.message}") },
    )

  private suspend fun runApplyOrRemoveLabel(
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
    if (ids.isEmpty() || labelId.isEmpty()) return errorResult("Thiếu threadIds hoặc labelId.")

    val blockedLabels = setOf("TRASH", "SPAM", "DRAFT", "SENT")
    if (labelId.uppercase() in blockedLabels) {
      return errorResult("Không cho phép thao tác trực tiếp nhãn hệ thống '$labelId' qua ${call.name}. Hãy dùng trash_threads hoặc batch_email_action (có bước xác nhận).")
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

  private suspend fun runCreateLabel(accountId: String, args: JsonObject): ToolExecutionResult {
    val name = args.str("name").orEmpty().trim()
    if (name.isEmpty()) return errorResult("Thiếu tên nhãn.")
    return mailRepository.createLabel(accountId, name).fold(
      onSuccess = { l -> ToolExecutionResult("Đã tạo nhãn '${l.name}' (id=${l.id}).", "Đã tạo nhãn ${l.name}") },
      onFailure = { errorResult("Không thể tạo nhãn: ${it.message}") },
    )
  }

  private suspend fun runReadAttachment(accountId: String, args: JsonObject): ToolExecutionResult {
    val messageId = args.str("messageId").orEmpty().trim()
    val attachmentId = args.str("attachmentId").orEmpty().trim()
    val fileName = args.str("fileName").orEmpty()
    if (messageId.isEmpty() || attachmentId.isEmpty()) return errorResult("Thiếu messageId hoặc attachmentId.")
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
      onFailure = { errorResult("Không thể đọc tệp đính kèm: ${it.message}") },
    )
  }

  private suspend fun runBatchEmailAction(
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
    if (action.isEmpty()) return errorResult("Thiếu action.")

    val snapshotIds = args["snapshotThreadIds"]?.jsonArray
      ?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf { id -> id.isNotBlank() } }
      ?.distinct()
      .orEmpty()

    if (!approved) {
      if (query.isEmpty()) return errorResult("Thiếu query hoặc action.")
      val matches = mailRepository.searchThreads(accountId, query, maxCount).getOrElse {
        return errorResult("Lỗi tìm thư hàng loạt: ${it.message}")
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

    // Strictly execute on the snapshotted thread IDs shown during preview so new arrivals are never touched.
    val targetIds = if (snapshotIds.isNotEmpty()) {
      snapshotIds
    } else {
      if (query.isEmpty()) return errorResult("Thiếu query hoặc danh sách thư đã khóa.")
      mailRepository.searchThreads(accountId, query, maxCount).getOrElse {
        return errorResult("Lỗi tìm thư hàng loạt: ${it.message}")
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
        else -> return errorResult("Hành động không hỗ trợ: $action")
      }
      if (res.isSuccess) ok++
    }
    return ToolExecutionResult("Đã thực hiện '$action' cho $ok/${targetIds.size} chuỗi thư đã xác nhận.", "Hoàn tất $ok/${targetIds.size} thư")
  }

  private suspend fun runContactBrief(accountId: String, args: JsonObject): ToolExecutionResult {
    val contactQuery = args.str("contactQuery").orEmpty().trim()
    if (contactQuery.isEmpty()) return errorResult("Thiếu contactQuery.")
    val cap = (args["maxThreads"]?.jsonPrimitive?.intOrNull ?: 12).coerceIn(1, 20)
    val q = if ('@' in contactQuery) "from:$contactQuery OR to:$contactQuery" else contactQuery
    val threads = mailRepository.searchThreads(accountId, q, cap).getOrElse {
      return errorResult("Lỗi tìm lịch sử liên hệ: ${it.message}")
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

  private suspend fun resolveInReplyToHeader(accountId: String, threadId: String?): String? {
    val tid = threadId?.takeIf { it.isNotBlank() } ?: return null
    return threadRepository.getThreadDetail(accountId, tid).getOrNull()
      ?.messages
      ?.lastOrNull { !it.rfcMessageId.isNullOrBlank() }
      ?.rfcMessageId
  }

  private suspend fun runCreateDraft(accountId: String, args: JsonObject): ToolExecutionResult {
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
        val attachWarn = MailSafetyGuards.missingAttachmentWarning(subject, body, hasAttachments = false)
        val outMsg = buildString {
          append("Đã tạo bản nháp thành công (draftId=$draftId).")
          if (attachWarn != null) append(" ").append(attachWarn)
        }
        ToolExecutionResult(
          outputForModel = outMsg,
          previewForUi = if (attachWarn != null) "Đã lưu nháp (nhắc đính kèm file)" else "Đã lưu bản nháp gửi $to",
          artifacts = listOf(artifact),
        )
      },
      onFailure = { errorResult("Tạo bản nháp thất bại: ${it.message}") },
    )
  }

  private suspend fun runSetFlags(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val ids = args["threadIds"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
    val action = args.str("action").orEmpty().lowercase()
    if (ids.isEmpty()) return errorResult("Danh sách threadIds rỗng.")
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
        else -> return errorResult("Hành động không hợp lệ: $action")
      }
      if (res.isSuccess) ok++
    }
    return ToolExecutionResult("Đã thực hiện '$action' cho $ok/${ids.size} chuỗi thư.", "Đã cập nhật $ok/${ids.size} thư")
  }

  private suspend fun runSendEmail(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val to = args.str("to").orEmpty().trim()
    val subject = args.str("subject").orEmpty().trim()
    val body = args.str("body").orEmpty()
    if (to.isBlank() || subject.isBlank()) return errorResult("Thiếu người nhận hoặc tiêu đề email.")
    if (!approved) {
      val attachWarn = MailSafetyGuards.missingAttachmentWarning(subject, body, hasAttachments = false)
      val replyThread = args.str("replyToThreadId")?.takeIf { it.isNotBlank() }
      val replyToWarn = replyThread?.let { tid ->
        val detail = threadRepository.getThreadDetail(accountId, tid).getOrNull()
        val lastMsg = detail?.messages?.lastOrNull()
        if (lastMsg != null && MailSafetyGuards.isReplyToMismatch(lastMsg.fromEmail, lastMsg.replyToEmail)) {
          "Cảnh báo bảo mật: Reply-To (${lastMsg.replyToEmail}) khác From (${lastMsg.fromEmail})."
        } else null
      }
      val warnings = listOfNotNull(attachWarn, replyToWarn).joinToString("\n").let {
        if (it.isNotBlank()) "\n⚠ $it" else ""
      }
      return ToolExecutionResult(
        outputForModel = "Chưa gửi. Đang chờ người dùng xác nhận trên thẻ phê duyệt.$warnings",
        previewForUi = if (warnings.isNotBlank()) "Chờ duyệt gửi (có cảnh báo)" else "Chờ duyệt gửi tới $to",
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
      onFailure = { errorResult("Gửi email thất bại: ${it.message}") },
    )
  }

  private suspend fun runSendDraft(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val draftId = args.str("draftId").orEmpty().trim()
    if (draftId.isEmpty()) return errorResult("Thiếu draftId.")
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
    return composeRepository.sendDraft(accountId, draftId).fold(
      onSuccess = { ToolExecutionResult("Đã gửi bản nháp $draftId.", "Đã gửi bản nháp") },
      onFailure = { errorResult("Gửi bản nháp thất bại: ${it.message}") },
    )
  }

  private suspend fun runTrashThreads(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val ids = args["threadIds"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
    if (ids.isEmpty()) return errorResult("Danh sách threadIds rỗng.")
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

  private suspend fun runTemplateList(accountId: String): ToolExecutionResult {
    val templates = emailTemplateDao.getTemplates(accountId)
    if (templates.isEmpty()) {
      return ToolExecutionResult("Chưa có mẫu email nào được lưu.", "0 mẫu email")
    }
    val text = templates.joinToString("\n") { t ->
      val sc = if (t.shortcut.isNotBlank()) " [/${t.shortcut}]" else ""
      "- ${t.name}$sc: ${t.body.replace("\n", " ").take(140)}"
    }
    return ToolExecutionResult(text, "Có ${templates.size} mẫu email", text)
  }

  private suspend fun runTemplateSave(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val name = args.str("name").orEmpty().trim().take(60)
    val body = args.str("body").orEmpty().trim()
    val shortcut = args.str("shortcut").orEmpty().trim().take(24)
    if (name.isEmpty() || body.isEmpty()) return errorResult("Thiếu tên hoặc nội dung mẫu email.")
    if (!approved) {
      return ToolExecutionResult(
        outputForModel = "Chưa lưu mẫu email. Đang chờ người dùng xác nhận.",
        previewForUi = "Chờ duyệt lưu mẫu \"$name\"",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Lưu mẫu email mới",
          summary = "Tên: $name\nNội dung: ${body.take(220)}",
          payloadJson = call.argumentsJson,
          affectedCount = 1,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }
    val now = System.currentTimeMillis()
    emailTemplateDao.upsert(
      EmailTemplateEntity(
        id = safeId("tpl_$now"),
        accountId = accountId,
        name = name,
        body = body,
        shortcut = shortcut,
        updatedAtMs = now,
      ),
    )
    return ToolExecutionResult("Đã lưu mẫu email '$name'.", "Đã lưu mẫu \"$name\"")
  }

  private suspend fun runRuleSuggest(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val name = args.str("name").orEmpty().trim().take(60)
    val fromContains = args.str("fromContains").orEmpty().trim()
    val subjectContains = args.str("subjectContains").orEmpty().trim()
    val actionRaw = args.str("action").orEmpty().trim().uppercase()
    val action = runCatching { LocalRuleAction.valueOf(actionRaw) }.getOrNull()
      ?: return errorResult("Hành động không hợp lệ. Chọn: MARK_READ, STAR, ARCHIVE, APPLY_LABEL.")
    val labelId = args.str("labelId")?.takeIf { it.isNotBlank() }
    if (name.isEmpty() || (fromContains.isEmpty() && subjectContains.isEmpty())) {
      return errorResult("Cần tên quy tắc và ít nhất một điều kiện (fromContains hoặc subjectContains).")
    }
    if (!approved) {
      val cond = buildList {
        if (fromContains.isNotEmpty()) add("Từ chứa \"$fromContains\"")
        if (subjectContains.isNotEmpty()) add("Tiêu đề chứa \"$subjectContains\"")
      }.joinToString(" & ")
      return ToolExecutionResult(
        outputForModel = "Chưa tạo quy tắc lọc. Đang chờ người dùng xác nhận.",
        previewForUi = "Chờ duyệt quy tắc \"$name\"",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Tạo quy tắc tự lọc email",
          summary = "Tên: $name\nĐiều kiện: $cond\nHành động: ${action.labelVi}",
          payloadJson = call.argumentsJson,
          affectedCount = 1,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }
    val now = System.currentTimeMillis()
    localRuleDao.upsert(
      LocalRuleEntity(
        id = safeId("rule_$now"),
        accountId = accountId,
        name = name,
        fromContains = fromContains,
        subjectContains = subjectContains,
        action = action.name,
        labelId = labelId,
        enabled = true,
        createdAtMs = now,
      ),
    )
    return ToolExecutionResult("Đã tạo quy tắc lọc '$name' (${action.labelVi}).", "Đã tạo quy tắc \"$name\"")
  }

  private suspend fun runUnsubscribeCandidates(accountId: String, args: JsonObject): ToolExecutionResult {
    val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 12).coerceIn(1, 20)
    mailRepository.refreshFolder(accountId, MailFolder.PROMOTIONS)
    val promos = mailRepository.observeThreads(accountId, MailFolder.PROMOTIONS.name).firstOrNull().orEmpty().take(limit)
    if (promos.isEmpty()) {
      return ToolExecutionResult("Không có email bản tin/khuyến mãi nào để kiểm tra.", "0 bản tin")
    }
    data class Candidate(val sender: String, val subject: String, val unread: Boolean, val mode: String, val target: String)
    val found = mutableListOf<Candidate>()
    for (t in promos) {
      val detail = threadRepository.getThreadDetail(accountId, t.threadId).getOrNull() ?: continue
      val url = detail.unsubscribeUrl
      val mailto = detail.unsubscribeMailto
      if (!url.isNullOrBlank() || !mailto.isNullOrBlank()) {
        val mode = when {
          detail.unsubscribePostOneClick -> "one-click"
          !url.isNullOrBlank() -> "url"
          else -> "mailto"
        }
        found += Candidate(
          sender = "${t.senderName} <${t.senderEmail}>",
          subject = t.subject,
          unread = t.isUnread,
          mode = mode,
          target = url ?: mailto.orEmpty(),
        )
      }
    }
    if (found.isEmpty()) {
      return ToolExecutionResult("Đã kiểm tra ${promos.size} thư Khuyến mãi nhưng không có header List-Unsubscribe.", "0 nguồn hủy đăng ký")
    }
    val inner = buildString {
      found.distinctBy { it.sender.lowercase() }.forEach { c ->
        val flag = if (c.unread) "[CHƯA ĐỌC]" else "[ĐÃ ĐỌC]"
        appendLine("- $flag ${c.sender} | [${c.mode}] | Mẫu: ${c.subject} | Target: ${c.target.take(120)}")
      }
    }.trimEnd()
    val text = UntrustedTagWrapper.wrap(
      tagBase = "untrusted_email_list",
      content = inner,
      attributes = mapOf("unsubscribeCandidates" to found.size.toString(), "scanned" to promos.size.toString()),
    )
    return ToolExecutionResult(text, "Tìm thấy ${found.size} bản tin có thể hủy", text)
  }

  private fun errorResult(message: String) = ToolExecutionResult(
    outputForModel = message,
    previewForUi = message,
    isError = true,
  )

  private fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }
}
