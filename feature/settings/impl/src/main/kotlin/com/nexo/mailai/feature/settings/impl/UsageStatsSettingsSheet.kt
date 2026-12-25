package com.nexo.mailai.feature.settings.impl

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.MonoFontFamily
import com.nexo.mailai.core.model.UsageEventRecord
import com.nexo.mailai.core.model.UsageStatSnapshot
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

@Composable
internal fun UsageStatsSummaryBlock(
  usageStats: UsageStatSnapshot,
  usageEvents: List<UsageEventRecord>,
  highlighted: Boolean,
  onClearUsageStats: () -> Unit,
) {
  var showSheet by remember { mutableStateOf(false) }

  SettingsItemBlock(
    highlighted = highlighted,
    title = "Thống kê sử dụng & Cache",
    subtitle = "${usageStats.toolCallsTotal} lượt gọi tool · Web cache hit ${usageStats.cacheHitRatePercent}%",
  ) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      StatsMiniTile("Lượt tool", usageStats.toolCallsTotal.toString(), Modifier.weight(1f))
      StatsMiniTile(
        label = "Cache hit",
        value = "${usageStats.cacheHitRatePercent}%",
        modifier = Modifier.weight(1f),
        valueColor = if (usageStats.cacheHitRatePercent > 0) MailAiPalette.SuccessMint else MaterialTheme.colorScheme.onSurface,
      )
      StatsMiniTile("Fallback", usageStats.fallbackSwitches.toString(), Modifier.weight(1f))
    }
    SettingsSummarySheetAction(
      buttonLabel = "Xem thống kê chi tiết & Xóa cache",
      icon = Icons.Rounded.BarChart,
      testTag = "usage_stats_open_sheet_button",
      onClick = { showSheet = true },
    )
  }

  if (showSheet) {
    UsageStatsBottomSheet(usageEvents, usageStats, { showSheet = false }, onClearUsageStats)
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UsageStatsBottomSheet(
  usageEvents: List<UsageEventRecord>,
  usageStats: UsageStatSnapshot,
  onDismiss: () -> Unit,
  onClearUsageStats: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
    Column(
      modifier = Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 20.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Thống kê sử dụng & Cache", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = "Đóng") }
      }
      TokenAndCacheStatsBlock(usageEvents = usageEvents, usageStats = usageStats)
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
      Text("Tổng lượt gọi công cụ: ${usageStats.toolCallsTotal}", style = MaterialTheme.typography.bodySmall)
      Text(
        "Tìm kiếm web: ${usageStats.webSearchCalls} · Web cache hit: ${usageStats.webSearchCacheHits} (${usageStats.cacheHitRatePercent}%)",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text("Tự chuyển nhà cung cấp (fallback): ${usageStats.fallbackSwitches} lần", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      if (usageStats.toolBreakdown.isNotEmpty()) {
        val topTools = usageStats.toolBreakdown.entries.sortedByDescending { it.value }.take(4).joinToString(" · ") { "${it.key}: ${it.value}" }
        Text("Phổ biến: $topTools", style = MaterialTheme.typography.labelSmall, color = MailAiPalette.MintBadge)
      }
      Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
        TextButton(onClick = onClearUsageStats) {
          Text("Đặt lại thống kê & Xóa cache", color = MaterialTheme.colorScheme.error)
        }
      }
    }
  }
}

private enum class CacheStatsRange(val label: String, val days: Long?) {
  DAY("Hôm nay", 1),
  WEEK("7 ngày", 7),
  MONTH("30 ngày", 30),
  ALL("Tất cả", null),
}

private fun formatStatsTokens(tokens: Long): String {
  val safe = tokens.coerceAtLeast(0L)
  return when {
    safe >= 1_000_000L -> String.format(Locale.US, "%.1fM", safe / 1_000_000.0)
    safe >= 1_000L -> String.format(Locale.US, "%.1fk", safe / 1_000.0)
    else -> safe.toString()
  }
}

