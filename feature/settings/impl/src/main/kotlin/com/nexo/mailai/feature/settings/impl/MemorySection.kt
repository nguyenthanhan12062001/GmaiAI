package com.nexo.mailai.feature.settings.impl

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.model.AiMemoryItem

/**
 * Compact summary card shown inside Accordion Group 2 (AI & Memory).
 * Shows toggles, active/total stats, top 3 pinned/recent memories, and opens a full ModalBottomSheet.
 */
@Composable
internal fun MemorySummaryBlock(
  memories: List<AiMemoryItem>,
  memoryEnabled: Boolean,
  showTodoPill: Boolean,
  activeAccountEmail: String?,
  hasActiveAccount: Boolean,
  highlighted: Boolean,
  onToggleMemoryEnabled: (Boolean) -> Unit,
  onToggleShowTodoPill: (Boolean) -> Unit,
  onUpsertMemory: (AiMemoryItem) -> Unit,
  onToggleItemEnabled: (String, Boolean) -> Unit,
  onToggleItemPinned: (String, Boolean) -> Unit,
  onDeleteMemory: (String) -> Unit,
  onConsolidate: () -> Unit,
  onClearAll: () -> Unit,
  onExportToUri: (Uri) -> Unit,
  onImportFromUri: (Uri) -> Unit,
) {
  var showSheet by remember { mutableStateOf(false) }

  val activeCount = remember(memories) { memories.count { it.isEnabled } }
  val pinnedCount = remember(memories) { memories.count { it.isPinned } }
  val topMemories = remember(memories) {
    memories
      .sortedWith(compareByDescending<AiMemoryItem> { it.isPinned }.thenByDescending { it.isEnabled }.thenByDescending { it.updatedAtMs })
      .take(3)
  }

  SettingsItemBlock(
    highlighted = highlighted,
    title = "Trí nhớ cá nhân & Tác vụ",
    subtitle = "$activeCount đang bật · ${memories.size} mục${if (pinnedCount > 0) " · $pinnedCount ghim" else ""} (tối đa 400)",
  ) {
    SettingsSwitchRow(
      label = "Thanh tiến độ công việc nổi",
      description = "Hiện viên thuốc theo dõi bước AI đang xử lý trên ô nhập chat.",
      checked = showTodoPill,
      onCheckedChange = onToggleShowTodoPill,
      switchTestTag = "settings_todo_pill_switch",
    )
    SettingsSwitchRow(
      label = "Ghi nhớ sở thích & ngữ cảnh",
      description = "Lưu cục bộ theo từng tài khoản Gmail (giọng văn, chữ ký, VIP).",
      checked = memoryEnabled,
      onCheckedChange = onToggleMemoryEnabled,
      switchTestTag = "settings_memory_enabled_switch",
    )

    if (topMemories.isNotEmpty()) {
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
      Text(
        text = "Ghi nhớ quan trọng gần nhất",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      topMemories.forEach { mem ->
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
          ) {
            if (mem.isPinned) {
              Icon(
                imageVector = Icons.Filled.PushPin,
                contentDescription = "Đã ghim",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
              )
              Spacer(Modifier.width(6.dp))
            }
            Text(
              text = mem.content,
              style = MaterialTheme.typography.bodySmall,
              color = if (mem.isEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
              text = mem.folder.ifBlank { mem.category },
              style = MaterialTheme.typography.labelSmall,
              color = if (mem.isEnabled) MailAiPalette.MintBadge else MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
            )
          }
        }
      }
    } else {
      Text(
        text = "Chưa có ghi nhớ nào. Thêm sở thích, văn phong hoặc danh bạ VIP để AI hiểu bạn hơn.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    SettingsSummarySheetAction(
      buttonLabel = "Quản lý trí nhớ & Tác vụ (${memories.size})",
      icon = Icons.Rounded.Psychology,
      testTag = "memory_open_sheet_button",
      onClick = { showSheet = true },
    )
  }

  if (showSheet) {
    MemoryManagerBottomSheet(
      memories = memories,
      activeAccountEmail = activeAccountEmail,
      hasActiveAccount = hasActiveAccount,
      onDismiss = { showSheet = false },
      onUpsertMemory = onUpsertMemory,
      onToggleItemEnabled = onToggleItemEnabled,
      onToggleItemPinned = onToggleItemPinned,
      onDeleteMemory = onDeleteMemory,
      onConsolidate = onConsolidate,
      onClearAll = onClearAll,
      onExportToUri = onExportToUri,
      onImportFromUri = onImportFromUri,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MemoryManagerBottomSheet(
  memories: List<AiMemoryItem>,
  activeAccountEmail: String?,
  hasActiveAccount: Boolean,
  onDismiss: () -> Unit,
  onUpsertMemory: (AiMemoryItem) -> Unit,
  onToggleItemEnabled: (String, Boolean) -> Unit,
  onToggleItemPinned: (String, Boolean) -> Unit,
  onDeleteMemory: (String) -> Unit,
  onConsolidate: () -> Unit,
  onClearAll: () -> Unit,
  onExportToUri: (Uri) -> Unit,
  onImportFromUri: (Uri) -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var query by remember { mutableStateOf("") }
  var editing by remember { mutableStateOf<AiMemoryItem?>(null) }
  var creatingNew by remember { mutableStateOf(false) }
  var confirmClearAll by remember { mutableStateOf(false) }

  val exportLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("application/json"),
  ) { uri ->
    if (uri != null) onExportToUri(uri)
  }
  val importLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) onImportFromUri(uri)
  }

  val activeCount = remember(memories) { memories.count { it.isEnabled } }
  val filteredMemories = remember(memories, query) {
    val norm = SettingsSearchCatalog.normalize(query)
    if (norm.isEmpty()) memories
    else memories.filter { mem ->
      SettingsSearchCatalog.normalize("${mem.content} ${mem.folder} ${mem.category} ${mem.keywords}").contains(norm)
    }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 16.dp)
        .padding(bottom = 16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Trí nhớ cá nhân & Tác vụ",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = "$activeCount hoạt động / ${memories.size} mục · tối đa 400",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(onClick = onDismiss) {
          Icon(Icons.Rounded.Close, contentDescription = "Đóng")
        }
      }

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        OutlinedButton(
          enabled = hasActiveAccount,
          onClick = { creatingNew = true },
          modifier = Modifier.testTag("memory_add_button"),
        ) {
          Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Thêm")
        }
        OutlinedButton(
          enabled = hasActiveAccount && memories.isNotEmpty(),
          onClick = {
            val slug = activeAccountEmail.orEmpty().substringBefore("@").ifBlank { "account" }
              .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            exportLauncher.launch("mailai_memories_${slug}.json")
          },
          modifier = Modifier.testTag("memory_export_button"),
        ) {
          Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Sao lưu")
        }
        OutlinedButton(
          enabled = hasActiveAccount,
          onClick = { importLauncher.launch(arrayOf("application/json", "text/*")) },
          modifier = Modifier.testTag("memory_import_button"),
        ) {
          Icon(Icons.Outlined.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Khôi phục")
        }
        FilledTonalButton(
          enabled = hasActiveAccount && activeCount >= 3,
          onClick = onConsolidate,
          modifier = Modifier.testTag("memory_consolidate_button"),
        ) {
          Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Gom nhóm")
        }
      }

      if (memories.size > 3) {
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          placeholder = { Text("Lọc ghi nhớ theo nội dung, nhóm, từ khóa…") },
          leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth(),
        )
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

      if (filteredMemories.isEmpty()) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 28.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.Psychology,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(32.dp),
          )
          Text(
            text = if (query.isBlank()) "Chưa có ghi nhớ nào" else "Không tìm thấy ghi nhớ phù hợp",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 380.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(filteredMemories, key = { it.id }) { mem ->
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = MaterialTheme.colorScheme.surfaceContainer,
              modifier = Modifier
                .fillMaxWidth()
                .clickable { editing = mem },
            ) {
              Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                  Text(
                    text = buildString {
                      append(mem.folder.ifBlank { mem.category })
                      if (mem.triggerOnly) append(" · Chỉ theo từ khóa")
                      if (!mem.isEnabled) append(" · Đang tắt")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (mem.isEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                  )
                  IconButton(onClick = { onToggleItemPinned(mem.id, !mem.isPinned) }) {
                    Icon(
                      imageVector = if (mem.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                      contentDescription = if (mem.isPinned) "Bỏ ghim ghi nhớ" else "Ghim ghi nhớ",
                      tint = if (mem.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                      modifier = Modifier.size(18.dp),
                    )
                  }
                  Switch(
                    checked = mem.isEnabled,
                    onCheckedChange = { onToggleItemEnabled(mem.id, it) },
                  )
                }
                Text(
                  text = mem.content,
                  style = MaterialTheme.typography.bodySmall,
                  color = if (mem.isEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (mem.keywords.isNotBlank()) {
                  Text(
                    text = "Từ khóa: ${mem.keywords}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                  IconButton(onClick = { editing = mem }) {
                    Icon(Icons.Outlined.Edit, contentDescription = "Sửa ghi nhớ", modifier = Modifier.size(18.dp))
                  }
                  IconButton(onClick = { onDeleteMemory(mem.id) }) {
                    Icon(
                      Icons.Filled.DeleteOutline,
                      contentDescription = "Xóa ghi nhớ",
                      modifier = Modifier.size(18.dp),
                      tint = MaterialTheme.colorScheme.error,
                    )
                  }
                }
              }
            }
          }
        }
      }

      if (memories.isNotEmpty()) {
        Spacer(Modifier.height(2.dp))
        Row(
          horizontalArrangement = Arrangement.End,
          modifier = Modifier.fillMaxWidth(),
        ) {
          TextButton(
            onClick = { confirmClearAll = true },
            modifier = Modifier.testTag("memory_clear_all_button"),
          ) {
            Text("Xóa tất cả trí nhớ", color = MaterialTheme.colorScheme.error)
          }
        }
      }
    }
  }

  val dialogTarget = editing ?: if (creatingNew) {
    AiMemoryItem(
      id = "",
      accountId = "",
      content = "",
      category = "general",
      folder = "general",
    )
  } else {
    null
  }

  dialogTarget?.let { target ->
    MemoryEditDialog(
      initial = target,
      isNew = creatingNew,
      onDismiss = {
        editing = null
        creatingNew = false
      },
      onSave = { saved ->
        onUpsertMemory(saved)
        editing = null
        creatingNew = false
      },
    )
  }

  if (confirmClearAll) {
    AlertDialog(
      onDismissRequest = { confirmClearAll = false },
      title = { Text("Xóa toàn bộ trí nhớ cá nhân?") },
      text = { Text("Thao tác này sẽ xóa vĩnh viễn tất cả ghi nhớ AI của tài khoản hiện tại trên thiết bị này.") },
      confirmButton = {
        TextButton(onClick = {
          confirmClearAll = false
          onClearAll()
        }) { Text("Xóa tất cả", color = MaterialTheme.colorScheme.error) }
      },
      dismissButton = {
        TextButton(onClick = { confirmClearAll = false }) { Text("Hủy") }
      },
    )
  }
}

