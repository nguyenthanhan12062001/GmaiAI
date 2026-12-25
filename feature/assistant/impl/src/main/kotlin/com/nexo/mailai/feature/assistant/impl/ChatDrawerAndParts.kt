package com.nexo.mailai.feature.assistant.impl

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.ChatFolder

private val DEFAULT_CHAT_FOLDERS = listOf("Công việc", "Tài chính", "Du lịch")

/** Contextual Drawer for Tab Chat with Folders/Tags, content search, and filter chips (6.2). */
@Composable
fun ChatHistoryDrawerContent(
  conversations: List<ChatConversation>,
  activeConversationId: String?,
  searchQuery: String,
  onSearchChange: (String) -> Unit,
  onNewChat: () -> Unit,
  onSelectChat: (String) -> Unit,
  onRenameChat: (String, String) -> Unit,
  onTogglePin: (String, Boolean) -> Unit,
  onDeleteChat: (String) -> Unit,
  onOpenSettings: () -> Unit,
  contentMatchIds: Set<String> = emptySet(),
  filterChip: String = "ALL",
  selectedFolder: String? = null,
  folders: List<ChatFolder> = emptyList(),
  reminderConversationIds: Set<String> = emptySet(),
  onFilterChipChange: (String) -> Unit = {},
  onSelectFolder: (String?) -> Unit = {},
  onMoveToFolder: (String, String?) -> Unit = { _, _ -> },
  onCreateFolder: (String) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  var renameTarget by remember { mutableStateOf<ChatConversation?>(null) }
  var renameText by remember { mutableStateOf("") }
  var moveTarget by remember { mutableStateOf<ChatConversation?>(null) }
  var showCreateFolderDialog by remember { mutableStateOf(false) }
  var newFolderName by remember { mutableStateOf("") }

  val allFolderNames = remember(folders) {
    (DEFAULT_CHAT_FOLDERS + folders.map { it.name }).distinct()
  }

  val filtered = remember(conversations, searchQuery, contentMatchIds, filterChip, selectedFolder, reminderConversationIds) {
    conversations.filter { c ->
      val matchSearch = searchQuery.isBlank() ||
        c.title.contains(searchQuery, ignoreCase = true) ||
        c.id in contentMatchIds
      val matchFolder = selectedFolder == null || c.folder.equals(selectedFolder, ignoreCase = true)
      val matchChip = when (filterChip) {
        "PINNED" -> c.isPinned
        "HAS_THREAD" -> !c.attachedThreadId.isNullOrBlank()
        "HAS_REMINDER" -> c.id in reminderConversationIds
        else -> true
      }
      matchSearch && matchFolder && matchChip
    }
  }
  val now = System.currentTimeMillis()
  val pinned = filtered.filter { it.isPinned }
  val today = filtered.filter { !it.isPinned && now - it.updatedAtMs < 86_400_000L }
  val last7Days = filtered.filter { !it.isPinned && now - it.updatedAtMs in 86_400_000L..604_800_000L }
  val older = filtered.filter { !it.isPinned && now - it.updatedAtMs > 604_800_000L }

  Column(
    modifier = modifier
      .width(304.dp)
      .fillMaxHeight()
      .background(MaterialTheme.colorScheme.surfaceContainer)
      .statusBarsPadding()
      .padding(horizontal = 12.dp, vertical = 10.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
      Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(10.dp))
      Text(
        text = "Lịch sử Chat AI",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.weight(1f),
      )
      IconButton(onClick = { showCreateFolderDialog = true }) {
        Icon(Icons.Outlined.CreateNewFolder, contentDescription = "Tạo thư mục", modifier = Modifier.size(20.dp))
      }
      IconButton(
        onClick = onNewChat,
        modifier = Modifier.testTag("chat_drawer_new_button"),
      ) {
        Icon(Icons.Rounded.Add, contentDescription = "Cuộc trò chuyện mới")
      }
    }

    OutlinedTextField(
      value = searchQuery,
      onValueChange = onSearchChange,
      placeholder = { Text("Tìm tiêu đề hoặc nội dung…") },
      leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
      trailingIcon = if (searchQuery.isNotBlank()) {
        {
          IconButton(onClick = { onSearchChange("") }) {
            Icon(Icons.Outlined.Close, contentDescription = "Xóa tìm kiếm", modifier = Modifier.size(18.dp))
          }
        }
      } else null,
      singleLine = true,
      shape = RoundedCornerShape(24.dp),
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 4.dp)
        .testTag("chat_drawer_search"),
    )

    Row(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(vertical = 2.dp),
    ) {
      listOf(
        "ALL" to "Tất cả",
        "PINNED" to "Đã ghim",
        "HAS_THREAD" to "Có email",
        "HAS_REMINDER" to "Có lời nhắc",
      ).forEach { (key, label) ->
        FilterChip(
          selected = filterChip == key,
          onClick = { onFilterChipChange(key) },
          label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        )
      }
    }

    Row(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(bottom = 4.dp),
    ) {
      FilterChip(
        selected = selectedFolder == null,
        onClick = { onSelectFolder(null) },
        label = { Text("Mọi thư mục", style = MaterialTheme.typography.labelSmall) },
      )
      allFolderNames.forEach { folder ->
        FilterChip(
          selected = selectedFolder.equals(folder, ignoreCase = true),
          onClick = { onSelectFolder(if (selectedFolder == folder) null else folder) },
          leadingIcon = { Icon(Icons.Outlined.Folder, null, Modifier.size(14.dp)) },
          label = { Text(folder, style = MaterialTheme.typography.labelSmall) },
        )
      }
    }

    LazyColumn(modifier = Modifier.weight(1f)) {
      if (pinned.isNotEmpty()) {
        item { DrawerSectionLabel("Đã ghim") }
        items(pinned, key = { it.id }) { c ->
          ConversationDrawerRow(
            c, c.id == activeConversationId, c.id in contentMatchIds && searchQuery.isNotBlank(),
            onSelectChat, { renameTarget = c; renameText = c.title }, { moveTarget = c }, onTogglePin, onDeleteChat,
          )
        }
      }
      if (today.isNotEmpty()) {
        item { DrawerSectionLabel("Hôm nay") }
        items(today, key = { it.id }) { c ->
          ConversationDrawerRow(
            c, c.id == activeConversationId, c.id in contentMatchIds && searchQuery.isNotBlank(),
            onSelectChat, { renameTarget = c; renameText = c.title }, { moveTarget = c }, onTogglePin, onDeleteChat,
          )
        }
      }
      if (last7Days.isNotEmpty()) {
        item { DrawerSectionLabel("7 ngày qua") }
        items(last7Days, key = { it.id }) { c ->
          ConversationDrawerRow(
            c, c.id == activeConversationId, c.id in contentMatchIds && searchQuery.isNotBlank(),
            onSelectChat, { renameTarget = c; renameText = c.title }, { moveTarget = c }, onTogglePin, onDeleteChat,
          )
        }
      }
      if (older.isNotEmpty()) {
        item { DrawerSectionLabel("Cũ hơn") }
        items(older, key = { it.id }) { c ->
          ConversationDrawerRow(
            c, c.id == activeConversationId, c.id in contentMatchIds && searchQuery.isNotBlank(),
            onSelectChat, { renameTarget = c; renameText = c.title }, { moveTarget = c }, onTogglePin, onDeleteChat,
          )
        }
      }
      if (filtered.isEmpty()) {
        item {
          Text(
            text = "Không có hội thoại phù hợp.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
          )
        }
      }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .height(48.dp)
        .clickable(onClick = onOpenSettings)
        .padding(horizontal = 12.dp)
        .testTag("chat_drawer_settings"),
    ) {
      Icon(Icons.Outlined.Settings, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
      Spacer(Modifier.width(12.dp))
      Text("Cài đặt AI & Trí nhớ", style = MaterialTheme.typography.labelLarge)
    }
  }

  renameTarget?.let { target ->
    AlertDialog(
      onDismissRequest = { renameTarget = null },
      title = { Text("Đổi tên hội thoại") },
      text = {
        OutlinedTextField(
          value = renameText,
          onValueChange = { renameText = it },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      },
      confirmButton = {
        TextButton(onClick = {
          if (renameText.isNotBlank()) onRenameChat(target.id, renameText)
          renameTarget = null
        }) { Text("Lưu") }
      },
      dismissButton = {
        TextButton(onClick = { renameTarget = null }) { Text("Hủy") }
      },
    )
  }

  moveTarget?.let { target ->
    AlertDialog(
      onDismissRequest = { moveTarget = null },
      title = { Text("Chuyển vào thư mục") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          TextButton(onClick = { onMoveToFolder(target.id, null); moveTarget = null }) {
            Text("Không thuộc thư mục")
          }
          allFolderNames.forEach { f ->
            TextButton(onClick = { onMoveToFolder(target.id, f); moveTarget = null }) {
              Text(if (target.folder == f) "✓ $f" else f)
            }
          }
        }
      },
      confirmButton = { TextButton(onClick = { moveTarget = null }) { Text("Đóng") } },
    )
  }

  if (showCreateFolderDialog) {
    AlertDialog(
      onDismissRequest = { showCreateFolderDialog = false },
      title = { Text("Tạo thư mục mới") },
      text = {
        OutlinedTextField(
          value = newFolderName,
          onValueChange = { newFolderName = it },
          placeholder = { Text("Ví dụ: Dự án A") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      },
      confirmButton = {
        TextButton(onClick = {
          if (newFolderName.isNotBlank()) onCreateFolder(newFolderName.trim())
          newFolderName = ""
          showCreateFolderDialog = false
        }) { Text("Tạo") }
      },
      dismissButton = {
        TextButton(onClick = { showCreateFolderDialog = false }) { Text("Hủy") }
      },
    )
  }
}

@Composable
private fun DrawerSectionLabel(text: String) {
  Text(
    text = text,
    style = MaterialTheme.typography.labelMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp),
  )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationDrawerRow(
  conversation: ChatConversation,
  selected: Boolean,
  matchedInContent: Boolean,
  onSelect: (String) -> Unit,
  onRename: () -> Unit,
  onMoveFolder: () -> Unit,
  onTogglePin: (String, Boolean) -> Unit,
  onDelete: (String) -> Unit,
) {
  var menuOpen by remember { mutableStateOf(false) }
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 2.dp)
      .height(50.dp)
      .clip(RoundedCornerShape(24.dp))
      .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
      .combinedClickable(
        onClick = { onSelect(conversation.id) },
        onLongClick = { menuOpen = true },
      )
      .padding(start = 14.dp, end = 4.dp),
  ) {
    Icon(
      imageVector = if (conversation.isPinned) Icons.Outlined.PushPin else Icons.Outlined.ChatBubbleOutline,
      contentDescription = null,
      tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(18.dp),
    )
    Spacer(Modifier.width(10.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = conversation.title,
        style = MaterialTheme.typography.bodyMedium,
        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      val meta = listOfNotNull(
        conversation.folder?.takeIf { it.isNotBlank() },
        if (matchedInContent) "Khớp nội dung" else null,
        if (conversation.parentConversationId != null) "Nhánh" else null,
      ).joinToString(" · ")
      if (meta.isNotBlank()) {
        Text(
          text = meta,
          style = MaterialTheme.typography.labelSmall,
          color = if (matchedInContent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
    }
    Box {
      IconButton(onClick = { menuOpen = true }) {
        Icon(Icons.Outlined.MoreVert, contentDescription = "Tùy chọn hội thoại", modifier = Modifier.size(18.dp))
      }
      DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
        DropdownMenuItem(text = { Text("Đổi tên") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) }, onClick = {
          menuOpen = false; onRename()
        })
        DropdownMenuItem(
          text = { Text(if (conversation.isPinned) "Bỏ ghim" else "Ghim") },
          leadingIcon = { Icon(Icons.Outlined.PushPin, null) },
          onClick = { menuOpen = false; onTogglePin(conversation.id, !conversation.isPinned) },
        )
        DropdownMenuItem(
          text = { Text("Chuyển thư mục") },
          leadingIcon = { Icon(Icons.Outlined.Folder, null) },
          onClick = { menuOpen = false; onMoveFolder() },
        )
        DropdownMenuItem(
          text = { Text("Xóa", color = MaterialTheme.colorScheme.error) },
          leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) },
          onClick = { menuOpen = false; onDelete(conversation.id) },
        )
      }
    }
  }
}
