package com.nexo.mailai.feature.settings.impl

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import com.nexo.mailai.core.designsystem.AccountAvatar
import com.nexo.mailai.core.designsystem.AiProviderSelectorRow
import com.nexo.mailai.core.designsystem.GEMINI_UI_MODELS
import com.nexo.mailai.core.designsystem.KiloModelBadgesRow
import com.nexo.mailai.core.designsystem.KiloModelPickerBottomSheet
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.formatAiModelLabel
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.GeminiThinkingMode
import com.nexo.mailai.core.model.MailAccount
import com.nexo.mailai.core.model.SwipeAction
import com.nexo.mailai.feature.settings.api.AppBuildMeta

@Composable
internal fun SettingsAccountsBlock(
  accounts: List<MailAccount>,
  highlighted: Boolean,
  onAddAccount: () -> Unit,
  onClearCache: (String) -> Unit,
  onRemoveAccount: (String) -> Unit,
) {
  SettingsItemBlock(highlighted = highlighted) {
    if (accounts.isEmpty()) {
      Text(
        text = "Chưa đăng nhập Gmail. Trợ lý AI và Tìm kiếm Web đang chạy cục bộ và sẽ tự chuyển sang tài khoản Google khi bạn đăng nhập.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      accounts.forEachIndexed { idx, acc ->
        if (idx > 0) {
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        }
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        ) {
          AccountAvatar(account = acc, size = 38.dp)
          Spacer(Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(acc.displayName, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(acc.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          TextButton(onClick = { onClearCache(acc.accountId) }) { Text("Xóa cache") }
          IconButton(onClick = { onRemoveAccount(acc.accountId) }) {
            Icon(Icons.Filled.DeleteOutline, contentDescription = "Đăng xuất", tint = MaterialTheme.colorScheme.error)
          }
        }
      }
    }
    OutlinedButton(
      onClick = onAddAccount,
      shape = RoundedCornerShape(14.dp),
      modifier = Modifier.fillMaxWidth().testTag("settings_add_account"),
    ) {
      Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(Modifier.width(6.dp))
      Text(if (accounts.isEmpty()) "Đăng nhập tài khoản Google" else "Thêm tài khoản Google")
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsAiProviderBlock(
  state: SettingsUiState,
  highlighted: Boolean,
  onShowKiloPrivacyDialog: () -> Unit,
  onSelectProvider: (AiProviderId) -> Unit,
  onSelectGeminiModel: (String) -> Unit,
  onSelectGeminiThinkingLevel: (GeminiThinkingMode) -> Unit,
  onLoadKiloModels: () -> Unit,
  onSelectKiloModel: (String) -> Unit,
) {
  SettingsItemBlock(
    highlighted = highlighted,
    title = "Nhà cung cấp AI",
    subtitle = if (state.prefs.aiProvider == AiProviderId.GEMINI) {
      "Mặc định · Bảo mật qua App Check · Không cần API key"
    } else {
      "Dự phòng miễn phí · Đồng bộ trực tiếp với màn hình Chat"
    },
  ) {
    AiProviderSelectorRow(
      activeProvider = state.prefs.aiProvider,
      onSelectProvider = { provider ->
        if (provider == AiProviderId.KILO_FREE && !state.prefs.kiloEnabledWithConsent) {
          onShowKiloPrivacyDialog()
        } else {
          onSelectProvider(provider)
        }
      },
    )
    if (state.prefs.aiProvider == AiProviderId.GEMINI) {
      HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
      Text(
        text = "Mô hình Gemini mặc định",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        GEMINI_UI_MODELS.forEach { gm ->
          val selected = state.prefs.geminiModelId == gm.id
          FilterChip(
            selected = selected,
            onClick = { onSelectGeminiModel(gm.id) },
            label = { Text(gm.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            modifier = Modifier.testTag("settings_gemini_${gm.id}"),
          )
        }
      }
      Spacer(Modifier.size(4.dp))
      Text(
        text = "Mức độ suy luận Gemini",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        GeminiThinkingMode.entries.forEach { mode ->
          val selected = state.prefs.geminiThinkingLevel == mode
          FilterChip(
            selected = selected,
            onClick = { onSelectGeminiThinkingLevel(mode) },
            label = { Text(mode.labelVi, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            modifier = Modifier.testTag("settings_gemini_thinking_${mode.name.lowercase()}"),
          )
        }
      }
      Text(
        text = if (state.prefs.geminiModelId == "gemini-4-hydrogen" && state.prefs.geminiThinkingLevel == GeminiThinkingMode.MINIMAL) {
          "Gemini 4 Hydrogen tự dùng mức Thấp để tránh lỗi 400."
        } else {
          state.prefs.geminiThinkingLevel.summaryVi
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else if (state.prefs.aiProvider == AiProviderId.KILO_FREE) {
      var showKiloSheet by remember { mutableStateOf(false) }
      val activeModelInfo = state.kiloModels.firstOrNull { it.id == state.prefs.kiloModelId }
      val activeKiloLabel = formatAiModelLabel(AiProviderId.KILO_FREE, state.prefs.kiloModelId, state.kiloModels, maxLength = 40)
      HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
      Text(
        text = if (state.kiloModels.isNotEmpty()) "Model Kilo Free (${state.kiloModels.size} model)" else "Model Kilo Free",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      OutlinedButton(
        onClick = {
          showKiloSheet = true
          if (state.kiloModels.isEmpty() && !state.isLoadingKiloModels) onLoadKiloModels()
        },
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(activeKiloLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
          if (activeModelInfo != null) {
            KiloModelBadgesRow(activeModelInfo)
          } else if (state.isLoadingKiloModels) {
            Text("Đang tải danh sách model…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
      if (showKiloSheet) {
        KiloModelPickerBottomSheet(
          kiloModels = state.kiloModels,
          selectedModelId = state.prefs.kiloModelId,
          isLoading = state.isLoadingKiloModels,
          errorMessage = state.kiloModelsError,
          onRefresh = onLoadKiloModels,
          onSelectModel = onSelectKiloModel,
          onDismiss = { showKiloSheet = false },
        )
      }
    }
  }
}

@Composable
internal fun SettingsSwipeActionsBlock(
  left: SwipeAction,
  right: SwipeAction,
  highlighted: Boolean,
  onSetSwipeActions: (SwipeAction, SwipeAction) -> Unit,
) {
  SettingsItemBlock(highlighted = highlighted, title = "Thao tác vuốt thư") {
    Text("Vuốt trái: ${left.labelVi}", style = MaterialTheme.typography.labelMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      listOf(SwipeAction.ARCHIVE, SwipeAction.TRASH, SwipeAction.TOGGLE_READ).forEach { act ->
        TextButton(onClick = { onSetSwipeActions(act, right) }) {
          Text(act.labelVi, color = if (left == act) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    }
    Text("Vuốt phải: ${right.labelVi}", style = MaterialTheme.typography.labelMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      listOf(SwipeAction.TOGGLE_READ, SwipeAction.STAR, SwipeAction.ARCHIVE).forEach { act ->
        TextButton(onClick = { onSetSwipeActions(left, act) }) {
          Text(act.labelVi, color = if (right == act) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
  meta: AppBuildMeta,
  onBack: () -> Unit,
) {
  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    topBar = {
      TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        navigationIcon = {
          IconButton(onClick = onBack, modifier = Modifier.testTag("about_back_button")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại")
          }
        },
        title = { Text("About") },
      )
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier.fillMaxSize().padding(innerPadding).padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MailAiPalette.MintBadge)
            Spacer(Modifier.width(8.dp))
            Text(meta.appName, style = MaterialTheme.typography.headlineSmall)
          }
          Text("Phiên bản: ${meta.versionName} (code ${meta.versionCode}) · kênh ${meta.channel.uppercase()}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Text("Package: ${meta.packageName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text("Tác giả", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
          Text("Nguyen Thanh An", style = MaterialTheme.typography.titleMedium)
          Text("thanhann224@gmail.com", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text("Công nghệ & Kiến trúc", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
          Text("• Kotlin + Jetpack Compose + Material 3 (Đa module API/Impl, Hilt, MVI)", style = MaterialTheme.typography.bodySmall)
          Text("• Gmail REST API v1 (OAuth2 gmail.modify, đa tài khoản, Outbox offline)", style = MaterialTheme.typography.bodySmall)
          Text("• Room + DataStore cục bộ · WebView sandboxed · Photo/Document Picker", style = MaterialTheme.typography.bodySmall)
          Text("• Trợ lý AI: Gemini (Firebase AI Logic + App Check) & Kilo Free Gateway", style = MaterialTheme.typography.bodySmall)
        }
      }
    }
  }
}