@Composable
private fun MemoryEditDialog(
  initial: AiMemoryItem,
  isNew: Boolean,
  onDismiss: () -> Unit,
  onSave: (AiMemoryItem) -> Unit,
) {
  var content by remember(initial.id, isNew) { mutableStateOf(initial.content) }
  var folder by remember(initial.id, isNew) { mutableStateOf(initial.folder.ifBlank { initial.category }) }
  var keywords by remember(initial.id, isNew) { mutableStateOf(initial.keywords) }
  var triggerOnly by remember(initial.id, isNew) { mutableStateOf(initial.triggerOnly) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(if (isNew) "Thêm ghi nhớ mới" else "Sửa ghi nhớ") },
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
        SettingsSwitchRow(
          label = "Chỉ nạp khi khớp từ khóa",
          checked = triggerOnly,
          onCheckedChange = { triggerOnly = it },
        )
      }
    },
    confirmButton = {
      TextButton(
        enabled = content.isNotBlank(),
        onClick = {
          val cleanFolder = folder.trim().ifBlank { "general" }
          onSave(
            initial.copy(
              content = content.trim(),
              category = cleanFolder,
              folder = cleanFolder,
              keywords = keywords.trim(),
              triggerOnly = triggerOnly,
            ),
          )
        },
      ) { Text("Lưu") }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Hủy") }
    },
  )
}
