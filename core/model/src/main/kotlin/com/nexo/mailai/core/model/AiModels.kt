package com.nexo.mailai.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class AiProviderId(val displayName: String) {
  GEMINI("Gemini (Firebase AI Logic)"),
  KILO_FREE("Kilo Free Gateway"),
}

@Serializable
enum class GeminiThinkingMode(
  val labelVi: String,
  val summaryVi: String,
) {
  AUTO("Tự động", "Flash-Lite tối thiểu · Hydrogen/Helium thấp"),
  MINIMAL("Tối thiểu", "Siêu nhanh · Ít suy nghĩ"),
  LOW("Thấp", "Cân bằng tốc độ và suy luận"),
  MEDIUM("Trung bình", "Suy luận kỹ hơn"),
  HIGH("Cao", "Suy luận sâu nhất · Chậm hơn"),
}

@Serializable
data class AiModelInfo(
  val id: String,
  val displayName: String,
  val provider: AiProviderId,
  val supportsTools: Boolean = true,
  val isFree: Boolean = true,
  val contextWindow: Int? = null,
  val description: String = "",
)

@Serializable
data class AiPersona(
  val id: String,
  val name: String,
  val description: String,
  val systemInstruction: String,
  val useMemory: Boolean = true,
  val isBuiltIn: Boolean = true,
) {
  companion object {
    val DEFAULT = AiPersona(
      id = "default",
      name = "Trợ lý MailAI",
      description = "Ngắn gọn, tự nhiên, hỗ trợ đầy đủ công cụ hộp thư.",
      systemInstruction = "Respond concisely, accurately, and naturally in the user's language (Vietnamese when addressed in Vietnamese; match the email's language when drafting or summarizing).",
      useMemory = true,
    )
    val NO_MEMORY = AiPersona(
      id = "no_memory",
      name = "Không dùng trí nhớ",
      description = "Phản hồi khách quan, không đọc hoặc ghi nhớ sở thích cá nhân.",
      systemInstruction = "Do not reference or save personal memory entries. Respond concisely and directly.",
      useMemory = false,
    )
    val QUICK_SUMMARY = AiPersona(
      id = "quick_summary",
      name = "Tóm tắt nhanh",
      description = "Ưu tiên gạch đầu dòng ngắn gọn, việc cần làm và hạn chót.",
      systemInstruction = "Summarize emails into crisp bullet points highlighting sender intent, key decisions, deadlines, and required actions.",
      useMemory = true,
    )
    val FORMAL_WRITER = AiPersona(
      id = "formal_writer",
      name = "Viết mail công việc",
      description = "Văn phong lịch sự, rõ ràng, chuyên nghiệp cho email đối ngoại.",
      systemInstruction = "Draft clear, polite, professional business emails with structured paragraphs and proper greetings/sign-offs.",
      useMemory = true,
    )
    val BUILT_INS = listOf(DEFAULT, NO_MEMORY, QUICK_SUMMARY, FORMAL_WRITER)
  }
}

@Serializable
data class ChatConversation(
  val id: String,
  val accountId: String,
  val title: String,
  val createdAtMs: Long,
  val updatedAtMs: Long,
  val isPinned: Boolean = false,
  val providerId: AiProviderId = AiProviderId.GEMINI,
  val modelId: String = "gemini-4-hydrogen",
  val personaId: String = AiPersona.DEFAULT.id,
  val personaSnapshotJson: String = "",
  val useMemory: Boolean = true,
  val attachedThreadId: String? = null,
  val attachedThreadSubject: String? = null,
  val compactSummary: String? = null,
  val taskStatus: String = "idle",
  val taskPauseReason: String? = null,
  val folder: String? = null,
  val tags: List<String> = emptyList(),
  val parentConversationId: String? = null,
  val forkedFromMessageId: String? = null,
  val isIncognito: Boolean = false,
)

@Serializable
data class ChatFolder(
  val id: String,
  val accountId: String,
  val name: String,
  val colorHex: String = "#7B8CFF",
  val iconKey: String = "folder",
  val createdAtMs: Long = 0L,
)

@Serializable
enum class MessageRole { USER, ASSISTANT, SYSTEM }

@Serializable
enum class ActionTier { READ_ONLY, LIGHT_WRITE, SENSITIVE }

@Serializable
enum class StepStatus { RUNNING, SUCCESS, FAILED, REJECTED, AWAITING_APPROVAL, TERMINATED }

