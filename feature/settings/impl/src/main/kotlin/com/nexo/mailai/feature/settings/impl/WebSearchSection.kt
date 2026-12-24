package com.nexo.mailai.feature.settings.impl

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SearchKeyCheckResult
import com.nexo.mailai.core.model.SearchKeyPool
import com.nexo.mailai.core.model.WebSearchProviderInfo

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WebSearchSettingsCard(
  searchDepth: SearchDepth,
  disabledProviders: Set<String>,
  providers: List<WebSearchProviderInfo>,
  keyPools: Map<String, SearchKeyPool>,
  keyCheck: Pair<String, SearchKeyCheckResult>?,
  isTestingKey: Boolean,
  onSelectDepth: (SearchDepth) -> Unit,
  onToggleProvider: (String, Boolean) -> Unit,
  onSaveKey: (providerId: String, label: String, key: String, testFirst: Boolean) -> Unit,
  onTestKey: (providerId: String, key: String) -> Unit,
  onClearCheck: () -> Unit,
  onToggleKeyEntry: (providerId: String, keyId: String, enabled: Boolean) -> Unit,
  onDeleteKeyEntry: (providerId: String, keyId: String) -> Unit,
  onNotify: (String) -> Unit,
) {
  var editingProvider by remember { mutableStateOf<WebSearchProviderInfo?>(null) }
  var showAllProviders by remember { mutableStateOf(false) }

  val keylessEnabled = "keyless" !in disabledProviders
  val readyApiCount = remember(providers) { providers.count { it.isReady } }

  Surface(
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(18.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Icon(
          imageVector = Icons.Outlined.Language,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
          text = "Tìm kiếm Internet & Trình duyệt nền",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.weight(1f),
        )
      }

      Text(
        text = "Mức độ: ${searchDepth.labelVi} · $readyApiCount API sẵn sàng · ${if (keylessEnabled) "Công cụ công khai bật" else "Công cụ công khai tắt"}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        SearchDepth.entries.forEach { depth ->
          FilterChip(
            selected = searchDepth == depth,
            onClick = { onSelectDepth(depth) },
            label = { Text(depth.labelVi, style = MaterialTheme.typography.labelSmall) },
            modifier = Modifier.testTag("search_depth_${depth.name.lowercase()}"),
          )
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Tìm kiếm công khai không cần key", style = MaterialTheme.typography.bodyMedium)
          Text(
            text = "DuckDuckGo · Bing · Brave · Google (miễn phí, tự fallback WebView khi gặp JS).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = keylessEnabled,
          onCheckedChange = { onToggleProvider("keyless", it) },
          modifier = Modifier.testTag("search_keyless_switch"),
        )
      }

      val visibleProviders = remember(providers, showAllProviders) {
        if (showAllProviders) providers else providers.take(4)
      }

      if (visibleProviders.isNotEmpty()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(
          text = "API tìm kiếm nâng cao (tùy chọn, xoay vòng nhiều key)",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      visibleProviders.forEach { info ->
        val pool = keyPools[info.id] ?: SearchKeyPool()
        val statusLabel = when {
          info.activeKeyCount > 0 && info.enabled -> "Sẵn sàng (${info.activeKeyCount} key)"
          info.sharedKey != null && info.enabled -> "Sẵn sàng (dùng chung key ${info.sharedKey})"
          !info.enabled -> "Đang tắt"
          else -> "Chưa có key · ${info.kind.labelVi}"
        }
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "${info.name} · ${info.kind.labelVi}",
                  style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                )
                Text(
                  text = statusLabel,
                  style = MaterialTheme.typography.labelSmall,
                  color = if (info.isReady) MailAiPalette.MintBadge else MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Switch(
                checked = info.enabled,
                onCheckedChange = { onToggleProvider(info.id, it) },
                modifier = Modifier.testTag("search_provider_switch_${info.id}"),
              )
            }
            Text(
              text = info.strength,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
              TextButton(
                onClick = {
                  onClearCheck()
                  editingProvider = info
                },
                modifier = Modifier.testTag("search_provider_keys_${info.id}"),
              ) {
                Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (pool.entries.isEmpty()) "Thêm key" else "Quản lý key (${pool.entries.size})")
              }
            }
          }
        }
      }

      if (providers.size > 4) {
        TextButton(
          onClick = { showAllProviders = !showAllProviders },
          modifier = Modifier.testTag("search_toggle_all_providers"),
        ) {
          Text(if (showAllProviders) "Thu gọn danh sách API" else "Xem tất cả ${providers.size} nguồn API")
        }
      }
    }
  }

  editingProvider?.let { target ->
    val livePool = keyPools[target.id] ?: SearchKeyPool()
    val liveCheck = keyCheck?.takeIf { it.first == target.id }?.second
    SearchKeyManagerDialog(
      info = target,
      pool = livePool,
      checkResult = liveCheck,
      isTesting = isTestingKey,
      onDismiss = {
        onClearCheck()
        editingProvider = null
      },
      onTest = { key -> onTestKey(target.id, key) },
      onSave = { label, key, testFirst -> onSaveKey(target.id, label, key, testFirst) },
      onToggleEntry = { keyId, enabled -> onToggleKeyEntry(target.id, keyId, enabled) },
      onDeleteEntry = { keyId -> onDeleteKeyEntry(target.id, keyId) },
      onOpenLinkError = onNotify,
    )
  }
}

