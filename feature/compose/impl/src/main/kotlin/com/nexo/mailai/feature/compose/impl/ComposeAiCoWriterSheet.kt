package com.nexo.mailai.feature.compose.impl

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiCoWriterBottomSheet(
  isAssisting: Boolean,
  hasExistingBody: Boolean,
  isReplying: Boolean,
  previewText: String?,
  errorMessage: String?,
  selectedTone: String,
  selectedLength: String,
  onSelectTone: (String) -> Unit,
  onSelectLength: (String) -> Unit,
  canUndo: Boolean,
  canRedo: Boolean,
  onUndo: () -> Unit,
  onRedo: () -> Unit,
  onRunPrompt: (instruction: String) -> Unit,
  onCancelAssist: () -> Unit,
  onPreviewChange: (String) -> Unit,
  onClearError: () -> Unit,
  onApplyReplace: (String) -> Unit,
  onApplyAppend: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var customPrompt by remember { mutableStateOf("") }
  var lastInstruction by remember { mutableStateOf("") }
  var localHint by remember { mutableStateOf<String?>(null) }
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  fun triggerPrompt(instruction: String, requireBody: Boolean = false) {
    if (isAssisting) return
    if (requireBody && !hasExistingBody) {
      localHint = "Email chưa có nội dung để chỉnh sửa. Hãy nhập nội dung trước hoặc chọn \"Viết nháp\"."
      return
    }
    localHint = null
    onClearError()
    lastInstruction = instruction
    onRunPrompt(instruction)
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
  ) {
    Column(
      verticalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier
        .fillMaxWidth()
        .imePadding()
        .navigationBarsPadding()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text("Trợ lý viết email", style = MaterialTheme.typography.titleMedium)
          if (isReplying) {
            Text(
              "Đã kèm ngữ cảnh thư đang trả lời",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }
        IconButton(onClick = onUndo, enabled = canUndo && !isAssisting) {
          Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Hoàn tác")
        }
        IconButton(onClick = onRedo, enabled = canRedo && !isAssisting) {
          Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Làm lại")
        }
      }

      Text("Giọng điệu & độ dài", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        listOf("Thân thiện", "Trung lập", "Trang trọng").forEach { t ->
          FilterChip(
            selected = selectedTone == t,
            onClick = { onSelectTone(t) },
            enabled = !isAssisting,
            label = { Text(t) },
          )
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        listOf("Ngắn", "Vừa", "Chi tiết").forEach { l ->
          FilterChip(
            selected = selectedLength == l,
            onClick = { onSelectLength(l) },
            enabled = !isAssisting,
            label = { Text(l) },
          )
        }
      }

      OutlinedTextField(
        value = customPrompt,
        onValueChange = { customPrompt = it; localHint = null },
        enabled = !isAssisting,
        label = { Text("Bạn muốn AI viết hoặc sửa gì?") },
        placeholder = { Text("Ví dụ: Xin lùi lịch họp sang thứ 5 tuần sau...") },
        modifier = Modifier.fillMaxWidth().testTag("ai_cowriter_prompt_input"),
        maxLines = 3,
      )

      Text("Thao tác nhanh", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        AssistChip(
          onClick = {
            val extra = customPrompt.trim().takeIf { it.isNotEmpty() }?.let { " Yêu cầu thêm: $it" }.orEmpty()
            triggerPrompt("Viết nháp nội dung email theo tiêu đề và ngữ cảnh.$extra Giọng điệu: $selectedTone. Độ dài: $selectedLength.")
          },
          enabled = !isAssisting,
          label = { Text("Viết nháp") },
          modifier = Modifier.testTag("ai_cowriter_draft_chip"),
        )
        AssistChip(
          onClick = {
            val extra = customPrompt.trim().takeIf { it.isNotEmpty() }?.let { " Yêu cầu thêm: $it" }.orEmpty()
            triggerPrompt("Viết lại email tự nhiên, lịch sự hơn.$extra Giọng điệu: $selectedTone. Độ dài: $selectedLength.", requireBody = true)
          },
          enabled = !isAssisting,
          label = { Text("Viết lại") },
          modifier = Modifier.testTag("ai_cowriter_rewrite_chip"),
        )
        AssistChip(
          onClick = {
            triggerPrompt("Sửa lỗi chính tả, ngữ pháp và dấu câu, giữ nguyên ý.", requireBody = true)
          },
          enabled = !isAssisting,
          label = { Text("Sửa chính tả") },
        )
        AssistChip(
          onClick = {
            triggerPrompt("Rút gọn email cho súc tích, rõ ý chính.", requireBody = true)
          },
          enabled = !isAssisting,
          label = { Text("Ngắn gọn hơn") },
        )
        AssistChip(
          onClick = {
            triggerPrompt("Dịch toàn bộ nội dung email này sang tiếng Anh tự nhiên.", requireBody = true)
          },
          enabled = !isAssisting,
          label = { Text("Dịch tiếng Anh") },
        )
      }

      if (localHint != null) {
        Surface(
          color = MaterialTheme.colorScheme.tertiaryContainer,
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = localHint.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(12.dp),
          )
        }
      }

      if (!errorMessage.isNullOrBlank()) {
        Surface(
          color = MaterialTheme.colorScheme.errorContainer,
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth().testTag("ai_cowriter_error_banner"),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
          ) {
            Text(
              text = errorMessage,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onErrorContainer,
              modifier = Modifier.weight(1f),
            )
            if (lastInstruction.isNotBlank()) {
              TextButton(onClick = { triggerPrompt(lastInstruction) }) {
                Text("Thử lại")
              }
            }
          }
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Button(
          onClick = {
            val base = customPrompt.trim().ifBlank {
              if (hasExistingBody) "Cải thiện và viết lại email rõ ràng, tự nhiên hơn."
              else "Viết nháp email hoàn chỉnh theo tiêu đề và ngữ cảnh."
            }
            triggerPrompt("$base Giọng điệu: $selectedTone. Độ dài: $selectedLength.")
          },
          enabled = !isAssisting,
          modifier = Modifier.weight(1f).testTag("ai_cowriter_generate_button"),
        ) {
          if (isAssisting) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            Spacer(Modifier.width(8.dp))
            Text("Đang viết…")
          } else {
            Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (previewText.isNullOrBlank()) "Viết với AI" else "Tạo lại")
          }
        }
        if (isAssisting) {
          OutlinedButton(onClick = onCancelAssist) {
            Text("Dừng")
          }
        }
      }

      if (!previewText.isNullOrBlank()) {
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
          Text(
            "Nội dung AI đề xuất (có thể sửa trước khi áp dụng):",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
          )
        }
        OutlinedTextField(
          value = previewText,
          onValueChange = onPreviewChange,
          enabled = !isAssisting,
          textStyle = MaterialTheme.typography.bodySmall,
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 120.dp, max = 260.dp)
            .testTag("ai_cowriter_preview_field"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          Button(
            onClick = { onApplyReplace(previewText) },
            enabled = !isAssisting && previewText.isNotBlank(),
            modifier = Modifier.weight(1f).testTag("ai_cowriter_apply_button"),
          ) { Text("Áp dụng vào thư") }
          OutlinedButton(
            onClick = { onApplyAppend(previewText) },
            enabled = !isAssisting && previewText.isNotBlank(),
            modifier = Modifier.weight(1f).testTag("ai_cowriter_append_button"),
          ) { Text("Chèn dưới") }
        }
        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Giữ bản gốc") }
      }
      Spacer(Modifier.height(16.dp))
    }
  }
}
