package com.nexo.mailai.core.common

import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Normalizes arbitrary tool call / message identifiers so logs and storage keys stay safe. */
fun safeId(raw: String, fallbackPrefix: String = "id"): String {
  val cleaned = raw.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_').take(64)
  return cleaned.ifBlank { "${fallbackPrefix}_${System.nanoTime()}" }
}

/** Redacts bearer tokens, API keys, and sensitive credential fragments before logging or prompting. */
object SecretRedactor {
  private val bearerRegex = Regex("(?i)Bearer\\s+[A-Za-z0-9\\-._~+/]+=*")
  private val keyRegex = Regex("(?i)(ya29\\.[A-Za-z0-9\\-_]+|AIza[0-9A-Za-z\\-_]{20,}|sk-[A-Za-z0-9\\-_]{16,}|tvly-[A-Za-z0-9\\-_]{12,}|fc-[A-Za-z0-9\\-_]{12,}|jina_[A-Za-z0-9\\-_]{12,}|BSA[A-Za-z0-9\\-_]{12,}|exa-[A-Za-z0-9\\-_]{12,})")
  private val headerKeyRegex = Regex("(?i)(X-API-KEY|X-Subscription-Token|API-Key|Authorization)\\s*[:=]\\s*\\S+")
  private val queryKeyRegex = Regex("(?i)([?&]api_key=)[^&\\s]+")

  fun redact(input: String): String =
    input
      .replace(bearerRegex, "Bearer [REDACTED]")
      .replace(keyRegex, "[REDACTED_KEY]")
      .replace(headerKeyRegex) { "${it.groupValues[1]}: [REDACTED]" }
      .replace(queryKeyRegex) { "${it.groupValues[1]}[REDACTED]" }
}

/** Strips noisy HTML, tracking URLs, and quoted reply chains before injecting email text into LLM prompts. */
object EmailTextSanitizer {
  private val scriptStyleRegex = Regex("(?is)<(script|style)[^>]*>.*?</\\1>")
  private val htmlTagRegex = Regex("(?is)<[^>]+>")
  private val trackingUrlRegex = Regex("https?://\\S{120,}")
  private val multiSpaceRegex = Regex("[ \\t]{2,}")
  private val multiNewlineRegex = Regex("\\n{3,}")
  private val enWroteRegex = Regex("^On\\s+.{5,140}\\s+wrote:\\s*$", RegexOption.IGNORE_CASE)
  private val viWroteRegex = Regex("^Vào\\s+.{5,140}\\s+đã\\s+viết:\\s*$", RegexOption.IGNORE_CASE)
  private val outlookDividerRegex = Regex("^-{2,}\\s*(Original Message|Forwarded message|Thư gốc|Thư được chuyển tiếp)\\s*-{2,}\\s*$", RegexOption.IGNORE_CASE)
  private val fromHeaderRegex = Regex("^(From|Từ):\\s+.+@.+", RegexOption.IGNORE_CASE)
  private val sentHeaderRegex = Regex("^(Sent|Date|Gửi|Ngày):\\s+.+", RegexOption.IGNORE_CASE)

  fun toCleanPlainText(rawHtmlOrText: String, maxChars: Int = 6_000): String {
    if (rawHtmlOrText.isBlank()) return ""
    val withoutScripts = scriptStyleRegex.replace(rawHtmlOrText, " ")
    val noTags = htmlTagRegex.replace(withoutScripts, "\n")
    val decoded = noTags
      .replace("&nbsp;", " ")
      .replace("&amp;", "&")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .replace("&quot;", "\"")
      .replace("&#39;", "'")
    val compacted = multiNewlineRegex.replace(
      multiSpaceRegex.replace(trackingUrlRegex.replace(decoded, "[link]"), " "),
      "\n\n",
    ).trim()
    return if (compacted.length > maxChars) compacted.take(maxChars) + "\n…[đã rút gọn]" else compacted
  }

