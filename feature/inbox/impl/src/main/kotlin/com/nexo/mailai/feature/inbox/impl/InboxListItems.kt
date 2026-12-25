package com.nexo.mailai.feature.inbox.impl

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.Outbox
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.common.FollowUpState
import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.designsystem.EmptyStateView
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.MintBadge
import com.nexo.mailai.core.designsystem.SenderAvatar
import com.nexo.mailai.core.model.MailLabel
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.OutboxItem
import com.nexo.mailai.core.model.SwipeAction

@Composable
internal fun PromotionsRow(
  unreadCount: Int,
  preview: String,
  onClick: () -> Unit,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(horizontal = 16.dp, vertical = 12.dp)
      .testTag("promotions_banner_row"),
  ) {
    Box(
      contentAlignment = Alignment.Center,
      modifier = Modifier.size(40.dp),
    ) {
      Icon(
        imageVector = Icons.Outlined.LocalOffer,
        contentDescription = null,
        tint = MailAiPalette.MintBadge,
        modifier = Modifier.size(24.dp),
      )
    }
    Spacer(Modifier.width(16.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = "Quảng cáo",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = preview,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Spacer(Modifier.width(12.dp))
    MintBadge(text = "$unreadCount mới")
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun SwipeableThreadRow(
  thread: MailThreadSummary,
  followUpState: FollowUpState? = null,
  isSelected: Boolean = false,
  selectionMode: Boolean = false,
  swipeLeft: SwipeAction,
  swipeRight: SwipeAction,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  onToggleStar: () -> Unit,
  onSwipe: (SwipeAction) -> Unit,
) {
  val dismissState = rememberSwipeToDismissBoxState(
    confirmValueChange = { value ->
      if (selectionMode) return@rememberSwipeToDismissBoxState false
      when (value) {
        SwipeToDismissBoxValue.EndToStart -> {
          if (swipeLeft != SwipeAction.NONE) onSwipe(swipeLeft)
          false
        }
        SwipeToDismissBoxValue.StartToEnd -> {
          if (swipeRight != SwipeAction.NONE) onSwipe(swipeRight)
          false
        }
        SwipeToDismissBoxValue.Settled -> false
      }
    },
  )

  SwipeToDismissBox(
    state = dismissState,
    enableDismissFromStartToEnd = !selectionMode,
    enableDismissFromEndToStart = !selectionMode,
    backgroundContent = {
      val direction = dismissState.dismissDirection
      val isRight = direction == SwipeToDismissBoxValue.StartToEnd
      val action = if (isRight) swipeRight else swipeLeft
      val icon = when (action) {
        SwipeAction.ARCHIVE -> Icons.Filled.Archive
        SwipeAction.TOGGLE_READ -> Icons.Filled.MarkEmailRead
        SwipeAction.STAR -> Icons.Filled.Star
        SwipeAction.TRASH -> Icons.Filled.DeleteOutline
        SwipeAction.NONE -> Icons.Filled.Archive
      }
      Box(
        contentAlignment = if (isRight) Alignment.CenterStart else Alignment.CenterEnd,
        modifier = Modifier
          .fillMaxSize()
          .background(MaterialTheme.colorScheme.secondaryContainer)
          .padding(horizontal = 24.dp),
      ) {
        if (action != SwipeAction.NONE && direction != SwipeToDismissBoxValue.Settled) {
          Icon(icon, contentDescription = action.labelVi, tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
      }
    },
  ) {
    val rowBg = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.background
    Row(
      verticalAlignment = Alignment.Top,
      modifier = Modifier
        .fillMaxWidth()
        .background(rowBg)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)
        .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)
        .testTag("mail_row_${thread.threadId}"),
    ) {
      if (isSelected) {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier.size(40.dp),
        ) {
          Icon(
            imageVector = Icons.Filled.CheckCircle,
            contentDescription = "Đã chọn",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(32.dp),
          )
        }
      } else {
        SenderAvatar(name = thread.senderName, colorIndex = thread.avatarColorIndex, size = 40.dp)
      }
      Spacer(Modifier.width(16.dp))
      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = thread.senderName + if (thread.messageCount > 1) " (${thread.messageCount})" else "",
            style = MaterialTheme.typography.titleSmall.copy(
              fontWeight = if (thread.isUnread) FontWeight.Bold else FontWeight.Medium,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          Spacer(Modifier.width(8.dp))
          Text(
            text = formatMailTimestamp(thread.timestampMs),
            style = MaterialTheme.typography.labelSmall.copy(
              fontWeight = if (thread.isUnread) FontWeight.Bold else FontWeight.Normal,
            ),
            color = if (thread.isUnread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(Modifier.height(2.dp))
        Text(
          text = thread.subject,
          style = MaterialTheme.typography.bodyMedium.copy(
            fontWeight = if (thread.isUnread) FontWeight.SemiBold else FontWeight.Normal,
          ),
          color = if (thread.isUnread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = thread.snippet,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (followUpState != null) {
          Spacer(Modifier.height(4.dp))
          Surface(
            color = if (followUpState == FollowUpState.NEEDS_REPLY) {
              MaterialTheme.colorScheme.tertiaryContainer
            } else {
              MaterialTheme.colorScheme.secondaryContainer
            },
            shape = RoundedCornerShape(8.dp),
          ) {
            Text(
              text = followUpState.labelVi,
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
              color = if (followUpState == FollowUpState.NEEDS_REPLY) {
                MaterialTheme.colorScheme.onTertiaryContainer
              } else {
                MaterialTheme.colorScheme.onSecondaryContainer
              },
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
          }
        }
      }
      IconButton(
        onClick = onToggleStar,
        modifier = Modifier.padding(top = 12.dp),
      ) {
        Icon(
          imageVector = if (thread.isStarred) Icons.Filled.Star else Icons.Outlined.StarOutline,
          contentDescription = if (thread.isStarred) "Bỏ gắn dấu sao" else "Gắn dấu sao",
          tint = if (thread.isStarred) MailAiPalette.WarningAmber else MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(22.dp),
        )
      }
    }
  }
}

@Composable
internal fun OutboxListContent(
  items: List<OutboxItem>,
  onRetryAll: () -> Unit,
  onDelete: (String) -> Unit,
) {
  if (items.isEmpty()) {
    EmptyStateView(
      icon = Icons.Outlined.Outbox,
      title = "Hộp thư đi trống",
      subtitle = "Các thư chưa gửi được khi mất mạng sẽ nằm ở đây và tự gửi lại khi bạn nhấn Gửi lại.",
    )
    return
  }
  LazyColumn(
    contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
    modifier = Modifier.fillMaxSize(),
  ) {
    item {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          "Đang chờ gửi (${items.size})",
          style = MaterialTheme.typography.titleSmall,
          modifier = Modifier.weight(1f),
        )
        Button(onClick = onRetryAll) {
          Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Gửi lại")
        }
      }
    }
    items(items, key = { it.id }) { item ->
      Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          verticalAlignment = Alignment.Top,
          modifier = Modifier.padding(14.dp),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Filled.Send,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
          )
          Spacer(Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = item.subject.ifBlank { "(Không có tiêu đề)" },
              style = MaterialTheme.typography.titleSmall,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = "Đến: ${item.to.joinToString(", ")}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            val schedLabel = if (item.scheduledAtMs > System.currentTimeMillis()) {
              " · Hẹn gửi ${formatMailTimestamp(item.scheduledAtMs)}"
            } else ""
            Text(
              text = "${item.status.name}$schedLabel${item.lastError?.let { " · $it" } ?: ""}",
              style = MaterialTheme.typography.labelSmall,
              color = if (item.status.name == "FAILED") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          IconButton(onClick = { onDelete(item.id) }) {
            Icon(Icons.Filled.DeleteOutline, contentDescription = "Xóa thư chờ")
          }
        }
      }
    }
  }
}

@Composable
internal fun BulkSelectionBar(
  selectedCount: Int,
  labels: List<MailLabel>,
  onCancel: () -> Unit,
  onSelectAll: () -> Unit,
  onArchive: () -> Unit,
  onMarkRead: () -> Unit,
  onTrash: () -> Unit,
  onApplyLabel: (String, String) -> Unit,
) {
  var showLabelPicker by remember { mutableStateOf(false) }
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
    tonalElevation = 4.dp,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
      IconButton(onClick = onCancel, modifier = Modifier.testTag("bulk_cancel_button")) {
        Icon(Icons.Filled.Close, contentDescription = "Hủy chọn")
      }
      Text(
        text = "$selectedCount đã chọn",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        modifier = Modifier.weight(1f),
      )
      IconButton(onClick = onSelectAll) {
        Icon(Icons.Filled.SelectAll, contentDescription = "Chọn tất cả")
      }
      IconButton(onClick = onArchive, modifier = Modifier.testTag("bulk_archive_button")) {
        Icon(Icons.Filled.Archive, contentDescription = "Lưu trữ")
      }
      IconButton(onClick = onMarkRead, modifier = Modifier.testTag("bulk_mark_read_button")) {
        Icon(Icons.Filled.MarkEmailRead, contentDescription = "Đánh dấu đã đọc")
      }
      if (labels.isNotEmpty()) {
        IconButton(onClick = { showLabelPicker = true }) {
          Icon(Icons.AutoMirrored.Outlined.Label, contentDescription = "Gắn nhãn")
        }
      }
      IconButton(onClick = onTrash, modifier = Modifier.testTag("bulk_trash_button")) {
        Icon(Icons.Filled.DeleteOutline, contentDescription = "Xóa")
      }
    }
  }
  if (showLabelPicker) {
    AlertDialog(
      onDismissRequest = { showLabelPicker = false },
      title = { Text("Gắn nhãn hàng loạt") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          labels.forEach { label ->
            TextButton(
              onClick = {
                showLabelPicker = false
                onApplyLabel(label.id, label.name)
              },
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text(label.name, modifier = Modifier.fillMaxWidth())
            }
          }
        }
      },
      confirmButton = {},
      dismissButton = { TextButton(onClick = { showLabelPicker = false }) { Text("Đóng") } },
    )
  }
}
