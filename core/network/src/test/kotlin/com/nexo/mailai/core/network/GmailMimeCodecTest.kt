package com.nexo.mailai.core.network

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailMimeCodecTest {

  @Test
  fun base64Url_roundTripBytesAndUtf8() {
    val original = "Xin chào MailAI — tiếng Việt có dấu 100%!"
    val encoded = GmailMimeCodec.encodeBase64Url(original)
    assertFalse(encoded.contains('+'))
    assertFalse(encoded.contains('/'))
    assertFalse(encoded.contains('='))
    val decoded = GmailMimeCodec.decodeBase64Url(encoded)
    assertEquals(original, decoded)
    assertArrayEquals(original.toByteArray(Charsets.UTF_8), GmailMimeCodec.decodeBase64UrlBytes(encoded))
  }

  @Test
  fun buildRfc2822Raw_multipartAlternativeWhenHtmlProvided() {
    val raw = GmailMimeCodec.buildRfc2822Raw(
      fromEmail = "me@example.com",
      to = listOf("a@example.com"),
      cc = listOf("b@example.com"),
      subject = "Báo cáo tuần",
      body = "Nội dung thuần",
      inReplyTo = "<msg1@example.com>",
      htmlBody = "<p><strong>Nội dung</strong> HTML</p>",
    )
    assertTrue(raw.contains("Content-Type: multipart/alternative;"))
    assertTrue(raw.contains("Content-Type: text/plain; charset=\"UTF-8\""))
    assertTrue(raw.contains("Content-Type: text/html; charset=\"UTF-8\""))
    assertTrue(raw.contains("In-Reply-To: <msg1@example.com>"))
    assertTrue(raw.contains("=?UTF-8?B?"))
  }

  @Test
  fun parseSender_handlesQuotedNameAndBareEmail() {
    val (name1, email1) = GmailMimeCodec.parseSender("\"Nguyễn Văn A\" <a@nexo.dev>")
    assertEquals("Nguyễn Văn A", name1)
    assertEquals("a@nexo.dev", email1)

    val (name2, email2) = GmailMimeCodec.parseSender("billing@stripe.com")
    assertEquals("billing", name2)
    assertEquals("billing@stripe.com", email2)
  }

  @Test
  fun parseListUnsubscribe_detectsOneClickAndMailto() {
    val info = GmailMimeCodec.parseListUnsubscribe(
      listUnsubscribeHeader = "<mailto:unsub@news.com?subject=unsubscribe>, <https://news.com/unsub?t=abc>",
      listUnsubscribePostHeader = "List-Unsubscribe=One-Click",
    )
    assertEquals("https://news.com/unsub?t=abc", info.url)
    assertEquals("mailto:unsub@news.com?subject=unsubscribe", info.mailto)
    assertTrue(info.oneClickPost)

    val empty = GmailMimeCodec.parseListUnsubscribe(null, null)
    assertNull(empty.url)
    assertNull(empty.mailto)
    assertFalse(empty.oneClickPost)
  }

  @Test
  fun toThreadDetail_extractsUnsubscribeAndBodies() {
    val bodyB64 = GmailMimeCodec.encodeBase64Url("Hello from newsletter")
    val dto = GmailThreadDto(
      id = "t_1",
      messages = listOf(
        GmailMessageDto(
          id = "m_1",
          threadId = "t_1",
          labelIds = listOf("INBOX", "UNREAD"),
          internalDate = "1735000000000",
          payload = GmailPayloadDto(
            mimeType = "text/plain",
            headers = listOf(
              GmailHeaderDto("From", "Newsletter <news@example.com>"),
              GmailHeaderDto("Reply-To", "Support Team <support@other.com>"),
              GmailHeaderDto("To", "user@example.com"),
              GmailHeaderDto("Subject", "Weekly Digest"),
              GmailHeaderDto("List-Unsubscribe", "<https://example.com/unsub>"),
              GmailHeaderDto("List-Unsubscribe-Post", "List-Unsubscribe=One-Click"),
            ),
            body = GmailBodyDto(data = bodyB64),
          ),
        ),
      ),
    )
    val detail = GmailMimeCodec.toThreadDetail("acc_1", dto)
    assertEquals("Weekly Digest", detail.subject)
    assertEquals("Hello from newsletter", detail.messages.first().plainText)
    assertEquals("support@other.com", detail.messages.first().replyToEmail)
    assertEquals("https://example.com/unsub", detail.unsubscribeUrl)
    assertTrue(detail.unsubscribePostOneClick)
  }
}