@Serializable
data class AgentStep(
  val id: String,
  val toolName: String,
  val title: String,
  val inputJson: String = "{}",
  val outputPreview: String = "",
  val fullOutput: String? = null,
  val detailPending: Boolean = false,
  val errorMessage: String? = null,
  val status: StepStatus = StepStatus.RUNNING,
  val tier: ActionTier = ActionTier.READ_ONLY,
  val startedAtMs: Long = 0L,
  val endedAtMs: Long = 0L,
  val waitedMs: Long = 0L,
) {
  val durationMs: Long get() = ((endedAtMs - startedAtMs) - waitedMs).coerceAtLeast(0L)
}

@Serializable
data class EmailCitation(
  val accountId: String,
  val threadId: String,
  val subject: String,
  val senderName: String,
  val timestampMs: Long = 0L,
)

@Serializable
data class ChatHistoryMatch(
  val conversationId: String,
  val messageId: String? = null,
  val title: String,
  val excerpt: String = "",
  val updatedAtMs: Long = 0L,
)

@Serializable
data class ChatMemoryReceipt(
  val memoryId: String,
  val action: String, // "saved" | "updated" | "unchanged" | "consolidated"
  val snippet: String,
  val category: String = "general",
  val isEnabled: Boolean = true,
)

@Serializable
enum class TodoStatus { PENDING, IN_PROGRESS, COMPLETED }

@Serializable
data class TodoItem(
  val content: String,
  val status: TodoStatus = TodoStatus.PENDING,
)

@Serializable
enum class ReminderRepeat { NONE, DAILY, WEEKLY }

@Serializable
data class ReminderItem(
  val id: String,
  val accountId: String,
  val conversationId: String,
  val text: String,
  val triggerAtMs: Long,
  val repeat: ReminderRepeat = ReminderRepeat.NONE,
  val isCancelled: Boolean = false,
  val createdAtMs: Long = 0L,
)

@Serializable
data class PendingAction(
  val id: String,
  val conversationId: String,
  val toolCallId: String,
  val toolName: String,
  val tier: ActionTier,
  val title: String,
  val summary: String,
  val payloadJson: String,
  val affectedCount: Int = 1,
  val createdAtMs: Long = 0L,
)

@Serializable
data class AiArtifact(
  val id: String,
  val kind: String, // "draft" | "digest" | "file" | "chart" | "calendar" | "triage"
  val title: String,
  val content: String,
  val toEmail: String? = null,
  val subject: String? = null,
  val replyToThreadId: String? = null,
  val draftId: String? = null,
  val isSent: Boolean = false,
  val sentAtMs: Long? = null,
  val fileName: String? = null,
  val filePath: String? = null,
  val mimeType: String? = null,
  val sizeBytes: Long = 0L,
  val chartJson: String? = null,
  val metaJson: String? = null,
)

@Serializable
data class ChartDataPoint(
  val label: String,
  val value: Double,
  val valueFormatted: String = "",
)

@Serializable
data class ChartArtifactData(
  val chartType: String = "bar", // "bar" | "line" | "pie"
  val title: String,
  val subtitle: String = "",
  val unit: String = "",
  val points: List<ChartDataPoint> = emptyList(),
)

@Serializable
data class CalendarProposalMeta(
  val title: String,
  val description: String = "",
  val location: String = "",
  val startAtMs: Long = 0L,
  val endAtMs: Long = 0L,
  val attendees: List<String> = emptyList(),
  val allDay: Boolean = false,
)

@Serializable
data class TriageThreadCardItem(
  val threadId: String,
  val senderName: String,
  val senderEmail: String,
  val subject: String,
  val summary: String,
  val suggestedReply: String = "",
  val priority: String = "normal", // "high" | "normal" | "low"
  val actionHint: String = "reply", // "reply" | "archive" | "remind"
)

@Serializable
data class TriageDeckMeta(
  val items: List<TriageThreadCardItem> = emptyList(),
)

@Serializable
data class TrackedRecord(
  val id: String,
  val accountId: String,
  val type: String, // "commitment" | "expense" | "waiting_reply"
  val title: String,
  val counterparty: String = "",
  val amount: String = "",
  val currency: String = "",
  val dueAtMs: Long = 0L,
  val status: String = "open", // "open" | "done" | "dismissed"
  val threadId: String = "",
  val messageId: String = "",
  val notes: String = "",
  val createdAtMs: Long = 0L,
  val updatedAtMs: Long = 0L,
)

@Serializable
data class AttachmentSearchHit(
  val id: String,
  val threadId: String,
  val messageId: String,
  val attachmentId: String,
  val fileName: String,
  val senderName: String,
  val subject: String,
  val excerpt: String,
)

