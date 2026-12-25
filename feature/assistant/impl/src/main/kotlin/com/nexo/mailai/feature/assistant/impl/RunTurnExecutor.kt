package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.AppError
import com.nexo.mailai.core.common.isGuestAccountId
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.ChatMessageVariant
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.feature.auth.api.AuthRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Core streaming agent loop orchestrator for a single conversation turn:
 * watchdog, compaction/context building, streaming rounds, overflow recovery,
 * Gemini->Kilo fallback, continuation nudges, tool rounds, and final persistence.
 */
internal class RunTurnExecutor(
  private val scope: CoroutineScope,
  private val providerFor: (AiProviderId) -> LlmProvider,
  private val kiloProvider: KiloFreeProvider,
  private val store: RunIncognitoStore,
  private val repository: AssistantRepositoryImpl,
  private val todoStore: TodoStore,
  private val authRepository: AuthRepository,
  private val prefs: UserPreferencesDataSource,
  private val contextBuilder: RunTurnContextBuilder,
  private val toolRoundRunner: RunToolRoundRunner,
  private val runsState: MutableStateFlow<Map<String, ActiveRunState>>,
  private val lastEmitMs: ConcurrentHashMap<String, Long>,
  private val estimateScales: ConcurrentHashMap<String, Double>,
  private val sideContexts: ConcurrentHashMap<String, RunManager.SideContext>,
  private val contextBreakdownsState: MutableStateFlow<Map<String, ContextBreakdown>>,
) {
  private val streamRunner = RunStreamRoundRunner(store, estimateScales, sideContexts, contextBreakdownsState)

  suspend fun execute(
    conversationId: String,
    accountId: String,
    userText: String,
    appendUserMessage: Boolean,
    isResume: Boolean = false,
    seedVariants: List<ChatMessageVariant> = emptyList(),
  ) {
    val conv = store.loadConversationAny(conversationId) ?: return
    val isIncog = conv.isIncognito || store.isIncognito(conversationId)
    val currentPrefs = prefs.preferences.firstOrNull() ?: return
    val hasGmailAccount = !isGuestAccountId(accountId)
    val accountEmail = authRepository.activeAccount.value?.email
      ?: if (!hasGmailAccount) "Chế độ khách" else accountId
    val startedAt = System.currentTimeMillis()

    if (!isResume) todoStore.beginRun(conversationId)
    store.updateTaskStateAny(conversationId, "running", null)

    if (appendUserMessage) {
      store.saveMessageAny(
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

    val routingDecision = SmartContextRouter.classify(
      rawQuery = userText,
      hasGmail = hasGmailAccount,
      hasAttachedThread = !conv.attachedThreadId.isNullOrBlank(),
    )
    val initialProviderId = currentPrefs.aiProvider
    val initialModel = if (initialProviderId == AiProviderId.KILO_FREE) {
      kiloProvider.sanitizeModelId(currentPrefs.kiloModelId)
    } else {
      val preferredGemini = conv.modelId.takeIf { it.startsWith("gemini-") } ?: currentPrefs.geminiModelId
      selectGeminiModelByDifficulty(
        requestedModelId = preferredGemini,
        suggestHeavyModel = routingDecision.suggestHeavyModel || isResume,
      )
    }

    val s = TurnStreamingState(
      conversationId = conversationId,
      liveMessageId = safeId("a_${System.nanoTime()}"),
      startedAt = startedAt,
      activeProviderId = initialProviderId,
      effectiveModel = initialModel,
      activeModelLabel = initialModel,
      provider = providerFor(initialProviderId),
    )
    var compactSummary: String? = conv.compactSummary
    var effectiveTitle = conv.title

    fun emitSoon(force: Boolean = false) {
      val now = System.currentTimeMillis()
      val prev = lastEmitMs[conversationId] ?: 0L
      val len = s.mdTracker.currentLength
      val intervalMs = when {
        len >= 4_000 -> 260L
        len >= 1_500 -> 180L
        else -> 80L
      }
      if (force || now - prev >= intervalMs) {
        lastEmitMs[conversationId] = now
        val cur = runsState.value[conversationId] ?: ActiveRunState(conversationId, isRunning = true)
        runsState.value = runsState.value + (
          conversationId to cur.copy(
            isRunning = true,
            isSentToModel = s.sentToModelRef.get(),
            streamingMessage = s.buildMessage(),
          )
        )
      }
    }

    emitSoon(force = true)

    val maxRounds = when (currentPrefs.searchDepth) {
      SearchDepth.DEEP -> 10
      SearchDepth.DEEP_RESEARCH -> 12
      else -> 8
    }

    val outcome = executeWithStallWatchdog(
      watchdogScope = scope,
      timeoutMs = currentPrefs.stallTimeoutSeconds * 1_000L,
      noticeMs = currentPrefs.stallNoticeSeconds * 1_000L,
      isPaused = { s.watchdogPausedRef.get() },
      lastActivityMs = { s.lastActivityMsRef.get() },
      resetActivityMs = { s.lastActivityMsRef.set(System.currentTimeMillis()) },
      onNotice = { idle ->
        val notice = if (s.activeProviderId == AiProviderId.KILO_FREE) {
          "Kilo đang phản hồi chậm (${idle / 1000}s) — Thử Gemini?"
        } else {
          "Đang chờ mô hình phản hồi (${idle / 1000}s)…"
        }
        val cur = runsState.value[conversationId] ?: ActiveRunState(conversationId, isRunning = true)
        runsState.value = runsState.value + (conversationId to cur.copy(stallNotice = notice))
      },
      timeoutErrorFactory = {
        AppError.Network(
          message = "Phản hồi AI bị treo quá ${currentPrefs.stallTimeoutSeconds}s. Bạn có thể thử lại hoặc đổi mô hình.",
        )
      },
    ) {
      if (!isIncog && (conv.title == "Cuộc trò chuyện mới" || conv.title.isBlank())) {
        val autoTitle = userText.replace("\n", " ").trim().take(48).ifBlank { "Hội thoại MailAI" }
        effectiveTitle = autoTitle
        repository.renameConversation(conversationId, autoTitle)
      }

      val ctx = contextBuilder.build(
        conv = conv,
        conversationId = conversationId,
        accountId = accountId,
        accountEmail = accountEmail,
        userText = userText,
        isIncog = isIncog,
        isResume = isResume,
        hasGmailAccount = hasGmailAccount,
        currentPrefs = currentPrefs,
        routingDecision = routingDecision,
        initialProvider = s.provider,
        initialProviderId = s.activeProviderId,
        initialModel = s.effectiveModel,
        initialCompactSummary = compactSummary,
        activeProviderIdProvider = { s.activeProviderId },
        effectiveModelProvider = { s.effectiveModel },
        compactSummaryProvider = { compactSummary },
        roundsWithoutTodoUpdateProvider = { s.roundsWithoutTodoUpdate },
        onActivity = { s.lastActivityMsRef.set(System.currentTimeMillis()) },
      )
      compactSummary = ctx.initialCompactSummary
      var hasUntrustedEmailInSession = ctx.initialHasUntrustedEmail
      val llmMessages = ctx.llmMessages

      var turnLoop = 0
      var didFallbackToKilo = false
      var overflowRecoveries = 0
      s.lastActivityMsRef.set(System.currentTimeMillis())

      while (turnLoop < maxRounds) {
        turnLoop++
        val toolCalls = mutableListOf<LlmToolCall>()
        val providerParts = mutableListOf<ProviderTurnPart>()
        val roundText = StringBuilder()
        val roundReasoning = StringBuilder()
        var roundTruncated = false

        suspend fun runOnce(): Int = streamRunner.streamOnce(
          accountId = accountId,
          state = s,
          ctx = ctx,
          targetProvider = s.provider,
          targetModel = s.effectiveModel,
          toolCalls = toolCalls,
          providerParts = providerParts,
          roundText = roundText,
          roundReasoning = roundReasoning,
          onTruncated = { roundTruncated = true },
          emitSoon = ::emitSoon,
          thinkingLevel = currentPrefs.geminiThinkingLevel,
        )

        var lastRawEstimate = 0
        try {
          lastRawEstimate = runOnce()
        } catch (err: Throwable) {
          if (err is CancellationException) throw err
          val overflow = ContextOverflow.detect(err.message)
          if (overflow != null && overflowRecoveries < ContextOverflow.MAX_RECOVERIES) {
            overflowRecoveries++
            val prevScale = estimateScales[s.effectiveModel] ?: 1.0
            estimateScales[s.effectiveModel] = ContextOverflow.calibrateScale(lastRawEstimate, overflow.reportedTokens, prevScale)
            if (!isIncog && ctx.allMessages.size > 4) {
              val (older, _) = HistoryCompactor.recentWindow(ctx.allMessages)
              compactSummary = LlmHistoryCompactor.summarizeWithLlm(
                s.provider, s.effectiveModel, older.ifEmpty { ctx.allMessages.dropLast(2) }, compactSummary,
              )
              compactSummary?.let { repository.saveCompactSummary(conversationId, it) }
            }
            val pruned = ToolOutputPruner.pruneForHistory(llmMessages, keepRecentToolGroups = 1, maxOldChars = 220)
            llmMessages.clear()
            llmMessages.addAll(if (pruned.size > 6) pruned.takeLast(6) else pruned)
            toolCalls.clear(); providerParts.clear(); roundText.clear(); roundReasoning.clear(); roundTruncated = false
            runOnce()
          } else {
            val canFallback = currentPrefs.autoFallbackToKilo &&
              !didFallbackToKilo &&
              s.activeProviderId == AiProviderId.GEMINI &&
              (err is AppError.QuotaExhausted || err is AppError.Network || isTransientAiFailure(err) || err.message?.contains("429") == true)
            if (canFallback) {
              didFallbackToKilo = true
              s.activeProviderId = AiProviderId.KILO_FREE
              s.effectiveModel = kiloProvider.sanitizeModelId(currentPrefs.kiloModelId)
              s.activeModelLabel = s.effectiveModel
              s.provider = kiloProvider
              repository.recordStat("fallback_switches")
              store.saveMessageAny(
                accountId,
                ChatMessage(
                  id = safeId("fb_${System.nanoTime()}"),
                  conversationId = conversationId,
                  role = MessageRole.SYSTEM,
                  content = "Gemini tạm quá tải — tự động chuyển sang ${s.effectiveModel} (Kilo Free).",
                  createdAtMs = System.currentTimeMillis(),
                  isSystemNotice = true,
                ),
              )
              toolCalls.clear(); providerParts.clear(); roundText.clear(); roundReasoning.clear(); roundTruncated = false
              runOnce()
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
            hasPriorToolsOrToolResult = s.steps.isNotEmpty() || llmMessages.lastOrNull()?.role == LlmRole.TOOL,
            continuationsUsed = s.answerContinuations,
          )
          if (plan != null) {
            s.answerContinuations++
            if (plan.disableThinking) s.disableThinkingNextRound = true
            if (!plan.assistantPartialText.isNullOrBlank()) {
              llmMessages.add(
                LlmMessage(
                  role = LlmRole.ASSISTANT,
                  text = plan.assistantPartialText,
                  sourceProvider = s.activeProviderId,
                  sourceModelId = s.activeModelLabel,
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
            sourceProvider = s.activeProviderId,
            sourceModelId = s.activeModelLabel,
          ),
        )

        val dedupCalls = toolCalls.filter { c ->
          val fp = "${c.name}:${c.argumentsJson}"
          if (fp in s.deterministicFailures) {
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

        val roundOutcome = toolRoundRunner.runRound(
          accountId = accountId,
          conversationId = conversationId,
          dedupCalls = dedupCalls,
          useMemory = ctx.useMemory,
          searchDepth = ctx.searchDepth,
          hasGmailAccount = hasGmailAccount,
          recoveryLedger = ctx.recoveryLedger,
          searchBudget = ctx.searchBudget,
          hasUntrustedEmailInSession = hasUntrustedEmailInSession,
          userProvidedUrls = ctx.userProvidedUrls,
          watchdogPausedRef = s.watchdogPausedRef,
          steps = s.steps,
          pendingActions = s.pendingActions,
          deterministicFailures = s.deterministicFailures,
          succeededTools = s.succeededTools,
          loadedToolNames = ctx.loadedToolNames,
          citations = s.citations,
          webSources = s.webSources,
          artifacts = s.artifacts,
          chatHistoryMatches = s.chatHistoryMatches,
          memoryReceipts = s.memoryReceipts,
          llmMessages = llmMessages,
          emitForce = { emitSoon(force = true) },
        )
        s.roundsWithoutTodoUpdate = if (roundOutcome.anyTodoUpdated) 0 else s.roundsWithoutTodoUpdate + 1
        if (roundOutcome.sawUntrustedEmail) hasUntrustedEmailInSession = true

        if (s.pendingActions.isNotEmpty()) {
          if (s.mdTracker.finalRaw().isBlank()) {
            s.mdTracker.append("Tôi đã chuẩn bị thao tác cần bạn xác nhận ở thẻ bên dưới trước khi thực hiện.")
          }
          break
        }
      }
    }
    if (outcome.error != null && s.providerError == null) {
      s.providerError = outcome.error
    }
    if (s.providerError == null && s.mdTracker.finalRaw().isBlank() && s.pendingActions.isEmpty() && s.artifacts.isEmpty()) {
      s.providerError = TurnResponseRecovery.emptyCompletionError(s.reasoningBuf.length)
    }

    withContext(NonCancellable) {
      val rawBaseMsg = s.buildMessage(done = true).copy(providerLabel = s.activeProviderId.displayName)
      val claimWarnings = if (s.providerError == null) {
        DraftSelfCheck.checkCompletionClaims(rawBaseMsg.content, s.succeededTools)
      } else emptyList()
      val baseMsg = if (claimWarnings.isNotEmpty()) {
        val note = claimWarnings.joinToString("\n") { "> [!WARNING]\n> $it" }
        rawBaseMsg.copy(content = "${rawBaseMsg.content.trimEnd()}\n\n$note")
      } else {
        rawBaseMsg
      }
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
      store.saveMessageAny(accountId, finalMsg)
      val nextTaskStatus = when {
        s.providerError == null -> "idle"
        s.providerError is AppError.QuotaExhausted -> "idle"
        else -> "interrupted"
      }
      val nextPauseReason = if (nextTaskStatus == "interrupted") finalMsg.errorMessage else null
      store.saveConversationAny(
        conv.copy(
          title = effectiveTitle,
          updatedAtMs = System.currentTimeMillis(),
          compactSummary = compactSummary,
          taskStatus = nextTaskStatus,
          taskPauseReason = nextPauseReason,
        ),
      )
    }
  }
}
