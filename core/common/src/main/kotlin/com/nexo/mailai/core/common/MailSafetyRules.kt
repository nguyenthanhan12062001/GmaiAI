package com.nexo.mailai.core.common

import java.util.Locale

data class HeuristicPhishingResult(
  val riskLevel: String, // "safe" | "suspicious" | "high"
  val reasons: List<String>,
)

data class FormattedAiError(
  val title: String,
  val message: String,
  val suggestKiloAuto: Boolean = false,
  val suggestGemini: Boolean = false,
  val isRetryable: Boolean = true,
)

enum class FollowUpState(val labelVi: String) {
  NEEDS_REPLY("Cần trả lời"),
  AWAITING_REPLY("Chờ phản hồi"),
}

/**
 * Pure-Kotlin email safety, heuristic classification, follow-up, language detection,
 * plain-text markdown stripping, and user-friendly AI error formatting.
 * Shared across :feature:thread, :feature:compose, :feature:inbox, and :feature:assistant.
 */
object MailSafetyRules {
  private val attachmentCueRegex = Regex(
    """\b(đính kèm|dinh kem|gửi kèm|gui kem|file đính kèm|tệp đính kèm|attached|attachment|enclosed|see attached)\b""",
    RegexOption.IGNORE_CASE,
  )

  private val shortenerRegex = Regex(
    """https?://(?:bit\.ly|tinyurl\.com|t\.co|rb\.gy|cutt\.ly|is\.gd|shorturl\.at)/\S+""",
    RegexOption.IGNORE_CASE,
  )

  private val urgencyRiskTerms = listOf(
    "mã otp", "otp", "chuyển khoản gấp", "chuyển tiền gấp", "tài khoản bị khóa",
    "khóa tài khoản", "xác minh khẩn cấp", "nhập mật khẩu", "trúng thưởng",
    "urgent wire", "suspended account", "verify immediately", "confirm your password",
    "gift card", "claim prize", "unusual sign-in", "reset password immediately",
  )

  private val smartCardTerms = listOf(
    "hóa đơn", "hoa don", "invoice", "receipt", "biên lai", "thanh toán", "due date", "hạn thanh toán",
    "vé máy bay", "flight", "boarding", "itinerary", "đặt phòng", "booking", "check-in",
    "đơn hàng", "order", "shipping", "vận chuyển", "tracking", "giao hàng",
    "mã xác nhận", "mã otp", "verification code", "one-time password", "otp",
    "lịch họp", "meeting", "invite", "mời họp", "zoom", "google meet", "calendar",
  )

  private val vietnameseDiacriticRegex = Regex("[ăâđêôơưàáảãạằắẳẵặầấẩẫậèéẻẽẹềếểễệìíỉĩịòóỏõọồốổỗộờớởỡợùúủũụừứửữựỳýỷỹỵ]", RegexOption.IGNORE_CASE)
  private val nonLatinScriptRegex = Regex("""[\p{IsHan}\p{IsHiragana}\p{IsKatakana}\p{IsHangul}\p{IsCyrillic}\p{IsThai}\p{IsArabic}]""")
  private val gmailOperatorRegex = Regex("""\b(from|to|subject|has|is|in|label|newer_than|older_than|before|after|filename|larger|smaller):""", RegexOption.IGNORE_CASE)
  private val noReplyRegex = Regex("""(no[-_.]?reply|donotreply|mailer-daemon|notification|automated|noreply@|updates@|news@)""", RegexOption.IGNORE_CASE)

  fun mentionsAttachment(subject: String, body: String): Boolean =
    attachmentCueRegex.containsMatchIn("$subject\n$body")

  fun missingAttachmentWarning(subject: String, body: String, hasAttachments: Boolean): String? {
    if (hasAttachments) return null
    return if (mentionsAttachment(subject, body)) {
      "Nội dung nhắc tới file đính kèm nhưng chưa thấy tệp nào được đính kèm."
    } else null
  }

  fun isReplyToMismatch(fromEmail: String, replyToEmail: String?): Boolean {
    val reply = replyToEmail?.trim()?.lowercase(Locale.ROOT).orEmpty()
    val from = fromEmail.trim().lowercase(Locale.ROOT)
    if (reply.isBlank() || from.isBlank()) return false
    return reply != from
  }