@Serializable
data class MailMergeJobSummary(
  val id: String,
  val subjectTemplate: String,
  val status: String,
  val totalCount: Int,
  val sentCount: Int,
  val failedCount: Int,
  val lastError: String? = null,
)

@Serializable
data class ChatMessageVariant(
  val content: String,
  val reasoningContent: String? = null,
  val modelId: String? = null,
  val createdAtMs: Long = 0L,
)

@Serializable
data class PromptTemplate(
  val id: String,
  val accountId: String,
  val title: String,
  val content: String,
  val category: String = "general",
  val updatedAtMs: Long = 0L,
)

@Serializable
data class PhishingAssessment(
  val riskLevel: String = "safe", // "safe" | "suspicious" | "high"
  val reasons: List<String> = emptyList(),
  val recommendedAction: String = "",
  val source: String = "heuristic", // "heuristic" | "ai"
)

@Serializable
data class SmartCardData(
  val type: String = "none", // "invoice" | "flight" | "order" | "otp" | "meeting" | "none"
  val title: String = "",
  val amount: String = "",
  val currency: String = "",
  val dueDateIso: String = "",
  val referenceCode: String = "",
  val otpCode: String = "",
  val eventStartIso: String = "",
  val eventLocation: String = "",
)

@Serializable
data class PreSendCheckResult(
  val ok: Boolean = true,
  val warnings: List<String> = emptyList(),
  val suggestion: String = "",
)

@Serializable
data class SmartReplySuggestion(
  val label: String,
  val body: String,
)

@Serializable
data class ChatMessage(
  val id: String,
  val conversationId: String,
  val role: MessageRole,
  val content: String,
  val createdAtMs: Long,
  val isStreaming: Boolean = false,
  val steps: List<AgentStep> = emptyList(),
  val citations: List<EmailCitation> = emptyList(),
  val pendingActions: List<PendingAction> = emptyList(),
  val artifacts: List<AiArtifact> = emptyList(),
  val chatHistoryMatches: List<ChatHistoryMatch> = emptyList(),
  val memoryReceipts: List<ChatMemoryReceipt> = emptyList(),
  val webSources: List<WebSourceReceipt> = emptyList(),
  val errorTitle: String? = null,
  val errorMessage: String? = null,
  val isAuthError: Boolean = false,
  val isQuotaExhausted: Boolean = false,
  val providerLabel: String? = null,
  val modelId: String? = null,
  val durationMs: Long = 0L,
  val waitedMs: Long = 0L,
  val isSystemNotice: Boolean = false,
  val isPinned: Boolean = false,
  val feedback: String? = null, // "up" | "down" | null
  val promptTokens: Int = 0,
  val completionTokens: Int = 0,
  val cachedInputTokens: Int = 0,
  val cacheWriteTokens: Int = 0,
  val cacheReported: Boolean = false,
  val reasoningContent: String? = null,
  val contextSummary: String? = null,
  val variants: List<ChatMessageVariant> = emptyList(),
  val activeVariantIndex: Int = 0,
)

@Serializable
data class UsageEventRecord(
  val id: Long = 0L,
  val conversationId: String,
  val turnId: String,
  val providerName: String,
  val model: String,
  val inputTokens: Long,
  val outputTokens: Long,
  val cachedTokens: Long = 0L,
  val cacheWriteTokens: Long = 0L,
  val reasoningTokens: Long? = null,
  val cacheReported: Boolean = false,
  val createdAtMs: Long,
)

@Serializable
data class UsageStatSnapshot(
  val toolCallsTotal: Int = 0,
  val webSearchCalls: Int = 0,
  val webSearchCacheHits: Int = 0,
  val fallbackSwitches: Int = 0,
  val toolBreakdown: Map<String, Int> = emptyMap(),
) {
  val cacheHitRatePercent: Int
    get() = if (webSearchCalls <= 0) 0 else ((webSearchCacheHits * 100f) / webSearchCalls).toInt().coerceIn(0, 100)
}

@Serializable
enum class SearchDepth(
  val labelVi: String,
  val summaryVi: String,
  val maxSources: Int?,
) {
  OFF("Tắt", "Chỉ dùng URL có sẵn, không tìm kiếm web", 0),
  STANDARD("Tiêu chuẩn", "Tìm kiếm nhanh & đọc 4 trang hàng đầu", null),
  DEEP("Chuyên sâu", "Tối đa 8 nguồn · Tự động đọc trích đoạn sâu", 8),
  DEEP_RESEARCH("Nghiên cứu sâu", "Tối đa 16 nguồn · Đối chiếu đa góc nhìn", 16),
}

