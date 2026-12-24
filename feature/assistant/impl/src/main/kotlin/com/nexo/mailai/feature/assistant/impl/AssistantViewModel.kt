package com.nexo.mailai.feature.assistant.impl

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexo.mailai.core.common.GUEST_ACCOUNT_ID
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MailAccount
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.QueuedUserMessage
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SideQuestionEntry
import com.nexo.mailai.core.model.TodoItem
import com.nexo.mailai.feature.auth.api.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject

data class AssistantUiState(
  val activeAccount: MailAccount? = null,
  val conversations: List<ChatConversation> = emptyList(),
  val activeConversation: ChatConversation? = null,
  val messages: List<ChatMessage> = emptyList(),
  val queuedMessages: List<QueuedUserMessage> = emptyList(),
  val streamingMessage: ChatMessage? = null,
  val isRunning: Boolean = false,
  val stallNotice: String? = null,
  val composerText: String = "",
  val drawerSearchQuery: String = "",
  val expandedToolDetail: Pair<String, String>? = null,
  val kiloModels: List<AiModelInfo> = emptyList(),
  val sideQuestions: List<SideQuestionEntry> = emptyList(),
  val showSideSheet: Boolean = false,
  val showKiloConsentDialog: Boolean = false,
  val inlineDraftStatus: Map<String, InlineDraftStatus> = emptyMap(),
  val accountMemories: List<AiMemoryItem> = emptyList(),
  val activeTodos: List<TodoItem> = emptyList(),
  val showTodoPill: Boolean = true,
  val searchDepth: SearchDepth = SearchDepth.STANDARD,
)

sealed interface AssistantUiEvent {
  data class SelectConversation(val id: String) : AssistantUiEvent
  data class OpenForThread(val threadId: String, val subject: String) : AssistantUiEvent
  data object NewConversation : AssistantUiEvent
  data class RenameConversation(val id: String, val newTitle: String) : AssistantUiEvent
  data class TogglePinConversation(val id: String, val pinned: Boolean) : AssistantUiEvent
  data class DeleteConversation(val id: String) : AssistantUiEvent
  data class UpdateDrawerSearch(val query: String) : AssistantUiEvent
  data class UpdateComposerText(val text: String) : AssistantUiEvent
  data object ImprovePrompt : AssistantUiEvent
  data class SendMessage(val steerImmediately: Boolean = false) : AssistantUiEvent
  data object StopRun : AssistantUiEvent
  data object RegenerateLast : AssistantUiEvent
  data class EditAndResend(val message: ChatMessage, val newText: String) : AssistantUiEvent
  data class ApproveAction(
    val messageId: String,
    val action: PendingAction,
    val overridePayloadJson: String? = null,
  ) : AssistantUiEvent
  data class DenyAction(val messageId: String, val action: PendingAction, val note: String) : AssistantUiEvent
  data class ApproveAllPending(val messageId: String, val actions: List<PendingAction>) : AssistantUiEvent
  data class SaveInlineDraft(
    val messageId: String,
    val artifact: AiArtifact,
    val to: String,
    val subject: String,
    val body: String,
  ) : AssistantUiEvent
  data class SendInlineDraft(
    val messageId: String,
    val artifact: AiArtifact,
    val to: String,
    val subject: String,
    val body: String,
  ) : AssistantUiEvent
  data class SelectProvider(val provider: AiProviderId) : AssistantUiEvent
  data object ConfirmKiloConsent : AssistantUiEvent
  data object DismissKiloConsent : AssistantUiEvent
  data class SelectModel(val modelId: String) : AssistantUiEvent
  data class SelectPersona(val persona: AiPersona) : AssistantUiEvent
  data class ToggleConversationMemory(val enabled: Boolean) : AssistantUiEvent
  data class RequestToolDetail(val stepId: String, val title: String) : AssistantUiEvent
  data object DismissToolDetail : AssistantUiEvent
  data object OpenSideSheet : AssistantUiEvent
  data object DismissSideSheet : AssistantUiEvent
  data class AskSideQuestion(val question: String) : AssistantUiEvent
  data class RemoveQueued(val id: String) : AssistantUiEvent
  data class EditQueued(val id: String, val newText: String) : AssistantUiEvent
  data class MoveQueued(val id: String, val delta: Int) : AssistantUiEvent
  data class SendQueuedNow(val id: String) : AssistantUiEvent
  data object ResumeInterruptedTask : AssistantUiEvent
  data object DismissInterruptedTask : AssistantUiEvent
  data class UpdateMemory(val item: AiMemoryItem) : AssistantUiEvent
  data class ToggleMemoryEnabled(val id: String, val enabled: Boolean) : AssistantUiEvent
  data class DeleteMemory(val id: String) : AssistantUiEvent
  data class NotifySnackbar(val message: String) : AssistantUiEvent
  data class SetSearchDepth(val depth: SearchDepth) : AssistantUiEvent
  data object DetachThread : AssistantUiEvent
}

