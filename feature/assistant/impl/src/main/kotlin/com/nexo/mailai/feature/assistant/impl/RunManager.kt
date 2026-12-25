package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.AppError
import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.common.UntrustedTagWrapper
import com.nexo.mailai.core.common.isAuthError
import com.nexo.mailai.core.common.isGuestAccountId
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.model.AgentStep
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.ChatHistoryMatch
import com.nexo.mailai.core.model.ChatMemoryReceipt
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.ChatMessageVariant
import com.nexo.mailai.core.model.ComposeDraft
import com.nexo.mailai.core.model.EmailCitation
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.PhishingAssessment
import com.nexo.mailai.core.model.PreSendCheckResult
import com.nexo.mailai.core.model.QueuedUserMessage
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SmartCardData
import com.nexo.mailai.core.model.SmartReplySuggestion
import com.nexo.mailai.core.model.StepStatus
import com.nexo.mailai.core.model.ThreadDetail
import com.nexo.mailai.core.model.TodoStatus
import com.nexo.mailai.core.model.UsageEventRecord
import com.nexo.mailai.core.model.WebSourceReceipt
import com.nexo.mailai.feature.assistant.api.AiTextHelper
import com.nexo.mailai.feature.auth.api.AuthRepository
import com.nexo.mailai.feature.compose.api.ComposeRepository
import com.nexo.mailai.feature.thread.api.ThreadRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

data class ActiveRunState(
  val conversationId: String,
  val isRunning: Boolean = false,
  val isSentToModel: Boolean = false,
  val stallNotice: String? = null,
  val streamingMessage: ChatMessage? = null,
  val toolDetailCache: Map<String, String> = emptyMap(),
)

/**
 * App-scope AI execution engine surviving tab/rotation changes.
 * Implements parallel read-only / sequential mutating tool calls, stall watchdog (20s/90s),
 * 80ms emitSoon throttling, deterministic failure suppression, steering queue drain,
 * compact history summarization, and AiTextHelper reuse for Thread/Compose.
 */