@Composable
private fun TokenAndCacheStatsBlock(
  usageEvents: List<UsageEventRecord>,
  usageStats: UsageStatSnapshot,
) {
  var selectedRange by remember { mutableStateOf(CacheStatsRange.WEEK) }
  val filtered = remember(usageEvents, selectedRange) {
    val days = selectedRange.days ?: return@remember usageEvents
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(zone).toLocalDate()
    val sinceMs = today.minusDays(days - 1).atStartOfDay(zone).toInstant().toEpochMilli()
    usageEvents.filter { it.createdAtMs >= sinceMs }
  }
  val reportedRows = remember(filtered) {
    filtered.filter { it.cacheReported && it.inputTokens > 0L && it.cachedTokens in 0L..it.inputTokens }
  }
  val totalInput = filtered.sumOf { it.inputTokens }
  val totalOutput = filtered.sumOf { it.outputTokens }
  val totalCached = reportedRows.sumOf { it.cachedTokens }
  val totalCacheWrite = reportedRows.sumOf { it.cacheWriteTokens }
  val reportedInput = reportedRows.sumOf { it.inputTokens }
  val freshInput = (totalInput - totalCached - totalCacheWrite).coerceAtLeast(0L)
  val hitRate = if (reportedInput > 0L) (totalCached * 100.0 / reportedInput) else null
  val sessionCount = filtered.map { it.conversationId }.distinct().size
  val rateColor = when {
    hitRate == null -> MaterialTheme.colorScheme.onSurfaceVariant
    hitRate >= 60.0 -> MailAiPalette.SuccessMint
    hitRate > 0.0 -> MailAiPalette.WarningAmber
    else -> MaterialTheme.colorScheme.error
  }

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("Thống kê Token & Cache Hit", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
      CacheStatsRange.entries.forEach { range ->
        FilterChip(selected = selectedRange == range, onClick = { selectedRange = range }, label = { Text(range.label, style = MaterialTheme.typography.labelSmall) })
      }
    }

    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth()) {
      Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
          Column {
            Text("Tổng token", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(formatStatsTokens(totalInput + totalOutput), style = MaterialTheme.typography.headlineSmall.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurface)
          }
          Column(horizontalAlignment = Alignment.End) {
            Text("Cache hit TB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(hitRate?.let { String.format(Locale.US, "%.1f%%", it) } ?: "–", style = MaterialTheme.typography.headlineSmall.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.SemiBold), color = rateColor)
          }
        }
        Text("${filtered.size} vòng gọi · $sessionCount hội thoại · Web cache hits: ${usageStats.webSearchCacheHits}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      StatsMiniTile("Input mới", formatStatsTokens(freshInput), Modifier.weight(1f))
      StatsMiniTile("Cached (đọc)", formatStatsTokens(totalCached), Modifier.weight(1f), valueColor = rateColor)
      StatsMiniTile("Output", formatStatsTokens(totalOutput), Modifier.weight(1f))
    }

    val byModel = remember(filtered) {
      filtered.groupBy { it.model.ifBlank { it.providerName } }
        .map { (model, list) -> Triple(model, list.sumOf { it.inputTokens + it.outputTokens }, list.size) }
        .sortedByDescending { it.second }
        .take(4)
    }
    if (byModel.isNotEmpty()) {
      val maxTokens = byModel.maxOf { it.second }.coerceAtLeast(1L)
      Spacer(Modifier.height(2.dp))
      Text("Theo model", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      byModel.forEach { (model, tokens, reqCount) ->
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
          Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(model.substringAfterLast('/').substringBefore(':'), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("${formatStatsTokens(tokens)} · $reqCount vòng", style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily), color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          LinearProgressIndicator(
            progress = { tokens.toFloat() / maxTokens },
            modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
          )
        }
      }
    } else {
      Text("Chưa có dữ liệu token trong khoảng thời gian này. Hãy trò chuyện với MailAI để bắt đầu đo.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

@Composable
private fun StatsMiniTile(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
  valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
  Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier) {
    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
      Text(value, style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.SemiBold), color = valueColor, maxLines = 1)
    }
  }
}
