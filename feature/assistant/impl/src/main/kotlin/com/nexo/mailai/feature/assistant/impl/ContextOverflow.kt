package com.nexo.mailai.feature.assistant.impl

import java.util.Locale

/**
 * Detects context-window overflow errors from OpenAI-compat/Kilo/Gemini providers while strictly
 * excluding rate-limit/quota (429) responses. Extracts server-reported limit/token counts to
 * calibrate [estimateScale] (fixing chars/4 undercounting on Vietnamese/JSON payloads).
 */
internal data class ContextOverflowInfo(
  val reportedLimit: Int? = null,
  val reportedTokens: Int? = null,
  val rawMessage: String = "",
)

internal object ContextOverflow {
  const val MAX_RECOVERIES = 2
  const val MIN_CATALOG_CONTEXT = 16_384
  const val MIN_REPORTED_LIMIT = 4_096
  const val MAX_ESTIMATE_SCALE = 4.0

  private val rateLimitSignals = listOf(
    "rate limit",
    "rate_limit",
    "too many requests",
    "tokens per min",
    "requests per min",
    "quota exceeded",
    "quota_exceeded",
    "insufficient_quota",
    "resource_exhausted",
    "429",
  )

  private val overflowSignals = listOf(
    "context_length_exceeded",
    "maximum context length",
    "context length",
    "prompt is too long",
    "input is too long",
    "input token count",
    "exceeds the maximum number of tokens",
    "exceeds the model",
    "too many tokens",
    "token limit exceeded",
    "request too large",
    "prompt exceeds",
    "context window",
  )

  private val limitPatterns = listOf(
    Regex("""maximum context length is (\d{4,7})""", RegexOption.IGNORE_CASE),
    Regex("""limit(?: of| is)? (\d{4,7}) tokens""", RegexOption.IGNORE_CASE),
    Regex("""max(?:imum)?(?: input| context)? tokens?[:=\s]+(\d{4,7})""", RegexOption.IGNORE_CASE),
    Regex("""exceeds?(?: the)? (\d{4,7})""", RegexOption.IGNORE_CASE),
  )

  private val usedPatterns = listOf(
    Regex("""resulted in (\d{4,7}) tokens""", RegexOption.IGNORE_CASE),
    Regex("""(?:prompt|input|request|you requested) (?:has |contains |is )?(\d{4,7}) tokens""", RegexOption.IGNORE_CASE),
    Regex("""token count (?:of )?\(?(\d{4,7})\)?""", RegexOption.IGNORE_CASE),
    Regex("""\((\d{4,7}) in the messages""", RegexOption.IGNORE_CASE),
  )

  fun detect(message: String?): ContextOverflowInfo? {
    val raw = message?.trim().orEmpty()
    if (raw.isEmpty()) return null
    val lower = raw.lowercase(Locale.ROOT)
    // Never treat rate-limit / quota exhaustion as a context-length overflow.
    if (rateLimitSignals.any { it in lower }) return null
    if (overflowSignals.none { it in lower }) return null

    val limit = limitPatterns.firstNotNullOfOrNull { rx ->
      rx.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }?.takeIf { it >= MIN_REPORTED_LIMIT }

    val used = usedPatterns.firstNotNullOfOrNull { rx ->
      rx.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }?.takeIf { it >= 500 }

    return ContextOverflowInfo(reportedLimit = limit, reportedTokens = used, rawMessage = raw)
  }

  /** Computes multiplier to calibrate optimistic chars/4 estimates against real server token counts. */
  fun calibrateScale(estimatedTokens: Int, reportedTokens: Int?, currentScale: Double = 1.0): Double {
    if (estimatedTokens <= 0 || reportedTokens == null || reportedTokens <= estimatedTokens) {
      return currentScale.coerceIn(1.0, MAX_ESTIMATE_SCALE)
    }
    val observed = reportedTokens.toDouble() / estimatedTokens.toDouble()
    return maxOf(currentScale, observed).coerceIn(1.0, MAX_ESTIMATE_SCALE)
  }

  fun effectiveLimit(reportedLimit: Int?, configuredAutoCompact: Int, fallbackLimit: Int = 32_000): Int {
    if (configuredAutoCompact >= MIN_REPORTED_LIMIT) return configuredAutoCompact
    if (reportedLimit != null && reportedLimit >= MIN_CATALOG_CONTEXT) return reportedLimit
    return fallbackLimit
  }
}
