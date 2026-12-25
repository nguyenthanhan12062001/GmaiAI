package com.nexo.mailai.feature.assistant.impl

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.UsageEventRecord

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatScreenSheetsHost(
  state: AssistantUiState,
  context: Context,
  clipboard: ClipboardManager,
  displayMessages: List<ChatMessage>,
  pinnedMessages: List<ChatMessage>,
  userMessagesForTimeline: List<ChatMessage>,
  usageByTurn: Map<String, List<UsageEventRecord>>,
  showModelSheet: Boolean,
  showContextSheet: Boolean,
  showPinnedSheet: Boolean,
  exportTarget: List<ChatMessage>?,
  editingMessage: ChatMessage?,
  editDraft: String,
  selectTextTarget: String?,
  showPromptLibrary: Boolean,
  showJumpTimeline: Boolean,
  onEvent: (AssistantUiEvent) -> Unit,
  onDismissModelSheet: () -> Unit,
  onDismissContextSheet: () -> Unit,
  onDismissPinnedSheet: () -> Unit,
  onDismissExport: () -> Unit,
  onEditDraftChange: (String) -> Unit,
  onDismissEdit: () -> Unit,
  onDismissSelectText: () -> Unit,
  onDismissPromptLibrary: () -> Unit,
  onDismissJumpTimeline: () -> Unit,
  onJumpToMessageId: (String) -> Unit,
) {
  if (showModelSheet) {
    ModelAndPersonaSheet(
      conversation = state.activeConversation,
      activeProvider = state.selectedProvider,
      activeKiloModelId = state.selectedKiloModelId,
      activeGeminiModelId = state.selectedGeminiModelId,
      geminiThinkingLevel = state.geminiThinkingLevel,
      kiloModels = state.kiloModels,
      isLoadingKiloModels = state.isLoadingKiloModels,
      kiloModelsError = state.kiloModelsError,
      searchDepth = state.searchDepth,
      onSelectProvider = { onEvent(AssistantUiEvent.SelectProvider(it)) },
      onSelectModel = { onEvent(AssistantUiEvent.SelectModel(it)) },
      onSelectGeminiThinkingLevel = { onEvent(AssistantUiEvent.SetGeminiThinkingLevel(it)) },
      onRefreshKiloModels = { onEvent(AssistantUiEvent.RefreshKiloModels) },
      onSelectPersona = { onEvent(AssistantUiEvent.SelectPersona(it)) },
      onToggleMemory = { onEvent(AssistantUiEvent.ToggleConversationMemory(it)) },
      onSelectSearchDepth = { onEvent(AssistantUiEvent.SetSearchDepth(it)) },
      onDismiss = onDismissModelSheet,
    )
  }

  if (showContextSheet) {
    ComposerContextSheet(
      recentThreads = state.recentThreads,
      labels = state.availableLabels,
      onAttachThread = { tid, subj -> onEvent(AssistantUiEvent.AttachThread(tid, subj)) },
      onSelectLabelScope = { lbl ->
        onEvent(AssistantUiEvent.AddContextChip(ContextAttachmentChip("lbl_$lbl", "label", "Nhãn: $lbl")))
      },
      onAttachFile = { chip -> onEvent(AssistantUiEvent.AddContextChip(chip)) },
      onDismiss = onDismissContextSheet,
    )
  }

  if (showPinnedSheet) {
    ModalBottomSheet(onDismissRequest = onDismissPinnedSheet) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text("Tin nhắn đã ghim", style = MaterialTheme.typography.titleMedium)
        pinnedMessages.forEach { pm ->
          Surface(
            shape = MailAiChatShapes.Callout,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            onClick = {
              onDismissPinnedSheet()
              onJumpToMessageId(pm.id)
            },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(pm.content.take(140), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
          }
        }
        Spacer(Modifier.height(16.dp))
      }
    }
  }

  exportTarget?.let { msgs ->
    var includeSteps by remember { mutableStateOf(false) }
    var redactEmails by remember { mutableStateOf(false) }
    val title = ChatExportHelper.exportConversationTitle(state.activeConversation)
    AlertDialog(
      onDismissRequest = onDismissExport,
      title = { Text("Xuất & chia sẻ") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Kèm bước xử lý AI", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = includeSteps, onCheckedChange = { includeSteps = it })
          }
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Ẩn địa chỉ email", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = redactEmails, onCheckedChange = { redactEmails = it })
          }
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            AssistChip(onClick = {
              val text = ChatExportHelper.formatMarkdown(title, msgs, includeSteps, redactEmails)
              ChatExportHelper.sharePlainText(context, title, text)
              onDismissExport()
            }, label = { Text("Văn bản") })
            AssistChip(onClick = {
              val md = ChatExportHelper.formatMarkdown(title, msgs, includeSteps, redactEmails)
              ChatExportHelper.shareMarkdownFile(context, title, md)
              onDismissExport()
            }, label = { Text(".md") })
            AssistChip(onClick = {
              val txt = ChatExportHelper.formatMarkdown(title, msgs, includeSteps, redactEmails)
              ChatExportHelper.sharePdfFile(context, title, txt)
              onDismissExport()
            }, label = { Text(".pdf") })
          }
        }
      },
      confirmButton = { TextButton(onClick = onDismissExport) { Text("Đóng") } },
    )
  }

  if (state.showSideSheet) {
    SideQuestionSheet(
      entries = state.sideQuestions,
      onAsk = { onEvent(AssistantUiEvent.AskSideQuestion(it)) },
      onDismiss = { onEvent(AssistantUiEvent.DismissSideSheet) },
    )
  }

  state.expandedToolDetail?.let { (title, content) ->
    val lastAssistant = displayMessages.lastOrNull { it.role == MessageRole.ASSISTANT }
    val lastUsage = lastAssistant?.let { formatTokenUsageCompact(it.promptTokens, it.completionTokens) }
    val turnRows = lastAssistant?.let { msg ->
      usageByTurn[msg.id].orEmpty().ifEmpty { fallbackUsageRowForMessage(msg) }
    }.orEmpty()
    ToolDetailBottomSheet(
      title = title,
      content = content,
      usageLabel = lastUsage,
      turnUsageRows = turnRows,
      onDismiss = { onEvent(AssistantUiEvent.DismissToolDetail) },
    )
  }

  if (state.showKiloConsentDialog) {
    AlertDialog(
      onDismissRequest = { onEvent(AssistantUiEvent.DismissKiloConsent) },
      title = { Text("Lưu ý quyền riêng tư Kilo Free") },
      text = {
        Text("Kilo Free Gateway là dịch vụ bên thứ ba. Nội dung câu hỏi và trích đoạn email bạn nhờ AI xử lý sẽ được gửi tới gateway này. Chỉ bật nếu bạn đồng ý.")
      },
      confirmButton = { Button(onClick = { onEvent(AssistantUiEvent.ConfirmKiloConsent) }) { Text("Tôi đồng ý & Bật") } },
      dismissButton = { TextButton(onClick = { onEvent(AssistantUiEvent.DismissKiloConsent) }) { Text("Hủy") } },
    )
  }

  editingMessage?.let { target ->
    AlertDialog(
      onDismissRequest = onDismissEdit,
      title = { Text("Sửa câu hỏi & gửi lại") },
      text = {
        OutlinedTextField(value = editDraft, onValueChange = onEditDraftChange, modifier = Modifier.fillMaxWidth())
      },
      confirmButton = {
        TextButton(onClick = {
          if (editDraft.isNotBlank()) onEvent(AssistantUiEvent.EditAndResend(target, editDraft))
          onDismissEdit()
        }) { Text("Gửi lại") }
      },
      dismissButton = { TextButton(onClick = onDismissEdit) { Text("Hủy") } },
    )
  }

  selectTextTarget?.let { raw ->
    SelectTextBottomSheet(
      rawText = raw,
      onCopyPlain = { plain ->
        clipboard.setText(AnnotatedString(plain))
        onEvent(AssistantUiEvent.NotifySnackbar("Đã sao chép văn bản thuần."))
      },
      onQuoteAsk = { excerpt ->
        val quote = "> ${excerpt.replace("\n", " ").take(220)}\n\n"
        onEvent(AssistantUiEvent.UpdateComposerText(quote + state.composerText))
      },
      onDismiss = onDismissSelectText,
    )
  }

  if (showPromptLibrary) {
    PromptLibraryBottomSheet(
      templates = state.promptTemplates,
      onUse = { tpl -> onEvent(AssistantUiEvent.UpdateComposerText(tpl.content)) },
      onSave = { id, title, content -> onEvent(AssistantUiEvent.SavePromptTemplate(id, title, content)) },
      onDelete = { id -> onEvent(AssistantUiEvent.DeletePromptTemplate(id)) },
      onDismiss = onDismissPromptLibrary,
    )
  }

  if (showJumpTimeline) {
    JumpTimelineBottomSheet(
      userMessages = userMessagesForTimeline,
      onJump = onJumpToMessageId,
      onDismiss = onDismissJumpTimeline,
    )
  }
}
