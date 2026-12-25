package com.nexo.mailai.feature.assistant.impl

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.MonoFontFamily
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.UsageEventRecord
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

internal data class CacheUsageSummary(
  val input: Long,
  val cached: Long,
  val cacheWrite: Long,
  val output: Long,
  val hits: Int,
  val misses: Int,
  val unknown: Int,
  val totalInput: Long,
) {
  val rate: Double? get() = if (input > 0L) cached * 100.0 / input else null
  val label: String
    get() = when {
      rate == null -> "Chưa báo cáo cache"
      cached == 0L -> "Cache miss"
      else -> "Cache hit · ${cachePercentage(cached, input)}%"
    } + if (unknown > 0 && rate != null) " · một phần" else ""
}

internal fun cachePercentage(cached: Long, input: Long): String {
  if (input <= 0L) return "0"
  return when {
    cached == input -> "100"
    cached * 100.0 / input < 0.01 -> "<0.01"
    else -> BigDecimal.valueOf(cached)
      .multiply(BigDecimal.valueOf(100))
      .divide(BigDecimal.valueOf(input), 2, RoundingMode.HALF_UP)
      .min(BigDecimal("99.99"))
      .stripTrailingZeros()
      .toPlainString()
  }
}

internal fun validCacheUsage(row: UsageEventRecord): Boolean =
  row.cacheReported &&
    row.inputTokens > 0L &&
    row.cachedTokens in 0L..row.inputTokens &&
    row.cacheWriteTokens in 0L..(row.inputTokens - row.cachedTokens)

internal data class RequestTokenCounts(val input: Long, val cached: Long?) {
  companion object {
    fun of(row: UsageEventRecord): RequestTokenCounts =
      RequestTokenCounts(
        input = row.inputTokens.coerceAtLeast(0L),
        cached = if (validCacheUsage(row)) row.cachedTokens else null,
      )
  }
}

internal fun formatExactTokens(tokens: Long): String =
  String.format(Locale.US, "%,d", tokens.coerceAtLeast(0L))

internal fun formatCompactTokens(tokens: Long): String {
  val safe = tokens.coerceAtLeast(0L)
  return when {
    safe >= 1_000_000L -> String.format(Locale.US, "%.1fM", safe / 1_000_000.0)
    safe >= 1_000L -> String.format(Locale.US, "%.1fk", safe / 1_000.0)
    else -> safe.toString()
  }
}

internal fun cacheUsageSummary(rows: List<UsageEventRecord>): CacheUsageSummary {
  val known = rows.filter(::validCacheUsage)
  return CacheUsageSummary(
    input = known.sumOf { it.inputTokens },
    cached = known.sumOf { it.cachedTokens.coerceIn(0L, it.inputTokens) },
    cacheWrite = known.sumOf { it.cacheWriteTokens.coerceAtLeast(0L) },
    output = rows.sumOf { it.outputTokens.coerceAtLeast(0L) },
    hits = known.count { it.cachedTokens > 0L },
    misses = known.count { it.cachedTokens <= 0L },
    unknown = rows.size - known.size,
    totalInput = rows.sumOf { it.inputTokens.coerceAtLeast(0L) },
  )
}

internal fun cacheIndicatorSummary(rows: List<UsageEventRecord>, running: Boolean): CacheUsageSummary =
  cacheUsageSummary(if (running) rows.takeLast(1) else rows)

internal fun fallbackUsageRowForMessage(msg: ChatMessage): List<UsageEventRecord> {
  if (msg.promptTokens <= 0 && msg.completionTokens <= 0) return emptyList()
  return listOf(
    UsageEventRecord(
      id = -1L,
      conversationId = msg.conversationId,
      turnId = msg.id,
      providerName = msg.providerLabel.orEmpty(),
      model = msg.modelId.orEmpty(),
      inputTokens = msg.promptTokens.toLong().coerceAtLeast(0L),
      outputTokens = msg.completionTokens.toLong().coerceAtLeast(0L),
      cachedTokens = msg.cachedInputTokens.toLong().coerceAtLeast(0L),
      cacheWriteTokens = msg.cacheWriteTokens.toLong().coerceAtLeast(0L),
      cacheReported = msg.cacheReported,
      createdAtMs = msg.createdAtMs,
    ),
  )
}

@Composable
internal fun cacheRateColor(ratePercent: Double?): Color = when {
  ratePercent == null -> MaterialTheme.colorScheme.onSurfaceVariant
  ratePercent >= 60.0 -> MailAiPalette.SuccessMint
  ratePercent >= 20.0 -> MailAiPalette.WarningAmber
  ratePercent > 0.0 -> MailAiPalette.WarningAmber
  else -> MaterialTheme.colorScheme.error
}

