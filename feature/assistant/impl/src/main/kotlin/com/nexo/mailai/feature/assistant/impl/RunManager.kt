package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.AppError
import com.nexo.mailai.core.common.EmailTextSanitizer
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
import com.nexo.mailai.core.model.ComposeDraft
import com.nexo.mailai.core.model.EmailCitation
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.QueuedUserMessage
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.StepStatus
import com.nexo.mailai.core.model.ThreadDetail
import com.nexo.mailai.core.model.WebSourceReceipt
import com.nexo.mailai.feature.assistant.api.AiTextHelper
import com.nexo.mailai.feature.auth.api.AuthRepository
import com.nexo.mailai.feature.compose.api.ComposeRepository
import com.nexo.mailai.feature.thread.api.ThreadRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class ActiveRunState(
  val conversationId: String,
  val isRunning: Boolean = false,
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
  private val prefs: UserPreferencesDataSource,
  private val json: Json,
  private val dispatchers: AppDispatchers,
) : AiTextHelper {

  private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
  private val activeJobs = ConcurrentHashMap<String, Job>()
  private val _runs = MutableStateFlow<Map<String, ActiveRunState>>(emptyMap())
  val runs: StateFlow<Map<String, ActiveRunState>> = _runs.asStateFlow()

  private val lastEmitMs = ConcurrentHashMap<String, Long>()
  private val fullToolOutputs = ConcurrentHashMap<String, String>()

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
      messages = listOf(LlmMessage(LlmRole.USER, "<untrusted_email>\n$content\n</untrusted_email>")),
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
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else GEMINI_PRIMARY_MODEL
    val userPrompt = buildString {
      appendLine("Yêu cầu: $instruction")
      if (subject.isNotBlank()) appendLine("Tiêu đề: $subject")
      if (currentBody.isNotBlank()) appendLine("Bản nháp hiện tại:\n$currentBody")
    }
    val req = LlmRequest(
      systemPrompt = "Bạn là trợ lý viết email chuyên nghiệp. Chỉ trả về phần nội dung email hoàn chỉnh, tự nhiên, đúng ngôn ngữ người dùng yêu cầu, không giải thích thêm.",
      messages = listOf(LlmMessage(LlmRole.USER, userPrompt)),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 1536,
    )
    collectText(providerFor(provider), req)
  }

  /** Ephemeral /btw side question that does not mutate the main conversation transcript. */
  suspend fun askSideQuestion(
    conversationId: String,
    question: String,
    provider: AiProviderId,
    modelId: String,
  ): Result<String> = runCatchingCancellable {
    val recent = repository.getMessages(conversationId).takeLast(6)
    val context = recent.joinToString("\n") {
      val who = if (it.role == MessageRole.USER) "User" else "MailAI"
      "$who: ${it.content.take(400)}"
    }
    val req = LlmRequest(
      systemPrompt = "Answer this quick side question concisely based on the conversation snippet below. Keep it short (2-4 sentences). Match the user's language.\n\n$context",
      messages = listOf(LlmMessage(LlmRole.USER, question)),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 512,
    )
    collectText(providerFor(provider), req)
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
    activeJobs.remove(conversationId)?.cancel()
    _runs.value = _runs.value - conversationId
    scope.launch { repository.updateTaskState(conversationId, "idle", null) }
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
    scope.launch { repository.updateTaskState(conversationId, "idle", null) }
  }

  fun regenerateLast(conversationId: String, accountId: String) {
    scope.launch {
      val msgs = repository.getMessages(conversationId)
      val lastUser = msgs.lastOrNull { it.role == MessageRole.USER } ?: return@launch
      val afterUser = msgs.firstOrNull { it.createdAtMs > lastUser.createdAtMs }
      if (afterUser != null) repository.deleteMessagesFrom(conversationId, afterUser.createdAtMs)
      startTurn(conversationId, accountId, lastUser.content, appendUserMessage = false)
    }
  }

  fun editAndResend(conversationId: String, accountId: String, targetUserMessage: ChatMessage, newText: String) {
    scope.launch {
      repository.deleteMessagesFrom(conversationId, targetUserMessage.createdAtMs)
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
      val msgs = repository.getMessages(conversationId)
      val target = msgs.firstOrNull { it.id == messageId } ?: return@launch
      val conv = repository.getConversation(conversationId) ?: return@launch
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
          useMemory = conv.useMemory,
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

      val updatedMsg = target.copy(
        pendingActions = target.pendingActions.filterNot { it.id == action.id },
        steps = target.steps.map { if (it.id == action.toolCallId) updatedStep else it }
          .ifEmpty { listOf(updatedStep) },
        waitedMs = target.waitedMs + waited,
      )
      repository.upsertMessage(accountId, updatedMsg)

      // Post concise system notice confirming result to user.
      repository.upsertMessage(
        accountId,
        ChatMessage(
          id = safeId("sys_${System.nanoTime()}"),
          conversationId = conversationId,
          role = MessageRole.SYSTEM,
          content = resultText,
          createdAtMs = System.currentTimeMillis(),
          isSystemNotice = true,
        ),
      )
      onComplete?.invoke(
        if (actionFailed) Result.failure(AppError.Unknown(resultText))
        else Result.success(resultText),
      )
    }
  }

  suspend fun saveInlineDraft(
    conversationId: String,
    accountId: String,
    messageId: String,
    artifact: AiArtifact,
    to: String,
    subject: String,
    body: String,
  ): Result<String> {
    val cleanTo = to.trim()
    val cleanSubject = subject.trim()
    val draft = ComposeDraft(
      accountId = accountId,
      to = cleanTo,
      subject = cleanSubject,
      body = body,
      replyToThreadId = artifact.replyToThreadId,
    )
    return composeRepository.saveDraft(draft).map { newDraftId ->
      val msgs = repository.getMessages(conversationId)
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
        repository.upsertMessage(accountId, target.copy(artifacts = updatedArtifacts))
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
  ): Result<Unit> {
    val cleanTo = to.trim()
    val cleanSubject = subject.trim()
    val draft = ComposeDraft(
      accountId = accountId,
      to = cleanTo,
      subject = cleanSubject,
      body = body,
      replyToThreadId = artifact.replyToThreadId,
    )
    return composeRepository.sendEmail(draft).onSuccess {
      val now = System.currentTimeMillis()
      val msgs = repository.getMessages(conversationId)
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
        repository.upsertMessage(accountId, target.copy(artifacts = updatedArtifacts))
      }
      repository.upsertMessage(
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

  private fun startTurn(
    conversationId: String,
    accountId: String,
    userText: String,
    appendUserMessage: Boolean = true,
    isResume: Boolean = false,
  ) {
    activeJobs.remove(conversationId)?.cancel()
    val job = scope.launch {
      try {
        executeTurnInternal(conversationId, accountId, userText, appendUserMessage, isResume)
      } catch (_: CancellationException) {
        // Respect stop/steer cancellation cleanly.
      } finally {
        activeJobs.remove(conversationId)
        _runs.value = _runs.value - conversationId
        // Drain queued user message if present.
        val queued = repository.observeQueued(conversationId).firstOrNull().orEmpty().firstOrNull()
        if (queued != null) {
          repository.dequeueMessage(queued.id)
          startTurn(conversationId, accountId, queued.text)
        }
      }
    }
    activeJobs[conversationId] = job
  }

  private suspend fun executeTurnInternal(
    conversationId: String,
    accountId: String,
    userText: String,
    appendUserMessage: Boolean,
    isResume: Boolean = false,
  ) {
    val conv = repository.getConversation(conversationId) ?: return
    val currentPrefs = prefs.preferences.firstOrNull() ?: return
    val hasGmailAccount = !isGuestAccountId(accountId)
    val accountEmail = authRepository.activeAccount.value?.email
      ?: if (!hasGmailAccount) "Chế độ khách" else accountId
    val startedAt = System.currentTimeMillis()

    if (!isResume) todoStore.beginRun(conversationId)
    repository.updateTaskState(conversationId, "running", null)

    if (appendUserMessage) {
      repository.upsertMessage(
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

    // Auto-generate conversation title from first prompt.
    if (conv.title == "Cuộc trò chuyện mới" || conv.title.isBlank()) {
      val autoTitle = userText.replace("\n", " ").trim().take(48).ifBlank { "Hội thoại MailAI" }
      repository.renameConversation(conversationId, autoTitle)
    }

    val effectiveModel = if (conv.providerId == AiProviderId.KILO_FREE) {
      kiloProvider.sanitizeModelId(conv.modelId)
    } else {
      conv.modelId.ifBlank { GEMINI_PRIMARY_MODEL }
    }
    val provider = providerFor(conv.providerId)

    val allMessages = repository.getMessages(conversationId)
    val recoveryLedger = if (isResume) RecoveryLedger.fromConversationHistory(allMessages) else RecoveryLedger.EMPTY
    var compactSummary = conv.compactSummary
    val modelHistoryMessages = if (HistoryCompactor.shouldCompact(allMessages)) {
      val (older, recent) = HistoryCompactor.recentWindow(allMessages)
      compactSummary = LlmHistoryCompactor.summarizeWithLlm(provider, effectiveModel, older, compactSummary)
      repository.saveCompactSummary(conversationId, compactSummary)
      recent
    } else {
      allMessages
    }

    val useMemory = currentPrefs.memoryEnabled && conv.useMemory
    val memories = if (useMemory) {
      MemoryPromptBuilder.selectForPrompt(repository.getMemoriesList(accountId), userText)
    } else {
      emptyList()
    }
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
    val tools = toolExecutor.toolSchemas(useMemory, searchDepth, hasGmailAccount)
    var roundsWithoutTodoUpdate = 0

    fun buildSystemPrompt(): String = HarnessEnvironmentPrompt.build(
      modelIdentity = "${conv.providerId.displayName} / $effectiveModel",
      activeAccountEmail = accountEmail,
      persona = persona,
      tools = tools,
      memories = memories,
      useMemory = useMemory,
      attachedThreadContext = attachedContext,
      compactSummary = compactSummary,
      todoSection = TodoPrompt.format(
        todos = if (todoStore.owner.value == conversationId) todoStore.todos.value else emptyList(),
        roundsWithoutUpdate = roundsWithoutTodoUpdate,
      ),
      remindersSection = remindersSection,
      webSearchNote = webSearchNote,
      searchDepth = searchDepth,
      hasGmailAccount = hasGmailAccount,
    )

    val liveMessageId = safeId("a_${System.nanoTime()}")
    val mdTracker = MarkdownStreamTracker()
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
    var lastActivityMs = System.currentTimeMillis()
    var watchdogPaused = false
    var answerNudges = 0

    val llmMessages = modelHistoryMessages
      .filter { !it.isSystemNotice }
      .map { msg ->
        val matchingModel = msg.role == MessageRole.ASSISTANT && msg.modelId == effectiveModel
        LlmMessage(
          role = if (msg.role == MessageRole.USER) LlmRole.USER else LlmRole.ASSISTANT,
          text = msg.content,
          sourceProvider = if (matchingModel) conv.providerId else null,
          sourceModelId = if (matchingModel) msg.modelId else null,
        )
      }
      .toMutableList()
    if (isResume) {
      llmMessages.add(LlmMessage(LlmRole.USER, userText))
    }

    fun currentStreamingMessage(done: Boolean = false) = ChatMessage(
      id = liveMessageId,
      conversationId = conversationId,
      role = MessageRole.ASSISTANT,
      content = if (done) mdTracker.finalRaw() else mdTracker.current(),
      createdAtMs = startedAt,
      isStreaming = !done,
      steps = if (done && providerError != null) RunRecovery.closeOrphanSteps(steps.toList()) else steps.toList(),
      citations = citations.distinctBy { it.threadId },
      pendingActions = pendingActions.toList(),
      artifacts = artifacts.toList(),
      chatHistoryMatches = chatHistoryMatches.distinctBy { "${it.conversationId}:${it.messageId}" },
      memoryReceipts = memoryReceipts.distinctBy { "${it.memoryId}:${it.action}" },
      webSources = webSources.distinctBy { canonicalResultUrl(it.url) },
      errorTitle = if (providerError is AppError.QuotaExhausted) "Hết hạn mức miễn phí"
      else if (providerError?.isAuthError() == true) "Phiên đăng nhập hết hạn"
      else if (providerError != null) "Lỗi xử lý AI" else null,
      errorMessage = providerError?.message,
      isAuthError = providerError?.isAuthError() == true,
      isQuotaExhausted = providerError is AppError.QuotaExhausted,
      providerLabel = conv.providerId.displayName,
      modelId = activeModelLabel,
      durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
    )

    fun emitSoon(force: Boolean = false) {
      val now = System.currentTimeMillis()
      val prev = lastEmitMs[conversationId] ?: 0L
      if (force || now - prev >= 80L) {
        lastEmitMs[conversationId] = now
        val cur = _runs.value[conversationId] ?: ActiveRunState(conversationId, isRunning = true)
        _runs.value = _runs.value + (conversationId to cur.copy(isRunning = true, streamingMessage = currentStreamingMessage()))
      }
    }

    emitSoon(force = true)

    // Stall watchdog: notice at ~20s, timeout at ~90s, paused during Gmail tool execution / approval wait.
    val noticeMs = currentPrefs.stallNoticeSeconds * 1_000L
    val timeoutMs = currentPrefs.stallTimeoutSeconds * 1_000L
    val watchdog = scope.launch {
      while (true) {
        delay(2_000L)
        if (watchdogPaused) {
          lastActivityMs = System.currentTimeMillis()
          continue
        }
        val idle = System.currentTimeMillis() - lastActivityMs
        if (idle >= timeoutMs) {
          providerError = AppError.Network(message = "Phản hồi AI bị treo quá ${currentPrefs.stallTimeoutSeconds}s. Bạn có thể thử lại hoặc đổi mô hình.")
          activeJobs[conversationId]?.cancel()
          break
        } else if (idle >= noticeMs) {
          val cur = _runs.value[conversationId] ?: ActiveRunState(conversationId, isRunning = true)
          _runs.value = _runs.value + (conversationId to cur.copy(stallNotice = "Đang chờ mô hình phản hồi (${idle / 1000}s)…"))
        }
      }
    }

    val maxRounds = when (searchDepth) {
      SearchDepth.DEEP -> 10
      SearchDepth.DEEP_RESEARCH -> 12
      else -> 8
    }

    try {
      var turnLoop = 0
      while (turnLoop < maxRounds) {
        turnLoop++
        val toolCalls = mutableListOf<LlmToolCall>()
        val providerParts = mutableListOf<ProviderTurnPart>()
        val roundText = StringBuilder()

        provider.stream(
          LlmRequest(
            systemPrompt = buildSystemPrompt(),
            messages = llmMessages,
            tools = tools,
            modelId = effectiveModel,
          ),
        ).collect { ev ->
          lastActivityMs = System.currentTimeMillis()
          when (ev) {
            is StreamEvent.TextDelta -> {
              roundText.append(ev.delta)
              mdTracker.append(ev.delta)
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
              repository.upsertMessage(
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
            is StreamEvent.Usage, StreamEvent.Done -> Unit
          }
        }

        if (toolCalls.isEmpty()) {
          if (roundText.toString().isBlank() && answerNudges < 1 && (steps.isNotEmpty() || llmMessages.lastOrNull()?.role == LlmRole.TOOL)) {
            answerNudges++
            llmMessages.add(
              LlmMessage(
                role = LlmRole.USER,
                text = "Hãy trả lời ngắn gọn kết quả hoặc tóm tắt các bước vừa thực hiện cho người dùng.",
              ),
            )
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

        watchdogPaused = true
        val results = mutableListOf<Pair<LlmToolCall, ToolExecutionResult>>()
        if (readCalls.isNotEmpty()) {
          val parallelRes = coroutineScope {
            readCalls.map { call ->
              async {
                val t0 = System.currentTimeMillis()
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
                )
                val doneStep = runningStep.copy(
                  outputPreview = exec.previewForUi,
                  detailPending = exec.fullOutput != null,
                  errorMessage = if (exec.isError) exec.outputForModel else null,
                  status = if (exec.isError) StepStatus.FAILED else StepStatus.SUCCESS,
                  endedAtMs = System.currentTimeMillis(),
                )
                exec.fullOutput?.let { fullToolOutputs[call.id] = it }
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
              tier = schema?.tier ?: com.nexo.mailai.core.model.ActionTier.LIGHT_WRITE,
              startedAtMs = t0,
              endedAtMs = System.currentTimeMillis(),
            ),
          )
          exec.fullOutput?.let { fullToolOutputs[call.id] = it }
          exec.pendingAction?.let { pendingActions.add(it) }
          emitSoon(force = true)
          results.add(call to exec)
        }
        watchdogPaused = false

        val anyTodoUpdated = results.any { it.second.todoUpdated }
        roundsWithoutTodoUpdate = if (anyTodoUpdated) 0 else roundsWithoutTodoUpdate + 1

        results.forEach { (call, exec) ->
          if (exec.isError) deterministicFailures.add("${call.name}:${call.argumentsJson}")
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
    } catch (e: CancellationException) {
      if (providerError == null) throw e
    } catch (e: Exception) {
      providerError = e
    } finally {
      watchdog.cancel()
    }

    val finalMsg = currentStreamingMessage(done = true)
    repository.upsertMessage(accountId, finalMsg)
    val nextTaskStatus = when {
      providerError == null -> "idle"
      providerError is AppError.QuotaExhausted -> "idle"
      else -> "interrupted"
    }
    val nextPauseReason = if (nextTaskStatus == "interrupted") providerError?.message else null
    val updatedConv = conv.copy(
      updatedAtMs = System.currentTimeMillis(),
      compactSummary = compactSummary,
      taskStatus = nextTaskStatus,
      taskPauseReason = nextPauseReason,
    )
    repository.upsertConversation(updatedConv)
  }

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
