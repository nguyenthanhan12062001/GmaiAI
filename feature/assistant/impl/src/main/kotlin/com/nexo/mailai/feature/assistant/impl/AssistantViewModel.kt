package com.nexo.mailai.feature.assistant.impl

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexo.mailai.core.common.GUEST_ACCOUNT_ID
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatFolder
import com.nexo.mailai.core.model.PromptTemplate
import com.nexo.mailai.feature.auth.api.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject

@HiltViewModel
class AssistantViewModel @Inject constructor(
  @ApplicationContext internal val appContext: Context,
  internal val authRepository: AuthRepository,
  internal val repository: AssistantRepositoryImpl,
  internal val runManager: RunManager,
  internal val todoStore: TodoStore,
  internal val prefs: UserPreferencesDataSource,
  internal val mailDao: MailDao,
  private val json: Json,
) : ViewModel() {

  internal val activeConversationId = MutableStateFlow<String?>(null)
  internal val composerDraftsByConvId = mutableMapOf<String, String>()
  internal val _uiState = MutableStateFlow(AssistantUiState())
  val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()

  internal val _effects = Channel<AssistantEffect>(Channel.BUFFERED)
  val effects = _effects.receiveAsFlow()

  internal fun currentAccountId(): String = authRepository.activeAccount.value?.accountId ?: GUEST_ACCOUNT_ID

  private fun saveCurrentDraftAndLoad(nextConvId: String?) {
    val prevId = activeConversationId.value
    if (prevId != null) {
      val txt = _uiState.value.composerText
      if (txt.isBlank()) composerDraftsByConvId.remove(prevId) else composerDraftsByConvId[prevId] = txt
    }
    val restored = nextConvId?.let { composerDraftsByConvId[it] }.orEmpty()
    _uiState.update { it.copy(composerText = restored) }
  }

  init {
    observeAllStreams()
  }

  suspend fun rewriteInlineDraft(instruction: String, currentBody: String, subject: String): Result<String> {
    val p = prefs.preferences.firstOrNull()
    val provider = p?.aiProvider ?: _uiState.value.selectedProvider
    val kiloModel = p?.kiloModelId?.ifBlank { KILO_DEFAULT_MODEL } ?: _uiState.value.selectedKiloModelId
    return runManager.assistCompose(instruction, currentBody, subject, provider, kiloModel)
  }

  fun onEvent(event: AssistantUiEvent) {
    when (event) {
      is AssistantUiEvent.SelectConversation -> {
        saveCurrentDraftAndLoad(event.id)
        activeConversationId.value = event.id
        _uiState.update { it.copy(sideQuestions = emptyList()) }
      }
      is AssistantUiEvent.OpenForThread -> viewModelScope.launch {
        val conv = runManager.createNewConversation(currentAccountId(), event.threadId, event.subject)
        saveCurrentDraftAndLoad(conv.id)
        activeConversationId.value = conv.id
      }
      is AssistantUiEvent.SendPromptDirectly -> viewModelScope.launch {
        val accId = currentAccountId()
        val convId = activeConversationId.value ?: runManager.createNewConversation(accId).id.also {
          activeConversationId.value = it
        }
        runManager.sendOrQueue(convId, accId, event.prompt, steerImmediately = false)
      }
      AssistantUiEvent.NewConversation -> viewModelScope.launch {
        val conv = runManager.createNewConversation(currentAccountId())
        saveCurrentDraftAndLoad(conv.id)
        activeConversationId.value = conv.id
        _uiState.update { it.copy(sideQuestions = emptyList(), isIncognitoActive = false) }
      }
      AssistantUiEvent.StartIncognito -> {
        val stateNow = _uiState.value
        val activeModel = if (stateNow.selectedProvider == AiProviderId.KILO_FREE) {
          stateNow.selectedKiloModelId
        } else {
          stateNow.activeConversation?.modelId?.takeIf { it.startsWith("gemini-") }
            ?: stateNow.selectedGeminiModelId.ifBlank { GEMINI_PRIMARY_MODEL }
        }
        val conv = runManager.createIncognitoConversation(currentAccountId(), stateNow.selectedProvider, activeModel)
        saveCurrentDraftAndLoad(conv.id)
        activeConversationId.value = conv.id
        _uiState.update {
          it.copy(
            activeConversation = conv,
            messages = emptyList(),
            isIncognitoActive = true,
            sideQuestions = emptyList(),
          )
        }
      }
      AssistantUiEvent.CloseIncognito -> {
        val currentId = activeConversationId.value
        if (currentId != null && runManager.isIncognito(currentId)) {
          runManager.clearIncognito(currentId)
          activeConversationId.value = _uiState.value.conversations.firstOrNull()?.id
        }
        _uiState.update { it.copy(isIncognitoActive = false) }
      }
      is AssistantUiEvent.ForkConversation -> viewModelScope.launch {
        val convId = activeConversationId.value ?: return@launch
        if (runManager.isIncognito(convId)) {
          _effects.trySend(AssistantEffect.Snackbar("Không thể rẽ nhánh hội thoại ẩn danh."))
          return@launch
        }
        val forked = repository.forkConversation(
          accountId = currentAccountId(),
          sourceConversationId = convId,
          upToMessageId = event.messageId,
          newConversationId = safeId("fork_${System.currentTimeMillis()}"),
        )
        if (forked != null) {
          activeConversationId.value = forked.id
          _effects.trySend(AssistantEffect.Snackbar("Đã tạo nhánh hội thoại mới."))
        }
      }
      is AssistantUiEvent.TogglePinMessage -> viewModelScope.launch {
        val convId = activeConversationId.value ?: return@launch
        if (!runManager.isIncognito(convId)) {
          repository.setMessagePinned(event.messageId, event.pinned)
        }
      }
      is AssistantUiEvent.SetMessageFeedback -> viewModelScope.launch {
        val convId = activeConversationId.value ?: return@launch
        if (!runManager.isIncognito(convId)) {
          repository.setMessageFeedback(event.messageId, event.feedback)
        }
      }
      is AssistantUiEvent.RenameConversation -> viewModelScope.launch {
        repository.renameConversation(event.id, event.newTitle)
      }
      is AssistantUiEvent.TogglePinConversation -> viewModelScope.launch {
        repository.setPinned(event.id, event.pinned)
      }
      is AssistantUiEvent.MoveConversationToFolder -> viewModelScope.launch {
        repository.updateConversationFolder(event.id, event.folder)
      }
      is AssistantUiEvent.CreateFolder -> viewModelScope.launch {
        val clean = event.name.trim()
        if (clean.isEmpty()) return@launch
        repository.upsertFolder(
          ChatFolder(
            id = safeId("cf_${System.nanoTime()}"),
            accountId = currentAccountId(),
            name = clean.take(28),
            createdAtMs = System.currentTimeMillis(),
          ),
        )
      }
      is AssistantUiEvent.DeleteFolder -> viewModelScope.launch {
        repository.deleteFolder(event.id)
      }
      is AssistantUiEvent.DeleteConversation -> viewModelScope.launch {
        runManager.stopRun(event.id)
        repository.deleteConversation(event.id)
        if (activeConversationId.value == event.id) activeConversationId.value = null
      }
      is AssistantUiEvent.UpdateDrawerSearch -> {
        _uiState.update { it.copy(drawerSearchQuery = event.query) }
        val q = event.query.trim()
        viewModelScope.launch {
          val matches = if (q.length < 2) emptySet()
          else repository.findConversationIdsMatchingContent(currentAccountId(), q)
          _uiState.update { it.copy(drawerContentMatchIds = matches) }
        }
      }
      is AssistantUiEvent.SetDrawerFilterChip -> _uiState.update { it.copy(drawerFilterChip = event.chip) }
      is AssistantUiEvent.SetDrawerFolder -> _uiState.update { it.copy(drawerSelectedFolder = event.folder) }
      is AssistantUiEvent.UpdateComposerText -> {
        activeConversationId.value?.let { cid ->
          if (event.text.isBlank()) composerDraftsByConvId.remove(cid) else composerDraftsByConvId[cid] = event.text
        }
        _uiState.update { it.copy(composerText = event.text) }
      }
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
        runManager.approveAllPending(convId, accId, event.messageId, event.actions)
      }
      is AssistantUiEvent.UpdateInlineDraftEdit -> {
        _uiState.update { it.copy(inlineDraftEdits = it.inlineDraftEdits + (event.keyId to event.editState)) }
      }
      is AssistantUiEvent.QuerySenders -> viewModelScope.launch {
        val accId = authRepository.activeAccount.value?.accountId ?: return@launch
        val hits = runCatching { mailDao.searchSenders(accId, event.query, 5).map { it.senderEmail }.distinct() }
          .getOrDefault(emptyList())
        _uiState.update { it.copy(senderSuggestions = hits) }
      }
      is AssistantUiEvent.SaveInlineDraft -> handleSaveInlineDraft(event)
      is AssistantUiEvent.SendInlineDraft -> handleSendInlineDraft(event)
      is AssistantUiEvent.SelectProvider -> handleSelectProvider(event.provider)
      AssistantUiEvent.ConfirmKiloConsent -> viewModelScope.launch {
        val savedModel = _uiState.value.selectedKiloModelId.ifBlank { KILO_DEFAULT_MODEL }
        prefs.setAiProvider(AiProviderId.KILO_FREE, kiloConsent = true)
        _uiState.update { it.copy(showKiloConsentDialog = false) }
        switchConversationProvider(AiProviderId.KILO_FREE, savedModel)
        loadKiloModels()
      }
      AssistantUiEvent.DismissKiloConsent -> _uiState.update { it.copy(showKiloConsentDialog = false) }
      is AssistantUiEvent.SelectModel -> viewModelScope.launch {
        val raw = event.modelId.trim()
        val isGeminiModel = raw == GEMINI_PRIMARY_MODEL || raw == GEMINI_HELIUM_MODEL || raw == GEMINI_AUTO_MODEL || raw == GEMINI_FALLBACK_MODEL || raw.startsWith("gemini-")
        if (isGeminiModel) {
          val chosen = raw.ifBlank { GEMINI_PRIMARY_MODEL }
          prefs.setGeminiModel(chosen)
          prefs.setAiProvider(AiProviderId.GEMINI)
          switchConversationProvider(AiProviderId.GEMINI, chosen)
        } else {
          val modelId = raw.ifBlank { KILO_DEFAULT_MODEL }
          prefs.setKiloModel(modelId)
          if (!_uiState.value.kiloEnabledWithConsent) {
            _uiState.update { it.copy(showKiloConsentDialog = true) }
            return@launch
          }
          prefs.setAiProvider(AiProviderId.KILO_FREE)
          switchConversationProvider(AiProviderId.KILO_FREE, modelId)
        }
      }
      AssistantUiEvent.RefreshKiloModels -> loadKiloModels()
      is AssistantUiEvent.SelectPersona -> viewModelScope.launch {
        val conv = _uiState.value.activeConversation ?: return@launch
        if (!conv.isIncognito) {
          repository.upsertConversation(
            conv.copy(
              personaId = event.persona.id,
              personaSnapshotJson = json.encodeToString(event.persona),
              useMemory = event.persona.useMemory,
            ),
          )
        }
      }
      is AssistantUiEvent.ToggleConversationMemory -> viewModelScope.launch {
        val conv = _uiState.value.activeConversation ?: return@launch
        if (!conv.isIncognito) repository.upsertConversation(conv.copy(useMemory = event.enabled))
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
      is AssistantUiEvent.SetGeminiThinkingLevel -> viewModelScope.launch {
        prefs.setGeminiThinkingLevel(event.level)
      }
      is AssistantUiEvent.AttachThread -> viewModelScope.launch {
        val conv = _uiState.value.activeConversation ?: return@launch
        if (!conv.isIncognito) {
          repository.upsertConversation(conv.copy(attachedThreadId = event.threadId, attachedThreadSubject = event.subject))
        }
      }
      AssistantUiEvent.DetachThread -> viewModelScope.launch {
        val conv = _uiState.value.activeConversation ?: return@launch
        if (!conv.isIncognito) {
          repository.upsertConversation(conv.copy(attachedThreadId = null, attachedThreadSubject = null))
        }
      }
      is AssistantUiEvent.AddContextChip -> _uiState.update { state ->
        state.copy(contextChips = (state.contextChips + event.chip).distinctBy { it.id })
      }
      is AssistantUiEvent.RemoveContextChip -> _uiState.update { state ->
        state.copy(contextChips = state.contextChips.filterNot { it.id == event.id })
      }
      AssistantUiEvent.CompactConversation -> viewModelScope.launch {
        val convId = activeConversationId.value ?: return@launch
        _effects.trySend(AssistantEffect.Snackbar("Đang nén lịch sử hội thoại…"))
        runManager.compactConversationNow(convId)
          .onSuccess { _effects.trySend(AssistantEffect.Snackbar("Đã nén lịch sử để tiết kiệm token.")) }
          .onFailure { err -> _effects.trySend(AssistantEffect.Snackbar(err.message ?: "Không nén được lịch sử.")) }
      }
      is AssistantUiEvent.SelectMessageVariant -> {
        val convId = activeConversationId.value ?: return
        runManager.selectMessageVariant(convId, event.messageId, event.index)
      }
      is AssistantUiEvent.DismissMessageError -> {
        _uiState.update { it.copy(dismissedErrorMessageIds = it.dismissedErrorMessageIds + event.messageId) }
      }
      is AssistantUiEvent.SavePromptTemplate -> viewModelScope.launch {
        repository.upsertPromptTemplate(
          PromptTemplate(
            id = event.id ?: safeId("pt_${System.nanoTime()}"),
            accountId = currentAccountId(),
            title = event.title,
            content = event.content,
            updatedAtMs = System.currentTimeMillis(),
          ),
        )
        _effects.trySend(AssistantEffect.Snackbar("Đã lưu prompt mẫu."))
      }
      is AssistantUiEvent.DeletePromptTemplate -> viewModelScope.launch {
        repository.deletePromptTemplate(event.id)
      }
    }
  }
}
