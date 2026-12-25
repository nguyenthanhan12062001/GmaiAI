package com.nexo.mailai.feature.assistant.impl

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.model.AgentStep
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.ChatFolder
import com.nexo.mailai.core.model.EmailCitation
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SideQuestionEntry
import com.nexo.mailai.core.model.StepStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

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

    // Filter chips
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

    // Folders strip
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

/** ChatPersonalizationDropdown adapted for MailAI personas, provider/model switching, and per-chat memory toggle. */
@Composable
fun ChatPersonalizationDropdown(
  conversation: ChatConversation?,
  kiloModels: List<AiModelInfo>,
  searchDepth: SearchDepth = SearchDepth.STANDARD,
  onSelectProvider: (AiProviderId) -> Unit,
  onSelectModel: (String) -> Unit,
  onSelectPersona: (AiPersona) -> Unit,
  onToggleMemory: (Boolean) -> Unit,
  onSelectSearchDepth: (SearchDepth) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  var expanded by remember { mutableStateOf(false) }
  Box(modifier = modifier) {
    Surface(
      shape = RoundedCornerShape(18.dp),
      color = MaterialTheme.colorScheme.surfaceVariant,
      onClick = { expanded = true },
      modifier = Modifier.testTag("chat_personalization_button"),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      ) {
        Icon(Icons.Rounded.Psychology, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(6.dp))
        Text(
          text = conversation?.modelId?.substringAfterLast('/')?.take(18) ?: "Gemini",
          style = MaterialTheme.typography.labelMedium,
          maxLines = 1,
        )
        Icon(Icons.Outlined.ExpandMore, contentDescription = null, modifier = Modifier.size(16.dp))
      }
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      DropdownMenuItem(
        text = { Text("Gemini 4 Hydrogen (Mặc định)") },
        onClick = { expanded = false; onSelectProvider(AiProviderId.GEMINI) },
      )
      DropdownMenuItem(
        text = { Text("Kilo Free Gateway (Tùy chọn)") },
        onClick = { expanded = false; onSelectProvider(AiProviderId.KILO_FREE) },
      )
      if (conversation?.providerId == AiProviderId.KILO_FREE && kiloModels.isNotEmpty()) {
        HorizontalDivider()
        kiloModels.forEach { m ->
          DropdownMenuItem(
            text = { Text(m.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            onClick = { expanded = false; onSelectModel(m.id) },
          )
        }
      }
      HorizontalDivider()
      AiPersona.BUILT_INS.forEach { persona ->
        DropdownMenuItem(
          text = { Text(if (conversation?.personaId == persona.id) "✓ ${persona.name}" else persona.name) },
          onClick = { expanded = false; onSelectPersona(persona) },
        )
      }
      HorizontalDivider()
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 6.dp),
      ) {
        Text("Dùng trí nhớ", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(
          checked = conversation?.useMemory ?: true,
          onCheckedChange = { onToggleMemory(it) },
        )
      }
      HorizontalDivider()
      Text(
        text = "Tìm kiếm Internet",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
      )
      SearchDepth.entries.forEach { depth ->
        DropdownMenuItem(
          text = { Text(if (searchDepth == depth) "✓ ${depth.labelVi}" else depth.labelVi) },
          onClick = { expanded = false; onSelectSearchDepth(depth) },
        )
      }
    }
  }
}

