package com.nexo.mailai.feature.settings.impl

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.MonoFontFamily
import com.nexo.mailai.core.model.EmailTemplate
import com.nexo.mailai.core.model.LocalRule
import com.nexo.mailai.core.model.LocalRuleAction

@Composable
internal fun TemplatesSummaryBlock(
  templates: List<EmailTemplate>,
  highlighted: Boolean,
  onUpsertTemplate: (name: String, body: String, shortcut: String) -> Unit,
  onDeleteTemplate: (String) -> Unit,
) {
  var showSheet by remember { mutableStateOf(false) }

  SettingsItemBlock(
    highlighted = highlighted,
    title = "Mẫu email nhanh",
    subtitle = if (templates.isEmpty()) "Chưa có mẫu riêng" else "${templates.size} mẫu sẵn sàng chèn nhanh khi soạn thư",
  ) {
    if (templates.isNotEmpty()) {
      templates.take(2).forEach { tpl ->
        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(tpl.name, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (tpl.shortcut.isNotBlank()) {
              Spacer(Modifier.width(8.dp))
              Text("/${tpl.shortcut}", style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily), color = MaterialTheme.colorScheme.primary)
            }
          }
        }
      }
    }
    SettingsSummarySheetAction(
      buttonLabel = "Quản lý mẫu email (${templates.size})",
      icon = Icons.Rounded.Description,
      testTag = "templates_open_sheet_button",
      onClick = { showSheet = true },
    )
  }

  if (showSheet) {
    TemplatesManagerBottomSheet(templates, { showSheet = false }, onUpsertTemplate, onDeleteTemplate)
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TemplatesManagerBottomSheet(
  templates: List<EmailTemplate>,
  onDismiss: () -> Unit,
  onUpsertTemplate: (name: String, body: String, shortcut: String) -> Unit,
  onDeleteTemplate: (String) -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var showAddDialog by remember { mutableStateOf(false) }

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
    Column(
      modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Mẫu email nhanh", style = MaterialTheme.typography.titleLarge)
          Text("${templates.size} mẫu đang lưu cục bộ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = "Đóng") }
      }
      OutlinedButton(onClick = { showAddDialog = true }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("Thêm mẫu email mới")
      }
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
      if (templates.isEmpty()) {
        Text("Chưa có mẫu riêng. Bạn có thể tạo mẫu để chèn nhanh khi trả lời hoặc soạn thư.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 20.dp))
      } else {
        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          items(templates, key = { it.id }) { t ->
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
              Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(t.name, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                    if (t.shortcut.isNotBlank()) {
                      Text("/${t.shortcut}", style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily), color = MaterialTheme.colorScheme.primary)
                    }
                  }
                  Text(t.body.take(100), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { onDeleteTemplate(t.id) }) {
                  Icon(Icons.Filled.DeleteOutline, contentDescription = "Xóa mẫu", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                }
              }
            }
          }
        }
      }
    }
  }

  if (showAddDialog) {
    var name by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var shortcut by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { showAddDialog = false },
      title = { Text("Thêm mẫu email") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Tên mẫu") }, singleLine = true)
          OutlinedTextField(value = shortcut, onValueChange = { shortcut = it }, label = { Text("Phím tắt (tùy chọn)") }, singleLine = true)
          OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Nội dung mẫu") }, minLines = 3)
        }
      },
      confirmButton = {
        TextButton(onClick = {
          if (name.isNotBlank() && body.isNotBlank()) onUpsertTemplate(name, body, shortcut)
          showAddDialog = false
        }) { Text("Lưu") }
      },
      dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("Hủy") } },
    )
  }
}

