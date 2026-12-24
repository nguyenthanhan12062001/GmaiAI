package com.nexo.mailai.feature.assistant.impl

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.nexo.mailai.core.common.GUEST_ACCOUNT_ID
import com.nexo.mailai.core.designsystem.EmptyStateView
import com.nexo.mailai.core.designsystem.MailAiTopPillBar
import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.SearchDepth

@Composable
fun ChatScreen(
  state: AssistantUiState,
  onEvent: (AssistantUiEvent) -> Unit,
  onMenuClick: () -> Unit,
  onAvatarClick: () -> Unit,
  onOpenThread: (accountId: String, threadId: String) -> Unit,
  onOpenCompose: (accountId: String, to: String, subject: String, body: String) -> Unit,
  onRequestReLogin: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val listState = rememberLazyListState()
  val displayMessages = remember(state.messages, state.streamingMessage) {
    val s = state.streamingMessage
    if (s == null) {
      state.messages
    } else {
      val idx = state.messages.indexOfFirst { it.id == s.id }
      if (idx >= 0) {
        state.messages.toMutableList().apply { set(idx, s) }
      } else {
        state.messages + s
      }
    }
  }

  LaunchedEffect(displayMessages.size, state.streamingMessage?.content?.length) {
    if (displayMessages.isNotEmpty()) {
      listState.animateScrollToItem(displayMessages.lastIndex)
    }
  }

  val context = LocalContext.current
  var pendingNotifApproval by remember { mutableStateOf<Triple<String, PendingAction, String?>?>(null) }
  val notifPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
  ) { granted ->
    val pending = pendingNotifApproval
    pendingNotifApproval = null
    if (pending != null) {
      onEvent(AssistantUiEvent.ApproveAction(pending.first, pending.second, pending.third))
    }
    if (!granted) {
      onEvent(AssistantUiEvent.NotifySnackbar("Đã lưu lời nhắc nhưng chưa có quyền thông báo."))
    }
  }

  val approveWithPermissionIfNeeded: (String, PendingAction, String?) -> Unit = { messageId, action, overrideJson ->
    val needsNotifPermission = action.toolName == "reminder_set" &&
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
      PackageManager.PERMISSION_GRANTED
    if (needsNotifPermission) {
      pendingNotifApproval = Triple(messageId, action, overrideJson)
      notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      onEvent(AssistantUiEvent.ApproveAction(messageId, action, overrideJson))
    }
  }

  var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
  var editDraft by remember { mutableStateOf("") }

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .imePadding(),
  ) {
    MailAiTopPillBar(
      query = "",
      placeholder = state.activeConversation?.title
        ?: if (state.activeAccount == null) "Hỏi MailAI hoặc tìm kiếm web…" else "Hỏi MailAI về hộp thư…",
      activeAccount = state.activeAccount,
      onQueryChange = {},
      onMenuClick = onMenuClick,
      onAvatarClick = onAvatarClick,
      readOnlyHint = true,
      onBarClick = onMenuClick,
    )

    // Compact personalization + attached thread bar.
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
      ChatPersonalizationDropdown(
        conversation = state.activeConversation,
        kiloModels = state.kiloModels,
        searchDepth = state.searchDepth,
        onSelectProvider = { onEvent(AssistantUiEvent.SelectProvider(it)) },
        onSelectModel = { onEvent(AssistantUiEvent.SelectModel(it)) },
        onSelectPersona = { onEvent(AssistantUiEvent.SelectPersona(it)) },
        onToggleMemory = { onEvent(AssistantUiEvent.ToggleConversationMemory(it)) },
        onSelectSearchDepth = { onEvent(AssistantUiEvent.SetSearchDepth(it)) },
      )
      if (state.searchDepth == SearchDepth.OFF) {
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
          Text(
            text = "Web: Tắt",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
          )
        }
      }
      state.activeConversation?.attachedThreadSubject?.let { subj ->
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          modifier = Modifier.weight(1f, fill = false),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
          ) {
            Text(
              text = subj,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
              Icons.Outlined.Close,
              contentDescription = "Gỡ email đính kèm",
              modifier = Modifier
                .size(16.dp)
                .clickable { onEvent(AssistantUiEvent.DetachThread) },
            )
          }
        }
      }
      Spacer(Modifier.weight(1f))
      TextButton(onClick = { onEvent(AssistantUiEvent.OpenSideSheet) }) {
        Text("/btw", style = MaterialTheme.typography.labelMedium)
      }
    }

    state.stallNotice?.let { notice ->
      Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(10.dp),
      ) {
        Text(
          text = notice,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.tertiary,
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
      }
    }

    Box(modifier = Modifier.weight(1f)) {
      if (displayMessages.isEmpty()) {
        val hasGmail = state.activeAccount != null
        EmptyStateView(
          icon = Icons.Outlined.AutoAwesome,
          title = "Trợ lý MailAI sẵn sàng",
          subtitle = if (hasGmail) {
            "Hỏi về hộp thư, tìm hóa đơn, tóm tắt thư dài hoặc tạo bản nháp trả lời. Mọi thao tác gửi/xóa đều hỏi bạn trước."
          } else {
            "Hỏi đáp AI, tìm kiếm Internet, đọc trang web và quản lý công việc ngay mà không cần đăng nhập. Kết nối Gmail bất cứ lúc nào để đọc và soạn thư."
          },
          action = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              if (hasGmail) {
                OutlinedButton(onClick = {
                  onEvent(AssistantUiEvent.UpdateComposerText("Tóm tắt các email chưa đọc quan trọng nhất hôm nay."))
                }) { Text("Tóm tắt hộp thư") }
                OutlinedButton(onClick = {
                  onEvent(AssistantUiEvent.UpdateComposerText("Tìm các email có từ khóa hóa đơn hoặc thanh toán."))
                }) { Text("Tìm hóa đơn") }
              } else {
                OutlinedButton(onClick = {
                  onEvent(AssistantUiEvent.UpdateComposerText("Tìm tin tức công nghệ đáng chú ý hôm nay."))
                }) { Text("Tìm kiếm web") }
                OutlinedButton(onClick = {
                  onEvent(AssistantUiEvent.UpdateComposerText("Lập danh sách việc cần làm hôm nay giúp tôi."))
                }) { Text("Lập danh sách việc") }
              }
            }
          },
        )
      } else {
        LazyColumn(
          state = listState,
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
          modifier = Modifier.fillMaxSize(),
        ) {
          items(displayMessages, key = { it.id }) { msg ->
            ChatMessageBubble(
              message = msg,
              accountId = state.activeAccount?.accountId ?: GUEST_ACCOUNT_ID,
              accountMemories = state.accountMemories,
              isRunning = state.isRunning,
              inlineDraftStatus = state.inlineDraftStatus,
              onOpenThread = onOpenThread,
              onOpenCompose = onOpenCompose,
              onOpenConversation = { onEvent(AssistantUiEvent.SelectConversation(it)) },
              onUpdateMemory = { onEvent(AssistantUiEvent.UpdateMemory(it)) },
              onToggleMemoryEnabled = { id, enabled -> onEvent(AssistantUiEvent.ToggleMemoryEnabled(id, enabled)) },
              onDeleteMemory = { onEvent(AssistantUiEvent.DeleteMemory(it)) },
              onInspectStep = { s -> onEvent(AssistantUiEvent.RequestToolDetail(s.id, s.title)) },
              onApprove = { a, overrideJson -> approveWithPermissionIfNeeded(msg.id, a, overrideJson) },
              onDeny = { a, note -> onEvent(AssistantUiEvent.DenyAction(msg.id, a, note)) },
              onApproveAll = { list ->
                val reminderAction = list.firstOrNull { it.toolName == "reminder_set" }
                if (reminderAction != null) {
                  approveWithPermissionIfNeeded(msg.id, reminderAction, null)
                  val others = list.filter { it.id != reminderAction.id }
                  if (others.isNotEmpty()) onEvent(AssistantUiEvent.ApproveAllPending(msg.id, others))
                } else {
                  onEvent(AssistantUiEvent.ApproveAllPending(msg.id, list))
                }
              },
              onSaveInlineDraft = { artifact, to, subj, body ->
                onEvent(AssistantUiEvent.SaveInlineDraft(msg.id, artifact, to, subj, body))
              },
              onSendInlineDraft = { artifact, to, subj, body ->
                onEvent(AssistantUiEvent.SendInlineDraft(msg.id, artifact, to, subj, body))
              },
              onRegenerate = { onEvent(AssistantUiEvent.RegenerateLast) },
              onEdit = { editingMessage = msg; editDraft = msg.content },
              onReLogin = onRequestReLogin,
              onSwitchToGemini = { onEvent(AssistantUiEvent.SelectProvider(AiProviderId.GEMINI)) },
              onNotify = { onEvent(AssistantUiEvent.NotifySnackbar(it)) },
            )
          }
        }
      }
    }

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

    ComposerInputLayout(
      text = state.composerText,
      isRunning = state.isRunning,
      onTextChange = { onEvent(AssistantUiEvent.UpdateComposerText(it)) },
      onImprove = { onEvent(AssistantUiEvent.ImprovePrompt) },
      onSend = { steer -> onEvent(AssistantUiEvent.SendMessage(steerImmediately = steer)) },
      onStop = { onEvent(AssistantUiEvent.StopRun) },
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
    AlertDialog(
      onDismissRequest = { onEvent(AssistantUiEvent.DismissToolDetail) },
      title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
      text = { Text(content.take(4_000), style = MaterialTheme.typography.bodySmall) },
      confirmButton = {
        TextButton(onClick = { onEvent(AssistantUiEvent.DismissToolDetail) }) { Text("Đóng") }
      },
    )
  }

  if (state.showKiloConsentDialog) {
    AlertDialog(
      onDismissRequest = { onEvent(AssistantUiEvent.DismissKiloConsent) },
      title = { Text("Lưu ý quyền riêng tư Kilo Free") },
      text = {
        Text(
          "Kilo Free Gateway là dịch vụ bên thứ ba. Nội dung câu hỏi và trích đoạn email bạn nhờ AI xử lý sẽ được gửi tới gateway này. Chỉ bật nếu bạn đồng ý.",
        )
      },
      confirmButton = {
        Button(onClick = { onEvent(AssistantUiEvent.ConfirmKiloConsent) }) { Text("Tôi đồng ý & Bật") }
      },
      dismissButton = {
        TextButton(onClick = { onEvent(AssistantUiEvent.DismissKiloConsent) }) { Text("Hủy") }
      },
    )
  }

  editingMessage?.let { target ->
    AlertDialog(
      onDismissRequest = { editingMessage = null },
      title = { Text("Sửa câu hỏi & gửi lại") },
      text = {
        OutlinedTextField(
          value = editDraft,
          onValueChange = { editDraft = it },
          modifier = Modifier.fillMaxWidth(),
        )
      },
      confirmButton = {
        TextButton(onClick = {
          if (editDraft.isNotBlank()) onEvent(AssistantUiEvent.EditAndResend(target, editDraft))
          editingMessage = null
        }) { Text("Gửi lại") }
      },
      dismissButton = {
        TextButton(onClick = { editingMessage = null }) { Text("Hủy") }
      },
    )
  }
}

