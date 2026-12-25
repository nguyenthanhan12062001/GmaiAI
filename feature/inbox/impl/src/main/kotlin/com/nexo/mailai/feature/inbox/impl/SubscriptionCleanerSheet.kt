package com.nexo.mailai.feature.inbox.impl

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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

/** Feature 5: Subscription Cleaner grouping promotions/newsletters with RFC 8058 1-click unsubscribe. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubscriptionCleanerSheet(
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
        .heightIn(max = 620.dp)
        .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Dọn đăng ký & Bản tin", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = { onEvent(InboxAiHubEvent.ScanSubscriptions) }, modifier = Modifier.testTag("subs_refresh_button")) {
          Icon(Icons.Outlined.Refresh, contentDescription = "Quét lại")
        }
        IconButton(onClick = { onEvent(InboxAiHubEvent.CloseSheet) }) {
          Icon(Icons.Outlined.Close, contentDescription = "Đóng")
        }
      }

      when {
        state.isScanningSubscriptions -> {
          Box(modifier = Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
              CircularProgressIndicator()
              Text("Đang quét header List-Unsubscribe trong mục Quảng cáo…", style = MaterialTheme.typography.bodySmall)
            }
          }
        }
        state.subscriptions.isEmpty() -> {
          Box(modifier = Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
            Text(state.subscriptionError ?: "Chưa tìm thấy bản tin nào.", style = MaterialTheme.typography.bodyMedium)
          }
        }
        else -> {
          LazyColumn(modifier = Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.subscriptions, key = { it.senderEmail }) { sub ->
              val isBusy = state.subscriptionBusySender == sub.senderEmail
              Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                      Text(sub.senderName, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                      Text(sub.senderEmail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text("${sub.messageCount} thư", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                  }
                  Text(sub.latestSubject, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val hasUnsub = sub.unsubscribeUrl != null || !sub.unsubscribeMailto.isNullOrBlank()
                    if (hasUnsub) {
                      Button(
                        onClick = { onEvent(InboxAiHubEvent.UnsubscribeSender(sub)) },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f).testTag("subs_unsub_${sub.senderEmail}"),
                      ) {
                        Text(if (sub.unsubscribePostOneClick) "Hủy 1 chạm" else "Hủy đăng ký")
                      }
                    }
                    OutlinedButton(
                      onClick = { onEvent(InboxAiHubEvent.ArchiveSenderThreads(sub)) },
                      enabled = !isBusy,
                    ) {
                      Icon(Icons.Outlined.Archive, contentDescription = "Lưu trữ tất cả", modifier = Modifier.size(16.dp))
                    }
                    OutlinedButton(
                      onClick = { onEvent(InboxAiHubEvent.TrashSenderThreads(sub)) },
                      enabled = !isBusy,
                    ) {
                      Icon(Icons.Outlined.DeleteOutline, contentDescription = "Cho vào thùng rác", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                    }
                  }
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