  fun assessPhishingHeuristic(
    fromEmail: String,
    replyToEmail: String?,
    subject: String,
    body: String,
  ): HeuristicPhishingResult {
    val reasons = mutableListOf<String>()
    var score = 0
    if (isReplyToMismatch(fromEmail, replyToEmail)) {
      reasons += "Địa chỉ Reply-To (${replyToEmail?.trim()}) khác với người gửi ($fromEmail)."
      score += 2
    }
    val combined = "$subject\n$body"
    val lower = combined.lowercase(Locale.ROOT)
    if (shortenerRegex.containsMatchIn(combined)) {
      reasons += "Chứa liên kết rút gọn khó xác định đích đến."
      score += 1
    }
    val matchedTerms = urgencyRiskTerms.filter { it in lower }.take(2)
    if (matchedTerms.isNotEmpty()) {
      reasons += "Chứa từ khóa thúc giục/nhạy cảm: ${matchedTerms.joinToString(", ")}."
      score += if (matchedTerms.size >= 2) 2 else 1
    }
    val level = when {
      score >= 3 -> "high"
      score >= 1 -> "suspicious"
      else -> "safe"
    }
    return HeuristicPhishingResult(riskLevel = level, reasons = reasons)
  }

  fun detectSmartCardCandidate(subject: String, body: String): Boolean {
    val lower = "$subject\n${body.take(1500)}".lowercase(Locale.ROOT)
    return smartCardTerms.any { it in lower }
  }

  fun isNoReplyOrAutomated(senderEmail: String, hasUnsubscribe: Boolean): Boolean {
    if (hasUnsubscribe) return true
    return noReplyRegex.containsMatchIn(senderEmail)
  }

  /**
   * Returns true if text likely needs Vietnamese translation (non-Vietnamese foreign script
   * or sufficient Latin text with very few Vietnamese diacritics).
   */
  fun needsVietnameseTranslation(text: String): Boolean {
    val clean = text.trim()
    if (clean.length < 32) return false
    val sample = clean.take(1200)
    if (nonLatinScriptRegex.containsMatchIn(sample)) return true
    val letters = sample.count { it.isLetter() }
    if (letters < 24) return false
    val vnChars = vietnameseDiacriticRegex.findAll(sample).count()
    return (vnChars.toDouble() / letters.toDouble()) < 0.015
  }

  fun looksLikeNaturalLanguageQuery(query: String): Boolean {
    val q = query.trim()
    if (q.length < 6) return false
    if (gmailOperatorRegex.containsMatchIn(q)) return false
    return q.count { it.isWhitespace() } >= 1
  }

  fun classifyFollowUp(
    lastSenderEmail: String,
    accountEmail: String,
    lastTimestampMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    hasUnsubscribe: Boolean = false,
  ): FollowUpState? {
    if (lastTimestampMs <= 0L) return null
    val ageMs = (nowMs - lastTimestampMs).coerceAtLeast(0L)
    val dayMs = 24L * 60L * 60L * 1000L
    val senderLower = lastSenderEmail.trim().lowercase(Locale.ROOT)
    val accountLower = accountEmail.trim().lowercase(Locale.ROOT)
    if (senderLower.isNotBlank() && accountLower.isNotBlank() && senderLower == accountLower) {
      return if (ageMs >= 3L * dayMs) FollowUpState.AWAITING_REPLY else null
    }
    if (isNoReplyOrAutomated(senderLower, hasUnsubscribe)) return null
    return if (ageMs >= dayMs) FollowUpState.NEEDS_REPLY else null
  }

  /** Converts Markdown to readable plain text for clipboard / sharing without raw syntax. */
  fun stripMarkdownForPlainText(markdown: String): String {
    var out = markdown.replace("\r\n", "\n")
    out = out.replace(Regex("""```[a-zA-Z0-9_-]*\n?"""), "")
    out = out.replace(Regex("""```"""), "")
    out = out.replace(Regex("""`([^`]+)`"""), "$1")
    out = out.replace(Regex("""!\[([^]]*)]\([^)]+\)"""), "$1")
    out = out.replace(Regex("""\[([^]]+)]\((https?://[^)]+)\)"""), "$1 ($2)")
    out = out.replace(Regex("""^#{1,6}\s+""", RegexOption.MULTILINE), "")
    out = out.replace(Regex("""^>\s?""", RegexOption.MULTILINE), "")
    out = out.replace(Regex("""\*\*([^*]+)\*\*"""), "$1")
    out = out.replace(Regex("""__([^_]+)__"""), "$1")
    out = out.replace(Regex("""\*([^*]+)\*"""), "$1")
    out = out.replace(Regex("""_([^_]+)_"""), "$1")
    out = out.replace(Regex("""~~([^~]+)~~"""), "$1")
    out = out.replace(Regex("""\n{3,}"""), "\n\n")
    return out.trim()
  }