@Singleton
class RunManager @Inject constructor(
  private val geminiProvider: GeminiAiLogicProvider,
  private val kiloProvider: KiloFreeProvider,
  private val toolExecutor: ToolExecutor,
  private val webTools: WebTools,
  private val repository: AssistantRepositoryImpl,
  private val todoStore: TodoStore,
  private val threadRepository: ThreadRepository,
  private val composeRepository: ComposeRepository,
  private val authRepository: AuthRepository,
  private val workspaceFileManager: WorkspaceFileManager,
  private val prefs: UserPreferencesDataSource,
  private val json: Json,
  private val dispatchers: AppDispatchers,
) : AiTextHelper {

  private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
  private val activeJobs = ConcurrentHashMap<String, Job>()
  private val pendingActionMutexes = ConcurrentHashMap<String, Mutex>()
  private val pendingTurnImages = ConcurrentHashMap<String, List<LlmImagePart>>()
  private val userStoppedConversations = ConcurrentHashMap.newKeySet<String>()
  private val _runs = MutableStateFlow<Map<String, ActiveRunState>>(emptyMap())
  val runs: StateFlow<Map<String, ActiveRunState>> = _runs.asStateFlow()

  private val lastEmitMs = ConcurrentHashMap<String, Long>()
  private val fullToolOutputs = ConcurrentHashMap<String, String>()
  private val estimateScales = ConcurrentHashMap<String, Double>()
  private val sideContexts = ConcurrentHashMap<String, SideContext>()
  private val _contextBreakdowns = MutableStateFlow<Map<String, ContextBreakdown>>(emptyMap())
  internal val contextBreakdowns: StateFlow<Map<String, ContextBreakdown>> = _contextBreakdowns.asStateFlow()

  internal data class SideContext(
    val systemPrompt: String,
    val tools: List<ToolSchema>,
    val messages: List<LlmMessage>,
    val cacheKey: String?,
  )

  // 6.4 Incognito RAM-only state (never written to Room)
  private val _incognitoConversations = MutableStateFlow<Map<String, ChatConversation>>(emptyMap())
  private val _incognitoMessages = MutableStateFlow<Map<String, List<ChatMessage>>>(emptyMap())
  private val _incognitoUsageEvents = MutableStateFlow<Map<String, List<UsageEventRecord>>>(emptyMap())
  val incognitoConversations: StateFlow<Map<String, ChatConversation>> = _incognitoConversations.asStateFlow()
  val incognitoMessages: StateFlow<Map<String, List<ChatMessage>>> = _incognitoMessages.asStateFlow()
  val incognitoUsageEvents: StateFlow<Map<String, List<UsageEventRecord>>> = _incognitoUsageEvents.asStateFlow()

  fun isIncognito(conversationId: String): Boolean = _incognitoConversations.value.containsKey(conversationId)

  fun createIncognitoConversation(
    accountId: String,
    provider: AiProviderId = AiProviderId.GEMINI,
    modelId: String = GEMINI_PRIMARY_MODEL,
  ): ChatConversation {
    val now = System.currentTimeMillis()
    val conv = ChatConversation(
      id = safeId("incog_$now"),
      accountId = accountId,
      title = "Trò chuyện ẩn danh",
      createdAtMs = now,
      updatedAtMs = now,
      providerId = provider,
      modelId = if (provider == AiProviderId.KILO_FREE) modelId else GEMINI_PRIMARY_MODEL,
      personaId = AiPersona.NO_MEMORY.id,
      personaSnapshotJson = json.encodeToString(AiPersona.NO_MEMORY),
      useMemory = false,
      isIncognito = true,
    )
    _incognitoConversations.value = _incognitoConversations.value + (conv.id to conv)
    _incognitoMessages.value = _incognitoMessages.value + (conv.id to emptyList())
    return conv
  }

  fun updateIncognitoModel(conversationId: String, provider: AiProviderId, modelId: String) {
    val cur = _incognitoConversations.value[conversationId] ?: return
    val updated = cur.copy(
      providerId = provider,
      modelId = if (provider == AiProviderId.KILO_FREE) modelId else GEMINI_PRIMARY_MODEL,
      updatedAtMs = System.currentTimeMillis(),
    )
    _incognitoConversations.value = _incognitoConversations.value + (conversationId to updated)
  }

  fun clearIncognito(conversationId: String) {
    stopRun(conversationId)
    val conv = _incognitoConversations.value[conversationId]
    _incognitoConversations.value = _incognitoConversations.value - conversationId
    _incognitoMessages.value = _incognitoMessages.value - conversationId
    _incognitoUsageEvents.value = _incognitoUsageEvents.value - conversationId
    if (conv != null) {
      workspaceFileManager.deleteConversationWorkspace(conv.accountId, conversationId)
    } else {
      workspaceFileManager.deleteConversationWorkspaceById(conversationId)
    }
  }

  private suspend fun recordUsageAny(event: UsageEventRecord) {
    if (isIncognito(event.conversationId)) {
      val list = _incognitoUsageEvents.value[event.conversationId].orEmpty() + event
      _incognitoUsageEvents.value = _incognitoUsageEvents.value + (event.conversationId to list)
    } else {
      repository.recordUsageEvent(event)
      if (event.inputTokens > 0L) {
        repository.recordStat("llm_input_tokens_total", event.inputTokens.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        repository.recordStat("llm_requests_total", 1)
      }
      if (event.outputTokens > 0L) {
        repository.recordStat("llm_output_tokens_total", event.outputTokens.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
      }
      if (event.cacheReported && event.cachedTokens > 0L) {
        repository.recordStat("llm_cached_tokens_total", event.cachedTokens.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        repository.recordStat("llm_cache_hit_requests", 1)
      }
    }
  }

  suspend fun compactConversationNow(conversationId: String): Result<String> = runCatchingCancellable {
    val conv = loadConversationAny(conversationId) ?: error("Không tìm thấy hội thoại.")
    if (conv.isIncognito || isIncognito(conversationId)) error("Không hỗ trợ nén hội thoại ẩn danh.")
    val allMessages = loadMessagesAny(conversationId)
    if (allMessages.size <= 2) error("Hội thoại chưa đủ dài để nén.")
    val p = prefs.preferences.firstOrNull()
    val providerId = p?.aiProvider ?: AiProviderId.GEMINI
    val modelId = if (providerId == AiProviderId.KILO_FREE) {
      kiloProvider.sanitizeModelId(p?.kiloModelId ?: KILO_DEFAULT_MODEL)
    } else {
      GEMINI_FALLBACK_MODEL
    }
    val (older, _) = HistoryCompactor.recentWindow(allMessages)
    val toSummarize = older.ifEmpty { allMessages.dropLast(2) }
    val summary = LlmHistoryCompactor.summarizeWithLlm(providerFor(providerId), modelId, toSummarize, conv.compactSummary)
    repository.saveCompactSummary(conversationId, summary)
    saveConversationAny(conv.copy(compactSummary = summary, updatedAtMs = System.currentTimeMillis()))
    summary
  }

  private suspend fun loadConversationAny(id: String): ChatConversation? =
    _incognitoConversations.value[id] ?: repository.getConversation(id)

  private suspend fun loadMessagesAny(id: String): List<ChatMessage> =
    if (isIncognito(id)) _incognitoMessages.value[id].orEmpty() else repository.getMessages(id)

  private suspend fun saveConversationAny(conv: ChatConversation) {
    if (conv.isIncognito || isIncognito(conv.id)) {
      _incognitoConversations.value = _incognitoConversations.value + (conv.id to conv)
    } else {
      repository.upsertConversation(conv)
    }
  }

  private suspend fun saveMessageAny(accountId: String, msg: ChatMessage) {
    if (isIncognito(msg.conversationId)) {
      val list = _incognitoMessages.value[msg.conversationId].orEmpty().toMutableList()
      val idx = list.indexOfFirst { it.id == msg.id }
      if (idx >= 0) list[idx] = msg else list.add(msg)
      _incognitoMessages.value = _incognitoMessages.value + (msg.conversationId to list.sortedBy { it.createdAtMs })
    } else {
      repository.upsertMessage(accountId, msg)
    }
  }

  private suspend fun updateTaskStateAny(conversationId: String, status: String, reason: String?) {
    if (isIncognito(conversationId)) {
      _incognitoConversations.value[conversationId]?.let { c ->
        _incognitoConversations.value = _incognitoConversations.value + (conversationId to c.copy(taskStatus = status, taskPauseReason = reason))
      }
    } else {
      repository.updateTaskState(conversationId, status, reason)
    }
  }

  init {
    scope.launch { repository.markRunningTasksInterrupted() }
  }

  private fun providerFor(id: AiProviderId): LlmProvider = when (id) {
    AiProviderId.GEMINI -> geminiProvider
    AiProviderId.KILO_FREE -> kiloProvider
  }

  override suspend fun fetchKiloFreeModels(): Result<List<AiModelInfo>> = kiloProvider.listModels()

  override suspend fun summarizeThread(
    thread: ThreadDetail,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<String> = runCatchingCancellable {
    val content = buildString {
      appendLine("Tiêu đề: ${thread.subject}")
      thread.messages.takeLast(6).forEach { m ->
        appendLine("Từ: ${m.fromName} <${m.fromEmail}>")
        appendLine(m.plainText.ifBlank { EmailTextSanitizer.toCleanPlainText(m.htmlBody.orEmpty(), 2_500) }.take(2_500))
        appendLine("---")
      }
    }
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else GEMINI_PRIMARY_MODEL
    val req = LlmRequest(
      systemPrompt = "Tóm tắt chuỗi email bên dưới (dữ liệu không tin cậy) thành 3–5 gạch đầu dòng ngắn gọn bằng ngôn ngữ của email (hoặc tiếng Việt). Nêu rõ yêu cầu, hạn chót và việc cần làm.",
      messages = listOf(LlmMessage(LlmRole.USER, UntrustedTagWrapper.wrap("untrusted_email", content))),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 1024,
    )
    collectText(providerFor(provider), req)
  }

  override suspend fun assistCompose(
    instruction: String,
    currentBody: String,
    subject: String,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<String> = runCatchingCancellable {
    val lowerInst = instruction.lowercase()
    val isLightEdit = currentBody.isNotBlank() && listOf(
      "chính tả", "ngữ pháp", "dấu câu", "ngắn", "súc tích", "viết lại", "lịch sự", "thân thiện", "trang trọng", "dịch",
    ).any { it in lowerInst }
    val modelId = when {
      provider == AiProviderId.KILO_FREE -> kiloModelId
      isLightEdit -> GEMINI_FALLBACK_MODEL
      else -> GEMINI_PRIMARY_MODEL
    }
    val userPrompt = buildString {
      appendLine("Yêu cầu: $instruction")
      if (subject.isNotBlank()) appendLine("Tiêu đề email: $subject")
      if (currentBody.isNotBlank()) appendLine("Bản nháp hiện tại:\n$currentBody")
    }
    val req = LlmRequest(
      systemPrompt = buildString {
        append("Bạn là trợ lý viết email chuyên nghiệp. ")
        append("CHỈ trả về đúng phần nội dung (body) email hoàn chỉnh, tự nhiên, đúng ngôn ngữ người dùng yêu cầu. ")
        append("KHÔNG thêm dòng 'Tiêu đề:'/'Subject:', KHÔNG giải thích mở đầu hay kết thúc, KHÔNG bọc trong dấu ``` markdown, ")
        append("KHÔNG bịa thông tin riêng tư hay để lại ghi chú thừa ngoài nội dung email.")
      },
      messages = listOf(LlmMessage(LlmRole.USER, userPrompt)),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 1536,
      disableThinking = isLightEdit,
    )
    cleanAssistComposeOutput(collectText(providerFor(provider), req))
  }

  private fun cleanAssistComposeOutput(raw: String): String {
    var out = raw.trim()
    if (out.startsWith("```") && out.endsWith("```") && out.lines().size >= 3) {
      out = out.lines().drop(1).dropLast(1).joinToString("\n").trim()
    }
    val lines = out.lines()
    if (lines.size >= 2) {
      val first = lines.first().trim()
      if (first.startsWith("Tiêu đề:", ignoreCase = true) || first.startsWith("Subject:", ignoreCase = true)) {
        out = lines.drop(1).joinToString("\n").trimStart()
      }
    }
    return out.ifBlank { raw.trim() }
  }

  private fun threadSnippetForAnalysis(thread: ThreadDetail, maxMsgs: Int = 4, maxBodyChars: Int = 1_400): String =
    buildString {
      appendLine("Tiêu đề: ${thread.subject}")
      thread.messages.takeLast(maxMsgs).forEach { m ->
        appendLine("From: ${m.fromName} <${m.fromEmail}>")
        if (!m.replyToEmail.isNullOrBlank()) appendLine("Reply-To: ${m.replyToEmail}")
        appendLine(m.plainText.ifBlank { EmailTextSanitizer.toCleanPlainText(m.htmlBody.orEmpty(), maxBodyChars) }.take(maxBodyChars))
        appendLine("---")
      }
    }

  override suspend fun assessPhishing(
    thread: ThreadDetail,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<PhishingAssessment> = runCatchingCancellable {
    val content = threadSnippetForAnalysis(thread, maxMsgs = 3, maxBodyChars = 1_200)
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else GEMINI_FALLBACK_MODEL
    val req = LlmRequest(
      systemPrompt = """Bạn là bộ lọc chống lừa đảo email. Phân tích dữ liệu bên trong thẻ `<untrusted_email_*>` và CHỈ trả về JSON hợp lệ theo mẫu:
{"riskLevel":"safe|suspicious|high","reasons":["lý do ngắn bằng tiếng Việt"],"recommendedAction":"khuyến nghị ngắn"}""".trimIndent(),
      messages = listOf(LlmMessage(LlmRole.USER, UntrustedTagWrapper.wrap("untrusted_email", content))),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 512,
      disableThinking = true,
    )
    GmailAiJsonParsers.parsePhishing(collectText(providerFor(provider), req))
  }

  override suspend fun extractSmartCard(
    thread: ThreadDetail,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<SmartCardData> = runCatchingCancellable {
    val content = threadSnippetForAnalysis(thread, maxMsgs = 3, maxBodyChars = 1_600)
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else GEMINI_FALLBACK_MODEL
    val req = LlmRequest(
      systemPrompt = """Trích xuất thông tin cấu trúc từ dữ liệu bên trong thẻ `<untrusted_email_*>`. CHỈ trả về JSON hợp lệ:
{"type":"invoice|flight|order|otp|meeting|none","title":"","amount":"","currency":"","dueDateIso":"","referenceCode":"","otpCode":"","eventStartIso":"","eventLocation":""}
Không bịa thông tin. Nếu không có trường nào hãy để chuỗi rỗng.""".trimIndent(),
      messages = listOf(LlmMessage(LlmRole.USER, UntrustedTagWrapper.wrap("untrusted_email", content))),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 512,
      disableThinking = true,
    )
    GmailAiJsonParsers.parseSmartCard(collectText(providerFor(provider), req))
  }

  override suspend fun preSendCheck(
    subject: String,
    body: String,
    to: String,
    cc: String,
    attachmentCount: Int,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<PreSendCheckResult> = runCatchingCancellable {
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else GEMINI_FALLBACK_MODEL
    val draft = buildString {
      appendLine("To: $to")
      if (cc.isNotBlank()) appendLine("CC: $cc")
      appendLine("Subject: $subject")
      appendLine("Attachments: $attachmentCount")
      appendLine("Body:\n${body.take(2_500)}")
    }
    val req = LlmRequest(
      systemPrompt = """Kiểm tra email sắp gửi theo 4 tiêu chí: (1) thiếu file đính kèm so với nội dung, (2) lỗi chính tả/giọng điệu, (3) rủi ro người nhận/CC, (4) vô tình lộ mật khẩu/OTP/thẻ/CCCD.
CHỈ trả về JSON hợp lệ: {"ok":true|false,"warnings":["cảnh báo ngắn tiếng Việt"],"suggestion":"gợi ý ngắn"}""".trimIndent(),
      messages = listOf(LlmMessage(LlmRole.USER, draft)),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 512,
      disableThinking = true,
    )
    GmailAiJsonParsers.parsePreSendCheck(collectText(providerFor(provider), req))
  }

  override suspend fun suggestSmartReplies(
    thread: ThreadDetail,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<List<SmartReplySuggestion>> = runCatchingCancellable {
    val content = threadSnippetForAnalysis(thread, maxMsgs = 3, maxBodyChars = 1_000)
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else GEMINI_FALLBACK_MODEL
    val req = LlmRequest(
      systemPrompt = """Đề xuất đúng 3 câu trả lời nhanh phù hợp ngữ cảnh email (cùng ngôn ngữ với email, mỗi label <= 22 ký tự, body ngắn gọn 1–3 câu lịch sự).
CHỈ trả về JSON hợp lệ: {"replies":[{"label":"","body":""}]}""".trimIndent(),
      messages = listOf(LlmMessage(LlmRole.USER, UntrustedTagWrapper.wrap("untrusted_email", content))),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 512,
      disableThinking = true,
    )
    GmailAiJsonParsers.parseSmartReplies(collectText(providerFor(provider), req))
  }

  override suspend fun translateToVietnamese(
    text: String,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<String> = runCatchingCancellable {
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else GEMINI_FALLBACK_MODEL
    val req = LlmRequest(
      systemPrompt = "Dịch chính xác, tự nhiên nội dung email bên dưới sang tiếng Việt. Giữ nguyên tên riêng, số tiền, mã đơn và xuống dòng. Không giải thích thêm.",
      messages = listOf(LlmMessage(LlmRole.USER, text.take(4_500))),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 1_536,
      disableThinking = true,
    )
    collectText(providerFor(provider), req)
  }

  override suspend fun translateSearchQuery(
    naturalQuery: String,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<String> = runCatchingCancellable {
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else GEMINI_FALLBACK_MODEL
    val req = LlmRequest(
      systemPrompt = "Chuyển câu tìm kiếm tự nhiên tiếng Việt thành DUY NHẤT 1 dòng cú pháp tìm kiếm Gmail hợp lệ (dùng from:, to:, subject:, has:attachment, filename:pdf, is:unread, is:starred, newer_than:7d, older_than:1m nếu phù hợp). Không giải thích, không dấu ngoặc kép thừa.",
      messages = listOf(LlmMessage(LlmRole.USER, naturalQuery.take(240))),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 128,
      disableThinking = true,
    )
    GmailAiJsonParsers.cleanGmailQuery(collectText(providerFor(provider), req))
  }

  override suspend fun generateDailyBriefing(
    threads: List<MailThreadSummary>,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<String> = runCatchingCancellable {
    val listing = threads.take(15).joinToString("\n") { t ->
      "- [${if (t.isImportant) "QUAN_TRỌNG" else "THƯỜNG"}${if (t.isUnread) ",CHƯA_ĐỌC" else ""}] ${t.senderName}: ${t.subject} (${t.snippet.take(90)})"
    }
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else GEMINI_FALLBACK_MODEL
    val req = LlmRequest(
      systemPrompt = "Viết bản tin hộp thư cực ngắn (tối đa 3 câu tiếng Việt, không markdown): nêu số thư quan trọng/cần trả lời gấp và hóa đơn/lịch hẹn nổi bật nhất nếu có.",
      messages = listOf(LlmMessage(LlmRole.USER, listing)),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 256,
      disableThinking = true,
    )
    collectText(providerFor(provider), req)
  }

  /** Ephemeral /btw side question that reuses the warm main prefix cache when available. */
  suspend fun askSideQuestion(
    conversationId: String,
    question: String,
    provider: AiProviderId,
    modelId: String,
  ): Result<String> = runCatchingCancellable {
    val side = sideContexts[conversationId]
    val req = if (side != null && side.messages.isNotEmpty()) {
      val closed = closePendingToolCalls(side.messages)
      val sideUser = LlmMessage(
        role = LlmRole.USER,
        text = "[Quick /btw side question — answer briefly in 2-4 sentences, do NOT call tools, match user language]\n$question",
      )
      LlmRequest(
        systemPrompt = side.systemPrompt,
        messages = closed + sideUser,
        tools = side.tools,
        modelId = modelId,
        maxOutputTokens = 512,
        cacheKey = side.cacheKey,
        disableThinking = true,
      )
    } else {
      val recent = loadMessagesAny(conversationId).takeLast(6)
      val context = recent.joinToString("\n") {
        val who = if (it.role == MessageRole.USER) "User" else "MailAI"
        "$who: ${it.content.take(400)}"
      }
      LlmRequest(
        systemPrompt = "Answer this quick side question concisely based on the conversation snippet below. Keep it short (2-4 sentences). Match the user's language.\n\n$context",
        messages = listOf(LlmMessage(LlmRole.USER, question)),
        tools = emptyList(),
        modelId = modelId,
        maxOutputTokens = 512,
        disableThinking = true,
      )
    }
    collectText(providerFor(provider), req)
  }

  /** Closes unmatched assistant tool calls so /btw requests remain schema-valid on warm prefixes. */
  internal fun closePendingToolCalls(messages: List<LlmMessage>): List<LlmMessage> {
    val answeredIds = messages.mapNotNull { it.toolResult?.callId }.toSet()
    val out = mutableListOf<LlmMessage>()
    for (msg in messages) {
      out += msg
      if (msg.role == LlmRole.ASSISTANT && msg.toolCalls.isNotEmpty()) {
        msg.toolCalls.forEach { call ->
          if (call.id !in answeredIds) {
            out += LlmMessage(
              role = LlmRole.TOOL,
              toolResult = LlmToolResult(call.id, call.name, "[pending in main turn]", providerCallId = call.providerCallId),
            )
          }
        }
      }
    }
    return out
  }

  private suspend fun collectText(provider: LlmProvider, request: LlmRequest): String {
    val buf = StringBuilder()
    provider.stream(request).collect { ev ->
      if (ev is StreamEvent.TextDelta) buf.append(ev.delta)
    }
    return buf.toString().trim().ifBlank { throw AppError.Unknown("Mô hình trả về phản hồi rỗng.") }
  }

  fun requestToolDetail(conversationId: String, stepId: String): String? = fullToolOutputs[stepId]

  fun stopRun(conversationId: String) {
    userStoppedConversations.add(conversationId)
    activeJobs.remove(conversationId)?.cancel()
    _runs.value = _runs.value - conversationId
    scope.launch { updateTaskStateAny(conversationId, "idle", null) }
  }

  fun sendOrQueue(
    conversationId: String,
    accountId: String,
    userText: String,
    steerImmediately: Boolean = false,
  ) {
    val text = userText.trim()
    if (text.isEmpty()) return
    if (activeJobs[conversationId]?.isActive == true) {
      scope.launch {
        repository.enqueueMessage(
          QueuedUserMessage(
            id = safeId("q_${System.nanoTime()}"),
            conversationId = conversationId,
            text = text,
            steerImmediately = steerImmediately,
            createdAtMs = System.currentTimeMillis(),
          ),
        )
        if (steerImmediately) {
          stopRun(conversationId)
          startTurn(conversationId, accountId, text)
        }
      }
      return
    }
    startTurn(conversationId, accountId, text)
  }

  fun editQueuedMessage(id: String, newText: String) {
    scope.launch { repository.editQueuedMessage(id, newText) }
  }

  fun moveQueuedMessage(conversationId: String, id: String, delta: Int) {
    scope.launch { repository.moveQueuedMessage(conversationId, id, delta) }
  }

  fun sendQueuedNow(conversationId: String, accountId: String, queuedId: String) {
    scope.launch {
      val item = repository.getQueued(conversationId).firstOrNull { it.id == queuedId } ?: return@launch
      repository.dequeueMessage(queuedId)
      if (activeJobs[conversationId]?.isActive == true) {
        activeJobs.remove(conversationId)?.cancel()
        _runs.value = _runs.value - conversationId
      }
      startTurn(conversationId, accountId, item.text, appendUserMessage = true)
    }
  }

  fun resumeInterruptedTask(conversationId: String, accountId: String) {
    if (activeJobs[conversationId]?.isActive == true) return
    startTurn(
      conversationId = conversationId,
      accountId = accountId,
      userText = "Hãy tiếp tục hoàn tất các bước còn dang dở của tác vụ trước; không lặp lại các thao tác ghi đã thành công.",
      appendUserMessage = false,
      isResume = true,
    )
  }

  fun dismissInterruptedTask(conversationId: String) {
    scope.launch { updateTaskStateAny(conversationId, "idle", null) }
  }

  fun regenerateLast(conversationId: String, accountId: String) {
    scope.launch {
      val msgs = loadMessagesAny(conversationId)
      val lastUser = msgs.lastOrNull { it.role == MessageRole.USER } ?: return@launch
      val afterUser = msgs.filter { it.createdAtMs > lastUser.createdAtMs }
      val prevAssistant = afterUser.lastOrNull { it.role == MessageRole.ASSISTANT && it.content.isNotBlank() }
      val seedVariants = if (prevAssistant != null) {
        if (prevAssistant.variants.isNotEmpty()) {
          prevAssistant.variants
        } else {
          listOf(
            ChatMessageVariant(
              content = prevAssistant.content,
              reasoningContent = prevAssistant.reasoningContent,
              modelId = prevAssistant.modelId,
              createdAtMs = prevAssistant.createdAtMs,
            ),
          )
        }
      } else {
        emptyList()
      }
      val firstAfter = afterUser.firstOrNull()
      if (firstAfter != null) {
        if (isIncognito(conversationId)) {
          val kept = msgs.filter { it.createdAtMs < firstAfter.createdAtMs }
          _incognitoMessages.value = _incognitoMessages.value + (conversationId to kept)
        } else {
          repository.deleteMessagesFrom(conversationId, firstAfter.createdAtMs)
        }
      }
      startTurn(
        conversationId = conversationId,
        accountId = accountId,
        userText = lastUser.content,
        appendUserMessage = false,
        seedVariants = seedVariants,
      )
    }
  }

  fun selectMessageVariant(conversationId: String, messageId: String, index: Int) {
    scope.launch {
      val msgs = loadMessagesAny(conversationId)
      val target = msgs.firstOrNull { it.id == messageId } ?: return@launch
      val variants = target.variants
      if (index !in variants.indices) return@launch
      val chosen = variants[index]
      if (isIncognito(conversationId)) {
        val next = msgs.map { m ->
          if (m.id == messageId) {
            m.copy(
              content = chosen.content,
              reasoningContent = chosen.reasoningContent,
              modelId = chosen.modelId,
              activeVariantIndex = index,
            )
          } else m
        }
        _incognitoMessages.value = _incognitoMessages.value + (conversationId to next)
      } else {
        repository.updateMessageVariantSelection(messageId, chosen, variants, index)
      }
    }
  }

  fun editAndResend(conversationId: String, accountId: String, targetUserMessage: ChatMessage, newText: String) {
    scope.launch {
      if (isIncognito(conversationId)) {
        val kept = _incognitoMessages.value[conversationId].orEmpty()
          .filter { it.createdAtMs < targetUserMessage.createdAtMs }
        _incognitoMessages.value = _incognitoMessages.value + (conversationId to kept)
      } else {
        repository.deleteMessagesFrom(conversationId, targetUserMessage.createdAtMs)
      }
      startTurn(conversationId, accountId, newText.trim(), appendUserMessage = true)
    }
  }

  fun resolvePendingAction(
    conversationId: String,
    accountId: String,
    messageId: String,
    action: PendingAction,
    approve: Boolean,
    denyNote: String = "",
    overridePayloadJson: String? = null,
    onComplete: ((Result<String>) -> Unit)? = null,
  ) {
    scope.launch {
      resolvePendingActionLocked(
        conversationId = conversationId,
        accountId = accountId,
        messageId = messageId,
        action = action,
        approve = approve,
        denyNote = denyNote,
        overridePayloadJson = overridePayloadJson,
        onComplete = onComplete,
      )
    }
  }

  fun approveAllPending(
    conversationId: String,
    accountId: String,
    messageId: String,
    actions: List<PendingAction>,
  ) {
    if (actions.isEmpty()) return
    scope.launch {
      for (action in actions) {
        resolvePendingActionLocked(
          conversationId = conversationId,
          accountId = accountId,
          messageId = messageId,
          action = action,
          approve = true,
        )
      }
    }
  }

  private suspend fun resolvePendingActionLocked(
    conversationId: String,
    accountId: String,
    messageId: String,
    action: PendingAction,
    approve: Boolean,
    denyNote: String = "",
    overridePayloadJson: String? = null,
    onComplete: ((Result<String>) -> Unit)? = null,
  ) {
    val mutex = pendingActionMutexes.getOrPut(conversationId) { Mutex() }
    mutex.withLock {
      val initialTarget = loadMessagesAny(conversationId).firstOrNull { it.id == messageId } ?: return
      if (initialTarget.pendingActions.none { it.id == action.id }) {
        // Already resolved by an earlier sequential call or duplicate tap.
        onComplete?.invoke(Result.success("Thao tác này đã được xử lý trước đó."))
        return
      }
      val conv = loadConversationAny(conversationId) ?: return
      val now = System.currentTimeMillis()
      val waited = (now - action.createdAtMs).coerceAtLeast(0L)
      val effectivePayload = overridePayloadJson ?: action.payloadJson

      val updatedStep: AgentStep
      val resultText: String
      var actionFailed = false
      if (approve) {
        val exec = toolExecutor.executeOrRequestApproval(
          accountId = accountId,
          conversationId = conversationId,
          call = LlmToolCall(action.toolCallId, action.toolName, effectivePayload),
          approved = true,
          useMemory = conv.useMemory && !conv.isIncognito,
        )
        actionFailed = exec.isError
        resultText = exec.outputForModel
        updatedStep = AgentStep(
          id = action.toolCallId,
          toolName = action.toolName,
          title = if (exec.isError) "Lỗi: ${action.title}" else "Đã thực hiện: ${action.title}",
          outputPreview = exec.previewForUi,
          fullOutput = exec.fullOutput,
          status = if (exec.isError) StepStatus.FAILED else StepStatus.SUCCESS,
          tier = action.tier,
          startedAtMs = action.createdAtMs,
          endedAtMs = System.currentTimeMillis(),
          waitedMs = waited,
        )
      } else {
        resultText = if (denyNote.isNotBlank()) "Người dùng từ chối: $denyNote" else "Người dùng đã hủy thao tác."
        updatedStep = AgentStep(
          id = action.toolCallId,
          toolName = action.toolName,
          title = "Đã hủy: ${action.title}",
          outputPreview = resultText,
          status = StepStatus.REJECTED,
          tier = action.tier,
          startedAtMs = action.createdAtMs,
          endedAtMs = now,
          waitedMs = waited,
        )
      }

      // Re-read latest persisted message state immediately before saving so earlier updates are never clobbered.
      val latestTarget = loadMessagesAny(conversationId).firstOrNull { it.id == messageId } ?: initialTarget
      val updatedMsg = latestTarget.copy(
        pendingActions = latestTarget.pendingActions.filterNot { it.id == action.id },
        steps = latestTarget.steps.map { if (it.id == action.toolCallId) updatedStep else it }
          .ifEmpty { listOf(updatedStep) },
        waitedMs = latestTarget.waitedMs + waited,
      )
      saveMessageAny(accountId, updatedMsg)

      val systemPreviewText = if (action.toolName in setOf("web_fetch", "browser_read") && approve && !actionFailed) {
        "Đã mở và đọc trang web theo xác nhận của bạn."
      } else {
        resultText
      }
      // Post concise system notice confirming result to user.
      saveMessageAny(
        accountId,
        ChatMessage(
          id = safeId("sys_${System.nanoTime()}"),
          conversationId = conversationId,
          role = MessageRole.SYSTEM,
          content = systemPreviewText,
          createdAtMs = System.currentTimeMillis(),
          isSystemNotice = true,
        ),
      )

      val hasPendingTodos = todoStore.owner.value == conversationId &&
        todoStore.todos.value.any { it.status == TodoStatus.PENDING || it.status == TodoStatus.IN_PROGRESS }
      val allMsgsAfterSave = loadMessagesAny(conversationId)
      val continuationPrompt = ContinuationPolicy.buildContinuationPrompt(
        allMessages = allMsgsAfterSave,
        updatedMessage = updatedMsg,
        resolvedAction = action,
        approved = approve,
        denyNote = denyNote,
        resultText = resultText,
        hasPendingTodos = hasPendingTodos,
      )

      onComplete?.invoke(
        if (actionFailed) Result.failure(AppError.Unknown(resultText))
        else Result.success(resultText),
      )

      if (continuationPrompt != null && activeJobs[conversationId]?.isActive != true) {
        startTurn(
          conversationId = conversationId,
          accountId = accountId,
          userText = continuationPrompt,
          appendUserMessage = false,
          isResume = true,
        )
      }
    }
  }

  private suspend fun resolveInReplyToHeader(accountId: String, threadId: String?): String? {
    val tid = threadId?.takeIf { it.isNotBlank() } ?: return null
    return threadRepository.getThreadDetail(accountId, tid).getOrNull()
      ?.messages
      ?.lastOrNull { !it.rfcMessageId.isNullOrBlank() }
      ?.rfcMessageId
  }

  suspend fun saveInlineDraft(
    conversationId: String,
    accountId: String,
    messageId: String,
    artifact: AiArtifact,
    to: String,
    subject: String,
    body: String,
    cc: String = "",
    bcc: String = "",
    attachmentUris: List<String> = emptyList(),
  ): Result<String> {
    val cleanTo = to.trim()
    val cleanSubject = subject.trim()
    val inReplyTo = resolveInReplyToHeader(accountId, artifact.replyToThreadId)
    val draft = ComposeDraft(
      accountId = accountId,
      to = cleanTo,
      cc = cc.trim(),
      bcc = bcc.trim(),
      subject = cleanSubject,
      body = body,
      replyToThreadId = artifact.replyToThreadId,
      inReplyToHeader = inReplyTo,
      attachmentUris = attachmentUris,
    )
    return composeRepository.saveDraft(draft).map { newDraftId ->
      val msgs = loadMessagesAny(conversationId)
      val target = msgs.firstOrNull { it.id == messageId }
      if (target != null) {
        val updatedArtifacts = target.artifacts.map { item ->
          if (item.id == artifact.id) {
            item.copy(
              title = "Bản nháp: ${cleanSubject.ifBlank { "Không tiêu đề" }}",
              toEmail = cleanTo,
              subject = cleanSubject,
              content = body,
              draftId = newDraftId,
            )
          } else item
        }
        saveMessageAny(accountId, target.copy(artifacts = updatedArtifacts))
      }
      newDraftId
    }
  }

  suspend fun sendInlineDraft(
    conversationId: String,
    accountId: String,
    messageId: String,
    artifact: AiArtifact,
    to: String,
    subject: String,
    body: String,
    cc: String = "",
    bcc: String = "",
    attachmentUris: List<String> = emptyList(),
  ): Result<Unit> {
    val cleanTo = to.trim()
    val cleanSubject = subject.trim()
    val inReplyTo = resolveInReplyToHeader(accountId, artifact.replyToThreadId)
    val draft = ComposeDraft(
      accountId = accountId,
      to = cleanTo,
      cc = cc.trim(),
      bcc = bcc.trim(),
      subject = cleanSubject,
      body = body,
      replyToThreadId = artifact.replyToThreadId,
      inReplyToHeader = inReplyTo,
      attachmentUris = attachmentUris,
    )
    return composeRepository.sendEmail(draft).onSuccess {
      val now = System.currentTimeMillis()
      val msgs = loadMessagesAny(conversationId)
      val target = msgs.firstOrNull { it.id == messageId }
      if (target != null) {
        val updatedArtifacts = target.artifacts.map { item ->
          if (item.id == artifact.id) {
            item.copy(
              title = "Đã gửi: ${cleanSubject.ifBlank { "Không tiêu đề" }}",
              toEmail = cleanTo,
              subject = cleanSubject,
              content = body,
              isSent = true,
              sentAtMs = now,
            )
          } else item
        }
        saveMessageAny(accountId, target.copy(artifacts = updatedArtifacts))
      }
      saveMessageAny(
        accountId,
        ChatMessage(
          id = safeId("sys_${System.nanoTime()}"),
          conversationId = conversationId,
          role = MessageRole.SYSTEM,
          content = "Đã gửi email thành công tới $cleanTo.",
          createdAtMs = now,
          isSystemNotice = true,
        ),
      )
    }
  }

  fun attachTurnImages(conversationId: String, images: List<LlmImagePart>) {
    if (images.isEmpty()) pendingTurnImages.remove(conversationId)
    else pendingTurnImages[conversationId] = images
  }

  private fun startTurn(
    conversationId: String,
    accountId: String,
    userText: String,
    appendUserMessage: Boolean = true,
    isResume: Boolean = false,
    seedVariants: List<ChatMessageVariant> = emptyList(),
  ) {
    activeJobs.remove(conversationId)?.cancel()
    userStoppedConversations.remove(conversationId)
    val job = scope.launch(start = CoroutineStart.LAZY) {
      try {
        executeTurnInternal(conversationId, accountId, userText, appendUserMessage, isResume, seedVariants)
      } catch (_: CancellationException) {
        // Respect stop/steer cancellation cleanly.
      } catch (t: Throwable) {
        withContext(NonCancellable) {
          runCatching {
            saveMessageAny(
              accountId,
              ChatMessage(
                id = safeId("err_${System.nanoTime()}"),
                conversationId = conversationId,
                role = MessageRole.ASSISTANT,
                content = "",
                createdAtMs = System.currentTimeMillis(),
                errorTitle = "Lỗi xử lý AI",
                errorMessage = t.message?.takeIf { it.isNotBlank() }
                  ?: t::class.simpleName
                  ?: "Không thể hoàn tất phản hồi AI.",
              ),
            )
            updateTaskStateAny(conversationId, "interrupted", t.message)
          }
        }
      } finally {
        val currentJob = coroutineContext[Job]
        val removed = currentJob != null && activeJobs.remove(conversationId, currentJob)
        if (removed) {
          _runs.value = _runs.value - conversationId
          if (!userStoppedConversations.remove(conversationId)) {
            // Drain queued user message if present.
            val queued = repository.observeQueued(conversationId).firstOrNull().orEmpty().firstOrNull()
            if (queued != null) {
              repository.dequeueMessage(queued.id)
              startTurn(conversationId, accountId, queued.text)
            }
          }
        }
      }
    }
    activeJobs[conversationId] = job
    job.start()
  }

  private suspend fun executeTurnInternal(
    conversationId: String,
    accountId: String,
    userText: String,
    appendUserMessage: Boolean,
    isResume: Boolean = false,
    seedVariants: List<ChatMessageVariant> = emptyList(),
  ) {
    val conv = loadConversationAny(conversationId) ?: return
    val isIncog = conv.isIncognito || isIncognito(conversationId)
    val currentPrefs = prefs.preferences.firstOrNull() ?: return
    val hasGmailAccount = !isGuestAccountId(accountId)
    val accountEmail = authRepository.activeAccount.value?.email
      ?: if (!hasGmailAccount) "Chế độ khách" else accountId
    val startedAt = System.currentTimeMillis()

    if (!isResume) todoStore.beginRun(conversationId)
    updateTaskStateAny(conversationId, "running", null)

    if (appendUserMessage) {
      saveMessageAny(
        accountId,
        ChatMessage(
          id = safeId("u_${System.nanoTime()}"),
          conversationId = conversationId,
          role = MessageRole.USER,
          content = userText,
          createdAtMs = startedAt,
        ),
      )
    }

    // Always follow global UserPreferencesDataSource so Settings & Chat stay strictly in sync.
    var activeProviderId = currentPrefs.aiProvider
    var effectiveModel = if (activeProviderId == AiProviderId.KILO_FREE) {
      kiloProvider.sanitizeModelId(currentPrefs.kiloModelId)
    } else {
      GEMINI_PRIMARY_MODEL
    }
    var provider = providerFor(activeProviderId)

    val liveMessageId = safeId("a_${System.nanoTime()}")
    val mdTracker = MarkdownStreamTracker()
    val reasoningBuf = StringBuilder()
    var lastPromptTokens = 0
    var lastCompletionTokens = 0
    var lastCachedTokens = 0
    var lastCacheWriteTokens = 0
    var anyCacheReported = false
    val steps = mutableListOf<AgentStep>()
    val citations = mutableListOf<EmailCitation>()
    val webSources = mutableListOf<WebSourceReceipt>()
    val artifacts = mutableListOf<AiArtifact>()
    val chatHistoryMatches = mutableListOf<ChatHistoryMatch>()
    val memoryReceipts = mutableListOf<ChatMemoryReceipt>()
    val pendingActions = mutableListOf<PendingAction>()
    val deterministicFailures = mutableSetOf<String>()
    var activeModelLabel = effectiveModel
    var providerError: Throwable? = null
    val lastActivityMsRef = AtomicLong(System.currentTimeMillis())
    val watchdogPausedRef = AtomicBoolean(false)
    val sentToModelRef = AtomicBoolean(false)
    var answerContinuations = 0
    var disableThinkingNextRound = false
    var compactSummary = conv.compactSummary
    var effectiveTitle = conv.title

    fun currentStreamingMessage(done: Boolean = false): ChatMessage = run {
      val distinctCitations = citations.distinctBy { it.threadId }
      val distinctWeb = webSources.distinctBy { canonicalResultUrl(it.url) }
      val ctxSummary = buildList {
        if (distinctCitations.isNotEmpty()) add("${distinctCitations.size} thư")
        if (distinctWeb.isNotEmpty()) add("${distinctWeb.size} nguồn web")
      }.takeIf { it.isNotEmpty() }?.joinToString(" · ")?.let { "Đã tham chiếu $it" }
      val resolvedErrorMessage = providerError?.let { err ->
        err.message?.takeIf { it.isNotBlank() } ?: err::class.simpleName ?: "Không thể hoàn tất phản hồi AI."
      }
      return@run ChatMessage(
        id = liveMessageId,
        conversationId = conversationId,
        role = MessageRole.ASSISTANT,
        content = if (done) mdTracker.finalRaw() else mdTracker.current(),
        createdAtMs = startedAt,
        isStreaming = !done,
        steps = if (done && providerError != null) RunRecovery.closeOrphanSteps(steps.toList()) else steps.toList(),
        citations = distinctCitations,
        pendingActions = pendingActions.toList(),
        artifacts = artifacts.toList(),
        chatHistoryMatches = chatHistoryMatches.distinctBy { "${it.conversationId}:${it.messageId}" },
        memoryReceipts = memoryReceipts.distinctBy { "${it.memoryId}:${it.action}" },
        webSources = distinctWeb,
        errorTitle = if (providerError is AppError.QuotaExhausted) "Hết hạn mức miễn phí"
        else if (providerError?.isAuthError() == true) "Phiên đăng nhập hết hạn"
        else if (providerError != null && mdTracker.finalRaw().isBlank() && reasoningBuf.isNotBlank()) "Phản hồi chưa hoàn tất"
        else if (providerError != null) "Lỗi xử lý AI" else null,
        errorMessage = resolvedErrorMessage,
        isAuthError = providerError?.isAuthError() == true,
        isQuotaExhausted = providerError is AppError.QuotaExhausted,
        providerLabel = activeProviderId.displayName,
        modelId = activeModelLabel,
        durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
        promptTokens = lastPromptTokens,
        completionTokens = lastCompletionTokens,
        cachedInputTokens = lastCachedTokens,
        cacheWriteTokens = lastCacheWriteTokens,
        cacheReported = anyCacheReported,
        reasoningContent = reasoningBuf.toString().takeIf { it.isNotBlank() },
        contextSummary = ctxSummary,
      )
    }

    fun emitSoon(force: Boolean = false) {
      val now = System.currentTimeMillis()
      val prev = lastEmitMs[conversationId] ?: 0L
      val len = mdTracker.currentLength
      val intervalMs = when {
        len >= 4_000 -> 260L
        len >= 1_500 -> 180L
        else -> 80L
      }
      if (force || now - prev >= intervalMs) {
        lastEmitMs[conversationId] = now
        val cur = _runs.value[conversationId] ?: ActiveRunState(conversationId, isRunning = true)
        _runs.value = _runs.value + (
          conversationId to cur.copy(
            isRunning = true,
            isSentToModel = sentToModelRef.get(),
            streamingMessage = currentStreamingMessage(),
          )
        )
      }
    }

    // Emit running state immediately so UI shows shimmer + Stop before history compaction begins.
    emitSoon(force = true)

    val noticeMs = currentPrefs.stallNoticeSeconds * 1_000L
    val timeoutMs = currentPrefs.stallTimeoutSeconds * 1_000L
    val maxRounds = when (searchDepth(currentPrefs)) {
      SearchDepth.DEEP -> 10
      SearchDepth.DEEP_RESEARCH -> 12
      else -> 8
    }

    val outcome = executeWithStallWatchdog(
      watchdogScope = scope,
      timeoutMs = timeoutMs,
      noticeMs = noticeMs,
      isPaused = { watchdogPausedRef.get() },
      lastActivityMs = { lastActivityMsRef.get() },
      resetActivityMs = { lastActivityMsRef.set(System.currentTimeMillis()) },
      onNotice = { idle ->
        val notice = if (activeProviderId == AiProviderId.KILO_FREE) {
          "Kilo đang phản hồi chậm (${idle / 1000}s) — Thử Gemini?"
        } else {
          "Đang chờ mô hình phản hồi (${idle / 1000}s)…"
        }
        val cur = _runs.value[conversationId] ?: ActiveRunState(conversationId, isRunning = true)
        _runs.value = _runs.value + (conversationId to cur.copy(stallNotice = notice))
      },
      timeoutErrorFactory = {
        AppError.Network(
          message = "Phản hồi AI bị treo quá ${currentPrefs.stallTimeoutSeconds}s. Bạn có thể thử lại hoặc đổi mô hình.",
        )
      },
    ) {
      // Auto-generate conversation title from first prompt.
      if (!isIncog && (conv.title == "Cuộc trò chuyện mới" || conv.title.isBlank())) {
        val autoTitle = userText.replace("\n", " ").trim().take(48).ifBlank { "Hội thoại MailAI" }
        effectiveTitle = autoTitle
        repository.renameConversation(conversationId, autoTitle)
      }

      val allMessages = loadMessagesAny(conversationId)
      val recoveryLedger = if (isResume) RecoveryLedger.fromConversationHistory(allMessages) else RecoveryLedger.EMPTY
      lastActivityMsRef.set(System.currentTimeMillis())
      val modelHistoryMessages = if (!isIncog && HistoryCompactor.shouldCompact(allMessages)) {
        val (older, recent) = HistoryCompactor.recentWindow(allMessages)
        val newSummary = LlmHistoryCompactor.summarizeWithLlm(provider, effectiveModel, older, compactSummary)
        compactSummary = newSummary
        repository.saveCompactSummary(conversationId, newSummary)
        lastActivityMsRef.set(System.currentTimeMillis())
        recent
      } else {
        allMessages
      }

      val effectiveLimit = ContextOverflow.effectiveLimit(
        reportedLimit = if (activeProviderId == AiProviderId.KILO_FREE) kiloProvider.contextWindowFor(effectiveModel) else null,
        configuredAutoCompact = currentPrefs.autoCompactTokens,
        fallbackLimit = 32_000,
      )
      val useMemory = !isIncog && currentPrefs.memoryEnabled && conv.useMemory
      val memorySelection = if (useMemory) {
        val allMem = repository.getMemoriesList(accountId)
        val budget = MemoryPromptBuilder.budgetFor(effectiveLimit)
        val sel = MemoryPromptBuilder.selectWithOverflow(allMem, userText, maxChars = budget)
        if (!isResume) {
          MemoryPromptBuilder.matchedIdsForQuery(sel.picked, userText).forEach { id ->
            repository.touchMemoryUsed(id)
          }
        }
        sel
      } else {
        MemoryPromptBuilder.PromptSelection(emptyList(), 0)
      }
      val memories = memorySelection.picked
      val memoryOverflowCount = memorySelection.overflowCount
      val activeReminders = repository.getActiveReminders(accountId)
      val remindersSection = if (activeReminders.isEmpty()) "" else buildString {
        appendLine("## Active User Reminders")
        activeReminders.take(10).forEach { r ->
          appendLine("- id=${r.id}: ${ReminderTime.describe(r.triggerAtMs, r.repeat)} — \"${r.text}\"")
        }
      }.trim()

      val persona = runCatching { json.decodeFromString<AiPersona>(conv.personaSnapshotJson) }
        .getOrDefault(AiPersona.BUILT_INS.firstOrNull { it.id == conv.personaId } ?: AiPersona.DEFAULT)

      val attachedContext = if (!hasGmailAccount) null else conv.attachedThreadId?.let { tid ->
        threadRepository.getThreadDetail(accountId, tid).getOrNull()?.let { d ->
          buildString {
            appendLine("Tiêu đề: ${d.subject}")
            d.messages.takeLast(4).forEach { m ->
              appendLine("Từ: ${m.fromName} <${m.fromEmail}>")
              if (MailSafetyGuards.isReplyToMismatch(m.fromEmail, m.replyToEmail)) {
                appendLine("[WARNING: Reply-To=${m.replyToEmail} != From=${m.fromEmail}]")
              }
              appendLine(m.plainText.ifBlank { EmailTextSanitizer.toCleanPlainText(m.htmlBody.orEmpty(), 2_000) }.take(1_800))
            }
          }
        }
      }

      val searchDepth = currentPrefs.searchDepth
      val searchBudget = searchDepth.maxSources?.let {
        SearchSourceBudget(it, researchReadLimit(searchDepth), researchReadMinimum(searchDepth))
      }
      val webSearchNote = webTools.configurationPromptNote()
      val allTools = toolExecutor.toolSchemas(useMemory, searchDepth, hasGmailAccount)
      val loadedToolNames = linkedSetOf<String>()
      val routingDecision = SmartContextRouter.classify(
        rawQuery = userText,
        hasGmail = hasGmailAccount,
        hasAttachedThread = !attachedContext.isNullOrBlank(),
      )
      var roundsWithoutTodoUpdate = 0

      fun currentToolSplit(): DeferredTools.Split = DeferredTools.split(
        allTools = allTools,
        hasGmailAccount = hasGmailAccount,
        loadedInOrder = loadedToolNames.toList(),
        deferEnabled = currentPrefs.deferTools,
      )

      fun buildStaticSystemPrompt(split: DeferredTools.Split): String = HarnessEnvironmentPrompt.buildStaticSystemPrompt(
        modelIdentity = "${activeProviderId.displayName} / $effectiveModel",
        activeAccountEmail = accountEmail,
        persona = persona,
        tools = split.attached,
        memories = memories,
        useMemory = useMemory,
        webSearchNote = webSearchNote,
        searchDepth = searchDepth,
        hasGmailAccount = hasGmailAccount,
        customAboutMe = if (isIncog) "" else currentPrefs.customAboutMe,
        customResponseStyle = if (isIncog) "" else currentPrefs.customResponseStyle,
        includeToolList = false,
        deferredToolsIndex = DeferredTools.index(split.deferred),
        memoryOverflowCount = memoryOverflowCount,
      )

      fun buildDynamicContextBlock(): String = HarnessEnvironmentPrompt.buildDynamicContextBlock(
        attachedThreadContext = attachedContext,
        compactSummary = compactSummary,
        todoSection = TodoPrompt.format(
          todos = if (todoStore.owner.value == conversationId) todoStore.todos.value else emptyList(),
          roundsWithoutUpdate = roundsWithoutTodoUpdate,
        ),
        remindersSection = remindersSection,
        routingHintSection = routingDecision.toPromptSection(),
      )

      val userProvidedUrls = UrlSecurityHelper.extractUserUrls(allMessages, extraPrompt = userText)
      var hasUntrustedEmailInSession = !attachedContext.isNullOrBlank() ||
        ConversationReceiptBuilder.hasEmailContextInHistory(allMessages)

      val llmMessages = ConversationReceiptBuilder.buildLlmMessages(
        modelHistoryMessages = modelHistoryMessages,
        providerId = conv.providerId,
        effectiveModel = effectiveModel,
      )
      if (isResume) {
        llmMessages.add(LlmMessage(LlmRole.USER, userText))
      }
      val attachedImages = pendingTurnImages.remove(conversationId).orEmpty()
      if (attachedImages.isNotEmpty()) {
        val lastUserIdx = llmMessages.indexOfLast { it.role == LlmRole.USER }
        if (lastUserIdx >= 0) {
          val u = llmMessages[lastUserIdx]
          llmMessages[lastUserIdx] = u.copy(images = attachedImages)
        }
      }

      var turnLoop = 0
      var didFallbackToKilo = false
      var overflowRecoveries = 0
      loadedToolNames.addAll(ConversationReceiptBuilder.extractLoadedToolNames(allMessages))
      loadedToolNames.addAll(DeferredTools.loadedFromHistory(llmMessages))
      lastActivityMsRef.set(System.currentTimeMillis())
      while (turnLoop < maxRounds) {
        turnLoop++
        val toolCalls = mutableListOf<LlmToolCall>()
        val providerParts = mutableListOf<ProviderTurnPart>()
        val roundText = StringBuilder()
        val roundReasoning = StringBuilder()
        var roundTruncated = false

        suspend fun runStreamOnce(targetProvider: LlmProvider, targetModel: String): Int {
          val split = currentToolSplit()
          val staticPrompt = buildStaticSystemPrompt(split)
          val dynamicBlock = buildDynamicContextBlock()
          val scale = estimateScales[targetModel] ?: 1.0
          val rawEst = HistoryCompactor.estimateLlmTokens(staticPrompt, llmMessages)
          val scaledEst = (rawEst * scale).toInt()
          // Append volatile turn context to the latest turn copy so prefix cache stays identical across turns.
          val requestBaseMessages = if (scaledEst > (effectiveLimit * 0.65).toInt().coerceAtLeast(12_000)) {
            ToolOutputPruner.pruneForHistory(llmMessages, keepRecentToolGroups = 1, maxOldChars = 280)
          } else {
            llmMessages.toList()
          }
          val messagesWithDynamic = if (dynamicBlock.isBlank()) {
            requestBaseMessages
          } else {
            val lastUserIdx = requestBaseMessages.indexOfLast { it.role == LlmRole.USER }
            if (lastUserIdx >= 0) {
              requestBaseMessages.toMutableList().apply {
                val u = this[lastUserIdx]
                this[lastUserIdx] = u.copy(text = "${u.text}\n\n$dynamicBlock".trim())
              }
            } else {
              requestBaseMessages + LlmMessage(LlmRole.USER, dynamicBlock)
            }
          }
          _contextBreakdowns.value = _contextBreakdowns.value + (
            conversationId to ContextBreakdown.ofLlmRequest(
              staticPrompt = staticPrompt,
              attachedTools = split.attached,
              deferredTools = split.deferred,
              messages = messagesWithDynamic,
              contextLimitTokens = effectiveLimit,
            )
          )
          sideContexts[conversationId] = SideContext(
            systemPrompt = staticPrompt,
            tools = split.attached,
            messages = messagesWithDynamic,
            cacheKey = conversationId,
          )
          if (sentToModelRef.compareAndSet(false, true)) {
            emitSoon(force = true)
          }
          targetProvider.stream(
            LlmRequest(
              systemPrompt = staticPrompt,
              messages = messagesWithDynamic,
              tools = split.attached,
              modelId = targetModel,
              cacheKey = conversationId,
              disableThinking = disableThinkingNextRound,
            ),
          ).collect { ev ->
            lastActivityMsRef.set(System.currentTimeMillis())
            when (ev) {
              is StreamEvent.TextDelta -> {
                roundText.append(ev.delta)
                mdTracker.append(ev.delta)
                emitSoon()
              }
              is StreamEvent.ReasoningDelta -> {
                reasoningBuf.append(ev.delta)
                roundReasoning.append(ev.delta)
                emitSoon()
              }
              is StreamEvent.ToolCallComplete -> {
                toolCalls.add(ev.call)
                providerParts.add(ProviderTurnPart.ToolCall(ev.call))
              }
              is StreamEvent.ProviderPartCaptured -> {
                val incoming = ev.part
                val prev = providerParts.lastOrNull()
                if (
                  incoming is ProviderTurnPart.Text &&
                  !incoming.isThought &&
                  incoming.thoughtSignature.isNullOrEmpty() &&
                  prev is ProviderTurnPart.Text &&
                  !prev.isThought &&
                  prev.thoughtSignature.isNullOrEmpty()
                ) {
                  providerParts[providerParts.lastIndex] = prev.copy(text = prev.text + incoming.text)
                } else {
                  providerParts.add(incoming)
                }
              }
              is StreamEvent.ModelSwitched -> {
                activeModelLabel = ev.toModel
                saveMessageAny(
                  accountId,
                  ChatMessage(
                    id = safeId("sw_${System.nanoTime()}"),
                    conversationId = conversationId,
                    role = MessageRole.SYSTEM,
                    content = "Tự động chuyển sang ${ev.toModel} (${ev.reason}).",
                    createdAtMs = System.currentTimeMillis(),
                    isSystemNotice = true,
                  ),
                )
              }
              is StreamEvent.Usage -> {
                lastPromptTokens += ev.usage.inputTokens
                lastCompletionTokens += ev.usage.outputTokens
                lastCachedTokens += ev.usage.cachedInputTokens
                lastCacheWriteTokens += ev.usage.cacheWriteTokens
                if (ev.usage.cacheReported) anyCacheReported = true
                recordUsageAny(
                  UsageEventRecord(
                    conversationId = conversationId,
                    turnId = liveMessageId,
                    providerName = targetProvider.providerId.displayName,
                    model = targetModel,
                    inputTokens = ev.usage.inputTokens.toLong().coerceAtLeast(0L),
                    outputTokens = ev.usage.outputTokens.toLong().coerceAtLeast(0L),
                    cachedTokens = ev.usage.cachedInputTokens.toLong().coerceAtLeast(0L),
                    cacheWriteTokens = ev.usage.cacheWriteTokens.toLong().coerceAtLeast(0L),
                    reasoningTokens = ev.usage.reasoningTokens?.toLong(),
                    cacheReported = ev.usage.cacheReported,
                    createdAtMs = System.currentTimeMillis(),
                  ),
                )
              }
              is StreamEvent.Truncated -> {
                roundTruncated = true
              }
              StreamEvent.Done -> emitSoon(force = true)
            }
          }
          return rawEst
        }

        var lastRawEstimate = 0
        try {
          lastRawEstimate = runStreamOnce(provider, effectiveModel)
        } catch (err: Throwable) {
          if (err is CancellationException) throw err
          val overflow = ContextOverflow.detect(err.message)
          if (overflow != null && overflowRecoveries < ContextOverflow.MAX_RECOVERIES) {
            overflowRecoveries++
            val prevScale = estimateScales[effectiveModel] ?: 1.0
            estimateScales[effectiveModel] = ContextOverflow.calibrateScale(lastRawEstimate, overflow.reportedTokens, prevScale)
            if (!isIncog && allMessages.size > 4) {
              val (older, _) = HistoryCompactor.recentWindow(allMessages)
              compactSummary = LlmHistoryCompactor.summarizeWithLlm(
                provider, effectiveModel, older.ifEmpty { allMessages.dropLast(2) }, compactSummary,
              )
              repository.saveCompactSummary(conversationId, compactSummary)
            }
            val pruned = ToolOutputPruner.pruneForHistory(llmMessages, keepRecentToolGroups = 1, maxOldChars = 220)
            llmMessages.clear()
            llmMessages.addAll(if (pruned.size > 6) pruned.takeLast(6) else pruned)
            toolCalls.clear()
            providerParts.clear()
            roundText.clear()
            roundReasoning.clear()
            roundTruncated = false
            runStreamOnce(provider, effectiveModel)
          } else {
            val canFallback = currentPrefs.autoFallbackToKilo &&
              !didFallbackToKilo &&
              activeProviderId == AiProviderId.GEMINI &&
              (err is AppError.QuotaExhausted || err is AppError.Network || err.message?.contains("429") == true)
            if (canFallback) {
              didFallbackToKilo = true
              activeProviderId = AiProviderId.KILO_FREE
              effectiveModel = kiloProvider.sanitizeModelId(currentPrefs.kiloModelId)
              activeModelLabel = effectiveModel
              provider = kiloProvider
              repository.recordStat("fallback_switches")
              saveMessageAny(
                accountId,
                ChatMessage(
                  id = safeId("fb_${System.nanoTime()}"),
                  conversationId = conversationId,
                  role = MessageRole.SYSTEM,
                  content = "Gemini tạm quá tải — tự động chuyển sang $effectiveModel (Kilo Free).",
                  createdAtMs = System.currentTimeMillis(),
                  isSystemNotice = true,
                ),
              )
              toolCalls.clear()
              providerParts.clear()
              roundText.clear()
              roundReasoning.clear()
              roundTruncated = false
              runStreamOnce(provider, effectiveModel)
            } else {
              throw err
            }
          }
        }

        if (toolCalls.isEmpty()) {
          val plan = TurnResponseRecovery.nextContinuation(
            roundText = roundText.toString(),
            roundReasoning = roundReasoning.toString(),
            roundTruncated = roundTruncated,
            hasPriorToolsOrToolResult = steps.isNotEmpty() || llmMessages.lastOrNull()?.role == LlmRole.TOOL,
            continuationsUsed = answerContinuations,
          )
          if (plan != null) {
            answerContinuations++
            if (plan.disableThinking) disableThinkingNextRound = true
            if (!plan.assistantPartialText.isNullOrBlank()) {
              llmMessages.add(
                LlmMessage(
                  role = LlmRole.ASSISTANT,
                  text = plan.assistantPartialText,
                  sourceProvider = activeProviderId,
                  sourceModelId = activeModelLabel,
                ),
              )
            }
            llmMessages.add(LlmMessage(role = LlmRole.USER, text = plan.nudgeUserPrompt))
            continue
          }
          break
        }

        llmMessages.add(
          LlmMessage(
            role = LlmRole.ASSISTANT,
            text = roundText.toString(),
            toolCalls = toolCalls,
            providerParts = providerParts,
            sourceProvider = conv.providerId,
            sourceModelId = activeModelLabel,
          ),
        )

        // Block repeated deterministic failures with same tool+args fingerprint.
        val dedupCalls = toolCalls.filter { c ->
          val fp = "${c.name}:${c.argumentsJson}"
          if (fp in deterministicFailures) {
            llmMessages.add(
              LlmMessage(
                LlmRole.TOOL,
                toolResult = LlmToolResult(c.id, c.name, "Bỏ qua: lời gọi giống hệt đã thất bại trước đó.", true, c.providerCallId),
              ),
            )
            false
          } else true
        }
        if (dedupCalls.isEmpty()) break

        val (readCalls, writeCalls) = dedupCalls.partition { call ->
          toolExecutor.schemaFor(call.name, useMemory, searchDepth, hasGmailAccount)?.isReadOnly == true
        }

        watchdogPausedRef.set(true)
        val results = mutableListOf<Pair<LlmToolCall, ToolExecutionResult>>()
        try {
          if (readCalls.isNotEmpty()) {
            val emailCtxSnapshot = hasUntrustedEmailInSession
            val parallelRes = coroutineScope {
              readCalls.map { call ->
                async {
                  val t0 = System.currentTimeMillis()
                  val schema = toolExecutor.schemaFor(call.name, useMemory, searchDepth, hasGmailAccount)
                  val title = toolExecutor.friendlyTitle(call.name, call.argumentsJson)
                  val runningStep = AgentStep(call.id, call.name, title, call.argumentsJson, status = StepStatus.RUNNING, startedAtMs = t0)
                  synchronized(steps) { steps.add(runningStep) }
                  emitSoon(force = true)
                  val exec = toolExecutor.executeOrRequestApproval(
                    accountId = accountId,
                    conversationId = conversationId,
                    call = call,
                    approved = false,
                    useMemory = useMemory,
                    ledger = recoveryLedger,
                    searchDepth = searchDepth,
                    searchBudget = searchBudget,
                    hasUntrustedEmailContext = emailCtxSnapshot,
                    userProvidedUrls = userProvidedUrls,
                  )
                  val stepStatus = when {
                    exec.pendingAction != null -> StepStatus.AWAITING_APPROVAL
                    exec.isError -> StepStatus.FAILED
                    else -> StepStatus.SUCCESS
                  }
                  val doneStep = runningStep.copy(
                    outputPreview = exec.previewForUi,
                    detailPending = exec.fullOutput != null,
                    errorMessage = if (exec.isError) exec.outputForModel else null,
                    status = stepStatus,
                    tier = exec.pendingAction?.tier ?: schema?.tier ?: com.nexo.mailai.core.model.ActionTier.READ_ONLY,
                    endedAtMs = System.currentTimeMillis(),
                  )
                  exec.fullOutput?.let { fullToolOutputs[call.id] = it }
                  exec.pendingAction?.let { pa -> synchronized(pendingActions) { pendingActions.add(pa) } }
                  synchronized(steps) {
                    val idx = steps.indexOfFirst { it.id == call.id }
                    if (idx >= 0) steps[idx] = doneStep
                  }
                  emitSoon(force = true)
                  call to exec
                }
              }.awaitAll()
            }
            results.addAll(parallelRes)
          }

          // Sequential execution for mutating/approval tools.
          for (call in writeCalls) {
            val t0 = System.currentTimeMillis()
            val schema = toolExecutor.schemaFor(call.name, useMemory, searchDepth, hasGmailAccount)
            val title = toolExecutor.friendlyTitle(call.name, call.argumentsJson)
            val exec = toolExecutor.executeOrRequestApproval(
              accountId = accountId,
              conversationId = conversationId,
              call = call,
              approved = false,
              useMemory = useMemory,
              ledger = recoveryLedger,
              searchDepth = searchDepth,
              searchBudget = searchBudget,
              hasUntrustedEmailContext = hasUntrustedEmailInSession,
              userProvidedUrls = userProvidedUrls,
            )
            val stepStatus = when {
              exec.pendingAction != null -> StepStatus.AWAITING_APPROVAL
              exec.isError -> StepStatus.FAILED
              else -> StepStatus.SUCCESS
            }
            steps.add(
              AgentStep(
                id = call.id,
                toolName = call.name,
                title = title,
                inputJson = call.argumentsJson,
                outputPreview = exec.previewForUi,
                detailPending = exec.fullOutput != null,
                errorMessage = if (exec.isError) exec.outputForModel else null,
                status = stepStatus,
                tier = exec.pendingAction?.tier ?: schema?.tier ?: com.nexo.mailai.core.model.ActionTier.LIGHT_WRITE,
                startedAtMs = t0,
                endedAtMs = System.currentTimeMillis(),
              ),
            )
            exec.fullOutput?.let { fullToolOutputs[call.id] = it }
            exec.pendingAction?.let { pendingActions.add(it) }
            emitSoon(force = true)
            results.add(call to exec)
          }
        } finally {
          watchdogPausedRef.set(false)
        }

        val anyTodoUpdated = results.any { it.second.todoUpdated }
        roundsWithoutTodoUpdate = if (anyTodoUpdated) 0 else roundsWithoutTodoUpdate + 1

        results.forEach { (call, exec) ->
          if (exec.isError) deterministicFailures.add("${call.name}:${call.argumentsJson}")
          if (call.name == DeferredTools.TOOL_SEARCH_NAME && !exec.isError) {
            DeferredTools.parseLoadedLine(exec.outputForModel).forEach { loadedToolNames += it }
          }
          if (!exec.isError && (exec.citations.isNotEmpty() || call.name in setOf("search_emails", "get_inbox_summary", "read_thread", "read_attachment", "contact_brief", "unsubscribe_candidates"))) {
            hasUntrustedEmailInSession = true
          }
          citations.addAll(exec.citations)
          webSources.addAll(exec.webSources)
          artifacts.addAll(exec.artifacts)
          chatHistoryMatches.addAll(exec.chatHistoryMatches)
          memoryReceipts.addAll(exec.memoryReceipts)
          llmMessages.add(
            LlmMessage(
              LlmRole.TOOL,
              toolResult = LlmToolResult(call.id, call.name, exec.outputForModel, exec.isError, call.providerCallId),
            ),
          )
        }

        // If waiting for explicit approval card, end loop gracefully so user decides first.
        if (pendingActions.isNotEmpty()) {
          if (mdTracker.finalRaw().isBlank()) {
            mdTracker.append("Tôi đã chuẩn bị thao tác cần bạn xác nhận ở thẻ bên dưới trước khi thực hiện.")
          }
          break
        }
      }
    }
    if (outcome.error != null && providerError == null) {
      providerError = outcome.error
    }
    if (providerError == null && mdTracker.finalRaw().isBlank() && pendingActions.isEmpty() && artifacts.isEmpty()) {
      providerError = TurnResponseRecovery.emptyCompletionError(reasoningBuf.length)
    }

    withContext(NonCancellable) {
      val baseMsg = currentStreamingMessage(done = true).copy(providerLabel = activeProviderId.displayName)
      val finalMsg = if (seedVariants.isNotEmpty() && baseMsg.content.isNotBlank()) {
        val mergedVariants = seedVariants + ChatMessageVariant(
          content = baseMsg.content,
          reasoningContent = baseMsg.reasoningContent,
          modelId = baseMsg.modelId,
          createdAtMs = System.currentTimeMillis(),
        )
        baseMsg.copy(variants = mergedVariants, activeVariantIndex = mergedVariants.lastIndex)
      } else if (seedVariants.isNotEmpty()) {
        baseMsg.copy(variants = seedVariants, activeVariantIndex = seedVariants.lastIndex)
      } else {
        baseMsg
      }
      saveMessageAny(accountId, finalMsg)
      val nextTaskStatus = when {
        providerError == null -> "idle"
        providerError is AppError.QuotaExhausted -> "idle"
        else -> "interrupted"
      }
      val nextPauseReason = if (nextTaskStatus == "interrupted") finalMsg.errorMessage else null
      val updatedConv = conv.copy(
        title = effectiveTitle,
        updatedAtMs = System.currentTimeMillis(),
        compactSummary = compactSummary,
        taskStatus = nextTaskStatus,
        taskPauseReason = nextPauseReason,
      )
      saveConversationAny(updatedConv)
    }
  }

  private fun searchDepth(prefs: com.nexo.mailai.core.model.AppPreferences): SearchDepth = prefs.searchDepth

  suspend fun createNewConversation(
    accountId: String,
    attachedThreadId: String? = null,
    attachedThreadSubject: String? = null,
  ): ChatConversation {
    val p = prefs.preferences.firstOrNull()
    val provider = p?.aiProvider ?: AiProviderId.GEMINI
    val modelId = if (provider == AiProviderId.KILO_FREE) p?.kiloModelId ?: KILO_DEFAULT_MODEL else GEMINI_PRIMARY_MODEL
    val persona = AiPersona.BUILT_INS.firstOrNull { it.id == p?.defaultPersonaId } ?: AiPersona.DEFAULT
    val now = System.currentTimeMillis()
    val conv = ChatConversation(
      id = safeId("conv_$now"),
      accountId = accountId,
      title = if (!attachedThreadSubject.isNullOrBlank()) "Hỏi về: ${attachedThreadSubject.take(32)}" else "Cuộc trò chuyện mới",
      createdAtMs = now,
      updatedAtMs = now,
      providerId = provider,
      modelId = modelId,
      personaId = persona.id,
      personaSnapshotJson = json.encodeToString(persona),
      useMemory = (p?.memoryEnabled ?: true) && persona.useMemory,
      attachedThreadId = attachedThreadId,
      attachedThreadSubject = attachedThreadSubject,
    )
    repository.upsertConversation(conv)
    return conv
  }
}

/** Pure-Kotlin contextual follow-up chip generator (2.6). */
object FollowUpSuggester {
  fun suggest(msg: ChatMessage?, hasGmail: Boolean): List<String> {
    if (msg == null || msg.role != MessageRole.ASSISTANT || msg.isStreaming || msg.isSystemNotice) {
      return emptyList()
    }
    val lower = msg.content.lowercase()
    val out = linkedSetOf<String>()
    if (msg.citations.isNotEmpty() && hasGmail) {
      out += "Tạo bản nháp trả lời"
      out += "Đặt lời nhắc theo dõi"
      if (msg.citations.size > 1) out += "Lưu trữ các thư này"
    }
    if (msg.artifacts.any { it.kind == "draft" && !it.isSent }) {
      out += "Viết ngắn gọn hơn"
      out += "Dịch sang tiếng Anh"
    }
    if (msg.webSources.isNotEmpty()) {
      out += "Đối chiếu thêm nguồn mới"
      out += "Tóm tắt thành 3 ý chính"
    }
    if (lower.contains("hóa đơn") || lower.contains("thanh toán") || lower.contains("invoice")) {
      out += "Kiểm tra hạn thanh toán"
    }
    if (lower.contains("họp") || lower.contains("lịch") || lower.contains("deadline")) {
      out += "Nhắc tôi trước hạn chót"
    }
    if (out.isEmpty()) {
      out += if (hasGmail) "Tìm email liên quan" else "Giải thích ngắn gọn hơn"
      out += "Lập danh sách việc cần làm"
    }
    return out.take(3)
  }
}

internal data class WatchdogOutcome(
  val error: Throwable? = null,
  val timedOut: Boolean = false,
)

/**
 * Isolates turn work in a child coroutine so a stall watchdog timeout cancels ONLY the stalled
 * work without cancelling the caller coroutine (allowing error cards & interrupted state to persist).
 */
internal suspend fun executeWithStallWatchdog(
  watchdogScope: CoroutineScope,
  timeoutMs: Long,
  noticeMs: Long,
  pollIntervalMs: Long = 2_000L,
  nowMs: () -> Long = { System.currentTimeMillis() },
  isPaused: () -> Boolean,
  lastActivityMs: () -> Long,
  resetActivityMs: () -> Unit,
  onNotice: (idleMs: Long) -> Unit,
  timeoutErrorFactory: () -> Throwable,
  block: suspend () -> Unit,
): WatchdogOutcome {
  val timedOut = AtomicBoolean(false)
  val capturedError = AtomicReference<Throwable?>(null)
  val workJob = AtomicReference<Job?>(null)

  val watchdog = watchdogScope.launch {
    while (isActive) {
      delay(pollIntervalMs)
      if (isPaused()) {
        resetActivityMs()
        continue
      }
      val idle = nowMs() - lastActivityMs()
      if (idle >= timeoutMs) {
        timedOut.set(true)
        capturedError.set(timeoutErrorFactory())
        workJob.get()?.cancel()
        break
      } else if (idle >= noticeMs) {
        onNotice(idle)
      }
    }
  }

  try {
    coroutineScope {
      workJob.set(
        launch {
          block()
        },
      )
    }
  } catch (e: CancellationException) {
    if (!timedOut.get() || !currentCoroutineContext().isActive) throw e
    if (capturedError.get() == null) capturedError.set(timeoutErrorFactory())
  } catch (t: Throwable) {
    capturedError.set(t)
  } finally {
    watchdog.cancel()
  }
  return WatchdogOutcome(error = capturedError.get(), timedOut = timedOut.get())
}

internal data class ContinuationPlan(
  val assistantPartialText: String?,
  val nudgeUserPrompt: String,
  val disableThinking: Boolean = true,
)

internal object TurnResponseRecovery {
  const val MAX_CONTINUATIONS = 2

  fun nextContinuation(
    roundText: String,
    roundReasoning: String,
    roundTruncated: Boolean,
    hasPriorToolsOrToolResult: Boolean,
    continuationsUsed: Int,
    maxContinuations: Int = MAX_CONTINUATIONS,
  ): ContinuationPlan? {
    if (continuationsUsed >= maxContinuations) return null
    if (roundText.isBlank()) {
      val prompt = when {
        roundReasoning.isNotBlank() -> {
          val tail = roundReasoning.trim().takeLast(1_400)
          "Bạn đã suy luận xong (hoặc vừa chạm giới hạn token suy nghĩ) nhưng chưa xuất câu trả lời cuối cùng cho người dùng. Không cần suy luận lại từ đầu — hãy dựa trên mạch suy nghĩ ngay dưới đây để viết thẳng câu trả lời hoàn chỉnh, rõ ràng ngay:\n\n[Mạch suy nghĩ trước đó]\n$tail"
        }
        hasPriorToolsOrToolResult ->
          "Hãy trả lời ngắn gọn kết quả hoặc tóm tắt các bước vừa thực hiện cho người dùng."
        else ->
          "Bạn chưa trả lời nội dung nào. Hãy đưa ra câu trả lời trực tiếp, ngắn gọn cho yêu cầu trên ngay bây giờ."
      }
      return ContinuationPlan(
        assistantPartialText = null,
        nudgeUserPrompt = prompt,
        disableThinking = true,
      )
    }
    if (roundTruncated) {
      return ContinuationPlan(
        assistantPartialText = roundText,
        nudgeUserPrompt = "Câu trả lời vừa bị cắt ngang do đạt giới hạn độ dài token. Hãy viết TIẾP NỐI ngay lập tức từ điểm đang dừng, không lặp lại phần đã viết ở trên.",
        disableThinking = true,
      )
    }
    return null
  }

  fun emptyCompletionError(reasoningChars: Int): AppError.Unknown = AppError.Unknown(
    if (reasoningChars > 0) {
      "Mô hình đã suy luận ($reasoningChars ký tự) nhưng hết giới hạn token hoặc dừng trước khi xuất câu trả lời cuối cùng. Bạn có thể bấm \"Thử lại\" hoặc chuyển sang Gemini / chọn mô hình khác."
    } else {
      "Mô hình đã kết thúc phản hồi nhưng không trả về nội dung nào. Vui lòng bấm \"Thử lại\" hoặc đổi mô hình khác."
    },
  )
}