  /**
   * Removes trailing quoted reply chains ("On ... wrote:", "Vào ... đã viết:", "-----Original Message-----",
   * or trailing `>` blocks) when substantial primary text precedes them.
   */
  fun stripQuotedReplies(rawText: String): String {
    val normalized = rawText.replace("\r\n", "\n").trim()
    if (normalized.isEmpty()) return ""
    val lines = normalized.lines()
    var cutIndex = -1

    for (i in lines.indices) {
      val trimmed = lines[i].trim()
      val isQuoteMarker =
        enWroteRegex.matches(trimmed) ||
          viWroteRegex.matches(trimmed) ||
          outlookDividerRegex.matches(trimmed) ||
          (trimmed.startsWith("On ", ignoreCase = true) &&
            i + 1 < lines.size &&
            lines[i + 1].trim().endsWith("wrote:", ignoreCase = true)) ||
          (fromHeaderRegex.matches(trimmed) &&
            i + 1 < lines.size &&
            sentHeaderRegex.matches(lines[i + 1].trim()))
      if (isQuoteMarker) {
        cutIndex = i
        break
      }
    }

    if (cutIndex == -1) {
      var trailingQuoteStart = lines.size
      while (trailingQuoteStart > 0) {
        val line = lines[trailingQuoteStart - 1].trim()
        if (line.isEmpty() || line.startsWith(">")) {
          trailingQuoteStart--
        } else {
          break
        }
      }
      val quotedCount = (trailingQuoteStart until lines.size).count { lines[it].trim().startsWith(">") }
      if (quotedCount >= 2 && trailingQuoteStart > 0) {
        cutIndex = trailingQuoteStart
      }
    }

    if (cutIndex <= 0) return normalized
    val primary = lines.take(cutIndex).joinToString("\n").trimEnd()
    val nonSpaceLen = primary.count { !it.isWhitespace() }
    if (nonSpaceLen < 20) return normalized
    return "$primary\n[...đã lược phần trích dẫn lặp]"
  }
}

/**
 * Escapes injected untrusted boundary tags inside external email/web content and wraps payloads in
 * per-call randomized XML-like boundary tags so untrusted text cannot close the delimiter.
 */
object UntrustedTagWrapper {
  private val random = SecureRandom()
  private val spoofedTagRegex = Regex("(?i)<(/?\\s*untrusted_(?:email_list|email|web)(?:_[0-9a-zA-Z]+)?\\b)")

  fun sanitize(content: String): String =
    spoofedTagRegex.replace(content) { m -> "&lt;${m.groupValues[1]}" }

  fun nextNonce(): String {
    val bytes = ByteArray(4)
    random.nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it) }
  }

  fun wrap(
    tagBase: String,
    content: String,
    attributes: Map<String, String> = emptyMap(),
    nonce: String = nextNonce(),
  ): String {
    val tag = "${tagBase}_$nonce"
    val attrStr = if (attributes.isEmpty()) {
      ""
    } else {
      attributes.entries.joinToString("") { (k, v) ->
        val safeVal = v.replace("\r", " ").replace("\n", " ")
          .replace("\"", "'").replace("<", "&lt;").replace(">", "&gt;")
        " $k=\"$safeVal\""
      }
    }
    val safeBody = sanitize(content)
    return "<$tag$attrStr>\n$safeBody\n</$tag>"
  }
}

/** Compact Vietnamese date label matching Gmail screenshots (e.g., "23 thg 12", "16:52"). */
fun formatMailTimestamp(epochMs: Long, nowMs: Long = System.currentTimeMillis()): String {
  if (epochMs <= 0L) return ""
  val cal = Calendar.getInstance().apply { timeInMillis = epochMs }
  val now = Calendar.getInstance().apply { timeInMillis = nowMs }
  return if (cal.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
    cal.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
  ) {
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMs))
  } else if (cal.get(Calendar.YEAR) == now.get(Calendar.YEAR)) {
    val day = cal.get(Calendar.DAY_OF_MONTH)
    val month = cal.get(Calendar.MONTH) + 1
    "$day thg $month"
  } else {
    SimpleDateFormat("dd/MM/yy", Locale.getDefault()).format(Date(epochMs))
  }
}

/** Lightweight email syntax validator for Compose/Inline recipient chips. */
object EmailValidator {
  private val emailRegex = Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$")

  fun isValid(email: String): Boolean = emailRegex.matches(email.trim())

  fun parseList(raw: String): List<String> =
    raw.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}

/** Diacritic-insensitive Vietnamese normalization for local search & matching. */
object VietnameseNorm {
  private val combiningMarks = Regex("\\p{InCombiningDiacriticalMarks}+")

  fun fold(input: String): String {
    val decomposed = java.text.Normalizer.normalize(input.lowercase(Locale.ROOT), java.text.Normalizer.Form.NFD)
    return combiningMarks.replace(decomposed, "").replace('đ', 'd').trim()
  }

  fun containsNormalized(haystack: String, needle: String): Boolean {
    val n = fold(needle)
    if (n.isEmpty()) return true
    return fold(haystack).contains(n)
  }
}

