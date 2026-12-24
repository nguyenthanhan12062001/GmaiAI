package com.nexo.mailai.feature.assistant.impl

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.MonoFontFamily
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.UsageEventRecord
import kotlinx.coroutines.delay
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
  /** Every request's prompt size, including rows whose provider did not report cache usage. */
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

/** Two decimals, reserving 100% for a fully cached prompt and 0% for a true miss. */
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

/** Rows arrive in recorded request order; unknown latest usage must not reuse an older hit. */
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

/**
 * Ported from AndroidHarness CacheUsageFooter:
 * Compact tonal pill with animated CacheRing + hit% (Mint >=60% / Amber 20-59% / Red miss).
 * Tapping springs open a detail card with total/cached tokens, progress bar, and per-request breakdown bars.
 */
@Composable
internal fun CacheUsageFooter(
  rows: List<UsageEventRecord>,
  running: Boolean = false,
  durationMs: Long = 0L,
  modifier: Modifier = Modifier,
) {
  if (rows.isEmpty()) return
  var expanded by rememberSaveable(rows.firstOrNull()?.turnId) { mutableStateOf(false) }
  val summary = remember(rows) { cacheUsageSummary(rows) }
  val indicator = remember(rows, running) { cacheIndicatorSummary(rows, running) }
  val scheme = MaterialTheme.colorScheme
  val hit = indicator.rate != null && indicator.cached > 0L
  val missed = indicator.rate != null && indicator.cached == 0L
  val accentColor = cacheRateColor(indicator.rate)
  val rate = (indicator.rate ?: 0.0).toFloat() / 100f

  val ring = remember { Animatable(0f) }
  LaunchedEffect(rate) {
    ring.animateTo(rate, spring(dampingRatio = 0.7f, stiffness = 120f))
  }
  val container by animateColorAsState(
    targetValue = when {
      expanded -> scheme.secondaryContainer
      missed -> scheme.errorContainer.copy(alpha = 0.5f)
      hit -> accentColor.copy(alpha = 0.14f)
      else -> scheme.surfaceContainerHigh
    },
    animationSpec = spring(stiffness = 500f),
    label = "cache_pill_bg",
  )
  val onContainer = when {
    expanded -> scheme.onSecondaryContainer
    missed -> scheme.onErrorContainer
    hit -> accentColor
    else -> scheme.onSurfaceVariant
  }
  val chevron by animateFloatAsState(
    targetValue = if (expanded) 180f else 0f,
    animationSpec = spring(dampingRatio = 0.55f, stiffness = 500f),
    label = "cache_chevron",
  )
  val interaction = remember { MutableInteractionSource() }
  val pressed by interaction.collectIsPressedAsState()
  val squish by animateFloatAsState(
    targetValue = if (pressed) 0.95f else 1f,
    animationSpec = spring(dampingRatio = 0.5f, stiffness = 700f),
    label = "cache_squish",
  )
  val corner by animateDpAsState(
    targetValue = if (pressed) 10.dp else 50.dp,
    animationSpec = spring(dampingRatio = 0.6f, stiffness = 600f),
    label = "cache_corner",
  )

  Column(modifier = modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 36.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (durationMs >= 300L && !running) {
        Row(
          modifier = Modifier
            .background(scheme.surfaceContainerHigh, CircleShape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(12.dp), tint = scheme.primary)
          Text(
            text = String.format(Locale.US, "%.1fs", durationMs / 1000.0),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
            color = scheme.onSurfaceVariant,
            maxLines = 1,
          )
        }
      }

      Row(
        modifier = Modifier
          .graphicsLayer { scaleX = squish; scaleY = squish }
          .clip(RoundedCornerShape(corner))
          .background(container)
          .clickable(
            interactionSource = interaction,
            indication = ripple(),
          ) { expanded = !expanded }
          .padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
          .testTag("cache_usage_pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (indicator.rate != null) {
          CacheRing(
            progress = { ring.value },
            color = accentColor,
            track = scheme.outlineVariant.copy(alpha = 0.45f),
            hit = hit,
            modifier = Modifier
              .size(18.dp)
              .semantics {
                contentDescription = if (hit) "Trúng cache" else "Trượt cache"
              },
          )
        }
        val pillText = when {
          indicator.rate == null -> "${formatCompactTokens(summary.totalInput)} in · ${formatCompactTokens(summary.output)} out"
          missed -> "Cache 0% · ${formatCompactTokens(summary.totalInput)} in"
          else -> {
            val pct = if (ring.value >= rate - 0.005f) cachePercentage(indicator.cached, indicator.input)
            else String.format(Locale.US, "%.0f", ring.value * 100f)
            "Cache $pct% · ${formatCompactTokens(indicator.cached)}/${formatCompactTokens(summary.totalInput)}"
          }
        }
        Text(
          text = pillText,
          style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.Medium,
            fontFamily = MonoFontFamily,
          ),
          color = onContainer,
          maxLines = 1,
        )
        AnimatedVisibility(
          visible = running,
          enter = fadeIn() + expandHorizontally(),
          exit = fadeOut(tween(90)) + shrinkHorizontally(tween(160)),
        ) {
          Text(
            text = "vòng gần nhất",
            style = MaterialTheme.typography.labelSmall,
            color = onContainer.copy(alpha = 0.72f),
            maxLines = 1,
          )
        }
        Box(
          modifier = Modifier
            .size(18.dp)
            .background(scheme.surfaceContainerHighest.copy(alpha = 0.7f), CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Default.ExpandMore,
            contentDescription = if (expanded) "Ẩn chi tiết cache" else "Xem chi tiết cache",
            modifier = Modifier
              .size(14.dp)
              .graphicsLayer { rotationZ = chevron },
            tint = onContainer,
          )
        }
      }
    }

    AnimatedVisibility(
      visible = expanded,
      enter = fadeIn(tween(180)) +
        expandVertically(spring(dampingRatio = 0.7f, stiffness = 380f), expandFrom = Alignment.Top) +
        scaleIn(
          spring(dampingRatio = 0.6f, stiffness = 420f),
          initialScale = 0.94f,
          transformOrigin = TransformOrigin(0.2f, 0f),
        ),
      exit = fadeOut(tween(90)) +
        shrinkVertically(tween(170, easing = FastOutLinearInEasing), shrinkTowards = Alignment.Top) +
        scaleOut(tween(120), targetScale = 0.96f, transformOrigin = TransformOrigin(0.2f, 0f)),
    ) {
      Surface(
        color = scheme.surfaceContainerLow,
        border = BorderStroke(MailAiChatShapes.HairlineWidth, scheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 6.dp),
      ) {
        TokenAndCacheBreakdownBody(
          rows = rows,
          summary = summary,
          running = running,
          modifier = Modifier.padding(14.dp),
        )
      }
    }
  }
}