@Serializable
data class WebSourceReceipt(
  val title: String,
  val url: String,
  val domain: String,
  val snippet: String = "",
  val date: String? = null,
  val via: String? = null,
)

@Serializable
data class SearchKeyEntry(
  val id: String,
  val label: String,
  val key: String,
  val enabled: Boolean = true,
  val cooldownUntilMs: Long = 0L,
  val cooldownStatus: Int? = null,
)

@Serializable
data class SearchKeyPool(
  val entries: List<SearchKeyEntry> = emptyList(),
  val nextIndex: Int = 0,
)

@Serializable
enum class SearchProviderKind(val labelVi: String) {
  FREE("Miễn phí"),
  ENGINE("Công cụ tìm kiếm"),
  AI("Tìm kiếm AI"),
}

@Serializable
data class WebSearchProviderInfo(
  val id: String,
  val name: String,
  val kind: SearchProviderKind,
  val keyUrl: String,
  val strength: String,
  val sharedKey: String? = null,
  val enabled: Boolean = true,
  val activeKeyCount: Int = 0,
  val totalKeyCount: Int = 0,
  val isReady: Boolean = false,
)

@Serializable
data class SearchKeyCheckResult(
  val ok: Boolean,
  val statusCode: Int? = null,
  val message: String = "",
  val retryAfterSeconds: Long? = null,
)

@Serializable
data class QueuedUserMessage(
  val id: String,
  val conversationId: String,
  val text: String,
  val steerImmediately: Boolean = false,
  val createdAtMs: Long,
) {
  fun withEditedText(newText: String): QueuedUserMessage = copy(text = newText)
}

@Serializable
data class AiMemoryItem(
  val id: String,
  val accountId: String,
  val content: String,
  val category: String = "general",
  val updatedAtMs: Long = 0L,
  val accessCount: Int = 0,
  val keywords: String = "",
  val triggerOnly: Boolean = false,
  val folder: String = category,
  val isPinned: Boolean = false,
  val isEnabled: Boolean = true,
  val lastUsedAtMs: Long = 0L,
)

@Serializable
data class SideQuestionEntry(
  val question: String,
  val answer: String,
  val isLoading: Boolean = false,
  val error: String? = null,
)

@Serializable
enum class ThemeMode(val labelVi: String) {
  DARK("Tối (Mặc định)"),
  LIGHT("Sáng"),
  SYSTEM("Theo hệ thống"),
}

@Serializable
data class AppPreferences(
  val themeMode: ThemeMode = ThemeMode.DARK,
  val activeAccountId: String? = null,
  val aiProvider: AiProviderId = AiProviderId.GEMINI,
  val geminiModelId: String = "gemini-4-hydrogen",
  val geminiThinkingLevel: GeminiThinkingMode = GeminiThinkingMode.AUTO,
  val kiloEnabledWithConsent: Boolean = false,
  val kiloModelId: String = "kilo-auto/free",
  val memoryEnabled: Boolean = true,
  val defaultPersonaId: String = AiPersona.DEFAULT.id,
  val swipeLeftAction: SwipeAction = SwipeAction.ARCHIVE,
  val swipeRightAction: SwipeAction = SwipeAction.TOGGLE_READ,
  val stallNoticeSeconds: Int = 20,
  val stallTimeoutSeconds: Int = 90,
  val showTodoPill: Boolean = true,
  val searchDepth: SearchDepth = SearchDepth.STANDARD,
  val disabledSearchProviders: Set<String> = emptySet(),
  // 1.1 Background sync & new email notifications
  val syncEnabled: Boolean = false,
  val syncIntervalMinutes: Int = 60,
  val syncWifiOnly: Boolean = false,
  val notifyNewMail: Boolean = true,
  val notifyImportantOnly: Boolean = false,
  val vipSenders: Set<String> = emptySet(),
  // 2.7 Auto-fallback
  val autoFallbackToKilo: Boolean = true,
  // 4.8 & 5.5 Per-account email signatures
  val accountSignatures: Map<String, String> = emptyMap(),
  // 7.7 Global Custom Instructions
  val customAboutMe: String = "",
  val customResponseStyle: String = "",
  // Prompt cache UI badge toggle
  val showCacheBadge: Boolean = true,
  // Token optimization settings
  val deferTools: Boolean = true,
  val autoCompactTokens: Int = 0,
  // Daily Briefing settings (off by default)
  val dailyBriefingEnabled: Boolean = false,
  val dailyBriefingMorningHour: Int = 8,
  val dailyBriefingEveningHour: Int = 20,
)
