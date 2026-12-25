package com.nexo.mailai.feature.compose.impl

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.model.ComposeDraft

@Composable
internal fun ComposeDialogsHost(
  accountId: String,
  replyToThreadId: String?,
  subject: String,
  body: String,
  state: ComposeUiState,
  showAiSheet: Boolean,
  onDismissAiSheet: () -> Unit,
  aiTone: String,
  aiLength: String,
  onSelectTone: (String) -> Unit,
  onSelectLength: (String) -> Unit,
  canUndo: Boolean,
  canRedo: Boolean,
  onUndo: () -> Unit,
  onRedo: () -> Unit,
  onSetBodyWithUndo: (String, Boolean) -> Unit,
  showScheduleDialog: Boolean,
  onDismissScheduleDialog: () -> Unit,
  showTemplatePicker: Boolean,
  onDismissTemplatePicker: () -> Unit,
  showSaveTemplateDialog: Boolean,
  onDismissSaveTemplateDialog: () -> Unit,
  preSendWarning: String?,
  onDismissPreSendWarning: () -> Unit,
  showExitDialog: Boolean,
  onDismissExitDialog: () -> Unit,
  buildDraft: () -> ComposeDraft,
  viewModel: ComposeViewModel,
  onBack: () -> Unit,
  onSent: () -> Unit,
) {
  if (showAiSheet) {
    AiCoWriterBottomSheet(
      isAssisting = state.isAssisting,
      hasExistingBody = body.isNotBlank(),
      isReplying = !replyToThreadId.isNullOrBlank(),
      previewText = state.aiPreviewText,
      errorMessage = state.aiErrorMessage,
      selectedTone = aiTone,
      selectedLength = aiLength,
      onSelectTone = onSelectTone,
      onSelectLength = onSelectLength,
      canUndo = canUndo,
      canRedo = canRedo,
      onUndo = onUndo,
      onRedo = onRedo,
      onRunPrompt = { inst ->
        viewModel.runAiCoWriter(accountId, replyToThreadId, inst, subject, body)
      },
      onCancelAssist = viewModel::cancelAiCoWriter,
      onPreviewChange = viewModel::updateAiPreview,
      onClearError = viewModel::clearAiError,
      onApplyReplace = { text ->
        onSetBodyWithUndo(text, true)
        viewModel.clearAiPreview()
        onDismissAiSheet()
      },
      onApplyAppend = { text ->
        onSetBodyWithUndo(if (body.isBlank()) text else "${body.trimEnd()}\n\n$text", true)
        viewModel.clearAiPreview()
        onDismissAiSheet()
      },
      onDismiss = {
        viewModel.clearAiPreview()
        onDismissAiSheet()
      },
    )
  }

  if (showScheduleDialog) {
    ScheduleSendDialog(
      onSchedule = { ts ->
        onDismissScheduleDialog()
        viewModel.scheduleSend(buildDraft(), ts, onSent)
      },
      onDismiss = onDismissScheduleDialog,
    )
  }

  if (showTemplatePicker) {
    AlertDialog(
      onDismissRequest = onDismissTemplatePicker,
      title = { Text("Chèn mẫu email") },
      text = {
        if (state.templates.isEmpty()) {
          Text("Chưa có mẫu nào. Bạn có thể tạo mẫu trong Cài đặt hoặc chọn \"Lưu làm mẫu\".", style = MaterialTheme.typography.bodySmall)
        } else {
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            state.templates.forEach { tpl ->
              Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().clickable {
                  onSetBodyWithUndo(if (body.isBlank()) tpl.body else "${body.trimEnd()}\n\n${tpl.body}", false)
                  onDismissTemplatePicker()
                },
              ) {
                Column(modifier = Modifier.padding(10.dp)) {
                  Text(tpl.name, style = MaterialTheme.typography.titleSmall)
                  Text(tpl.body.take(80), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
              }
            }
          }
        }
      },
      confirmButton = {},
      dismissButton = { TextButton(onClick = onDismissTemplatePicker) { Text("Đóng") } },
    )
  }

  if (showSaveTemplateDialog) {
    var tplName by remember { mutableStateOf(subject.take(40)) }
    AlertDialog(
      onDismissRequest = onDismissSaveTemplateDialog,
      title = { Text("Lưu làm mẫu email") },
      text = { OutlinedTextField(value = tplName, onValueChange = { tplName = it }, label = { Text("Tên mẫu") }, singleLine = true) },
      confirmButton = {
        TextButton(onClick = {
          viewModel.saveAsTemplate(accountId, tplName, body)
          onDismissSaveTemplateDialog()
        }) { Text("Lưu") }
      },
      dismissButton = { TextButton(onClick = onDismissSaveTemplateDialog) { Text("Hủy") } },
    )
  }

  preSendWarning?.let { warning ->
    AlertDialog(
      onDismissRequest = onDismissPreSendWarning,
      title = { Text("Kiểm tra trước khi gửi") },
      text = { Text(warning) },
      confirmButton = {
        TextButton(onClick = {
          onDismissPreSendWarning()
          viewModel.send(buildDraft(), onSent)
        }) { Text("Vẫn gửi") }
      },
      dismissButton = {
        TextButton(onClick = onDismissPreSendWarning) { Text("Quay lại") }
      },
    )
  }

  state.preSendCheckResult?.let { res ->
    AlertDialog(
      onDismissRequest = viewModel::clearPreSendCheckResult,
      icon = {
        Icon(
          imageVector = if (res.ok && res.warnings.isEmpty()) Icons.Filled.FactCheck else Icons.Filled.WarningAmber,
          contentDescription = null,
          tint = if (res.ok && res.warnings.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
      },
      title = { Text(if (res.ok && res.warnings.isEmpty()) "Email sẵn sàng gửi" else "Lưu ý trước khi gửi") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          if (res.warnings.isEmpty()) {
            Text("Không phát hiện lỗi đính kèm, giọng điệu, người nhận hoặc rò rỉ dữ liệu nhạy cảm.")
          } else {
            res.warnings.forEach { w ->
              Text("• $w", style = MaterialTheme.typography.bodySmall)
            }
          }
          if (res.suggestion.isNotBlank()) {
            Text(
              text = "Gợi ý: ${res.suggestion}",
              style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }
      },
      confirmButton = {
        TextButton(onClick = {
          viewModel.clearPreSendCheckResult()
          viewModel.send(buildDraft(), onSent)
        }) { Text("Vẫn gửi") }
      },
      dismissButton = {
        TextButton(onClick = viewModel::clearPreSendCheckResult) { Text("Sửa tiếp") }
      },
    )
  }

  if (showExitDialog) {
    AlertDialog(
      onDismissRequest = onDismissExitDialog,
      title = { Text("Thay đổi chưa lưu") },
      text = { Text("Bạn muốn lưu email này vào Thư nháp trước khi thoát không?") },
      confirmButton = {
        TextButton(onClick = {
          onDismissExitDialog()
          viewModel.saveDraft(buildDraft())
          onBack()
        }) { Text("Lưu nháp") }
      },
      dismissButton = {
        Row {
          TextButton(onClick = { onDismissExitDialog(); onBack() }) { Text("Hủy bỏ", color = MaterialTheme.colorScheme.error) }
          TextButton(onClick = onDismissExitDialog) { Text("Tiếp tục soạn") }
        }
      },
    )
  }
}

@Composable
internal fun ComposeToolbarStrip(
  isCheckingPreSend: Boolean,
  canRunPreSendCheck: Boolean,
  showRichToolbar: Boolean,
  hasSignature: Boolean,
  includeSignature: Boolean,
  canUndo: Boolean,
  canRedo: Boolean,
  instantWarning: String?,
  onOpenAiSheet: () -> Unit,
  onRunPreSendCheck: () -> Unit,
  onToggleRichToolbar: () -> Unit,
  onToggleSignature: () -> Unit,
  onUndo: () -> Unit,
  onRedo: () -> Unit,
  onAttachFile: () -> Unit,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = Modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState())
      .padding(horizontal = 16.dp, vertical = 6.dp),
  ) {
    AssistChip(
      onClick = onOpenAiSheet,
      leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) },
      label = { Text("Trợ lý AI") },
      modifier = Modifier.testTag("compose_ai_chip"),
    )
    AssistChip(
      onClick = onRunPreSendCheck,
      enabled = !isCheckingPreSend && canRunPreSendCheck,
      leadingIcon = {
        if (isCheckingPreSend) {
          CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
        } else {
          Icon(Icons.Filled.FactCheck, contentDescription = null, modifier = Modifier.size(16.dp))
        }
      },
      label = { Text(if (isCheckingPreSend) "Đang kiểm tra…" else "Kiểm tra AI") },
      modifier = Modifier.testTag("compose_presend_check_chip"),
    )
    FilterChip(
      selected = showRichToolbar,
      onClick = onToggleRichToolbar,
      label = { Text("Định dạng Aa") },
    )
    if (hasSignature) {
      FilterChip(
        selected = includeSignature,
        onClick = onToggleSignature,
        label = { Text("Chữ ký") },
      )
    }
    if (canUndo) {
      IconButton(
        onClick = onUndo,
        modifier = Modifier.testTag("compose_undo_button"),
      ) {
        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Hoàn tác", modifier = Modifier.size(18.dp))
      }
    }
    if (canRedo) {
      IconButton(
        onClick = onRedo,
        modifier = Modifier.testTag("compose_redo_button"),
      ) {
        Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Làm lại", modifier = Modifier.size(18.dp))
      }
    }
  }

  if (instantWarning != null) {
    Surface(
      color = MaterialTheme.colorScheme.tertiaryContainer,
      shape = RoundedCornerShape(12.dp),
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 4.dp)
        .testTag("compose_missing_attachment_banner"),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      ) {
        Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
          text = instantWarning,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onTertiaryContainer,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onAttachFile) {
          Text("Đính kèm")
        }
      }
    }
  }
}
