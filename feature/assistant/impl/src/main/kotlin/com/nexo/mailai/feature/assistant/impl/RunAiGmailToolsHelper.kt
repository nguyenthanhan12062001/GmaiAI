package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.AppError
import com.nexo.mailai.core.common.UntrustedTagWrapper
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ContactRadarReport
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.PlaybookCompilationDraft
import com.nexo.mailai.core.model.TriageThreadCardItem
import com.nexo.mailai.core.model.VisionAnalysisResult

/**
 * AI execution helpers for the 5-feature Gmail AI suite:
 * Swipe Triage Deck, Natural-Language Playbooks, Project/Contact Radar, and Vision Scanner.
 */
internal class RunAiGmailToolsHelper(
  private val providerFor: (AiProviderId) -> LlmProvider,
  private val resolveGeminiModel: suspend (preferHeavy: Boolean) -> String,
) {

  suspend fun generateTriageCards(
    threads: List<MailThreadSummary>,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<List<TriageThreadCardItem>> = runCatchingCancellable {
    if (threads.isEmpty()) return@runCatchingCancellable emptyList()
    val batch = threads.take(10)
    val listing = batch.joinToString("\n\n") { t ->
      """
      threadId: ${t.threadId}
      from: ${t.senderName} <${t.senderEmail}>
      unread: ${t.isUnread}, important: ${t.isImportant}
      subject: ${t.subject}
      snippet: ${t.snippet.take(240)}
      """.trimIndent()
    }
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else resolveGeminiModel(false)
    val req = LlmRequest(
      systemPrompt = """Bạn là trợ lý phân loại hộp thư nhanh (Inbox Zero 60s). Đọc danh sách email trong `<untrusted_email_*>` và CHỈ trả về JSON hợp lệ:
{"cards":[{"threadId":"","summary":"tóm tắt 1-2 câu tiếng Việt nêu rõ việc cần làm","suggestedReply":"mẫu trả lời ngắn 1-2 câu cùng ngôn ngữ email (hoặc rỗng nếu chỉ cần đọc/lưu trữ)","priority":"high|normal|low","actionHint":"reply|archive|remind"}]}
Giữ đúng `threadId` được cung cấp. Không bịa nội dung ngoài email.""".trimIndent(),
      messages = listOf(LlmMessage(LlmRole.USER, UntrustedTagWrapper.wrap("untrusted_email", listing))),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 1536,
      disableThinking = true,
    )
    GmailAiFeatureParsers.parseTriageCards(collectText(providerFor(provider), req), batch)
  }

  suspend fun compilePlaybookRule(
    instruction: String,
    availableLabels: List<String>,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<PlaybookCompilationDraft> = runCatchingCancellable {
    val clean = instruction.trim()
    require(clean.isNotBlank()) { "Vui lòng mô tả quy tắc bạn muốn tự động hóa." }
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else resolveGeminiModel(false)
    val labelsNote = if (availableLabels.isNotEmpty()) {
      "Các nhãn hiện có trong Gmail: ${availableLabels.take(20).joinToString(", ")}"
    } else {
      "Hiện chưa có nhãn tùy chỉnh."
    }
    val req = LlmRequest(
      systemPrompt = """Chuyển mô tả tự động hóa email thành JSON quy tắc lọc Gmail hợp lệ.
$labelsNote
Action hợp lệ DUY NHẤT thuộc: MARK_READ, STAR, ARCHIVE, APPLY_LABEL, MARK_IMPORTANT, TRASH.
CHỈ trả về JSON:
{"name":"tên quy tắc ngắn gọn","fromContains":"từ khóa người gửi hoặc domain (có thể rỗng)","subjectContains":"từ khóa tiêu đề (có thể rỗng)","action":"MARK_READ|STAR|ARCHIVE|APPLY_LABEL|MARK_IMPORTANT|TRASH","labelName":"chỉ điền nếu action=APPLY_LABEL","explanation":"giải thích 1 câu tiếng Việt"}""".trimIndent(),
      messages = listOf(LlmMessage(LlmRole.USER, clean.take(500))),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 512,
      disableThinking = true,
    )
    GmailAiFeatureParsers.parsePlaybookCompilation(collectText(providerFor(provider), req), clean)
  }

  suspend fun synthesizeProjectRadar(
    targetQuery: String,
    threadSnippets: List<String>,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<ContactRadarReport> = runCatchingCancellable {
    val cleanTarget = targetQuery.trim()
    require(cleanTarget.isNotBlank()) { "Vui lòng nhập tên liên hệ hoặc dự án." }
    val contextBlock = threadSnippets.take(15).joinToString("\n\n---\n\n")
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else resolveGeminiModel(true)
    val req = LlmRequest(
      systemPrompt = """Bạn là Radar Dự án & Liên hệ trong Gmail. Phân tích các email/dữ liệu trong `<untrusted_email_*>` về "$cleanTarget".
CHỈ trả về JSON hợp lệ tiếng Việt:
{"relationshipSummary":"tổng quan 2-3 câu về mối quan hệ/trạng thái dự án","openCommitments":["cam kết hoặc việc đang chờ..."],"timeline":[{"threadId":"","dateLabel":"dd/MM hoặc Gần đây","summary":"sự kiện/trao đổi chính","direction":"received|sent|task"}],"nextSuggestedAction":"1 bước hành động tiếp theo cụ thể"}
Giữ đúng `threadId` nếu có trong dữ liệu. Không bịa đặt.""".trimIndent(),
      messages = listOf(
        LlmMessage(
          LlmRole.USER,
          UntrustedTagWrapper.wrap(
            "untrusted_email",
            contextBlock.ifBlank { "Không tìm thấy email khớp với $cleanTarget." },
          ),
        ),
      ),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 1536,
      disableThinking = false,
    )
    GmailAiFeatureParsers.parseContactRadar(collectText(providerFor(provider), req), cleanTarget)
  }

  suspend fun analyzeVisionImage(
    imageBytes: ByteArray,
    mimeType: String,
    mode: String,
    customPrompt: String,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<VisionAnalysisResult> = runCatchingCancellable {
    require(imageBytes.isNotEmpty()) { "Ảnh trống hoặc không đọc được dữ liệu." }
    val safeMode = mode.lowercase().takeIf { it in setOf("receipt", "document", "draft") } ?: "receipt"
    val modelId = if (provider == AiProviderId.KILO_FREE) kiloModelId else resolveGeminiModel(false)
    val modeHint = when (safeMode) {
      "receipt" -> "Trích xuất hóa đơn/giao dịch để lưu chi tiêu: title, merchantOrSender, amount (chỉ số hoặc số kèm dấu phẩy), currency (VD: VND/USD), dateIso (yyyy-MM-dd nếu thấy), summary."
      "document" -> "Tóm tắt nội dung chính, mốc thời gian, đầu việc quan trọng từ ảnh tài liệu/bảng biểu/giấy tờ."
      else -> "Đọc ảnh và soạn sẵn email chuyên nghiệp bằng tiếng Việt (suggestedEmailSubject, suggestedEmailBody) để gửi cho đối tác/đồng nghiệp."
    }
    val userText = buildString {
      appendLine("Chế độ phân tích: $safeMode.")
      appendLine(modeHint)
      if (customPrompt.isNotBlank()) appendLine("Yêu cầu thêm: ${customPrompt.trim()}")
    }
    val req = LlmRequest(
      systemPrompt = """Bạn là Gemini Vision cho Gmail. Đọc ảnh đính kèm và CHỈ trả về JSON hợp lệ tiếng Việt:
{"mode":"$safeMode","title":"tiêu đề ngắn","summary":"tóm tắt 2-4 câu","amount":"","currency":"VND","merchantOrSender":"","dateIso":"","suggestedEmailSubject":"","suggestedEmailBody":""}
Không bịa số tiền hay thông tin không thấy trong ảnh.""".trimIndent(),
      messages = listOf(
        LlmMessage(
          role = LlmRole.USER,
          text = userText,
          images = listOf(LlmImagePart(mimeType = mimeType, bytes = imageBytes)),
        ),
      ),
      tools = emptyList(),
      modelId = modelId,
      maxOutputTokens = 1024,
      disableThinking = true,
    )
    GmailAiFeatureParsers.parseVisionAnalysis(collectText(providerFor(provider), req), safeMode)
  }

  private suspend fun collectText(provider: LlmProvider, request: LlmRequest): String {
    val buf = StringBuilder()
    provider.stream(request).collect { ev ->
      if (ev is StreamEvent.TextDelta) buf.append(ev.delta)
    }
    return buf.toString().trim().ifBlank { throw AppError.Unknown("Mô hình trả về phản hồi rỗng.") }
  }
}
