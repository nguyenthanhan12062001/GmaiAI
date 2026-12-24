package com.nexo.mailai.feature.settings.impl

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import com.nexo.mailai.core.model.AppPreferences
import com.nexo.mailai.core.model.EmailTemplate
import com.nexo.mailai.core.model.LocalRule
import com.nexo.mailai.core.model.LocalRuleAction
import com.nexo.mailai.core.model.UsageEventRecord
import com.nexo.mailai.core.model.UsageStatSnapshot
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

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

  SettingsItemBlock(
    highlighted = highlighted,
    title = "Đồng bộ nền & Thông báo",
  ) {
    SettingsSwitchRow(
      label = "Tự động đồng bộ email nền",
      checked = prefs.syncEnabled,
      onCheckedChange = { en ->
        onSaveSyncSettings(en, prefs.syncIntervalMinutes, prefs.syncWifiOnly, prefs.notifyNewMail, prefs.notifyImportantOnly)
      },
    )
    if (prefs.syncEnabled) {
      Text(
        text = "Chu kỳ đồng bộ",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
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
      Text(
        text = "Giờ buổi sáng",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        listOf(7, 8, 9, 10).forEach { h ->
          FilterChip(
            selected = prefs.dailyBriefingMorningHour == h,
            onClick = { onSaveDailyBriefing(true, h, prefs.dailyBriefingEveningHour) },
            label = { Text("${h}:00") },
          )
        }
      }
      Text(
        text = "Giờ buổi tối",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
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
  SettingsItemBlock(
    highlighted = highlighted,
    title = "Chữ ký email",
    subtitle = activeAccountEmail,
  ) {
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

/** Email Templates summary card + ModalBottomSheet inside Group 4. */
@Composable
internal fun TemplatesSummaryBlock(
  templates: List<EmailTemplate>,
  highlighted: Boolean,
  onUpsertTemplate: (name: String, body: String, shortcut: String) -> Unit,
  onDeleteTemplate: (String) -> Unit,
) {
  var showSheet by remember { mutableStateOf(false) }

  SettingsItemBlock(
    highlighted = highlighted,
    title = "Mẫu email nhanh",
    subtitle = if (templates.isEmpty()) "Chưa có mẫu riêng" else "${templates.size} mẫu sẵn sàng chèn nhanh khi soạn thư",
  ) {
    if (templates.isNotEmpty()) {
      templates.take(2).forEach { tpl ->
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
          ) {
            Text(
              text = tpl.name,
              style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            if (tpl.shortcut.isNotBlank()) {
              Spacer(Modifier.width(8.dp))
              Text(
                text = "/${tpl.shortcut}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                color = MaterialTheme.colorScheme.primary,
              )
            }
          }
        }
      }
    }
    SettingsSummarySheetAction(
      buttonLabel = "Quản lý mẫu email (${templates.size})",
      icon = Icons.Rounded.Description,
      testTag = "templates_open_sheet_button",
      onClick = { showSheet = true },
    )
  }

  if (showSheet) {
    TemplatesManagerBottomSheet(
      templates = templates,
      onDismiss = { showSheet = false },
      onUpsertTemplate = onUpsertTemplate,
      onDeleteTemplate = onDeleteTemplate,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TemplatesManagerBottomSheet(
  templates: List<EmailTemplate>,
  onDismiss: () -> Unit,
  onUpsertTemplate: (name: String, body: String, shortcut: String) -> Unit,
  onDeleteTemplate: (String) -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var showAddDialog by remember { mutableStateOf(false) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 16.dp)
        .padding(bottom = 16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Mẫu email nhanh", style = MaterialTheme.typography.titleLarge)
          Text(
            "${templates.size} mẫu đang lưu cục bộ",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(onClick = onDismiss) {
          Icon(Icons.Rounded.Close, contentDescription = "Đóng")
        }
      }

      OutlinedButton(onClick = { showAddDialog = true }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("Thêm mẫu email mới")
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

      if (templates.isEmpty()) {
        Text(
          text = "Chưa có mẫu riêng. Bạn có thể tạo mẫu để chèn nhanh khi trả lời hoặc soạn thư.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(vertical = 20.dp),
        )
      } else {
        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 380.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(templates, key = { it.id }) { t ->
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = MaterialTheme.colorScheme.surfaceContainer,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
              ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(t.name, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                    if (t.shortcut.isNotBlank()) {
                      Text(
                        text = "/${t.shortcut}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                        color = MaterialTheme.colorScheme.primary,
                      )
                    }
                  }
                  Text(
                    text = t.body.take(100),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                IconButton(onClick = { onDeleteTemplate(t.id) }) {
                  Icon(
                    Icons.Filled.DeleteOutline,
                    contentDescription = "Xóa mẫu",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }
          }
        }
      }
    }
  }

  if (showAddDialog) {
    var name by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var shortcut by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { showAddDialog = false },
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
          showAddDialog = false
        }) { Text("Lưu") }
      },
      dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("Hủy") } },
    )
  }
}

/** Local filter rules summary card + ModalBottomSheet inside Group 4. */
@Composable
internal fun RulesSummaryBlock(
  rules: List<LocalRule>,
  highlighted: Boolean,
  onUpsertRule: (name: String, fromContains: String, subjectContains: String, action: LocalRuleAction, labelId: String?) -> Unit,
  onToggleRule: (String, Boolean) -> Unit,
  onDeleteRule: (String) -> Unit,
) {
  var showSheet by remember { mutableStateOf(false) }
  val enabledCount = remember(rules) { rules.count { it.enabled } }

  SettingsItemBlock(
    highlighted = highlighted,
    title = "Quy tắc lọc cục bộ",
    subtitle = if (rules.isEmpty()) "Chưa có quy tắc nào" else "$enabledCount/${rules.size} quy tắc đang bật · chạy sau mỗi lần đồng bộ",
  ) {
    if (rules.isNotEmpty()) {
      rules.take(2).forEach { r ->
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
          ) {
            Text(
              text = r.name,
              style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
              text = if (r.enabled) r.action.labelVi else "Đang tắt",
              style = MaterialTheme.typography.labelSmall,
              color = if (r.enabled) MailAiPalette.MintBadge else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
    SettingsSummarySheetAction(
      buttonLabel = "Quản lý quy tắc (${rules.size})",
      icon = Icons.Rounded.FilterAlt,
      testTag = "rules_open_sheet_button",
      onClick = { showSheet = true },
    )
  }

  if (showSheet) {
    RulesManagerBottomSheet(
      rules = rules,
      onDismiss = { showSheet = false },
      onUpsertRule = onUpsertRule,
      onToggleRule = onToggleRule,
      onDeleteRule = onDeleteRule,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RulesManagerBottomSheet(
  rules: List<LocalRule>,
  onDismiss: () -> Unit,
  onUpsertRule: (name: String, fromContains: String, subjectContains: String, action: LocalRuleAction, labelId: String?) -> Unit,
  onToggleRule: (String, Boolean) -> Unit,
  onDeleteRule: (String) -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var showAddDialog by remember { mutableStateOf(false) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 16.dp)
        .padding(bottom = 16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Quy tắc lọc thư tự động", style = MaterialTheme.typography.titleLarge)
          Text(
            "${rules.count { it.enabled }}/${rules.size} quy tắc đang bật",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(onClick = onDismiss) {
          Icon(Icons.Rounded.Close, contentDescription = "Đóng")
        }
      }

      OutlinedButton(onClick = { showAddDialog = true }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("Thêm quy tắc lọc mới")
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

      if (rules.isEmpty()) {
        Text(
          text = "Chưa có quy tắc nào. Quy tắc chạy cục bộ ngay sau mỗi lần đồng bộ hộp thư.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(vertical = 20.dp),
        )
      } else {
        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 380.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(rules, key = { it.id }) { r ->
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = MaterialTheme.colorScheme.surfaceContainer,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
              ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Text(r.name, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                  val cond = listOfNotNull(
                    r.fromContains.takeIf { it.isNotBlank() }?.let { "Từ: $it" },
                    r.subjectContains.takeIf { it.isNotBlank() }?.let { "Tiêu đề: $it" },
                  ).joinToString(" · ")
                  Text(
                    text = "$cond → ${r.action.labelVi}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Switch(checked = r.enabled, onCheckedChange = { onToggleRule(r.id, it) })
                IconButton(onClick = { onDeleteRule(r.id) }) {
                  Icon(
                    Icons.Filled.DeleteOutline,
                    contentDescription = "Xóa quy tắc",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }
          }
        }
      }
    }
  }

  if (showAddDialog) {
    var name by remember { mutableStateOf("") }
    var fromCond by remember { mutableStateOf("") }
    var subjCond by remember { mutableStateOf("") }
    var labelId by remember { mutableStateOf("") }
    var action by remember { mutableStateOf(LocalRuleAction.MARK_READ) }
    AlertDialog(
      onDismissRequest = { showAddDialog = false },
      title = { Text("Thêm quy tắc lọc") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Tên quy tắc") }, singleLine = true)
          OutlinedTextField(value = fromCond, onValueChange = { fromCond = it }, label = { Text("Người gửi chứa") }, singleLine = true)
          OutlinedTextField(value = subjCond, onValueChange = { subjCond = it }, label = { Text("Tiêu đề chứa") }, singleLine = true)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            LocalRuleAction.entries.forEach { act ->
              FilterChip(
                selected = action == act,
                onClick = { action = act },
                label = { Text(act.labelVi, style = MaterialTheme.typography.labelSmall) },
              )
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
          showAddDialog = false
        }) { Text("Tạo") }
      },
      dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("Hủy") } },
    )
  }
}

/** Usage Stats summary card + ModalBottomSheet inside Group 5 (Appearance & System). */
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
    UsageStatsBottomSheet(
      usageEvents = usageEvents,
      usageStats = usageStats,
      onDismiss = { showSheet = false },
      onClearUsageStats = onClearUsageStats,
    )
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
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp)
        .padding(bottom = 20.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Thống kê sử dụng & Cache", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss) {
          Icon(Icons.Rounded.Close, contentDescription = "Đóng")
        }
      }
      TokenAndCacheStatsBlock(usageEvents = usageEvents, usageStats = usageStats)
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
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
        val topTools = usageStats.toolBreakdown.entries.sortedByDescending { it.value }.take(4)
          .joinToString(" · ") { "${it.key}: ${it.value}" }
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

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      StatsMiniTile("Input mới", formatStatsTokens(freshInput), Modifier.weight(1f))
      StatsMiniTile("Cached (đọc)", formatStatsTokens(totalCached), Modifier.weight(1f), valueColor = rateColor)
      StatsMiniTile("Output", formatStatsTokens(totalOutput), Modifier.weight(1f))
    }

    val byModel = remember(filtered) {
      filtered.groupBy { it.model.ifBlank { it.providerName } }
        .map { (model, list) ->
          Triple(model, list.sumOf { it.inputTokens + it.outputTokens }, list.size)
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
  valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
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
