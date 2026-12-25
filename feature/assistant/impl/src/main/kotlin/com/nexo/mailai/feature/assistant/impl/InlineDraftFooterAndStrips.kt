package com.nexo.mailai.feature.assistant.impl

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.common.formatByteSize
import com.nexo.mailai.core.designsystem.MailAiPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InlineDraftAttachmentsStrip(
  attachments: List<InlineAttachmentItem>,
  isSent: Boolean,
  onRemove: (String) -> Unit,
) {
  if (attachments.isEmpty()) return
  FlowRow(
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
  ) {
    attachments.forEach { att ->
      Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        ) {
          Icon(
            imageVector = if (att.isImage) Icons.Outlined.Image else Icons.Outlined.Description,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text(
            text = "${att.name.take(20)} (${formatByteSize(att.sizeBytes)})",
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (!isSent) {
            Icon(
              imageVector = Icons.Outlined.Close,
              contentDescription = "Gỡ tệp đính kèm",
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .padding(start = 4.dp)
                .size(16.dp)
                .clickable { onRemove(att.uri) },
            )
          }
        }
      }
    }
  }
}

@Composable
internal fun InlineDraftAiRewriteStrip(
  hasUndo: Boolean,
  isRewriting: Boolean,
  isBusy: Boolean,
  onUndo: () -> Unit,
  onQuickRewrite: (String) -> Unit,
  onOpenCustomRewrite: () -> Unit,
) {
  Row(
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState())
      .padding(horizontal = 12.dp, vertical = 4.dp),
  ) {
    if (hasUndo) {
      AssistChip(
        onClick = onUndo,
        leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(14.dp)) },
        label = { Text("Hoàn tác", style = MaterialTheme.typography.labelSmall) },
      )
    }
    listOf(
      "Ngắn hơn" to "Viết lại ngắn gọn, súc tích hơn.",
      "Trang trọng hơn" to "Viết lại theo giọng văn trang trọng, chuyên nghiệp hơn.",
      "Thân thiện hơn" to "Viết lại theo giọng văn thân thiện, tự nhiên hơn.",
      "Dịch tiếng Anh" to "Dịch toàn bộ nội dung email này sang tiếng Anh tự nhiên.",
    ).forEach { (label, prompt) ->
      AssistChip(
        onClick = { onQuickRewrite(prompt) },
        enabled = !isRewriting && !isBusy,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
      )
    }
    AssistChip(
      onClick = onOpenCustomRewrite,
      enabled = !isRewriting && !isBusy,
      leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(14.dp)) },
      label = { Text("Yêu cầu khác", style = MaterialTheme.typography.labelSmall) },
    )
  }
}

@Composable
internal fun InlineDraftFooterBar(
  keyId: String,
  toDisplay: String,
  isSent: Boolean,
  sentAtMs: Long?,
  isApprovalMode: Boolean,
  denyMode: Boolean,
  isBusy: Boolean,
  isRewriting: Boolean,
  pendingSendCountdown: Int,
  hasSaveAction: Boolean,
  hasCancelApproval: Boolean,
  onPickDoc: () -> Unit,
  onPickImage: () -> Unit,
  onCancelApprovalClick: () -> Unit,
  onSaveClick: () -> Unit,
  onSendClick: () -> Unit,
  onOpenSentThread: (() -> Unit)?,
) {
  if (isSent) {
    val timeText = sentAtMs?.let {
      SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it))
    }
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
      Icon(
        Icons.Outlined.CheckCircle,
        contentDescription = null,
        tint = MailAiPalette.MintBadge,
        modifier = Modifier.size(16.dp),
      )
      Text(
        text = buildString {
          append("Đã gửi tới ${toDisplay.ifBlank { "người nhận" }}")
          if (!timeText.isNullOrBlank()) append(" lúc $timeText")
        },
        style = MaterialTheme.typography.labelMedium,
        color = MailAiPalette.MintBadge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      if (onOpenSentThread != null) {
        TextButton(onClick = onOpenSentThread) {
          Text("Mở thư đã gửi")
        }
      }
    }
  } else {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
      IconButton(
        onClick = onPickDoc,
        enabled = !isBusy && pendingSendCountdown == 0,
        modifier = Modifier.testTag("inline_draft_attach_file_$keyId"),
      ) {
        Icon(Icons.Outlined.AttachFile, contentDescription = "Đính kèm tệp", modifier = Modifier.size(18.dp))
      }
      IconButton(
        onClick = onPickImage,
        enabled = !isBusy && pendingSendCountdown == 0,
        modifier = Modifier.testTag("inline_draft_attach_image_$keyId"),
      ) {
        Icon(Icons.Outlined.Image, contentDescription = "Đính kèm ảnh", modifier = Modifier.size(18.dp))
      }

      if (isApprovalMode && hasCancelApproval) {
        TextButton(
          onClick = onCancelApprovalClick,
          enabled = !isBusy && pendingSendCountdown == 0,
          modifier = Modifier.testTag("deny_action_$keyId"),
        ) {
          Text(if (denyMode) "Gửi hủy" else "Hủy")
        }
      } else if (hasSaveAction) {
        TextButton(
          onClick = onSaveClick,
          enabled = !isBusy && pendingSendCountdown == 0,
          modifier = Modifier.testTag("inline_draft_save_$keyId"),
        ) {
          Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Lưu")
        }
      }

      Spacer(Modifier.weight(1f))

      Button(
        onClick = onSendClick,
        enabled = !isBusy && pendingSendCountdown == 0 && !isRewriting,
        shape = RoundedCornerShape(22.dp),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
        modifier = Modifier.testTag(if (isApprovalMode) "approve_action_$keyId" else "inline_draft_send_$keyId"),
      ) {
        if (isBusy) {
          CircularProgressIndicator(
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(16.dp),
          )
        } else {
          Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(6.dp))
        Text(if (isBusy) "Đang gửi…" else "Gửi")
      }
    }
  }
}

@Composable
internal fun InlineDraftDialogs(
  showCustomRewriteDialog: Boolean,
  customRewritePrompt: String,
  onCustomPromptChange: (String) -> Unit,
  onDismissCustomRewrite: () -> Unit,
  onSubmitCustomRewrite: () -> Unit,
  preSendWarning: String?,
  onDismissPreSendWarning: () -> Unit,
  onConfirmSendWithWarning: () -> Unit,
) {
  if (showCustomRewriteDialog) {
    AlertDialog(
      onDismissRequest = onDismissCustomRewrite,
      title = { Text("Yêu cầu AI chỉnh sửa") },
      text = {
        OutlinedTextField(
          value = customRewritePrompt,
          onValueChange = onCustomPromptChange,
          placeholder = { Text("Ví dụ: Thêm lời cảm ơn và hẹn gọi lại thứ 6…") },
          singleLine = false,
          maxLines = 3,
          modifier = Modifier.fillMaxWidth(),
        )
      },
      confirmButton = {
        TextButton(onClick = onSubmitCustomRewrite) { Text("Chỉnh sửa") }
      },
      dismissButton = {
        TextButton(onClick = onDismissCustomRewrite) { Text("Hủy") }
      },
    )
  }

  preSendWarning?.let { warning ->
    AlertDialog(
      onDismissRequest = onDismissPreSendWarning,
      title = { Text("Kiểm tra trước khi gửi") },
      text = { Text(warning) },
      confirmButton = {
        TextButton(onClick = onConfirmSendWithWarning) { Text("Vẫn gửi") }
      },
      dismissButton = {
        TextButton(onClick = onDismissPreSendWarning) { Text("Kiểm tra lại") }
      },
    )
  }
}
