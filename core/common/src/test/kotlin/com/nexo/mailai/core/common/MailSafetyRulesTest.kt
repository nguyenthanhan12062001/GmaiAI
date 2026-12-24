package com.nexo.mailai.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MailSafetyRulesTest {

  @Test
  fun phishingHeuristicFlagsMismatchAndUrgency() {
    val safe = MailSafetyRules.assessPhishingHeuristic(
      fromEmail = "team@company.com",
      replyToEmail = "team@company.com",
      subject = "Báo cáo tuần",
      body = "Gửi anh báo cáo tiến độ dự án tuần này.",
    )
    assertEquals("safe", safe.riskLevel)
    assertTrue(safe.reasons.isEmpty())

    val high = MailSafetyRules.assessPhishingHeuristic(
      fromEmail = "support@bank.vn",
      replyToEmail = "scam@evil.example",
      subject = "Tài khoản bị khóa - xác minh khẩn cấp",
      body = "Vui lòng nhập mật khẩu tại https://bit.ly/abc123",
    )
    assertEquals("high", high.riskLevel)
    assertTrue(high.reasons.size >= 2)
  }

  @Test
  fun smartCardCandidateDetectsInvoicesOtpAndFlights() {
    assertTrue(MailSafetyRules.detectSmartCardCandidate("Hóa đơn tháng 12", "Hạn thanh toán 30/12"))
    assertTrue(MailSafetyRules.detectSmartCardCandidate("Your verification code", "OTP: 123456"))
    assertTrue(MailSafetyRules.detectSmartCardCandidate("Flight VN123", "Boarding pass attached"))
    assertFalse(MailSafetyRules.detectSmartCardCandidate("Chúc mừng sinh nhật", "Hẹn gặp bạn cuối tuần nhé!"))
  }

  @Test
  fun vietnameseTranslationHeuristicDistinguishesEnglishAndVietnamese() {
    assertTrue(
      MailSafetyRules.needsVietnameseTranslation(
        "Hello team, please find the updated quarterly roadmap and confirm your availability for tomorrow's review meeting.",
      ),
    )
    assertFalse(
      MailSafetyRules.needsVietnameseTranslation(
        "Chào cả nhóm, mình gửi kế hoạch cập nhật quý này để mọi người xem lại trước cuộc họp ngày mai nhé.",
      ),
    )
    assertFalse(MailSafetyRules.needsVietnameseTranslation("OK thanks"))
  }

  @Test
  fun naturalLanguageQueryDetectionSkipsGmailOperators() {
    assertTrue(MailSafetyRules.looksLikeNaturalLanguageQuery("hóa đơn tiền điện tháng 10"))
    assertFalse(MailSafetyRules.looksLikeNaturalLanguageQuery("from:boss has:attachment"))
    assertFalse(MailSafetyRules.looksLikeNaturalLanguageQuery("invoice"))
  }

  @Test
  fun followUpClassifierHandlesNeedsReplyAwaitingAndAutomated() {
    val dayMs = 24L * 60L * 60L * 1000L
    val now = 100L * dayMs

    assertEquals(
      FollowUpState.NEEDS_REPLY,
      MailSafetyRules.classifyFollowUp("alice@work.com", "me@gmail.com", now - 2L * dayMs, now),
    )
    assertEquals(
      FollowUpState.AWAITING_REPLY,
      MailSafetyRules.classifyFollowUp("me@gmail.com", "me@gmail.com", now - 4L * dayMs, now),
    )
    assertNull(
      MailSafetyRules.classifyFollowUp("no-reply@service.com", "me@gmail.com", now - 3L * dayMs, now),
    )
    assertNull(
      MailSafetyRules.classifyFollowUp("promo@shop.com", "me@gmail.com", now - 3L * dayMs, now, hasUnsubscribe = true),
    )
  }

  @Test
  fun missingAttachmentWarningWorks() {
    assertNotNull(MailSafetyRules.missingAttachmentWarning("Báo cáo", "Mình gửi file đính kèm nhé", hasAttachments = false))
    assertNull(MailSafetyRules.missingAttachmentWarning("Báo cáo", "Mình gửi file đính kèm nhé", hasAttachments = true))
    assertNull(MailSafetyRules.missingAttachmentWarning("Chào bạn", "Hẹn gặp chiều nay.", hasAttachments = false))
  }

  @Test
  fun stripMarkdownRemovesFormattingNoise() {
    val raw = "# Tiêu đề\nĐây là **chữ đậm** và `mã` với [liên kết](https://example.com)."
    val plain = MailSafetyRules.stripMarkdownForPlainText(raw)
    assertEquals("Tiêu đề\nĐây là chữ đậm và mã với liên kết (https://example.com).", plain)
  }

  @Test
  fun formatAiErrorParsesKilo404RateLimitAndFlowInvariant() {
    val kilo404 = MailSafetyRules.formatAiError(
      rawTitle = "Lỗi xử lý AI",
      rawMessage = """{"error":{"message":"Provider returned error","code":404,"metadata":{"raw":"Not found for account xyz"}}}""",
      providerLabel = "Kilo Free",
    )
    assertTrue(kilo404.suggestKiloAuto)
    assertTrue(kilo404.suggestGemini)
    assertTrue(kilo404.title.contains("404"))

    val rateLimit = MailSafetyRules.formatAiError(null, "HTTP 429 rate limit exceeded", "Kilo Free")
    assertTrue(rateLimit.isRetryable)
    assertTrue(rateLimit.title.contains("429"))

    val flowErr = MailSafetyRules.formatAiError(null, "Flow invariant is violated: Emission from another coroutine", "Gemini")
    assertTrue(flowErr.isRetryable)
    assertTrue(flowErr.title.contains("luồng"))
  }
}
