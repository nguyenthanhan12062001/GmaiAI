package com.nexo.mailai.feature.assistant.impl

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Stop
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.PromptTemplate

data class SlashCommandItem(
  val command: String,
  val title: String,
  val subtitle: String,
  val insertText: String = "",
  val template: PromptTemplate? = null,
)

object ChatSlashCommands {
  val builtIns: List<SlashCommandItem> = listOf(
    SlashCommandItem("/btw", "Hỏi nhanh (/btw)", "Hỏi phụ không làm rối hội thoại chính", "/btw "),
    SlashCommandItem("/summary", "Tóm tắt hộp thư", "Tóm tắt các email chưa đọc quan trọng hôm nay", "Tóm tắt các email chưa đọc quan trọng nhất hôm nay theo 4 nhóm: Gấp, Công việc, Hóa đơn, Bản tin."),
    SlashCommandItem("/draft", "Soạn bản nháp", "Nhờ AI viết bản nháp email mới", "Soạn bản nháp email "),
    SlashCommandItem("/todo", "Lập checklist", "Tạo danh sách việc cần làm theo bước", "Bóc tách các việc cần làm thành checklist bằng todo_write: "),
    SlashCommandItem("/remind", "Đặt lời nhắc", "Tạo thông báo nhắc việc từ nội dung này", "Đặt lời nhắc: "),
    SlashCommandItem("/search", "Tìm trên web", "Tra cứu thông tin mới từ internet", "Tìm kiếm thông tin mới nhất trên web về: "),
    SlashCommandItem("/compact", "Nén hội thoại", "Tóm tắt lịch sử để tiết kiệm token"),
    SlashCommandItem("/incognito", "Bật ẩn danh", "Tạo phiên trò chuyện chỉ lưu RAM"),
  )

  fun matchSlash(input: String, savedTemplates: List<PromptTemplate>): List<SlashCommandItem> {
    val trimmed = input.trimStart()
    if (!trimmed.startsWith("/") || trimmed.contains(' ')) return emptyList()
    val query = trimmed.lowercase()
    val custom = savedTemplates.map { t ->
      SlashCommandItem(
        command = "/${t.title.lowercase().replace(Regex("[^a-z0-9]+"), "_").take(18)}",
        title = t.title,
        subtitle = t.content.take(56),
        insertText = t.content,
        template = t,
      )
    }
    val all = builtIns + custom
    return if (query == "/") all else all.filter {
      it.command.lowercase().contains(query) || it.title.lowercase().contains(query)
    }
  }

  /** Returns active `@query` token at the end of [input], or null if not typing an @-mention. */
  fun activeMentionQuery(input: String): String? {
    val idx = input.lastIndexOf('@')
    if (idx < 0) return null
    if (idx > 0 && !input[idx - 1].isWhitespace()) return null
    val after = input.substring(idx + 1)
    if (after.contains('\n') || after.length > 32) return null
    return after
  }

  fun replaceActiveMention(input: String, replacement: String): String {
    val idx = input.lastIndexOf('@')
    if (idx < 0) return input
    return input.substring(0, idx) + replacement
  }
}

