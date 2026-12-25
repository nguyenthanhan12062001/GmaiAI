package com.nexo.mailai.feature.inbox.impl

import com.nexo.mailai.core.model.ContactRadarReport
import com.nexo.mailai.core.model.LocalRule
import com.nexo.mailai.core.model.PlaybookCompilationDraft
import com.nexo.mailai.core.model.SubscriptionSenderSummary
import com.nexo.mailai.core.model.TriageThreadCardItem
import com.nexo.mailai.core.model.VisionAnalysisResult

enum class InboxAiSheet {
  NONE,
  TRIAGE,
  PLAYBOOKS,
  RADAR,
  VISION,
  SUBSCRIPTIONS,
}

data class InboxAiHubState(
  val activeSheet: InboxAiSheet = InboxAiSheet.NONE,
  val isLoadingTriage: Boolean = false,
  val triageCards: List<TriageThreadCardItem> = emptyList(),
  val triageDoneCount: Int = 0,
  val triageError: String? = null,
  val playbookInput: String = "",
  val isCompilingPlaybook: Boolean = false,
  val isRunningPlaybook: Boolean = false,
  val playbookDraft: PlaybookCompilationDraft? = null,
  val playbookError: String? = null,
  val rules: List<LocalRule> = emptyList(),
  val radarQuery: String = "",
  val radarSuggestions: List<Pair<String, String>> = emptyList(),
  val isLoadingRadar: Boolean = false,
  val radarReport: ContactRadarReport? = null,
  val radarError: String? = null,
  val visionMode: String = "receipt",
  val visionPrompt: String = "",
  val visionImagePreviewBytes: ByteArray? = null,
  val visionMimeType: String = "image/jpeg",
  val isAnalyzingVision: Boolean = false,
  val visionResult: VisionAnalysisResult? = null,
  val visionError: String? = null,
  val isScanningSubscriptions: Boolean = false,
  val subscriptions: List<SubscriptionSenderSummary> = emptyList(),
  val subscriptionBusySender: String? = null,
  val subscriptionError: String? = null,
)

sealed interface InboxAiHubEvent {
  data class OpenSheet(val sheet: InboxAiSheet) : InboxAiHubEvent
  data object CloseSheet : InboxAiHubEvent

  // Feature 1: Inbox Zero 60s
  data object RefreshTriage : InboxAiHubEvent
  data class TriageArchive(val card: TriageThreadCardItem) : InboxAiHubEvent
  data class TriageRemindLater(val card: TriageThreadCardItem) : InboxAiHubEvent
  data class TriageQuickReply(val card: TriageThreadCardItem, val replyBody: String) : InboxAiHubEvent

  // Feature 2: AI Mail Playbooks
  data class UpdatePlaybookInput(val text: String) : InboxAiHubEvent
  data object CompilePlaybook : InboxAiHubEvent
  data object SavePlaybookDraft : InboxAiHubEvent
  data object RunPlaybookDraftNow : InboxAiHubEvent
  data object ClearPlaybookDraft : InboxAiHubEvent
  data class ToggleRule(val id: String, val enabled: Boolean) : InboxAiHubEvent
  data class DeleteRule(val id: String) : InboxAiHubEvent

  // Feature 3: Contact & Project Radar
  data class UpdateRadarQuery(val text: String) : InboxAiHubEvent
  data class RunRadar(val targetQuery: String? = null) : InboxAiHubEvent

  // Feature 4: Gemini Vision Scanner
  data class SetVisionMode(val mode: String) : InboxAiHubEvent
  data class UpdateVisionPrompt(val text: String) : InboxAiHubEvent
  data class SetVisionImage(val bytes: ByteArray, val mimeType: String) : InboxAiHubEvent
  data object AnalyzeVisionImage : InboxAiHubEvent
  data object SaveVisionReceiptToExpenses : InboxAiHubEvent
  data object OpenVisionDraftInCompose : InboxAiHubEvent
  data object SendVisionSummaryToChat : InboxAiHubEvent

  // Feature 5: Subscription Cleaner
  data object ScanSubscriptions : InboxAiHubEvent
  data class UnsubscribeSender(val item: SubscriptionSenderSummary) : InboxAiHubEvent
  data class ArchiveSenderThreads(val item: SubscriptionSenderSummary) : InboxAiHubEvent
  data class TrashSenderThreads(val item: SubscriptionSenderSummary) : InboxAiHubEvent
}

sealed interface InboxAiHubEffect {
  data class ShowMessage(val text: String) : InboxAiHubEffect
  data class OpenCompose(
    val accountId: String,
    val to: String,
    val subject: String,
    val body: String,
    val replyThreadId: String? = null,
  ) : InboxAiHubEffect
  data class AskAiPrompt(val prompt: String) : InboxAiHubEffect
  data class OpenExternalUrl(val url: String) : InboxAiHubEffect
}
