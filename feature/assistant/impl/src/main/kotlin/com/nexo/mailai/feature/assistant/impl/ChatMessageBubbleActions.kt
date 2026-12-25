package com.nexo.mailai.feature.assistant.impl

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CallSplit
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Drafts
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.common.MailSafetyRules
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.MonoFontFamily
import com.nexo.mailai.core.model.ChatMessage

@Composable
internal fun UserMessageBubble(
  message: ChatMessage,
  isSendingUserMessage: Boolean,
  copied: Boolean,
  onCopyClick: () -> Unit,
  onEdit: () -> Unit,
) {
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
      onClick = onCopyClick,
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
}

@Composable
internal fun AssistantErrorCard(
  message: ChatMessage,
  onDismissError: () -> Unit,
  onReLogin: () -> Unit,
  onSwitchToGemini: () -> Unit,
  onSwitchToKiloAuto: () -> Unit,
  onRegenerate: () -> Unit,
) {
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
        Text(
          friendly.title,
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
          color = MaterialTheme.colorScheme.onErrorContainer,
          modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDismissError, modifier = Modifier.testTag("dismiss_ai_error_button")) {
          Icon(Icons.Outlined.Close, contentDescription = "Ẩn thông báo lỗi", tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(16.dp))
        }
      }
      Text(friendly.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        if (message.isAuthError) Button(onClick = onReLogin) { Text("Đăng nhập lại") }
        if (friendly.suggestGemini) Button(onClick = onSwitchToGemini) { Text("Chuyển sang Gemini") }
        if (friendly.suggestKiloAuto) TextButton(onClick = onSwitchToKiloAuto) { Text("Kilo Auto (Free)") }
        if (friendly.isRetryable) TextButton(onClick = onRegenerate) { Text("Thử lại") }
      }
    }
  }
}

@Composable
internal fun AssistantActionBar(
  message: ChatMessage,
  accountId: String,
  copied: Boolean,
  isSpeaking: Boolean,
  onCopyClick: () -> Unit,
  onCopyPlain: () -> Unit,
  onSelectText: () -> Unit,
  onQuoteAsk: (String) -> Unit,
  onOpenCompose: (String, String, String, String) -> Unit,
  onSelectVariant: (Int) -> Unit,
  onToggleSpeak: () -> Unit,
  onRegenerate: () -> Unit,
  onFeedback: (String) -> Unit,
  onTogglePin: () -> Unit,
  onFork: () -> Unit,
  onExport: () -> Unit,
) {
  var overflowOpen by remember(message.id) { mutableStateOf(false) }
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.alpha(0.78f),
  ) {
    IconButton(onClick = onCopyClick, modifier = Modifier.size(48.dp)) {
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
