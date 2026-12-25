package com.nexo.mailai.feature.inbox.impl

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.AllInbox
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LabelImportant
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.Outbox
import androidx.compose.material.icons.outlined.Report
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.designsystem.MailAiDrawerPillItem
import com.nexo.mailai.core.model.MailFolder
import com.nexo.mailai.core.model.MailLabel

/**
 * Navigation Drawer for Tab Hộp thư, faithfully matching screenshots 2 & 3:
 * - Header "MailAI" (replacing "Gmail")
 * - Kept Outbox ("Hộp thư đi") for offline queue
 * - Omitted: Snooze, Scheduled, Calendar/Contacts
 * - Bottom: Settings & About (replacing Help & Feedback)
 */
@Composable
fun MailDrawerContent(
  state: InboxUiState,
  onSelectFolder: (MailFolder, String?, String?) -> Unit,
  onCreateLabel: (String) -> Unit,
  onOpenSettings: () -> Unit,
  onOpenAbout: () -> Unit,
  onClose: () -> Unit,
) {
  var showCreateLabelDialog by remember { mutableStateOf(false) }
  val userLabels = remember(state.labels) {
    state.labels.filter { it.type == "user" }
  }

  ModalDrawerSheet(
    drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = Modifier.width(308.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .verticalScroll(rememberScrollState()),
    ) {
      Text(
        text = "MailAI",
        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Medium),
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
      )
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      Spacer(Modifier.height(6.dp))

      MailAiDrawerPillItem(
        label = MailFolder.ALL_INBOXES.titleVi,
        icon = Icons.Outlined.AllInbox,
        selected = state.selectedFolder == MailFolder.ALL_INBOXES,
        onClick = { onSelectFolder(MailFolder.ALL_INBOXES, null, null); onClose() },
        testTag = "drawer_all_inboxes",
      )
      MailAiDrawerPillItem(
        label = MailFolder.PRIMARY.titleVi,
        icon = Icons.Outlined.Inbox,
        selected = state.selectedFolder == MailFolder.PRIMARY,
        onClick = { onSelectFolder(MailFolder.PRIMARY, null, null); onClose() },
        testTag = "drawer_primary",
      )
      MailAiDrawerPillItem(
        label = MailFolder.PROMOTIONS.titleVi,
        icon = Icons.Outlined.LocalOffer,
        selected = state.selectedFolder == MailFolder.PROMOTIONS,
        badgeText = if (state.promosUnreadCount > 0) "${state.promosUnreadCount} mục mới" else null,
        onClick = { onSelectFolder(MailFolder.PROMOTIONS, null, null); onClose() },
        testTag = "drawer_promotions",
      )
      MailAiDrawerPillItem(
        label = MailFolder.SOCIAL.titleVi,
        icon = Icons.Outlined.Group,
        selected = state.selectedFolder == MailFolder.SOCIAL,
        onClick = { onSelectFolder(MailFolder.SOCIAL, null, null); onClose() },
        testTag = "drawer_social",
      )

      Spacer(Modifier.height(10.dp))
      Text(
        text = "Tất cả nhãn",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
      )

      MailAiDrawerPillItem(
        label = MailFolder.STARRED.titleVi,
        icon = Icons.Outlined.StarOutline,
        selected = state.selectedFolder == MailFolder.STARRED,
        onClick = { onSelectFolder(MailFolder.STARRED, null, null); onClose() },
      )
      MailAiDrawerPillItem(
        label = MailFolder.IMPORTANT.titleVi,
        icon = Icons.Outlined.LabelImportant,
        selected = state.selectedFolder == MailFolder.IMPORTANT,
        onClick = { onSelectFolder(MailFolder.IMPORTANT, null, null); onClose() },
      )
      MailAiDrawerPillItem(
        label = MailFolder.SENT.titleVi,
        icon = Icons.AutoMirrored.Outlined.Send,
        selected = state.selectedFolder == MailFolder.SENT,
        onClick = { onSelectFolder(MailFolder.SENT, null, null); onClose() },
      )
      MailAiDrawerPillItem(
        label = MailFolder.OUTBOX.titleVi,
        icon = Icons.Outlined.Outbox,
        selected = state.selectedFolder == MailFolder.OUTBOX,
        countText = if (state.pendingOutboxCount > 0) state.pendingOutboxCount.toString() else null,
        onClick = { onSelectFolder(MailFolder.OUTBOX, null, null); onClose() },
        testTag = "drawer_outbox",
      )
      MailAiDrawerPillItem(
        label = MailFolder.DRAFTS.titleVi,
        icon = Icons.Outlined.Description,
        selected = state.selectedFolder == MailFolder.DRAFTS,
        onClick = { onSelectFolder(MailFolder.DRAFTS, null, null); onClose() },
      )
      MailAiDrawerPillItem(
        label = MailFolder.ALL_MAIL.titleVi,
        icon = Icons.Outlined.Mail,
        selected = state.selectedFolder == MailFolder.ALL_MAIL,
        countText = if (state.allMailTotalCount > 0) state.allMailTotalCount.toString() else null,
        onClick = { onSelectFolder(MailFolder.ALL_MAIL, null, null); onClose() },
      )
      MailAiDrawerPillItem(
        label = MailFolder.SPAM.titleVi,
        icon = Icons.Outlined.Report,
        selected = state.selectedFolder == MailFolder.SPAM,
        onClick = { onSelectFolder(MailFolder.SPAM, null, null); onClose() },
      )
      MailAiDrawerPillItem(
        label = MailFolder.TRASH.titleVi,
        icon = Icons.Outlined.Delete,
        selected = state.selectedFolder == MailFolder.TRASH,
        onClick = { onSelectFolder(MailFolder.TRASH, null, null); onClose() },
      )

      if (userLabels.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        userLabels.forEach { label: MailLabel ->
          MailAiDrawerPillItem(
            label = label.name,
            icon = Icons.AutoMirrored.Outlined.Label,
            selected = state.selectedFolder == MailFolder.CUSTOM && state.selectedCustomLabelId == label.id,
            countText = if (label.unreadCount > 0) label.unreadCount.toString() else null,
            onClick = { onSelectFolder(MailFolder.CUSTOM, label.id, label.name); onClose() },
          )
        }
      }
      if (state.activeAccount != null) {
        MailAiDrawerPillItem(
          label = "Tạo nhãn mới",
          icon = Icons.Filled.Add,
          selected = false,
          onClick = { showCreateLabelDialog = true },
          testTag = "drawer_create_label",
        )
      }

      Spacer(Modifier.height(8.dp))
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      Spacer(Modifier.height(6.dp))

      MailAiDrawerPillItem(
        label = "Cài đặt",
        icon = Icons.Outlined.Settings,
        selected = false,
        onClick = { onClose(); onOpenSettings() },
        testTag = "drawer_settings",
      )
      MailAiDrawerPillItem(
        label = "About",
        icon = Icons.Outlined.Info,
        selected = false,
        onClick = { onClose(); onOpenAbout() },
        testTag = "drawer_about",
      )
      Spacer(Modifier.height(16.dp))
    }
  }

  if (showCreateLabelDialog) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { showCreateLabelDialog = false },
      title = { Text("Tạo nhãn mới") },
      text = {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          label = { Text("Tên nhãn") },
          singleLine = true,
        )
      },
      confirmButton = {
        TextButton(onClick = {
          if (name.isNotBlank()) onCreateLabel(name.trim())
          showCreateLabelDialog = false
        }) { Text("Tạo") }
      },
      dismissButton = {
        TextButton(onClick = { showCreateLabelDialog = false }) { Text("Hủy") }
      },
    )
  }
}
