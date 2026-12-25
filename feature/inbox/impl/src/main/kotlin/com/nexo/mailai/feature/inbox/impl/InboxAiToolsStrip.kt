package com.nexo.mailai.feature.inbox.impl

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Sleek scrollable M3 AI action strip displayed directly under the Inbox top search bar. */
@Composable
fun InboxAiToolsStrip(
  onOpenSheet: (InboxAiSheet) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState())
      .padding(horizontal = 16.dp, vertical = 4.dp),
  ) {
    AssistChip(
      onClick = { onOpenSheet(InboxAiSheet.TRIAGE) },
      leadingIcon = { Icon(Icons.Outlined.Style, contentDescription = null, modifier = Modifier.size(16.dp)) },
      label = { Text("Dọn 60s") },
      colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)),
      modifier = Modifier.testTag("ai_hub_triage_chip"),
    )
    AssistChip(
      onClick = { onOpenSheet(InboxAiSheet.PLAYBOOKS) },
      leadingIcon = { Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp)) },
      label = { Text("Playbooks") },
      modifier = Modifier.testTag("ai_hub_playbooks_chip"),
    )
    AssistChip(
      onClick = { onOpenSheet(InboxAiSheet.RADAR) },
      leadingIcon = { Icon(Icons.Outlined.Hub, contentDescription = null, modifier = Modifier.size(16.dp)) },
      label = { Text("Radar") },
      modifier = Modifier.testTag("ai_hub_radar_chip"),
    )
    AssistChip(
      onClick = { onOpenSheet(InboxAiSheet.VISION) },
      leadingIcon = { Icon(Icons.Outlined.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp)) },
      label = { Text("Quét ảnh") },
      modifier = Modifier.testTag("ai_hub_vision_chip"),
    )
    AssistChip(
      onClick = { onOpenSheet(InboxAiSheet.SUBSCRIPTIONS) },
      leadingIcon = { Icon(Icons.Outlined.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp)) },
      label = { Text("Hủy đăng ký") },
      modifier = Modifier.testTag("ai_hub_subscriptions_chip"),
    )
  }
}

@Composable
fun InboxAiSheetsHost(
  state: InboxAiHubState,
  onEvent: (InboxAiHubEvent) -> Unit,
  onOpenThread: (threadId: String) -> Unit,
) {
  when (state.activeSheet) {
    InboxAiSheet.NONE -> Unit
    InboxAiSheet.TRIAGE -> AiSwipeTriageSheet(state = state, onEvent = onEvent)
    InboxAiSheet.PLAYBOOKS -> AiPlaybooksSheet(state = state, onEvent = onEvent)
    InboxAiSheet.RADAR -> ContactProjectRadarSheet(
      state = state,
      onEvent = onEvent,
      onOpenThread = { tid ->
        onEvent(InboxAiHubEvent.CloseSheet)
        onOpenThread(tid)
      },
    )
    InboxAiSheet.VISION -> VisionScannerSheet(state = state, onEvent = onEvent)
    InboxAiSheet.SUBSCRIPTIONS -> SubscriptionCleanerSheet(state = state, onEvent = onEvent)
  }
}
