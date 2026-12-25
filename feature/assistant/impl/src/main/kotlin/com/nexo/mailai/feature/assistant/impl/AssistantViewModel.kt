package com.nexo.mailai.feature.assistant.impl

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexo.mailai.core.common.GUEST_ACCOUNT_ID
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.network.OutboxAttachmentHelper
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.ChatFolder
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MailAccount
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.PromptTemplate
import com.nexo.mailai.core.model.QueuedUserMessage
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SideQuestionEntry
import com.nexo.mailai.core.model.TodoItem
import com.nexo.mailai.core.model.UsageEventRecord
import com.nexo.mailai.feature.auth.api.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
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
  val isSentToModel: Boolean = false,
  val stallNotice: String? = null,
  val composerText: String = "",
  val drawerSearchQuery: String = "",
  val drawerContentMatchIds: Set<String> = emptySet(),
  val drawerFilterChip: String = "ALL", // ALL | PINNED | HAS_THREAD | HAS_REMINDER
  val drawerSelectedFolder: String? = null,
  val folders: List<ChatFolder> = emptyList(),
  val expandedToolDetail: Pair<String, String>? = null,
  val kiloModels: List<AiModelInfo> = emptyList(),
  val selectedProvider: AiProviderId = AiProviderId.GEMINI,
  val selectedKiloModelId: String = KILO_DEFAULT_MODEL,
  val kiloEnabledWithConsent: Boolean = false,
  val isLoadingKiloModels: Boolean = false,
  val kiloModelsError: String? = null,
  val sideQuestions: List<SideQuestionEntry> = emptyList(),
  val showSideSheet: Boolean = false,
  val showKiloConsentDialog: Boolean = false,
  val inlineDraftStatus: Map<String, InlineDraftStatus> = emptyMap(),
  val inlineDraftEdits: Map<String, InlineDraftEditState> = emptyMap(),
  val senderSuggestions: List<String> = emptyList(),
  val accountSignature: String = "",
  val accountMemories: List<AiMemoryItem> = emptyList(),
  val activeTodos: List<TodoItem> = emptyList(),
  val showTodoPill: Boolean = true,
  val searchDepth: SearchDepth = SearchDepth.STANDARD,
  val isIncognitoActive: Boolean = false,
  val unreadInboxCount: Int = 0,
  val importantInboxCount: Int = 0,
  val recentThreads: List<Pair<String, String>> = emptyList(),
  val availableLabels: List<String> = emptyList(),
  val contextChips: List<ContextAttachmentChip> = emptyList(),
  val reminderConversationIds: Set<String> = emptySet(),
  val conversationUsageEvents: List<UsageEventRecord> = emptyList(),
  val showCacheBadge: Boolean = true,
  val autoCompactTokens: Int = 0,
  val activeBreakdown: ContextBreakdown? = null,
  val promptTemplates: List<PromptTemplate> = emptyList(),
  val dismissedErrorMessageIds: Set<String> = emptySet(),
)

sealed interface AssistantUiEvent {
  data class SelectConversation(val id: String) : AssistantUiEvent
  data class OpenForThread(val threadId: String, val subject: String) : AssistantUiEvent
  data class SendPromptDirectly(val prompt: String) : AssistantUiEvent
  data object NewConversation : AssistantUiEvent
  data object StartIncognito : AssistantUiEvent
  data object CloseIncognito : AssistantUiEvent
  data class ForkConversation(val messageId: String) : AssistantUiEvent
  data class TogglePinMessage(val messageId: String, val pinned: Boolean) : AssistantUiEvent
  data class SetMessageFeedback(val messageId: String, val feedback: String?) : AssistantUiEvent
  data class RenameConversation(val id: String, val newTitle: String) : AssistantUiEvent
  data class TogglePinConversation(val id: String, val pinned: Boolean) : AssistantUiEvent
  data class MoveConversationToFolder(val id: String, val folder: String?) : AssistantUiEvent
  data class CreateFolder(val name: String) : AssistantUiEvent
  data class DeleteFolder(val id: String) : AssistantUiEvent
  data class DeleteConversation(val id: String) : AssistantUiEvent
  data class UpdateDrawerSearch(val query: String) : AssistantUiEvent
  data class SetDrawerFilterChip(val chip: String) : AssistantUiEvent
  data class SetDrawerFolder(val folder: String?) : AssistantUiEvent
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
  data class UpdateInlineDraftEdit(val keyId: String, val editState: InlineDraftEditState) : AssistantUiEvent
  data class QuerySenders(val query: String) : AssistantUiEvent
  data class SaveInlineDraft(
    val messageId: String,
    val artifact: AiArtifact,
    val to: String,
    val subject: String,
    val body: String,
    val cc: String = "",
    val bcc: String = "",
    val attachments: List<String> = emptyList(),
  ) : AssistantUiEvent
  data class SendInlineDraft(
    val messageId: String,
    val artifact: AiArtifact,
    val to: String,
    val subject: String,
    val body: String,
    val cc: String = "",
    val bcc: String = "",
    val attachments: List<String> = emptyList(),
  ) : AssistantUiEvent
  data class SelectProvider(val provider: AiProviderId) : AssistantUiEvent
  data object ConfirmKiloConsent : AssistantUiEvent
  data object DismissKiloConsent : AssistantUiEvent
  data class SelectModel(val modelId: String) : AssistantUiEvent
  data object RefreshKiloModels : AssistantUiEvent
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
  data class AttachThread(val threadId: String, val subject: String) : AssistantUiEvent
  data object DetachThread : AssistantUiEvent
  data class AddContextChip(val chip: ContextAttachmentChip) : AssistantUiEvent
  data class RemoveContextChip(val id: String) : AssistantUiEvent
  data object CompactConversation : AssistantUiEvent
  data class SelectMessageVariant(val messageId: String, val index: Int) : AssistantUiEvent
  data class DismissMessageError(val messageId: String) : AssistantUiEvent
  data class SavePromptTemplate(val id: String?, val title: String, val content: String) : AssistantUiEvent
  data class DeletePromptTemplate(val id: String) : AssistantUiEvent
}

