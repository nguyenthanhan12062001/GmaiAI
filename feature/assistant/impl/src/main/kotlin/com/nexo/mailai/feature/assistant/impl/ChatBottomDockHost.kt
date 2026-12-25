package com.nexo.mailai.feature.assistant.impl

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun ChatBottomDockHost(
  state: AssistantUiState,
  onEvent: (AssistantUiEvent) -> Unit,
  onOpenThread: (accountId: String, threadId: String) -> Unit,
  onOpenPromptLibrary: () -> Unit,
) {
  TaskProgressCard(
    conversation = state.activeConversation,
    isRunning = state.isRunning,
    onResume = { onEvent(AssistantUiEvent.ResumeInterruptedTask) },
    onDismiss = { onEvent(AssistantUiEvent.DismissInterruptedTask) },
  )
  MessageQueueCard(
    queue = state.queuedMessages,
    onEdit = { id, text -> onEvent(AssistantUiEvent.EditQueued(id, text)) },
    onMove = { id, delta -> onEvent(AssistantUiEvent.MoveQueued(id, delta)) },
    onRemove = { id -> onEvent(AssistantUiEvent.RemoveQueued(id)) },
    onSendNow = { id -> onEvent(AssistantUiEvent.SendQueuedNow(id)) },
  )
  FloatingTaskDock(
    conversationKey = state.activeConversation?.id,
    todos = state.activeTodos,
    enabled = state.showTodoPill,
  )
  ChatContextChipsRow(
    state = state,
    onOpenThread = onOpenThread,
    onDetachThread = { onEvent(AssistantUiEvent.DetachThread) },
    onRemoveChip = { onEvent(AssistantUiEvent.RemoveContextChip(it)) },
  )
  SlashAndMentionPopup(
    composerText = state.composerText,
    promptTemplates = state.promptTemplates,
    recentThreads = state.recentThreads,
    labels = state.availableLabels,
    onSelectSlash = { item ->
      when (item.command) {
        "/compact" -> {
          onEvent(AssistantUiEvent.UpdateComposerText(""))
          onEvent(AssistantUiEvent.CompactConversation)
        }
        "/incognito" -> {
          onEvent(AssistantUiEvent.UpdateComposerText(""))
          onEvent(AssistantUiEvent.StartIncognito)
        }
        else -> onEvent(AssistantUiEvent.UpdateComposerText(item.insertText))
      }
    },
    onAttachThread = { tid, subj ->
      onEvent(AssistantUiEvent.UpdateComposerText(ChatSlashCommands.replaceActiveMention(state.composerText, "")))
      onEvent(AssistantUiEvent.AttachThread(tid, subj))
    },
    onSelectLabel = { lbl ->
      onEvent(AssistantUiEvent.UpdateComposerText(ChatSlashCommands.replaceActiveMention(state.composerText, "")))
      onEvent(AssistantUiEvent.AddContextChip(ContextAttachmentChip("lbl_$lbl", "label", "Nhãn: $lbl")))
    },
    onOpenPromptsManager = onOpenPromptLibrary,
  )

  if (state.activeAccount != null && state.composerText.isBlank() && !state.isRunning) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = 14.dp, vertical = 2.dp)
        .testTag("mail_quick_workflows_row"),
    ) {
      MailQuickWorkflows.items.forEach { wf ->
        FilterChip(
          selected = false,
          onClick = { onEvent(AssistantUiEvent.SendPromptDirectly(wf.prompt)) },
          label = { Text(wf.labelVi, maxLines = 1) },
          modifier = Modifier.testTag("quick_workflow_${wf.id}"),
        )
      }
    }
  }
}
