package com.nexo.mailai.feature.inbox.impl

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.common.FollowUpState
import com.nexo.mailai.core.common.MailSafetyRules
import com.nexo.mailai.core.designsystem.EmptyStateView
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.model.MailFolder

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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
