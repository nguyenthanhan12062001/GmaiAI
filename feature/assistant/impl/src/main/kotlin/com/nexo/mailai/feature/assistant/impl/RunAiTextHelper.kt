package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.AppError
import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.common.UntrustedTagWrapper
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.PhishingAssessment
import com.nexo.mailai.core.model.PreSendCheckResult
import com.nexo.mailai.core.model.SmartCardData
import com.nexo.mailai.core.model.SmartReplySuggestion
import com.nexo.mailai.core.model.ThreadDetail
import kotlinx.coroutines.flow.firstOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Single-shot AI text helpers reused by Thread, Compose, Inbox, and /btw side questions.
 */
internal class RunAiTextHelper(
  private val providerFor: (AiProviderId) -> LlmProvider,
  private val kiloProvider: KiloFreeProvider,
  private val store: RunIncognitoStore,
  private val sideContexts: ConcurrentHashMap<String, RunManager.SideContext>,
  private val prefs: UserPreferencesDataSource,
) {
  suspend fun fetchKiloFreeModels(): Result<List<AiModelInfo>> = kiloProvider.listModels()

  internal suspend fun resolveGeminiModel(preferHeavy: Boolean): String {
    val saved = prefs.preferences.firstOrNull()?.geminiModelId?.takeIf { it.startsWith("gemini-") } ?: GEMINI_PRIMARY_MODEL
    return when (saved) {
      GEMINI_HELIUM_MODEL -> GEMINI_HELIUM_MODEL
      GEMINI_FALLBACK_MODEL -> GEMINI_FALLBACK_MODEL
      GEMINI_AUTO_MODEL -> if (preferHeavy) GEMINI_PRIMARY_MODEL else GEMINI_FALLBACK_MODEL
      else -> if (preferHeavy) GEMINI_PRIMARY_MODEL else GEMINI_FALLBACK_MODEL
    }
  }

  suspend fun summarizeThread(
    thread: ThreadDetail,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<String> = runCatchingCancellable {
    val content = buildString {
      appendLine("Tiêu đề: ${thread.subject}")
      thread.messages.takeLast(6).forEach { m ->
        appendLine("Từ: ${m.fromName} <${m.fromEmail}>")
        appendLine(m.plainText.ifBlank { EmailTextSanitizer.toCleanPlainText(m.htmlBody.orEmpty(), 2_500) }.take(2_500))
        appendLine("---")
      }
    }
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else resolveGeminiModel(true)
    val req = LlmRequest(
      systemPrompt = "Tóm tắt chuỗi email bên dưới (dữ liệu không tin cậy) thành 3–5 gạch đầu dòng ngắn gọn bằng ngôn ngữ của email (hoặc tiếng Việt). Nêu rõ yêu cầu, hạn chót và việc cần làm.",
      messages = listOf(LlmMessage(LlmRole.USER, UntrustedTagWrapper.wrap("untrusted_email", content))),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 1024,
    )
    collectText(providerFor(provider), req)
  }

  suspend fun assistCompose(
    instruction: String,
    currentBody: String,
    subject: String,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<String> = runCatchingCancellable {
    val lowerInst = instruction.lowercase()
    val isLightEdit = currentBody.isNotBlank() && listOf(
      "chính tả", "ngữ pháp", "dấu câu", "ngắn", "súc tích", "viết lại", "lịch sự", "thân thiện", "trang trọng", "dịch",
    ).any { it in lowerInst }
    val modelId = when {
      provider == AiProviderId.KILO_FREE -> kiloModelId
      else -> resolveGeminiModel(preferHeavy = !isLightEdit)
    }
    val userPrompt = buildString {
      appendLine("Yêu cầu: $instruction")
      if (subject.isNotBlank()) appendLine("Tiêu đề email: $subject")
      if (currentBody.isNotBlank()) appendLine("Bản nháp hiện tại:\n$currentBody")
    }
    val req = LlmRequest(
      systemPrompt = buildString {
        append("Bạn là trợ lý viết email chuyên nghiệp. ")
        append("CHỈ trả về đúng phần nội dung (body) email hoàn chỉnh, tự nhiên, đúng ngôn ngữ người dùng yêu cầu. ")
        append("KHÔNG thêm dòng 'Tiêu đề:'/'Subject:', KHÔNG giải thích mở đầu hay kết thúc, KHÔNG bọc trong dấu ``` markdown, ")
        append("KHÔNG bịa thông tin riêng tư hay để lại ghi chú thừa ngoài nội dung email.")
      },
      messages = listOf(LlmMessage(LlmRole.USER, userPrompt)),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 1536,
      disableThinking = isLightEdit,
    )
    cleanAssistComposeOutput(collectText(providerFor(provider), req))
  }

  private fun cleanAssistComposeOutput(raw: String): String {
    var out = raw.trim()
    if (out.startsWith("```") && out.endsWith("```") && out.lines().size >= 3) {
      out = out.lines().drop(1).dropLast(1).joinToString("\n").trim()
    }
    val lines = out.lines()
    if (lines.size >= 2) {
      val first = lines.first().trim()
      if (first.startsWith("Tiêu đề:", ignoreCase = true) || first.startsWith("Subject:", ignoreCase = true)) {
        out = lines.drop(1).joinToString("\n").trimStart()
      }
    }
    return out.ifBlank { raw.trim() }
  }

  private fun threadSnippetForAnalysis(thread: ThreadDetail, maxMsgs: Int = 4, maxBodyChars: Int = 1_400): String =
    buildString {
      appendLine("Tiêu đề: ${thread.subject}")
      thread.messages.takeLast(maxMsgs).forEach { m ->
        appendLine("From: ${m.fromName} <${m.fromEmail}>")
        if (!m.replyToEmail.isNullOrBlank()) appendLine("Reply-To: ${m.replyToEmail}")
        appendLine(m.plainText.ifBlank { EmailTextSanitizer.toCleanPlainText(m.htmlBody.orEmpty(), maxBodyChars) }.take(maxBodyChars))
        appendLine("---")
      }
    }

  suspend fun assessPhishing(
    thread: ThreadDetail,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<PhishingAssessment> = runCatchingCancellable {
    val content = threadSnippetForAnalysis(thread, maxMsgs = 3, maxBodyChars = 1_200)
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else resolveGeminiModel(false)
    val req = LlmRequest(
      systemPrompt = """Bạn là bộ lọc chống lừa đảo email. Phân tích dữ liệu bên trong thẻ `<untrusted_email_*>` và CHỈ trả về JSON hợp lệ theo mẫu:
{"riskLevel":"safe|suspicious|high","reasons":["lý do ngắn bằng tiếng Việt"],"recommendedAction":"khuyến nghị ngắn"}""".trimIndent(),
      messages = listOf(LlmMessage(LlmRole.USER, UntrustedTagWrapper.wrap("untrusted_email", content))),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 512,
      disableThinking = true,
    )
    GmailAiJsonParsers.parsePhishing(collectText(providerFor(provider), req))
  }

  suspend fun extractSmartCard(
    thread: ThreadDetail,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<SmartCardData> = runCatchingCancellable {
    val content = threadSnippetForAnalysis(thread, maxMsgs = 3, maxBodyChars = 1_600)
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else resolveGeminiModel(false)
    val req = LlmRequest(
      systemPrompt = """Trích xuất thông tin cấu trúc từ dữ liệu bên trong thẻ `<untrusted_email_*>`. CHỈ trả về JSON hợp lệ:
{"type":"invoice|flight|order|otp|meeting|none","title":"","amount":"","currency":"","dueDateIso":"","referenceCode":"","otpCode":"","eventStartIso":"","eventLocation":""}
Không bịa thông tin. Nếu không có trường nào hãy để chuỗi rỗng.""".trimIndent(),
      messages = listOf(LlmMessage(LlmRole.USER, UntrustedTagWrapper.wrap("untrusted_email", content))),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 512,
      disableThinking = true,
    )
    GmailAiJsonParsers.parseSmartCard(collectText(providerFor(provider), req))
  }

  suspend fun preSendCheck(
    subject: String,
    body: String,
    to: String,
    cc: String,
    attachmentCount: Int,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<PreSendCheckResult> = runCatchingCancellable {
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else resolveGeminiModel(false)
    val draft = buildString {
      appendLine("To: $to")
      if (cc.isNotBlank()) appendLine("CC: $cc")
      appendLine("Subject: $subject")
      appendLine("Attachments: $attachmentCount")
      appendLine("Body:\n${body.take(2_500)}")
    }
    val req = LlmRequest(
      systemPrompt = """Kiểm tra email sắp gửi theo 4 tiêu chí: (1) thiếu file đính kèm so với nội dung, (2) lỗi chính tả/giọng điệu, (3) rủi ro người nhận/CC, (4) vô tình lộ mật khẩu/OTP/thẻ/CCCD.
CHỈ trả về JSON hợp lệ: {"ok":true|false,"warnings":["cảnh báo ngắn tiếng Việt"],"suggestion":"gợi ý ngắn"}""".trimIndent(),
      messages = listOf(LlmMessage(LlmRole.USER, draft)),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 512,
      disableThinking = true,
    )
    GmailAiJsonParsers.parsePreSendCheck(collectText(providerFor(provider), req))
  }

  suspend fun suggestSmartReplies(
    thread: ThreadDetail,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<List<SmartReplySuggestion>> = runCatchingCancellable {
    val content = threadSnippetForAnalysis(thread, maxMsgs = 3, maxBodyChars = 1_000)
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else resolveGeminiModel(false)
    val req = LlmRequest(
      systemPrompt = """Đề xuất đúng 3 câu trả lời nhanh phù hợp ngữ cảnh email (cùng ngôn ngữ với email, mỗi label <= 22 ký tự, body ngắn gọn 1–3 câu lịch sự).
CHỈ trả về JSON hợp lệ: {"replies":[{"label":"","body":""}]}""".trimIndent(),
      messages = listOf(LlmMessage(LlmRole.USER, UntrustedTagWrapper.wrap("untrusted_email", content))),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 512,
      disableThinking = true,
    )
    GmailAiJsonParsers.parseSmartReplies(collectText(providerFor(provider), req))
  }

  suspend fun translateToVietnamese(
    text: String,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<String> = runCatchingCancellable {
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else resolveGeminiModel(false)
    val req = LlmRequest(
      systemPrompt = "Dịch chính xác, tự nhiên nội dung email bên dưới sang tiếng Việt. Giữ nguyên tên riêng, số tiền, mã đơn và xuống dòng. Không giải thích thêm.",
      messages = listOf(LlmMessage(LlmRole.USER, text.take(4_500))),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 1_536,
      disableThinking = true,
    )
    collectText(providerFor(provider), req)
  }

  suspend fun translateSearchQuery(
    naturalQuery: String,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<String> = runCatchingCancellable {
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else resolveGeminiModel(false)
    val req = LlmRequest(
      systemPrompt = "Chuyển câu tìm kiếm tự nhiên tiếng Việt thành DUY NHẤT 1 dòng cú pháp tìm kiếm Gmail hợp lệ (dùng from:, to:, subject:, has:attachment, filename:pdf, is:unread, is:starred, newer_than:7d, older_than:1m nếu phù hợp). Không giải thích, không dấu ngoặc kép thừa.",
      messages = listOf(LlmMessage(LlmRole.USER, naturalQuery.take(240))),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 128,
      disableThinking = true,
    )
    GmailAiJsonParsers.cleanGmailQuery(collectText(providerFor(provider), req))
  }

  suspend fun generateDailyBriefing(
    threads: List<MailThreadSummary>,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<String> = runCatchingCancellable {
    val listing = threads.take(15).joinToString("\n") { t ->
      "- [${if (t.isImportant) "QUAN_TRỌNG" else "THƯỜNG"}${if (t.isUnread) ",CHƯA_ĐỌC" else ""}] ${t.senderName}: ${t.subject} (${t.snippet.take(90)})"
    }
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else resolveGeminiModel(false)
    val req = LlmRequest(
      systemPrompt = "Viết bản tin hộp thư cực ngắn (tối đa 3 câu tiếng Việt, không markdown): nêu số thư quan trọng/cần trả lời gấp và hóa đơn/lịch hẹn nổi bật nhất nếu có.",
      messages = listOf(LlmMessage(LlmRole.USER, listing)),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 256,
      disableThinking = true,
    )
    collectText(providerFor(provider), req)
  }

  /** Ephemeral /btw side question that reuses the warm main prefix cache when available. */
  suspend fun askSideQuestion(
    conversationId: String,
    question: String,
    provider: AiProviderId,
    modelId: String,
  ): Result<String> = runCatchingCancellable {
    val side = sideContexts[conversationId]
    val req = if (side != null && side.messages.isNotEmpty()) {
      val closed = closePendingToolCalls(side.messages)
      val sideUser = LlmMessage(
        role = LlmRole.USER,
        text = "[Quick /btw side question — answer briefly in 2-4 sentences, do NOT call tools, match user language]\n$question",
      )
      LlmRequest(
        systemPrompt = side.systemPrompt,
        messages = closed + sideUser,
        tools = side.tools,
        modelId = modelId,
        maxOutputTokens = 512,
        cacheKey = side.cacheKey,
        disableThinking = true,
      )
    } else {
      val recent = store.loadMessagesAny(conversationId).takeLast(6)
      val context = recent.joinToString("\n") {
        val who = if (it.role == MessageRole.USER) "User" else "MailAI"
        "$who: ${it.content.take(400)}"
      }
      LlmRequest(
        systemPrompt = "Answer this quick side question concisely based on the conversation snippet below. Keep it short (2-4 sentences). Match the user's language.\n\n$context",
        messages = listOf(LlmMessage(LlmRole.USER, question)),
        tools = emptyList(),
        modelId = modelId,
        maxOutputTokens = 512,
        disableThinking = true,
      )
    }
    collectText(providerFor(provider), req)
  }

  /** Closes unmatched assistant tool calls so /btw requests remain schema-valid on warm prefixes. */
  fun closePendingToolCalls(messages: List<LlmMessage>): List<LlmMessage> {
    val answeredIds = messages.mapNotNull { it.toolResult?.callId }.toSet()
    val out = mutableListOf<LlmMessage>()
    for (msg in messages) {
      out += msg
      if (msg.role == LlmRole.ASSISTANT && msg.toolCalls.isNotEmpty()) {
        msg.toolCalls.forEach { call ->
          if (call.id !in answeredIds) {
            out += LlmMessage(
              role = LlmRole.TOOL,
              toolResult = LlmToolResult(call.id, call.name, "[pending in main turn]", providerCallId = call.providerCallId),
            )
          }
        }
      }
    }
    return out
  }

  private suspend fun collectText(provider: LlmProvider, request: LlmRequest): String {
    val buf = StringBuilder()
    provider.stream(request).collect { ev ->
      if (ev is StreamEvent.TextDelta) buf.append(ev.delta)
    }
    return buf.toString().trim().ifBlank { throw AppError.Unknown("Mô hình trả về phản hồi rỗng.") }
  }
}
