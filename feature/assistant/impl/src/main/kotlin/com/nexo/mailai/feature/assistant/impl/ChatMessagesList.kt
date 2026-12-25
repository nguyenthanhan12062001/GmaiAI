package com.nexo.mailai.feature.assistant.impl

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.common.GUEST_ACCOUNT_ID
import com.nexo.mailai.core.common.MailSafetyRules
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.UsageEventRecord

@Composable
internal fun ChatMessagesList(
  state: AssistantUiState,
  displayMessages: List<ChatMessage>,
  usageByTurn: Map<String, List<UsageEventRecord>>,
  listState: LazyListState,
  highlightedMessageId: String?,
  speakingMessageId: String?,
  clipboard: ClipboardManager,
  haptics: HapticFeedback,
  onEvent: (AssistantUiEvent) -> Unit,
  onOpenThread: (accountId: String, threadId: String) -> Unit,
  onOpenCompose: (accountId: String, to: String, subject: String, body: String) -> Unit,
  onAttachFileToCompose: ((accountId: String, fileUri: String, fileName: String) -> Unit)?,
  onAiRewriteInline: (suspend (String, String, String) -> Result<String>)?,
  onApproveWithPermission: (messageId: String, action: PendingAction, overrideJson: String?) -> Unit,
  onSelectText: (String) -> Unit,
  onToggleSpeak: (messageId: String, content: String) -> Unit,
  onFollowUpClick: (String) -> Unit,
  onExportMessage: (ChatMessage) -> Unit,
  onEditMessage: (ChatMessage) -> Unit,
  onRequestReLogin: () -> Unit,
) {
  val lastUserIndex = remember(displayMessages) { displayMessages.indexOfLast { it.role == MessageRole.USER } }
  LazyColumn(
    state = listState,
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(18.dp),
    modifier = Modifier.fillMaxSize(),
  ) {
    itemsIndexed(displayMessages, key = { _, it -> it.id }) { idx, msg ->
      val isLatestAssistant = idx == displayMessages.lastIndex && msg.role == MessageRole.ASSISTANT && !msg.isStreaming
      val followUps = remember(isLatestAssistant, msg.id, msg.content, state.activeAccount != null) {
        if (isLatestAssistant) FollowUpSuggester.suggest(msg, state.activeAccount != null) else emptyList()
      }
      val isSendingUserMessage = isUserMessagePendingDelivery(msg.role == MessageRole.USER, idx == lastUserIndex, state)
      ChatMessageBubble(
        message = msg,
        turnUsageRows = usageByTurn[msg.id].orEmpty().ifEmpty { fallbackUsageRowForMessage(msg) },
        showCacheBadge = state.showCacheBadge,
        isHighlighted = msg.id == highlightedMessageId,
        isSendingUserMessage = isSendingUserMessage,
        accountId = state.activeAccount?.accountId ?: GUEST_ACCOUNT_ID,
        accountMemories = state.accountMemories,
        accountSignature = state.accountSignature,
        isRunning = state.isRunning,
        isSpeaking = speakingMessageId == msg.id,
        inlineDraftStatus = state.inlineDraftStatus,
        inlineDraftEdits = state.inlineDraftEdits,
        senderSuggestions = state.senderSuggestions,
        replyContextSubject = state.activeConversation?.attachedThreadSubject,
        followUpChips = followUps,
        onEditStateChange = { keyId, edit -> onEvent(AssistantUiEvent.UpdateInlineDraftEdit(keyId, edit)) },
        onQuerySenders = { q -> onEvent(AssistantUiEvent.QuerySenders(q)) },
        onAiRewriteInline = onAiRewriteInline,
        onOpenThread = onOpenThread,
        onOpenCompose = onOpenCompose,
        onAttachFileToCompose = onAttachFileToCompose,
        onOpenConversation = { onEvent(AssistantUiEvent.SelectConversation(it)) },
        onUpdateMemory = { onEvent(AssistantUiEvent.UpdateMemory(it)) },
        onToggleMemoryEnabled = { id, enabled -> onEvent(AssistantUiEvent.ToggleMemoryEnabled(id, enabled)) },
        onDeleteMemory = { onEvent(AssistantUiEvent.DeleteMemory(it)) },
        onInspectStep = { s -> onEvent(AssistantUiEvent.RequestToolDetail(s.id, s.title)) },
        onApprove = { a, overrideJson -> onApproveWithPermission(msg.id, a, overrideJson) },
        onDeny = { a, note -> onEvent(AssistantUiEvent.DenyAction(msg.id, a, note)) },
        onApproveAll = { list ->
          val reminderAction = list.firstOrNull { it.toolName == "reminder_set" }
          if (reminderAction != null) {
            onApproveWithPermission(msg.id, reminderAction, null)
            val others = list.filter { it.id != reminderAction.id }
            if (others.isNotEmpty()) onEvent(AssistantUiEvent.ApproveAllPending(msg.id, others))
          } else {
            onEvent(AssistantUiEvent.ApproveAllPending(msg.id, list))
          }
        },
        onSaveInlineDraft = { artifact, to, cc, bcc, subj, body, atts ->
          onEvent(AssistantUiEvent.SaveInlineDraft(msg.id, artifact, to, subj, body, cc, bcc, atts))
        },
        onSendInlineDraft = { artifact, to, cc, bcc, subj, body, atts ->
          haptics.performHapticFeedback(HapticFeedbackType.LongPress)
          onEvent(AssistantUiEvent.SendInlineDraft(msg.id, artifact, to, subj, body, cc, bcc, atts))
        },
        onCopy = {
          clipboard.setText(AnnotatedString(msg.content))
          onEvent(AssistantUiEvent.NotifySnackbar(if (msg.role == MessageRole.USER) "Đã sao chép tin nhắn." else "Đã sao chép phản hồi."))
        },
        onCopyPlain = {
          clipboard.setText(AnnotatedString(MailSafetyRules.stripMarkdownForPlainText(msg.content)))
          onEvent(AssistantUiEvent.NotifySnackbar("Đã sao chép văn bản thuần."))
        },
        onSelectText = { onSelectText(msg.content) },
        onQuoteAsk = { excerpt ->
          onEvent(AssistantUiEvent.UpdateComposerText("> ${excerpt.replace("\n", " ").take(220)}\n\n" + state.composerText))
        },
        isErrorDismissed = msg.id in state.dismissedErrorMessageIds,
        onDismissError = { onEvent(AssistantUiEvent.DismissMessageError(msg.id)) },
        onSwitchToKiloAuto = { onEvent(AssistantUiEvent.SelectModel(KILO_DEFAULT_MODEL)) },
        onSelectVariant = { vIdx -> onEvent(AssistantUiEvent.SelectMessageVariant(msg.id, vIdx)) },
        onEntityChipClick = { chip ->
          when (chip.kind) {
            EntityChipKind.DATE -> onEvent(AssistantUiEvent.SendPromptDirectly("Đặt lời nhắc cho ngày ${chip.value} liên quan đến nội dung trên."))
            EntityChipKind.EMAIL -> onOpenCompose(state.activeAccount?.accountId ?: GUEST_ACCOUNT_ID, chip.value, "", "")
            EntityChipKind.AMOUNT -> {
              clipboard.setText(AnnotatedString(chip.value))
              onEvent(AssistantUiEvent.NotifySnackbar("Đã sao chép ${chip.value}."))
            }
          }
        },
        onToggleSpeak = { onToggleSpeak(msg.id, msg.content) },
        onRegenerate = { onEvent(AssistantUiEvent.RegenerateLast) },
        onFeedback = { fb -> onEvent(AssistantUiEvent.SetMessageFeedback(msg.id, if (msg.feedback == fb) null else fb)) },
        onTogglePin = { onEvent(AssistantUiEvent.TogglePinMessage(msg.id, !msg.isPinned)) },
        onFork = { onEvent(AssistantUiEvent.ForkConversation(msg.id)) },
        onExport = { onExportMessage(msg) },
        onFollowUpClick = onFollowUpClick,
        onEdit = { onEditMessage(msg) },
        onReLogin = onRequestReLogin,
        onSwitchToGemini = { onEvent(AssistantUiEvent.SelectProvider(AiProviderId.GEMINI)) },
        onNotify = { onEvent(AssistantUiEvent.NotifySnackbar(it)) },
      )
    }
  }
}
