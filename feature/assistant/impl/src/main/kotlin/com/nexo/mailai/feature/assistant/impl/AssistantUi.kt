package com.nexo.mailai.feature.assistant.impl

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.nexo.mailai.core.designsystem.formatAiModelLabel
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.PendingAction
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
  state: AssistantUiState,
  onEvent: (AssistantUiEvent) -> Unit,
  onMenuClick: () -> Unit,
  onAvatarClick: () -> Unit,
  onOpenThread: (accountId: String, threadId: String) -> Unit,
  onOpenCompose: (accountId: String, to: String, subject: String, body: String) -> Unit,
  onAttachFileToCompose: ((accountId: String, fileUri: String, fileName: String) -> Unit)? = null,
  onRequestReLogin: () -> Unit,
  onAiRewriteInline: (suspend (String, String, String) -> Result<String>)? = null,
  modifier: Modifier = Modifier,
) {
  val listState = rememberLazyListState()
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current
  val haptics = LocalHapticFeedback.current

  val displayMessages = remember(state.messages, state.streamingMessage) {
    val s = state.streamingMessage
    if (s == null) state.messages
    else {
      val idx = state.messages.indexOfFirst { it.id == s.id }
      if (idx >= 0) state.messages.toMutableList().apply { set(idx, s) }
      else state.messages + s
    }
  }
  val pinnedMessages = remember(displayMessages) {
    displayMessages.filter { it.isPinned && !it.isSystemNotice }
  }
  val usageByTurn = remember(state.conversationUsageEvents) {
    state.conversationUsageEvents.groupBy { it.turnId }
  }

  val convKey = state.activeConversation?.id
  val bottomTolerancePx = with(LocalDensity.current) { 32.dp.roundToPx() }
  val isAtBottom by remember(bottomTolerancePx) {
    derivedStateOf {
      val layout = listState.layoutInfo
      val total = layout.totalItemsCount
      if (total == 0) return@derivedStateOf true
      if (!listState.canScrollForward) return@derivedStateOf true
      val lastItem = layout.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
      lastItem.index == total - 1 &&
        (lastItem.offset + lastItem.size) <= (layout.viewportEndOffset + bottomTolerancePx)
    }
  }
  var autoFollowBottom by remember(convKey) { mutableStateOf(true) }
  var isProgrammaticScroll by remember(convKey) { mutableStateOf(false) }

  LaunchedEffect(listState, convKey) {
    snapshotFlow { listState.isScrollInProgress to isAtBottom }
      .collect { (scrolling, atBottom) ->
        if (scrolling && !isProgrammaticScroll && !atBottom) autoFollowBottom = false
        else if (atBottom && !autoFollowBottom && !scrolling) autoFollowBottom = true
      }
  }

  val latestUserMessageId = remember(displayMessages) {
    displayMessages.lastOrNull { it.role == MessageRole.USER }?.id
  }
  LaunchedEffect(latestUserMessageId) {
    if (latestUserMessageId != null) autoFollowBottom = true
  }

  LaunchedEffect(
    displayMessages.size,
    state.streamingMessage?.content?.length,
    state.streamingMessage?.reasoningContent?.isNotEmpty(),
    state.streamingMessage?.steps?.size,
    autoFollowBottom,
  ) {
    if (displayMessages.isNotEmpty() && autoFollowBottom && !listState.isScrollInProgress) {
      isProgrammaticScroll = true
      try {
        listState.scrollToItem(displayMessages.lastIndex, Int.MAX_VALUE)
      } finally {
        isProgrammaticScroll = false
      }
    }
  }

  var highlightedMessageId by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(highlightedMessageId) {
    if (highlightedMessageId != null) {
      delay(1_200L)
      highlightedMessageId = null
    }
  }

  val voiceTts = rememberVoiceAndTtsState(context) { err ->
    onEvent(AssistantUiEvent.NotifySnackbar(err))
  }

  var pendingNotifApproval by remember { mutableStateOf<Triple<String, PendingAction, String?>?>(null) }
  val notifPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
  ) { granted ->
    val pending = pendingNotifApproval
    pendingNotifApproval = null
    if (pending != null) onEvent(AssistantUiEvent.ApproveAction(pending.first, pending.second, pending.third))
    if (!granted) onEvent(AssistantUiEvent.NotifySnackbar("Đã lưu lời nhắc nhưng chưa có quyền thông báo."))
  }

  val micPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
  ) { granted ->
    if (granted) {
      voiceTts.startListening { spoken ->
        val next = if (state.composerText.isBlank()) spoken else "${state.composerText.trimEnd()} $spoken"
        onEvent(AssistantUiEvent.UpdateComposerText(next))
      }
    } else {
      onEvent(AssistantUiEvent.NotifySnackbar("Cần quyền micro để nhập liệu giọng nói."))
    }
  }

  val approveWithPermissionIfNeeded: (String, PendingAction, String?) -> Unit = { messageId, action, overrideJson ->
    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    val needsNotifPermission = action.toolName == "reminder_set" &&
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    if (needsNotifPermission) {
      pendingNotifApproval = Triple(messageId, action, overrideJson)
      notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      onEvent(AssistantUiEvent.ApproveAction(messageId, action, overrideJson))
    }
  }

  var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
  var editDraft by remember { mutableStateOf("") }
  var showContextSheet by remember { mutableStateOf(false) }
  var showModelSheet by remember { mutableStateOf(false) }
  var showPinnedSheet by remember { mutableStateOf(false) }
  var showSearchBar by remember { mutableStateOf(false) }
  var searchQuery by remember { mutableStateOf("") }
  var activeSearchMatchIdx by remember { mutableStateOf(0) }
  var selectTextTarget by remember { mutableStateOf<String?>(null) }
  var showPromptLibrary by remember { mutableStateOf(false) }
  var showJumpTimeline by remember { mutableStateOf(false) }
  var handsFreeVoiceActive by remember { mutableStateOf(false) }
  var awaitingVoiceReplyId by remember { mutableStateOf<String?>(null) }
  var exportTarget by remember { mutableStateOf<List<ChatMessage>?>(null) }

  val searchMatches = remember(displayMessages, searchQuery) {
    val q = searchQuery.trim()
    if (q.length < 2) emptyList()
    else displayMessages.filter { !it.isSystemNotice && it.content.contains(q, ignoreCase = true) }.map { it.id }
  }
  val userMessagesForTimeline = remember(displayMessages) {
    displayMessages.filter { it.role == MessageRole.USER && it.content.isNotBlank() }
  }

  fun jumpToMessageId(targetId: String) {
    highlightedMessageId = targetId
    val idx = displayMessages.indexOfFirst { it.id == targetId }
    if (idx >= 0) scope.launch { listState.animateScrollToItem(idx) }
  }

  fun startHandsFreeListening() {
    voiceTts.startListening { spoken ->
      if (handsFreeVoiceActive && spoken.isNotBlank()) {
        val lastBefore = displayMessages.lastOrNull { it.role == MessageRole.ASSISTANT }?.id
        awaitingVoiceReplyId = lastBefore ?: "__none__"
        autoFollowBottom = true
        onEvent(AssistantUiEvent.SendPromptDirectly(spoken))
      }
    }
  }

  LaunchedEffect(handsFreeVoiceActive, state.isRunning, displayMessages.lastOrNull()?.id, displayMessages.lastOrNull()?.isStreaming) {
    if (!handsFreeVoiceActive || state.isRunning || awaitingVoiceReplyId == null) return@LaunchedEffect
    val latest = displayMessages.lastOrNull { it.role == MessageRole.ASSISTANT && !it.isStreaming && it.content.isNotBlank() }
    if (latest != null && latest.id != awaitingVoiceReplyId) {
      awaitingVoiceReplyId = null
      voiceTts.toggleSpeak(latest.id, latest.content) {
        if (handsFreeVoiceActive) startHandsFreeListening()
      }
    }
  }

  val activeGeminiModelId = state.activeConversation?.modelId?.takeIf { it.startsWith("gemini-") }
    ?: state.selectedGeminiModelId
  val modelPillLabel = remember(state.selectedProvider, state.selectedKiloModelId, state.kiloModels, activeGeminiModelId) {
    formatAiModelLabel(
      provider = state.selectedProvider,
      kiloModelId = state.selectedKiloModelId,
      kiloModels = state.kiloModels,
      maxLength = 22,
      geminiModelId = activeGeminiModelId,
    )
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .imePadding(),
  ) {
    ChatTopBar(
      state = state,
      modelPillLabel = modelPillLabel,
      displayMessages = displayMessages,
      pinnedCount = pinnedMessages.size,
      timelineCount = userMessagesForTimeline.size,
      handsFreeVoiceActive = handsFreeVoiceActive,
      onMenuClick = onMenuClick,
      onOpenModelSheet = {
        showModelSheet = true
        if (state.selectedProvider == AiProviderId.KILO_FREE && state.kiloModels.isEmpty() && !state.isLoadingKiloModels) {
          onEvent(AssistantUiEvent.RefreshKiloModels)
        }
      },
      onCompactConversation = { onEvent(AssistantUiEvent.CompactConversation) },
      onToggleIncognito = {
        if (state.isIncognitoActive) onEvent(AssistantUiEvent.CloseIncognito)
        else onEvent(AssistantUiEvent.StartIncognito)
      },
      onOpenSideSheet = { onEvent(AssistantUiEvent.OpenSideSheet) },
      onOpenPinnedSheet = { showPinnedSheet = true },
      onDetachThread = { onEvent(AssistantUiEvent.DetachThread) },
      onOpenSearch = { showSearchBar = true },
      onOpenTimeline = { showJumpTimeline = true },
      onOpenPromptLibrary = { showPromptLibrary = true },
      onToggleHandsFreeVoice = {
        if (handsFreeVoiceActive) {
          handsFreeVoiceActive = false
          awaitingVoiceReplyId = null
          voiceTts.stopListening()
          voiceTts.stopSpeaking()
        } else {
          val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
          if (granted) {
            handsFreeVoiceActive = true
            startHandsFreeListening()
          } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
          }
        }
      },
      onExportConversation = { exportTarget = displayMessages },
    )

    ChatContextStrips(
      state = state,
      onCloseIncognito = { onEvent(AssistantUiEvent.CloseIncognito) },
      onSelectConversation = { onEvent(AssistantUiEvent.SelectConversation(it)) },
      onSwitchToGemini = { onEvent(AssistantUiEvent.SelectProvider(AiProviderId.GEMINI)) },
    )

    if (showSearchBar) {
      InChatSearchBar(
        query = searchQuery,
        matchCount = searchMatches.size,
        activeMatchIndex = activeSearchMatchIdx.coerceIn(0, (searchMatches.size - 1).coerceAtLeast(0)),
        onQueryChange = { q ->
          searchQuery = q
          activeSearchMatchIdx = 0
          displayMessages.firstOrNull { !it.isSystemNotice && q.trim().length >= 2 && it.content.contains(q.trim(), ignoreCase = true) }?.id?.let(::jumpToMessageId)
        },
        onPrev = {
          if (searchMatches.isNotEmpty()) {
            val next = (activeSearchMatchIdx - 1 + searchMatches.size) % searchMatches.size
            activeSearchMatchIdx = next
            jumpToMessageId(searchMatches[next])
          }
        },
        onNext = {
          if (searchMatches.isNotEmpty()) {
            val next = (activeSearchMatchIdx + 1) % searchMatches.size
            activeSearchMatchIdx = next
            jumpToMessageId(searchMatches[next])
          }
        },
        onClose = { showSearchBar = false; searchQuery = "" },
      )
    }

    if (handsFreeVoiceActive) {
      val label = when {
        voiceTts.isListening -> "Đang nghe giọng nói… (nói xong tự gửi)"
        state.isRunning -> "MailAI đang suy nghĩ…"
        voiceTts.speakingMessageId != null -> "Đang đọc phản hồi…"
        else -> "Chế độ thoại 2 chiều đang bật"
      }
      HandsFreeVoiceStrip(
        statusLabel = label,
        onStop = {
          handsFreeVoiceActive = false
          awaitingVoiceReplyId = null
          voiceTts.stopListening()
          voiceTts.stopSpeaking()
        },
      )
    }

    Box(modifier = Modifier.weight(1f)) {
      if (displayMessages.isEmpty()) {
        CommandCenterEmptyState(
          hasGmail = state.activeAccount != null,
          unreadCount = state.unreadInboxCount,
          importantCount = state.importantInboxCount,
          onPickPrompt = { prompt -> onEvent(AssistantUiEvent.UpdateComposerText(prompt)) },
        )
      } else {
        ChatMessagesList(
          state = state,
          displayMessages = displayMessages,
          usageByTurn = usageByTurn,
          listState = listState,
          highlightedMessageId = highlightedMessageId,
          speakingMessageId = voiceTts.speakingMessageId,
          clipboard = clipboard,
          haptics = haptics,
          onEvent = onEvent,
          onOpenThread = onOpenThread,
          onOpenCompose = onOpenCompose,
          onAttachFileToCompose = onAttachFileToCompose,
          onAiRewriteInline = onAiRewriteInline,
          onApproveWithPermission = approveWithPermissionIfNeeded,
          onSelectText = { selectTextTarget = it },
          onToggleSpeak = { id, content -> voiceTts.toggleSpeak(id, content) },
          onFollowUpClick = { prompt -> autoFollowBottom = true; onEvent(AssistantUiEvent.SendPromptDirectly(prompt)) },
          onExportMessage = { msg -> exportTarget = listOf(msg) },
          onEditMessage = { msg -> editingMessage = msg; editDraft = msg.content },
          onRequestReLogin = onRequestReLogin,
        )
      }

      androidx.compose.animation.AnimatedVisibility(
        visible = displayMessages.isNotEmpty() && !isAtBottom,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.BottomEnd).padding(14.dp),
      ) {
        SmallFloatingActionButton(
          onClick = {
            autoFollowBottom = true
            scope.launch {
              if (displayMessages.isNotEmpty()) {
                isProgrammaticScroll = true
                try {
                  listState.animateScrollToItem(displayMessages.lastIndex, Int.MAX_VALUE)
                } finally {
                  isProgrammaticScroll = false
                }
              }
            }
          },
          shape = CircleShape,
          containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
          contentColor = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.testTag("scroll_to_bottom_button"),
        ) {
          Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Cuộn xuống cuối")
        }
      }
    }

    ChatBottomDockHost(
      state = state,
      onEvent = onEvent,
      onOpenThread = onOpenThread,
      onOpenPromptLibrary = { showPromptLibrary = true },
    )

    ComposerInputLayout(
      text = state.composerText,
      isRunning = state.isRunning,
      isListening = voiceTts.isListening,
      onTextChange = { onEvent(AssistantUiEvent.UpdateComposerText(it)) },
      onOpenContextPicker = { showContextSheet = true },
      onToggleVoice = {
        if (voiceTts.isListening) {
          voiceTts.stopListening()
        } else {
          val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
          if (granted) {
            voiceTts.startListening { spoken ->
              val next = if (state.composerText.isBlank()) spoken else "${state.composerText.trimEnd()} $spoken"
              onEvent(AssistantUiEvent.UpdateComposerText(next))
            }
          } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
          }
        }
      },
      onImprove = { onEvent(AssistantUiEvent.ImprovePrompt) },
      onSend = { steer ->
        autoFollowBottom = true
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onEvent(AssistantUiEvent.SendMessage(steerImmediately = steer))
      },
      onStop = { onEvent(AssistantUiEvent.StopRun) },
    )
  }

  ChatScreenSheetsHost(
    state = state,
    context = context,
    clipboard = clipboard,
    displayMessages = displayMessages,
    pinnedMessages = pinnedMessages,
    userMessagesForTimeline = userMessagesForTimeline,
    usageByTurn = usageByTurn,
    showModelSheet = showModelSheet,
    showContextSheet = showContextSheet,
    showPinnedSheet = showPinnedSheet,
    exportTarget = exportTarget,
    editingMessage = editingMessage,
    editDraft = editDraft,
    selectTextTarget = selectTextTarget,
    showPromptLibrary = showPromptLibrary,
    showJumpTimeline = showJumpTimeline,
    onEvent = onEvent,
    onDismissModelSheet = { showModelSheet = false },
    onDismissContextSheet = { showContextSheet = false },
    onDismissPinnedSheet = { showPinnedSheet = false },
    onDismissExport = { exportTarget = null },
    onEditDraftChange = { editDraft = it },
    onDismissEdit = { editingMessage = null },
    onDismissSelectText = { selectTextTarget = null },
    onDismissPromptLibrary = { showPromptLibrary = false },
    onDismissJumpTimeline = { showJumpTimeline = false },
    onJumpToMessageId = ::jumpToMessageId,
  )
}
