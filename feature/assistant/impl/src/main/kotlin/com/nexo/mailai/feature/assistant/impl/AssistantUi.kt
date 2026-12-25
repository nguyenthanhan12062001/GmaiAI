package com.nexo.mailai.feature.assistant.impl

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.CallSplit
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Drafts
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.FilterChip
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.nexo.mailai.core.common.GUEST_ACCOUNT_ID
import com.nexo.mailai.core.common.MailSafetyRules
import com.nexo.mailai.core.designsystem.BodyFontFamily
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.MonoFontFamily
import com.nexo.mailai.core.designsystem.formatAiModelLabel
import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.UsageEventRecord
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

@OptIn(ExperimentalMaterial3Api::class)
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
        if (scrolling && !isProgrammaticScroll && !atBottom) {
          autoFollowBottom = false
        } else if (atBottom && !autoFollowBottom && !scrolling) {
          autoFollowBottom = true
        }
      }
  }

  val latestUserMessageId = remember(displayMessages) {
    displayMessages.lastOrNull { it.role == MessageRole.USER }?.id
  }
  LaunchedEffect(latestUserMessageId) {
    if (latestUserMessageId != null) {
      autoFollowBottom = true
    }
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
    if (pending != null) {
      onEvent(AssistantUiEvent.ApproveAction(pending.first, pending.second, pending.third))
    }
    if (!granted) {
      onEvent(AssistantUiEvent.NotifySnackbar("Đã lưu lời nhắc nhưng chưa có quyền thông báo."))
    }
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
  var showContextSheet by remember { mutableStateOf(false) }
  var showModelSheet by remember { mutableStateOf(false) }
  var showTopMenu by remember { mutableStateOf(false) }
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

  val modelPillLabel = remember(state.selectedProvider, state.selectedKiloModelId, state.kiloModels) {
    formatAiModelLabel(
      provider = state.selectedProvider,
      kiloModelId = state.selectedKiloModelId,
      kiloModels = state.kiloModels,
      maxLength = 22,
    )
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .imePadding(),
  ) {
    // Minimal 1-line ChatGPT/Claude-style Top Bar (56.dp)
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .statusBarsPadding()
        .height(56.dp)
        .padding(horizontal = 6.dp),
    ) {
      IconButton(
        onClick = onMenuClick,
        modifier = Modifier.testTag("top_bar_menu_button"),
      ) {
        Icon(Icons.Outlined.Menu, contentDescription = "Mở lịch sử chat", tint = MaterialTheme.colorScheme.onSurface)
      }

      Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
          onClick = {
            showModelSheet = true
            if (state.selectedProvider == AiProviderId.KILO_FREE && state.kiloModels.isEmpty() && !state.isLoadingKiloModels) {
              onEvent(AssistantUiEvent.RefreshKiloModels)
            }
          },
          modifier = Modifier.testTag("chat_personalization_button"),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
          ) {
            Text(
              text = modelPillLabel,
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            if (state.selectedProvider == AiProviderId.KILO_FREE) {
              Spacer(Modifier.width(5.dp))
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(6.dp))
                  .background(MailAiPalette.SuccessMint.copy(alpha = 0.16f))
                  .padding(horizontal = 5.dp, vertical = 1.dp),
              ) {
                Text("Free", style = MaterialTheme.typography.labelSmall, color = MailAiPalette.SuccessMint)
              }
            }
            Spacer(Modifier.width(2.dp))
            Icon(Icons.Outlined.ExpandMore, contentDescription = "Chọn mô hình", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
          }
        }
      }

      if (displayMessages.isNotEmpty() && state.showCacheBadge) {
        ContextWindowRingButton(
          messages = displayMessages,
          usageEvents = state.conversationUsageEvents,
          isRunning = state.isRunning,
          isIncognito = state.isIncognitoActive,
          hasCompactSummary = !state.activeConversation?.compactSummary.isNullOrBlank(),
          contextLimitTokens = state.autoCompactTokens.takeIf { it >= ContextOverflow.MIN_REPORTED_LIMIT } ?: 32_000,
          breakdown = state.activeBreakdown,
          onCompactNow = { onEvent(AssistantUiEvent.CompactConversation) },
        )
      }

      Box {
        IconButton(
          onClick = { showTopMenu = true },
          modifier = Modifier.testTag("chat_top_more_button"),
        ) {
          Icon(Icons.Outlined.MoreVert, contentDescription = "Tùy chọn hội thoại", tint = MaterialTheme.colorScheme.onSurface)
        }
        DropdownMenu(expanded = showTopMenu, onDismissRequest = { showTopMenu = false }) {
          DropdownMenuItem(
            text = { Text(if (state.isIncognitoActive) "Tắt chế độ ẩn danh" else "Chế độ ẩn danh") },
            leadingIcon = { Icon(Icons.Outlined.VisibilityOff, null, modifier = Modifier.size(18.dp)) },
            onClick = {
              showTopMenu = false
              if (state.isIncognitoActive) onEvent(AssistantUiEvent.CloseIncognito)
              else onEvent(AssistantUiEvent.StartIncognito)
            },
          )
          DropdownMenuItem(
            text = { Text(if (state.sideQuestions.isEmpty()) "Hỏi nhanh (/btw)" else "Hỏi nhanh /btw (${state.sideQuestions.size})") },
            leadingIcon = { Icon(Icons.Outlined.Forum, null, modifier = Modifier.size(18.dp)) },
            onClick = { showTopMenu = false; onEvent(AssistantUiEvent.OpenSideSheet) },
          )
          if (pinnedMessages.isNotEmpty()) {
            DropdownMenuItem(
              text = { Text("Tin nhắn đã ghim (${pinnedMessages.size})") },
              leadingIcon = { Icon(Icons.Outlined.PushPin, null, modifier = Modifier.size(18.dp)) },
              onClick = { showTopMenu = false; showPinnedSheet = true },
            )
          }
          val attachedSubject = state.activeConversation?.attachedThreadSubject
          if (attachedSubject != null) {
            DropdownMenuItem(
              text = { Text("Gỡ email: ${attachedSubject.take(18)}", maxLines = 1) },
              leadingIcon = { Icon(Icons.Outlined.Close, null, modifier = Modifier.size(18.dp)) },
              onClick = { showTopMenu = false; onEvent(AssistantUiEvent.DetachThread) },
            )
          }
          if (displayMessages.isNotEmpty()) {
            DropdownMenuItem(
              text = { Text("Tìm trong hội thoại") },
              leadingIcon = { Icon(Icons.Outlined.Search, null, modifier = Modifier.size(18.dp)) },
              onClick = { showTopMenu = false; showSearchBar = true },
            )
          }
          if (userMessagesForTimeline.size >= 3) {
            DropdownMenuItem(
              text = { Text("Mục lục câu hỏi (${userMessagesForTimeline.size})") },
              leadingIcon = { Icon(Icons.Outlined.FormatListBulleted, null, modifier = Modifier.size(18.dp)) },
              onClick = { showTopMenu = false; showJumpTimeline = true },
            )
          }
          DropdownMenuItem(
            text = { Text("Thư viện Prompt mẫu") },
            leadingIcon = { Icon(Icons.Outlined.Bookmarks, null, modifier = Modifier.size(18.dp)) },
            onClick = { showTopMenu = false; showPromptLibrary = true },
          )
          DropdownMenuItem(
            text = { Text(if (handsFreeVoiceActive) "Tắt thoại 2 chiều" else "Chế độ thoại 2 chiều") },
            leadingIcon = { Icon(Icons.Outlined.GraphicEq, null, modifier = Modifier.size(18.dp)) },
            onClick = {
              showTopMenu = false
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
          )
          if (displayMessages.isNotEmpty() && !state.isIncognitoActive) {
            DropdownMenuItem(
              text = { Text("Xuất & chia sẻ hội thoại") },
              leadingIcon = { Icon(Icons.Outlined.Share, null, modifier = Modifier.size(18.dp)) },
              onClick = { showTopMenu = false; exportTarget = displayMessages },
            )
          }
        }
      }
    }

    // At most 1 compact contextual strip (32.dp) for Incognito or Fork
    when {
      state.isIncognitoActive -> {
        Surface(
          color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f),
          shape = MailAiChatShapes.CompactStrip,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(34.dp).padding(start = 12.dp, end = 4.dp),
          ) {
            Icon(Icons.Outlined.VisibilityOff, null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Spacer(Modifier.width(6.dp))
            Text(
              "Ẩn danh · Chỉ giữ trong RAM, tắt trí nhớ",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onTertiaryContainer,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            Text(
              "Tắt",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
              color = MaterialTheme.colorScheme.onTertiaryContainer,
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .clickable { onEvent(AssistantUiEvent.CloseIncognito) }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            )
          }
        }
      }
      state.activeConversation?.parentConversationId != null -> {
        val parentId = state.activeConversation?.parentConversationId
        if (parentId != null) {
          Surface(
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
            shape = MailAiChatShapes.CompactStrip,
            onClick = { onEvent(AssistantUiEvent.SelectConversation(parentId)) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.height(34.dp).padding(horizontal = 12.dp),
            ) {
              Icon(Icons.Outlined.CallSplit, null, modifier = Modifier.size(14.dp))
              Spacer(Modifier.width(6.dp))
              Text("Nhánh hội thoại · Chạm để quay lại nhánh gốc", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      }
    }

    if (showSearchBar) {
      InChatSearchBar(
        query = searchQuery,
        matchCount = searchMatches.size,
        activeMatchIndex = activeSearchMatchIdx.coerceIn(0, (searchMatches.size - 1).coerceAtLeast(0)),
        onQueryChange = { q ->
          searchQuery = q
          activeSearchMatchIdx = 0
          val firstId = displayMessages.firstOrNull { !it.isSystemNotice && q.trim().length >= 2 && it.content.contains(q.trim(), ignoreCase = true) }?.id
          if (firstId != null) {
            highlightedMessageId = firstId
            val idx = displayMessages.indexOfFirst { it.id == firstId }
            if (idx >= 0) scope.launch { listState.animateScrollToItem(idx) }
          }
        },
        onPrev = {
          if (searchMatches.isNotEmpty()) {
            val next = (activeSearchMatchIdx - 1 + searchMatches.size) % searchMatches.size
            activeSearchMatchIdx = next
            val targetId = searchMatches[next]
            highlightedMessageId = targetId
            val idx = displayMessages.indexOfFirst { it.id == targetId }
            if (idx >= 0) scope.launch { listState.animateScrollToItem(idx) }
          }
        },
        onNext = {
          if (searchMatches.isNotEmpty()) {
            val next = (activeSearchMatchIdx + 1) % searchMatches.size
            activeSearchMatchIdx = next
            val targetId = searchMatches[next]
            highlightedMessageId = targetId
            val idx = displayMessages.indexOfFirst { it.id == targetId }
            if (idx >= 0) scope.launch { listState.animateScrollToItem(idx) }
          }
        },
        onClose = {
          showSearchBar = false
          searchQuery = ""
        },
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

    state.stallNotice?.let { notice ->
      Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.4f)),
        shape = MailAiChatShapes.CompactStrip,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
          Text(notice, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.weight(1f))
          if (state.activeConversation?.providerId == AiProviderId.KILO_FREE) {
            Text(
              "Dùng Gemini",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .clickable { onEvent(AssistantUiEvent.SelectProvider(AiProviderId.GEMINI)) }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            )
          }
        }
      }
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
        val lastUserIndex = remember(displayMessages) {
          displayMessages.indexOfLast { it.role == MessageRole.USER }
        }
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
            val isSendingUserMessage = isUserMessagePendingDelivery(
              isUser = msg.role == MessageRole.USER,
              isLatestUserMessage = idx == lastUserIndex,
              state = state,
            )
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
              isSpeaking = voiceTts.speakingMessageId == msg.id,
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
              onSaveInlineDraft = { artifact, to, cc, bcc, subj, body, atts ->
                onEvent(AssistantUiEvent.SaveInlineDraft(msg.id, artifact, to, subj, body, cc, bcc, atts))
              },
              onSendInlineDraft = { artifact, to, cc, bcc, subj, body, atts ->
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onEvent(AssistantUiEvent.SendInlineDraft(msg.id, artifact, to, subj, body, cc, bcc, atts))
              },
              onCopy = {
                clipboard.setText(AnnotatedString(msg.content))
                val label = if (msg.role == MessageRole.USER) "Đã sao chép tin nhắn." else "Đã sao chép phản hồi."
                onEvent(AssistantUiEvent.NotifySnackbar(label))
              },
              onCopyPlain = {
                clipboard.setText(AnnotatedString(MailSafetyRules.stripMarkdownForPlainText(msg.content)))
                onEvent(AssistantUiEvent.NotifySnackbar("Đã sao chép văn bản thuần."))
              },
              onSelectText = { selectTextTarget = msg.content },
              onQuoteAsk = { excerpt ->
                val quote = "> ${excerpt.replace("\n", " ").take(220)}\n\n"
                onEvent(AssistantUiEvent.UpdateComposerText(quote + state.composerText))
              },
              isErrorDismissed = msg.id in state.dismissedErrorMessageIds,
              onDismissError = { onEvent(AssistantUiEvent.DismissMessageError(msg.id)) },
              onSwitchToKiloAuto = { onEvent(AssistantUiEvent.SelectModel(KILO_DEFAULT_MODEL)) },
              onSelectVariant = { idx -> onEvent(AssistantUiEvent.SelectMessageVariant(msg.id, idx)) },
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
              onToggleSpeak = { voiceTts.toggleSpeak(msg.id, msg.content) },
              onRegenerate = { onEvent(AssistantUiEvent.RegenerateLast) },
              onFeedback = { fb ->
                val next = if (msg.feedback == fb) null else fb
                onEvent(AssistantUiEvent.SetMessageFeedback(msg.id, next))
              },
              onTogglePin = { onEvent(AssistantUiEvent.TogglePinMessage(msg.id, !msg.isPinned)) },
              onFork = { onEvent(AssistantUiEvent.ForkConversation(msg.id)) },
              onExport = { exportTarget = listOf(msg) },
              onFollowUpClick = { prompt ->
                autoFollowBottom = true
                onEvent(AssistantUiEvent.SendPromptDirectly(prompt))
              },
              onEdit = { editingMessage = msg; editDraft = msg.content },
              onReLogin = onRequestReLogin,
              onSwitchToGemini = { onEvent(AssistantUiEvent.SelectProvider(AiProviderId.GEMINI)) },
              onNotify = { onEvent(AssistantUiEvent.NotifySnackbar(it)) },
            )
          }
        }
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

    val attachedTid = state.activeConversation?.attachedThreadId
    val attachedSubj = state.activeConversation?.attachedThreadSubject
    if (!attachedTid.isNullOrBlank() || state.contextChips.isNotEmpty()) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState())
          .padding(horizontal = 14.dp, vertical = 2.dp),
      ) {
        if (!attachedTid.isNullOrBlank()) {
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
            onClick = { onOpenThread(state.activeAccount?.accountId ?: GUEST_ACCOUNT_ID, attachedTid) },
            modifier = Modifier.testTag("attached_thread_chip"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.padding(start = 10.dp, end = 2.dp),
            ) {
              Icon(Icons.Outlined.MailOutline, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
              Spacer(Modifier.width(4.dp))
              Text(
                text = (attachedSubj ?: "Email đang gắn").take(26),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              IconButton(
                onClick = { onEvent(AssistantUiEvent.DetachThread) },
                modifier = Modifier.minimumInteractiveComponentSize(),
              ) {
                Icon(Icons.Outlined.Close, contentDescription = "Gỡ email đang gắn", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
              }
            }
          }
        }
        state.contextChips.forEach { chip ->
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.padding(start = 10.dp, end = 2.dp),
            ) {
              Text(chip.label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
              IconButton(
                onClick = { onEvent(AssistantUiEvent.RemoveContextChip(chip.id)) },
                modifier = Modifier.minimumInteractiveComponentSize(),
              ) {
                Icon(Icons.Outlined.Close, contentDescription = "Gỡ ngữ cảnh", modifier = Modifier.size(14.dp))
              }
            }
          }
        }
      }
    }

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
      onOpenPromptsManager = { showPromptLibrary = true },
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
          val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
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

  if (showModelSheet) {
    ModelAndPersonaSheet(
      conversation = state.activeConversation,
      activeProvider = state.selectedProvider,
      activeKiloModelId = state.selectedKiloModelId,
      kiloModels = state.kiloModels,
      isLoadingKiloModels = state.isLoadingKiloModels,
      kiloModelsError = state.kiloModelsError,
      searchDepth = state.searchDepth,
      onSelectProvider = { onEvent(AssistantUiEvent.SelectProvider(it)) },
      onSelectModel = { onEvent(AssistantUiEvent.SelectModel(it)) },
      onRefreshKiloModels = { onEvent(AssistantUiEvent.RefreshKiloModels) },
      onSelectPersona = { onEvent(AssistantUiEvent.SelectPersona(it)) },
      onToggleMemory = { onEvent(AssistantUiEvent.ToggleConversationMemory(it)) },
      onSelectSearchDepth = { onEvent(AssistantUiEvent.SetSearchDepth(it)) },
      onDismiss = { showModelSheet = false },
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
      onDismiss = { showContextSheet = false },
    )
  }

  if (showPinnedSheet) {
    ModalBottomSheet(onDismissRequest = { showPinnedSheet = false }) {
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
              showPinnedSheet = false
              val idx = displayMessages.indexOfFirst { it.id == pm.id }
              if (idx >= 0) {
                highlightedMessageId = pm.id
                scope.launch { listState.animateScrollToItem(idx) }
              }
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
      onDismissRequest = { exportTarget = null },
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
              exportTarget = null
            }, label = { Text("Văn bản") })
            AssistChip(onClick = {
              val md = ChatExportHelper.formatMarkdown(title, msgs, includeSteps, redactEmails)
              ChatExportHelper.shareMarkdownFile(context, title, md)
              exportTarget = null
            }, label = { Text(".md") })
            AssistChip(onClick = {
              val txt = ChatExportHelper.formatMarkdown(title, msgs, includeSteps, redactEmails)
              ChatExportHelper.sharePdfFile(context, title, txt)
              exportTarget = null
            }, label = { Text(".pdf") })
          }
        }
      },
      confirmButton = { TextButton(onClick = { exportTarget = null }) { Text("Đóng") } },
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
    val lastUsage = lastAssistant?.let {
      formatTokenUsageCompact(it.promptTokens, it.completionTokens)
    }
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
      onDismissRequest = { editingMessage = null },
      title = { Text("Sửa câu hỏi & gửi lại") },
      text = {
        OutlinedTextField(value = editDraft, onValueChange = { editDraft = it }, modifier = Modifier.fillMaxWidth())
      },
      confirmButton = {
        TextButton(onClick = {
          if (editDraft.isNotBlank()) onEvent(AssistantUiEvent.EditAndResend(target, editDraft))
          editingMessage = null
        }) { Text("Gửi lại") }
      },
      dismissButton = { TextButton(onClick = { editingMessage = null }) { Text("Hủy") } },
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
      onDismiss = { selectTextTarget = null },
    )
  }

  if (showPromptLibrary) {
    PromptLibraryBottomSheet(
      templates = state.promptTemplates,
      onUse = { tpl -> onEvent(AssistantUiEvent.UpdateComposerText(tpl.content)) },
      onSave = { id, title, content -> onEvent(AssistantUiEvent.SavePromptTemplate(id, title, content)) },
      onDelete = { id -> onEvent(AssistantUiEvent.DeletePromptTemplate(id)) },
      onDismiss = { showPromptLibrary = false },
    )
  }

  if (showJumpTimeline) {
    JumpTimelineBottomSheet(
      userMessages = userMessagesForTimeline,
      onJump = { targetId ->
        val idx = displayMessages.indexOfFirst { it.id == targetId }
        if (idx >= 0) {
          highlightedMessageId = targetId
          scope.launch { listState.animateScrollToItem(idx) }
        }
      },
      onDismiss = { showJumpTimeline = false },
    )
  }
}