sealed interface AssistantEffect {
  data class Snackbar(val message: String) : AssistantEffect
  data object RequestReLogin : AssistantEffect
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AssistantViewModel @Inject constructor(
  @ApplicationContext private val appContext: Context,
  private val authRepository: AuthRepository,
  private val repository: AssistantRepositoryImpl,
  private val runManager: RunManager,
  private val todoStore: TodoStore,
  private val prefs: UserPreferencesDataSource,
  private val mailDao: MailDao,
  private val json: Json,
) : ViewModel() {

  private val activeConversationId = MutableStateFlow<String?>(null)
  private val composerDraftsByConvId = mutableMapOf<String, String>()
  private val _uiState = MutableStateFlow(AssistantUiState())
  val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()

  private val _effects = Channel<AssistantEffect>(Channel.BUFFERED)
  val effects = _effects.receiveAsFlow()

  private fun currentAccountId(): String = authRepository.activeAccount.value?.accountId ?: GUEST_ACCOUNT_ID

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
    viewModelScope.launch {
      combine(
        authRepository.activeAccount.flatMapLatest { acc ->
          repository.observeConversations(acc?.accountId ?: GUEST_ACCOUNT_ID)
        },
        runManager.incognitoConversations,
        authRepository.activeAccount,
      ) { dbList, incogMap, acc ->
        Triple(dbList, incogMap, acc)
      }.collect { (dbList, incogMap, acc) ->
        _uiState.update { state ->
          val currentId = activeConversationId.value
          val activeIncog = currentId?.let { incogMap[it] }
          val chosen = activeIncog ?: dbList.firstOrNull { it.id == currentId } ?: dbList.firstOrNull()
          if (chosen != null && currentId != chosen.id) activeConversationId.value = chosen.id
          state.copy(
            activeAccount = acc,
            conversations = dbList,
            activeConversation = chosen,
            isIncognitoActive = chosen?.isIncognito == true,
          )
        }
      }
    }

    viewModelScope.launch {
      combine(
        activeConversationId.flatMapLatest { id ->
          if (id == null) flowOf(emptyList()) else repository.observeMessages(id)
        },
        runManager.incognitoMessages,
        activeConversationId,
      ) { dbMsgs, incogMsgs, id ->
        if (id != null && incogMsgs.containsKey(id)) incogMsgs[id].orEmpty() else dbMsgs
      }.collect { msgs ->
        _uiState.update { it.copy(messages = msgs) }
      }
    }

    viewModelScope.launch {
      activeConversationId.flatMapLatest { id ->
        if (id == null || runManager.isIncognito(id)) flowOf(emptyList()) else repository.observeQueued(id)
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
              isSentToModel = run?.isSentToModel == true,
              stallNotice = run?.stallNotice,
              streamingMessage = run?.streamingMessage,
            )
          }
        }
    }

    viewModelScope.launch {
      combine(
        activeConversationId.flatMapLatest { id ->
          if (id == null) flowOf(emptyList()) else repository.observeUsageEventsForConversation(id)
        },
        runManager.incognitoUsageEvents,
        activeConversationId,
      ) { dbEvents, incogEvents, id ->
        if (id != null && incogEvents.containsKey(id)) incogEvents[id].orEmpty() else dbEvents
      }.collect { events ->
        _uiState.update { it.copy(conversationUsageEvents = events) }
      }
    }

    viewModelScope.launch {
      combine(prefs.preferences, authRepository.activeAccount) { p, acc -> p to acc }
        .collect { (p, acc) ->
          val sig = acc?.accountId?.let { p.accountSignatures[it] }.orEmpty()
          val shouldLoadModels = p.aiProvider == AiProviderId.KILO_FREE &&
            _uiState.value.kiloModels.isEmpty() &&
            !_uiState.value.isLoadingKiloModels
          _uiState.update {
            it.copy(
              showTodoPill = p.showTodoPill,
              searchDepth = p.searchDepth,
              accountSignature = sig,
              selectedProvider = p.aiProvider,
              selectedKiloModelId = p.kiloModelId.ifBlank { KILO_DEFAULT_MODEL },
              kiloEnabledWithConsent = p.kiloEnabledWithConsent,
              showCacheBadge = p.showCacheBadge,
              autoCompactTokens = p.autoCompactTokens,
            )
          }
          if (shouldLoadModels) loadKiloModels()
        }
    }

    viewModelScope.launch {
      combine(runManager.contextBreakdowns, activeConversationId) { map, id ->
        id?.let { map[it] }
      }.collect { bd ->
        _uiState.update { it.copy(activeBreakdown = bd) }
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
      authRepository.activeAccount.flatMapLatest { acc ->
        repository.observeFolders(acc?.accountId ?: GUEST_ACCOUNT_ID)
      }.collect { folders ->
        _uiState.update { it.copy(folders = folders) }
      }
    }

    viewModelScope.launch {
      authRepository.activeAccount.flatMapLatest { acc ->
        repository.observePromptTemplates(acc?.accountId ?: GUEST_ACCOUNT_ID)
      }.collect { templates ->
        _uiState.update { it.copy(promptTemplates = templates) }
      }
    }

    viewModelScope.launch {
      authRepository.activeAccount.flatMapLatest { acc ->
        if (acc == null) flowOf(emptyList())
        else mailDao.observeThreads(acc.accountId, "INBOX")
      }.collect { threads ->
        _uiState.update {
          it.copy(
            unreadInboxCount = threads.count { t -> t.isUnread },
            importantInboxCount = threads.count { t -> t.isImportant },
            recentThreads = threads.take(10).map { t -> t.threadId to t.subject },
          )
        }
      }
    }

    viewModelScope.launch {
      authRepository.activeAccount.flatMapLatest { acc ->
        if (acc == null) flowOf(emptyList())
        else mailDao.observeLabels(acc.accountId)
      }.collect { labels ->
        _uiState.update {
          it.copy(availableLabels = labels.filter { l -> l.type == "user" }.map { l -> l.name })
        }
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
        val activeModel = if (stateNow.selectedProvider == AiProviderId.KILO_FREE) stateNow.selectedKiloModelId else GEMINI_PRIMARY_MODEL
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
        val modelId = event.modelId.ifBlank { KILO_DEFAULT_MODEL }
        prefs.setKiloModel(modelId)
        val conv = _uiState.value.activeConversation
        if (conv != null) {
          if (conv.isIncognito) {
            runManager.updateIncognitoModel(conv.id, AiProviderId.KILO_FREE, modelId)
          } else {
            repository.upsertConversation(conv.copy(providerId = AiProviderId.KILO_FREE, modelId = modelId))
          }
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

  private fun handleSend(steerImmediately: Boolean) {
    val raw = _uiState.value.composerText.trim()
    if (raw.isEmpty()) return
    if (raw.startsWith("/btw ", ignoreCase = true)) {
      _uiState.update { it.copy(composerText = "", showSideSheet = true) }
      handleSideQuestion(raw.drop(5).trim())
      return
    }
    val chips = _uiState.value.contextChips
    viewModelScope.launch {
      val accId = currentAccountId()
      val convId = activeConversationId.value ?: runManager.createNewConversation(accId).id.also {
        activeConversationId.value = it
      }
      composerDraftsByConvId.remove(convId)
      _uiState.update { it.copy(composerText = "", contextChips = emptyList()) }

      val imageParts = mutableListOf<LlmImagePart>()
      val augmented = if (chips.isEmpty()) {
        raw
      } else {
        val contextBlocks = withContext(Dispatchers.IO) {
          chips.map { c ->
            when (c.kind) {
              "label" -> "[Phạm vi nhãn Gmail: ${c.label}]"
              "file" -> {
                val uriStr = c.detail.ifBlank { c.id }
                val read = OutboxAttachmentHelper.readAttachments(appContext, listOf(uriStr)).firstOrNull()
                if (read == null) {
                  "[Không thể đọc tệp đính kèm: ${c.label}]"
                } else if (read.mimeType.startsWith("image/", ignoreCase = true)) {
                  if (read.bytes.size <= 4 * 1024 * 1024) {
                    imageParts += LlmImagePart(
                      mimeType = read.mimeType,
                      bytes = read.bytes,
                      label = c.label.ifBlank { read.fileName },
                    )
                    "[Ảnh đính kèm: ${c.label.ifBlank { read.fileName }} (${read.bytes.size} bytes)]"
                  } else {
                    "[Ảnh đính kèm quá lớn (>4MB): ${c.label.ifBlank { read.fileName }}]"
                  }
                } else {
                  val extracted = AttachmentTextExtractor.extract(read.fileName.ifBlank { c.label }, read.bytes)
                  "<attached_file name=\"${c.label.ifBlank { read.fileName }}\" bytes=\"${read.bytes.size}\">\n$extracted\n</attached_file>"
                }
              }
              else -> "[Ngữ cảnh: ${c.label}]"
            }
          }
        }
        "${contextBlocks.joinToString("\n\n")}\n\n$raw"
      }
      if (imageParts.isNotEmpty()) {
        runManager.attachTurnImages(convId, imageParts)
      }
      runManager.sendOrQueue(convId, accId, augmented, steerImmediately)
    }
  }

  private fun handleSelectProvider(provider: AiProviderId) {
    if (provider == AiProviderId.KILO_FREE) {
      if (!_uiState.value.kiloEnabledWithConsent) {
        _uiState.update { it.copy(showKiloConsentDialog = true) }
        return
      }
      viewModelScope.launch {
        val savedModel = _uiState.value.selectedKiloModelId.ifBlank { KILO_DEFAULT_MODEL }
        prefs.setAiProvider(AiProviderId.KILO_FREE)
        switchConversationProvider(AiProviderId.KILO_FREE, savedModel)
        if (_uiState.value.kiloModels.isEmpty()) loadKiloModels()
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
    if (conv.isIncognito) {
      runManager.updateIncognitoModel(conv.id, provider, modelId)
    } else {
      repository.upsertConversation(conv.copy(providerId = provider, modelId = modelId))
    }
  }

  private fun loadKiloModels() {
    if (_uiState.value.isLoadingKiloModels) return
    viewModelScope.launch {
      _uiState.update { it.copy(isLoadingKiloModels = true, kiloModelsError = null) }
      runManager.fetchKiloFreeModels().onSuccess { models ->
        _uiState.update { it.copy(kiloModels = models, isLoadingKiloModels = false, kiloModelsError = null) }
      }.onFailure { err ->
        _uiState.update { it.copy(isLoadingKiloModels = false, kiloModelsError = err.message) }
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
      val stateNow = _uiState.value
      val modelId = if (stateNow.selectedProvider == AiProviderId.KILO_FREE) stateNow.selectedKiloModelId else GEMINI_PRIMARY_MODEL
      val res = runManager.askSideQuestion(conv.id, q, stateNow.selectedProvider, modelId)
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
      runManager.saveInlineDraft(
        conversationId = convId,
        accountId = accId,
        messageId = event.messageId,
        artifact = event.artifact,
        to = event.to,
        subject = event.subject,
        body = event.body,
        cc = event.cc,
        bcc = event.bcc,
        attachmentUris = event.attachments,
      ).onSuccess {
        updateInlineStatus(event.artifact.id, InlineDraftStatus(message = "Đã lưu bản nháp vào Gmail."))
      }.onFailure { err ->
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
      runManager.sendInlineDraft(
        conversationId = convId,
        accountId = accId,
        messageId = event.messageId,
        artifact = event.artifact,
        to = event.to,
        subject = event.subject,
        body = event.body,
        cc = event.cc,
        bcc = event.bcc,
        attachmentUris = event.attachments,
      ).onSuccess {
        updateInlineStatus(event.artifact.id, null)
        _effects.trySend(AssistantEffect.Snackbar("Đã gửi email tới ${event.to.trim()}."))
      }.onFailure { err ->
        updateInlineStatus(
          event.artifact.id,
          InlineDraftStatus(message = "Gửi thất bại: ${err.message}", isError = true),
        )
      }
    }
  }
}
