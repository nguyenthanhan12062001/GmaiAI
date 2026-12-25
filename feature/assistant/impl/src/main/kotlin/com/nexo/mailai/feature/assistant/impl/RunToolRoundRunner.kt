package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.AgentStep
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.ChatHistoryMatch
import com.nexo.mailai.core.model.ChatMemoryReceipt
import com.nexo.mailai.core.model.EmailCitation
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.StepStatus
import com.nexo.mailai.core.model.WebSourceReceipt
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal data class ToolRoundOutcome(
  val anyTodoUpdated: Boolean,
  val sawUntrustedEmail: Boolean,
)

/**
 * Executes a single round of tool calls (parallel for read-only, sequential for mutating/approval),
 * updating AgentStep entries, receipts, and tool result messages.
 */
internal class RunToolRoundRunner(
  private val toolExecutor: ToolExecutor,
  private val fullToolOutputs: ConcurrentHashMap<String, String>,
) {
  suspend fun runRound(
    accountId: String,
    conversationId: String,
    dedupCalls: List<LlmToolCall>,
    useMemory: Boolean,
    searchDepth: SearchDepth,
    hasGmailAccount: Boolean,
    recoveryLedger: RecoveryLedger,
    searchBudget: SearchSourceBudget?,
    hasUntrustedEmailInSession: Boolean,
    userProvidedUrls: Set<String>,
    watchdogPausedRef: AtomicBoolean,
    steps: MutableList<AgentStep>,
    pendingActions: MutableList<PendingAction>,
    deterministicFailures: MutableSet<String>,
    succeededTools: MutableSet<String>,
    loadedToolNames: MutableSet<String>,
    citations: MutableList<EmailCitation>,
    webSources: MutableList<WebSourceReceipt>,
    artifacts: MutableList<AiArtifact>,
    chatHistoryMatches: MutableList<ChatHistoryMatch>,
    memoryReceipts: MutableList<ChatMemoryReceipt>,
    llmMessages: MutableList<LlmMessage>,
    emitForce: () -> Unit,
  ): ToolRoundOutcome {
    val (readCalls, writeCalls) = dedupCalls.partition { call ->
      toolExecutor.schemaFor(call.name, useMemory, searchDepth, hasGmailAccount)?.isReadOnly == true
    }

    watchdogPausedRef.set(true)
    val results = mutableListOf<Pair<LlmToolCall, ToolExecutionResult>>()
    try {
      if (readCalls.isNotEmpty()) {
        val parallelRes = coroutineScope {
          readCalls.map { call ->
            async {
              val t0 = System.currentTimeMillis()
              val schema = toolExecutor.schemaFor(call.name, useMemory, searchDepth, hasGmailAccount)
              val title = toolExecutor.friendlyTitle(call.name, call.argumentsJson)
              val runningStep = AgentStep(call.id, call.name, title, call.argumentsJson, status = StepStatus.RUNNING, startedAtMs = t0)
              synchronized(steps) { steps.add(runningStep) }
              emitForce()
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
              val doneStep = runningStep.copy(
                outputPreview = exec.previewForUi,
                detailPending = exec.fullOutput != null,
                errorMessage = if (exec.isError) exec.outputForModel else null,
                status = stepStatus,
                tier = exec.pendingAction?.tier ?: schema?.tier ?: ActionTier.READ_ONLY,
                endedAtMs = System.currentTimeMillis(),
              )
              exec.fullOutput?.let { fullToolOutputs[call.id] = it }
              exec.pendingAction?.let { pa -> synchronized(pendingActions) { pendingActions.add(pa) } }
              synchronized(steps) {
                val idx = steps.indexOfFirst { it.id == call.id }
                if (idx >= 0) steps[idx] = doneStep
              }
              emitForce()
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
            tier = exec.pendingAction?.tier ?: schema?.tier ?: ActionTier.LIGHT_WRITE,
            startedAtMs = t0,
            endedAtMs = System.currentTimeMillis(),
          ),
        )
        exec.fullOutput?.let { fullToolOutputs[call.id] = it }
        exec.pendingAction?.let { pendingActions.add(it) }
        emitForce()
        results.add(call to exec)
      }
    } finally {
      watchdogPausedRef.set(false)
    }

    var sawUntrustedEmail = false
    val emailTools = setOf("search_emails", "get_inbox_summary", "read_thread", "read_attachment", "contact_brief", "unsubscribe_candidates")
    results.forEach { (call, exec) ->
      if (exec.isError) deterministicFailures.add("${call.name}:${call.argumentsJson}")
      else if (exec.pendingAction == null) succeededTools.add(call.name)
      if (call.name == DeferredTools.TOOL_SEARCH_NAME && !exec.isError) {
        DeferredTools.parseLoadedLine(exec.outputForModel).forEach { loadedToolNames += it }
      }
      if (!exec.isError && (exec.citations.isNotEmpty() || call.name in emailTools)) {
        sawUntrustedEmail = true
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

    return ToolRoundOutcome(
      anyTodoUpdated = results.any { it.second.todoUpdated },
      sawUntrustedEmail = sawUntrustedEmail,
    )
  }
}