sealed interface AssistantEffect {
  data class Snackbar(val message: String) : AssistantEffect
  data object RequestReLogin : AssistantEffect
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AssistantViewModel @Inject constructor(
  private val authRepository: AuthRepository,
  private val repository: AssistantRepositoryImpl,
  private val runManager: RunManager,
  private val todoStore: TodoStore,
  private val prefs: UserPreferencesDataSource,
  private val json: Json,
) : ViewModel() {

  private val activeConversationId = MutableStateFlow<String?>(null)
  private val _uiState = MutableStateFlow(AssistantUiState())
  val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()

  private val _effects = Channel<AssistantEffect>(Channel.BUFFERED)
  val effects = _effects.receiveAsFlow()

  private fun currentAccountId(): String = authRepository.activeAccount.value?.accountId ?: GUEST_ACCOUNT_ID

  init {
    viewModelScope.launch {
      authRepository.activeAccount.flatMapLatest { acc ->
        repository.observeConversations(acc?.accountId ?: GUEST_ACCOUNT_ID)
      }.combine(authRepository.activeAccount) { list, acc -> list to acc }
        .collect { (list, acc) ->
          _uiState.update { state ->
            val currentId = activeConversationId.value
            val chosen = list.firstOrNull { it.id == currentId } ?: list.firstOrNull()
            if (chosen != null && currentId != chosen.id) activeConversationId.value = chosen.id
            state.copy(
              activeAccount = acc,
              conversations = list,
              activeConversation = chosen,
            )
          }
        }
    }

    viewModelScope.launch {
      activeConversationId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else repository.observeMessages(id)
      }.collect { msgs ->
        _uiState.update { it.copy(messages = msgs) }
      }
    }

    viewModelScope.launch {
      activeConversationId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else repository.observeQueued(id)
      }.collect { queued ->
        _uiState.update { it.copy(queuedMessages = queued) }
      }
    }

    viewModelScope.launch {
      combine(activeConversationId, runManager.runs) { id, runs -> id?.let { runs[it] } }
        .collect { run ->
          _uiState.update {
            it.copy(
              isRunning = run?.isRunning == true,
              stallNotice = run?.stallNotice,
              streamingMessage = run?.streamingMessage,
            )
          }
        }
    }

    viewModelScope.launch {
      prefs.preferences.collect { p ->
        _uiState.update { it.copy(showTodoPill = p.showTodoPill, searchDepth = p.searchDepth) }
      }
    }

    viewModelScope.launch {
      authRepository.activeAccount.flatMapLatest { acc ->
        repository.observeMemories(acc?.accountId ?: GUEST_ACCOUNT_ID)
      }.collect { memories ->
        _uiState.update { it.copy(accountMemories = memories) }
      }
    }