  /** Parses raw provider error strings (Gemini / Firebase AI Logic & Kilo Free) into clean Vietnamese messages. */
  fun formatAiError(
    rawTitle: String?,
    rawMessage: String?,
    providerLabel: String? = null,
    isQuotaExhausted: Boolean = false,
  ): FormattedAiError {
    val msg = rawMessage.orEmpty().trim()
    val lower = msg.lowercase(Locale.ROOT)
    val isKilo = providerLabel?.contains("Kilo", ignoreCase = true) == true ||
      "kilo" in lower || "provider returned error" in lower || "function '" in lower

    val isAppCheckOrForbidden = !isKilo && (
      "app check" in lower ||
        "attestation" in lower ||
        "servicedisabled" in lower ||
        "service_disabled" in lower ||
        "api not configured" in lower ||
        "permission_denied" in lower ||
        Regex("\\b403\\b").containsMatchIn(lower)
      )
    val isThoughtSignatureError = "thought_signature" in lower || "thought signature" in lower
    val isBadRequest = Regex("\\b400\\b").containsMatchIn(lower) ||
      "invalid_argument" in lower ||
      "bad request" in lower
    val isNotFound = "\"code\":404" in lower ||
      "status\":404" in lower ||
      "not found" in lower ||
      "is not supported" in lower ||
      Regex("\\b404\\b").containsMatchIn(lower)
    val isRateLimit = "\"code\":429" in lower ||
      Regex("\\b429\\b").containsMatchIn(lower) ||
      "rate limit" in lower ||
      "too many requests" in lower ||
      "resource exhausted" in lower ||
      "resource_exhausted" in lower ||
      "quota" in lower
    val isOverloaded = "\"code\":503" in lower ||
      "\"code\":502" in lower ||
      "\"code\":504" in lower ||
      Regex("\\b(?:502|503|504)\\b").containsMatchIn(lower) ||
      "overloaded" in lower ||
      "high demand" in lower ||
      "unavailable" in lower
    val isTimeout = "timeout" in lower ||
      "timed out" in lower ||
      "deadline exceeded" in lower ||
      ("quá " in lower && "s" in lower && ("phản hồi" in lower || "suy luận" in lower || "treo" in lower))
    val isSafetyStopped = "bộ lọc an toàn" in lower ||
      "recitation" in lower ||
      "blocklist" in lower ||
      "prohibited_content" in lower ||
      "dừng phản hồi" in lower

    return when {
      isQuotaExhausted -> FormattedAiError(
        title = "Đã chạm giới hạn lượt gọi AI",
        message = if (isKilo) {
          "Hệ thống đã hết hạn mức tạm thời. Hãy thử lại sau ít phút hoặc chuyển sang Gemini."
        } else {
          "Gemini tạm hết hạn mức miễn phí. Hãy thử lại sau ít phút hoặc chuyển sang Kilo Auto (Free)."
        },
        suggestKiloAuto = !isKilo,
        suggestGemini = isKilo,
        isRetryable = true,
      )
      isAppCheckOrForbidden -> FormattedAiError(
        title = "Gemini chưa được xác thực (403 / App Check)",
        message = "Phiên xác thực Firebase App Check hoặc dịch vụ Gemini chưa sẵn sàng trên thiết bị. Hãy mở lại ứng dụng hoặc chuyển tạm sang Kilo Auto (Free).",
        suggestKiloAuto = true,
        suggestGemini = false,
        isRetryable = true,
      )
      isNotFound && isKilo -> FormattedAiError(
        title = "Mô hình Kilo tạm không khả dụng (404)",
        message = "Máy chủ Kilo Free đã gỡ hoặc tạm ngừng định tuyến mô hình này. Bạn có thể chuyển nhanh sang Kilo Auto (Free) hoặc Gemini.",
        suggestKiloAuto = true,
        suggestGemini = true,
        isRetryable = false,
      )
      isNotFound && !isKilo -> FormattedAiError(
        title = "Mô hình Gemini tạm không khả dụng (404)",
        message = "Dự án Firebase hiện tại chưa bật mô hình này (ví dụ Gemini Helium đang mở dần theo vùng/dự án). Hãy chuyển sang Gemini 4 Hydrogen, Gemini 3.5 Flash-Lite hoặc Kilo Auto (Free).",
        suggestKiloAuto = true,
        suggestGemini = false,
        isRetryable = false,
      )
      isThoughtSignatureError -> FormattedAiError(
        title = "Chuỗi gọi công cụ bị lệch chữ ký suy luận",
        message = "Phản hồi bị gián đoạn khi chuyển đổi mô hình giữa các bước gọi công cụ. Hãy bấm Thử lại hoặc mở hội thoại mới để tiếp tục.",
        suggestKiloAuto = !isKilo,
        suggestGemini = isKilo,
        isRetryable = true,
      )
      isBadRequest -> FormattedAiError(
        title = "Yêu cầu AI chưa hợp lệ (400)",
        message = "Tham số hoặc chuỗi lượt hội thoại chưa được mô hình chấp nhận (thường gặp nếu lịch sử có lượt Assistant ở cuối hoặc công cụ chưa tương thích). Hãy thử tạo hội thoại mới, đổi sang Gemini 4 Hydrogen hoặc Kilo Auto (Free).",
        suggestKiloAuto = !isKilo,
        suggestGemini = isKilo,
        isRetryable = true,
      )
      isRateLimit -> FormattedAiError(
        title = "Gửi yêu cầu quá nhanh (429)",
        message = if (isKilo) {
          "Mô hình đang bận hoặc giới hạn tốc độ. Chờ vài giây rồi thử lại hoặc chuyển sang Gemini."
        } else {
          "Gemini đang nhận quá nhiều yêu cầu. Chờ vài giây rồi thử lại hoặc chuyển sang Kilo Auto (Free)."
        },
        suggestKiloAuto = true,
        suggestGemini = isKilo,
        isRetryable = true,
      )
      isOverloaded -> FormattedAiError(
        title = "Máy chủ AI đang quá tải",
        message = if (isKilo) {
          "Dịch vụ tạm thời gián đoạn. Hãy thử lại sau giây lát hoặc chuyển sang Gemini."
        } else {
          "Máy chủ Gemini đang quá tải tạm thời. Hãy thử lại sau giây lát hoặc chuyển sang Kilo Auto (Free)."
        },
        suggestKiloAuto = true,
        suggestGemini = isKilo,
        isRetryable = true,
      )
      isTimeout -> FormattedAiError(
        title = "Hết thời gian chờ phản hồi",
        message = if (isKilo) {
          "Mô hình phản hồi quá chậm hoặc mạng không ổn định. Bạn có thể thử lại hoặc chuyển sang Gemini."
        } else {
          "Gemini phản hồi quá chậm hoặc đang suy luận lâu. Bạn có thể thử lại hoặc chuyển sang Kilo Auto (Free)."
        },
        suggestKiloAuto = true,
        suggestGemini = isKilo,
        isRetryable = true,
      )
      isSafetyStopped -> FormattedAiError(
        title = "Phản hồi bị tạm dừng",
        message = msg.ifBlank { "Mô hình đã tạm dừng phản hồi theo chính sách an toàn. Hãy diễn đạt lại câu hỏi hoặc đổi mô hình." },
        suggestKiloAuto = !isKilo,
        suggestGemini = isKilo,
        isRetryable = true,
      )
      "flow invariant" in lower -> FormattedAiError(
        title = "Lỗi đồng bộ luồng phản hồi",
        message = "Phản hồi bị gián đoạn giữa chừng. Hãy bấm Thử lại để gửi yêu cầu mới.",
        suggestGemini = isKilo,
        suggestKiloAuto = !isKilo,
        isRetryable = true,
      )
      else -> FormattedAiError(
        title = rawTitle?.ifBlank { "Lỗi xử lý AI" } ?: "Lỗi xử lý AI",
        message = if (msg.length > 240 && msg.startsWith("{")) {
          "Nhà cung cấp AI trả về lỗi không xác định. Hãy thử lại hoặc chuyển sang mô hình khác."
        } else {
          msg.ifBlank { "Không thể nhận phản hồi từ AI. Vui lòng thử lại." }
        },
        suggestKiloAuto = true,
        suggestGemini = isKilo,
        isRetryable = true,
      )
    }
  }
}
