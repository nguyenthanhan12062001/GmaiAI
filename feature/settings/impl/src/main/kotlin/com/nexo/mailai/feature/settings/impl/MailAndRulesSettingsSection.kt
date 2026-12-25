package com.nexo.mailai.feature.settings.impl

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.model.AppPreferences

/** Custom Instructions block inside Group 2 (AI & Memory). */
@Composable
internal fun CustomInstructionsBlock(
  aboutMe: String,
  responseStyle: String,
  highlighted: Boolean,
  onSaveCustomInstructions: (aboutMe: String, responseStyle: String) -> Unit,
) {
  var aboutMeInput by remember(aboutMe) { mutableStateOf(aboutMe) }
  var styleInput by remember(responseStyle) { mutableStateOf(responseStyle) }

  SettingsItemBlock(
    highlighted = highlighted,
    title = "Hướng dẫn tùy chỉnh AI",
    subtitle = "Áp dụng toàn cục cho trợ lý (ưu tiên thấp hơn quy tắc bảo mật dữ liệu email).",
  ) {
    OutlinedTextField(
      value = aboutMeInput,
      onValueChange = { aboutMeInput = it },
      label = { Text("Thông tin về bạn (vai trò, công việc…)") },
      maxLines = 3,
      modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
      value = styleInput,
      onValueChange = { styleInput = it },
      label = { Text("Phong cách trả lời mong muốn") },
      maxLines = 3,
      modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
      TextButton(onClick = { onSaveCustomInstructions(aboutMeInput, styleInput) }) {
        Text("Lưu hướng dẫn")
      }
    }
  }
}

/** Auto-compact tokens, defer tools, auto-fallback & cache badge block inside Group 2 (AI & Memory). */
@Composable
internal fun AiOptimizationBlock(
  prefs: AppPreferences,
  highlighted: Boolean,
  onSaveAutoFallback: (Boolean) -> Unit,
  onSaveDeferTools: (Boolean) -> Unit,
  onSaveShowCacheBadge: (Boolean) -> Unit,
  onSaveAutoCompactTokens: (Int) -> Unit,
) {
  SettingsItemBlock(
    highlighted = highlighted,
    title = "Tối ưu token & Bộ nhớ đệm (Cache)",
    subtitle = "Kiểm soát ngưỡng nén lịch sử tự động và huy hiệu cache trong Chat.",
  ) {
    SettingsSwitchRow(
      label = "Tự chuyển sang Kilo Free khi Gemini quá tải",
      checked = prefs.autoFallbackToKilo,
      onCheckedChange = onSaveAutoFallback,
    )
    SettingsSwitchRow(
      label = "Tải công cụ theo yêu cầu (tiết kiệm token)",
      checked = prefs.deferTools,
      onCheckedChange = onSaveDeferTools,
    )
    SettingsSwitchRow(
      label = "Hiện huy hiệu cache hit & token trong Chat",
      checked = prefs.showCacheBadge,
      onCheckedChange = onSaveShowCacheBadge,
    )
    Text(
      text = "Ngưỡng nén lịch sử tự động",
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
      listOf(0 to "Tự động", 16_000 to "16k", 32_000 to "32k", 64_000 to "64k").forEach { (tok, label) ->
        FilterChip(
          selected = prefs.autoCompactTokens == tok,
          onClick = { onSaveAutoCompactTokens(tok) },
          label = { Text(label) },
        )
      }
    }
  }
}

