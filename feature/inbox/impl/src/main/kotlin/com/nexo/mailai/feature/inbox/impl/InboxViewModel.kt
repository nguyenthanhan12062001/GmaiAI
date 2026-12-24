package com.nexo.mailai.feature.inbox.impl

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexo.mailai.core.common.FollowUpState
import com.nexo.mailai.core.common.isAuthError
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.model.MailAccount
import com.nexo.mailai.core.model.MailFolder
import com.nexo.mailai.core.model.MailLabel
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.OutboxItem
import com.nexo.mailai.core.model.SwipeAction
import com.nexo.mailai.feature.assistant.api.AiTextHelper
import com.nexo.mailai.feature.auth.api.AuthRepository
import com.nexo.mailai.feature.inbox.api.MailRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class InboxUiState(
  val activeAccount: MailAccount? = null,
  val accounts: List<MailAccount> = emptyList(),
  val selectedFolder: MailFolder = MailFolder.PRIMARY,
  val selectedCustomLabelId: String? = null,
  val selectedCustomLabelName: String? = null,
  val searchQuery: String = "",
  val threads: List<MailThreadSummary> = emptyList(),
  val labels: List<MailLabel> = emptyList(),
  val outboxItems: List<OutboxItem> = emptyList(),
  val promosUnreadCount: Int = 0,
  val promosPreview: String = "",
  val allMailTotalCount: Int = 0,
  val pendingOutboxCount: Int = 0,
  val swipeLeft: SwipeAction = SwipeAction.ARCHIVE,
  val swipeRight: SwipeAction = SwipeAction.TOGGLE_READ,
  val isRefreshing: Boolean = false,
  val isLoadingMore: Boolean = false,
  val nextPageToken: String? = null,
  val errorMessage: String? = null,
  val isAuthError: Boolean = false,
  val selectedThreadIds: Set<String> = emptySet(),
  // G6 Follow-up filter
  val followUpFilter: FollowUpState? = null,
  // G7 Natural-language Gmail search
  val isTranslatingQuery: Boolean = false,
  val translatedGmailQuery: String? = null,
  val nlQueryError: String? = null,
) {
  val isSelectionMode: Boolean get() = selectedThreadIds.isNotEmpty()
}

sealed interface InboxUiEvent {
  data class SelectFolder(val folder: MailFolder, val customLabelId: String? = null, val customLabelName: String? = null) : InboxUiEvent
  data class SearchChanged(val query: String) : InboxUiEvent
  data object Refresh : InboxUiEvent
  data object LoadMore : InboxUiEvent
  data class ToggleStar(val thread: MailThreadSummary) : InboxUiEvent
  data class PerformSwipe(val thread: MailThreadSummary, val action: SwipeAction) : InboxUiEvent
  data class CreateLabel(val name: String) : InboxUiEvent
  data object RetryOutbox : InboxUiEvent
  data class DeleteOutboxItem(val id: String) : InboxUiEvent
  data object DismissError : InboxUiEvent
  // Bulk selection (1.4)
  data class ToggleSelectThread(val threadId: String) : InboxUiEvent
  data object SelectAllVisible : InboxUiEvent
  data object ClearSelection : InboxUiEvent
  data object BulkArchive : InboxUiEvent
  data object BulkTrash : InboxUiEvent
  data object BulkMarkRead : InboxUiEvent
  data class BulkApplyLabel(val labelId: String, val labelName: String) : InboxUiEvent
  data class UndoAction(val token: String) : InboxUiEvent
  // G6 & G7
  data class SetFollowUpFilter(val filter: FollowUpState?) : InboxUiEvent
  data object TranslateNaturalSearch : InboxUiEvent
  data class ApplyTranslatedQuery(val query: String) : InboxUiEvent
  data object ClearTranslatedQuery : InboxUiEvent
}

