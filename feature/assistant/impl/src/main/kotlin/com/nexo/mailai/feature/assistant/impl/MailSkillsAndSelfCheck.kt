package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.ActionTier
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * Pure-Kotlin post-draft & post-turn self-verification (§9.3).
 * Zero LLM calls: checks recipients, ungrounded numbers/dates, attachment cues,
 * and false completion claims ("đã gửi", "đã xóa", "đã lưu trữ", "đã hủy").
 */
internal object DraftSelfCheck {

  private val emailRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
  private val dateRegex = Regex("""(?<![\p{L}\p{N}])\d{1,2}[/-]\d{1,2}(?:[/-]\d{2,4})?(?![\p{L}\p{N}])""")
  private val amountRegex = Regex(
    """(?<![\p{L}\p{N}])(?:\d{1,3}(?:[.,]\d{3})+(?:\s?(?:VND|VNĐ|đ|USD|\$))?|\$\s?\d+(?:[.,]\d{1,2})?|\d+(?:[.,]\d+)?\s?(?:triệu|VND|VNĐ|đ|USD))(?![\p{L}\p{N}])""",
    RegexOption.IGNORE_CASE,
  )

  private data class ClaimRule(
    val labelVi: String,
    val regex: Regex,
    val validTools: Set<String>,
  )

