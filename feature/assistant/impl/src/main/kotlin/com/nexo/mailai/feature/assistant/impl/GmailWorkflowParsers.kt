package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.model.MailThreadSummary
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

internal data class ExtractedExpense(
  val amount: BigDecimal,
  val currency: String,
  val amountFormatted: String,
  val dueDateHint: String,
)

internal data class SenderCleanupStats(
  val senderEmail: String,
  val senderName: String,
  val totalThreads: Int,
  val unreadThreads: Int,
  val latestTimestampMs: Long,
  val sampleSubject: String,
)

internal data class WritingStyleProfile(
  val sampleCount: Int,
  val avgWords: Int,
  val greetings: List<String>,
  val signOffs: List<String>,
  val preferredLanguage: String,
  val summaryLine: String,
)

/**
 * Pure-Kotlin extractors & deterministic calculators for Section 3 Gmail productivity workflows:
 * - 3.1 Commitment cue detection & counterparty reply auto-close check
 * - 3.3 Invoice/bill currency extraction & BigDecimal total summation
 * - 3.6 Sender volume / unread ranking
 * - 3.7 Sent-mail writing style analyzer (ignores inbound spam)
 * - 3.8 Indexed attachment snippet matching
 */
internal object GmailWorkflowParsers {

  private val vndRegex = Regex("""(\d{1,3}(?:[.,]\d{3})+|\d+)\s*(?:vnđ|vnd|đ|dong)(?![\p{L}])""", RegexOption.IGNORE_CASE)
  private val usdRegex = Regex("""(?:\$|usd\s*)(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)|(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)\s*usd(?![\p{L}])""", RegexOption.IGNORE_CASE)
  private val dueDateRegex = Regex("""(?:hạn|han|due|trước|truoc|before|ngày|ngay)\s*[:\-]?\s*(\d{1,2}[/-]\d{1,2}(?:[/-]\d{2,4})?|\d{4}-\d{2}-\d{2})""", RegexOption.IGNORE_CASE)

  private val commitmentCuePatterns = listOf(
    "sẽ gửi", "tôi sẽ", "em sẽ", "bên mình sẽ", "hẹn", "trước ngày", "deadline",
    "hạn chót", "will send", "i'll send", "i will", "follow up", "nhờ anh", "nhờ chị", "vui lòng gửi",
  )

  fun extractExpense(subject: String, body: String): ExtractedExpense? {
    val combined = "$subject\n$body"
    val dueHint = dueDateRegex.find(combined)?.groupValues?.getOrNull(1).orEmpty()

    usdRegex.find(combined)?.let { m ->
      val numStr = (m.groupValues[1].ifBlank { m.groupValues[2] }).replace(",", "")
      val bd = numStr.toBigDecimalOrNull()
      if (bd != null && bd > BigDecimal.ZERO) {
        val scaled = bd.setScale(2, RoundingMode.HALF_UP)
        return ExtractedExpense(scaled, "USD", "$${scaled.toPlainString()} USD", dueHint)
      }
    }

    vndRegex.find(combined)?.let { m ->
      val raw = m.groupValues[1]
      val digits = raw.replace(".", "").replace(",", "")
      val bd = digits.toBigDecimalOrNull()
      if (bd != null && bd >= BigDecimal(1000)) {
        return ExtractedExpense(bd, "VND", "%,d đ".format(Locale.US, bd.toLong()), dueHint)
      }
    }
    return null
  }

  /** Deterministic exact summation grouped by currency (never leaves arithmetic to the LLM). */
  fun sumExpensesByCurrency(items: List<Pair<String, String>>): Map<String, BigDecimal> {
    val totals = linkedMapOf<String, BigDecimal>()
    items.forEach { (amountStr, currencyRaw) ->
      val cur = currencyRaw.trim().uppercase().ifBlank { "VND" }
      val cleanNum = amountStr.trim().replace(",", "").replace(" ", "")
      val valBd = cleanNum.toBigDecimalOrNull() ?: return@forEach
      totals[cur] = (totals[cur] ?: BigDecimal.ZERO) + valBd
    }
    return totals
  }

  fun detectCommitmentSnippet(text: String): String? {
    val lines = EmailTextSanitizer.stripQuotedReplies(text)
      .lineSequence()
      .map { it.trim() }
      .filter { it.length in 10..220 }
    return lines.firstOrNull { line ->
      val lower = line.lowercase()
      commitmentCuePatterns.any { cue -> cue in lower }
    }
  }