    viewModelScope.launch {
      combine(todoStore.todos, todoStore.owner, activeConversationId) { todos, owner, activeId ->
        if (activeId != null && owner == activeId) todos else emptyList()
      }.collect { active ->
        _uiState.update { it.copy(activeTodos = active) }
      }
    }
  }

  fun onEvent(event: AssistantUiEvent) {
    when (event) {
      is AssistantUiEvent.SelectConversation -> {
        activeConversationId.value = event.id
        _uiState.update { it.copy(sideQuestions = emptyList()) }
      }
      is AssistantUiEvent.OpenForThread -> viewModelScope.launch {
        val conv = runManager.createNewConversation(currentAccountId(), event.threadId, event.subject)
        activeConversationId.value = conv.id
      }
      AssistantUiEvent.NewConversation -> viewModelScope.launch {
        val conv = runManager.createNewConversation(currentAccountId())
        activeConversationId.value = conv.id
        _uiState.update { it.copy(sideQuestions = emptyList()) }
      }
      is AssistantUiEvent.RenameConversation -> viewModelScope.launch {
        repository.renameConversation(event.id, event.newTitle)
      }
      is AssistantUiEvent.TogglePinConversation -> viewModelScope.launch {
        repository.setPinned(event.id, event.pinned)
      }
      is AssistantUiEvent.DeleteConversation -> viewModelScope.launch {
        runManager.stopRun(event.id)
        repository.deleteConversation(event.id)
        if (activeConversationId.value == event.id) activeConversationId.value = null
      }
      is AssistantUiEvent.UpdateDrawerSearch -> _uiState.update { it.copy(drawerSearchQuery = event.query) }
      is AssistantUiEvent.UpdateComposerText -> _uiState.update { it.copy(composerText = event.text) }
      AssistantUiEvent.ImprovePrompt -> _uiState.update {
        val hasThread = !it.activeConversation?.attachedThreadId.isNullOrBlank()
        it.copy(composerText = PromptImprover.improve(it.composerText, hasThread))
      }
      is AssistantUiEvent.SendMessage -> handleSend(event.steerImmediately)
      AssistantUiEvent.StopRun -> activeConversationId.value?.let { runManager.stopRun(it) }
      AssistantUiEvent.RegenerateLast -> {
        val convId = activeConversationId.value ?: return
        runManager.regenerateLast(convId, currentAccountId())
      }
      is AssistantUiEvent.EditAndResend -> {
        val convId = activeConversationId.value ?: return
        runManager.editAndResend(convId, currentAccountId(), event.message, event.newText)
      }
      is AssistantUiEvent.ApproveAction -> {
        val convId = activeConversationId.value ?: return
        updateInlineStatus(event.action.id, InlineDraftStatus(isBusy = true))
        runManager.resolvePendingAction(
          conversationId = convId,
          accountId = currentAccountId(),
          messageId = event.messageId,
          action = event.action,
          approve = true,
          overridePayloadJson = event.overridePayloadJson,
          onComplete = { res ->
            res.onSuccess {
              updateInlineStatus(event.action.id, null)
            }.onFailure { err ->
              updateInlineStatus(
                event.action.id,
                InlineDraftStatus(isBusy = false, message = err.message ?: "Thực hiện thất bại", isError = true),
              )
            }
          },
        )
      }
      is AssistantUiEvent.DenyAction -> {
        val convId = activeConversationId.value ?: return
        runManager.resolvePendingAction(convId, currentAccountId(), event.messageId, event.action, approve = false, denyNote = event.note)
      }
      is AssistantUiEvent.ApproveAllPending -> {
        val convId = activeConversationId.value ?: return
        val accId = currentAccountId()
        event.actions.forEach { a -> runManager.resolvePendingAction(convId, accId, event.messageId, a, approve = true) }
      }
      is AssistantUiEvent.SaveInlineDraft -> handleSaveInlineDraft(event)
      is AssistantUiEvent.SendInlineDraft -> handleSendInlineDraft(event)
      is AssistantUiEvent.SelectProvider -> handleSelectProvider(event.provider)
      AssistantUiEvent.ConfirmKiloConsent -> viewModelScope.launch {
        prefs.setAiProvider(AiProviderId.KILO_FREE, kiloConsent = true)
        _uiState.update { it.copy(showKiloConsentDialog = false) }
        switchConversationProvider(AiProviderId.KILO_FREE, KILO_DEFAULT_MODEL)
        loadKiloModels()
      }
      AssistantUiEvent.DismissKiloConsent -> _uiState.update { it.copy(showKiloConsentDialog = false) }
      is AssistantUiEvent.SelectModel -> viewModelScope.launch {
        val conv = _uiState.value.activeConversation ?: return@launch
        repository.upsertConversation(conv.copy(modelId = event.modelId))
        if (conv.providerId == AiProviderId.KILO_FREE) prefs.setKiloModel(event.modelId)
      }
      is AssistantUiEvent.SelectPersona -> viewModelScope.launch {
        val conv = _uiState.value.activeConversation ?: return@launch
        repository.upsertConversation(
          conv.copy(
            personaId = event.persona.id,
            personaSnapshotJson = json.encodeToString(event.persona),
            useMemory = event.persona.useMemory,
          ),
        )
      }
      is AssistantUiEvent.ToggleConversationMemory -> viewModelScope.launch {
        val conv = _uiState.value.activeConversation ?: return@launch
        repository.upsertConversation(conv.copy(useMemory = event.enabled))
      }
      is AssistantUiEvent.RequestToolDetail -> {
        val convId = activeConversationId.value ?: return
        val detail = runManager.requestToolDetail(convId, event.stepId)
        if (detail != null) {
          _uiState.update { it.copy(expandedToolDetail = event.title to detail) }
        } else {
          _effects.trySend(AssistantEffect.Snackbar("Không còn chi tiết bộ nhớ tạm cho bước này."))
        }
      }
      AssistantUiEvent.DismissToolDetail -> _uiState.update { it.copy(expandedToolDetail = null) }
      AssistantUiEvent.OpenSideSheet -> _uiState.update { it.copy(showSideSheet = true) }
      AssistantUiEvent.DismissSideSheet -> _uiState.update { it.copy(showSideSheet = false) }
      is AssistantUiEvent.AskSideQuestion -> handleSideQuestion(event.question)
      is AssistantUiEvent.RemoveQueued -> viewModelScope.launch { repository.dequeueMessage(event.id) }
      is AssistantUiEvent.EditQueued -> runManager.editQueuedMessage(event.id, event.newText)
      is AssistantUiEvent.MoveQueued -> {
        val convId = activeConversationId.value ?: return
        runManager.moveQueuedMessage(convId, event.id, event.delta)
      }
      is AssistantUiEvent.SendQueuedNow -> {
        val convId = activeConversationId.value ?: return
        runManager.sendQueuedNow(convId, currentAccountId(), event.id)
      }
      AssistantUiEvent.ResumeInterruptedTask -> {
        val convId = activeConversationId.value ?: return
        runManager.resumeInterruptedTask(convId, currentAccountId())
      }
      AssistantUiEvent.DismissInterruptedTask -> {
        val convId = activeConversationId.value ?: return
        runManager.dismissInterruptedTask(convId)
      }
      is AssistantUiEvent.UpdateMemory -> viewModelScope.launch { repository.upsertMemory(event.item) }
      is AssistantUiEvent.ToggleMemoryEnabled -> viewModelScope.launch {
        repository.setMemoryEnabled(event.id, event.enabled)
      }
      is AssistantUiEvent.DeleteMemory -> viewModelScope.launch { repository.deleteMemory(event.id) }
      is AssistantUiEvent.NotifySnackbar -> {
        _effects.trySend(AssistantEffect.Snackbar(event.message))
      }
      is AssistantUiEvent.SetSearchDepth -> viewModelScope.launch {
        prefs.setSearchDepth(event.depth)
      }
      AssistantUiEvent.DetachThread -> viewModelScope.launch {
        val conv = _uiState.value.activeConversation ?: return@launch
        repository.upsertConversation(conv.copy(attachedThreadId = null, attachedThreadSubject = null))
      }
    }
  }

  private fun handleSend(steerImmediately: Boolean) {
    val raw = _uiState.value.composerText.trim()
    if (raw.isEmpty()) return
    // Support ephemeral /btw shortcut directly inside composer.
    if (raw.startsWith("/btw ", ignoreCase = true)) {
      _uiState.update { it.copy(composerText = "", showSideSheet = true) }
      handleSideQuestion(raw.drop(5).trim())
      return
    }
    viewModelScope.launch {
      val accId = currentAccountId()
      val convId = activeConversationId.value ?: runManager.createNewConversation(accId).id.also {
        activeConversationId.value = it
      }
      _uiState.update { it.copy(composerText = "") }
      runManager.sendOrQueue(convId, accId, raw, steerImmediately)
    }
  }

  private fun handleSelectProvider(provider: AiProviderId) {
    if (provider == AiProviderId.KILO_FREE) {
      viewModelScope.launch {
        _uiState.update { it.copy(showKiloConsentDialog = true) }
      }
      return
    }
    viewModelScope.launch {
      prefs.setAiProvider(AiProviderId.GEMINI)
      switchConversationProvider(AiProviderId.GEMINI, GEMINI_PRIMARY_MODEL)
    }
  }

  private suspend fun switchConversationProvider(provider: AiProviderId, modelId: String) {
    val conv = _uiState.value.activeConversation ?: return
    repository.upsertConversation(conv.copy(providerId = provider, modelId = modelId))
  }

  private fun loadKiloModels() {
    viewModelScope.launch {
      runManager.fetchKiloFreeModels().onSuccess { models ->
        _uiState.update { it.copy(kiloModels = models) }
      }.onFailure { err ->
        _effects.trySend(AssistantEffect.Snackbar("Không tải được danh sách model Kilo: ${err.message}"))
      }
    }
  }

  private fun handleSideQuestion(question: String) {
    val q = question.trim()
    val conv = _uiState.value.activeConversation ?: return
    if (q.isEmpty()) return
    _uiState.update {
      it.copy(sideQuestions = it.sideQuestions + SideQuestionEntry(q, "", isLoading = true))
    }
    viewModelScope.launch {
      val res = runManager.askSideQuestion(conv.id, q, conv.providerId, conv.modelId)
      _uiState.update { state ->
        state.copy(
          sideQuestions = state.sideQuestions.map { e ->
            if (e.question == q && e.isLoading) {
              res.fold(
                onSuccess = { e.copy(answer = it, isLoading = false) },
                onFailure = { e.copy(error = it.message ?: "Lỗi trả lời nhanh", isLoading = false) },
              )
            } else e
          },
        )
      }
    }
  }

  private fun updateInlineStatus(keyId: String, status: InlineDraftStatus?) {
    _uiState.update { state ->
      val next = if (status == null) state.inlineDraftStatus - keyId
      else state.inlineDraftStatus + (keyId to status)
      state.copy(inlineDraftStatus = next)
    }
  }

  private fun handleSaveInlineDraft(event: AssistantUiEvent.SaveInlineDraft) {
    val convId = activeConversationId.value ?: return
    val accId = authRepository.activeAccount.value?.accountId ?: run {
      _effects.trySend(AssistantEffect.Snackbar("Đăng nhập tài khoản Google để lưu bản nháp vào Gmail."))
      _effects.trySend(AssistantEffect.RequestReLogin)
      return
    }
    updateInlineStatus(event.artifact.id, InlineDraftStatus(isBusy = true))
    viewModelScope.launch {
      runManager.saveInlineDraft(convId, accId, event.messageId, event.artifact, event.to, event.subject, event.body)
        .onSuccess {
          updateInlineStatus(event.artifact.id, InlineDraftStatus(message = "Đã lưu bản nháp vào Gmail."))
        }
        .onFailure { err ->
          updateInlineStatus(
            event.artifact.id,
            InlineDraftStatus(message = "Lưu nháp thất bại: ${err.message}", isError = true),
          )
        }
    }
  }

  private fun handleSendInlineDraft(event: AssistantUiEvent.SendInlineDraft) {
    val convId = activeConversationId.value ?: return
    val accId = authRepository.activeAccount.value?.accountId ?: run {
      _effects.trySend(AssistantEffect.Snackbar("Đăng nhập tài khoản Google để gửi email qua Gmail."))
      _effects.trySend(AssistantEffect.RequestReLogin)
      return
    }
    updateInlineStatus(event.artifact.id, InlineDraftStatus(isBusy = true))
    viewModelScope.launch {
      runManager.sendInlineDraft(convId, accId, event.messageId, event.artifact, event.to, event.subject, event.body)
        .onSuccess {
          updateInlineStatus(event.artifact.id, null)
          _effects.trySend(AssistantEffect.Snackbar("Đã gửi email tới ${event.to.trim()}."))
        }
        .onFailure { err ->
          updateInlineStatus(
            event.artifact.id,
            InlineDraftStatus(message = "Gửi thất bại: ${err.message}", isError = true),
          )
        }
    }
  }
}