  private val completionClaimRules = listOf(
    ClaimRule(
      labelVi = "đã gửi email",
      regex = Regex("""(?<![\p{L}\p{N}])(đã gửi email|đã gửi thư|đã gửi xong|sent the email|email has been sent)(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE),
      validTools = setOf("send_email", "send_draft", "mail_merge_send", "mail_merge_test"),
    ),
    ClaimRule(
      labelVi = "đã xóa thư/tệp",
      regex = Regex("""(?<![\p{L}\p{N}])(đã xóa (?:email|thư|chuỗi thư|tệp|file)|moved to trash|deleted the (?:email|file))(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE),
      validTools = setOf("trash_threads", "batch_email_action", "delete_file"),
    ),
    ClaimRule(
      labelVi = "đã lưu trữ thư",
      regex = Regex("""(?<![\p{L}\p{N}])(đã lưu trữ (?:email|thư|chuỗi thư)|archived the (?:email|thread))(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE),
      validTools = setOf("set_thread_flags", "batch_email_action"),
    ),
    ClaimRule(
      labelVi = "đã hủy chiến dịch/lời nhắc",
      regex = Regex("""(?<![\p{L}\p{N}])(đã hủy (?:chiến dịch|lời nhắc|reminder|mail merge))(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE),
      validTools = setOf("mail_merge_cancel", "reminder_cancel"),
    ),
  )

  /** Checks a draft or outgoing email before saving/sending and returns Vietnamese warning lines. */
  fun checkDraft(
    to: String,
    cc: String = "",
    bcc: String = "",
    subject: String,
    body: String,
    hasAttachments: Boolean,
    knownEmails: Set<String> = emptySet(),
    sourceContextText: String = "",
  ): List<String> {
    val warnings = mutableListOf<String>()

    // 1. Missing attachment cue check
    MailSafetyGuards.missingAttachmentWarning(subject, body, hasAttachments)?.let { warnings += it }

    // 2. Recipient not seen in known context/contacts (only when knownEmails is non-empty)
    if (knownEmails.isNotEmpty()) {
      val knownLower = knownEmails.mapTo(mutableSetOf()) { it.trim().lowercase(Locale.ROOT) }
      val recipients = emailRegex.findAll("$to,$cc,$bcc").map { it.value.lowercase(Locale.ROOT) }.distinct().toList()
      val unknown = recipients.filter { it !in knownLower }
      if (unknown.isNotEmpty()) {
        warnings += "Người nhận chưa thấy trong chuỗi thư/ngữ cảnh gốc: ${unknown.take(3).joinToString(", ")}."
      }
    }

    // 3. Ungrounded monetary amounts & dates when sourceContextText is provided
    if (sourceContextText.isNotBlank()) {
      val draftCombined = "$subject\n$body"
      val normalizedSourceDigits = normalizeTokens(sourceContextText)
      val sourceDates = dateRegex.findAll(sourceContextText).mapTo(mutableSetOf()) { it.value }

      val draftAmounts = amountRegex.findAll(draftCombined).map { it.value.trim() }.distinct().toList()
      val ungroundedAmounts = draftAmounts.filter { amt ->
        val token = normalizeTokens(amt)
        token.length >= 4 && !normalizedSourceDigits.contains(token)
      }
      if (ungroundedAmounts.isNotEmpty()) {
        warnings += "Số tiền trong bản nháp chưa thấy khớp nguồn đối chiếu: ${ungroundedAmounts.take(3).joinToString(", ")}."
      }

      val draftDates = dateRegex.findAll(draftCombined).map { it.value }.distinct().toList()
      val ungroundedDates = draftDates.filter { it !in sourceDates }
      if (ungroundedDates.isNotEmpty()) {
        warnings += "Ngày trong bản nháp chưa thấy trong chuỗi thư gốc: ${ungroundedDates.take(3).joinToString(", ")}."
      }
    }

    return warnings
  }

  /**
   * Detects when assistant text claims a sensitive action completed even though no matching
   * tool succeeded during this turn.
   */
  fun checkCompletionClaims(responseText: String, succeededTools: Set<String>): List<String> {
    if (responseText.isBlank()) return emptyList()
    // Ignore hedged phrases like "chưa gửi", "đang chờ duyệt", "không thể xóa"
    val lower = responseText.lowercase(Locale.ROOT)
    val warnings = mutableListOf<String>()
    for (rule in completionClaimRules) {
      val match = rule.regex.find(lower) ?: continue
      val prefix = lower.substring((match.range.first - 14).coerceAtLeast(0), match.range.first)
      val negated = prefix.contains("chưa") || prefix.contains("không") || prefix.contains("not ") || prefix.contains("chờ")
      if (!negated && rule.validTools.none { it in succeededTools }) {
        warnings += "Kiểm tra an toàn: Phản hồi nhắc \"${rule.labelVi}\" nhưng chưa ghi nhận công cụ tương ứng hoàn tất trong lượt này."
      }
    }
    return warnings
  }

  fun formatDraftWarnings(warnings: List<String>): String =
    if (warnings.isEmpty()) "" else warnings.joinToString("\n") { "⚠ $it" }

  fun extractEmails(text: String): Set<String> =
    emailRegex.findAll(text).mapTo(mutableSetOf()) { it.value.lowercase(Locale.ROOT) }

  private fun normalizeTokens(text: String): String =
    text.replace(Regex("[.,\\s]"), "").lowercase(Locale.ROOT)
}

/**
 * On-demand Skill / Playbook registry (§9.4).
 * Only a tiny 1-line index is added to the static prompt; full instructions load via `load_skill(name)`.
 */
internal data class MailSkill(
  val name: String,
  val summary: String,
  val recommendedTools: List<String>,
  val instructions: String,
)

internal object MailSkillRegistry {
  const val TOOL_NAME = "load_skill"

  val skills: List<MailSkill> = listOf(
    MailSkill(
      name = "bulk_mail_merge",
      summary = "Quy trình an toàn gộp bảng & gửi hàng loạt theo mẫu",
      recommendedTools = listOf(
        "inspect_table", "merge_tables", "map_columns", "filter_rows", "dedupe_rows",
        "validate_recipients", "mail_merge_preview", "mail_merge_test", "mail_merge_send",
        "check_bounces", "check_replies", "export_report",
      ),
      instructions = """
        1. Luôn gọi `inspect_table` trước để xem cột/số dòng (giấu PII).
        2. Nếu nhiều tệp: dùng `merge_tables` hoặc `map_columns` để chuẩn hóa cột.
        3. Dùng `filter_rows` / `dedupe_rows` nếu cần lọc trùng hoặc điều kiện.
        4. Bắt buộc gọi `validate_recipients` rồi `mail_merge_preview` để tạo bản xem trước trên Room.
        5. Gợi ý người dùng chạy `mail_merge_test` gửi thử cho chính mình trước khi gọi `mail_merge_send` (luôn chờ thẻ duyệt).
        6. Sau khi gửi xong có thể kiểm tra `check_bounces`, `check_replies`, hoặc `export_report`.
      """.trimIndent(),
    ),
    MailSkill(
      name = "inbox_cleanup",
      summary = "Dọn dẹp hộp thư quảng cáo/OTP cũ & hủy đăng ký an toàn",
      recommendedTools = listOf("sender_cleanup_report", "unsubscribe_candidates", "search_emails", "batch_email_action"),
      instructions = """
        1. Gọi `sender_cleanup_report` hoặc `unsubscribe_candidates` để thống kê người gửi rác/bản tin ít đọc.
        2. Trình bày rõ số lượng thư sẽ bị tác động theo từng nhóm (OTP cũ, quảng cáo, thông báo).
        3. Tuyệt đối KHÔNG xóa thư hóa đơn, ngân hàng, hợp đồng, vé máy bay nếu chưa được yêu cầu rõ.
        4. Chỉ thực thi qua `batch_email_action` và chờ người dùng bấm xác nhận trên thẻ duyệt.
      """.trimIndent(),
    ),
    MailSkill(
      name = "invoice_summary",
      summary = "Quét hóa đơn, biên lai & tổng hợp chi phí chính xác bằng BigDecimal",
      recommendedTools = listOf("expense_ledger", "search_emails", "read_attachment", "calculate_stats", "create_file"),
      instructions = """
        1. Ưu tiên gọi `expense_ledger` hoặc `search_emails` với từ khóa mở rộng (hóa đơn, invoice, receipt, biên lai).
        2. Đọc tệp đính kèm bằng `read_attachment` khi cần kiểm tra số tiền, ngày đến hạn, mã tham chiếu.
        3. Cộng tổng và thống kê bằng `calculate_stats` hoặc `summarize_table` (không tính nhẩm).
        4. Nếu người dùng muốn xuất báo cáo: tạo CSV/XLSX/DOCX bằng `create_file`.
      """.trimIndent(),
    ),
    MailSkill(
      name = "customer_reply",
      summary = "Soạn phản hồi khách hàng chuẩn giọng điệu & kiểm tra trước khi tạo nháp",
      recommendedTools = listOf("read_thread", "contact_brief", "template_list", "create_draft"),
      instructions = """
        1. Đọc toàn bộ `read_thread` và kiểm tra cảnh báo Reply-To lệch From nếu có.
        2. Tham khảo `template_list` hoặc `contact_brief` để giữ đúng văn phong và ngữ cảnh cũ.
        3. Đề xuất phương án ngắn gọn/trang trọng/thân thiện nếu chưa rõ giọng điệu.
        4. Kiểm tra lại người nhận, số tiền, ngày hẹn và tệp đính kèm trước khi gọi `create_draft`.
      """.trimIndent(),
    ),
    MailSkill(
      name = "follow_up_tracking",
      summary = "Theo dõi thư đã gửi chưa phản hồi & Radar lời hứa",
      recommendedTools = listOf("commitment_scan", "search_emails", "watch_thread_reply", "create_draft"),
      instructions = """
        1. Chạy `commitment_scan` hoặc `search_emails(query="in:sent newer_than:14d")`.
        2. Phân loại rõ: (a) Đã hứa nhưng chưa gửi lại, (b) Đã gửi nhưng đối phương chưa trả lời quá 3 ngày.
        3. Với chuỗi cần canh phản hồi, gợi ý `watch_thread_reply` hoặc tạo nháp nhắc nhẹ bằng `create_draft`.
      """.trimIndent(),
    ),
  ) + MailQuickWorkflows.items
    .filter { it.id !in setOf("invoices_table", "cleanup_promo", "follow_up") }
    .map { wf ->
      MailSkill(
        name = wf.id,
        summary = wf.labelVi,
        recommendedTools = emptyList(),
        instructions = wf.prompt,
      )
    }

  val schema: ToolSchema = ToolSchema(
    name = TOOL_NAME,
    description = "Load detailed step-by-step instructions for a MailAI workflow skill (e.g. bulk_mail_merge, inbox_cleanup, invoice_summary).",
    tier = ActionTier.READ_ONLY,
    parametersJson = buildJsonObject {
      put("type", "object")
      put("properties", buildJsonObject {
        put("name", buildJsonObject {
          put("type", "string")
          put("description", "Skill name from the Skills index (omit to list all skills).")
        })
      })
    },
  )

  fun compactIndex(): String = buildString {
    appendLine("## Skills (call load_skill(name) for full playbook)")
    skills.forEach { s ->
      appendLine("- ${s.name}: ${s.summary}")
    }
  }.trimEnd()

  fun find(name: String): MailSkill? {
    val key = name.trim().lowercase(Locale.ROOT)
    return skills.firstOrNull { it.name.lowercase(Locale.ROOT) == key }
  }

  fun execute(args: JsonObject): ToolExecutionResult {
    val name = args["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    if (name.isEmpty()) {
      val list = skills.joinToString("\n") { "- `${it.name}`: ${it.summary}" }
      return ToolExecutionResult("Danh sách kỹ năng khả dụng:\n$list", "${skills.size} kỹ năng")
    }
    val skill = find(name) ?: return ToolExecutionResult(
      outputForModel = "Không tìm thấy kỹ năng '$name'. Các kỹ năng hiện có: ${skills.joinToString(", ") { it.name }}",
      previewForUi = "Không tìm thấy kỹ năng",
      isError = true,
    )
    val text = buildString {
      appendLine("# Skill: ${skill.name}")
      appendLine(skill.summary)
      if (skill.recommendedTools.isNotEmpty()) {
        appendLine("Công cụ gợi ý: ${skill.recommendedTools.joinToString(", ")}")
      }
      appendLine()
      appendLine(skill.instructions)
    }.trimEnd()
    return ToolExecutionResult(text, "Đã nạp kỹ năng ${skill.name}", text)
  }
}
