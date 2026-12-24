package com.nexo.mailai.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class AiProviderId(val displayName: String) {
  GEMINI("Gemini (Firebase AI Logic)"),
  KILO_FREE("Kilo Free Gateway"),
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
  val kind: String, // "draft" | "digest"
  val title: String,
  val content: String,
  val toEmail: String? = null,
  val subject: String? = null,
  val replyToThreadId: String? = null,
  val draftId: String? = null,
  val isSent: Boolean = false,
  val sentAtMs: Long? = null,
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
)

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
)