@Composable
private fun SearchKeyManagerDialog(
  info: WebSearchProviderInfo,
  pool: SearchKeyPool,
  checkResult: SearchKeyCheckResult?,
  isTesting: Boolean,
  onDismiss: () -> Unit,
  onTest: (String) -> Unit,
  onSave: (label: String, key: String, testFirst: Boolean) -> Unit,
  onToggleEntry: (keyId: String, enabled: Boolean) -> Unit,
  onDeleteEntry: (keyId: String) -> Unit,
  onOpenLinkError: (String) -> Unit,
) {
  val context = LocalContext.current
  var labelInput by remember(info.id) { mutableStateOf("") }
  var keyInput by remember(info.id) { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("API key — ${info.name}") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = info.strength,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
          onClick = {
            runCatching {
              context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(info.keyUrl)).addCategory(Intent.CATEGORY_BROWSABLE),
              )
            }.onFailure { onOpenLinkError("Không mở được trình duyệt.") }
          },
        ) {
          Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Lấy API key tại ${Uri.parse(info.keyUrl).host ?: info.name}")
        }

        if (pool.entries.isNotEmpty()) {
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          pool.entries.forEach { entry ->
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = entry.label.ifBlank { "Key" },
                  style = MaterialTheme.typography.labelMedium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = if (entry.key == "public") "public (dùng chung)" else "••••${entry.key.takeLast(4)}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Switch(
                checked = entry.enabled,
                onCheckedChange = { onToggleEntry(entry.id, it) },
              )
              IconButton(onClick = { onDeleteEntry(entry.id) }) {
                Icon(
                  imageVector = Icons.Filled.DeleteOutline,
                  contentDescription = "Xóa API key ${entry.label}",
                  tint = MaterialTheme.colorScheme.error,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        OutlinedTextField(
          value = labelInput,
          onValueChange = { labelInput = it },
          label = { Text("Tên gợi nhớ (tùy chọn)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = keyInput,
          onValueChange = { keyInput = it },
          label = { Text("API Key (${info.name})") },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("search_key_input_${info.id}"),
        )
        if (isTesting) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
            Text("Đang kiểm tra key…", style = MaterialTheme.typography.bodySmall)
          }
        }
        checkResult?.let { res ->
          Text(
            text = res.message,
            style = MaterialTheme.typography.bodySmall,
            color = if (res.ok) MailAiPalette.MintBadge else MaterialTheme.colorScheme.error,
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedButton(
            enabled = keyInput.isNotBlank() && !isTesting,
            onClick = { onTest(keyInput) },
            modifier = Modifier.weight(1f),
          ) { Text("Kiểm tra") }
          Button(
            enabled = keyInput.isNotBlank() && !isTesting,
            onClick = {
              onSave(labelInput, keyInput, true)
              keyInput = ""
              labelInput = ""
            },
            modifier = Modifier
              .weight(1f)
              .testTag("search_key_save_${info.id}"),
          ) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Kiểm tra & Lưu")
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) { Text("Đóng") }
    },
  )
}
