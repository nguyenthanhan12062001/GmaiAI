package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.UntrustedTagWrapper
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.EmailTemplateDao
import com.nexo.mailai.core.database.EmailTemplateEntity
import com.nexo.mailai.core.database.LocalRuleDao
import com.nexo.mailai.core.database.LocalRuleEntity
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.LocalRuleAction
import com.nexo.mailai.core.model.MailFolder
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.feature.assistant.impl.TableAndMergeSchemas.str
import com.nexo.mailai.feature.inbox.api.MailRepository
import com.nexo.mailai.feature.thread.api.ThreadRepository
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Web search/fetch/browser tools plus email templates, local inbox rules, and unsubscribe scanner.
 */
internal class TemplateRuleAndWebTools(
  private val mailRepository: MailRepository,
  private val threadRepository: ThreadRepository,
  private val webTools: WebTools,
  private val emailTemplateDao: EmailTemplateDao,
  private val localRuleDao: LocalRuleDao,
) {
  suspend fun runWebSearch(
    args: JsonObject,
    depth: SearchDepth,
    budget: SearchSourceBudget?,
  ): ToolExecutionResult {
    val query = args.str("query").orEmpty().trim()
    if (query.isEmpty()) return toolErr("Thiếu tham số query.")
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

  suspend fun runWebFetch(
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    budget: SearchSourceBudget?,
    approved: Boolean,
    hasUntrustedEmailContext: Boolean,
    userProvidedUrls: Set<String>,
  ): ToolExecutionResult {
    val url = args.str("url").orEmpty().trim()
    if (url.isEmpty()) return toolErr("Thiếu tham số url.")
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

  suspend fun runBrowserRead(
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    budget: SearchSourceBudget?,
    approved: Boolean,
    hasUntrustedEmailContext: Boolean,
    userProvidedUrls: Set<String>,
  ): ToolExecutionResult {
    val url = args.str("url").orEmpty().trim()
    if (url.isEmpty()) return toolErr("Thiếu tham số url.")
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

  suspend fun runTemplateList(accountId: String): ToolExecutionResult {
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

  suspend fun runTemplateSave(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val name = args.str("name").orEmpty().trim().take(60)
    val body = args.str("body").orEmpty().trim()
    val shortcut = args.str("shortcut").orEmpty().trim().take(24)
    if (name.isEmpty() || body.isEmpty()) return toolErr("Thiếu tên hoặc nội dung mẫu email.")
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

  suspend fun runRuleSuggest(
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
      ?: return toolErr("Hành động không hợp lệ. Chọn: MARK_READ, STAR, ARCHIVE, APPLY_LABEL.")
    val labelId = args.str("labelId")?.takeIf { it.isNotBlank() }
    if (name.isEmpty() || (fromContains.isEmpty() && subjectContains.isEmpty())) {
      return toolErr("Cần tên quy tắc và ít nhất một điều kiện (fromContains hoặc subjectContains).")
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

  suspend fun runUnsubscribeCandidates(accountId: String, args: JsonObject): ToolExecutionResult {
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
}
