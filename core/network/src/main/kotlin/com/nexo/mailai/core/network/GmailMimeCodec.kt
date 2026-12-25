package com.nexo.mailai.core.network

import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.model.MailAttachment
import com.nexo.mailai.core.model.MailMessage
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.ThreadDetail
import kotlin.math.abs

data class UnsubscribeInfo(
  val url: String? = null,
  val mailto: String? = null,
  val oneClickPost: Boolean = false,
)

data class MimeAttachment(
  val fileName: String,
  val mimeType: String,
  val bytes: ByteArray,
)

/**
 * Pure-Kotlin codec converting Gmail REST payloads and building RFC 2822 raw messages.
 * Uses pure-Kotlin Base64/Base64URL so it runs identically on API 24+ and JVM unit tests.
 */
object GmailMimeCodec {

  private const val BASE64_STD = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
  private const val BASE64_URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

  fun decodeBase64UrlBytes(data: String?): ByteArray {
    if (data.isNullOrBlank()) return ByteArray(0)
    val clean = data.replace("\r", "").replace("\n", "").replace(" ", "").trimEnd('=')
    if (clean.isEmpty()) return ByteArray(0)
    val out = ArrayList<Byte>((clean.length * 3) / 4)
    var buffer = 0
    var bitsLeft = 0
    for (ch in clean) {
      val value = when (ch) {
        in 'A'..'Z' -> ch - 'A'
        in 'a'..'z' -> ch - 'a' + 26
        in '0'..'9' -> ch - '0' + 52
        '-', '+' -> 62
        '_', '/' -> 63
        else -> continue
      }
      buffer = (buffer shl 6) or value
      bitsLeft += 6
      if (bitsLeft >= 8) {
        bitsLeft -= 8
        out.add(((buffer shr bitsLeft) and 0xFF).toByte())
      }
    }
    return out.toByteArray()
  }

  fun decodeBase64Url(data: String?): String =
    runCatching { String(decodeBase64UrlBytes(data), Charsets.UTF_8) }.getOrDefault("")

  fun encodeBase64Url(raw: String): String = encodeBytes(raw.toByteArray(Charsets.UTF_8), BASE64_URL, pad = false)

  fun encodeBase64Mime(raw: String): String =
    encodeBase64MimeBytes(raw.toByteArray(Charsets.UTF_8))

  fun encodeBase64MimeBytes(bytes: ByteArray): String {
    val b64 = encodeBytes(bytes, BASE64_STD, pad = true)
    return b64.chunked(76).joinToString("\r\n")
  }

  private fun encodeBytes(bytes: ByteArray, alphabet: String, pad: Boolean): String {
    if (bytes.isEmpty()) return ""
    val sb = StringBuilder(((bytes.size + 2) / 3) * 4)
    var i = 0
    while (i < bytes.size) {
      val b0 = bytes[i].toInt() and 0xFF
      val has1 = i + 1 < bytes.size
      val has2 = i + 2 < bytes.size
      val b1 = if (has1) bytes[i + 1].toInt() and 0xFF else 0
      val b2 = if (has2) bytes[i + 2].toInt() and 0xFF else 0
      sb.append(alphabet[(b0 shr 2) and 0x3F])
      sb.append(alphabet[((b0 shl 4) or (b1 shr 4)) and 0x3F])
      if (has1) sb.append(alphabet[((b1 shl 2) or (b2 shr 6)) and 0x3F]) else if (pad) sb.append('=')
      if (has2) sb.append(alphabet[b2 and 0x3F]) else if (pad) sb.append('=')
      i += 3
    }
    return sb.toString()
  }

  fun buildRfc2822Raw(
    fromEmail: String,
    to: List<String>,
    cc: List<String> = emptyList(),
    bcc: List<String> = emptyList(),
    subject: String,
    body: String,
    inReplyTo: String? = null,
    htmlBody: String? = null,
    attachments: List<MimeAttachment> = emptyList(),
  ): String = buildString {
    append("From: ").append(fromEmail.trim()).append("\r\n")
    append("To: ").append(to.joinToString(", ") { it.trim() }).append("\r\n")
    if (cc.isNotEmpty()) append("Cc: ").append(cc.joinToString(", ") { it.trim() }).append("\r\n")
    if (bcc.isNotEmpty()) append("Bcc: ").append(bcc.joinToString(", ") { it.trim() }).append("\r\n")
    append("Subject: ").append(encodeMimeHeader(subject)).append("\r\n")
    val cleanReplyId = inReplyTo?.replace("\r", " ")?.replace("\n", " ")?.trim()?.takeIf { it.isNotBlank() }
    if (cleanReplyId != null) {
      append("In-Reply-To: ").append(cleanReplyId).append("\r\n")
      append("References: ").append(cleanReplyId).append("\r\n")
    }
    append("MIME-Version: 1.0\r\n")

    val validAttachments = attachments.filter { it.bytes.isNotEmpty() }
    val seed = abs(subject.hashCode() xor body.hashCode() xor validAttachments.size)
    if (validAttachments.isNotEmpty()) {
      val mixedBoundary = "mailai_mix_$seed"
      append("Content-Type: multipart/mixed; boundary=\"$mixedBoundary\"\r\n\r\n")
      append("--$mixedBoundary\r\n")
      appendBodyPart(body, htmlBody, seed)
      append("\r\n")
      for (att in validAttachments) {
        val safeName = sanitizeAttachmentName(att.fileName)
        val encodedName = encodeMimeHeader(safeName)
        val safeMime = att.mimeType.ifBlank { "application/octet-stream" }
          .replace("\r", "").replace("\n", "").trim()
        append("--$mixedBoundary\r\n")
        append("Content-Type: $safeMime; name=\"$encodedName\"\r\n")
        append("Content-Disposition: attachment; filename=\"$encodedName\"\r\n")
        append("Content-Transfer-Encoding: base64\r\n\r\n")
        append(encodeBase64MimeBytes(att.bytes)).append("\r\n\r\n")
      }
      append("--$mixedBoundary--\r\n")
    } else {
      appendBodyPart(body, htmlBody, seed)
    }
  }