@Composable
fun SlashAndMentionPopup(
  composerText: String,
  promptTemplates: List<PromptTemplate>,
  recentThreads: List<Pair<String, String>>,
  labels: List<String>,
  onSelectSlash: (SlashCommandItem) -> Unit,
  onAttachThread: (threadId: String, subject: String) -> Unit,
  onSelectLabel: (label: String) -> Unit,
  onOpenPromptsManager: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val slashMatches = remember(composerText, promptTemplates) {
    ChatSlashCommands.matchSlash(composerText, promptTemplates)
  }
  val mentionQuery = remember(composerText) { ChatSlashCommands.activeMentionQuery(composerText) }

  if (slashMatches.isNotEmpty()) {
    Surface(
      shape = MailAiChatShapes.RichCard,
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
      tonalElevation = 3.dp,
      modifier = modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 4.dp)
        .testTag("slash_command_popup"),
    ) {
      Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
          Text("Lệnh nhanh & Prompt mẫu", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
          TextButton(onClick = onOpenPromptsManager) {
            Text("Quản lý mẫu", style = MaterialTheme.typography.labelSmall)
          }
        }
        LazyColumn(modifier = Modifier.heightIn(max = 210.dp)) {
          items(slashMatches.take(8), key = { "${it.command}:${it.template?.id ?: it.title}" }) { item ->
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier
                .fillMaxWidth()
                .clickable { onSelectSlash(item) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
              Icon(
                imageVector = if (item.template != null) Icons.Outlined.Bookmarks else Icons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
              )
              Spacer(Modifier.width(10.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "${item.command} · ${item.title}",
                  style = MaterialTheme.typography.labelLarge,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = item.subtitle,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }
    }
    return
  }

  if (mentionQuery != null) {
    val q = mentionQuery.lowercase()
    val matchedLabels = labels.filter { q.isBlank() || it.lowercase().contains(q) }.take(3)
    val matchedThreads = recentThreads.filter { q.isBlank() || it.second.lowercase().contains(q) }.take(4)
    if (matchedLabels.isEmpty() && matchedThreads.isEmpty()) return

    Surface(
      shape = MailAiChatShapes.RichCard,
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
      tonalElevation = 3.dp,
      modifier = modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 4.dp)
        .testTag("mention_popup"),
    ) {
      Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Text(
          "Đính kèm nhanh ngữ cảnh (@)",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        LazyColumn(modifier = Modifier.heightIn(max = 180.dp)) {
          items(matchedLabels, key = { "lbl_$it" }) { lbl ->
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier
                .fillMaxWidth()
                .clickable { onSelectLabel(lbl) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
              Icon(Icons.Outlined.Label, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
              Spacer(Modifier.width(10.dp))
              Text("Nhãn: $lbl", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
          items(matchedThreads, key = { "thr_${it.first}" }) { (tid, subj) ->
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier
                .fillMaxWidth()
                .clickable { onAttachThread(tid, subj) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
              Icon(Icons.Outlined.MailOutline, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
              Spacer(Modifier.width(10.dp))
              Text(subj.ifBlank { "(Không tiêu đề)" }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      }
    }
  }
}

@Composable
fun InChatSearchBar(
  query: String,
  matchCount: Int,
  activeMatchIndex: Int,
  onQueryChange: (String) -> Unit,
  onPrev: () -> Unit,
  onNext: () -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    shape = MailAiChatShapes.CompactStrip,
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 4.dp)
      .testTag("in_chat_search_bar"),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp),
    ) {
      Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
      Spacer(Modifier.width(6.dp))
      androidx.compose.foundation.text.BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
        modifier = Modifier.weight(1f).padding(vertical = 12.dp).testTag("in_chat_search_input"),
        decorationBox = { inner ->
          if (query.isEmpty()) {
            Text("Tìm trong cuộc trò chuyện…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          inner()
        },
      )
      if (query.isNotBlank()) {
        Text(
          text = if (matchCount == 0) "0/0" else "${activeMatchIndex + 1}/$matchCount",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 4.dp),
        )
      }
      IconButton(onClick = onPrev, enabled = matchCount > 0) {
        Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "Kết quả trước", modifier = Modifier.size(18.dp))
      }
      IconButton(onClick = onNext, enabled = matchCount > 0) {
        Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Kết quả sau", modifier = Modifier.size(18.dp))
      }
      IconButton(onClick = onClose) {
        Icon(Icons.Outlined.Close, contentDescription = "Đóng tìm kiếm", modifier = Modifier.size(18.dp))
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectTextBottomSheet(
  rawText: String,
  onCopyPlain: (String) -> Unit,
  onQuoteAsk: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val plain = remember(rawText) { MailSafetyRules.stripMarkdownForPlainText(rawText) }
  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Chọn & sao chép văn bản", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = "Đóng") }
      }
      Surface(
        shape = MailAiChatShapes.RichCard,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 320.dp),
      ) {
        SelectionContainer {
          Text(
            text = plain,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(14.dp),
          )
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Button(
          onClick = { onCopyPlain(plain); onDismiss() },
          modifier = Modifier.weight(1f),
        ) {
          Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Chép thuần")
        }
        Button(
          onClick = { onQuoteAsk(plain.take(260)); onDismiss() },
          modifier = Modifier.weight(1f),
        ) {
          Icon(Icons.Outlined.FormatQuote, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Trích dẫn hỏi")
        }
      }
      Spacer(Modifier.height(16.dp))
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptLibraryBottomSheet(
  templates: List<PromptTemplate>,
  onUse: (PromptTemplate) -> Unit,
  onSave: (id: String?, title: String, content: String) -> Unit,
  onDelete: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var editing by remember { mutableStateOf<PromptTemplate?>(null) }
  var showEditor by remember { mutableStateOf(false) }
  var draftTitle by remember { mutableStateOf("") }
  var draftContent by remember { mutableStateOf("") }

  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Outlined.Bookmarks, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text("Thư viện Prompt mẫu", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        IconButton(
          onClick = {
            editing = null
            draftTitle = ""
            draftContent = ""
            showEditor = true
          },
          modifier = Modifier.testTag("prompt_library_add_button"),
        ) {
          Icon(Icons.Outlined.Add, contentDescription = "Thêm prompt mẫu")
        }
        IconButton(onClick = onDismiss) {
          Icon(Icons.Outlined.Close, contentDescription = "Đóng")
        }
      }

      if (templates.isEmpty()) {
        Text(
          "Chưa có prompt mẫu nào. Bấm dấu + để lưu câu lệnh thường dùng (có thể gọi nhanh bằng dấu / trong ô nhập).",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(vertical = 12.dp),
        )
      } else {
        LazyColumn(modifier = Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          items(templates, key = { it.id }) { tpl ->
            Surface(
              shape = MailAiChatShapes.RichCard,
              color = MaterialTheme.colorScheme.surfaceContainerLow,
              onClick = { onUse(tpl); onDismiss() },
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(tpl.title, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                  Spacer(Modifier.height(2.dp))
                  Text(tpl.content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = {
                  editing = tpl
                  draftTitle = tpl.title
                  draftContent = tpl.content
                  showEditor = true
                }) {
                  Icon(Icons.Outlined.Edit, contentDescription = "Sửa mẫu", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { onDelete(tpl.id) }) {
                  Icon(Icons.Outlined.Delete, contentDescription = "Xóa mẫu", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                }
              }
            }
          }
        }
      }
      Spacer(Modifier.height(16.dp))
    }
  }

  if (showEditor) {
    AlertDialog(
      onDismissRequest = { showEditor = false },
      title = { Text(if (editing == null) "Thêm prompt mẫu" else "Sửa prompt mẫu") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = draftTitle,
            onValueChange = { draftTitle = it },
            label = { Text("Tên ngắn") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = draftContent,
            onValueChange = { draftContent = it },
            label = { Text("Nội dung câu lệnh") },
            minLines = 3,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            if (draftTitle.isNotBlank() && draftContent.isNotBlank()) {
              onSave(editing?.id, draftTitle, draftContent)
              showEditor = false
            }
          },
        ) { Text("Lưu") }
      },
      dismissButton = {
        TextButton(onClick = { showEditor = false }) { Text("Hủy") }
      },
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JumpTimelineBottomSheet(
  userMessages: List<ChatMessage>,
  onJump: (messageId: String) -> Unit,
  onDismiss: () -> Unit,
) {
  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Mục lục câu hỏi (${userMessages.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = "Đóng") }
      }
      LazyColumn(modifier = Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(userMessages, key = { it.id }) { msg ->
          Surface(
            shape = MailAiChatShapes.Callout,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            onClick = { onJump(msg.id); onDismiss() },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = msg.content.replace("\n", " ").take(120),
              style = MaterialTheme.typography.bodySmall,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.padding(12.dp),
            )
          }
        }
      }
      Spacer(Modifier.height(16.dp))
    }
  }
}

@Composable
fun HandsFreeVoiceStrip(
  statusLabel: String,
  onStop: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = MailAiChatShapes.CompactStrip,
    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 14.dp, vertical = 4.dp)
      .testTag("hands_free_voice_strip"),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    ) {
      Icon(Icons.Outlined.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(16.dp))
      Spacer(Modifier.width(8.dp))
      Text(
        text = statusLabel,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.weight(1f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      IconButton(onClick = onStop) {
        Icon(Icons.Outlined.Stop, contentDescription = "Dừng chế độ thoại", tint = MaterialTheme.colorScheme.onPrimaryContainer)
      }
    }
  }
}
