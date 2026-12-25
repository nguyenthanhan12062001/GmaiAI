package com.nexo.mailai.feature.assistant.impl

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

data class ContextAttachmentChip(
  val id: String,
  val kind: String, // "thread" | "label" | "file"
  val label: String,
  val detail: String = "",
)

/**
 * `+` context picker sheet for ComposerInputLayout (3.5):
 * attach a recent Gmail thread, scope to a label, or pick image/PDF file.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposerContextSheet(
  recentThreads: List<Pair<String, String>>,
  labels: List<String>,
  onAttachThread: (threadId: String, subject: String) -> Unit,
  onSelectLabelScope: (labelName: String) -> Unit,
  onAttachFile: (ContextAttachmentChip) -> Unit,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
    if (uri != null) {
      onAttachFile(ContextAttachmentChip(uri.toString(), "file", "Ảnh đính kèm", uri.toString()))
      onDismiss()
    }
  }
  val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) {
      val name = com.nexo.mailai.core.network.OutboxAttachmentHelper.resolveDisplayName(context, uri, "Tệp đính kèm")
      onAttachFile(ContextAttachmentChip(uri.toString(), "file", name.take(40), uri.toString()))
      onDismiss()
    }
  }

  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Đính kèm ngữ cảnh", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = "Đóng") }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          onClick = { imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
          modifier = Modifier.weight(1f),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
            Icon(Icons.Outlined.Image, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text("Chọn ảnh", style = MaterialTheme.typography.labelLarge)
          }
        }
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          onClick = { docPicker.launch(arrayOf("application/pdf", "text/plain", "text/csv")) },
          modifier = Modifier.weight(1f),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
            Icon(Icons.Outlined.AttachFile, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text("Chọn PDF/TXT", style = MaterialTheme.typography.labelLarge)
          }
        }
      }

      if (labels.isNotEmpty()) {
        HorizontalDivider()
        Text("Phạm vi nhãn Gmail", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          labels.take(4).forEach { lbl ->
            Surface(
              shape = RoundedCornerShape(16.dp),
              color = MaterialTheme.colorScheme.secondaryContainer,
              onClick = { onSelectLabelScope(lbl); onDismiss() },
            ) {
              Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                Icon(Icons.Outlined.Label, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(lbl, style = MaterialTheme.typography.labelSmall, maxLines = 1)
              }
            }
          }
        }
      }

      if (recentThreads.isNotEmpty()) {
        HorizontalDivider()
        Text("Email gần đây", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(modifier = Modifier.height(180.dp)) {
          items(recentThreads.take(8)) { (tid, subj) ->
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier
                .fillMaxWidth()
                .clickable { onAttachThread(tid, subj); onDismiss() }
                .padding(vertical = 10.dp),
            ) {
              Icon(Icons.Outlined.MailOutline, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
              Spacer(Modifier.width(10.dp))
              Text(subj.ifBlank { "(Không tiêu đề)" }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      }
      Spacer(Modifier.height(12.dp))
    }
  }
}
