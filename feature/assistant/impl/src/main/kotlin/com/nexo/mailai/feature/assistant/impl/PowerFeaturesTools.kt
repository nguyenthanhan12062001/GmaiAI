package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.McpServerDao
import com.nexo.mailai.core.database.McpServerEntity
import com.nexo.mailai.core.database.RecurringTaskDao
import com.nexo.mailai.core.database.RecurringTaskEntity
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.SearchDepth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Pure-Kotlin URL validation (blocks SSRF against localhost/private IPs) and deep-research query planner. */
internal object PowerFeatureGuards {
  fun isSafeMcpEndpoint(rawUrl: String): Boolean {
    val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase(Locale.ROOT)?.trim() ?: return false
    if (host.isEmpty()) return false
    if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host.endsWith(".local")) return false
    if (host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.")) return false
    val m172 = Regex("""^172\.(\d{1,3})\.""").find(host)
    if (m172 != null) {
      val second = m172.groupValues[1].toIntOrNull() ?: return false
      if (second in 16..31) return false
    }
    return true
  }

  fun buildResearchSubQueries(topic: String, maxQueries: Int): List<String> {
    val clean = topic.trim()
    if (clean.isEmpty()) return emptyList()
    val candidates = linkedSetOf(
      clean,
      "$clean tổng quan mới nhất",
      "$clean so sánh ưu nhược điểm",
      "$clean số liệu báo cáo chính thức",
      "$clean latest official data",
    )
    return candidates.take(maxQueries.coerceIn(2, 5))
  }
}

/**
 * §5 Đợt 3 tools:
 * - Recurring tasks via WorkManager (`recurring_task_create`, `recurring_task_list`, `recurring_task_cancel`; never auto-send)
 * - Deep research multi-query planner (`deep_research_plan`)
 * - HTTP JSON-RPC MCP client (`mcp_server_manage`, `mcp_call_tool` with HTTPS/SSRF guard & mandatory approval cards)
 */
