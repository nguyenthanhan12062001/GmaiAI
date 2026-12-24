package com.nexo.mailai.feature.assistant.impl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatUpgradeHelpersTest {

  @Test
  fun jsonParsersNormalizePhishingSmartCardPreSendAndReplies() {
    val phishing = GmailAiJsonParsers.parsePhishing(
      """```json
      {"riskLevel":"CRITICAL","reasons":["Giả mạo domain"],"recommendedAction":"Không bấm liên kết"}
      ```""",
    )
    assertEquals("high", phishing.riskLevel)
    assertEquals("ai", phishing.source)
    assertEquals(1, phishing.reasons.size)

    val card = GmailAiJsonParsers.parseSmartCard(
      """{"type":"receipt","title":"Tiền điện","amount":"450000","currency":"VND","dueDateIso":"2026-12-30"}""",
    )
    assertEquals("invoice", card.type)
    assertEquals("450000", card.amount)

    val preSend = GmailAiJsonParsers.parsePreSendCheck(
      """{"ok":false,"warnings":["Thiếu tệp đính kèm"],"suggestion":"Đính kèm file trước khi gửi"}""",
    )
    assertTrue(!preSend.ok)
    assertEquals(1, preSend.warnings.size)

    val replies = GmailAiJsonParsers.parseSmartReplies(
      """{"replies":[
        {"label":"Đồng ý","body":"Tôi đồng ý nhé."},
        {"label":"Hỏi thêm","body":"Bạn nói rõ hơn được không?"},
        {"label":"Để sau","body":"Mình xem lại sau nhé."},
        {"label":"Dư","body":"Bị cắt bớt"}
      ]}""",
    )
    assertEquals(3, replies.size)

    assertEquals(
      "from:boss has:attachment",
      GmailAiJsonParsers.cleanGmailQuery("```from:boss has:attachment```"),
    )
  }

  @Test
  fun slashAndMentionDetectionWorkCorrectly() {
    val slashHits = ChatSlashCommands.matchSlash("/sum", emptyList())
    assertTrue(slashHits.any { it.command == "/summary" })

    assertTrue(ChatSlashCommands.matchSlash("hello /sum", emptyList()).isEmpty())

    assertEquals("hoa", ChatSlashCommands.activeMentionQuery("tìm email @hoa"))
    assertNull(ChatSlashCommands.activeMentionQuery("email me@gmail.com"))
    assertNull(ChatSlashCommands.activeMentionQuery("không có mention"))
  }
}
