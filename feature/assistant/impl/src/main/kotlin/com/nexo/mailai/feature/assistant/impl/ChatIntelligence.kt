package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.VietnameseNorm

/**
 * Pure-Kotlin intelligence utilities for Smart Context Routing, Query Expansion,
 * Smart Entity Chips, Phishing/Scam hints, and compact token formatting (dexuatui2 §3.5–3.6).
 */
enum class ChatRouteKind(val labelVi: String) {
  BRIEFING("Bản tin hộp thư"),
  GMAIL("Hộp thư Gmail"),
  WEB("Tìm kiếm web"),
  MEMORY("Trí nhớ cá nhân"),
  GENERAL("Trò chuyện chung"),
}

data class SmartRoutingDecision(
  val route: ChatRouteKind,
  val expandedKeywords: List<String> = emptyList(),
  val suggestHeavyModel: Boolean = false,
  val phishingWarning: Boolean = false,
) {
  fun toPromptSection(): String = buildString {
    appendLine("[Hint: ${route.name}]")
    if (expandedKeywords.isNotEmpty()) {
      appendLine("Alt queries: ${expandedKeywords.joinToString(", ")}")
    }
    if (route == ChatRouteKind.BRIEFING) {
      appendLine("Group digest: Urgent replies, Work, Bills/Deadlines, Newsletters/Promo.")
    }
    if (phishingWarning) {
      appendLine("Phishing risk cue in prompt: check From/Reply-To/links; warn with > [!WARNING].")
    }
  }.trim()
}

object SmartContextRouter {
  private val gmailHints = listOf(
    "email", "mail", "thư", "hộp thư", "gửi", "nhận", "trả lời", "hóa đơn", "invoice",
    "bản nháp", "draft", "inbox", "đính kèm", "sếp", "đối tác", "khách hàng", "nhãn", "lưu trữ", "xóa thư",
  )
  private val briefingHints = listOf("bản tin sáng", "tóm tắt hôm nay", "morning briefing", "briefing", "tổng hợp sáng")
  private val webHints = listOf("tin tức", "giá cả", "giá bán", "giá vàng", "giá xăng", "giá cổ phiếu", "giá hôm nay", "mức giá", "hôm nay", "mới nhất", "google", "web", "link", "tìm trên mạng", "thời tiết", "tỷ giá", "tài liệu")
  private val memoryHints = listOf("ghi nhớ", "nhớ giúp", "sở thích", "thói quen", "văn phong", "tôi thích", "tôi luôn")
  private val heavyHints = listOf("tất cả", "so sánh", "phân tích sâu", "bảng", "tổng hợp", "nhiều bước", "hàng loạt", "kiểm toán")

  private val phraseRegexCache = java.util.concurrent.ConcurrentHashMap<String, Regex>()

  internal fun containsWholePhrase(haystack: String, phrase: String): Boolean {
    val p = phrase.trim().lowercase()
    if (p.isEmpty()) return false
    val regex = phraseRegexCache.getOrPut(p) {
      Regex("(?<![\\p{L}\\p{N}])${Regex.escape(p)}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
    }
    return regex.containsMatchIn(haystack)
  }

  fun classify(rawQuery: String, hasGmail: Boolean, hasAttachedThread: Boolean): SmartRoutingDecision {
    val q = rawQuery.lowercase()
    val norm = VietnameseNorm.fold(q)
    val phishing = PhishingRiskDetector.isSuspiciousText(rawQuery)
    val route = when {
      briefingHints.any { containsWholePhrase(q, it) } && hasGmail -> ChatRouteKind.BRIEFING
      hasAttachedThread || (hasGmail && gmailHints.any { containsWholePhrase(q, it) }) -> ChatRouteKind.GMAIL
      webHints.any { containsWholePhrase(q, it) } -> ChatRouteKind.WEB
      memoryHints.any { containsWholePhrase(q, it) } -> ChatRouteKind.MEMORY
      else -> ChatRouteKind.GENERAL
    }
    val expanded = if (route == ChatRouteKind.GMAIL || route == ChatRouteKind.BRIEFING) {
      QueryExpander.expandHints(rawQuery, norm)
    } else emptyList()
    val heavy = rawQuery.length > 180 || heavyHints.any { containsWholePhrase(q, it) }
    return SmartRoutingDecision(
      route = route,
      expandedKeywords = expanded,
      suggestHeavyModel = heavy,
      phishingWarning = phishing,
    )
  }
}

object QueryExpander {
  private val synonymPairs = listOf(
    listOf("hóa đơn", "hoa don", "invoice", "receipt", "billing"),
    listOf("thanh toán", "thanh toan", "payment", "pay", "chuyển khoản"),
    listOf("lịch họp", "lich hop", "meeting", "schedule", "calendar", "zoom", "meet"),
    listOf("báo giá", "bao gia", "quotation", "quote", "pricing"),
    listOf("hợp đồng", "hop dong", "contract", "agreement"),
    listOf("đơn hàng", "don hang", "order", "shipping", "tracking"),
    listOf("tuyển dụng", "tuyen dung", "interview", "phỏng vấn", "offer"),
    listOf("vé máy bay", "ve may bay", "flight", "booking", "itinerary"),
    listOf("lương", "luong", "salary", "payroll", "payslip"),
    listOf("hạn chót", "han chot", "deadline", "due date"),
  )