sealed interface InboxEffect {
  data class ShowMessage(val text: String) : InboxEffect
  data class ShowUndo(val text: String, val undoToken: String) : InboxEffect
  data class RequireReLogin(val email: String?) : InboxEffect
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class InboxViewModel @Inject constructor(
  private val authRepo: AuthRepository,
  private val mailRepo: MailRepository,
  private val prefs: UserPreferencesDataSource,
  private val aiTextHelper: AiTextHelper,
) : ViewModel() {

  private val _uiState = MutableStateFlow(InboxUiState())
  val uiState: StateFlow<InboxUiState> = _uiState.asStateFlow()

  private val _effects = Channel<InboxEffect>(Channel.BUFFERED)
  val effects = _effects.receiveAsFlow()

  private val folderFlow = MutableStateFlow(MailFolder.PRIMARY to (null as String?))
  private var searchJob: Job? = null
  private val undoCallbacks = linkedMapOf<String, suspend () -> Unit>()

  init {
    viewModelScope.launch {
      combine(authRepo.activeAccount, authRepo.accounts, prefs.preferences) { active, all, pref ->
        Triple(active, all, pref)
      }.collect { (active, all, pref) ->
        val changed = active?.accountId != _uiState.value.activeAccount?.accountId
        _uiState.update {
          it.copy(
            activeAccount = active,
            accounts = all,
            swipeLeft = pref.swipeLeftAction,
            swipeRight = pref.swipeRightAction,
          )
        }
        if (active != null && changed) {
          refreshInternal(active.accountId, showSpinner = true, refreshLabels = true)
        }
      }
    }

    viewModelScope.launch {
      combine(authRepo.activeAccount, folderFlow) { active, pair ->
        active?.accountId to pair
      }.flatMapLatest { (accountId, pair) ->
        if (accountId == null) flowOf(emptyList())
        else mailRepo.observeThreads(accountId, folderStorageKey(pair.first, pair.second))
      }.collect { list ->
        _uiState.update { it.copy(threads = list) }
      }
    }

    viewModelScope.launch {
      authRepo.activeAccount.flatMapLatest { active ->
        if (active == null) flowOf(emptyList()) else mailRepo.observeLabels(active.accountId)
      }.collect { labels ->
        val promo = labels.firstOrNull { it.id == "CATEGORY_PROMOTIONS" }
        val allCount = labels.firstOrNull { it.id == "INBOX" }?.totalCount ?: 0
        _uiState.update {
          it.copy(
            labels = labels,
            promosUnreadCount = promo?.unreadCount ?: 0,
            allMailTotalCount = labels.filter { l -> l.type == "system" && l.id in setOf("INBOX", "SENT", "DRAFT") }
              .sumOf { l -> l.totalCount }.ifZero(allCount),
          )
        }
      }
    }

    viewModelScope.launch {
      authRepo.activeAccount.flatMapLatest { active ->
        if (active == null) flowOf(emptyList()) else mailRepo.observeOutbox(active.accountId)
      }.collect { items ->
        _uiState.update { it.copy(outboxItems = items, pendingOutboxCount = items.size) }
      }
    }
  }

  private fun Int.ifZero(fallback: Int): Int = if (this == 0) fallback else this

  fun onEvent(event: InboxUiEvent) {
    val accountId = _uiState.value.activeAccount?.accountId
    when (event) {
      is InboxUiEvent.SelectFolder -> {
        _uiState.update {
          it.copy(
            selectedFolder = event.folder,
            selectedCustomLabelId = event.customLabelId,
            selectedCustomLabelName = event.customLabelName,
            searchQuery = "",
            nextPageToken = null,
            errorMessage = null,
            isAuthError = false,
            followUpFilter = null,
            translatedGmailQuery = null,
            nlQueryError = null,
          )
        }
        folderFlow.value = event.folder to event.customLabelId
        if (accountId != null) {
          refreshInternal(accountId, showSpinner = true, refreshLabels = false)
        }
      }
      is InboxUiEvent.SearchChanged -> {
        _uiState.update {
          it.copy(
            searchQuery = event.query,
            translatedGmailQuery = null,
            nlQueryError = null,
          )
        }
        searchJob?.cancel()
        if (accountId != null) {
          searchJob = viewModelScope.launch {
            delay(380)
            refreshInternal(accountId, showSpinner = true, refreshLabels = false)
          }
        }
      }
      InboxUiEvent.Refresh -> if (accountId != null) {
        refreshInternal(accountId, showSpinner = true, refreshLabels = true)
      }
      InboxUiEvent.LoadMore -> {
        val token = _uiState.value.nextPageToken
        if (accountId != null && !token.isNullOrBlank() && !_uiState.value.isLoadingMore) {
          loadMoreInternal(accountId, token)
        }
      }
      is InboxUiEvent.ToggleStar -> if (accountId != null) {
        viewModelScope.launch {
          mailRepo.setStarred(accountId, event.thread.threadId, !event.thread.isStarred)
            .onFailure { handleError(it) }
        }
      }
      is InboxUiEvent.PerformSwipe -> if (accountId != null) {
        performSwipe(accountId, event.thread, event.action)
      }
      is InboxUiEvent.CreateLabel -> if (accountId != null && event.name.isNotBlank()) {
        viewModelScope.launch {
          mailRepo.createLabel(accountId, event.name)
            .onSuccess {
              mailRepo.refreshLabels(accountId)
              _effects.send(InboxEffect.ShowMessage("Đã tạo nhãn \"${it.name}\""))
            }
            .onFailure { handleError(it) }
        }
      }
      InboxUiEvent.RetryOutbox -> if (accountId != null) {
        viewModelScope.launch {
          mailRepo.flushOutbox(accountId)
            .onSuccess { sent ->
              _effects.send(
                InboxEffect.ShowMessage(
                  if (sent > 0) "Đã gửi $sent thư từ Hộp thư đi" else "Chưa gửi được thư chờ. Kiểm tra kết nối mạng.",
                ),
              )
            }
            .onFailure { handleError(it) }
        }
      }
      is InboxUiEvent.DeleteOutboxItem -> viewModelScope.launch {
        mailRepo.deleteOutboxItem(event.id)
      }
      InboxUiEvent.DismissError -> _uiState.update { it.copy(errorMessage = null, isAuthError = false) }
      is InboxUiEvent.ToggleSelectThread -> _uiState.update { st ->
        val next = st.selectedThreadIds.toMutableSet()
        if (!next.add(event.threadId)) next.remove(event.threadId)
        st.copy(selectedThreadIds = next)
      }
      InboxUiEvent.SelectAllVisible -> _uiState.update { st ->
        st.copy(selectedThreadIds = st.threads.map { it.threadId }.toSet())
      }
      InboxUiEvent.ClearSelection -> _uiState.update { it.copy(selectedThreadIds = emptySet()) }
      InboxUiEvent.BulkArchive -> if (accountId != null) performBulkArchive(accountId)
      InboxUiEvent.BulkTrash -> if (accountId != null) performBulkTrash(accountId)
      InboxUiEvent.BulkMarkRead -> if (accountId != null) performBulkMarkRead(accountId)
      is InboxUiEvent.BulkApplyLabel -> if (accountId != null) performBulkLabel(accountId, event.labelId, event.labelName)
      is InboxUiEvent.UndoAction -> {
        val cb = undoCallbacks.remove(event.token) ?: return
        viewModelScope.launch {
          cb()
          if (accountId != null) refreshInternal(accountId, showSpinner = false, refreshLabels = false)
        }
      }
      is InboxUiEvent.SetFollowUpFilter -> _uiState.update { it.copy(followUpFilter = event.filter) }
      InboxUiEvent.TranslateNaturalSearch -> {
        val raw = _uiState.value.searchQuery.trim()
        if (raw.isNotBlank() && !_uiState.value.isTranslatingQuery) {
          viewModelScope.launch {
            _uiState.update { it.copy(isTranslatingQuery = true, nlQueryError = null) }
            val p = prefs.preferences.first()
            aiTextHelper.translateSearchQuery(raw, p.aiProvider, p.kiloModelId)
              .onSuccess { gmailQ ->
                _uiState.update {
                  it.copy(
                    isTranslatingQuery = false,
                    translatedGmailQuery = gmailQ.ifBlank { null },
                    nlQueryError = if (gmailQ.isBlank()) "Không dịch được truy vấn phù hợp." else null,
                  )
                }
              }
              .onFailure { err ->
                _uiState.update {
                  it.copy(
                    isTranslatingQuery = false,
                    nlQueryError = err.localizedMessage ?: "Không thể dịch tìm kiếm bằng AI.",
                  )
                }
              }
          }
        }
      }
      is InboxUiEvent.ApplyTranslatedQuery -> {
        val q = event.query.trim()
        if (q.isNotBlank()) {
          _uiState.update { it.copy(searchQuery = q, translatedGmailQuery = null, nlQueryError = null) }
          searchJob?.cancel()
          if (accountId != null) {
            refreshInternal(accountId, showSpinner = true, refreshLabels = false)
          }
        }
      }
      InboxUiEvent.ClearTranslatedQuery -> _uiState.update { it.copy(translatedGmailQuery = null, nlQueryError = null) }
    }
  }

  private fun registerUndo(action: suspend () -> Unit): String {
    val token = "undo_${System.nanoTime()}"
    if (undoCallbacks.size > 8) {
      undoCallbacks.remove(undoCallbacks.keys.first())
    }
    undoCallbacks[token] = action
    return token
  }

  private fun performBulkArchive(accountId: String) {
    val ids = _uiState.value.selectedThreadIds.toList()
    if (ids.isEmpty()) return
    _uiState.update { it.copy(selectedThreadIds = emptySet()) }
    viewModelScope.launch {
      ids.forEach { mailRepo.archiveThread(accountId, it) }
      val token = registerUndo {
        ids.forEach { mailRepo.modifyLabels(accountId, it, addLabelIds = listOf("INBOX"), removeLabelIds = emptyList()) }
      }
      _effects.send(InboxEffect.ShowUndo("Đã lưu trữ ${ids.size} cuộc trò chuyện", token))
    }
  }

  private fun performBulkTrash(accountId: String) {
    val ids = _uiState.value.selectedThreadIds.toList()
    if (ids.isEmpty()) return
    _uiState.update { it.copy(selectedThreadIds = emptySet()) }
    viewModelScope.launch {
      ids.forEach { mailRepo.trashThread(accountId, it) }
      val token = registerUndo {
        ids.forEach { mailRepo.untrashThread(accountId, it) }
      }
      _effects.send(InboxEffect.ShowUndo("Đã chuyển ${ids.size} thư vào Thùng rác", token))
    }
  }

  private fun performBulkMarkRead(accountId: String) {
    val ids = _uiState.value.selectedThreadIds.toList()
    if (ids.isEmpty()) return
    val previouslyUnread = _uiState.value.threads.filter { it.threadId in ids && it.isUnread }.map { it.threadId }
    _uiState.update { it.copy(selectedThreadIds = emptySet()) }
    viewModelScope.launch {
      ids.forEach { mailRepo.setUnread(accountId, it, false) }
      val token = registerUndo {
        previouslyUnread.forEach { mailRepo.setUnread(accountId, it, true) }
      }
      _effects.send(InboxEffect.ShowUndo("Đã đánh dấu đọc ${ids.size} thư", token))
    }
  }

  private fun performBulkLabel(accountId: String, labelId: String, labelName: String) {
    val ids = _uiState.value.selectedThreadIds.toList()
    if (ids.isEmpty()) return
    _uiState.update { it.copy(selectedThreadIds = emptySet()) }
    viewModelScope.launch {
      ids.forEach { mailRepo.modifyLabels(accountId, it, addLabelIds = listOf(labelId), removeLabelIds = emptyList()) }
      _effects.send(InboxEffect.ShowMessage("Đã gắn nhãn \"$labelName\" cho ${ids.size} thư"))
    }
  }

  private fun performSwipe(accountId: String, thread: MailThreadSummary, action: SwipeAction) {
    viewModelScope.launch {
      when (action) {
        SwipeAction.ARCHIVE -> mailRepo.archiveThread(accountId, thread.threadId)
          .onSuccess {
            val token = registerUndo {
              mailRepo.modifyLabels(accountId, thread.threadId, addLabelIds = listOf("INBOX"), removeLabelIds = emptyList())
            }
            _effects.send(InboxEffect.ShowUndo("Đã lưu trữ cuộc trò chuyện", token))
          }
          .onFailure { handleError(it) }
        SwipeAction.TOGGLE_READ -> mailRepo.setUnread(accountId, thread.threadId, !thread.isUnread)
          .onSuccess {
            val prev = thread.isUnread
            val token = registerUndo { mailRepo.setUnread(accountId, thread.threadId, prev) }
            _effects.send(
              InboxEffect.ShowUndo(if (thread.isUnread) "Đã đánh dấu đã đọc" else "Đã đánh dấu chưa đọc", token),
            )
          }
          .onFailure { handleError(it) }
        SwipeAction.STAR -> mailRepo.setStarred(accountId, thread.threadId, !thread.isStarred)
          .onFailure { handleError(it) }
        SwipeAction.TRASH -> mailRepo.trashThread(accountId, thread.threadId)
          .onSuccess {
            val token = registerUndo { mailRepo.untrashThread(accountId, thread.threadId) }
            _effects.send(InboxEffect.ShowUndo("Đã chuyển vào Thùng rác", token))
          }
          .onFailure { handleError(it) }
        SwipeAction.NONE -> Unit
      }
    }
  }

  private fun refreshInternal(accountId: String, showSpinner: Boolean, refreshLabels: Boolean) {
    val st = _uiState.value
    viewModelScope.launch {
      if (showSpinner) _uiState.update { it.copy(isRefreshing = true, errorMessage = null, isAuthError = false) }
      if (refreshLabels) mailRepo.refreshLabels(accountId)
      if (st.selectedFolder == MailFolder.PRIMARY && st.searchQuery.isBlank()) {
        runCatching {
          mailRepo.searchThreads(accountId, MailFolder.PROMOTIONS.gmailQuery, maxResults = 3)
            .getOrNull()?.let { promos ->
              val preview = promos.map { it.senderName }.distinct().take(3).joinToString(", ")
              _uiState.update { it.copy(promosPreview = preview) }
            }
        }
      }
      mailRepo.refreshFolder(
        accountId = accountId,
        folder = st.selectedFolder,
        customLabelId = st.selectedCustomLabelId,
        searchQuery = st.searchQuery,
        pageToken = null,
      ).onSuccess { next ->
        _uiState.update { it.copy(isRefreshing = false, nextPageToken = next) }
      }.onFailure { err ->
        _uiState.update { it.copy(isRefreshing = false) }
        handleError(err)
      }
    }
  }

  private fun loadMoreInternal(accountId: String, token: String) {
    val st = _uiState.value
    viewModelScope.launch {
      _uiState.update { it.copy(isLoadingMore = true) }
      mailRepo.refreshFolder(
        accountId = accountId,
        folder = st.selectedFolder,
        customLabelId = st.selectedCustomLabelId,
        searchQuery = st.searchQuery,
        pageToken = token,
      ).onSuccess { next ->
        _uiState.update { it.copy(isLoadingMore = false, nextPageToken = next) }
      }.onFailure { err ->
        _uiState.update { it.copy(isLoadingMore = false) }
        handleError(err)
      }
    }
  }

  private fun handleError(err: Throwable) {
    val authErr = err.isAuthError()
    _uiState.update {
      it.copy(
        errorMessage = err.localizedMessage ?: "Không thể tải dữ liệu Gmail.",
        isAuthError = authErr,
      )
    }
  }
}
