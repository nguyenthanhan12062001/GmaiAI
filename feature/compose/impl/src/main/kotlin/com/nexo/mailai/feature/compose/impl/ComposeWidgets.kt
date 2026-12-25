package com.nexo.mailai.feature.compose.impl

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatClear
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.nexo.mailai.core.common.EmailValidator
import com.nexo.mailai.core.common.formatByteSize
import java.util.Calendar

data class ComposeAttachmentMeta(
  val uriString: String,
  val displayName: String,
  val mimeType: String,
  val sizeBytes: Long,
) {
  val isImage: Boolean get() = mimeType.startsWith("image/", true)
}

fun resolveAttachmentMeta(context: Context, uriString: String): ComposeAttachmentMeta {
  val uri = runCatching { Uri.parse(uriString) }.getOrNull()
    ?: return ComposeAttachmentMeta(uriString, uriString.substringAfterLast('/'), "application/octet-stream", 0L)
  val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty().ifBlank { "application/octet-stream" }
  var name = uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
  var size = 0L
  runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
      if (c.moveToFirst()) {
        val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
        if (nameIdx >= 0) c.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
        if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
      }
    }
  }
  return ComposeAttachmentMeta(uriString, name, mime, size)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecipientChipsRow(
  label: String,
  recipients: List<String>,
  inputText: String,
  suggestions: List<Pair<String, String>>,
  onInputChange: (String) -> Unit,
  onAddRecipient: (String) -> Unit,
  onRemoveRecipient: (String) -> Unit,
  trailing: @Composable (() -> Unit)? = null,
  inputTestTag: String = "",
) {
  Column(modifier = Modifier.fillMaxWidth()) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.width(46.dp),
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f),
      ) {
        recipients.forEach { email ->
          val valid = EmailValidator.isValid(email)
          Surface(
            color = if (valid) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.errorContainer,
            shape = RoundedCornerShape(18.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
            ) {
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                  .size(22.dp)
                  .clip(CircleShape)
                  .background(if (valid) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.error),
              ) {
                Text(
                  text = email.firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                  style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                  color = if (valid) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onError,
                )
              }
              Spacer(Modifier.width(6.dp))
              Text(
                text = email,
                style = MaterialTheme.typography.bodySmall,
                color = if (valid) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onErrorContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Xóa $email",
                tint = if (valid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier
                  .minimumInteractiveComponentSize()
                  .size(16.dp)
                  .clickable { onRemoveRecipient(email) },
              )
            }
          }
        }
        BasicTextField(
          value = inputText,
          onValueChange = { raw ->
            if (raw.contains(',') || raw.contains(';') || raw.contains('\n')) {
              EmailValidator.parseList(raw).forEach(onAddRecipient)
              onInputChange("")
            } else {
              onInputChange(raw)
            }
          },
          singleLine = true,
          textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
          cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
          decorationBox = { inner ->
            Box(modifier = Modifier.padding(vertical = 6.dp).fillMaxWidth()) {
              if (inputText.isEmpty() && recipients.isEmpty()) {
                Text("Nhập email…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
              }
              inner()
            }
          },
          modifier = Modifier
            .width(180.dp)
            .testTag(inputTestTag),
        )
      }
      trailing?.invoke()
    }
    if (inputText.isNotBlank() && suggestions.isNotEmpty()) {
      Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 2.dp),
      ) {
        Column {
          suggestions.take(4).forEach { (name, email) ->
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier
                .fillMaxWidth()
                .clickable {
                  onAddRecipient(email)
                  onInputChange("")
                }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(name.ifBlank { email }, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium))
                Text(email, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun RichTextToolbar(
  onWrap: (prefix: String, suffix: String) -> Unit,
  onPrefixLine: (prefix: String) -> Unit,
  onClearFormatting: () -> Unit,
  onInsertLink: (label: String, url: String) -> Unit,
) {
  var showLinkDialog by remember { mutableStateOf(false) }
  Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = 4.dp),
    ) {
      IconButton(onClick = { onWrap("**", "**") }) {
        Icon(Icons.Filled.FormatBold, contentDescription = "In đậm", modifier = Modifier.size(20.dp))
      }
      IconButton(onClick = { onWrap("*", "*") }) {
        Icon(Icons.Filled.FormatItalic, contentDescription = "In nghiêng", modifier = Modifier.size(20.dp))
      }
      IconButton(onClick = { onWrap("__", "__") }) {
        Icon(Icons.Filled.FormatUnderlined, contentDescription = "Gạch chân", modifier = Modifier.size(20.dp))
      }
      IconButton(onClick = { onPrefixLine("- ") }) {
        Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = "Danh sách dấu đầu dòng", modifier = Modifier.size(20.dp))
      }
      IconButton(onClick = { onPrefixLine("1. ") }) {
        Icon(Icons.Filled.FormatListNumbered, contentDescription = "Danh sách đánh số", modifier = Modifier.size(20.dp))
      }
      IconButton(onClick = { onPrefixLine("> ") }) {
        Icon(Icons.Filled.FormatQuote, contentDescription = "Trích dẫn", modifier = Modifier.size(20.dp))
      }
      IconButton(onClick = { showLinkDialog = true }) {
        Icon(Icons.Filled.Link, contentDescription = "Chèn liên kết", modifier = Modifier.size(20.dp))
      }
      IconButton(onClick = onClearFormatting) {
        Icon(Icons.Filled.FormatClear, contentDescription = "Xóa định dạng", modifier = Modifier.size(20.dp))
      }
    }
  }
  if (showLinkDialog) {
    var label by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("https://") }
    AlertDialog(
      onDismissRequest = { showLinkDialog = false },
      title = { Text("Chèn liên kết") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Văn bản hiển thị") }, singleLine = true)
          OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("URL (https://...)") }, singleLine = true)
        }
      },
      confirmButton = {
        TextButton(onClick = {
          if (url.startsWith("http")) onInsertLink(label.ifBlank { url }, url.trim())
          showLinkDialog = false
        }) { Text("Chèn") }
      },
      dismissButton = { TextButton(onClick = { showLinkDialog = false }) { Text("Hủy") } },
    )
  }
}

