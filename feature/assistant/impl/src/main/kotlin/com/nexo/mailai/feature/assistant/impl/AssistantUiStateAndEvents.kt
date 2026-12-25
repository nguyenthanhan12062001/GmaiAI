package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.ChatFolder
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.GeminiThinkingMode
import com.nexo.mailai.core.model.MailAccount
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.PromptTemplate
import com.nexo.mailai.core.model.QueuedUserMessage
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SideQuestionEntry
import com.nexo.mailai.core.model.TodoItem
import com.nexo.mailai.core.model.UsageEventRecord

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
  val selectedGeminiModelId: String = GEMINI_PRIMARY_MODEL,
  val geminiThinkingLevel: GeminiThinkingMode = GeminiThinkingMode.AUTO,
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
  data class SetGeminiThinkingLevel(val level: GeminiThinkingMode) : AssistantUiEvent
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
