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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.MonoFontFamily
import com.nexo.mailai.core.model.UsageEventRecord
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Compact tonal pill with animated CacheRing + hit% and expandable per-request breakdown card.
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