@Composable
internal fun TokenAndCacheBreakdownBody(
  rows: List<UsageEventRecord>,
  summary: CacheUsageSummary = remember(rows) { cacheUsageSummary(rows) },
  running: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val summaryColor = cacheRateColor(summary.rate)
  val meter = remember { Animatable(0f) }
  val target = ((summary.rate ?: 0.0) / 100.0).toFloat()
  LaunchedEffect(target) {
    meter.animateTo(target, spring(dampingRatio = 0.75f, stiffness = 90f))
  }

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Text(
        text = if (summary.rate == null) "–" else "${cachePercentage(summary.cached, summary.input)}%",
        style = MaterialTheme.typography.headlineSmall.copy(
          fontWeight = FontWeight.SemiBold,
          fontFamily = MonoFontFamily,
        ),
        color = summaryColor,
      )
      Column(modifier = Modifier.padding(bottom = 2.dp)) {
        Text(
          text = if (summary.rate != null) {
            "${formatExactTokens(summary.cached)} cached / ${formatExactTokens(summary.totalInput)} input"
          } else {
            "${formatExactTokens(summary.totalInput)} input tokens"
          },
          style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
          color = scheme.onSurface,
        )
        Text(
          text = buildString {
            append("${formatExactTokens(summary.output)} output")
            if (summary.cacheWrite > 0L) append(" · ${formatExactTokens(summary.cacheWrite)} cache write")
          },
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
          color = scheme.onSurfaceVariant,
        )
      }
    }

    LinearProgressIndicator(
      progress = { meter.value.coerceIn(0f, 1f) },
      modifier = Modifier
        .fillMaxWidth()
        .height(6.dp)
        .clip(CircleShape),
      color = summaryColor,
      trackColor = scheme.surfaceContainerHighest,
    )

    if (running) {
      Text(
        text = "Đang xử lý… hiển thị các vòng gọi API đã hoàn tất.",
        style = MaterialTheme.typography.labelSmall,
        color = scheme.onSurfaceVariant,
      )
    }
    if (summary.unknown > 0) {
      Text(
        text = "${summary.unknown} vòng chưa được gateway báo cáo cache usage (được loại khỏi % hit).",
        style = MaterialTheme.typography.labelSmall,
        color = scheme.onSurfaceVariant,
      )
    }

    if (rows.isNotEmpty()) {
      rows.forEachIndexed { idx, row ->
        CacheRequestRow(index = idx, row = row)
      }
    }
  }
}