@Composable
fun ContextWindowRingButton(
  messages: List<ChatMessage>,
  usageEvents: List<UsageEventRecord>,
  isRunning: Boolean,
  isIncognito: Boolean,
  hasCompactSummary: Boolean,
  contextLimitTokens: Int = 32_000,
  breakdown: ContextBreakdown? = null,
  onCompactNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var expanded by remember { mutableStateOf(false) }
  val summary = remember(usageEvents) { cacheUsageSummary(usageEvents) }
  val effectiveBreakdown = remember(breakdown, messages, contextLimitTokens) {
    breakdown ?: ContextBreakdown.estimateFromSession(
      messages = messages,
      contextLimitTokens = contextLimitTokens,
    )
  }
  val lastInput = remember(usageEvents, messages, effectiveBreakdown) {
    usageEvents.lastOrNull()?.inputTokens?.toInt()
      ?: effectiveBreakdown.totalTokens
  }
  val used = lastInput.coerceAtLeast(0)
  val limit = contextLimitTokens.coerceAtLeast(1)
  val fraction = (used.toFloat() / limit).coerceIn(0f, 1f)
  val scheme = MaterialTheme.colorScheme
  val ringColor = when {
    fraction >= 0.9f -> scheme.error
    fraction >= 0.7f -> MailAiPalette.WarningAmber
    else -> scheme.primary
  }
  val canCompact = !isRunning && !isIncognito && messages.size > 2

  Box(modifier = modifier) {
    IconButton(
      onClick = { expanded = true },
      modifier = Modifier.testTag("context_window_ring_button"),
    ) {
      Box(contentAlignment = Alignment.Center, modifier = Modifier.size(24.dp)) {
        Canvas(Modifier.fillMaxSize()) {
          val stroke = 2.5.dp.toPx()
          val inset = stroke / 2f
          val bounds = Size(size.width - stroke, size.height - stroke)
          drawArc(scheme.outlineVariant.copy(alpha = 0.55f), 0f, 360f, false, Offset(inset, inset), bounds, style = Stroke(stroke))
          if (fraction > 0f) {
            drawArc(
              ringColor,
              -90f,
              360f * fraction,
              false,
              Offset(inset, inset),
              bounds,
              style = Stroke(stroke, cap = StrokeCap.Round),
            )
          }
        }
        Box(
          modifier = Modifier
            .size(5.dp)
            .clip(CircleShape)
            .background(ringColor),
        )
      }
    }

    DropdownMenu(
      expanded = expanded,
      onDismissRequest = { expanded = false },
      modifier = Modifier.width(292.dp).testTag("context_window_popover"),
    ) {
      Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text("Ngữ cảnh & Cache phiên", style = MaterialTheme.typography.titleSmall)
        Text(
          text = "${formatCompactTokens(used.toLong())} / ${formatCompactTokens(limit.toLong())} token",
          style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFontFamily),
          color = ringColor,
        )
        LinearProgressIndicator(
          progress = { fraction },
          modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(CircleShape),
          color = ringColor,
          trackColor = scheme.surfaceContainerHighest,
        )
        if (hasCompactSummary) {
          Text(
            text = "Đã nén lịch sử cũ để tiết kiệm token.",
            style = MaterialTheme.typography.labelSmall,
            color = MailAiPalette.SuccessMint,
          )
        }
        HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.5f))
        Text("Phân bổ ước tính", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        effectiveBreakdown.slices.forEach { slice ->
          MetricLine(slice.labelVi, "~${formatCompactTokens(slice.tokens.toLong())}")
        }
        effectiveBreakdown.largestResults.firstOrNull()?.let { big ->
          Text(
            text = "Tool lớn nhất: ${big.toolName} (~${formatCompactTokens(big.tokens.toLong())} tok)",
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant,
          )
        }
        effectiveBreakdown.hints.forEach { hint ->
          Text(
            text = "• $hint",
            style = MaterialTheme.typography.labelSmall,
            color = MailAiPalette.WarningAmber,
          )
        }
        HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.5f))
        MetricLine("Tổng token đầu vào", formatExactTokens(summary.totalInput))
        MetricLine("Token trúng cache", formatExactTokens(summary.cached))
        MetricLine(
          "Tỷ lệ cache hit",
          summary.rate?.let { "${cachePercentage(summary.cached, summary.input)}%" } ?: "Chưa báo cáo",
          valueColor = cacheRateColor(summary.rate),
        )
        MetricLine("Số vòng gọi API", usageEvents.size.toString())
        HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.5f))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End,
        ) {
          TextButton(
            onClick = {
              expanded = false
              onCompactNow()
            },
            enabled = canCompact,
            modifier = Modifier.testTag("context_window_compact_button"),
          ) {
            Text(if (isRunning) "Đang chạy…" else "Nén lịch sử ngay")
          }
        }
      }
    }
  }
}

@Composable
private fun MetricLine(label: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.weight(1f),
    )
    Text(
      text = value,
      style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.Medium),
      color = valueColor,
    )
  }
}
