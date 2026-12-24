package com.nexo.mailai.feature.inbox.impl

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Star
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
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.common.FollowUpState
import com.nexo.mailai.core.common.MailSafetyRules
import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.designsystem.EmptyStateView
import com.nexo.mailai.core.designsystem.MailAiDrawerPillItem
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.MintBadge
import com.nexo.mailai.core.designsystem.SenderAvatar
import com.nexo.mailai.core.model.MailFolder
import com.nexo.mailai.core.model.MailLabel
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.OutboxItem
import com.nexo.mailai.core.model.SwipeAction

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
  state: InboxUiState,
  onEvent: (InboxUiEvent) -> Unit,
  onOpenThread: (String, String) -> Unit,
  onOpenCompose: () -> Unit,
  onReLogin: (String?) -> Unit,
  modifier: Modifier = Modifier,
) {
  val listState = rememberLazyListState()
  val shouldLoadMore by remember(state.nextPageToken, state.isLoadingMore) {
    derivedStateOf {
      val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
      val total = listState.layoutInfo.totalItemsCount
      !state.nextPageToken.isNullOrBlank() && !state.isLoadingMore && total > 0 && lastVisible >= total - 4
    }
  }
  LaunchedEffect(shouldLoadMore) {
    if (shouldLoadMore) onEvent(InboxUiEvent.LoadMore)
  }

  val sectionTitle = when {
    state.searchQuery.isNotBlank() -> "Kết quả tìm kiếm"
    state.selectedFolder == MailFolder.CUSTOM && !state.selectedCustomLabelName.isNullOrBlank() ->
      state.selectedCustomLabelName
    else -> state.selectedFolder.titleVi
  }

  val accountEmail = state.activeAccount?.email.orEmpty()
  val followUpByThreadId = remember(state.threads, accountEmail) {
    state.threads.mapNotNull { t ->
      val hasPromo = "CATEGORY_PROMOTIONS" in t.labelIds || "CATEGORY_SOCIAL" in t.labelIds
      val status = MailSafetyRules.classifyFollowUp(
        lastSenderEmail = t.senderEmail,
        accountEmail = accountEmail,
        lastTimestampMs = t.timestampMs,
        hasUnsubscribe = hasPromo,
      )
      status?.let { t.threadId to it }
    }.toMap()
  }
  val needsReplyCount = remember(followUpByThreadId) { followUpByThreadId.values.count { it == FollowUpState.NEEDS_REPLY } }
  val awaitingReplyCount = remember(followUpByThreadId) { followUpByThreadId.values.count { it == FollowUpState.AWAITING_REPLY } }
  val visibleThreads = remember(state.threads, state.followUpFilter, followUpByThreadId) {
    val filter = state.followUpFilter ?: return@remember state.threads
    state.threads.filter { followUpByThreadId[it.threadId] == filter }
  }
  val showNlSearchHelper = remember(state.searchQuery, state.translatedGmailQuery, state.nlQueryError, state.isTranslatingQuery) {
    state.isTranslatingQuery ||
      state.translatedGmailQuery != null ||
      state.nlQueryError != null ||
      MailSafetyRules.looksLikeNaturalLanguageQuery(state.searchQuery)
  }

  Box(modifier = modifier.fillMaxSize()) {
    if (state.activeAccount == null) {
      EmptyStateView(
        icon = Icons.Outlined.Mail,
        title = "Chưa kết nối tài khoản Gmail",
        subtitle = "Đăng nhập tài khoản Google để đồng bộ hộp thư, tóm tắt email bằng AI và soạn thư. Bạn vẫn có thể dùng Trợ lý AI và Tìm kiếm Web mà không cần đăng nhập.",
        action = {
          Button(
            onClick = { onReLogin(null) },
            modifier = Modifier.testTag("inbox_sign_in_button"),
          ) {
            Text("Đăng nhập với Google")
          }
        },
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      PullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = { onEvent(InboxUiEvent.Refresh) },
        modifier = Modifier.fillMaxSize(),
      ) {
        if (state.selectedFolder == MailFolder.OUTBOX) {
          OutboxListContent(
            items = state.outboxItems,
            onRetryAll = { onEvent(InboxUiEvent.RetryOutbox) },
            onDelete = { onEvent(InboxUiEvent.DeleteOutboxItem(it)) },
          )
        } else {
        LazyColumn(
          state = listState,
          contentPadding = PaddingValues(bottom = 96.dp),
          modifier = Modifier.fillMaxSize(),
        ) {
          if (state.isSelectionMode) {
            stickyHeader(key = "selection_bar") {
              BulkSelectionBar(
                selectedCount = state.selectedThreadIds.size,
                labels = state.labels.filter { it.type == "user" },
                onCancel = { onEvent(InboxUiEvent.ClearSelection) },
                onSelectAll = { onEvent(InboxUiEvent.SelectAllVisible) },
                onArchive = { onEvent(InboxUiEvent.BulkArchive) },
                onMarkRead = { onEvent(InboxUiEvent.BulkMarkRead) },
                onTrash = { onEvent(InboxUiEvent.BulkTrash) },
                onApplyLabel = { id, name -> onEvent(InboxUiEvent.BulkApplyLabel(id, name)) },
              )
            }
          }
          item(key = "section_header") {
            Text(
              text = sectionTitle,
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 6.dp),
            )
          }

          // G7 Natural-Language Gmail Search chip & editable translated query card
          if (showNlSearchHelper) {
            item(key = "nl_search_helper") {
              var editableQuery by remember(state.translatedGmailQuery) {
                mutableStateOf(state.translatedGmailQuery.orEmpty())
              }
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                if (state.translatedGmailQuery == null) {
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(
                      onClick = { onEvent(InboxUiEvent.TranslateNaturalSearch) },
                      enabled = !state.isTranslatingQuery,
                      leadingIcon = {
                        if (state.isTranslatingQuery) {
                          CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                          Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp), tint = MailAiPalette.MintBadge)
                        }
                      },
                      label = { Text(if (state.isTranslatingQuery) "Đang hiểu câu hỏi…" else "Hiểu theo AI") },
                      modifier = Modifier.testTag("inbox_nl_search_chip"),
                    )
                    state.nlQueryError?.let { err ->
                      Text(err, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                  }
                } else {
                  Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("inbox_nl_query_card"),
                  ) {
                    Column(
                      modifier = Modifier.padding(12.dp),
                      verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                      Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(6.dp))
                        Text("Cú pháp Gmail đề xuất", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onEvent(InboxUiEvent.ClearTranslatedQuery) }) {
                          Icon(Icons.Filled.Close, contentDescription = "Đóng gợi ý tìm kiếm")
                        }
                      }
                      OutlinedTextField(
                        value = editableQuery,
                        onValueChange = { editableQuery = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("inbox_nl_query_input"),
                      )
                      Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        Button(
                          onClick = { onEvent(InboxUiEvent.ApplyTranslatedQuery(editableQuery)) },
                          enabled = editableQuery.isNotBlank(),
                          modifier = Modifier.testTag("inbox_nl_query_apply"),
                        ) {
                          Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                          Spacer(Modifier.width(6.dp))
                          Text("Tìm kiếm")
                        }
                      }
                    }
                  }
                }
              }
            }
          }

          // G6 Follow-up filter chips
          if (state.searchQuery.isBlank() && (needsReplyCount > 0 || awaitingReplyCount > 0 || state.followUpFilter != null)) {
            item(key = "followup_filter_chips") {
              Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                  .fillMaxWidth()
                  .horizontalScroll(rememberScrollState())
                  .padding(horizontal = 16.dp, vertical = 4.dp),
              ) {
                FilterChip(
                  selected = state.followUpFilter == null,
                  onClick = { onEvent(InboxUiEvent.SetFollowUpFilter(null)) },
                  label = { Text("Tất cả") },
                  modifier = Modifier.testTag("followup_chip_all"),
                )
                FilterChip(
                  selected = state.followUpFilter == FollowUpState.NEEDS_REPLY,
                  onClick = {
                    val next = if (state.followUpFilter == FollowUpState.NEEDS_REPLY) null else FollowUpState.NEEDS_REPLY
                    onEvent(InboxUiEvent.SetFollowUpFilter(next))
                  },
                  label = { Text("Cần trả lời ($needsReplyCount)") },
                  modifier = Modifier.testTag("followup_chip_needs_reply"),
                )
                FilterChip(
                  selected = state.followUpFilter == FollowUpState.AWAITING_REPLY,
                  onClick = {
                    val next = if (state.followUpFilter == FollowUpState.AWAITING_REPLY) null else FollowUpState.AWAITING_REPLY
                    onEvent(InboxUiEvent.SetFollowUpFilter(next))
                  },
                  label = { Text("Chờ phản hồi ($awaitingReplyCount)") },
                  modifier = Modifier.testTag("followup_chip_awaiting_reply"),
                )
              }
            }
          }

          if (state.errorMessage != null) {
            item(key = "error_banner") {
              Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 16.dp, vertical = 6.dp),
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  modifier = Modifier.padding(14.dp),
                ) {
                  Text(
                    text = state.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f),
                  )
                  Spacer(Modifier.width(8.dp))
                  if (state.isAuthError) {
                    TextButton(onClick = { onReLogin(state.activeAccount?.email) }) {
                      Text("Đăng nhập lại")
                    }
                  } else {
                    TextButton(onClick = { onEvent(InboxUiEvent.Refresh) }) {
                      Text("Thử lại")
                    }
                  }
                }
              }
            }
          }

          if (state.selectedFolder == MailFolder.PRIMARY && state.searchQuery.isBlank() && state.promosUnreadCount > 0) {
            item(key = "promotions_row") {
              PromotionsRow(
                unreadCount = state.promosUnreadCount,
                preview = state.promosPreview.ifBlank { "Thư ưu đãi và bản tin mới" },
                onClick = { onEvent(InboxUiEvent.SelectFolder(MailFolder.PROMOTIONS)) },
              )
            }
          }

          if (visibleThreads.isEmpty() && !state.isRefreshing) {
            item(key = "empty") {
              Box(modifier = Modifier.fillParentMaxHeight(0.65f)) {
                EmptyStateView(
                  icon = Icons.Outlined.Inbox,
                  title = if (state.followUpFilter != null) {
                    "Không có thư nào thuộc mục ${state.followUpFilter.labelVi}"
                  } else {
                    "Không có thư trong $sectionTitle"
                  },
                  subtitle = "Kéo xuống để làm mới hoặc thử tìm kiếm khác.",
                )
              }
            }
          } else {
            items(
              items = visibleThreads,
              key = { "${it.accountId}:${it.threadId}" },
            ) { thread ->
              val isSelected = thread.threadId in state.selectedThreadIds
              SwipeableThreadRow(
                thread = thread,
                followUpState = followUpByThreadId[thread.threadId],
                isSelected = isSelected,
                selectionMode = state.isSelectionMode,
                swipeLeft = state.swipeLeft,
                swipeRight = state.swipeRight,
                onClick = {
                  if (state.isSelectionMode) onEvent(InboxUiEvent.ToggleSelectThread(thread.threadId))
                  else onOpenThread(thread.accountId, thread.threadId)
                },
                onLongClick = { onEvent(InboxUiEvent.ToggleSelectThread(thread.threadId)) },
                onToggleStar = { onEvent(InboxUiEvent.ToggleStar(thread)) },
                onSwipe = { action -> onEvent(InboxUiEvent.PerformSwipe(thread, action)) },
              )
            }
          }

          if (state.isLoadingMore) {
            item(key = "loading_more") {
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(16.dp),
              ) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
              }
            }
          }
        }
      }
    }
    }

    if (state.activeAccount != null) {
      ExtendedFloatingActionButton(
        onClick = onOpenCompose,
        icon = {
          Icon(
            imageVector = Icons.Filled.Edit,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
          )
        },
        text = { Text("Soạn thư", style = MaterialTheme.typography.labelLarge) },
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
          .align(Alignment.BottomEnd)
          .padding(end = 16.dp, bottom = 16.dp)
          .testTag("compose_fab"),
      )
    }
  }
}

