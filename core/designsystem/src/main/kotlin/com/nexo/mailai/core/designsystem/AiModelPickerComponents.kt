package com.nexo.mailai.core.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiProviderId

const val KILO_AUTO_FREE_MODEL_ID = "kilo-auto/free"

val GEMINI_UI_MODELS: List<AiModelInfo> = listOf(
  AiModelInfo(
    id = "gemini-4-hydrogen",
    displayName = "Gemini 4 Hydrogen",
    provider = AiProviderId.GEMINI,
    supportsTools = true,
    isFree = true,
    description = "Mặc định · Cân bằng tốc độ và suy luận",
  ),
  AiModelInfo(
    id = "gemini-helium",
    displayName = "Gemini Helium",
    provider = AiProviderId.GEMINI,
    supportsTools = true,
    isFree = true,
    description = "Mới · Nhanh, hỗ trợ Thinking Minimal/Low",
  ),
  AiModelInfo(
    id = "gemini-auto",
    displayName = "Gemini Tự động",
    provider = AiProviderId.GEMINI,
    supportsTools = true,
    isFree = true,
    description = "Tự chọn Flash-Lite cho việc nhanh, Hydrogen cho tác vụ sâu",
  ),
  AiModelInfo(
    id = "gemini-3.5-flash-lite",
    displayName = "Gemini 3.5 Flash-Lite",
    provider = AiProviderId.GEMINI,
    supportsTools = true,
    isFree = true,
    description = "Siêu nhanh · Tự động dự phòng khi quá tải",
  ),
)

/** Single formatter used by both Chat top pill and Settings model button. */
fun formatAiModelLabel(
  provider: AiProviderId,
  kiloModelId: String,
  kiloModels: List<AiModelInfo>,
  maxLength: Int = 28,
  geminiModelId: String = "gemini-4-hydrogen",
): String {
  if (provider != AiProviderId.KILO_FREE) {
    val label = when (geminiModelId) {
      "gemini-helium" -> "Gemini Helium"
      "gemini-auto" -> "Gemini Tự động"
      "gemini-3.5-flash-lite" -> "Gemini 3.5 Flash-Lite"
      else -> "Gemini 4 Hydrogen"
    }
    return label.take(maxLength)
  }
  val matched = kiloModels.firstOrNull { it.id == kiloModelId }?.displayName
  val fallback = kiloModelId.substringAfterLast('/').substringBefore(':').ifBlank { "Kilo Free" }
  return (matched ?: fallback).take(maxLength)
}

fun LazyListScope.geminiModelPickerItems(
  selectedModelId: String,
  onSelectModel: (String) -> Unit,
) {
  val normalizedSelected = if (GEMINI_UI_MODELS.any { it.id == selectedModelId }) selectedModelId else "gemini-4-hydrogen"
  item(key = "gemini_picker_header") {
    Spacer(Modifier.height(4.dp))
    Text(
      text = "Mô hình Gemini (App Check)",
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
  items(GEMINI_UI_MODELS, key = { it.id }) { m ->
    val selected = normalizedSelected == m.id
    Surface(
      shape = RoundedCornerShape(12.dp),
      color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f) else MaterialTheme.colorScheme.surfaceContainerLow,
      border = if (selected) {
        BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
      } else null,
      onClick = { onSelectModel(m.id) },
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              text = m.displayName,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            if (m.id == "gemini-4-hydrogen") {
              AiModelBadge("Mặc định", MaterialTheme.colorScheme.primary)
            } else if (m.id == "gemini-helium") {
              AiModelBadge("Mới · Free", MailAiPalette.SuccessMint)
            }
          }
          Text(
            text = m.description,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        if (selected) {
          Spacer(Modifier.width(8.dp))
          Icon(
            Icons.Outlined.Check,
            contentDescription = "Đang chọn",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
          )
        }
      }
    }
  }
}

/** Shared filter for Kilo Free model search in both Chat and Settings. */
fun filterKiloModels(models: List<AiModelInfo>, query: String): List<AiModelInfo> {
  if (query.isBlank()) return models
  return models.filter {
    it.displayName.contains(query, ignoreCase = true) ||
      it.id.contains(query, ignoreCase = true)
  }
}

@Composable
fun AiModelBadge(text: String, accent: Color, modifier: Modifier = Modifier) {
  Box(
    modifier = modifier
      .clip(RoundedCornerShape(6.dp))
      .background(accent.copy(alpha = 0.14f))
      .padding(horizontal = 6.dp, vertical = 1.dp),
  ) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = accent)
  }
}

@Composable
fun KiloModelBadgesRow(model: AiModelInfo, modifier: Modifier = Modifier) {
  Row(
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically,
    modifier = modifier,
  ) {
    AiModelBadge(
      text = if (model.id == KILO_AUTO_FREE_MODEL_ID) "Auto-router" else "Free",
      accent = MailAiPalette.SuccessMint,
    )
    if (model.supportsTools) {
      AiModelBadge("Tools", MaterialTheme.colorScheme.primary)
    }
    model.contextWindow?.let { ctx ->
      val label = if (ctx >= 1_000_000) "${ctx / 1_000_000}M ctx" else "${ctx / 1_000}k ctx"
      AiModelBadge(label, MaterialTheme.colorScheme.tertiary)
    }
  }
}

