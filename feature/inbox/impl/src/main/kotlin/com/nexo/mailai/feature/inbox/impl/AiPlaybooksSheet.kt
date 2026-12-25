package com.nexo.mailai.feature.inbox.impl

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Feature 2: Natural-language AI Mail Playbooks compiled into LocalRule entities. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiPlaybooksSheet(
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
        .heightIn(max = 600.dp)
        .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("AI Mail Playbooks", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = { onEvent(InboxAiHubEvent.CloseSheet) }) {
          Icon(Icons.Outlined.Close, contentDescription = "Đóng")
        }
      }
      Text(
        "Mô tả quy tắc bằng tiếng Việt tự nhiên (VD: \"Email hóa đơn Grab thì gắn sao và đánh dấu quan trọng\" hoặc \"Thư từ Shopee tự lưu trữ\").",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      OutlinedTextField(
        value = state.playbookInput,
        onValueChange = { onEvent(InboxAiHubEvent.UpdatePlaybookInput(it)) },
        label = { Text("Mô tả quy tắc tự động") },
        minLines = 2,
        maxLines = 3,
        modifier = Modifier.fillMaxWidth().testTag("playbook_input"),
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Button(
          onClick = { onEvent(InboxAiHubEvent.CompilePlaybook) },
          enabled = !state.isCompilingPlaybook && state.playbookInput.isNotBlank(),
          modifier = Modifier.weight(1f).testTag("playbook_compile_button"),
        ) {
          if (state.isCompilingPlaybook) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
          } else {
            Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
          }
          Spacer(Modifier.width(6.dp))
          Text(if (state.isCompilingPlaybook) "Đang phân tích…" else "Tạo quy tắc AI")
        }
      }
      state.playbookError?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
      }

      state.playbookDraft?.let { draft ->
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
          modifier = Modifier.fillMaxWidth().testTag("playbook_draft_card"),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(draft.name, style = MaterialTheme.typography.titleSmall)
            Text(draft.explanation, style = MaterialTheme.typography.bodySmall)
            if (draft.fromContains.isNotBlank()) Text("Người gửi chứa: ${draft.fromContains}", style = MaterialTheme.typography.labelSmall)
            if (draft.subjectContains.isNotBlank()) Text("Tiêu đề chứa: ${draft.subjectContains}", style = MaterialTheme.typography.labelSmall)
            Text("Hành động: ${draft.action.labelVi}${if (draft.labelName.isNotBlank()) " (${draft.labelName})" else ""}", style = MaterialTheme.typography.labelSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
              OutlinedButton(
                onClick = { onEvent(InboxAiHubEvent.SavePlaybookDraft) },
                enabled = !state.isRunningPlaybook,
                modifier = Modifier.weight(1f).testTag("playbook_save_button"),
              ) { Text("Lưu quy tắc") }
              Button(
                onClick = { onEvent(InboxAiHubEvent.RunPlaybookDraftNow) },
                enabled = !state.isRunningPlaybook,
                modifier = Modifier.weight(1f).testTag("playbook_run_now_button"),
              ) { Text(if (state.isRunningPlaybook) "Đang chạy…" else "Lưu & chạy ngay") }
            }
          }
        }
      }

      if (state.rules.isNotEmpty()) {
        HorizontalDivider()
        Text("Quy tắc đang lưu (${state.rules.size})", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(modifier = Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          items(state.rules, key = { it.id }) { rule ->
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
              Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(rule.name, style = MaterialTheme.typography.bodyMedium)
                  Text(
                    buildString {
                      append(rule.action.labelVi)
                      if (rule.fromContains.isNotBlank()) append(" · từ: ${rule.fromContains}")
                      if (rule.subjectContains.isNotBlank()) append(" · tiêu đề: ${rule.subjectContains}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Switch(checked = rule.enabled, onCheckedChange = { onEvent(InboxAiHubEvent.ToggleRule(rule.id, it)) })
                IconButton(onClick = { onEvent(InboxAiHubEvent.DeleteRule(rule.id)) }) {
                  Icon(Icons.Outlined.DeleteOutline, contentDescription = "Xóa quy tắc", tint = MaterialTheme.colorScheme.error)
                }
              }
            }
          }
        }
      }
      Spacer(Modifier.height(12.dp))
    }
  }
}