  private fun StringBuilder.appendBodyPart(body: String, htmlBody: String?, seed: Int) {
    if (!htmlBody.isNullOrBlank()) {
      val altBoundary = "mailai_alt_$seed"
      append("Content-Type: multipart/alternative; boundary=\"$altBoundary\"\r\n\r\n")
      append("--$altBoundary\r\n")
      append("Content-Type: text/plain; charset=\"UTF-8\"\r\n")
      append("Content-Transfer-Encoding: base64\r\n\r\n")
      append(encodeBase64Mime(body)).append("\r\n\r\n")
      append("--$altBoundary\r\n")
      append("Content-Type: text/html; charset=\"UTF-8\"\r\n")
      append("Content-Transfer-Encoding: base64\r\n\r\n")
      append(encodeBase64Mime(htmlBody)).append("\r\n\r\n")
      append("--$altBoundary--\r\n")
    } else {
      append("Content-Type: text/plain; charset=\"UTF-8\"\r\n")
      append("Content-Transfer-Encoding: base64\r\n\r\n")
      append(encodeBase64Mime(body)).append("\r\n")
    }
  }

  private fun sanitizeAttachmentName(name: String): String =
    name.replace(Regex("""[\\/"\r\n\t]+"""), "_").trim().take(120).ifBlank { "attachment.bin" }

  private fun encodeMimeHeader(value: String): String {
    if (value.all { it.code < 128 }) return value.replace("\r", " ").replace("\n", " ")
    val encoded = encodeBytes(value.toByteArray(Charsets.UTF_8), BASE64_STD, pad = true)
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

  fun parseListUnsubscribe(
    listUnsubscribeHeader: String?,
    listUnsubscribePostHeader: String?,
  ): UnsubscribeInfo {
    if (listUnsubscribeHeader.isNullOrBlank()) return UnsubscribeInfo()
    val candidates = Regex("<([^>]+)>").findAll(listUnsubscribeHeader)
      .map { it.groupValues[1].trim() }
      .toList()
      .ifEmpty { listUnsubscribeHeader.split(',').map { it.trim() }.filter { it.isNotBlank() } }
    val url = candidates.firstOrNull {
      it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
    }
    val mailto = candidates.firstOrNull { it.startsWith("mailto:", ignoreCase = true) }
    val oneClick = listUnsubscribePostHeader
      ?.contains("List-Unsubscribe=One-Click", ignoreCase = true) == true && url != null
    return UnsubscribeInfo(url = url, mailto = mailto, oneClickPost = oneClick)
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
      val unsub = parseListUnsubscribe(
        headerValue(headers, "List-Unsubscribe"),
        headerValue(headers, "List-Unsubscribe-Post"),
      )
      val replyToRaw = headerValue(headers, "Reply-To")
      val replyToAddr = replyToRaw?.let { parseSender(it).second.ifBlank { it.trim() } }?.takeIf { it.isNotBlank() }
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
        unsubscribeUrl = unsub.url,
        unsubscribeMailto = unsub.mailto,
        unsubscribePostOneClick = unsub.oneClickPost,
        replyToEmail = replyToAddr,
      )
    }
    val latestUnsubMsg = messages.lastOrNull { !it.unsubscribeUrl.isNullOrBlank() || !it.unsubscribeMailto.isNullOrBlank() }
    return ThreadDetail(
      accountId = accountId,
      threadId = dto.id,
      subject = subject,
      messages = messages,
      labelIds = allLabels,
      isStarred = "STARRED" in allLabels,
      isImportant = "IMPORTANT" in allLabels,
      unsubscribeUrl = latestUnsubMsg?.unsubscribeUrl,
      unsubscribeMailto = latestUnsubMsg?.unsubscribeMailto,
      unsubscribePostOneClick = latestUnsubMsg?.unsubscribePostOneClick ?: false,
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
