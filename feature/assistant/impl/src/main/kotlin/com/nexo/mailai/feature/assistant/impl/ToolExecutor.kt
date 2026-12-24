package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.common.isGuestAccountId
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.AiArtifact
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
  private val json: Json,
) {

  fun toolSchemas(
    useMemory: Boolean,
    searchDepth: SearchDepth = SearchDepth.STANDARD,
    hasGmailAccount: Boolean = true,
  ): List<ToolSchema> = buildList {
    if (hasGmailAccount) {
      add(
        ToolSchema(
          name = "search_emails",
        description = "Tìm kiếm email theo truy vấn Gmail (ví dụ: 'from:boss', 'is:unread', 'hóa đơn').",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("query", buildJsonObject {
              put("type", "string")
              put("description", "Truy vấn tìm kiếm Gmail.")
            })
            put("maxResults", buildJsonObject {
              put("type", "integer")
              put("description", "Số lượng kết quả tối đa (mặc định 10, tối đa 25).")
            })
          })
          put("required", buildJsonArray { add(JsonPrimitive("query")) })
        },
      ),
    )
    add(
      ToolSchema(
        name = "get_inbox_summary",
        description = "Lấy danh sách các thư mới nhất trong hộp thư đến hoặc thư mục chỉ định.",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("folder", buildJsonObject {
              put("type", "string")
              put("description", "PRIMARY, PROMOTIONS, SOCIAL, STARRED, SENT, DRAFTS, SPAM, hoặc TRASH.")
            })
            put("limit", buildJsonObject {
              put("type", "integer")
              put("description", "Số thư tối đa (mặc định 12).")
            })
          })
        },
      ),
    )
    add(
      ToolSchema(
        name = "read_thread",
        description = "Đọc nội dung chi tiết (đã lọc HTML) của một chuỗi thư theo threadId.",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("threadId", buildJsonObject {
              put("type", "string")
              put("description", "Mã chuỗi thư (threadId).")
            })
          })
          put("required", buildJsonArray { add(JsonPrimitive("threadId")) })
        },
      ),
    )
    add(
      ToolSchema(
        name = "list_labels",
        description = "Liệt kê các nhãn (labels) và số thư chưa đọc trong tài khoản Gmail hiện tại.",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {})
        },
      ),
    )
    add(
      ToolSchema(
        name = "create_draft",
        description = "Tạo bản nháp email (không gửi đi) trong Gmail Drafts.",
        tier = ActionTier.LIGHT_WRITE,
        isReadOnly = false,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("to", buildJsonObject { put("type", "string"); put("description", "Địa chỉ người nhận.") })
            put("subject", buildJsonObject { put("type", "string"); put("description", "Tiêu đề email.") })
            put("body", buildJsonObject { put("type", "string"); put("description", "Nội dung bản nháp.") })
            put("replyToThreadId", buildJsonObject { put("type", "string"); put("description", "threadId nếu là trả lời.") })
          })
          put("required", buildJsonArray { add(JsonPrimitive("to")); add(JsonPrimitive("subject")); add(JsonPrimitive("body")) })
        },
      ),
    )
    add(
      ToolSchema(
        name = "set_thread_flags",
        description = "Đánh dấu đọc/chưa đọc, gắn sao/bỏ sao, hoặc lưu trữ cho danh sách threadId.",
        tier = ActionTier.LIGHT_WRITE,
        isReadOnly = false,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("threadIds", buildJsonObject {
              put("type", "array")
              put("items", buildJsonObject { put("type", "string") })
              put("description", "Danh sách threadId cần cập nhật.")
            })
            put("action", buildJsonObject {
              put("type", "string")
              put("description", "mark_read, mark_unread, star, unstar, hoặc archive.")
            })
          })
          put("required", buildJsonArray { add(JsonPrimitive("threadIds")); add(JsonPrimitive("action")) })
        },
      ),
    )
    add(
      ToolSchema(
        name = "send_email",
        description = "Gửi email thật (luôn cần người dùng xác nhận trên thẻ phê duyệt).",
        tier = ActionTier.SENSITIVE,
        isReadOnly = false,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("to", buildJsonObject { put("type", "string"); put("description", "Email người nhận.") })
            put("subject", buildJsonObject { put("type", "string"); put("description", "Tiêu đề.") })
            put("body", buildJsonObject { put("type", "string"); put("description", "Nội dung email.") })
            put("replyToThreadId", buildJsonObject { put("type", "string"); put("description", "threadId nếu là trả lời.") })
          })
          put("required", buildJsonArray { add(JsonPrimitive("to")); add(JsonPrimitive("subject")); add(JsonPrimitive("body")) })
        },
      ),
    )
    add(
      ToolSchema(
        name = "send_draft",
        description = "Gửi một bản nháp đã lưu theo draftId (cần phê duyệt).",
        tier = ActionTier.SENSITIVE,
        isReadOnly = false,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("draftId", buildJsonObject { put("type", "string"); put("description", "Mã bản nháp.") })
          })
          put("required", buildJsonArray { add(JsonPrimitive("draftId")) })
        },
      ),
    )
    add(
      ToolSchema(
        name = "trash_threads",
        description = "Chuyển email vào Thùng rác (có thể khôi phục trong 30 ngày, cần phê duyệt).",
        tier = ActionTier.SENSITIVE,
        isReadOnly = false,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("threadIds", buildJsonObject {
              put("type", "array")
              put("items", buildJsonObject { put("type", "string") })
              put("description", "Danh sách threadId cần chuyển vào Thùng rác.")
            })
          })
          put("required", buildJsonArray { add(JsonPrimitive("threadIds")) })
        },
      ),
    )
    }
    if (useMemory) {
      add(
        ToolSchema(
          name = "remember",
          description = "Lưu hoặc cập nhật sở thích/thông tin quan trọng của người dùng. Khi cập nhật mục cũ bắt buộc truyền memory_id và previous_text.",
          tier = ActionTier.LIGHT_WRITE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("content", buildJsonObject { put("type", "string"); put("description", "Thông tin ngắn gọn cần nhớ.") })
              put("category", buildJsonObject { put("type", "string"); put("description", "preference, contact, style, hoặc general.") })
              put("folder", buildJsonObject { put("type", "string"); put("description", "Thư mục phân loại (tùy chọn).") })
              put("keywords", buildJsonObject { put("type", "string"); put("description", "Từ khóa kích hoạt ngăn cách bởi dấu phẩy.") })
              put("trigger_only", buildJsonObject { put("type", "boolean"); put("description", "Nếu true, chỉ nạp vào ngữ cảnh khi câu hỏi khớp keywords.") })
              put("memory_id", buildJsonObject { put("type", "string"); put("description", "ID mục ghi nhớ khi cập nhật.") })
              put("previous_text", buildJsonObject { put("type", "string"); put("description", "Nội dung cũ dùng kiểm tra xung đột khi cập nhật.") })
              put("allow_similar", buildJsonObject { put("type", "boolean"); put("description", "Đặt true nếu vẫn muốn tạo mới dù có mục tương tự.") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("content")) })
          },
        ),
      )
      add(
        ToolSchema(
          name = "recall",
          description = "Tìm lại các thông tin đã ghi nhớ theo từ khóa, thư mục hoặc memory_id.",
          tier = ActionTier.READ_ONLY,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("query", buildJsonObject { put("type", "string"); put("description", "Từ khóa cần tra cứu.") })
              put("memory_id", buildJsonObject { put("type", "string"); put("description", "ID ghi nhớ cụ thể (tùy chọn).") })
              put("folder", buildJsonObject { put("type", "string"); put("description", "Lọc theo thư mục (tùy chọn).") })
            })
          },
        ),
      )
    }
    if (searchDepth != SearchDepth.OFF) {
      add(
        ToolSchema(
          name = "web_search",
          description = "Tìm kiếm thông tin mới trên Internet (hỗ trợ tìm công khai + 11 API tìm kiếm và tự đọc trích đoạn BM25 từ các trang đầu).",
          tier = ActionTier.READ_ONLY,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("query", buildJsonObject { put("type", "string"); put("description", "Từ khóa hoặc câu hỏi tìm kiếm trên web.") })
              put("count", buildJsonObject { put("type", "integer"); put("description", "Số lượng kết quả tối đa (mặc định 6–10).") })
              put("provider", buildJsonObject { put("type", "string"); put("description", "auto (mặc định), keyless, hoặc tên provider đã bật (tavily, brave, serper, exa, jina...).") })
              put("engine", buildJsonObject { put("type", "string"); put("description", "Chỉ định engine công khai: auto, duckduckgo, bing, brave, google.") })
              put("freshness", buildJsonObject { put("type", "string"); put("description", "Lọc thời gian: day, week, month, year (tùy chọn).") })
              put("language", buildJsonObject { put("type", "string"); put("description", "Mã ngôn ngữ (ví dụ: vi, en).") })
              put("country", buildJsonObject { put("type", "string"); put("description", "Mã quốc gia (ví dụ: VN, US).") })
              put("readCount", buildJsonObject { put("type", "integer"); put("description", "Số trang top cần đọc nhanh trích đoạn (0..6, mặc định 4).") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("query")) })
          },
        ),
      )
    }
    add(
      ToolSchema(
        name = "web_fetch",
        description = "Đọc toàn văn nội dung một trang web http(s) cụ thể (hỗ trợ HTML, JSON-LD, Reddit JSON, Tavily Extract và tự fallback trình duyệt nền khi gặp trang JS).",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("url", buildJsonObject { put("type", "string"); put("description", "Địa chỉ URL http:// hoặc https:// cần đọc.") })
            put("maxChars", buildJsonObject { put("type", "integer"); put("description", "Giới hạn ký tự trả về (mặc định 20000).") })
          })
          put("required", buildJsonArray { add(JsonPrimitive("url")) })
        },
      ),
    )
    add(
      ToolSchema(
        name = "browser_read",
        description = "Dùng trình duyệt WebView chạy nền (hỗ trợ JavaScript/SPA, chặn SSRF) để đọc các trang cần render JS hoặc bị web_fetch báo chặn.",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("url", buildJsonObject { put("type", "string"); put("description", "Địa chỉ URL http:// hoặc https:// cần render và đọc.") })
            put("maxChars", buildJsonObject { put("type", "integer"); put("description", "Giới hạn ký tự trả về (mặc định 20000).") })
          })
          put("required", buildJsonArray { add(JsonPrimitive("url")) })
        },
      ),
    )
    addAll(AssistantExtraTools.schemas(useMemory))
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
      else -> toolName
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
    return when (call.name) {
      "search_emails" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runSearch(accountId, args)
      "get_inbox_summary" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runInboxSummary(accountId, args)
      "read_thread" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runReadThread(accountId, args)
      "list_labels" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runListLabels(accountId)
      "create_draft" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runCreateDraft(accountId, args)
      "set_thread_flags" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runSetFlags(accountId, conversationId, call, args, approved)
      "send_email" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runSendEmail(accountId, conversationId, call, args, approved)
      "send_draft" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runSendDraft(accountId, conversationId, call, args, approved)
      "trash_threads" -> if (isGuestAccountId(accountId)) errorResult(gmailGuestError) else runTrashThreads(accountId, conversationId, call, args, approved)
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
      "web_fetch" -> runWebFetch(args, searchBudget)
      "browser_read" -> runBrowserRead(args, searchBudget)
      else -> errorResult("Công cụ không tồn tại: ${call.name}")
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
    args: JsonObject,
    budget: SearchSourceBudget?,
  ): ToolExecutionResult {
    val url = args.str("url").orEmpty().trim()
    if (url.isEmpty()) return errorResult("Thiếu tham số url.")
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
    args: JsonObject,
    budget: SearchSourceBudget?,
  ): ToolExecutionResult {
    val url = args.str("url").orEmpty().trim()
    if (url.isEmpty()) return errorResult("Thiếu tham số url.")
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

  private suspend fun runSearch(accountId: String, args: JsonObject): ToolExecutionResult {
    val query = args.str("query").orEmpty().trim()
    if (query.isEmpty()) return errorResult("Thiếu tham số query.")
    val max = (args["maxResults"]?.jsonPrimitive?.intOrNull ?: 10).coerceIn(1, 25)
    return mailRepository.searchThreads(accountId, query, max).fold(
      onSuccess = { list ->
        val citations = list.take(8).map {
          EmailCitation(accountId, it.threadId, it.subject, it.senderName, it.timestampMs)
        }
        val body = if (list.isEmpty()) {
          "Không tìm thấy email nào cho truy vấn '$query'."
        } else {
          buildString {
            appendLine("<untrusted_email_list count=\"${list.size}\">")
            list.forEach { t ->
              appendLine("- threadId=${t.threadId} | Từ: ${t.senderName} <${t.senderEmail}> | Ngày: ${formatMailTimestamp(t.timestampMs)} | Tiêu đề: ${t.subject} | Trích đoạn: ${EmailTextSanitizer.toCleanPlainText(t.snippet, 160)}")
            }
            appendLine("</untrusted_email_list>")
          }
        }
        ToolExecutionResult(body, "Tìm thấy ${list.size} thư", body, citations = citations)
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
      buildString {
        appendLine("<untrusted_email_list folder=\"${folder.name}\" count=\"${threads.size}\">")
        threads.forEach { t ->
          val flag = if (t.isUnread) "[CHƯA ĐỌC]" else "[ĐÃ ĐỌC]"
          appendLine("- $flag threadId=${t.threadId} | Từ: ${t.senderName} | Ngày: ${formatMailTimestamp(t.timestampMs)} | Tiêu đề: ${t.subject} | Trích: ${EmailTextSanitizer.toCleanPlainText(t.snippet, 140)}")
        }
        appendLine("</untrusted_email_list>")
      }
    }
    return ToolExecutionResult(body, "Đã đọc ${threads.size} thư trong ${folder.titleVi}", body, citations = citations)
  }

  private suspend fun runReadThread(accountId: String, args: JsonObject): ToolExecutionResult {
    val threadId = args.str("threadId").orEmpty().trim()
    if (threadId.isEmpty()) return errorResult("Thiếu threadId.")
    return threadRepository.getThreadDetail(accountId, threadId).fold(
      onSuccess = { detail ->
        val body = buildString {
          appendLine("<untrusted_email threadId=\"${detail.threadId}\">")
          appendLine("Tiêu đề: ${detail.subject}")
          detail.messages.forEachIndexed { idx, m ->
            appendLine("--- Thư ${idx + 1} | Từ: ${m.fromName} <${m.fromEmail}> | Ngày: ${formatMailTimestamp(m.dateMs)} ---")
            val clean = m.plainText.ifBlank { EmailTextSanitizer.toCleanPlainText(m.htmlBody.orEmpty(), 4_000) }
            appendLine(clean.take(3_500))
          }
          appendLine("</untrusted_email>")
        }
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

  private suspend fun runCreateDraft(accountId: String, args: JsonObject): ToolExecutionResult {
    val to = args.str("to").orEmpty().trim()
    val subject = args.str("subject").orEmpty().trim()
    val body = args.str("body").orEmpty()
    val replyThread = args.str("replyToThreadId")?.takeIf { it.isNotBlank() }
    val draft = ComposeDraft(
      accountId = accountId,
      to = to,
      subject = subject,
      body = body,
      replyToThreadId = replyThread,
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
        ToolExecutionResult(
          outputForModel = "Đã tạo bản nháp thành công (draftId=$draftId).",
          previewForUi = "Đã lưu bản nháp gửi $to",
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
      return ToolExecutionResult(
        outputForModel = "Chưa gửi. Đang chờ người dùng xác nhận trên thẻ phê duyệt.",
        previewForUi = "Chờ duyệt gửi tới $to",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Xác nhận gửi email",
          summary = "Tới: $to\nTiêu đề: $subject\n\n${body.take(260)}",
          payloadJson = call.argumentsJson,
          affectedCount = 1,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }
    val draft = ComposeDraft(
      accountId = accountId,
      to = to,
      subject = subject,
      body = body,
      replyToThreadId = args.str("replyToThreadId")?.takeIf { it.isNotBlank() },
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
      return ToolExecutionResult(
        outputForModel = "Chưa gửi bản nháp. Đang chờ người dùng xác nhận.",
        previewForUi = "Chờ duyệt gửi bản nháp $draftId",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Xác nhận gửi bản nháp",
          summary = "Mã bản nháp: $draftId",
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

  private fun errorResult(message: String) = ToolExecutionResult(
    outputForModel = message,
    previewForUi = message,
    isError = true,
  )

  private fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }
}