@Composable
internal fun RulesSummaryBlock(
  rules: List<LocalRule>,
  highlighted: Boolean,
  onUpsertRule: (name: String, fromContains: String, subjectContains: String, action: LocalRuleAction, labelId: String?) -> Unit,
  onToggleRule: (String, Boolean) -> Unit,
  onDeleteRule: (String) -> Unit,
) {
  var showSheet by remember { mutableStateOf(false) }
  val enabledCount = remember(rules) { rules.count { it.enabled } }

  SettingsItemBlock(
    highlighted = highlighted,
    title = "Quy tắc lọc cục bộ",
    subtitle = if (rules.isEmpty()) "Chưa có quy tắc nào" else "$enabledCount/${rules.size} quy tắc đang bật · chạy sau mỗi lần đồng bộ",
  ) {
    if (rules.isNotEmpty()) {
      rules.take(2).forEach { r ->
        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(r.name, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(
              text = if (r.enabled) r.action.labelVi else "Đang tắt",
              style = MaterialTheme.typography.labelSmall,
              color = if (r.enabled) MailAiPalette.MintBadge else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
    SettingsSummarySheetAction(
      buttonLabel = "Quản lý quy tắc (${rules.size})",
      icon = Icons.Rounded.FilterAlt,
      testTag = "rules_open_sheet_button",
      onClick = { showSheet = true },
    )
  }

  if (showSheet) {
    RulesManagerBottomSheet(rules, { showSheet = false }, onUpsertRule, onToggleRule, onDeleteRule)
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RulesManagerBottomSheet(
  rules: List<LocalRule>,
  onDismiss: () -> Unit,
  onUpsertRule: (name: String, fromContains: String, subjectContains: String, action: LocalRuleAction, labelId: String?) -> Unit,
  onToggleRule: (String, Boolean) -> Unit,
  onDeleteRule: (String) -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var showAddDialog by remember { mutableStateOf(false) }

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
    Column(
      modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Quy tắc lọc thư tự động", style = MaterialTheme.typography.titleLarge)
          Text("${rules.count { it.enabled }}/${rules.size} quy tắc đang bật", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = "Đóng") }
      }
      OutlinedButton(onClick = { showAddDialog = true }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("Thêm quy tắc lọc mới")
      }
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
      if (rules.isEmpty()) {
        Text("Chưa có quy tắc nào. Quy tắc chạy cục bộ ngay sau mỗi lần đồng bộ hộp thư.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 20.dp))
      } else {
        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          items(rules, key = { it.id }) { r ->
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
              Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Text(r.name, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                  val cond = listOfNotNull(
                    r.fromContains.takeIf { it.isNotBlank() }?.let { "Từ: $it" },
                    r.subjectContains.takeIf { it.isNotBlank() }?.let { "Tiêu đề: $it" },
                  ).joinToString(" · ")
                  Text("$cond → ${r.action.labelVi}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = r.enabled, onCheckedChange = { onToggleRule(r.id, it) })
                IconButton(onClick = { onDeleteRule(r.id) }) {
                  Icon(Icons.Filled.DeleteOutline, contentDescription = "Xóa quy tắc", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                }
              }
            }
          }
        }
      }
    }
  }

  if (showAddDialog) {
    var name by remember { mutableStateOf("") }
    var fromCond by remember { mutableStateOf("") }
    var subjCond by remember { mutableStateOf("") }
    var labelId by remember { mutableStateOf("") }
    var action by remember { mutableStateOf(LocalRuleAction.MARK_READ) }
    AlertDialog(
      onDismissRequest = { showAddDialog = false },
      title = { Text("Thêm quy tắc lọc") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Tên quy tắc") }, singleLine = true)
          OutlinedTextField(value = fromCond, onValueChange = { fromCond = it }, label = { Text("Người gửi chứa") }, singleLine = true)
          OutlinedTextField(value = subjCond, onValueChange = { subjCond = it }, label = { Text("Tiêu đề chứa") }, singleLine = true)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            LocalRuleAction.entries.forEach { act ->
              FilterChip(selected = action == act, onClick = { action = act }, label = { Text(act.labelVi, style = MaterialTheme.typography.labelSmall) })
            }
          }
          if (action == LocalRuleAction.APPLY_LABEL) {
            OutlinedTextField(value = labelId, onValueChange = { labelId = it }, label = { Text("ID nhãn Gmail") }, singleLine = true)
          }
        }
      },
      confirmButton = {
        TextButton(onClick = {
          if (name.isNotBlank() && (fromCond.isNotBlank() || subjCond.isNotBlank())) {
            onUpsertRule(name, fromCond, subjCond, action, labelId.takeIf { it.isNotBlank() })
          }
          showAddDialog = false
        }) { Text("Tạo") }
      },
      dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("Hủy") } },
    )
  }
}
