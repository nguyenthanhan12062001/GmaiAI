package com.nexo.mailai.feature.inbox.impl

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.designsystem.MailAiPalette
import kotlin.math.roundToInt

/** Feature 1: Inbox Zero 60s swipe deck with Left=Archive, Up=Remind, Right=Quick AI Reply. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiSwipeTriageSheet(
  state: InboxAiHubState,
  onEvent: (InboxAiHubEvent) -> Unit,
) {
  ModalBottomSheet(
    onDismissRequest = { onEvent(InboxAiHubEvent.CloseSheet) },
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Inbox Zero 60s", style = MaterialTheme.typography.titleMedium)
          Text(
            "Vuốt trái: Lưu trữ · Lên: Nhắc sau · Phải: Trả lời AI (${state.triageDoneCount} đã xử lý)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(onClick = { onEvent(InboxAiHubEvent.RefreshTriage) }, modifier = Modifier.testTag("triage_refresh_button")) {
          Icon(Icons.Outlined.Refresh, contentDescription = "Tải lại")
        }
        IconButton(onClick = { onEvent(InboxAiHubEvent.CloseSheet) }) {
          Icon(Icons.Outlined.Close, contentDescription = "Đóng")
        }
      }

      when {
        state.isLoadingTriage -> {
          Box(modifier = Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
              CircularProgressIndicator()
              Text("AI đang tóm tắt các thư cần xử lý…", style = MaterialTheme.typography.bodySmall)
            }
          }
        }
        state.triageCards.isEmpty() -> {
          Box(modifier = Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Icon(Icons.Outlined.DoneAll, contentDescription = null, modifier = Modifier.size(36.dp), tint = MailAiPalette.SuccessMint)
              Text(
                state.triageError ?: "Tuyệt vời! Bạn đã xử lý xong lô thư này.",
                style = MaterialTheme.typography.bodyMedium,
              )
              Button(onClick = { onEvent(InboxAiHubEvent.RefreshTriage) }, modifier = Modifier.testTag("triage_reload_empty")) {
                Text("Quét lô tiếp theo")
              }
            }
          }
        }
        else -> {
          val card = state.triageCards.first()
          var offsetX by remember(card.threadId) { mutableFloatStateOf(0f) }
          var offsetY by remember(card.threadId) { mutableFloatStateOf(0f) }
          var replyDraft by remember(card.threadId) { mutableStateOf(card.suggestedReply) }
          var showReplyEditor by remember(card.threadId) { mutableStateOf(false) }
          val animX by animateFloatAsState(offsetX, label = "triage_x")
          val animY by animateFloatAsState(offsetY, label = "triage_y")

          Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 2.dp,
            modifier = Modifier
              .fillMaxWidth()
              .offset { IntOffset(animX.roundToInt(), animY.roundToInt()) }
              .rotate((animX / 45f).coerceIn(-10f, 10f))
              .pointerInput(card.threadId) {
                detectDragGestures(
                  onDragEnd = {
                    when {
                      offsetX < -180f -> onEvent(InboxAiHubEvent.TriageArchive(card))
                      offsetY < -140f -> onEvent(InboxAiHubEvent.TriageRemindLater(card))
                      offsetX > 180f -> showReplyEditor = true
                    }
                    offsetX = 0f
                    offsetY = 0f
                  },
                  onDragCancel = { offsetX = 0f; offsetY = 0f },
                  onDrag = { change, dragAmount ->
                    change.consume()
                    offsetX += dragAmount.x
                    offsetY += dragAmount.y
                  },
                )
              }
              .testTag("triage_active_card"),
          ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                  text = card.senderName,
                  style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                val badgeColor = when (card.priority) {
                  "high" -> MaterialTheme.colorScheme.error
                  "low" -> MaterialTheme.colorScheme.outline
                  else -> MaterialTheme.colorScheme.primary
                }
                Text(
                  text = when (card.priority) {
                    "high" -> "Gấp"
                    "low" -> "Thấp"
                    else -> "Thường"
                  },
                  style = MaterialTheme.typography.labelSmall,
                  color = badgeColor,
                )
                Text("${state.triageCards.size} còn lại", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              Text(card.subject, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
              Text(card.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

              if (showReplyEditor) {
                OutlinedTextField(
                  value = replyDraft,
                  onValueChange = { replyDraft = it },
                  label = { Text("Nội dung trả lời nhanh") },
                  minLines = 2,
                  maxLines = 4,
                  modifier = Modifier.fillMaxWidth().testTag("triage_reply_input"),
                )
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                  Button(
                    onClick = { onEvent(InboxAiHubEvent.TriageQuickReply(card, replyDraft)) },
                    modifier = Modifier.testTag("triage_send_reply_button"),
                  ) {
                    Text(if (replyDraft.isBlank()) "Mở soạn thư" else "Đưa vào gửi")
                  }
                }
              } else if (card.suggestedReply.isNotBlank()) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)) {
                  Text(
                    "Gợi ý trả lời: ${card.suggestedReply}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(10.dp),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
            }
          }

          Row(
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
          ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              FilledTonalIconButton(
                onClick = { onEvent(InboxAiHubEvent.TriageArchive(card)) },
                modifier = Modifier.size(52.dp).testTag("triage_archive_button"),
              ) { Icon(Icons.Outlined.Archive, contentDescription = "Lưu trữ") }
              Text("Lưu trữ", style = MaterialTheme.typography.labelSmall)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              FilledTonalIconButton(
                onClick = { onEvent(InboxAiHubEvent.TriageRemindLater(card)) },
                modifier = Modifier.size(52.dp).testTag("triage_remind_button"),
              ) { Icon(Icons.Outlined.Schedule, contentDescription = "Nhắc sau") }
              Text("Nhắc sau", style = MaterialTheme.typography.labelSmall)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              FilledTonalIconButton(
                onClick = { showReplyEditor = true },
                modifier = Modifier.size(52.dp).testTag("triage_reply_button"),
              ) { Icon(Icons.AutoMirrored.Outlined.Reply, contentDescription = "Trả lời AI") }
              Text("Trả lời AI", style = MaterialTheme.typography.labelSmall)
            }
          }
        }
      }
      Spacer(Modifier.height(16.dp))
    }
  }
}
