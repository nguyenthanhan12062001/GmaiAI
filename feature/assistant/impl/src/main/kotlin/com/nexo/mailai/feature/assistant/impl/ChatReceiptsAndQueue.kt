package com.nexo.mailai.feature.assistant.impl

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PauseCircleOutline
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import com.nexo.mailai.core.common.MailSafetyRules
import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.ChatHistoryMatch
import com.nexo.mailai.core.model.ChatMemoryReceipt
import com.nexo.mailai.core.model.QueuedUserMessage

/** Clickable receipts linking directly to recalled conversations verified from Room. */
@Composable
fun ChatHistoryMatchesRow(
  matches: List<ChatHistoryMatch>,
  onOpenConversation: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (matches.isEmpty()) return
  Row(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState()),
  ) {
    matches.forEach { match ->
      Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        onClick = { onOpenConversation(match.conversationId) },
        modifier = Modifier.testTag("chat_history_match_${match.conversationId}"),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.Forum,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(14.dp),
          )
          Spacer(Modifier.width(6.dp))
          val date = formatMailTimestamp(match.updatedAtMs)
          Text(
            text = if (date.isNotBlank()) "${match.title.take(22)} · $date" else match.title.take(26),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

/** Pill inside AI messages letting the user inspect, edit, toggle, or delete saved memories in place. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatMemoryReceiptsRow(
  receipts: List<ChatMemoryReceipt>,
  accountMemories: List<AiMemoryItem>,
  isRunning: Boolean,
  onUpdateMemory: (AiMemoryItem) -> Unit,
  onToggleEnabled: (String, Boolean) -> Unit,
  onDeleteMemory: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (receipts.isEmpty()) return
  var sheetOpen by remember { mutableStateOf(false) }
  var editing by remember { mutableStateOf<AiMemoryItem?>(null) }
  var deleting by remember { mutableStateOf<AiMemoryItem?>(null) }

  val firstAction = receipts.first().action
  val pillLabel = when {
    receipts.size > 1 -> "Đã cập nhật ${receipts.size} ghi nhớ"
    firstAction == "updated" -> "Đã cập nhật ghi nhớ"
    firstAction == "unchanged" -> "Ghi nhớ đã có sẵn"
    else -> "Đã lưu ghi nhớ"
  }

  Surface(
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    onClick = { sheetOpen = true },
    modifier = modifier.testTag("memory_receipt_pill"),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
      Icon(Icons.Rounded.Psychology, contentDescription = null, tint = MailAiPalette.MintBadge, modifier = Modifier.size(16.dp))
      Spacer(Modifier.width(6.dp))
      Text(pillLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
  }

  if (sheetOpen && editing == null && deleting == null) {
    val receiptIds = remember(receipts) { receipts.map { it.memoryId }.toSet() }
    val matching = remember(accountMemories, receiptIds) {
      accountMemories.filter { it.id in receiptIds }
    }
    ModalBottomSheet(
      onDismissRequest = { sheetOpen = false },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 520.dp)
          .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
          Text(pillLabel, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
          TextButton(onClick = { sheetOpen = false }) { Text("Đóng") }
        }
        Column(
          modifier = Modifier
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          if (matching.isEmpty()) {
            Text("Ghi nhớ này đã bị xóa khỏi thiết bị.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          matching.forEach { mem ->
            Surface(
              shape = MaterialTheme.shapes.large,
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable(enabled = !isRunning) { editing = mem }
                  .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                  Text(
                    text = mem.folder.ifBlank { mem.category },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                  )
                  Switch(
                    checked = mem.isEnabled,
                    enabled = !isRunning,
                    onCheckedChange = { onToggleEnabled(mem.id, it) },
                  )
                }
                Text(mem.content, style = MaterialTheme.typography.bodyMedium)
                if (mem.keywords.isNotBlank()) {
                  Text("Từ khóa: ${mem.keywords}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                  TextButton(enabled = !isRunning, onClick = { deleting = mem }) {
                    Text("Xóa", color = MaterialTheme.colorScheme.error)
                  }
                  TextButton(enabled = !isRunning, onClick = { editing = mem }) {
                    Text("Sửa")
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  editing?.let { mem ->
    var content by remember(mem.id) { mutableStateOf(mem.content) }
    var folder by remember(mem.id) { mutableStateOf(mem.folder) }
    var keywords by remember(mem.id) { mutableStateOf(mem.keywords) }
    var triggerOnly by remember(mem.id) { mutableStateOf(mem.triggerOnly) }

    AlertDialog(
      onDismissRequest = { editing = null },
      title = { Text("Sửa ghi nhớ") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = content,
            onValueChange = { content = it },
            label = { Text("Nội dung") },
            minLines = 2,
            maxLines = 5,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = folder,
            onValueChange = { folder = it },
            label = { Text("Thư mục / Nhóm") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = keywords,
            onValueChange = { keywords = it },
            label = { Text("Từ khóa kích hoạt (cách nhau dấu phẩy)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Chỉ nạp khi khớp từ khóa", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Switch(checked = triggerOnly, onCheckedChange = { triggerOnly = it })
          }
        }
      },
      confirmButton = {
        TextButton(
          enabled = content.isNotBlank(),
          onClick = {
            onUpdateMemory(
              mem.copy(
                content = content.trim(),
                folder = folder.trim().ifBlank { mem.category },
                keywords = keywords.trim(),
                triggerOnly = triggerOnly,
              ),
            )
            editing = null
          },
        ) { Text("Lưu") }
      },
      dismissButton = {
        Row {
          TextButton(onClick = { deleting = mem; editing = null }) {
            Text("Xóa", color = MaterialTheme.colorScheme.error)
          }
          TextButton(onClick = { editing = null }) { Text("Hủy") }
        }
      },
    )
  }

  deleting?.let { mem ->
    AlertDialog(
      onDismissRequest = { deleting = null },
      title = { Text("Xóa ghi nhớ?") },
      text = { Text(mem.content) },
      confirmButton = {
        TextButton(onClick = {
          onDeleteMemory(mem.id)
          deleting = null
        }) { Text("Xóa", color = MaterialTheme.colorScheme.error) }
      },
      dismissButton = {
        TextButton(onClick = { deleting = null }) { Text("Hủy") }
      },
    )
  }
}

/** Shown when an interrupted or paused multi-step run can be resumed without repeating writes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TaskProgressCard(
  conversation: ChatConversation?,
  isRunning: Boolean,
  onResume: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  if (conversation == null || isRunning) return
  val interrupted = conversation.taskStatus == "interrupted"
  val paused = conversation.taskStatus == "paused"
  if (!interrupted && !paused) return
  var detailsOpen by remember { mutableStateOf(false) }

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 4.dp)
      .testTag("task_progress_card"),
    shape = RoundedCornerShape(18.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(
          imageVector = if (interrupted) Icons.Outlined.ErrorOutline else Icons.Outlined.PauseCircleOutline,
          contentDescription = null,
          tint = if (interrupted) MaterialTheme.colorScheme.error else MailAiPalette.WarningAmber,
          modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = if (interrupted) "Tác vụ bị gián đoạn" else "Tác vụ đang tạm dừng",
            style = MaterialTheme.typography.titleSmall,
          )
          val formattedReason = remember(conversation.taskPauseReason) {
            conversation.taskPauseReason?.takeIf { it.isNotBlank() }?.let { raw ->
              MailSafetyRules.formatAiError(rawTitle = null, rawMessage = raw).message
            }
          }
          Text(
            text = formattedReason ?: "Tiến độ đã được lưu. Bạn có thể tiếp tục mà không bị lặp lại thao tác ghi.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
      ) {
        if (!conversation.taskPauseReason.isNullOrBlank()) {
          TextButton(onClick = { detailsOpen = true }) { Text("Chi tiết") }
        }
        TextButton(onClick = onDismiss) { Text("Đóng") }
        Button(onClick = onResume, modifier = Modifier.testTag("resume_task_button")) {
          Text("Tiếp tục")
        }
      }
    }
  }

  if (detailsOpen) {
    AlertDialog(
      onDismissRequest = { detailsOpen = false },
      title = { Text("Chi tiết gián đoạn") },
      text = {
        SelectionContainer {
          Text(
            text = conversation.taskPauseReason.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
              .heightIn(max = 320.dp)
              .verticalScroll(rememberScrollState()),
          )
        }
      },
      confirmButton = {
        TextButton(onClick = { detailsOpen = false }) { Text("Đóng") }
      },
    )
  }
}

/** Expandable steering & pending queue card above composer matching AndroidHarness MessageQueueCard. */
@Composable
fun MessageQueueCard(
  queue: List<QueuedUserMessage>,
  onEdit: (id: String, newText: String) -> Unit,
  onMove: (id: String, delta: Int) -> Unit,
  onRemove: (id: String) -> Unit,
  onSendNow: (id: String) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (queue.isEmpty()) return
  var expanded by remember { mutableStateOf(false) }
  var editing by remember { mutableStateOf<QueuedUserMessage?>(null) }

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 4.dp)
      .testTag("message_queue_card"),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clickable { expanded = !expanded }
          .padding(horizontal = 14.dp, vertical = 6.dp)
          .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Hàng chờ (${queue.size})", style = MaterialTheme.typography.labelLarge)
          if (!expanded) {
            Text(
              text = queue.first().text,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        Icon(
          imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
          contentDescription = if (expanded) "Thu gọn hàng chờ" else "Quản lý hàng chờ",
        )
      }

      if (expanded) {
        Column(
          modifier = Modifier
            .heightIn(max = 240.dp)
            .verticalScroll(rememberScrollState()),
        ) {
          Text(
            text = "Sẽ tự động gửi sau khi lượt hiện tại hoàn tất.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
          )
          queue.forEachIndexed { index, item ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
              Text(
                text = item.text,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable { editing = item }
                  .padding(vertical = 4.dp),
              )
              Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                IconButton(onClick = { onMove(item.id, -1) }, enabled = index > 0) {
                  Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "Đẩy lên")
                }
                IconButton(onClick = { onMove(item.id, 1) }, enabled = index < queue.lastIndex) {
                  Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Đẩy xuống")
                }
                IconButton(onClick = { editing = item }) {
                  Icon(Icons.Outlined.Edit, contentDescription = "Sửa tin chờ")
                }
                IconButton(onClick = { onRemove(item.id) }) {
                  Icon(Icons.Outlined.Close, contentDescription = "Xóa khỏi hàng chờ")
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { onSendNow(item.id) }) {
                  Text("Gửi ngay")
                }
              }
            }
          }
        }
      }
    }
  }

  editing?.let { item ->
    var text by remember(item.id) { mutableStateOf(item.text) }
    AlertDialog(
      onDismissRequest = { editing = null },
      title = { Text("Sửa tin nhắn đang chờ") },
      text = {
        OutlinedTextField(
          value = text,
          onValueChange = { text = it },
          minLines = 2,
          maxLines = 6,
          modifier = Modifier.fillMaxWidth(),
        )
      },
      confirmButton = {
        TextButton(onClick = {
          onEdit(item.id, text)
          editing = null
        }) { Text(if (text.isBlank()) "Xóa" else "Lưu") }
      },
      dismissButton = {
        TextButton(onClick = { editing = null }) { Text("Hủy") }
      },
    )
  }
}
