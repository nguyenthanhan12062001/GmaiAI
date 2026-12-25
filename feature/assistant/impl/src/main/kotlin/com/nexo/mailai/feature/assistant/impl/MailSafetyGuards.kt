package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.ReminderItem
import java.util.Locale
import kotlin.math.abs

/**
 * Pure-Kotlin safety & quality guards for email drafting, phishing detection,
 * and reminder conflict checks.
 */
internal object MailSafetyGuards {
  private val attachmentCueRegex = Regex(
    """(?<![\p{L}\p{N}])(đính kèm|dinh kem|gửi kèm|gui kem|file đính kèm|tệp đính kèm|attached|attachment|enclosed|see attached)(?![\p{L}\p{N}])""",
    RegexOption.IGNORE_CASE,
  )

  private const val CONFLICT_WINDOW_MS = 60L * 60L * 1000L // 60 minutes

  /** Returns true if body mentions an attachment phrase (e.g. "đính kèm", "attached"). */
  fun mentionsAttachment(subject: String, body: String): Boolean =
    attachmentCueRegex.containsMatchIn("$subject\n$body")

  /** Returns warning message when draft/email mentions an attachment but none are attached. */
  fun missingAttachmentWarning(subject: String, body: String, hasAttachments: Boolean): String? {
    if (hasAttachments) return null
    return if (mentionsAttachment(subject, body)) {
      "Cảnh báo: Nội dung nhắc tới file đính kèm nhưng chưa thấy tệp nào được đính kèm."
    } else null
  }

  /** Returns true when Reply-To exists and differs from From address. */
  fun isReplyToMismatch(fromEmail: String, replyToEmail: String?): Boolean {
    val reply = replyToEmail?.trim()?.lowercase(Locale.ROOT).orEmpty()
    val from = fromEmail.trim().lowercase(Locale.ROOT)
    if (reply.isBlank() || from.isBlank()) return false
    return reply != from
  }

  /** Finds active reminders scheduled within +/-60 minutes of [targetTriggerMs]. */
  fun findConflictingReminders(
    targetTriggerMs: Long,
    existing: List<ReminderItem>,
  ): List<ReminderItem> = existing.filter { r ->
    !r.isCancelled && abs(r.triggerAtMs - targetTriggerMs) <= CONFLICT_WINDOW_MS
  }

  fun formatConflictNote(conflicts: List<ReminderItem>): String {
    if (conflicts.isEmpty()) return ""
    val preview = conflicts.take(2).joinToString("; ") {
      "\"${it.text.take(40)}\" (${ReminderTime.describe(it.triggerAtMs, it.repeat)})"
    }
    return "Trùng khung giờ với lời nhắc sẵn có: $preview"
  }
}

/**
 * Curated quick-action email workflow chips from `dexuatmail.md`.
 * Prompts are injected ONLY when tapped by the user so the base system prompt stays tiny.
 */
internal data class MailQuickWorkflow(
  val id: String,
  val labelVi: String,
  val prompt: String,
)

internal object MailQuickWorkflows {
  val items: List<MailQuickWorkflow> = listOf(
    MailQuickWorkflow(
      id = "daily_digest",
      labelVi = "Tóm tắt hôm nay",
      prompt = "Tóm tắt các email chưa đọc quan trọng nhất hôm nay theo 4 nhóm: Cần trả lời gấp, Công việc/Dự án, Hóa đơn/Tài chính, Quảng cáo/Bản tin. Nêu rõ ai đang chờ phản hồi và hạn chót.",
    ),
    MailQuickWorkflow(
      id = "invoices_table",
      labelVi = "Bảng hóa đơn",
      prompt = "Tìm các email hóa đơn, vé máy bay, đặt phòng hoặc biên lai trong tháng gần đây rồi lập bảng: Nhà cung cấp | Số tiền | Ngày đến hạn | Mã tham chiếu | Trạng thái. Cộng tổng tiền nếu có.",
    ),
    MailQuickWorkflow(
      id = "follow_up",
      labelVi = "Cần follow-up",
      prompt = "Tìm các email tôi đã gửi (in:sent) trong 3–7 ngày qua nhưng chưa thấy phản hồi hoặc có lời hứa tôi cần gửi lại (Commitment Radar). Liệt kê rõ thread và gợi ý tạo bản nháp nhắc nhẹ.",
    ),
    MailQuickWorkflow(
      id = "multi_tone_reply",
      labelVi = "Gợi ý trả lời",
      prompt = "Dựa trên chuỗi thư này, hãy gợi ý 3 phương án trả lời ngắn gọn (1: Ngắn gọn, 2: Trang trọng, 3: Thân thiện). Chờ tôi chọn rồi hãy tạo bản nháp create_draft.",
    ),
    MailQuickWorkflow(
      id = "phishing_check",
      labelVi = "Kiểm tra lừa đảo",
      prompt = "Kiểm tra độ an toàn của chuỗi thư này: đối chiếu tên miền người gửi, kiểm tra Reply-To lệch From, yêu cầu OTP/chuyển tiền gấp và liên kết bất thường. Nếu rủi ro hãy cảnh báo rõ bằng > [!WARNING].",
    ),
    MailQuickWorkflow(
      id = "cleanup_promo",
      labelVi = "Dọn hộp thư",
      prompt = "Tìm email khuyến mãi/OTP cũ/bản tin chưa đọc lâu ngày có thể dọn dẹp và đề xuất phương án dùng batch_email_action (luôn chờ tôi xác nhận trước khi chạy).",
    ),
    MailQuickWorkflow(
      id = "unsubscribe_audit",
      labelVi = "Hủy đăng ký rác",
      prompt = "Dùng công cụ tìm các bản tin có header List-Unsubscribe mà tôi ít đọc để gợi ý danh sách hủy đăng ký an toàn.",
    ),
    MailQuickWorkflow(
      id = "extract_todos",
      labelVi = "Chuyển thành Todo",
      prompt = "Bóc tách toàn bộ đầu việc/hạn chót từ email này thành danh sách checklist bằng todo_write và nêu rõ nếu cần đặt lời nhắc reminder_set.",
    ),
  )
}