@Composable
fun VisualAttachmentStrip(
  attachments: List<ComposeAttachmentMeta>,
  onRemove: (String) -> Unit,
) {
  if (attachments.isEmpty()) return
  val totalBytes = attachments.sumOf { it.sizeBytes }
  val maxBytes = 25L * 1024L * 1024L
  val overLimit = totalBytes > maxBytes
  Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
      attachments.forEach { att ->
        Surface(
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier.width(168.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(6.dp),
          ) {
            if (att.isImage) {
              AsyncImage(
                model = att.uriString,
                contentDescription = att.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)),
              )
            } else {
              val icon = when {
                att.mimeType.contains("pdf", true) || att.displayName.endsWith(".pdf", true) -> Icons.Filled.PictureAsPdf
                att.displayName.endsWith(".zip", true) || att.displayName.endsWith(".rar", true) -> Icons.Filled.FolderZip
                att.displayName.endsWith(".doc", true) || att.displayName.endsWith(".docx", true) -> Icons.Filled.Description
                else -> Icons.Filled.AttachFile
              }
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
              ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
              }
            }
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(att.displayName, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(formatByteSize(att.sizeBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(
              imageVector = Icons.Filled.Close,
              contentDescription = "Gỡ ${att.displayName}",
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .size(16.dp)
                .clickable { onRemove(att.uriString) },
            )
          }
        }
      }
    }
    Text(
      text = "Dung lượng: ${formatByteSize(totalBytes)} / 25 MB" + if (overLimit) " (vượt giới hạn Gmail!)" else "",
      style = MaterialTheme.typography.labelSmall,
      color = if (overLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(top = 4.dp),
    )
  }
}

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

@Composable
fun ScheduleSendDialog(
  onSchedule: (Long) -> Unit,
  onDismiss: () -> Unit,
) {
  val now = Calendar.getInstance()
  val presets = remember {
    listOf(
      "Sau 1 giờ" to (System.currentTimeMillis() + 3_600_000L),
      "8:00 sáng mai" to Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, 1)
        set(Calendar.HOUR_OF_DAY, 8); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
      }.timeInMillis,
      "13:30 chiều mai" to Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, 1)
        set(Calendar.HOUR_OF_DAY, 13); set(Calendar.MINUTE, 30); set(Calendar.SECOND, 0)
      }.timeInMillis,
      "Thứ 2 tuần tới (8:30)" to Calendar.getInstance().apply {
        val daysToMon = ((Calendar.MONDAY - get(Calendar.DAY_OF_WEEK) + 7) % 7).let { if (it == 0) 7 else it }
        add(Calendar.DAY_OF_YEAR, daysToMon)
        set(Calendar.HOUR_OF_DAY, 8); set(Calendar.MINUTE, 30); set(Calendar.SECOND, 0)
      }.timeInMillis,
    ).filter { it.second > now.timeInMillis }
  }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Hẹn giờ gửi email") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Email sẽ được lưu vào Hộp thư đi và tự động gửi qua WorkManager khi đến giờ.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        presets.forEach { (label, ts) ->
          TextButton(onClick = { onSchedule(ts) }, modifier = Modifier.fillMaxWidth()) {
            Text(label, modifier = Modifier.fillMaxWidth())
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } },
  )
}
