package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.PhishingAssessment
import com.nexo.mailai.core.model.PreSendCheckResult
import com.nexo.mailai.core.model.SmartCardData
import com.nexo.mailai.core.model.SmartReplySuggestion
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Pure-Kotlin JSON extraction and parsing helpers for Gmail-native AI features
 * (Phishing Assessment, Smart Cards, Pre-send Check, Smart Replies, NL Search).
 */
internal object GmailAiJsonParsers {
  private val json = Json { ignoreUnknownKeys = true; isLenient = true }

  fun extractJsonObject(raw: String): String {
    val clean = raw.trim()
      .removePrefix("```json")
      .removePrefix("```")
      .removeSuffix("```")
      .trim()
    val start = clean.indexOf('{')
    val end = clean.lastIndexOf('}')
    return if (start >= 0 && end > start) clean.substring(start, end + 1) else clean
  }

  fun parsePhishing(raw: String): PhishingAssessment {
    val decoded = json.decodeFromString<PhishingAssessment>(extractJsonObject(raw))
    val normalizedLevel = when (decoded.riskLevel.lowercase()) {
      "high", "critical", "danger" -> "high"
      "suspicious", "medium", "warn", "warning" -> "suspicious"
      else -> "safe"
    }
    return decoded.copy(riskLevel = normalizedLevel, source = "ai")
  }

  fun parseSmartCard(raw: String): SmartCardData {
    val decoded = json.decodeFromString<SmartCardData>(extractJsonObject(raw))
    val type = when (decoded.type.lowercase()) {
      "invoice", "bill", "receipt" -> "invoice"
      "flight", "booking", "travel" -> "flight"
      "order", "shipping", "delivery" -> "order"
      "otp", "code", "verification" -> "otp"
      "meeting", "event", "calendar" -> "meeting"
      else -> "none"
    }
    return decoded.copy(type = type)
  }

  fun parsePreSendCheck(raw: String): PreSendCheckResult {
    return json.decodeFromString<PreSendCheckResult>(extractJsonObject(raw))
  }

  @Serializable
  private data class SmartRepliesEnvelope(val replies: List<SmartReplySuggestion> = emptyList())

  fun parseSmartReplies(raw: String): List<SmartReplySuggestion> {
    val decoded = json.decodeFromString<SmartRepliesEnvelope>(extractJsonObject(raw))
    return decoded.replies
      .filter { it.label.isNotBlank() && it.body.isNotBlank() }
      .take(3)
  }

  fun cleanGmailQuery(raw: String): String {
    return raw.trim()
      .removePrefix("```")
      .removeSuffix("```")
      .lineSequence()
      .firstOrNull { it.isNotBlank() }
      .orEmpty()
      .trim('`', '"', '\'', ' ')
  }
}