  /** Returns true when a thread has a message from someone other than [myEmail] newer than [sinceMs]. */
  fun hasCounterpartyReplyAfter(
    messagesFromEmailsAndDates: List<Pair<String, Long>>,
    myEmail: String,
    sinceMs: Long,
  ): Boolean {
    val own = myEmail.trim().lowercase()
    return messagesFromEmailsAndDates.any { (fromEmail, dateMs) ->
      val sender = fromEmail.trim().lowercase()
      dateMs > sinceMs && sender.isNotBlank() && (own.isEmpty() || sender != own)
    }
  }

  fun rankCleanupSenders(threads: List<MailThreadSummary>, limit: Int = 12): List<SenderCleanupStats> {
    if (threads.isEmpty()) return emptyList()
    return threads
      .filter { it.senderEmail.isNotBlank() }
      .groupBy { it.senderEmail.trim().lowercase() }
      .map { (email, group) ->
        val unread = group.count { it.isUnread }
        val latest = group.maxByOrNull { it.timestampMs }!!
        SenderCleanupStats(
          senderEmail = email,
          senderName = latest.senderName.ifBlank { email.substringBefore('@') },
          totalThreads = group.size,
          unreadThreads = unread,
          latestTimestampMs = latest.timestampMs,
          sampleSubject = latest.subject,
        )
      }
      .sortedWith(
        compareByDescending<SenderCleanupStats> { it.unreadThreads }
          .thenByDescending { it.totalThreads }
          .thenByDescending { it.latestTimestampMs },
      )
      .take(limit)
  }

  fun analyzeWritingStyleFromSentBodies(sentBodies: List<String>): WritingStyleProfile {
    val cleaned = sentBodies
      .map { EmailTextSanitizer.stripQuotedReplies(it).trim() }
      .filter { it.length >= 20 }
    if (cleaned.isEmpty()) {
      return WritingStyleProfile(0, 0, emptyList(), emptyList(), "Chưa đủ dữ liệu", "Chưa có đủ thư đã gửi để phân tích.")
    }

    val wordCounts = cleaned.map { it.split(Regex("\\s+")).count { w -> w.isNotBlank() } }
    val avgWords = wordCounts.sum() / wordCounts.size

    val greetings = cleaned.mapNotNull { body ->
      body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
        ?.takeIf { line -> line.length <= 50 && (line.endsWith(",") || line.endsWith("!") || line.startsWith("Chào", true) || line.startsWith("Hi", true) || line.startsWith("Dear", true) || line.startsWith("Kính", true)) }
    }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(3).map { it.key }

    val signOffs = cleaned.mapNotNull { body ->
      val lines = body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
      lines.takeLast(3).firstOrNull { line ->
        line.length <= 45 && listOf("trân trọng", "thân ái", "cảm ơn", "thanks", "best", "regards", "cheers").any { k -> k in line.lowercase() }
      }
    }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(3).map { it.key }

    val viMarkers = cleaned.sumOf { b -> listOf("anh", "chị", "em", "vui lòng", "cảm ơn", "trân trọng", "gửi").count { m -> m in b.lowercase() } }
    val enMarkers = cleaned.sumOf { b -> listOf("hi ", "dear ", "please", "thanks", "regards", "best").count { m -> m in b.lowercase() } }
    val lang = when {
      viMarkers > enMarkers * 2 -> "Tiếng Việt"
      enMarkers > viMarkers * 2 -> "Tiếng Anh"
      else -> "Song ngữ Việt – Anh"
    }

    val lengthDesc = when {
      avgWords < 45 -> "ngắn gọn, súc tích (~$avgWords từ/thư)"
      avgWords < 110 -> "vừa phải, rõ ràng (~$avgWords từ/thư)"
      else -> "chi tiết, đầy đủ (~$avgWords từ/thư)"
    }
    val summary = buildString {
      append("Phong cách viết của bạn: $lang, $lengthDesc.")
      if (greetings.isNotEmpty()) append(" Mở đầu hay dùng: ${greetings.joinToString("; ")}.")
      if (signOffs.isNotEmpty()) append(" Kết thư hay dùng: ${signOffs.joinToString("; ")}.")
    }
    return WritingStyleProfile(
      sampleCount = cleaned.size,
      avgWords = avgWords,
      greetings = greetings,
      signOffs = signOffs,
      preferredLanguage = lang,
      summaryLine = summary,
    )
  }

  fun extractMatchingSnippet(fullText: String, query: String, radius: Int = 90): String {
    val clean = fullText.replace(Regex("\\s+"), " ").trim()
    if (clean.isEmpty()) return ""
    val idx = clean.indexOf(query.trim(), ignoreCase = true)
    if (idx < 0) return clean.take(radius * 2)
    val start = (idx - radius).coerceAtLeast(0)
    val end = (idx + query.length + radius).coerceAtMost(clean.length)
    val prefix = if (start > 0) "…" else ""
    val suffix = if (end < clean.length) "…" else ""
    return prefix + clean.substring(start, end) + suffix
  }
}