  fun expandHints(raw: String, normalized: String): List<String> {
    val q = raw.lowercase()
    val out = linkedSetOf<String>()
    synonymPairs.forEach { group ->
      if (group.any { it in q || it in normalized }) {
        out.addAll(group.take(4))
      }
    }
    val unaccented = normalized.trim()
    if (unaccented.isNotBlank() && unaccented != q.trim() && unaccented.length in 3..40) {
      out.add(unaccented)
    }
    return out.take(6)
  }
}

object PhishingRiskDetector {
  private val riskTerms = listOf(
    "lừa đảo", "phishing", "scam", "chuyển tiền gấp", "tài khoản bị khóa", "xác minh khẩn cấp",
    "mã otp", "trúng thưởng", "nhập mật khẩu", "urgent wire", "suspended account", "verify immediately",
    "bit.ly/", "tinyurl.com/", "t.co/", "gift card", "crypto",
  )

  fun isSuspiciousText(text: String): Boolean {
    val lower = text.lowercase()
    return riskTerms.any { it in lower }
  }
}

enum class EntityChipKind { DATE, EMAIL, AMOUNT }

data class SmartEntityChip(
  val kind: EntityChipKind,
  val label: String,
  val value: String,
)

object EntityExtractor {
  private val emailRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
  private val dateRegex = Regex("""\b(\d{1,2}[/-]\d{1,2}(?:[/-]\d{2,4})?)\b""")
  private val amountRegex = Regex("""\b(\d{1,3}(?:[.,]\d{3})+(?:\s?(?:VND|đ|VNĐ|USD|\$))|\$\s?\d+(?:[.,]\d{1,2})?|\d+(?:[.,]\d+)?\s?(?:triệu|tr|k|VND|VNĐ|đ))\b""", RegexOption.IGNORE_CASE)

  fun extract(text: String, limit: Int = 5): List<SmartEntityChip> {
    if (text.isBlank()) return emptyList()
    val out = linkedSetOf<SmartEntityChip>()
    emailRegex.findAll(text).take(2).forEach { m ->
      out += SmartEntityChip(EntityChipKind.EMAIL, m.value, m.value)
    }
    dateRegex.findAll(text).take(2).forEach { m ->
      out += SmartEntityChip(EntityChipKind.DATE, "Nhắc ${m.value}", m.value)
    }
    amountRegex.findAll(text).take(2).forEach { m ->
      out += SmartEntityChip(EntityChipKind.AMOUNT, m.value.trim(), m.value.trim())
    }
    return out.toList().take(limit)
  }
}

fun formatTokenUsageCompact(promptTokens: Int, completionTokens: Int): String? {
  if (promptTokens <= 0 && completionTokens <= 0) return null
  fun fmt(n: Int): String = if (n >= 1_000) String.format("%.1fk", n / 1000.0) else n.toString()
  return "${fmt(promptTokens)} → ${fmt(completionTokens)} tok"
}
