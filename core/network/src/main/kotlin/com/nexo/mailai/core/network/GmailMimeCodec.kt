package com.nexo.mailai.core.network

import android.util.Base64
import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.model.MailAttachment
import com.nexo.mailai.core.model.MailMessage
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.ThreadDetail
import kotlin.math.abs

/** Pure-Android codec converting Gmail REST payloads and building RFC 2822 raw messages. */
object GmailMimeCodec {

  fun decodeBase64Url(data: String?): String {
    if (data.isNullOrBlank()) return ""
    return runCatching {
      val bytes = Base64.decode(data, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
      String(bytes, Charsets.UTF_8)
    }.getOrDefault("")
  }

  fun encodeBase64Url(raw: String): String =
    Base64.encodeToString(raw.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

  fun buildRfc2822Raw(
    fromEmail: String,
    to: List<String>,
    cc: List<String> = emptyList(),
    bcc: List<String> = emptyList(),
    subject: String,
    body: String,
    inReplyTo: String? = null,
  ): String = buildString {
    append("From: ").append(fromEmail.trim()).append("\r\n")
    append("To: ").append(to.joinToString(", ") { it.trim() }).append("\r\n")
    if (cc.isNotEmpty()) append("Cc: ").append(cc.joinToString(", ") { it.trim() }).append("\r\n")
    if (bcc.isNotEmpty()) append("Bcc: ").append(bcc.joinToString(", ") { it.trim() }).append("\r\n")
    append("Subject: ").append(encodeMimeHeader(subject)).append("\r\n")
    if (!inReplyTo.isNullOrBlank()) {
      append("In-Reply-To: ").append(inReplyTo.trim()).append("\r\n")
      append("References: ").append(inReplyTo.trim()).append("\r\n")
    }
    append("MIME-Version: 1.0\r\n")
    append("Content-Type: text/plain; charset=\"UTF-8\"\r\n")
    append("Content-Transfer-Encoding: base64\r\n\r\n")
    append(Base64.encodeToString(body.toByteArray(Charsets.UTF_8), Base64.DEFAULT))
  }

  private fun encodeMimeHeader(value: String): String {
    if (value.all { it.code < 128 }) return value.replace("\r", " ").replace("\n", " ")
    val encoded = Base64.encodeToString(value.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    return "=?UTF-8?B?$encoded?="
  }

  fun parseSender(fromHeader: String?): Pair<String, String> {
    if (fromHeader.isNullOrBlank()) return "Không rõ" to ""
    val angleStart = fromHeader.indexOf('<')
    val angleEnd = fromHeader.indexOf('>')
    return if (angleStart >= 0 && angleEnd > angleStart) {
      val name = fromHeader.substring(0, angleStart).trim().trim('"').ifBlank {
        fromHeader.substring(angleStart + 1, angleEnd).substringBefore('@')
      }
      val email = fromHeader.substring(angleStart + 1, angleEnd).trim()
      name to email
    } else {
      val trimmed = fromHeader.trim()
      trimmed.substringBefore('@') to trimmed
    }
  }

  private fun headerValue(headers: List<GmailHeaderDto>?, name: String): String? =
    headers?.firstOrNull { it.name.equals(name, ignoreCase = true) }?.value

  fun toThreadSummary(accountId: String, dto: GmailThreadDto): MailThreadSummary? {
    val messages = dto.messages.orEmpty()
    if (messages.isEmpty()) return null
    val latest = messages.last()
    val first = messages.first()
    val fromHeader = headerValue(latest.payload?.headers, "From")
      ?: headerValue(first.payload?.headers, "From")
    val (senderName, senderEmail) = parseSender(fromHeader)
    val subject = headerValue(first.payload?.headers, "Subject")
      ?: headerValue(latest.payload?.headers, "Subject")
      ?: "(Không có tiêu đề)"
    val labels = messages.flatMap { it.labelIds.orEmpty() }.distinct()
    val hasAttachments = messages.any { msg -> collectAttachments(msg.id, msg.payload).isNotEmpty() }
    val ts = latest.internalDate?.toLongOrNull() ?: 0L
    return MailThreadSummary(
      accountId = accountId,
      threadId = dto.id,
      senderName = senderName,
      senderEmail = senderEmail,
      subject = subject,
      snippet = latest.snippet.orEmpty().replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\""),
      timestampMs = ts,
      isUnread = "UNREAD" in labels,
      isStarred = "STARRED" in labels,
      isImportant = "IMPORTANT" in labels,
      hasAttachments = hasAttachments,
      labelIds = labels,
      messageCount = messages.size,
      avatarColorIndex = abs((senderEmail.ifBlank { senderName }).hashCode()),
    )
  }

  fun toThreadDetail(accountId: String, dto: GmailThreadDto): ThreadDetail {
    val rawMessages = dto.messages.orEmpty()
    val subject = rawMessages.firstOrNull()?.payload?.headers?.let { headerValue(it, "Subject") }
      ?: "(Không có tiêu đề)"
    val allLabels = rawMessages.flatMap { it.labelIds.orEmpty() }.distinct()
    val messages = rawMessages.map { m ->
      val headers = m.payload?.headers
      val (fromName, fromEmail) = parseSender(headerValue(headers, "From"))
      val toList = headerValue(headers, "To").orEmpty().split(',').map { it.trim() }.filter { it.isNotBlank() }
      val ccList = headerValue(headers, "Cc").orEmpty().split(',').map { it.trim() }.filter { it.isNotBlank() }
      val plain = findBody(m.payload, "text/plain")
      val html = findBody(m.payload, "text/html")
      val cleanText = plain.ifBlank { EmailTextSanitizer.toCleanPlainText(html, maxChars = 20_000) }
        .ifBlank { m.snippet.orEmpty() }
      val labels = m.labelIds.orEmpty()
      MailMessage(
        accountId = accountId,
        messageId = m.id,
        threadId = dto.id,
        fromName = fromName,
        fromEmail = fromEmail,
        toList = toList,
        ccList = ccList,
        subject = headerValue(headers, "Subject") ?: subject,
        dateMs = m.internalDate?.toLongOrNull() ?: 0L,
        plainText = cleanText,
        htmlBody = html.takeIf { it.isNotBlank() },
        rfcMessageId = headerValue(headers, "Message-ID"),
        attachments = collectAttachments(m.id, m.payload),
        isUnread = "UNREAD" in labels,
        isStarred = "STARRED" in labels,
      )
    }
    return ThreadDetail(
      accountId = accountId,
      threadId = dto.id,
      subject = subject,
      messages = messages,
      labelIds = allLabels,
      isStarred = "STARRED" in allLabels,
      isImportant = "IMPORTANT" in allLabels,
    )
  }

  private fun findBody(payload: GmailPayloadDto?, targetMime: String): String {
    if (payload == null) return ""
    if (payload.mimeType.equals(targetMime, ignoreCase = true) && !payload.body?.data.isNullOrBlank()) {
      return decodeBase64Url(payload.body?.data)
    }
    for (part in payload.parts.orEmpty()) {
      val found = findBody(part, targetMime)
      if (found.isNotBlank()) return found
    }
    return ""
  }

  private fun collectAttachments(messageId: String, payload: GmailPayloadDto?): List<MailAttachment> {
    if (payload == null) return emptyList()
    val result = mutableListOf<MailAttachment>()
    val attId = payload.body?.attachmentId
    if (!attId.isNullOrBlank() && !payload.filename.isNullOrBlank()) {
      result += MailAttachment(
        id = attId,
        messageId = messageId,
        fileName = payload.filename,
        mimeType = payload.mimeType ?: "application/octet-stream",
        sizeBytes = payload.body.size ?: 0L,
      )
    }
    payload.parts.orEmpty().forEach { result += collectAttachments(messageId, it) }
    return result
  }
}
