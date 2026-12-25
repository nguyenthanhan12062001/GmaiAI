package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.LocalRuleAction
import com.nexo.mailai.core.model.MailThreadSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailAiFeatureParsersTest {

  private val sampleThreads = listOf(
    MailThreadSummary(
      accountId = "acc1",
      threadId = "t1",
      senderName = "Grab",
      senderEmail = "no-reply@grab.com",
      subject = "Hóa đơn GrabFood",
      snippet = "Tổng thanh toán 125.000đ",
      timestampMs = 1000L,
      isUnread = true,
      isStarred = false,
      isImportant = false,
      hasAttachments = false,
      labelIds = listOf("INBOX"),
    ),
  )

  @Test
  fun parseTriageCardsMapsKnownThreadIdsAndFallsBackOnInvalidJson() {
    val raw = """
      ```json
      {"cards":[{"threadId":"t1","summary":"Hóa đơn GrabFood 125k","suggestedReply":"","priority":"low","actionHint":"archive"}]}
      ```
    """.trimIndent()
    val parsed = GmailAiFeatureParsers.parseTriageCards(raw, sampleThreads)
    assertEquals(1, parsed.size)
    assertEquals("t1", parsed.first().threadId)
    assertEquals("low", parsed.first().priority)
    assertEquals("archive", parsed.first().actionHint)

    val fallback = GmailAiFeatureParsers.parseTriageCards("not json at all", sampleThreads)
    assertEquals(1, fallback.size)
    assertEquals("t1", fallback.first().threadId)
    assertEquals("Hóa đơn GrabFood", fallback.first().subject)
  }

  @Test
  fun parsePlaybookCompilationNormalizesActionNames() {
    val raw = """{"name":"Lưu trữ Shopee","fromContains":"shopee.vn","subjectContains":"","action":"archive","labelName":"","explanation":"Tự động lưu trữ thư quảng cáo"}"""
    val draft = GmailAiFeatureParsers.parsePlaybookCompilation(raw, "thư shopee lưu trữ")
    assertEquals(LocalRuleAction.ARCHIVE, draft.action)
    assertEquals("shopee.vn", draft.fromContains)

    val important = GmailAiFeatureParsers.parsePlaybookCompilation("""{"action":"IMPORTANT"}""", "quan trọng")
    assertEquals(LocalRuleAction.MARK_IMPORTANT, important.action)
  }

  @Test
  fun parseContactRadarAndVisionAnalysisHandleMarkdownFences() {
    val radarRaw = """{"relationshipSummary":"Đối tác thiết kế","openCommitments":["Gửi bản vẽ v2"],"timeline":[{"threadId":"t1","dateLabel":"25/12","summary":"Đã gửi báo giá","direction":"received"}],"nextSuggestedAction":"Xác nhận báo giá"}"""
    val report = GmailAiFeatureParsers.parseContactRadar(radarRaw, "Minh")
    assertEquals("Minh", report.targetQuery)
    assertEquals(1, report.openCommitments.size)
    assertEquals(1, report.timeline.size)

    val visionRaw = """```json
{"mode":"receipt","title":"Cà phê Highlands","summary":"Thanh toán 65.000đ","amount":"65000","currency":"VND","merchantOrSender":"Highlands Coffee","dateIso":"2026-12-25"}
```"""
    val vision = GmailAiFeatureParsers.parseVisionAnalysis(visionRaw, "receipt")
    assertEquals("receipt", vision.mode)
    assertEquals("65000", vision.amount)
    assertTrue(vision.merchantOrSender.contains("Highlands"))
  }
}
