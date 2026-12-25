package com.nexo.mailai.feature.inbox.impl

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Feature 3: Project & Contact Radar synthesizing timeline and open commitments across Gmail + Room. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContactProjectRadarSheet(
  state: InboxAiHubState,
  onEvent: (InboxAiHubEvent) -> Unit,
  onOpenThread: (String) -> Unit,
) {
  ModalBottomSheet(
    onDismissRequest = { onEvent(InboxAiHubEvent.CloseSheet) },
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 620.dp)
        .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Radar Dự án & Liên hệ", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = { onEvent(InboxAiHubEvent.CloseSheet) }) {
          Icon(Icons.Outlined.Close, contentDescription = "Đóng")
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
          value = state.radarQuery,
          onValueChange = { onEvent(InboxAiHubEvent.UpdateRadarQuery(it)) },
          placeholder = { Text("Tên người, email hoặc tên dự án…") },
          singleLine = true,
          modifier = Modifier.weight(1f).testTag("radar_query_input"),
        )
        Button(
          onClick = { onEvent(InboxAiHubEvent.RunRadar()) },
          enabled = !state.isLoadingRadar,
          modifier = Modifier.testTag("radar_run_button"),
        ) {
          if (state.isLoadingRadar) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
          else Icon(Icons.Outlined.Search, contentDescription = "Phân tích")
        }
      }
      if (state.radarSuggestions.isNotEmpty()) {
        Row(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        ) {
          state.radarSuggestions.forEach { (name, email) ->
            AssistChip(
              onClick = { onEvent(InboxAiHubEvent.RunRadar(email)) },
              label = { Text(name.take(18), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
          }
        }
      }
      state.radarError?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
      }

      state.radarReport?.let { report ->
        LazyColumn(modifier = Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          item {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f), modifier = Modifier.fillMaxWidth()) {
              Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Icon(Icons.Outlined.Hub, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                  Spacer(Modifier.width(6.dp))
                  Text("Tổng quan: ${report.targetQuery}", style = MaterialTheme.typography.titleSmall)
                }
                Text(report.relationshipSummary, style = MaterialTheme.typography.bodyMedium)
                if (report.nextSuggestedAction.isNotBlank()) {
                  Text("Bước tiếp theo: ${report.nextSuggestedAction}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
              }
            }
          }
          if (report.openCommitments.isNotEmpty()) {
            item {
              Text("Cam kết / Việc đang mở", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(report.openCommitments) { c ->
              Text("• $c", style = MaterialTheme.typography.bodySmall)
            }
          }
          if (report.timeline.isNotEmpty()) {
            item {
              HorizontalDivider()
              Text("Dòng thời gian trao đổi", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            }
            items(report.timeline) { entry ->
              Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                  .fillMaxWidth()
                  .then(
                    if (entry.threadId.isNotBlank()) Modifier.clickable { onOpenThread(entry.threadId) } else Modifier,
                  ),
              ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Text(
                    "${entry.dateLabel.ifBlank { "Gần đây" }} · ${entry.direction.ifBlank { "trao đổi" }}",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary,
                  )
                  Text(entry.summary, style = MaterialTheme.typography.bodySmall)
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