@Composable
fun AiProviderSelectorRow(
  activeProvider: AiProviderId,
  onSelectProvider: (AiProviderId) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = modifier.fillMaxWidth()) {
    AiProviderId.entries.forEach { p ->
      val selected = activeProvider == p
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
          MailAiChatShapes.HairlineWidth,
          if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
          else MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha),
        ),
        onClick = { onSelectProvider(p) },
        modifier = Modifier.weight(1f),
      ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = if (p == AiProviderId.GEMINI) "Gemini" else "Kilo Free",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = if (p == AiProviderId.GEMINI) "Mặc định · App Check" else "Miễn phí · Auto-router",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Composable
fun KiloModelRow(
  model: AiModelInfo,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f) else MaterialTheme.colorScheme.surfaceContainerLow,
    border = if (selected) {
      BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
    } else null,
    onClick = onClick,
    modifier = modifier.fillMaxWidth(),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
          text = model.displayName,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        KiloModelBadgesRow(model)
      }
      if (selected) {
        Spacer(Modifier.width(8.dp))
        Icon(
          Icons.Outlined.Check,
          contentDescription = "Đang chọn",
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(18.dp),
        )
      }
    }
  }
}

/** Adds searchable Kilo Free header + ALL model rows into a parent LazyColumn (shared by Chat & Settings). */
fun LazyListScope.kiloModelPickerItems(
  kiloModels: List<AiModelInfo>,
  filteredModels: List<AiModelInfo>,
  selectedModelId: String,
  query: String,
  onQueryChange: (String) -> Unit,
  isLoading: Boolean,
  errorMessage: String?,
  onRefresh: () -> Unit,
  onSelectModel: (String) -> Unit,
) {
  item(key = "kilo_picker_header") {
    Spacer(Modifier.height(4.dp))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
      Text(
        text = "Danh sách model miễn phí (${kiloModels.size})",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(1f),
      )
      if (isLoading) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
      } else {
        IconButton(onClick = onRefresh) {
          Icon(
            Icons.Outlined.Refresh,
            contentDescription = "Tải lại danh sách model",
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
    OutlinedTextField(
      value = query,
      onValueChange = onQueryChange,
      placeholder = { Text("Tìm nemotron, qwen, deepseek, llama…") },
      leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
      trailingIcon = if (query.isNotBlank()) {
        {
          IconButton(onClick = { onQueryChange("") }) {
            Icon(Icons.Outlined.Close, contentDescription = "Xóa", modifier = Modifier.size(16.dp))
          }
        }
      } else null,
      singleLine = true,
      shape = RoundedCornerShape(16.dp),
      modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    )
  }

  items(filteredModels, key = { it.id }) { m ->
    KiloModelRow(
      model = m,
      selected = selectedModelId == m.id,
      onClick = { onSelectModel(m.id) },
    )
  }

  if (filteredModels.isEmpty()) {
    item(key = "kilo_picker_empty") {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
      ) {
        Text(
          text = when {
            isLoading -> "Đang tải danh sách model Kilo Free…"
            !errorMessage.isNullOrBlank() -> "Không tải được model: $errorMessage"
            kiloModels.isEmpty() -> "Chưa tải được danh sách model Kilo."
            else -> "Không tìm thấy model phù hợp."
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!isLoading && kiloModels.isEmpty()) {
          TextButton(onClick = onRefresh) {
            Text("Thử tải lại")
          }
        }
      }
    }
  }
}

/** Shared bottom sheet used in Settings so picking Provider/Model matches Chat exactly. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KiloModelPickerBottomSheet(
  kiloModels: List<AiModelInfo>,
  selectedModelId: String,
  isLoading: Boolean,
  errorMessage: String?,
  onRefresh: () -> Unit,
  onSelectModel: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var query by remember { mutableStateOf("") }
  val filtered = remember(kiloModels, query) { filterKiloModels(kiloModels, query) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
  ) {
    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 560.dp)
        .padding(horizontal = 16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      item(key = "sheet_title") {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
          Text("Chọn model Kilo Free", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
          IconButton(onClick = onDismiss) {
            Icon(Icons.Outlined.Close, contentDescription = "Đóng")
          }
        }
      }
      kiloModelPickerItems(
        kiloModels = kiloModels,
        filteredModels = filtered,
        selectedModelId = selectedModelId,
        query = query,
        onQueryChange = { query = it },
        isLoading = isLoading,
        errorMessage = errorMessage,
        onRefresh = onRefresh,
        onSelectModel = {
          onSelectModel(it)
          onDismiss()
        },
      )
      item(key = "sheet_bottom_space") { Spacer(Modifier.height(24.dp)) }
    }
  }
}
