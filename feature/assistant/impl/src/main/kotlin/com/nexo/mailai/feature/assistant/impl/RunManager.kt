package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.database.UserSkillDao
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.ChatMessageVariant
import com.nexo.mailai.core.model.ContactRadarReport
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.PhishingAssessment
import com.nexo.mailai.core.model.PlaybookCompilationDraft
import com.nexo.mailai.core.model.PreSendCheckResult
import com.nexo.mailai.core.model.QueuedUserMessage
import com.nexo.mailai.core.model.SmartCardData
import com.nexo.mailai.core.model.SmartReplySuggestion
import com.nexo.mailai.core.model.ThreadDetail
import com.nexo.mailai.core.model.TriageThreadCardItem
import com.nexo.mailai.core.model.UsageEventRecord
import com.nexo.mailai.core.model.VisionAnalysisResult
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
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
 * Slim facade delegating incognito state, single-shot AiTextHelper calls,
 * approval/draft actions, context building, tool rounds, and streaming loop to focused helpers.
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
  private val smartMemoryTools: SmartMemoryTools,
  private val userSkillDao: UserSkillDao,
  private val prefs: UserPreferencesDataSource,
  private val json: Json,
  private val dispatchers: AppDispatchers,
) : AiTextHelper {

  internal data class SideContext(
    val systemPrompt: String,
    val tools: List<ToolSchema>,
    val messages: List<LlmMessage>,
    val cacheKey: String?,
  )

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

  private val store = RunIncognitoStore(repository, workspaceFileManager, json)
  private val aiTextDelegate = RunAiTextHelper(::providerFor, kiloProvider, store, sideContexts, prefs)
  private val aiGmailToolsDelegate = RunAiGmailToolsHelper(::providerFor, aiTextDelegate::resolveGeminiModel)
  private val actionsDelegate = RunQueueAndActions(
    store = store,
    toolExecutor = toolExecutor,
    todoStore = todoStore,
    threadRepository = threadRepository,
    composeRepository = composeRepository,
    activeJobs = activeJobs,
    pendingActionMutexes = pendingActionMutexes,
    startTurn = ::startTurn,
  )
  private val contextBuilder = RunTurnContextBuilder(
    store = store,
    repository = repository,
    kiloProvider = kiloProvider,
    toolExecutor = toolExecutor,
    webTools = webTools,
    todoStore = todoStore,
    threadRepository = threadRepository,
    smartMemoryTools = smartMemoryTools,
    userSkillDao = userSkillDao,
    json = json,
    pendingTurnImages = pendingTurnImages,
  )
  private val toolRoundRunner = RunToolRoundRunner(toolExecutor, fullToolOutputs)
  private val turnExecutor = RunTurnExecutor(
    scope = scope,
    providerFor = ::providerFor,
    kiloProvider = kiloProvider,
    store = store,
    repository = repository,
    todoStore = todoStore,
    authRepository = authRepository,
    prefs = prefs,
    contextBuilder = contextBuilder,
    toolRoundRunner = toolRoundRunner,
    runsState = _runs,
    lastEmitMs = lastEmitMs,
    estimateScales = estimateScales,
    sideContexts = sideContexts,
    contextBreakdownsState = _contextBreakdowns,
  )

  val incognitoConversations: StateFlow<Map<String, ChatConversation>> = store.incognitoConversations
  val incognitoMessages: StateFlow<Map<String, List<ChatMessage>>> = store.incognitoMessages
  val incognitoUsageEvents: StateFlow<Map<String, List<UsageEventRecord>>> = store.incognitoUsageEvents

  init {
    scope.launch { repository.markRunningTasksInterrupted() }
  }

  private fun providerFor(id: AiProviderId): LlmProvider = when (id) {
    AiProviderId.GEMINI -> geminiProvider
    AiProviderId.KILO_FREE -> kiloProvider
  }

  fun isIncognito(conversationId: String): Boolean = store.isIncognito(conversationId)

  fun createIncognitoConversation(
    accountId: String,
    provider: AiProviderId = AiProviderId.GEMINI,
    modelId: String = GEMINI_PRIMARY_MODEL,
  ): ChatConversation = store.createIncognitoConversation(accountId, provider, modelId)

  fun updateIncognitoModel(conversationId: String, provider: AiProviderId, modelId: String) =
    store.updateIncognitoModel(conversationId, provider, modelId)

  fun clearIncognito(conversationId: String) {
    stopRun(conversationId)
    store.clearIncognito(conversationId)
  }

  suspend fun compactConversationNow(conversationId: String): Result<String> = runCatchingCancellable {
    val conv = store.loadConversationAny(conversationId) ?: error("Không tìm thấy hội thoại.")
    if (conv.isIncognito || store.isIncognito(conversationId)) error("Không hỗ trợ nén hội thoại ẩn danh.")
    val allMessages = store.loadMessagesAny(conversationId)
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
    store.saveConversationAny(conv.copy(compactSummary = summary, updatedAtMs = System.currentTimeMillis()))
    summary
  }

  override suspend fun fetchKiloFreeModels(): Result<List<AiModelInfo>> = aiTextDelegate.fetchKiloFreeModels()
  override suspend fun summarizeThread(thread: ThreadDetail, provider: AiProviderId, kiloModelId: String): Result<String> =
    aiTextDelegate.summarizeThread(thread, provider, kiloModelId)
  override suspend fun assistCompose(instruction: String, currentBody: String, subject: String, provider: AiProviderId, kiloModelId: String): Result<String> =
    aiTextDelegate.assistCompose(instruction, currentBody, subject, provider, kiloModelId)
  override suspend fun assessPhishing(thread: ThreadDetail, provider: AiProviderId, kiloModelId: String): Result<PhishingAssessment> =
    aiTextDelegate.assessPhishing(thread, provider, kiloModelId)
  override suspend fun extractSmartCard(thread: ThreadDetail, provider: AiProviderId, kiloModelId: String): Result<SmartCardData> =
    aiTextDelegate.extractSmartCard(thread, provider, kiloModelId)
  override suspend fun preSendCheck(subject: String, body: String, to: String, cc: String, attachmentCount: Int, provider: AiProviderId, kiloModelId: String): Result<PreSendCheckResult> =
    aiTextDelegate.preSendCheck(subject, body, to, cc, attachmentCount, provider, kiloModelId)
  override suspend fun suggestSmartReplies(thread: ThreadDetail, provider: AiProviderId, kiloModelId: String): Result<List<SmartReplySuggestion>> =
    aiTextDelegate.suggestSmartReplies(thread, provider, kiloModelId)
  override suspend fun translateToVietnamese(text: String, provider: AiProviderId, kiloModelId: String): Result<String> =
    aiTextDelegate.translateToVietnamese(text, provider, kiloModelId)
  override suspend fun translateSearchQuery(naturalQuery: String, provider: AiProviderId, kiloModelId: String): Result<String> =
    aiTextDelegate.translateSearchQuery(naturalQuery, provider, kiloModelId)
  override suspend fun generateDailyBriefing(threads: List<MailThreadSummary>, provider: AiProviderId, kiloModelId: String): Result<String> =
    aiTextDelegate.generateDailyBriefing(threads, provider, kiloModelId)
  override suspend fun generateTriageCards(threads: List<MailThreadSummary>, provider: AiProviderId, kiloModelId: String): Result<List<TriageThreadCardItem>> =
    aiGmailToolsDelegate.generateTriageCards(threads, provider, kiloModelId)
  override suspend fun compilePlaybookRule(instruction: String, availableLabels: List<String>, provider: AiProviderId, kiloModelId: String): Result<PlaybookCompilationDraft> =
    aiGmailToolsDelegate.compilePlaybookRule(instruction, availableLabels, provider, kiloModelId)
  override suspend fun synthesizeProjectRadar(targetQuery: String, threadSnippets: List<String>, provider: AiProviderId, kiloModelId: String): Result<ContactRadarReport> =
    aiGmailToolsDelegate.synthesizeProjectRadar(targetQuery, threadSnippets, provider, kiloModelId)
  override suspend fun analyzeVisionImage(imageBytes: ByteArray, mimeType: String, mode: String, customPrompt: String, provider: AiProviderId, kiloModelId: String): Result<VisionAnalysisResult> =
    aiGmailToolsDelegate.analyzeVisionImage(imageBytes, mimeType, mode, customPrompt, provider, kiloModelId)

  suspend fun askSideQuestion(conversationId: String, question: String, provider: AiProviderId, modelId: String): Result<String> =
    aiTextDelegate.askSideQuestion(conversationId, question, provider, modelId)

  internal fun closePendingToolCalls(messages: List<LlmMessage>): List<LlmMessage> =
    aiTextDelegate.closePendingToolCalls(messages)

  fun requestToolDetail(conversationId: String, stepId: String): String? = fullToolOutputs[stepId]

  fun stopRun(conversationId: String) {
    userStoppedConversations.add(conversationId)
    activeJobs.remove(conversationId)?.cancel()
    _runs.value = _runs.value - conversationId
    scope.launch { store.updateTaskStateAny(conversationId, "idle", null) }
  }

  fun sendOrQueue(conversationId: String, accountId: String, userText: String, steerImmediately: Boolean = false) {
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
    scope.launch { store.updateTaskStateAny(conversationId, "idle", null) }
  }

  fun regenerateLast(conversationId: String, accountId: String) {
    scope.launch { actionsDelegate.regenerateLast(conversationId, accountId) }
  }

  fun selectMessageVariant(conversationId: String, messageId: String, index: Int) {
    scope.launch { actionsDelegate.selectMessageVariant(conversationId, messageId, index) }
  }

  fun editAndResend(conversationId: String, accountId: String, targetUserMessage: ChatMessage, newText: String) {
    scope.launch { actionsDelegate.editAndResend(conversationId, accountId, targetUserMessage, newText) }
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
      actionsDelegate.resolvePendingActionLocked(
        conversationId, accountId, messageId, action, approve, denyNote, overridePayloadJson, onComplete,
      )
    }
  }

  fun approveAllPending(conversationId: String, accountId: String, messageId: String, actions: List<PendingAction>) {
    if (actions.isEmpty()) return
    scope.launch {
      for (action in actions) {
        actionsDelegate.resolvePendingActionLocked(conversationId, accountId, messageId, action, approve = true)
      }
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
    cc: String = "",
    bcc: String = "",
    attachmentUris: List<String> = emptyList(),
  ): Result<String> = actionsDelegate.saveInlineDraft(
    conversationId, accountId, messageId, artifact, to, subject, body, cc, bcc, attachmentUris,
  )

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
  ): Result<Unit> = actionsDelegate.sendInlineDraft(
    conversationId, accountId, messageId, artifact, to, subject, body, cc, bcc, attachmentUris,
  )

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
        turnExecutor.execute(conversationId, accountId, userText, appendUserMessage, isResume, seedVariants)
      } catch (_: CancellationException) {
        // Respect stop/steer cancellation cleanly.
      } catch (t: Throwable) {
        withContext(NonCancellable) {
          runCatching {
            store.saveMessageAny(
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
            store.updateTaskStateAny(conversationId, "interrupted", t.message)
          }
        }
      } finally {
        val currentJob = coroutineContext[Job]
        val removed = currentJob != null && activeJobs.remove(conversationId, currentJob)
        if (removed) {
          _runs.value = _runs.value - conversationId
          if (!userStoppedConversations.remove(conversationId)) {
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

  suspend fun createNewConversation(
    accountId: String,
    attachedThreadId: String? = null,
    attachedThreadSubject: String? = null,
  ): ChatConversation {
    val p = prefs.preferences.firstOrNull()
    val provider = p?.aiProvider ?: AiProviderId.GEMINI
    val modelId = if (provider == AiProviderId.KILO_FREE) {
      p?.kiloModelId?.ifBlank { KILO_DEFAULT_MODEL } ?: KILO_DEFAULT_MODEL
    } else {
      p?.geminiModelId?.takeIf { it.startsWith("gemini-") } ?: GEMINI_PRIMARY_MODEL
    }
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