private data class EmptyPromptCard(
  val icon: ImageVector,
  val title: String,
  val subtitle: String,
  val prompt: String,
)

@Composable
private fun CommandCenterEmptyState(
  hasGmail: Boolean,
  unreadCount: Int,
  importantCount: Int,
  onPickPrompt: (String) -> Unit,
) {
  val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
  val greeting = when {
    hour < 12 -> "Chào buổi sáng"
    hour < 18 -> "Chào buổi chiều"
    else -> "Chào buổi tối"
  }
  val cards = if (hasGmail) listOf(
    EmptyPromptCard(Icons.Outlined.WbSunny, "Bản tin sáng", "$unreadCount chưa đọc · $importantCount quan trọng", "Tạo bản tin sáng gồm 3 thư quan trọng nhất cần trả lời, hóa đơn/deadline sắp tới và nhắc việc hôm nay."),
    EmptyPromptCard(Icons.Outlined.ReceiptLong, "Lọc hóa đơn", "Tổng hợp thanh toán", "Tìm tất cả email hóa đơn hoặc thanh toán tháng này và tóm tắt thành bảng."),
    EmptyPromptCard(Icons.Outlined.MailOutline, "Soạn thư nhanh", "Viết nháp lịch sự", "Soạn bản nháp email xác nhận lịch họp lịch sự và ngắn gọn."),
    EmptyPromptCard(Icons.Outlined.TaskAlt, "Rút ra hạn chót", "Kiểm tra việc cần làm", "Kiểm tra email tuần này có deadline hoặc việc cần xử lý không."),
  ) else listOf(
    EmptyPromptCard(Icons.Outlined.AutoAwesome, "Tin tức hôm nay", "Tìm kiếm web mới nhất", "Tìm tin tức công nghệ đáng chú ý hôm nay."),
    EmptyPromptCard(Icons.Outlined.TaskAlt, "Lập kế hoạch", "Danh sách việc cần làm", "Lập danh sách việc cần làm hôm nay giúp tôi."),
    EmptyPromptCard(Icons.Outlined.MailOutline, "Viết email mẫu", "Nhanh & chuyên nghiệp", "Viết mẫu email xin phép nghỉ một ngày lịch sự."),
    EmptyPromptCard(Icons.Outlined.ReceiptLong, "Chống lừa đảo", "Tóm tắt 5 ý bảo mật", "Giải thích cách bảo mật email khỏi lừa đảo phishing trong 5 ý."),
  )

  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
    modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
  ) {
    Box(
      contentAlignment = Alignment.Center,
      modifier = Modifier
        .size(48.dp)
        .clip(CircleShape)
        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)),
    ) {
      Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
    }
    Spacer(Modifier.height(14.dp))
    Text(
      text = greeting,
      style = MaterialTheme.typography.headlineSmall,
      color = MaterialTheme.colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(4.dp))
    Text(
      text = if (hasGmail) "Mình giúp gì cho hộp thư của bạn?" else "Bạn muốn hỏi hoặc tìm gì hôm nay?",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(24.dp))
    cards.chunked(2).forEach { pair ->
      Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
      ) {
        pair.forEachIndexed { cIdx, card ->
          Surface(
            shape = MailAiChatShapes.RichCard,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            onClick = { onPickPrompt(card.prompt) },
            modifier = Modifier.weight(1f),
          ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Icon(
                card.icon,
                contentDescription = null,
                tint = if (cIdx == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(18.dp),
              )
              Text(card.title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(card.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      }
    }
  }
}

internal fun isUserMessagePendingDelivery(
  isUser: Boolean,
  isLatestUserMessage: Boolean,
  state: AssistantUiState,
): Boolean {
  if (!isUser || !isLatestUserMessage || !state.isRunning) return false
  if (state.isSentToModel) return false
  val streamMsg = state.streamingMessage ?: return true
  val modelHasActivity = streamMsg.content.isNotBlank() ||
    !streamMsg.reasoningContent.isNullOrBlank() ||
    streamMsg.steps.isNotEmpty() ||
    streamMsg.errorMessage != null
  return !modelHasActivity
}

@Composable
private fun ChatMessageBubble(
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
  onInspectStep: (com.nexo.mailai.core.model.AgentStep) -> Unit,
  onApprove: (com.nexo.mailai.core.model.PendingAction, String?) -> Unit,
  onDeny: (com.nexo.mailai.core.model.PendingAction, String) -> Unit,
  onApproveAll: (List<com.nexo.mailai.core.model.PendingAction>) -> Unit,
  onSaveInlineDraft: (com.nexo.mailai.core.model.AiArtifact, String, String, String, String, String, List<String>) -> Unit,
  onSendInlineDraft: (com.nexo.mailai.core.model.AiArtifact, String, String, String, String, String, List<String>) -> Unit,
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
  var overflowOpen by remember(message.id) { mutableStateOf(false) }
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
      // Soft right-aligned bubble (max 82% width, no border)
      Box(
        modifier = Modifier
          .widthIn(max = 310.dp)
          .clip(MailAiChatShapes.UserBubble)
          .background(MaterialTheme.colorScheme.surfaceContainerHigh)
          .padding(horizontal = 15.dp, vertical = 10.dp),
      ) {
        Text(
          text = message.content,
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          modifier = Modifier.padding(end = 4.dp),
        ) {
          if (isSendingUserMessage) {
            CircularProgressIndicator(
              strokeWidth = 1.5.dp,
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(10.dp),
            )
            Text(
              text = "Đang gửi…",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier.testTag("user_status_sending"),
            )
          } else {
            Icon(
              imageVector = Icons.Outlined.Check,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
              modifier = Modifier.size(12.dp),
            )
            Text(
              text = "Đã gửi",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
              modifier = Modifier.testTag("user_status_sent"),
            )
          }
        }
        IconButton(
          onClick = { onCopy(); copied = true },
          modifier = Modifier.size(48.dp).testTag("user_copy_button"),
        ) {
          Icon(
            imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
            contentDescription = "Sao chép tin nhắn",
            modifier = Modifier.size(16.dp).alpha(if (copied) 1f else 0.62f),
            tint = if (copied) MailAiPalette.SuccessMint else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(
          onClick = onEdit,
          modifier = Modifier.size(48.dp).testTag("user_edit_button"),
        ) {
          Icon(
            Icons.Outlined.Edit,
            contentDescription = "Sửa câu hỏi",
            modifier = Modifier.size(16.dp).alpha(0.62f),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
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

    if (message.content.isBlank() && message.isStreaming) {
      ThinkingSkeletonShimmer(modifier = Modifier.padding(vertical = 4.dp))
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
      val friendly = remember(message.errorTitle, message.errorMessage, message.providerLabel, message.isQuotaExhausted) {
        MailSafetyRules.formatAiError(
          rawTitle = message.errorTitle,
          rawMessage = message.errorMessage,
          providerLabel = message.providerLabel,
          isQuotaExhausted = message.isQuotaExhausted,
        )
      }
      Surface(shape = MailAiChatShapes.RichCard, color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(friendly.title, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
            IconButton(onClick = onDismissError, modifier = Modifier.testTag("dismiss_ai_error_button")) {
              Icon(Icons.Outlined.Close, contentDescription = "Ẩn thông báo lỗi", tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(16.dp))
            }
          }
          Text(friendly.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            if (message.isAuthError) Button(onClick = onReLogin) { Text("Đăng nhập lại") }
            if (friendly.suggestGemini) {
              Button(onClick = onSwitchToGemini) { Text("Chuyển sang Gemini") }
            }
            if (friendly.suggestKiloAuto) {
              TextButton(onClick = onSwitchToKiloAuto) { Text("Kilo Auto (Free)") }
            }
            if (friendly.isRetryable) {
              TextButton(onClick = onRegenerate) { Text("Thử lại") }
            }
          }
        }
      }
    }

    if (showCacheBadge && turnUsageRows.isNotEmpty()) {
      CacheUsageFooter(
        rows = turnUsageRows,
        running = message.isStreaming,
        durationMs = message.durationMs,
      )
    }

    // Minimalist Action Bar: Copy · Thumbs Up · Thumbs Down · Regenerate · Read Aloud · Overflow (⋯)
    if (!message.isStreaming) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.alpha(0.78f),
      ) {
        IconButton(onClick = { onCopy(); copied = true }, modifier = Modifier.size(48.dp)) {
          Icon(
            if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
            contentDescription = "Sao chép",
            modifier = Modifier.size(18.dp),
            tint = if (copied) MailAiPalette.SuccessMint else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(onClick = { onFeedback("up") }, modifier = Modifier.size(48.dp)) {
          Icon(
            Icons.Outlined.ThumbUp,
            contentDescription = "Hữu ích",
            modifier = Modifier.size(18.dp),
            tint = if (message.feedback == "up") MailAiPalette.MintBadge else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(onClick = { onFeedback("down") }, modifier = Modifier.size(48.dp)) {
          Icon(
            Icons.Outlined.ThumbDown,
            contentDescription = "Chưa tốt",
            modifier = Modifier.size(18.dp),
            tint = if (message.feedback == "down") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(onClick = onRegenerate, modifier = Modifier.size(48.dp)) {
          Icon(Icons.Outlined.Refresh, contentDescription = "Tạo lại", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (message.variants.size > 1) {
          val curIdx = message.activeVariantIndex.coerceIn(0, message.variants.lastIndex)
          IconButton(
            onClick = { onSelectVariant((curIdx - 1).coerceAtLeast(0)) },
            enabled = curIdx > 0,
            modifier = Modifier.size(48.dp).testTag("variant_prev_button"),
          ) {
            Icon(Icons.Outlined.ChevronLeft, contentDescription = "Bản trả lời trước", modifier = Modifier.size(18.dp))
          }
          Text(
            text = "${curIdx + 1}/${message.variants.size}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          IconButton(
            onClick = { onSelectVariant((curIdx + 1).coerceAtMost(message.variants.lastIndex)) },
            enabled = curIdx < message.variants.lastIndex,
            modifier = Modifier.size(48.dp).testTag("variant_next_button"),
          ) {
            Icon(Icons.Outlined.ChevronRight, contentDescription = "Bản trả lời sau", modifier = Modifier.size(18.dp))
          }
        }
        IconButton(onClick = onToggleSpeak, modifier = Modifier.size(48.dp)) {
          Icon(
            if (isSpeaking) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,
            contentDescription = if (isSpeaking) "Dừng đọc" else "Đọc to",
            modifier = Modifier.size(18.dp),
            tint = if (isSpeaking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Box {
          IconButton(onClick = { overflowOpen = true }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Outlined.MoreHoriz, contentDescription = "Thao tác khác", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
            DropdownMenuItem(
              text = { Text("Sao chép văn bản thuần") },
              leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(18.dp)) },
              onClick = { overflowOpen = false; onCopyPlain() },
            )
            DropdownMenuItem(
              text = { Text("Chọn đoạn văn bản") },
              leadingIcon = { Icon(Icons.Outlined.SelectAll, null, modifier = Modifier.size(18.dp)) },
              onClick = { overflowOpen = false; onSelectText() },
            )
            DropdownMenuItem(
              text = { Text("Trích dẫn hỏi tiếp") },
              leadingIcon = { Icon(Icons.Outlined.FormatQuote, null, modifier = Modifier.size(18.dp)) },
              onClick = { overflowOpen = false; onQuoteAsk(MailSafetyRules.stripMarkdownForPlainText(message.content).take(220)) },
            )
            DropdownMenuItem(
              text = { Text("Chuyển thành bản nháp") },
              leadingIcon = { Icon(Icons.Outlined.Drafts, null, modifier = Modifier.size(18.dp)) },
              onClick = { overflowOpen = false; onOpenCompose(accountId, "", "", message.content) },
            )
            DropdownMenuItem(
              text = { Text(if (message.isPinned) "Bỏ ghim tin nhắn" else "Ghim tin nhắn") },
              leadingIcon = { Icon(Icons.Outlined.PushPin, null, modifier = Modifier.size(18.dp)) },
              onClick = { overflowOpen = false; onTogglePin() },
            )
            DropdownMenuItem(
              text = { Text("Rẽ nhánh hội thoại") },
              leadingIcon = { Icon(Icons.Outlined.CallSplit, null, modifier = Modifier.size(18.dp)) },
              onClick = { overflowOpen = false; onFork() },
            )
            DropdownMenuItem(
              text = { Text("Xuất & chia sẻ") },
              leadingIcon = { Icon(Icons.Outlined.Share, null, modifier = Modifier.size(18.dp)) },
              onClick = { overflowOpen = false; onExport() },
            )
          }
        }
      }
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

/** Floating ChatGPT/Claude-style Composer Pill with safe bottom navigation inset. */
@Composable
private fun ComposerInputLayout(
  text: String,
  isRunning: Boolean,
  isListening: Boolean,
  onTextChange: (String) -> Unit,
  onOpenContextPicker: () -> Unit,
  onToggleVoice: () -> Unit,
  onImprove: () -> Unit,
  onSend: (steer: Boolean) -> Unit,
  onStop: () -> Unit,
) {
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .navigationBarsPadding()
      .padding(horizontal = 12.dp, vertical = 10.dp),
  ) {
    Surface(
      shape = MailAiChatShapes.ComposerPill,
      color = MaterialTheme.colorScheme.surfaceContainer,
      border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)),
      tonalElevation = 2.dp,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        verticalAlignment = Alignment.Bottom,
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
      ) {
        IconButton(
          onClick = onOpenContextPicker,
          modifier = Modifier.testTag("composer_context_button"),
        ) {
          Icon(Icons.Outlined.Add, contentDescription = "Đính kèm ngữ cảnh", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(
          contentAlignment = Alignment.CenterStart,
          modifier = Modifier
            .weight(1f)
            .padding(vertical = 12.dp, horizontal = 2.dp),
        ) {
          if (text.isEmpty()) {
            Text(
              text = when {
                isListening -> "Đang nghe giọng nói…"
                isRunning -> "Gửi để chèn hướng dẫn…"
                else -> "Nhắn MailAI…"
              },
              style = TextStyle(fontFamily = BodyFontFamily, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          BasicTextField(
            value = text,
            onValueChange = onTextChange,
            maxLines = 5,
            textStyle = TextStyle(
              fontFamily = BodyFontFamily,
              fontSize = 15.sp,
              lineHeight = 22.sp,
              color = MaterialTheme.colorScheme.onSurface,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth().testTag("composer_input"),
          )
        }
        if (text.isNotBlank()) {
          IconButton(
            onClick = onImprove,
            modifier = Modifier.testTag("composer_improve_button"),
          ) {
            Icon(Icons.Rounded.AutoFixHigh, contentDescription = "Cải thiện câu lệnh", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
          }
        }
        if (isRunning && text.isBlank()) {
          IconButton(onClick = onStop, modifier = Modifier.testTag("composer_stop_button")) {
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface),
            ) {
              Icon(Icons.Rounded.Stop, contentDescription = "Dừng xử lý", tint = MaterialTheme.colorScheme.surface, modifier = Modifier.size(18.dp))
            }
          }
        } else if (text.isBlank()) {
          IconButton(onClick = onToggleVoice, modifier = Modifier.testTag("composer_mic_button")) {
            Icon(
              Icons.Outlined.Mic,
              contentDescription = if (isListening) "Dừng nghe" else "Nhập liệu giọng nói",
              tint = if (isListening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        } else {
          IconButton(
            onClick = { onSend(isRunning) },
            modifier = Modifier.testTag("composer_send_button"),
          ) {
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface),
            ) {
              Icon(Icons.Rounded.ArrowUpward, contentDescription = "Gửi", tint = MaterialTheme.colorScheme.surface, modifier = Modifier.size(18.dp))
            }
          }
        }
      }
    }
  }
}