@Singleton
class PowerFeaturesTools @Inject constructor(
  private val recurringTaskDao: RecurringTaskDao,
  private val mcpServerDao: McpServerDao,
  private val webTools: WebTools,
  private val json: Json,
) {
  private val httpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(20, TimeUnit.SECONDS)
      .writeTimeout(15, TimeUnit.SECONDS)
      .build()
  }

  fun schemas(): List<ToolSchema> = listOf(
    ToolSchema(
      name = "recurring_task_create",
      description = "Create a recurring summary/check task executed via WorkManager (requires approval; never auto-sends mail).",
      tier = ActionTier.SENSITIVE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("title", buildJsonObject { put("type", "string") })
          put("prompt", buildJsonObject { put("type", "string") })
          put("intervalDays", buildJsonObject { put("type", "integer"); put("description", "1..30 days, default 7 (weekly).") })
          put("hourOfDay", buildJsonObject { put("type", "integer"); put("description", "0..23, default 9.") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("title")); add(JsonPrimitive("prompt")) })
      },
    ),
    ToolSchema(
      name = "recurring_task_list",
      description = "List active recurring summary/check tasks.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject { put("type", "object"); put("properties", buildJsonObject {}) },
    ),
    ToolSchema(
      name = "recurring_task_cancel",
      description = "Delete/cancel a recurring task by id.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject { put("id", buildJsonObject { put("type", "string") }) })
        put("required", buildJsonArray { add(JsonPrimitive("id")) })
      },
    ),
    ToolSchema(
      name = "deep_research_plan",
      description = "Run a multi-angle planned web research pass (2..5 sub-queries) and gather cited sources for synthesis.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("topic", buildJsonObject { put("type", "string") })
          put("maxQueries", buildJsonObject { put("type", "integer"); put("description", "2..5, default 4.") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("topic")) })
      },
    ),
    ToolSchema(
      name = "mcp_server_manage",
      description = "List, add (approval required, HTTPS only), or remove external HTTP MCP server endpoints.",
      tier = ActionTier.SENSITIVE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("action", buildJsonObject { put("type", "string"); put("description", "list|add|remove") })
          put("id", buildJsonObject { put("type", "string") })
          put("name", buildJsonObject { put("type", "string") })
          put("endpointUrl", buildJsonObject { put("type", "string"); put("description", "HTTPS MCP JSON-RPC endpoint URL.") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("action")) })
      },
    ),
    ToolSchema(
      name = "mcp_call_tool",
      description = "Call a tool or list tools on a registered HTTPS MCP server via JSON-RPC 2.0 (MANDATORY approval).",
      tier = ActionTier.SENSITIVE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("serverId", buildJsonObject { put("type", "string") })
          put("method", buildJsonObject { put("type", "string"); put("description", "tools/list or tools/call (default tools/list).") })
          put("toolName", buildJsonObject { put("type", "string") })
          put("argumentsJson", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("serverId")) })
      },
    ),
  )

  fun friendlyTitle(toolName: String, argsJson: String): String? {
    val obj = runCatching { json.parseToJsonElement(argsJson).jsonObject }.getOrNull()
    return when (toolName) {
      "recurring_task_create" -> "Chờ duyệt tạo tác vụ định kỳ"
      "recurring_task_list" -> "Xem tác vụ định kỳ"
      "recurring_task_cancel" -> "Hủy tác vụ định kỳ"
      "deep_research_plan" -> "Nghiên cứu sâu: ${obj?.str("topic").orEmpty().take(28)}"
      "mcp_server_manage" -> when (obj?.str("action")?.lowercase()) {
        "add" -> "Chờ duyệt thêm máy chủ MCP"
        "remove" -> "Xóa máy chủ MCP"
        else -> "Xem máy chủ MCP"
      }
      "mcp_call_tool" -> "Chờ duyệt gọi MCP ${obj?.str("toolName").orEmpty().ifBlank { obj?.str("method").orEmpty() }.take(24)}"
      else -> null
    }
  }

  suspend fun execute(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
    searchDepth: SearchDepth,
  ): ToolExecutionResult? = when (call.name) {
    "recurring_task_create" -> runRecurringCreate(accountId, conversationId, call, args, approved)
    "recurring_task_list" -> runRecurringList(accountId)
    "recurring_task_cancel" -> runRecurringCancel(args)
    "deep_research_plan" -> runDeepResearch(args, searchDepth)
    "mcp_server_manage" -> runMcpManage(accountId, conversationId, call, args, approved)
    "mcp_call_tool" -> runMcpCall(accountId, conversationId, call, args, approved)
    else -> null
  }

  private suspend fun runRecurringCreate(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val title = args.str("title").orEmpty().trim()
    val prompt = args.str("prompt").orEmpty().trim()
    if (title.isEmpty() || prompt.isEmpty()) return err("Thiếu title hoặc prompt cho tác vụ định kỳ.")
    val intervalDays = (args["intervalDays"]?.jsonPrimitive?.intOrNull ?: 7).coerceIn(1, 30)
    val hourOfDay = (args["hourOfDay"]?.jsonPrimitive?.intOrNull ?: 9).coerceIn(0, 23)
    if (!approved) {
      return ToolExecutionResult(
        outputForModel = "Chưa tạo tác vụ định kỳ. Chờ người dùng xác nhận trên thẻ duyệt.",
        previewForUi = "Chờ duyệt tạo tác vụ mỗi $intervalDays ngày",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Tạo tác vụ định kỳ: $title",
          summary = "Chu kỳ: mỗi $intervalDays ngày (khoảng ${hourOfDay}:00)\nKhông bao giờ tự gửi email.\nYêu cầu: ${prompt.take(180)}",
          payloadJson = call.argumentsJson,
          affectedCount = 1,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }
    val now = System.currentTimeMillis()
    val entity = RecurringTaskEntity(
      id = safeId("rt_$now"),
      accountId = accountId,
      title = title,
      prompt = prompt,
      intervalDays = intervalDays,
      hourOfDay = hourOfDay,
      enabled = true,
      lastRunAtMs = 0L,
      nextRunAtMs = now + intervalDays * 86_400_000L,
      createdAtMs = now,
    )
    recurringTaskDao.upsert(entity)
    return ToolExecutionResult(
      "Đã tạo tác vụ định kỳ `${entity.id}` (**${entity.title}**, mỗi $intervalDays ngày, không tự gửi email). Sẽ chạy qua `MailSyncWorker` khi đến hạn.",
      "Đã tạo tác vụ định kỳ",
    )
  }

  private suspend fun runRecurringList(accountId: String): ToolExecutionResult {
    val tasks = recurringTaskDao.list(accountId)
    if (tasks.isEmpty()) return ToolExecutionResult("Chưa có tác vụ định kỳ nào.", "0 tác vụ")
    val text = tasks.joinToString("\n") { t ->
      "- `${t.id}` | **${t.title}** | mỗi ${t.intervalDays} ngày | bật=${t.enabled}"
    }
    return ToolExecutionResult(text, "${tasks.size} tác vụ định kỳ", text)
  }

  private suspend fun runRecurringCancel(args: JsonObject): ToolExecutionResult {
    val id = args.str("id").orEmpty().trim()
    if (id.isEmpty()) return err("Thiếu id tác vụ.")
    val removed = recurringTaskDao.deleteById(id)
    return if (removed > 0) ToolExecutionResult("Đã hủy tác vụ định kỳ `$id`.", "Đã hủy tác vụ")
    else err("Không tìm thấy tác vụ định kỳ `$id`.")
  }

  private suspend fun runDeepResearch(args: JsonObject, depth: SearchDepth): ToolExecutionResult {
    val topic = args.str("topic").orEmpty().trim()
    if (topic.isEmpty()) return err("Thiếu chủ đề topic.")
    if (depth == SearchDepth.OFF) return err("Tìm kiếm web đang tắt trong Cài đặt.")
    val maxQ = args["maxQueries"]?.jsonPrimitive?.intOrNull ?: 4
    val queries = PowerFeatureGuards.buildResearchSubQueries(topic, maxQ)
    val collected = mutableListOf<com.nexo.mailai.core.model.WebSourceReceipt>()
    val seenUrls = linkedSetOf<String>()
    val sections = StringBuilder()
    sections.appendLine("# Kế hoạch nghiên cứu sâu: $topic")
    sections.appendLine("Đã chạy ${queries.size} truy vấn đa góc nhìn:")

    for (q in queries) {
      sections.appendLine("\n## Truy vấn: $q")
      val res = webTools.search(query = q, count = 4, provider = "auto", depth = depth)
      if (res.ok) {
        var added = 0
        res.sources.forEach { hit ->
          if (seenUrls.add(hit.url)) {
            collected += hit
            added++
            sections.appendLine("- [${collected.size}] **${hit.title}** — ${hit.url}\n  ${hit.snippet.take(220)}")
          }
        }
        if (added == 0) sections.appendLine("- (Không có nguồn mới không trùng lặp)")
      } else {
        sections.appendLine("- Lỗi tìm kiếm: ${res.output.take(180)}")
      }
    }
    sections.appendLine("\nTổng hợp được **${collected.size}** nguồn khác nhau. Hãy gọi `web_fetch` với 2-3 URL đáng tin nhất trước khi viết báo cáo.")
    return ToolExecutionResult(
      outputForModel = sections.toString().trimEnd(),
      previewForUi = "Nghiên cứu sâu: ${collected.size} nguồn",
      fullOutput = sections.toString().trimEnd(),
      webSources = collected.take(12),
    )
  }

  private suspend fun runMcpManage(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val action = args.str("action").orEmpty().trim().lowercase(Locale.ROOT)
    return when (action) {
      "list" -> {
        val list = mcpServerDao.list(accountId)
        if (list.isEmpty()) return ToolExecutionResult("Chưa cấu hình máy chủ MCP nào.", "0 máy chủ MCP")
        val text = list.joinToString("\n") { s -> "- `${s.id}` | **${s.name}** | ${s.endpointUrl}" }
        ToolExecutionResult(text, "${list.size} máy chủ MCP", text)
      }
      "remove" -> {
        val id = args.str("id").orEmpty().trim()
        if (id.isEmpty()) return err("Thiếu id máy chủ MCP.")
        val removed = mcpServerDao.deleteById(id)
        if (removed > 0) ToolExecutionResult("Đã xóa máy chủ MCP `$id`.", "Đã xóa MCP")
        else err("Không tìm thấy máy chủ MCP `$id`.")
      }
      "add" -> {
        val name = args.str("name").orEmpty().trim()
        val url = args.str("endpointUrl").orEmpty().trim()
        if (name.isEmpty() || url.isEmpty()) return err("Thiếu name hoặc endpointUrl.")
        if (!PowerFeatureGuards.isSafeMcpEndpoint(url)) {
          return err("URL MCP không hợp lệ hoặc bị chặn (chỉ chấp nhận HTTPS công khai, chặn localhost/IP nội bộ).")
        }
        if (!approved) {
          return ToolExecutionResult(
            outputForModel = "Chưa thêm máy chủ MCP. Chờ người dùng xác nhận trên thẻ duyệt.",
            previewForUi = "Chờ duyệt thêm MCP $name",
            pendingAction = PendingAction(
              id = safeId("pa_${call.id}"),
              conversationId = conversationId,
              toolCallId = call.id,
              toolName = call.name,
              tier = ActionTier.SENSITIVE,
              title = "Thêm máy chủ MCP: $name",
              summary = "Endpoint HTTPS: $url\nMọi lời gọi công cụ MCP vẫn sẽ yêu cầu xác nhận riêng.",
              payloadJson = call.argumentsJson,
              affectedCount = 1,
              createdAtMs = System.currentTimeMillis(),
            ),
          )
        }
        val entity = McpServerEntity(
          id = safeId("mcp_${System.currentTimeMillis()}"),
          accountId = accountId,
          name = name,
          endpointUrl = url,
          enabled = true,
          createdAtMs = System.currentTimeMillis(),
        )
        mcpServerDao.upsert(entity)
        ToolExecutionResult("Đã thêm máy chủ MCP `${entity.id}` (**${entity.name}**).", "Đã thêm MCP $name")
      }
      else -> err("Hành động không hợp lệ: '$action' (list|add|remove).")
    }
  }

  private suspend fun runMcpCall(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val serverId = args.str("serverId").orEmpty().trim()
    val method = args.str("method")?.trim()?.ifBlank { "tools/list" } ?: "tools/list"
    val toolName = args.str("toolName").orEmpty().trim()
    val rawArgs = args.str("argumentsJson")?.trim().orEmpty().ifBlank { "{}" }
    if (serverId.isEmpty()) return err("Thiếu serverId.")
    val server = mcpServerDao.find(accountId, serverId) ?: return err("Không tìm thấy máy chủ MCP `$serverId`.")
    if (!PowerFeatureGuards.isSafeMcpEndpoint(server.endpointUrl)) {
      return err("Endpoint MCP bị chặn do vi phạm chính sách bảo mật HTTPS/SSRF.")
    }
    if (!approved) {
      return ToolExecutionResult(
        outputForModel = "Chưa gọi MCP. BẮT BUỘC người dùng xác nhận trước khi gửi yêu cầu tới dịch vụ ngoài.",
        previewForUi = "Chờ duyệt gọi MCP ${server.name}",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Gọi máy chủ MCP: ${server.name}",
          summary = "Method: $method" + (if (toolName.isNotBlank()) "\nTool: $toolName\nArgs: ${rawArgs.take(180)}" else ""),
          payloadJson = call.argumentsJson,
          affectedCount = 1,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }

    val paramsObj = if (method == "tools/call") {
      val parsedArgs = runCatching { json.parseToJsonElement(rawArgs).jsonObject }.getOrDefault(buildJsonObject {})
      buildJsonObject {
        put("name", toolName)
        put("arguments", parsedArgs)
      }
    } else {
      buildJsonObject {}
    }

    val rpcBody = buildJsonObject {
      put("jsonrpc", "2.0")
      put("id", System.currentTimeMillis().toString())
      put("method", method)
      put("params", paramsObj)
    }.toString()

    return withContext(Dispatchers.IO) {
      runCatching {
        val req = Request.Builder()
          .url(server.endpointUrl)
          .post(rpcBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
          .header("Accept", "application/json")
          .build()
        httpClient.newCall(req).execute().use { resp ->
          val body = resp.body?.string().orEmpty().take(6_000)
          if (!resp.isSuccessful) {
            error("HTTP ${resp.code}: ${body.take(400)}")
          }
          body
        }
      }.fold(
        onSuccess = { body ->
          ToolExecutionResult(
            outputForModel = "Phản hồi từ MCP `${server.name}` ($method):\n$body",
            previewForUi = "MCP ${server.name} trả kết quả",
            fullOutput = body,
          )
        },
        onFailure = { e -> err("Lỗi gọi MCP `${server.name}`: ${e.message}") },
      )
    }
  }

  private fun err(msg: String) = ToolExecutionResult(msg, msg, isError = true)
  private fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }
}