/** Background sync, Wi-Fi only & VIP notifications block inside Group 4 (Sync, Notifications & Mail). */
@Composable
internal fun SyncAndNotificationsBlock(
  prefs: AppPreferences,
  highlighted: Boolean,
  onSaveSyncSettings: (enabled: Boolean, intervalMinutes: Int, wifiOnly: Boolean, notifyNewMail: Boolean, notifyImportantOnly: Boolean) -> Unit,
  onSaveVipSenders: (Set<String>) -> Unit,
  onSaveDailyBriefing: (enabled: Boolean, morningHour: Int, eveningHour: Int) -> Unit,
) {
  var vipInput by remember(prefs.vipSenders) { mutableStateOf(prefs.vipSenders.joinToString(", ")) }

  SettingsItemBlock(highlighted = highlighted, title = "Đồng bộ nền & Thông báo") {
    SettingsSwitchRow(
      label = "Tự động đồng bộ email nền",
      checked = prefs.syncEnabled,
      onCheckedChange = { en ->
        onSaveSyncSettings(en, prefs.syncIntervalMinutes, prefs.syncWifiOnly, prefs.notifyNewMail, prefs.notifyImportantOnly)
      },
    )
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
      SettingsSwitchRow(
        label = "Chỉ đồng bộ khi có Wi-Fi",
        checked = prefs.syncWifiOnly,
        onCheckedChange = { wifi ->
          onSaveSyncSettings(true, prefs.syncIntervalMinutes, wifi, prefs.notifyNewMail, prefs.notifyImportantOnly)
        },
      )
    }
    SettingsSwitchRow(
      label = "Thông báo email mới (bỏ qua Quảng cáo)",
      checked = prefs.notifyNewMail,
      onCheckedChange = { notify ->
        onSaveSyncSettings(prefs.syncEnabled, prefs.syncIntervalMinutes, prefs.syncWifiOnly, notify, prefs.notifyImportantOnly)
      },
    )
    if (prefs.notifyNewMail) {
      SettingsSwitchRow(
        label = "Chỉ báo thư quan trọng hoặc VIP",
        checked = prefs.notifyImportantOnly,
        onCheckedChange = { imp ->
          onSaveSyncSettings(prefs.syncEnabled, prefs.syncIntervalMinutes, prefs.syncWifiOnly, true, imp)
        },
      )
      OutlinedTextField(
        value = vipInput,
        onValueChange = { vipInput = it },
        label = { Text("Người gửi VIP (phân cách dấu phẩy)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
      Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
        TextButton(onClick = {
          onSaveVipSenders(vipInput.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet())
        }) { Text("Lưu danh sách VIP") }
      }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    SettingsSwitchRow(
      label = "Bản tin tóm tắt sáng / tối (AI)",
      checked = prefs.dailyBriefingEnabled,
      onCheckedChange = { enabled ->
        onSaveDailyBriefing(enabled, prefs.dailyBriefingMorningHour, prefs.dailyBriefingEveningHour)
      },
    )
    if (prefs.dailyBriefingEnabled) {
      Text("Giờ buổi sáng", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        listOf(7, 8, 9, 10).forEach { h ->
          FilterChip(
            selected = prefs.dailyBriefingMorningHour == h,
            onClick = { onSaveDailyBriefing(true, h, prefs.dailyBriefingEveningHour) },
            label = { Text("${h}:00") },
          )
        }
      }
      Text("Giờ buổi tối", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        listOf(18, 19, 20, 21).forEach { h ->
          FilterChip(
            selected = prefs.dailyBriefingEveningHour == h,
            onClick = { onSaveDailyBriefing(true, prefs.dailyBriefingMorningHour, h) },
            label = { Text("${h}:00") },
          )
        }
      }
      Text(
        text = "Chạy nền tối đa 1 lần sáng & 1 lần tối, chạm thông báo sẽ mở thẳng tab Chat.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/** Per-account email signature block inside Group 4. */
@Composable
internal fun AccountSignatureBlock(
  activeAccountEmail: String,
  accountSignature: String,
  highlighted: Boolean,
  onSaveSignature: (String) -> Unit,
) {
  var sigInput by remember(accountSignature) { mutableStateOf(accountSignature) }
  SettingsItemBlock(highlighted = highlighted, title = "Chữ ký email", subtitle = activeAccountEmail) {
    OutlinedTextField(
      value = sigInput,
      onValueChange = { sigInput = it },
      placeholder = { Text("Ví dụ:\nTrân trọng,\nNguyễn Văn A") },
      minLines = 2,
      maxLines = 4,
      modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
      TextButton(onClick = { onSaveSignature(sigInput) }) { Text("Lưu chữ ký") }
    }
  }
}
