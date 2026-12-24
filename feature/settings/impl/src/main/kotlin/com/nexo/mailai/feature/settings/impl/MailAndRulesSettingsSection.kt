package com.nexo.mailai.feature.settings.impl

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.MonoFontFamily
import com.nexo.mailai.core.model.AppPreferences
import com.nexo.mailai.core.model.EmailTemplate
import com.nexo.mailai.core.model.LocalRule
import com.nexo.mailai.core.model.LocalRuleAction
import com.nexo.mailai.core.model.UsageEventRecord
import com.nexo.mailai.core.model.UsageStatSnapshot
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * Settings cards for:
 * - 1.1 Background sync & smart notifications + VIP senders
 * - 1.5 Email templates CRUD
 * - 1.6 Local filter rules CRUD
 * - 2.7 Auto-fallback to Kilo & Usage statistics
 * - 4.8 / 5.5 Per-account email signature
 * - 7.7 Global Custom Instructions
 */
@Composable
fun MailAndRulesSettingsCards(
  prefs: AppPreferences,
  activeAccountEmail: String?,
  templates: List<EmailTemplate>,
  rules: List<LocalRule>,
  usageStats: UsageStatSnapshot,
  usageEvents: List<UsageEventRecord> = emptyList(),
  accountSignature: String,
  onSaveSyncSettings: (enabled: Boolean, intervalMinutes: Int, wifiOnly: Boolean, notifyNewMail: Boolean, notifyImportantOnly: Boolean) -> Unit,
  onSaveVipSenders: (Set<String>) -> Unit,
  onSaveAutoFallback: (Boolean) -> Unit,
  onSaveShowCacheBadge: (Boolean) -> Unit = {},
  onSaveDeferTools: (Boolean) -> Unit = {},
  onSaveAutoCompactTokens: (Int) -> Unit = {},
  onClearUsageStats: () -> Unit,
  onSaveSignature: (String) -> Unit,
  onSaveCustomInstructions: (aboutMe: String, responseStyle: String) -> Unit,
  onUpsertTemplate: (name: String, body: String, shortcut: String) -> Unit,
  onDeleteTemplate: (String) -> Unit,
  onUpsertRule: (name: String, fromContains: String, subjectContains: String, action: LocalRuleAction, labelId: String?) -> Unit,
  onToggleRule: (String, Boolean) -> Unit,
  onDeleteRule: (String) -> Unit,
) {
  var showTemplateDialog by remember { mutableStateOf(false) }
  var showRuleDialog by remember { mutableStateOf(false) }
  var vipInput by remember(prefs.vipSenders) { mutableStateOf(prefs.vipSenders.joinToString(", ")) }
  var sigInput by remember(accountSignature) { mutableStateOf(accountSignature) }
  var aboutMeInput by remember(prefs.customAboutMe) { mutableStateOf(prefs.customAboutMe) }
  var styleInput by remember(prefs.customResponseStyle) { mutableStateOf(prefs.customResponseStyle) }

  // 1.1 Sync & Notifications
  SettingsCardShell("Đồng bộ nền & Thông báo") {
    SwitchRow("Tự động đồng bộ email nền", prefs.syncEnabled) { en ->
      onSaveSyncSettings(en, prefs.syncIntervalMinutes, prefs.syncWifiOnly, prefs.notifyNewMail, prefs.notifyImportantOnly)
    }
    if (prefs.syncEnabled) {
      Text("Chu kỳ đồng bộ", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        listOf(15 to "15 phút", 30 to "30 phút", 60 to "1 giờ", 180 to "3 giờ").forEach { (mins, label) ->
          FilterChip(
            selected = prefs.syncIntervalMinutes == mins,
            onClick = { onSaveSyncSettings(true, mins, prefs.syncWifiOnly, prefs.notifyNewMail, prefs.notifyImportantOnly) },
            label = { Text(label) },
          )
        }
      }
      SwitchRow("Chỉ đồng bộ khi có Wi-Fi", prefs.syncWifiOnly) { wifi ->
        onSaveSyncSettings(true, prefs.syncIntervalMinutes, wifi, prefs.notifyNewMail, prefs.notifyImportantOnly)
      }
    }
    SwitchRow("Thông báo email mới (bỏ qua Quảng cáo)", prefs.notifyNewMail) { notify ->
      onSaveSyncSettings(prefs.syncEnabled, prefs.syncIntervalMinutes, prefs.syncWifiOnly, notify, prefs.notifyImportantOnly)
    }
    if (prefs.notifyNewMail) {
      SwitchRow("Chỉ báo thư quan trọng hoặc VIP", prefs.notifyImportantOnly) { imp ->
        onSaveSyncSettings(prefs.syncEnabled, prefs.syncIntervalMinutes, prefs.syncWifiOnly, true, imp)
      }
      OutlinedTextField(
        value = vipInput,
        onValueChange = { vipInput = it },
        label = { Text("Người gửi VIP (phân cách dấu phẩy)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
      )
      TextButton(onClick = {
        onSaveVipSenders(vipInput.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet())
      }) { Text("Lưu danh sách VIP") }
    }
  }

  // 2.7 Auto-fallback & Usage stats
  SettingsCardShell("Dự phòng AI & Thống kê sử dụng") {
    SwitchRow("Tự chuyển sang Kilo Free khi Gemini quá tải", prefs.autoFallbackToKilo) { onSaveAutoFallback(it) }
    SwitchRow("Tải công cụ theo yêu cầu (tiết kiệm token)", prefs.deferTools) { onSaveDeferTools(it) }
    SwitchRow("Hiện huy hiệu cache hit & token trong Chat", prefs.showCacheBadge) { onSaveShowCacheBadge(it) }
    Text("Ngưỡng nén lịch sử tự động", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
      listOf(0 to "Tự động", 16_000 to "16k", 32_000 to "32k", 64_000 to "64k").forEach { (tok, label) ->
        FilterChip(
          selected = prefs.autoCompactTokens == tok,
          onClick = { onSaveAutoCompactTokens(tok) },
          label = { Text(label) },
        )
      }
    }
    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
    TokenAndCacheStatsBlock(
      usageEvents = usageEvents,
      usageStats = usageStats,
    )
    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Text("Tổng lượt gọi công cụ: ${usageStats.toolCallsTotal}", style = MaterialTheme.typography.bodySmall)
    Text(
      "Tìm kiếm web: ${usageStats.webSearchCalls} · Web cache hit: ${usageStats.webSearchCacheHits} (${usageStats.cacheHitRatePercent}%)",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      "Tự chuyển nhà cung cấp (fallback): ${usageStats.fallbackSwitches} lần",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (usageStats.toolBreakdown.isNotEmpty()) {
      Spacer(Modifier.height(4.dp))
      val topTools = usageStats.toolBreakdown.entries.sortedByDescending { it.value }.take(4)
        .joinToString(" · ") { "${it.key}: ${it.value}" }
      Text("Phổ biến: $topTools", style = MaterialTheme.typography.labelSmall, color = MailAiPalette.MintBadge)
    }
    TextButton(onClick = onClearUsageStats) { Text("Đặt lại thống kê") }
  }

  // 7.7 Custom Instructions
  SettingsCardShell("Hướng dẫn cá nhân hóa AI") {
    Text(
      "Áp dụng toàn cục cho trợ lý (ưu tiên thấp hơn quy tắc bảo mật dữ liệu email).",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
    OutlinedTextField(
      value = aboutMeInput,
      onValueChange = { aboutMeInput = it },
      label = { Text("Thông tin về bạn (vai trò, công việc…)") },
      maxLines = 3,
      modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(6.dp))
    OutlinedTextField(
      value = styleInput,
      onValueChange = { styleInput = it },
      label = { Text("Phong cách trả lời mong muốn") },
      maxLines = 3,
      modifier = Modifier.fillMaxWidth(),
    )
    TextButton(onClick = { onSaveCustomInstructions(aboutMeInput, styleInput) }) {
      Text("Lưu hướng dẫn")
    }
  }

  // 4.8 / 5.5 Per-account Signature
  if (activeAccountEmail != null) {
    SettingsCardShell("Chữ ký email ($activeAccountEmail)") {
      OutlinedTextField(
        value = sigInput,
        onValueChange = { sigInput = it },
        placeholder = { Text("Ví dụ:\nTrân trọng,\nNguyễn Văn A") },
        minLines = 2,
        maxLines = 4,
        modifier = Modifier.fillMaxWidth(),
      )
      TextButton(onClick = { onSaveSignature(sigInput) }) { Text("Lưu chữ ký") }
    }
  }

  // 1.5 Email Templates
  SettingsCardShell("Mẫu email nhanh (${templates.size})") {
    if (templates.isEmpty()) {
      Text("Chưa có mẫu riêng. Bạn có thể tạo mẫu để chèn nhanh khi trả lời hoặc soạn thư.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
      templates.forEach { t ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
          Column(modifier = Modifier.weight(1f)) {
            Text(t.name, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
            Text(t.body.take(70), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          IconButton(onClick = { onDeleteTemplate(t.id) }) {
            Icon(Icons.Filled.DeleteOutline, contentDescription = "Xóa mẫu", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
          }
        }
      }
    }
    OutlinedButton(onClick = { showTemplateDialog = true }, modifier = Modifier.padding(top = 6.dp)) {
      Icon(Icons.Filled.Add, null, modifier = Modifier.size(16.dp))
      Spacer(Modifier.width(6.dp))
      Text("Thêm mẫu email")
    }
  }

  // 1.6 Local Filter Rules
  SettingsCardShell("Quy tắc lọc thư tự động (${rules.size})") {
    if (rules.isEmpty()) {
      Text("Chưa có quy tắc nào. Quy tắc chạy cục bộ ngay sau mỗi lần đồng bộ hộp thư.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
      rules.forEach { r ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
          Column(modifier = Modifier.weight(1f)) {
            Text(r.name, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
            val cond = listOfNotNull(
              r.fromContains.takeIf { it.isNotBlank() }?.let { "Từ: $it" },
              r.subjectContains.takeIf { it.isNotBlank() }?.let { "Tiêu đề: $it" },
            ).joinToString(" · ")
            Text("$cond → ${r.action.labelVi}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          Switch(checked = r.enabled, onCheckedChange = { onToggleRule(r.id, it) })
          IconButton(onClick = { onDeleteRule(r.id) }) {
            Icon(Icons.Filled.DeleteOutline, contentDescription = "Xóa quy tắc", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
          }
        }
      }
    }
    OutlinedButton(onClick = { showRuleDialog = true }, modifier = Modifier.padding(top = 6.dp)) {
      Icon(Icons.Filled.Add, null, modifier = Modifier.size(16.dp))
      Spacer(Modifier.width(6.dp))
      Text("Thêm quy tắc lọc")
    }
  }

  if (showTemplateDialog) {
    var name by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var shortcut by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { showTemplateDialog = false },
      title = { Text("Thêm mẫu email") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Tên mẫu") }, singleLine = true)
          OutlinedTextField(value = shortcut, onValueChange = { shortcut = it }, label = { Text("Phím tắt (tùy chọn)") }, singleLine = true)
          OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Nội dung mẫu") }, minLines = 3)
        }
      },
      confirmButton = {
        TextButton(onClick = {
          if (name.isNotBlank() && body.isNotBlank()) onUpsertTemplate(name, body, shortcut)
          showTemplateDialog = false
        }) { Text("Lưu") }
      },
      dismissButton = { TextButton(onClick = { showTemplateDialog = false }) { Text("Hủy") } },
    )
  }

  if (showRuleDialog) {
    var name by remember { mutableStateOf("") }
    var fromCond by remember { mutableStateOf("") }
    var subjCond by remember { mutableStateOf("") }
    var labelId by remember { mutableStateOf("") }
    var action by remember { mutableStateOf(LocalRuleAction.MARK_READ) }
    AlertDialog(
      onDismissRequest = { showRuleDialog = false },
      title = { Text("Thêm quy tắc lọc") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Tên quy tắc") }, singleLine = true)
          OutlinedTextField(value = fromCond, onValueChange = { fromCond = it }, label = { Text("Người gửi chứa") }, singleLine = true)
          OutlinedTextField(value = subjCond, onValueChange = { subjCond = it }, label = { Text("Tiêu đề chứa") }, singleLine = true)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            LocalRuleAction.entries.forEach { act ->
              FilterChip(selected = action == act, onClick = { action = act }, label = { Text(act.labelVi, style = MaterialTheme.typography.labelSmall) })
            }
          }
          if (action == LocalRuleAction.APPLY_LABEL) {
            OutlinedTextField(value = labelId, onValueChange = { labelId = it }, label = { Text("ID nhãn Gmail") }, singleLine = true)
          }
        }
      },
      confirmButton = {
        TextButton(onClick = {
          if (name.isNotBlank() && (fromCond.isNotBlank() || subjCond.isNotBlank())) {
            onUpsertRule(name, fromCond, subjCond, action, labelId.takeIf { it.isNotBlank() })
          }
          showRuleDialog = false
        }) { Text("Tạo") }
      },
      dismissButton = { TextButton(onClick = { showRuleDialog = false }) { Text("Hủy") } },
    )
  }
}

@Composable
private fun SettingsCardShell(title: String, content: @Composable () -> Unit) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(18.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Text(title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.height(8.dp))
      content()
    }
  }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
    Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    Switch(checked = checked, onCheckedChange = onCheckedChange)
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
        FilterChip(
          selected = selectedRange == range,
          onClick = { selectedRange = range },
          label = { Text(range.label, style = MaterialTheme.typography.labelSmall) },
        )
      }
    }

    Surface(
      shape = RoundedCornerShape(14.dp),
      color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
          Column {
            Text("Tổng token", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
              text = formatStatsTokens(totalInput + totalOutput),
              style = MaterialTheme.typography.headlineSmall.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.SemiBold),
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
          Column(horizontalAlignment = Alignment.End) {
            Text("Cache hit TB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
              text = hitRate?.let { String.format(Locale.US, "%.1f%%", it) } ?: "–",
              style = MaterialTheme.typography.headlineSmall.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.SemiBold),
              color = rateColor,
            )
          }
        }
        Text(
          text = "${filtered.size} vòng gọi · $sessionCount hội thoại · Web cache hits: ${usageStats.webSearchCacheHits}",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      StatsMiniTile("Input mới", formatStatsTokens(freshInput), Modifier.weight(1f))
      StatsMiniTile("Cached (đọc)", formatStatsTokens(totalCached), Modifier.weight(1f), valueColor = rateColor)
      StatsMiniTile("Output", formatStatsTokens(totalOutput), Modifier.weight(1f))
    }

    val byModel = remember(filtered) {
      filtered.groupBy { it.model.ifBlank { it.providerName } }
        .map { (model, list) ->
          Triple(
            model,
            list.sumOf { it.inputTokens + it.outputTokens },
            list.size,
          )
        }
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
            Text(
              text = model.substringAfterLast('/').substringBefore(':'),
              style = MaterialTheme.typography.labelSmall,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            Text(
              text = "${formatStatsTokens(tokens)} · $reqCount vòng",
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          LinearProgressIndicator(
            progress = { tokens.toFloat() / maxTokens },
            modifier = Modifier
              .fillMaxWidth()
              .height(4.dp)
              .clip(CircleShape),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
          )
        }
      }
    } else {
      Text(
        text = "Chưa có dữ liệu token trong khoảng thời gian này. Hãy trò chuyện với MailAI để bắt đầu đo.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun StatsMiniTile(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
  valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = modifier,
  ) {
    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
      Text(
        text = value,
        style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.SemiBold),
        color = valueColor,
        maxLines = 1,
      )
    }
  }
}
