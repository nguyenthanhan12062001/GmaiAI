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