@Composable
private fun ChatMessageBubble(
  message: ChatMessage,
  accountId: String,
  accountMemories: List<AiMemoryItem>,
  isRunning: Boolean,
  inlineDraftStatus: Map<String, InlineDraftStatus>,
  onOpenThread: (String, String) -> Unit,
  onOpenCompose: (String, String, String, String) -> Unit,
  onOpenConversation: (String) -> Unit,
  onUpdateMemory: (AiMemoryItem) -> Unit,
  onToggleMemoryEnabled: (String, Boolean) -> Unit,
  onDeleteMemory: (String) -> Unit,
  onInspectStep: (com.nexo.mailai.core.model.AgentStep) -> Unit,
  onApprove: (com.nexo.mailai.core.model.PendingAction, String?) -> Unit,
  onDeny: (com.nexo.mailai.core.model.PendingAction, String) -> Unit,
  onApproveAll: (List<com.nexo.mailai.core.model.PendingAction>) -> Unit,
  onSaveInlineDraft: (com.nexo.mailai.core.model.AiArtifact, String, String, String) -> Unit,
  onSendInlineDraft: (com.nexo.mailai.core.model.AiArtifact, String, String, String) -> Unit,
  onRegenerate: () -> Unit,
  onEdit: () -> Unit,
  onReLogin: () -> Unit,
  onSwitchToGemini: () -> Unit,
  onNotify: (String) -> Unit,
) {
  if (message.isSystemNotice) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
      Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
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
  Column(
    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    verticalArrangement = Arrangement.spacedBy(8.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    if (!isUser && message.steps.isNotEmpty()) {
      ActivityBlock(
        steps = message.steps,
        durationMs = message.durationMs,
        isRunning = message.isStreaming,
        onInspectStep = onInspectStep,
      )
    }

    if (message.content.isNotBlank() || message.isStreaming) {
      Box(
        modifier = Modifier
          .clip(
            RoundedCornerShape(
              topStart = 18.dp,
              topEnd = 18.dp,
              bottomStart = if (isUser) 18.dp else 4.dp,
              bottomEnd = if (isUser) 4.dp else 18.dp,
            ),
          )
          .background(if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
          .padding(horizontal = 14.dp, vertical = 10.dp),
      ) {
        Text(
          text = message.content.ifBlank { "…" },
          style = MaterialTheme.typography.bodyMedium,
          color = if (isUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        )
      }
    }

    if (!isUser && message.citations.isNotEmpty()) {
      CitationPills(message.citations, onOpenThread)
    }

    if (!isUser && message.webSources.isNotEmpty()) {
      WebSourcesRow(
        sources = message.webSources,
        onOpenError = onNotify,
      )
    }

    if (!isUser && message.chatHistoryMatches.isNotEmpty()) {
      ChatHistoryMatchesRow(
        matches = message.chatHistoryMatches,
        onOpenConversation = onOpenConversation,
      )
    }

    if (!isUser && message.memoryReceipts.isNotEmpty()) {
      ChatMemoryReceiptsRow(
        receipts = message.memoryReceipts,
        accountMemories = accountMemories,
        isRunning = isRunning,
        onUpdateMemory = onUpdateMemory,
        onToggleEnabled = onToggleMemoryEnabled,
        onDeleteMemory = onDeleteMemory,
      )
    }

    if (!isUser && message.artifacts.isNotEmpty()) {
      message.artifacts.forEach { a ->
        ArtifactCard(
          artifact = a,
          status = inlineDraftStatus[a.id] ?: InlineDraftStatus(),
          onOpenCompose = { to, subj, body -> onOpenCompose(accountId, to, subj, body) },
          onSaveDraft = { to, subj, body -> onSaveInlineDraft(a, to, subj, body) },
          onSendDraft = { to, subj, body -> onSendInlineDraft(a, to, subj, body) },
        )
      }
    }

    if (!isUser && message.pendingActions.isNotEmpty()) {
      if (message.pendingActions.size > 1) {
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text("${message.pendingActions.size} thao tác chờ duyệt", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { onApproveAll(message.pendingActions) }) { Text("Duyệt tất cả") }
          }
        }
      }
      message.pendingActions.forEach { action ->
        PendingApprovalCard(
          action = action,
          status = inlineDraftStatus[action.id] ?: InlineDraftStatus(),
          onApprove = { overrideJson -> onApprove(action, overrideJson) },
          onDeny = { note -> onDeny(action, note) },
          onOpenCompose = { to, subj, body -> onOpenCompose(accountId, to, subj, body) },
        )
      }
    }

    if (!isUser && message.errorMessage != null) {
      Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(message.errorTitle ?: "Lỗi", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onErrorContainer)
          Text(message.errorMessage.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (message.isAuthError) {
              Button(onClick = onReLogin) { Text("Đăng nhập lại") }
            }
            if (message.isQuotaExhausted) {
              Button(onClick = onSwitchToGemini) { Text("Chuyển về Gemini") }
            }
            TextButton(onClick = onRegenerate) { Text("Thử lại") }
          }
        }
      }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      if (isUser) {
        IconButton(onClick = onEdit, modifier = Modifier.size(48.dp)) {
          Icon(Icons.Outlined.Edit, contentDescription = "Sửa câu hỏi", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      } else if (!message.isStreaming) {
        IconButton(onClick = onRegenerate, modifier = Modifier.size(48.dp)) {
          Icon(Icons.Outlined.Refresh, contentDescription = "Tạo lại", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    }
  }
}

/** Auto multi-line composer without losing keyboard focus, plus PromptImprover and Stop/Steer controls. */
@Composable
private fun ComposerInputLayout(
  text: String,
  isRunning: Boolean,
  onTextChange: (String) -> Unit,
  onImprove: () -> Unit,
  onSend: (steer: Boolean) -> Unit,
  onStop: () -> Unit,
) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainer,
    tonalElevation = 4.dp,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      verticalAlignment = Alignment.Bottom,
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
      IconButton(
        onClick = onImprove,
        modifier = Modifier.testTag("composer_improve_button"),
      ) {
        Icon(Icons.Rounded.AutoFixHigh, contentDescription = "Cải thiện câu lệnh", tint = MaterialTheme.colorScheme.primary)
      }
      OutlinedTextField(
        value = text,
        onValueChange = onTextChange,
        placeholder = { Text(if (isRunning) "Gửi để chèn hướng dẫn…" else "Hỏi MailAI hoặc gõ /btw…") },
        maxLines = 5,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
          .weight(1f)
          .testTag("composer_input"),
      )
      Spacer(Modifier.width(6.dp))
      if (isRunning && text.isBlank()) {
        IconButton(onClick = onStop, modifier = Modifier.testTag("composer_stop_button")) {
          Icon(Icons.Outlined.StopCircle, contentDescription = "Dừng xử lý", tint = MaterialTheme.colorScheme.error)
        }
      } else {
        IconButton(
          onClick = { onSend(isRunning) },
          enabled = text.isNotBlank(),
          modifier = Modifier.testTag("composer_send_button"),
        ) {
          Icon(
            Icons.AutoMirrored.Rounded.Send,
            contentDescription = "Gửi",
            tint = if (text.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}