/** Ring that sweeps to the hit rate, with a check or cross that pops in once it lands. */
@Composable
private fun CacheRing(
  progress: () -> Float,
  color: Color,
  track: Color,
  hit: Boolean,
  modifier: Modifier,
) {
  val pop = remember(hit) { Animatable(0f) }
  LaunchedEffect(hit) {
    delay(220)
    pop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 500f))
  }
  Box(modifier, contentAlignment = Alignment.Center) {
    Canvas(Modifier.fillMaxSize()) {
      val stroke = 2.2.dp.toPx()
      val inset = stroke / 2f
      val arcSize = Size(size.width - stroke, size.height - stroke)
      val topLeft = Offset(inset, inset)
      drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
      drawArc(
        color = color,
        startAngle = -90f,
        sweepAngle = 360f * progress().coerceIn(0f, 1f),
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = Stroke(stroke, cap = StrokeCap.Round),
      )
    }
    Icon(
      imageVector = if (hit) Icons.Filled.Check else Icons.Filled.Close,
      contentDescription = null,
      modifier = Modifier
        .size(10.dp)
        .graphicsLayer { scaleX = pop.value; scaleY = pop.value },
      tint = color,
    )
  }
}

@Composable
private fun CacheRequestRow(index: Int, row: UsageEventRecord) {
  val scheme = MaterialTheme.colorScheme
  val valid = validCacheUsage(row)
  val counts = remember(row) { RequestTokenCounts.of(row) }
  val share = if (valid) row.cachedTokens.toFloat() / row.inputTokens.coerceAtLeast(1L) else 0f
  val barColor = if (valid) cacheRateColor(share * 100.0) else scheme.outlineVariant
  val arrive = remember { Animatable(0f) }
  val fill = remember { Animatable(0f) }
  LaunchedEffect(Unit) {
    delay(35L * index.coerceAtMost(10))
    arrive.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 420f))
  }
  LaunchedEffect(share) {
    delay(35L * index.coerceAtMost(10) + 70L)
    fill.animateTo(share, spring(dampingRatio = 0.8f, stiffness = 160f))
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .graphicsLayer {
        alpha = arrive.value
        translationY = (1f - arrive.value) * 8.dp.toPx()
      },
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = "Vòng #${index + 1} · ${formatExactTokens(counts.input)} in",
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
        color = scheme.onSurface,
        modifier = Modifier.weight(1f),
      )
      Text(
        text = counts.cached?.let { "${formatExactTokens(it)} cached (${cachePercentage(it, counts.input)}%)" }
          ?: "N/A",
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
        color = if (valid && row.cachedTokens > 0L) barColor else scheme.onSurfaceVariant,
      )
    }
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(5.dp)
        .clip(CircleShape)
        .background(scheme.surfaceContainerHighest),
    ) {
      if (valid) {
        Box(
          modifier = Modifier
            .fillMaxHeight()
            .fillMaxWidth(fill.value.coerceIn(0f, 1f))
            .clip(CircleShape)
            .background(barColor),
        )
      }
    }
  }
}

/**
 * Ported from AndroidHarness ContextWindowButton:
 * Compact context meter ring icon button with popover showing current context usage,
 * conversation total input / cached tokens / cache hit rate, and one-tap Compact trigger.
 */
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
