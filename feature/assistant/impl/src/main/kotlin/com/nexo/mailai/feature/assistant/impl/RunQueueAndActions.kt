package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.AppError
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.model.AgentStep
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.ChatMessageVariant
import com.nexo.mailai.core.model.ComposeDraft
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.StepStatus
import com.nexo.mailai.core.model.TodoStatus
import com.nexo.mailai.feature.compose.api.ComposeRepository
import com.nexo.mailai.feature.thread.api.ThreadRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Handles pending approval execution, inline draft save/send, message regeneration,
 * variant switching, and edit-and-resend actions on behalf of RunManager.
 */
internal class RunQueueAndActions(
  private val store: RunIncognitoStore,
  private val toolExecutor: ToolExecutor,
  private val todoStore: TodoStore,
  private val threadRepository: ThreadRepository,
  private val composeRepository: ComposeRepository,
  private val activeJobs: ConcurrentHashMap<String, Job>,
  private val pendingActionMutexes: ConcurrentHashMap<String, Mutex>,
  private val startTurn: (
    conversationId: String,
    accountId: String,
    userText: String,
    appendUserMessage: Boolean,
    isResume: Boolean,
    seedVariants: List<ChatMessageVariant>,
  ) -> Unit,
) {
  suspend fun regenerateLast(conversationId: String, accountId: String) {
    val msgs = store.loadMessagesAny(conversationId)
    val lastUser = msgs.lastOrNull { it.role == MessageRole.USER } ?: return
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
      store.deleteMessagesFromAny(conversationId, firstAfter.createdAtMs)
    }
    startTurn(conversationId, accountId, lastUser.content, false, false, seedVariants)
  }

  suspend fun selectMessageVariant(conversationId: String, messageId: String, index: Int) {
    val msgs = store.loadMessagesAny(conversationId)
    val target = msgs.firstOrNull { it.id == messageId } ?: return
    val variants = target.variants
    if (index !in variants.indices) return
    val chosen = variants[index]
    store.selectVariantAny(conversationId, messageId, chosen, variants, index)
  }

  suspend fun editAndResend(conversationId: String, accountId: String, targetUserMessage: ChatMessage, newText: String) {
    store.deleteMessagesFromAny(conversationId, targetUserMessage.createdAtMs)
    startTurn(conversationId, accountId, newText.trim(), true, false, emptyList())
  }

  suspend fun resolvePendingActionLocked(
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
      val initialTarget = store.loadMessagesAny(conversationId).firstOrNull { it.id == messageId } ?: return
      if (initialTarget.pendingActions.none { it.id == action.id }) {
        // Already resolved by an earlier sequential call or duplicate tap.
        onComplete?.invoke(Result.success("Thao tác này đã được xử lý trước đó."))
        return
      }
      val conv = store.loadConversationAny(conversationId) ?: return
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
      val latestTarget = store.loadMessagesAny(conversationId).firstOrNull { it.id == messageId } ?: initialTarget
      val updatedMsg = latestTarget.copy(
        pendingActions = latestTarget.pendingActions.filterNot { it.id == action.id },
        steps = latestTarget.steps.map { if (it.id == action.toolCallId) updatedStep else it }
          .ifEmpty { listOf(updatedStep) },
        waitedMs = latestTarget.waitedMs + waited,
      )
      store.saveMessageAny(accountId, updatedMsg)

      val systemPreviewText = if (action.toolName in setOf("web_fetch", "browser_read") && approve && !actionFailed) {
        "Đã mở và đọc trang web theo xác nhận của bạn."
      } else {
        resultText
      }
      // Post concise system notice confirming result to user.
      store.saveMessageAny(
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
      val allMsgsAfterSave = store.loadMessagesAny(conversationId)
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
        startTurn(conversationId, accountId, continuationPrompt, false, true, emptyList())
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
      val msgs = store.loadMessagesAny(conversationId)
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
        store.saveMessageAny(accountId, target.copy(artifacts = updatedArtifacts))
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
      val msgs = store.loadMessagesAny(conversationId)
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
        store.saveMessageAny(accountId, target.copy(artifacts = updatedArtifacts))
      }
      store.saveMessageAny(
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
}