fun formatByteSize(bytes: Long): String {
  if (bytes <= 0L) return "0 B"
  val kb = bytes / 1024.0
  val mb = kb / 1024.0
  return when {
    mb >= 1.0 -> String.format(Locale.getDefault(), "%.1f MB", mb)
    kb >= 1.0 -> String.format(Locale.getDefault(), "%.0f KB", kb)
    else -> "$bytes B"
  }
}

/** Converts lightweight inline markup (bold, italic, underline, lists, quotes, links) to clean email HTML. */
object RichTextHtmlCodec {
  private val boldRegex = Regex("\\*\\*(.+?)\\*\\*")
  private val italicRegex = Regex("(?<!\\*)\\*(?!\\*)(.+?)(?<!\\*)\\*(?!\\*)")
  private val underlineRegex = Regex("__(.+?)__")
  private val linkRegex = Regex("\\[([^\\]]+)]\\((https?://[^\\s)]+)\\)")

  fun hasFormatting(text: String): Boolean =
    boldRegex.containsMatchIn(text) ||
      italicRegex.containsMatchIn(text) ||
      underlineRegex.containsMatchIn(text) ||
      linkRegex.containsMatchIn(text) ||
      text.lineSequence().any { line ->
        val t = line.trimStart()
        t.startsWith("- ") || t.startsWith("* ") || t.startsWith("> ") || Regex("^\\d+\\.\\s+").containsMatchIn(t)
      }

  fun toPlainText(markup: String): String =
    markup
      .replace(linkRegex) { "${it.groupValues[1]} (${it.groupValues[2]})" }
      .replace(boldRegex) { it.groupValues[1] }
      .replace(underlineRegex) { it.groupValues[1] }
      .replace(italicRegex) { it.groupValues[1] }

  private fun escapeHtml(raw: String): String =
    raw.replace("&", "&amp;")
      .replace("<", "&lt;")
      .replace(">", "&gt;")
      .replace("\"", "&quot;")

  private fun formatInline(line: String): String {
    var out = escapeHtml(line)
    out = linkRegex.replace(out) { m ->
      val label = m.groupValues[1]
      val url = m.groupValues[2]
      "<a href=\"$url\" style=\"color:#1a73e8;\">$label</a>"
    }
    out = boldRegex.replace(out) { "<strong>${it.groupValues[1]}</strong>" }
    out = underlineRegex.replace(out) { "<u>${it.groupValues[1]}</u>" }
    out = italicRegex.replace(out) { "<em>${it.groupValues[1]}</em>" }
    return out
  }

  fun toHtmlOrNull(markup: String): String? {
    if (markup.isBlank() || !hasFormatting(markup)) return null
    val lines = markup.replace("\r\n", "\n").split('\n')
    val sb = StringBuilder()
    sb.append("<div style=\"font-family:sans-serif;font-size:14px;line-height:1.5;color:#202124;\">")
    var inUl = false
    var inOl = false
    fun closeLists() {
      if (inUl) { sb.append("</ul>"); inUl = false }
      if (inOl) { sb.append("</ol>"); inOl = false }
    }
    for (rawLine in lines) {
      val trimmed = rawLine.trimStart()
      when {
        trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
          if (inOl) { sb.append("</ol>"); inOl = false }
          if (!inUl) { sb.append("<ul>"); inUl = true }
          sb.append("<li>").append(formatInline(trimmed.drop(2))).append("</li>")
        }
        Regex("^\\d+\\.\\s+").containsMatchIn(trimmed) -> {
          if (inUl) { sb.append("</ul>"); inUl = false }
          if (!inOl) { sb.append("<ol>"); inOl = true }
          sb.append("<li>").append(formatInline(trimmed.replaceFirst(Regex("^\\d+\\.\\s+"), ""))).append("</li>")
        }
        trimmed.startsWith("> ") -> {
          closeLists()
          sb.append("<blockquote style=\"border-left:3px solid #dadce0;margin:4px 0;padding-left:10px;color:#5f6368;\">")
            .append(formatInline(trimmed.drop(2)))
            .append("</blockquote>")
        }
        trimmed.isBlank() -> {
          closeLists()
          sb.append("<br/>")
        }
        else -> {
          closeLists()
          sb.append("<p style=\"margin:4px 0;\">").append(formatInline(rawLine)).append("</p>")
        }
      }
    }
    closeLists()
    sb.append("</div>")
    return sb.toString()
  }
}

