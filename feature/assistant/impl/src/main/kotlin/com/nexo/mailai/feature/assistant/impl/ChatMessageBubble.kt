package com.nexo.mailai.feature.assistant.impl

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.designsystem.MonoFontFamily
import com.nexo.mailai.core.model.AgentStep
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.UsageEventRecord
import kotlinx.coroutines.delay

@Composable
internal fun ChatMessageBubble(
  message: ChatMessage,
  turnUsageRows: List<UsageEventRecord>,
  showCacheBadge: Boolean,
  isHighlighted: Boolean,
  isSendingUserMessage: Boolean,
  accountId: String,
  accountMemories: List<AiMemoryItem>,
  accountSignature: String,
  isRunning: Boolean,
  isSpeaking: Boolean,
  inlineDraftStatus: Map<String, InlineDraftStatus>,
  inlineDraftEdits: Map<String, InlineDraftEditState>,
  senderSuggestions: List<String>,
  replyContextSubject: String?,
  followUpChips: List<String>,
  onEditStateChange: (String, InlineDraftEditState) -> Unit,
  onQuerySenders: (String) -> Unit,
  onAiRewriteInline: (suspend (String, String, String) -> Result<String>)?,
  onOpenThread: (String, String) -> Unit,
  onOpenCompose: (String, String, String, String) -> Unit,
  onAttachFileToCompose: ((String, String, String) -> Unit)?,
  onOpenConversation: (String) -> Unit,
  onUpdateMemory: (AiMemoryItem) -> Unit,
  onToggleMemoryEnabled: (String, Boolean) -> Unit,
  onDeleteMemory: (String) -> Unit,
  onInspectStep: (AgentStep) -> Unit,
  onApprove: (PendingAction, String?) -> Unit,
  onDeny: (PendingAction, String) -> Unit,
  onApproveAll: (List<PendingAction>) -> Unit,
  onSaveInlineDraft: (AiArtifact, String, String, String, String, String, List<String>) -> Unit,
  onSendInlineDraft: (AiArtifact, String, String, String, String, String, List<String>) -> Unit,
  onCopy: () -> Unit,
  onCopyPlain: () -> Unit,
  onSelectText: () -> Unit,
  onQuoteAsk: (String) -> Unit,
  isErrorDismissed: Boolean,
  onDismissError: () -> Unit,
  onSwitchToKiloAuto: () -> Unit,
  onSelectVariant: (Int) -> Unit,
  onEntityChipClick: (SmartEntityChip) -> Unit,
  onToggleSpeak: () -> Unit,
  onRegenerate: () -> Unit,
  onFeedback: (String) -> Unit,
  onTogglePin: () -> Unit,
  onFork: () -> Unit,
  onExport: () -> Unit,
  onFollowUpClick: (String) -> Unit,
  onEdit: () -> Unit,
  onReLogin: () -> Unit,
  onSwitchToGemini: () -> Unit,
  onNotify: (String) -> Unit,
) {
  if (message.isSystemNotice) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
      Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Text(
          text = message.content,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
        )
      }
    }
    return
  }

  val isUser = message.role == MessageRole.USER
  var highlightedCitation by remember(message.id) { mutableStateOf<Int?>(null) }
  var copied by remember(message.id) { mutableStateOf(false) }
  LaunchedEffect(copied) {
    if (copied) {
      delay(1_800L)
      copied = false
    }
  }
  LaunchedEffect(highlightedCitation) {
    if (highlightedCitation != null) {
      delay(2_200L)
      highlightedCitation = null
    }
  }

  val entityChips = remember(isUser, message.isStreaming, message.content) {
    if (!isUser && !message.isStreaming) EntityExtractor.extract(message.content) else emptyList()
  }
  val usageBadge = remember(message.promptTokens, message.completionTokens) {
    formatTokenUsageCompact(message.promptTokens, message.completionTokens)
  }

  Column(
    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    verticalArrangement = Arrangement.spacedBy(8.dp),
    modifier = Modifier
      .fillMaxWidth()
      .then(
        if (isHighlighted) Modifier.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
        else Modifier,
      ),
  ) {
    if (isUser) {
      UserMessageBubble(
        message = message,
        isSendingUserMessage = isSendingUserMessage,
        copied = copied,
        onCopyClick = { onCopy(); copied = true },
        onEdit = onEdit,
      )
      return@Column
    }

    // Assistant message: open ChatGPT/Claude reading flow (no heavy bubble box)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(20.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)),
      ) {
        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(12.dp))
      }
      Text(
        text = message.modelId?.substringAfterLast('/')?.substringBefore(':')?.ifBlank { "MailAI" } ?: "MailAI",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (!usageBadge.isNullOrBlank()) {
        Text(
          text = "· $usageBadge",
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
          color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
        )
      }
    }

    if (message.citations.isNotEmpty() || message.webSources.isNotEmpty() || !message.contextSummary.isNullOrBlank()) {
      ContextSummaryPill(
        summary = message.contextSummary.orEmpty(),
        citationsCount = message.citations.size,
        webCount = message.webSources.size,
      )
    }

    val reasoning = message.reasoningContent
    if (!reasoning.isNullOrBlank()) {
      ReasoningBlock(
        reasoning = reasoning,
        isStreaming = message.isStreaming,
        hasAnswerContent = message.content.isNotBlank(),
      )
    }

    if (message.steps.isNotEmpty()) {
      ActivityBlock(
        steps = message.steps,
        durationMs = message.durationMs,
        isRunning = message.isStreaming,
        onInspectStep = onInspectStep,
      )
    }

    if (message.content.isBlank() && message.isStreaming && reasoning.isNullOrBlank() && message.steps.isEmpty()) {
      ThinkingSkeletonShimmer(modifier = Modifier.padding(vertical = 2.dp))
    } else if (message.content.isNotBlank()) {
      RichMarkdownContent(
        markdown = message.content,
        isStreaming = message.isStreaming,
        webSources = message.webSources,
        messageKey = message.id,
        onCitationClick = { idx -> highlightedCitation = idx },
        onLinkError = onNotify,
        modifier = Modifier.fillMaxWidth(),
      )
    }

    if (message.citations.isNotEmpty()) {
      EmailPreviewCardsRow(message.citations, onOpenThread)
    }

    if (message.webSources.isNotEmpty()) {
      WebSourcesRow(
        sources = message.webSources,
        highlightedIndex = highlightedCitation,
        onOpenError = onNotify,
      )
    }

    if (entityChips.isNotEmpty()) {
      SmartEntityChipsRow(chips = entityChips, onChipClick = onEntityChipClick)
    }

    if (message.chatHistoryMatches.isNotEmpty()) {
      ChatHistoryMatchesRow(matches = message.chatHistoryMatches, onOpenConversation = onOpenConversation)
    }

    if (message.memoryReceipts.isNotEmpty()) {
      ChatMemoryReceiptsRow(
        receipts = message.memoryReceipts,
        accountMemories = accountMemories,
        isRunning = isRunning,
        onUpdateMemory = onUpdateMemory,
        onToggleEnabled = onToggleMemoryEnabled,
        onDeleteMemory = onDeleteMemory,
      )
    }

    if (message.artifacts.isNotEmpty()) {
      message.artifacts.forEach { a ->
        val editKey = "${message.id}:${a.id}"
        ArtifactCard(
          artifact = a,
          status = inlineDraftStatus[a.id] ?: InlineDraftStatus(),
          editState = inlineDraftEdits[editKey],
          onEditStateChange = { onEditStateChange(editKey, it) },
          senderSuggestions = senderSuggestions,
          onQuerySenders = onQuerySenders,
          accountSignature = accountSignature,
          replyContextSubject = replyContextSubject,
          onAiRewrite = onAiRewriteInline,
          onOpenCompose = { to, subj, body -> onOpenCompose(accountId, to, subj, body) },
          onSaveDraft = { to, cc, bcc, subj, body, atts -> onSaveInlineDraft(a, to, cc, bcc, subj, body, atts) },
          onSendDraft = { to, cc, bcc, subj, body, atts -> onSendInlineDraft(a, to, cc, bcc, subj, body, atts) },
          onOpenSentThread = a.replyToThreadId?.let { tid -> { onOpenThread(accountId, tid) } },
          onAttachToCompose = onAttachFileToCompose?.let { cb -> { uri, name -> cb(accountId, uri, name) } },
          onOpenThread = { tid -> onOpenThread(accountId, tid) },
          onNotify = onNotify,
        )
      }
    }

    if (message.pendingActions.isNotEmpty()) {
      val batchApprovable = message.pendingActions.filter { it.toolName != "ask_user" }
      if (batchApprovable.size > 1) {
        Surface(
          shape = MailAiChatShapes.CompactStrip,
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text("${batchApprovable.size} thao tác chờ duyệt", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { onApproveAll(batchApprovable) }) { Text("Duyệt tất cả") }
          }
        }
      }
      message.pendingActions.forEach { action ->
        val editKey = "${message.id}:${action.id}"
        PendingApprovalCard(
          action = action,
          status = inlineDraftStatus[action.id] ?: InlineDraftStatus(),
          editState = inlineDraftEdits[editKey],
          onEditStateChange = { onEditStateChange(editKey, it) },
          senderSuggestions = senderSuggestions,
          onQuerySenders = onQuerySenders,
          accountSignature = accountSignature,
          onAiRewrite = onAiRewriteInline,
          onApprove = { overrideJson -> onApprove(action, overrideJson) },
          onDeny = { note -> onDeny(action, note) },
          onOpenCompose = { to, subj, body -> onOpenCompose(accountId, to, subj, body) },
        )
      }
    }

    if (message.errorMessage != null && !isErrorDismissed) {
      AssistantErrorCard(
        message = message,
        onDismissError = onDismissError,
        onReLogin = onReLogin,
        onSwitchToGemini = onSwitchToGemini,
        onSwitchToKiloAuto = onSwitchToKiloAuto,
        onRegenerate = onRegenerate,
      )
    }

    if (showCacheBadge && turnUsageRows.isNotEmpty()) {
      CacheUsageFooter(
        rows = turnUsageRows,
        running = message.isStreaming,
        durationMs = message.durationMs,
      )
    }

    if (!message.isStreaming) {
      AssistantActionBar(
        message = message,
        accountId = accountId,
        copied = copied,
        isSpeaking = isSpeaking,
        onCopyClick = { onCopy(); copied = true },
        onCopyPlain = onCopyPlain,
        onSelectText = onSelectText,
        onQuoteAsk = onQuoteAsk,
        onOpenCompose = onOpenCompose,
        onSelectVariant = onSelectVariant,
        onToggleSpeak = onToggleSpeak,
        onRegenerate = onRegenerate,
        onFeedback = onFeedback,
        onTogglePin = onTogglePin,
        onFork = onFork,
        onExport = onExport,
      )
    }

    if (followUpChips.isNotEmpty()) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      ) {
        followUpChips.forEach { chip ->
          AssistChip(
            onClick = { onFollowUpClick(chip) },
            label = { Text(chip, style = MaterialTheme.typography.labelSmall) },
          )
        }
      }
    }
  }
}