/** Collapsible Thinking Trace summary bar + timeline (3.6). */
@Composable
fun ActivityBlock(
  steps: List<AgentStep>,
  durationMs: Long,
  isRunning: Boolean,
  onInspectStep: (AgentStep) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (steps.isEmpty()) return
  var expanded by remember { mutableStateOf(isRunning) }
  val secs = (durationMs / 1000.0).coerceAtLeast(0.1)
  val header = if (isRunning) "Đang xử lý · ${steps.size} bước"
  else "Đã thực hiện ${steps.size} bước · ${"%.1f".format(secs)}s"

  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(10.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .fillMaxWidth()
          .clickable { expanded = !expanded }
          .padding(horizontal = 4.dp, vertical = 2.dp),
      ) {
        if (isRunning) {
          CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
        } else {
          Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MailAiPalette.MintBadge, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(8.dp))
        Text(header, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
      }
      AnimatedVisibility(visible = expanded) {
        Column(modifier = Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          steps.forEach { step ->
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(enabled = step.detailPending || step.fullOutput != null) { onInspectStep(step) }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
              val tint = when (step.status) {
                StepStatus.SUCCESS -> MailAiPalette.MintBadge
                StepStatus.FAILED, StepStatus.REJECTED -> MaterialTheme.colorScheme.error
                StepStatus.AWAITING_APPROVAL -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.primary
              }
              Icon(
                imageVector = if (step.status == StepStatus.FAILED) Icons.Outlined.ErrorOutline else Icons.Outlined.CheckCircle,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(14.dp),
              )
              Spacer(Modifier.width(8.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(step.title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (step.outputPreview.isNotBlank()) {
                  Text(step.outputPreview, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun CitationPills(
  citations: List<EmailCitation>,
  onOpenThread: (String, String) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (citations.isEmpty()) return
  Row(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState()),
  ) {
    citations.forEach { c ->
      Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        onClick = { onOpenThread(c.accountId, c.threadId) },
        modifier = Modifier.testTag("citation_pill_${c.threadId}"),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
          Icon(Icons.Outlined.MailOutline, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
          Spacer(Modifier.width(6.dp))
          Text(
            text = "${c.senderName.take(14)}: ${c.subject.take(22)}",
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
          )
        }
      }
    }
  }
}

@Composable
fun PendingApprovalCard(
  action: PendingAction,
  status: InlineDraftStatus = InlineDraftStatus(),
  editState: InlineDraftEditState? = null,
  onEditStateChange: ((InlineDraftEditState) -> Unit)? = null,
  senderSuggestions: List<String> = emptyList(),
  onQuerySenders: ((String) -> Unit)? = null,
  accountSignature: String = "",
  onAiRewrite: (suspend (String, String, String) -> Result<String>)? = null,
  onApprove: (overridePayloadJson: String?) -> Unit,
  onDeny: (String) -> Unit,
  onOpenCompose: ((to: String, subject: String, body: String) -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  if (action.toolName == "send_email") {
    val parsed = remember(action.payloadJson) { parseSendEmailPayload(action.payloadJson) }
    InlineDraftComposerCard(
      keyId = action.id,
      headerLabel = "Xác nhận gửi email",
      initialTo = parsed.to,
      initialSubject = parsed.subject,
      initialBody = parsed.body,
      status = status,
      isApprovalMode = true,
      editState = editState,
      onEditStateChange = onEditStateChange,
      senderSuggestions = senderSuggestions,
      onQuerySenders = onQuerySenders,
      accountSignature = accountSignature,
      onAiRewrite = onAiRewrite,
      onSend = { to, subject, body ->
        onApprove(buildSendEmailPayloadJson(to, "", "", subject, body, emptyList(), parsed.replyToThreadId))
      },
      onSendWithExtras = { to, cc, bcc, subject, body, attachments ->
        onApprove(buildSendEmailPayloadJson(to, cc, bcc, subject, body, attachments, parsed.replyToThreadId))
      },
      onCancelApproval = onDeny,
      onOpenCompose = onOpenCompose,
      modifier = modifier,
    )
    return
  }

  if (action.toolName == "ask_user") {
    val parsedAsk = remember(action.payloadJson) { parseAskUserPayload(action.payloadJson, action.title) }
    var customAnswer by remember(action.id) { mutableStateOf("") }
    Surface(
      shape = MailAiChatShapes.RichCard,
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
      tonalElevation = 2.dp,
      modifier = modifier.fillMaxWidth().testTag("ask_user_card_${action.id}"),
    ) {
      Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            parsedAsk.question,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
          )
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
          ) {
            Text(
              "Chọn 1 mục",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
          }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          parsedAsk.options.forEachIndexed { idx, opt ->
            OutlinedButton(
              onClick = { onApprove(buildAskUserPayloadJson(parsedAsk.question, opt)) },
              enabled = !status.isBusy,
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("ask_user_opt_${action.id}_$idx"),
            ) {
              Text(opt, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth())
            }
          }
        }
        if (parsedAsk.allowCustom) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedTextField(
              value = customAnswer,
              onValueChange = { customAnswer = it },
              placeholder = { Text("Hoặc nhập câu trả lời khác…") },
              singleLine = true,
              modifier = Modifier.weight(1f).testTag("ask_user_custom_input_${action.id}"),
            )
            Button(
              onClick = { onApprove(buildAskUserPayloadJson(parsedAsk.question, customAnswer.trim())) },
              enabled = !status.isBusy && customAnswer.isNotBlank(),
              modifier = Modifier.heightIn(min = 48.dp).testTag("ask_user_custom_send_${action.id}"),
            ) {
              Text("Gửi")
            }
          }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
          TextButton(
            onClick = { onDeny("") },
            enabled = !status.isBusy,
            modifier = Modifier.heightIn(min = 48.dp).testTag("ask_user_skip_${action.id}"),
          ) {
            Text("Bỏ qua")
          }
        }
      }
    }
    return
  }

  var denyMode by remember { mutableStateOf(false) }
  var denyNote by remember { mutableStateOf("") }

  Surface(
    shape = MailAiChatShapes.RichCard,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
    tonalElevation = 2.dp,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          action.title,
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.weight(1f),
        )
        ActionImpactBadge(action.tier, action.toolName)
      }
      Text(action.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      if (denyMode) {
        OutlinedTextField(
          value = denyNote,
          onValueChange = { denyNote = it },
          label = { Text("Lý do từ chối (tùy chọn)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = { onApprove(null) },
          enabled = !status.isBusy,
          colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
          modifier = Modifier.weight(1f).testTag("approve_action_${action.id}"),
        ) { Text("Xác nhận") }
        OutlinedButton(
          onClick = { if (denyMode) onDeny(denyNote) else denyMode = true },
          enabled = !status.isBusy,
          modifier = Modifier.weight(1f).testTag("deny_action_${action.id}"),
        ) { Text(if (denyMode) "Gửi từ chối" else "Hủy") }
      }
    }
  }
}

@Composable
fun ArtifactCard(
  artifact: AiArtifact,
  status: InlineDraftStatus = InlineDraftStatus(),
  editState: InlineDraftEditState? = null,
  onEditStateChange: ((InlineDraftEditState) -> Unit)? = null,
  senderSuggestions: List<String> = emptyList(),
  onQuerySenders: ((String) -> Unit)? = null,
  accountSignature: String = "",
  replyContextSubject: String? = null,
  onAiRewrite: (suspend (String, String, String) -> Result<String>)? = null,
  onOpenCompose: (to: String, subject: String, body: String) -> Unit,
  onSaveDraft: (to: String, cc: String, bcc: String, subject: String, body: String, attachments: List<String>) -> Unit = { _, _, _, _, _, _ -> },
  onSendDraft: (to: String, cc: String, bcc: String, subject: String, body: String, attachments: List<String>) -> Unit = { _, _, _, _, _, _ -> },
  onOpenSentThread: (() -> Unit)? = null,
  onAttachToCompose: ((fileUri: String, fileName: String) -> Unit)? = null,
  onOpenThread: ((String) -> Unit)? = null,
  onNotify: (String) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  when (artifact.kind) {
    "draft" -> {
      InlineDraftComposerCard(
        keyId = artifact.id,
        headerLabel = "Bản nháp email",
        initialTo = artifact.toEmail.orEmpty(),
        initialSubject = artifact.subject.orEmpty(),
        initialBody = artifact.content,
        isSent = artifact.isSent,
        sentAtMs = artifact.sentAtMs,
        status = status,
        replyContextSubject = replyContextSubject,
        accountSignature = accountSignature,
        editState = editState,
        onEditStateChange = onEditStateChange,
        senderSuggestions = senderSuggestions,
        onQuerySenders = onQuerySenders,
        onAiRewrite = onAiRewrite,
        onSend = { to, subj, body -> onSendDraft(to, "", "", subj, body, emptyList()) },
        onSendWithExtras = onSendDraft,
        onSaveDraft = { to, subj, body -> onSaveDraft(to, "", "", subj, body, emptyList()) },
        onSaveDraftWithExtras = onSaveDraft,
        onOpenCompose = onOpenCompose,
        onOpenSentThread = onOpenSentThread,
        modifier = modifier,
      )
      return
    }
    "file" -> {
      FileArtifactCard(
        artifact = artifact,
        onAttachToCompose = onAttachToCompose,
        onNotify = onNotify,
        modifier = modifier,
      )
      return
    }
    "chart" -> {
      ChartArtifactCard(artifact = artifact, modifier = modifier)
      return
    }
    "calendar" -> {
      CalendarArtifactCard(artifact = artifact, onNotify = onNotify, modifier = modifier)
      return
    }
    "triage" -> {
      TriageDeckArtifactCard(
        artifact = artifact,
        onOpenThread = { tid -> onOpenThread?.invoke(tid) },
        onOpenCompose = onOpenCompose,
        modifier = modifier,
      )
      return
    }
  }

  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceVariant,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Description, contentDescription = null, tint = MailAiPalette.MintBadge, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(artifact.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      Text(artifact.content.take(260), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

private data class SendEmailPayload(
  val to: String,
  val subject: String,
  val body: String,
  val replyToThreadId: String?,
)

private val payloadJsonCodec = Json { ignoreUnknownKeys = true }

private fun parseSendEmailPayload(raw: String): SendEmailPayload {
  val obj = runCatching { payloadJsonCodec.parseToJsonElement(raw).jsonObject }.getOrNull()
  return SendEmailPayload(
    to = obj?.get("to")?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }.orEmpty(),
    subject = obj?.get("subject")?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }.orEmpty(),
    body = obj?.get("body")?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }.orEmpty(),
    replyToThreadId = obj?.get("replyToThreadId")?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" || it.isBlank() },
  )
}

private fun buildSendEmailPayloadJson(
  to: String,
  cc: String,
  bcc: String,
  subject: String,
  body: String,
  attachmentUris: List<String>,
  replyToThreadId: String?,
): String = buildJsonObject {
  put("to", JsonPrimitive(to))
  if (cc.isNotBlank()) put("cc", JsonPrimitive(cc))
  if (bcc.isNotBlank()) put("bcc", JsonPrimitive(bcc))
  put("subject", JsonPrimitive(subject))
  put("body", JsonPrimitive(body))
  if (attachmentUris.isNotEmpty()) {
    put("attachmentUris", buildJsonArray { attachmentUris.forEach { add(JsonPrimitive(it)) } })
  }
  if (!replyToThreadId.isNullOrBlank()) {
    put("replyToThreadId", JsonPrimitive(replyToThreadId))
  }
}.toString()

private data class AskUserPayload(
  val question: String,
  val options: List<String>,
  val allowCustom: Boolean,
)

private fun parseAskUserPayload(raw: String, fallbackQuestion: String): AskUserPayload {
  val obj = runCatching { payloadJsonCodec.parseToJsonElement(raw).jsonObject }.getOrNull()
  val q = obj?.get("question")?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" || it.isBlank() }
    ?: fallbackQuestion
  val opts = runCatching {
    obj?.get("options")?.jsonArray?.mapNotNull {
      it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() && s != "null" }
    }
  }.getOrNull().orEmpty()
  val allowCustom = obj?.get("allowCustom")?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: true
  return AskUserPayload(q, opts, allowCustom)
}

private fun buildAskUserPayloadJson(question: String, selected: String): String = buildJsonObject {
  put("question", JsonPrimitive(question))
  put("selected", JsonPrimitive(selected))
}.toString()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SideQuestionSheet(
  entries: List<SideQuestionEntry>,
  onAsk: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var q by remember { mutableStateOf("") }
  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Hỏi nhanh (/btw)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = "Đóng") }
      }
      Text(
        "Câu hỏi phụ không được lưu vào lịch sử hội thoại chính.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      entries.forEach { e ->
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Q: ${e.question}", style = MaterialTheme.typography.labelMedium)
            val errText = e.error
            if (e.isLoading) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
            else if (errText != null) Text(errText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            else Text(e.answer, style = MaterialTheme.typography.bodySmall)
          }
        }
      }
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = q,
          onValueChange = { q = it },
          placeholder = { Text("Hỏi nhanh một ý…") },
          singleLine = true,
          modifier = Modifier.weight(1f),
        )
        Button(onClick = { if (q.isNotBlank()) { onAsk(q); q = "" } }) { Text("Hỏi") }
      }
      Spacer(Modifier.height(16.dp))
    }
  }
}
