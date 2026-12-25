package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.AppError
import com.nexo.mailai.core.common.isAuthError
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.model.AgentStep
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatHistoryMatch
import com.nexo.mailai.core.model.ChatMemoryReceipt
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.EmailCitation
import com.nexo.mailai.core.model.GeminiThinkingMode
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.UsageEventRecord
import com.nexo.mailai.core.model.WebSourceReceipt
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Mutable accumulator and streaming snapshot builder for a single RunManager turn.
 */
internal class TurnStreamingState(
  val conversationId: String,
  val liveMessageId: String,
  val startedAt: Long,
  var activeProviderId: AiProviderId,
  var effectiveModel: String,
  var activeModelLabel: String,
  var provider: LlmProvider,
) {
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
  val succeededTools = mutableSetOf<String>()
  var providerError: Throwable? = null
  val lastActivityMsRef = AtomicLong(System.currentTimeMillis())
  val watchdogPausedRef = AtomicBoolean(false)
  val sentToModelRef = AtomicBoolean(false)
  var answerContinuations = 0
  var disableThinkingNextRound = false
  var roundsWithoutTodoUpdate = 0

  fun buildMessage(done: Boolean = false): ChatMessage {
    val distinctCitations = citations.distinctBy { it.threadId }
    val distinctWeb = webSources.distinctBy { canonicalResultUrl(it.url) }
    val ctxSummary = buildList {
      if (distinctCitations.isNotEmpty()) add("${distinctCitations.size} thư")
      if (distinctWeb.isNotEmpty()) add("${distinctWeb.size} nguồn web")
    }.takeIf { it.isNotEmpty() }?.joinToString(" · ")?.let { "Đã tham chiếu $it" }
    val resolvedErrorMessage = providerError?.let { err ->
      err.message?.takeIf { it.isNotBlank() } ?: err::class.simpleName ?: "Không thể hoàn tất phản hồi AI."
    }
    return ChatMessage(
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
}

/**
 * Streams a single model round and records usage, parts, citations, and model switch notices.
 */
internal class RunStreamRoundRunner(
  private val store: RunIncognitoStore,
  private val estimateScales: ConcurrentHashMap<String, Double>,
  private val sideContexts: ConcurrentHashMap<String, RunManager.SideContext>,
  private val contextBreakdownsState: MutableStateFlow<Map<String, ContextBreakdown>>,
) {
  suspend fun streamOnce(
    accountId: String,
    state: TurnStreamingState,
    ctx: TurnPromptContext,
    targetProvider: LlmProvider,
    targetModel: String,
    toolCalls: MutableList<LlmToolCall>,
    providerParts: MutableList<ProviderTurnPart>,
    roundText: StringBuilder,
    roundReasoning: StringBuilder,
    onTruncated: () -> Unit,
    emitSoon: (force: Boolean) -> Unit,
    thinkingLevel: GeminiThinkingMode = GeminiThinkingMode.AUTO,
  ): Int {
    val split = ctx.currentToolSplit()
    val staticPrompt = ctx.buildStaticSystemPrompt(split)
    val dynamicBlock = ctx.buildDynamicContextBlock()
    val scale = estimateScales[targetModel] ?: 1.0
    val rawEst = HistoryCompactor.estimateLlmTokens(staticPrompt, ctx.llmMessages)
    val scaledEst = (rawEst * scale).toInt()
    val requestBaseMessages = if (scaledEst > (ctx.effectiveLimit * 0.65).toInt().coerceAtLeast(12_000)) {
      ToolOutputPruner.pruneForHistory(ctx.llmMessages, keepRecentToolGroups = 1, maxOldChars = 280)
    } else {
      ctx.llmMessages.toList()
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
    contextBreakdownsState.value = contextBreakdownsState.value + (
      state.conversationId to ContextBreakdown.ofLlmRequest(
        staticPrompt = staticPrompt,
        attachedTools = split.attached,
        deferredTools = split.deferred,
        messages = messagesWithDynamic,
        contextLimitTokens = ctx.effectiveLimit,
      )
    )
    sideContexts[state.conversationId] = RunManager.SideContext(
      systemPrompt = staticPrompt,
      tools = split.attached,
      messages = messagesWithDynamic,
      cacheKey = state.conversationId,
    )
    if (state.sentToModelRef.compareAndSet(false, true)) emitSoon(true)

    targetProvider.stream(
      LlmRequest(
        systemPrompt = staticPrompt,
        messages = messagesWithDynamic,
        tools = split.attached,
        modelId = targetModel,
        cacheKey = state.conversationId,
        disableThinking = state.disableThinkingNextRound,
        thinkingLevel = thinkingLevel,
      ),
    ).collect { ev ->
      state.lastActivityMsRef.set(System.currentTimeMillis())
      when (ev) {
        is StreamEvent.TextDelta -> {
          roundText.append(ev.delta)
          state.mdTracker.append(ev.delta)
          emitSoon(false)
        }
        is StreamEvent.ReasoningDelta -> {
          state.reasoningBuf.append(ev.delta)
          roundReasoning.append(ev.delta)
          emitSoon(false)
        }
        is StreamEvent.ToolCallComplete -> {
          toolCalls.add(ev.call)
          providerParts.add(ProviderTurnPart.ToolCall(ev.call))
        }
        is StreamEvent.ProviderPartCaptured -> {
          val incoming = ev.part
          val prev = providerParts.lastOrNull()
          if (
            incoming is ProviderTurnPart.Text && !incoming.isThought && incoming.thoughtSignature.isNullOrEmpty() &&
            prev is ProviderTurnPart.Text && !prev.isThought && prev.thoughtSignature.isNullOrEmpty()
          ) {
            providerParts[providerParts.lastIndex] = prev.copy(text = prev.text + incoming.text)
          } else {
            providerParts.add(incoming)
          }
        }
        is StreamEvent.ModelSwitched -> {
          state.activeModelLabel = ev.toModel
          store.saveMessageAny(
            accountId,
            ChatMessage(
              id = safeId("sw_${System.nanoTime()}"),
              conversationId = state.conversationId,
              role = MessageRole.SYSTEM,
              content = "Tự động chuyển sang ${ev.toModel} (${ev.reason}).",
              createdAtMs = System.currentTimeMillis(),
              isSystemNotice = true,
            ),
          )
        }
        is StreamEvent.Usage -> {
          state.lastPromptTokens += ev.usage.inputTokens
          state.lastCompletionTokens += ev.usage.outputTokens
          state.lastCachedTokens += ev.usage.cachedInputTokens
          state.lastCacheWriteTokens += ev.usage.cacheWriteTokens
          if (ev.usage.cacheReported) state.anyCacheReported = true
          store.recordUsageAny(
            UsageEventRecord(
              conversationId = state.conversationId,
              turnId = state.liveMessageId,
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
        is StreamEvent.Truncated -> onTruncated()
        StreamEvent.Done -> emitSoon(true)
      }
    }
    return rawEst
  }
}
