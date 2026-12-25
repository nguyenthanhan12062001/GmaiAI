package com.nexo.mailai.feature.assistant.impl

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.CallSplit
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.common.GUEST_ACCOUNT_ID
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatMessage

@Composable
internal fun ChatTopBar(
  state: AssistantUiState,
  modelPillLabel: String,
  displayMessages: List<ChatMessage>,
  pinnedCount: Int,
  timelineCount: Int,
  handsFreeVoiceActive: Boolean,
  onMenuClick: () -> Unit,
  onOpenModelSheet: () -> Unit,
  onCompactConversation: () -> Unit,
  onToggleIncognito: () -> Unit,
  onOpenSideSheet: () -> Unit,
  onOpenPinnedSheet: () -> Unit,
  onDetachThread: () -> Unit,
  onOpenSearch: () -> Unit,
  onOpenTimeline: () -> Unit,
  onOpenPromptLibrary: () -> Unit,
  onToggleHandsFreeVoice: () -> Unit,
  onExportConversation: () -> Unit,
) {
  var showTopMenu by remember { mutableStateOf(false) }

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
        onClick = onOpenModelSheet,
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
        onCompactNow = onCompactConversation,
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
          onClick = { showTopMenu = false; onToggleIncognito() },
        )
        DropdownMenuItem(
          text = { Text(if (state.sideQuestions.isEmpty()) "Hỏi nhanh (/btw)" else "Hỏi nhanh /btw (${state.sideQuestions.size})") },
          leadingIcon = { Icon(Icons.Outlined.Forum, null, modifier = Modifier.size(18.dp)) },
          onClick = { showTopMenu = false; onOpenSideSheet() },
        )
        if (pinnedCount > 0) {
          DropdownMenuItem(
            text = { Text("Tin nhắn đã ghim ($pinnedCount)") },
            leadingIcon = { Icon(Icons.Outlined.PushPin, null, modifier = Modifier.size(18.dp)) },
            onClick = { showTopMenu = false; onOpenPinnedSheet() },
          )
        }
        val attachedSubject = state.activeConversation?.attachedThreadSubject
        if (attachedSubject != null) {
          DropdownMenuItem(
            text = { Text("Gỡ email: ${attachedSubject.take(18)}", maxLines = 1) },
            leadingIcon = { Icon(Icons.Outlined.Close, null, modifier = Modifier.size(18.dp)) },
            onClick = { showTopMenu = false; onDetachThread() },
          )
        }
        if (displayMessages.isNotEmpty()) {
          DropdownMenuItem(
            text = { Text("Tìm trong hội thoại") },
            leadingIcon = { Icon(Icons.Outlined.Search, null, modifier = Modifier.size(18.dp)) },
            onClick = { showTopMenu = false; onOpenSearch() },
          )
        }
        if (timelineCount >= 3) {
          DropdownMenuItem(
            text = { Text("Mục lục câu hỏi ($timelineCount)") },
            leadingIcon = { Icon(Icons.Outlined.FormatListBulleted, null, modifier = Modifier.size(18.dp)) },
            onClick = { showTopMenu = false; onOpenTimeline() },
          )
        }
        DropdownMenuItem(
          text = { Text("Thư viện Prompt mẫu") },
          leadingIcon = { Icon(Icons.Outlined.Bookmarks, null, modifier = Modifier.size(18.dp)) },
          onClick = { showTopMenu = false; onOpenPromptLibrary() },
        )
        DropdownMenuItem(
          text = { Text(if (handsFreeVoiceActive) "Tắt thoại 2 chiều" else "Chế độ thoại 2 chiều") },
          leadingIcon = { Icon(Icons.Outlined.GraphicEq, null, modifier = Modifier.size(18.dp)) },
          onClick = { showTopMenu = false; onToggleHandsFreeVoice() },
        )
        if (displayMessages.isNotEmpty() && !state.isIncognitoActive) {
          DropdownMenuItem(
            text = { Text("Xuất & chia sẻ hội thoại") },
            leadingIcon = { Icon(Icons.Outlined.Share, null, modifier = Modifier.size(18.dp)) },
            onClick = { showTopMenu = false; onExportConversation() },
          )
        }
      }
    }
  }
}

@Composable
internal fun ChatContextStrips(
  state: AssistantUiState,
  onCloseIncognito: () -> Unit,
  onSelectConversation: (String) -> Unit,
  onSwitchToGemini: () -> Unit,
) {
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
              .clickable(onClick = onCloseIncognito)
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
          onClick = { onSelectConversation(parentId) },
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
              .clickable(onClick = onSwitchToGemini)
              .padding(horizontal = 8.dp, vertical = 4.dp),
          )
        }
      }
    }
  }
}

@Composable
internal fun ChatContextChipsRow(
  state: AssistantUiState,
  onOpenThread: (accountId: String, threadId: String) -> Unit,
  onDetachThread: () -> Unit,
  onRemoveChip: (String) -> Unit,
) {
  val attachedTid = state.activeConversation?.attachedThreadId
  val attachedSubj = state.activeConversation?.attachedThreadSubject
  if (attachedTid.isNullOrBlank() && state.contextChips.isEmpty()) return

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
            onClick = onDetachThread,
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
            onClick = { onRemoveChip(chip.id) },
            modifier = Modifier.minimumInteractiveComponentSize(),
          ) {
            Icon(Icons.Outlined.Close, contentDescription = "Gỡ ngữ cảnh", modifier = Modifier.size(14.dp))
          }
        }
      }
    }
  }
}
