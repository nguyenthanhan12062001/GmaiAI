package com.nexo.mailai.core.common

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

/** Strips noisy HTML, tracking URLs, and long signatures before injecting email text into LLM prompts. */
object EmailTextSanitizer {
  private val scriptStyleRegex = Regex("(?is)<(script|style)[^>]*>.*?</\\1>")
  private val htmlTagRegex = Regex("(?is)<[^>]+>")
  private val trackingUrlRegex = Regex("https?://\\S{120,}")
  private val multiSpaceRegex = Regex("[ \\t]{2,}")
  private val multiNewlineRegex = Regex("\\n{3,}")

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