@Composable
private fun PromotionsRow(
  unreadCount: Int,
  preview: String,
  onClick: () -> Unit,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(horizontal = 16.dp, vertical = 12.dp)
      .testTag("promotions_banner_row"),
  ) {
    Box(
      contentAlignment = Alignment.Center,
      modifier = Modifier.size(40.dp),
    ) {
      Icon(
        imageVector = Icons.Outlined.LocalOffer,
        contentDescription = null,
        tint = MailAiPalette.MintBadge,
        modifier = Modifier.size(24.dp),
      )
    }
    Spacer(Modifier.width(16.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = "Quảng cáo",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = preview,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Spacer(Modifier.width(12.dp))
    MintBadge(text = "$unreadCount mới")
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun SwipeableThreadRow(
  thread: MailThreadSummary,
  followUpState: FollowUpState? = null,
  isSelected: Boolean = false,
  selectionMode: Boolean = false,
  swipeLeft: SwipeAction,
  swipeRight: SwipeAction,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  onToggleStar: () -> Unit,
  onSwipe: (SwipeAction) -> Unit,
) {
  val dismissState = rememberSwipeToDismissBoxState(
    confirmValueChange = { value ->
      if (selectionMode) return@rememberSwipeToDismissBoxState false
      when (value) {
        SwipeToDismissBoxValue.EndToStart -> {
          if (swipeLeft != SwipeAction.NONE) onSwipe(swipeLeft)
          false
        }
        SwipeToDismissBoxValue.StartToEnd -> {
          if (swipeRight != SwipeAction.NONE) onSwipe(swipeRight)
          false
        }
        SwipeToDismissBoxValue.Settled -> false
      }
    },
  )

  SwipeToDismissBox(
    state = dismissState,
    enableDismissFromStartToEnd = !selectionMode,
    enableDismissFromEndToStart = !selectionMode,
    backgroundContent = {
      val direction = dismissState.dismissDirection
      val isRight = direction == SwipeToDismissBoxValue.StartToEnd
      val action = if (isRight) swipeRight else swipeLeft
      val icon = when (action) {
        SwipeAction.ARCHIVE -> Icons.Filled.Archive
        SwipeAction.TOGGLE_READ -> Icons.Filled.MarkEmailRead
        SwipeAction.STAR -> Icons.Filled.Star
        SwipeAction.TRASH -> Icons.Filled.DeleteOutline
        SwipeAction.NONE -> Icons.Filled.Archive
      }
      Box(
        contentAlignment = if (isRight) Alignment.CenterStart else Alignment.CenterEnd,
        modifier = Modifier
          .fillMaxSize()
          .background(MaterialTheme.colorScheme.secondaryContainer)
          .padding(horizontal = 24.dp),
      ) {
        if (action != SwipeAction.NONE && direction != SwipeToDismissBoxValue.Settled) {
          Icon(icon, contentDescription = action.labelVi, tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
      }
    },
  ) {
    val rowBg = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.background
    Row(
      verticalAlignment = Alignment.Top,
      modifier = Modifier
        .fillMaxWidth()
        .background(rowBg)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)
        .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)
        .testTag("mail_row_${thread.threadId}"),
    ) {
      if (isSelected) {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier.size(40.dp),
        ) {
          Icon(
            imageVector = Icons.Filled.CheckCircle,
            contentDescription = "Đã chọn",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(32.dp),
          )
        }
      } else {
        SenderAvatar(name = thread.senderName, colorIndex = thread.avatarColorIndex, size = 40.dp)
      }
      Spacer(Modifier.width(16.dp))
      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = thread.senderName + if (thread.messageCount > 1) " (${thread.messageCount})" else "",
            style = MaterialTheme.typography.titleSmall.copy(
              fontWeight = if (thread.isUnread) FontWeight.Bold else FontWeight.Medium,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          Spacer(Modifier.width(8.dp))
          Text(
            text = formatMailTimestamp(thread.timestampMs),
            style = MaterialTheme.typography.labelSmall.copy(
              fontWeight = if (thread.isUnread) FontWeight.Bold else FontWeight.Normal,
            ),
            color = if (thread.isUnread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(Modifier.height(2.dp))
        Text(
          text = thread.subject,
          style = MaterialTheme.typography.bodyMedium.copy(
            fontWeight = if (thread.isUnread) FontWeight.SemiBold else FontWeight.Normal,
          ),
          color = if (thread.isUnread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = thread.snippet,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (followUpState != null) {
          Spacer(Modifier.height(4.dp))
          Surface(
            color = if (followUpState == FollowUpState.NEEDS_REPLY) {
              MaterialTheme.colorScheme.tertiaryContainer
            } else {
              MaterialTheme.colorScheme.secondaryContainer
            },
            shape = RoundedCornerShape(8.dp),
          ) {
            Text(
              text = followUpState.labelVi,
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
              color = if (followUpState == FollowUpState.NEEDS_REPLY) {
                MaterialTheme.colorScheme.onTertiaryContainer
              } else {
                MaterialTheme.colorScheme.onSecondaryContainer
              },
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
          }
        }
      }
      IconButton(
        onClick = onToggleStar,
        modifier = Modifier.padding(top = 12.dp),
      ) {
        Icon(
          imageVector = if (thread.isStarred) Icons.Filled.Star else Icons.Outlined.StarOutline,
          contentDescription = if (thread.isStarred) "Bỏ gắn dấu sao" else "Gắn dấu sao",
          tint = if (thread.isStarred) MailAiPalette.WarningAmber else MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(22.dp),
        )
      }
    }
  }
}

@Composable
private fun OutboxListContent(
  items: List<OutboxItem>,
  onRetryAll: () -> Unit,
  onDelete: (String) -> Unit,
) {
  if (items.isEmpty()) {
    EmptyStateView(
      icon = Icons.Outlined.Outbox,
      title = "Hộp thư đi trống",
      subtitle = "Các thư chưa gửi được khi mất mạng sẽ nằm ở đây và tự gửi lại khi bạn nhấn Gửi lại.",
    )
    return
  }
  LazyColumn(
    contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
    modifier = Modifier.fillMaxSize(),
  ) {
    item {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          "Đang chờ gửi (${items.size})",
          style = MaterialTheme.typography.titleSmall,
          modifier = Modifier.weight(1f),
        )
        Button(onClick = onRetryAll) {
          Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Gửi lại")
        }
      }
    }
    items(items, key = { it.id }) { item ->
      Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          verticalAlignment = Alignment.Top,
          modifier = Modifier.padding(14.dp),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Filled.Send,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
          )
          Spacer(Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = item.subject.ifBlank { "(Không có tiêu đề)" },
              style = MaterialTheme.typography.titleSmall,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = "Đến: ${item.to.joinToString(", ")}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            val schedLabel = if (item.scheduledAtMs > System.currentTimeMillis()) {
              " · Hẹn gửi ${formatMailTimestamp(item.scheduledAtMs)}"
            } else ""
            Text(
              text = "${item.status.name}$schedLabel${item.lastError?.let { " · $it" } ?: ""}",
              style = MaterialTheme.typography.labelSmall,
              color = if (item.status.name == "FAILED") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          IconButton(onClick = { onDelete(item.id) }) {
            Icon(Icons.Filled.DeleteOutline, contentDescription = "Xóa thư chờ")
          }
        }
      }
    }
  }
}

@Composable
private fun BulkSelectionBar(
  selectedCount: Int,
  labels: List<MailLabel>,
  onCancel: () -> Unit,
  onSelectAll: () -> Unit,
  onArchive: () -> Unit,
  onMarkRead: () -> Unit,
  onTrash: () -> Unit,
  onApplyLabel: (String, String) -> Unit,
) {
  var showLabelPicker by remember { mutableStateOf(false) }
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
    tonalElevation = 4.dp,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
      IconButton(onClick = onCancel, modifier = Modifier.testTag("bulk_cancel_button")) {
        Icon(Icons.Filled.Close, contentDescription = "Hủy chọn")
      }
      Text(
        text = "$selectedCount đã chọn",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        modifier = Modifier.weight(1f),
      )
      IconButton(onClick = onSelectAll) {
        Icon(Icons.Filled.SelectAll, contentDescription = "Chọn tất cả")
      }
      IconButton(onClick = onArchive, modifier = Modifier.testTag("bulk_archive_button")) {
        Icon(Icons.Filled.Archive, contentDescription = "Lưu trữ")
      }
      IconButton(onClick = onMarkRead, modifier = Modifier.testTag("bulk_mark_read_button")) {
        Icon(Icons.Filled.MarkEmailRead, contentDescription = "Đánh dấu đã đọc")
      }
      if (labels.isNotEmpty()) {
        IconButton(onClick = { showLabelPicker = true }) {
          Icon(Icons.AutoMirrored.Outlined.Label, contentDescription = "Gắn nhãn")
        }
      }
      IconButton(onClick = onTrash, modifier = Modifier.testTag("bulk_trash_button")) {
        Icon(Icons.Filled.DeleteOutline, contentDescription = "Xóa")
      }
    }
  }
  if (showLabelPicker) {
    AlertDialog(
      onDismissRequest = { showLabelPicker = false },
      title = { Text("Gắn nhãn hàng loạt") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          labels.forEach { label ->
            TextButton(
              onClick = {
                showLabelPicker = false
                onApplyLabel(label.id, label.name)
              },
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text(label.name, modifier = Modifier.fillMaxWidth())
            }
          }
        }
      },
      confirmButton = {},
      dismissButton = { TextButton(onClick = { showLabelPicker = false }) { Text("Đóng") } },
    )
  }
}
