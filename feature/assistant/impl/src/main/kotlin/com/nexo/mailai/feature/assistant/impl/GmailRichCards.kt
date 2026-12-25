package com.nexo.mailai.feature.assistant.impl

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.designsystem.AiProviderSelectorRow
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.model.GeminiThinkingMode
import com.nexo.mailai.core.designsystem.SenderAvatar
import com.nexo.mailai.core.designsystem.filterKiloModels
import com.nexo.mailai.core.designsystem.geminiModelPickerItems
import com.nexo.mailai.core.designsystem.kiloModelPickerItems
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.EmailCitation
import com.nexo.mailai.core.model.SearchDepth

/** Compact single-line breathing indicator while waiting for the first streamed token or step. */
@Composable
fun ThinkingSkeletonShimmer(modifier: Modifier = Modifier) {
  val transition = rememberInfiniteTransition(label = "thinking_shimmer")
  val alpha by transition.animateFloat(
    initialValue = 0.35f,
    targetValue = 0.9f,
    animationSpec = infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
    label = "shimmer_alpha",
  )
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = modifier,
  ) {
    Box(
      modifier = Modifier
        .size(7.dp)
        .clip(CircleShape)
        .background(MaterialTheme.colorScheme.primary.copy(alpha = alpha)),
    )
    Text(
      text = "Đang suy nghĩ…",
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = (alpha + 0.1f).coerceAtMost(1f)),
    )
  }
}

/** Compact collapsible reasoning/thinking block for models emitting reasoning_content (e.g., Kilo/Nemotron/DeepSeek/Gemini). */
@Composable
fun ReasoningBlock(
  reasoning: String,
  isStreaming: Boolean,
  hasAnswerContent: Boolean = true,
  modifier: Modifier = Modifier,
) {
  if (reasoning.isBlank()) return
  var expanded by remember { mutableStateOf(false) }
  val livePreview = remember(reasoning, isStreaming, hasAnswerContent, expanded) {
    if (!expanded && isStreaming && !hasAnswerContent) {
      reasoning.trim()
        .lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toList()
        .takeLast(2)
        .joinToString(" · ")
        .takeLast(180)
    } else {
      ""
    }
  }
  Surface(
    shape = MailAiChatShapes.Callout,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
    onClick = { expanded = !expanded },
    modifier = modifier.fillMaxWidth().testTag("reasoning_block"),
  ) {
    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Outlined.Psychology, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(
          text = when {
            isStreaming && !hasAnswerContent -> "Đang suy luận… (${reasoning.length} ký tự)"
            isStreaming -> "Đang suy luận…"
            else -> "Đã suy nghĩ…"
          },
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.weight(1f),
        )
        Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = "Mở rộng hoặc thu gọn suy luận", modifier = Modifier.size(16.dp))
      }
      if (livePreview.isNotBlank()) {
        Text(
          text = livePreview,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.padding(top = 4.dp),
        )
      }
      AnimatedVisibility(visible = expanded) {
        Text(
          text = reasoning.trim(),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 6.dp),
        )
      }
    }
  }
}

/** Compact pill summarizing referenced emails/web sources above an assistant reply. */
@Composable
fun ContextSummaryPill(
  summary: String,
  citationsCount: Int,
  webCount: Int,
  modifier: Modifier = Modifier,
) {
  if (summary.isBlank() && citationsCount == 0 && webCount == 0) return
  val label = summary.ifBlank {
    buildList {
      if (citationsCount > 0) add("$citationsCount thư")
      if (webCount > 0) add("$webCount nguồn web")
    }.joinToString(" · ").let { "Đã tham chiếu $it" }
  }
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
    modifier = modifier,
  ) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
      Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(13.dp))
      Spacer(Modifier.width(5.dp))
      Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/** Rich email thread preview cards reusing SenderAvatar pastel from :core:designsystem. */
@Composable
fun EmailPreviewCardsRow(
  citations: List<EmailCitation>,
  onOpenThread: (String, String) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (citations.isEmpty()) return
  Row(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState()),
  ) {
    citations.forEach { c ->
      val date = formatMailTimestamp(c.timestampMs)
      Surface(
        shape = MailAiChatShapes.RichCard,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
        onClick = { onOpenThread(c.accountId, c.threadId) },
        modifier = Modifier
          .widthIn(min = 210.dp, max = 260.dp)
          .testTag("citation_pill_${c.threadId}"),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
          SenderAvatar(name = c.senderName, colorIndex = c.senderName.hashCode(), size = 34.dp)
          Spacer(Modifier.width(10.dp))
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(
                text = c.senderName.ifBlank { "Người gửi" },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
              )
              if (date.isNotBlank()) {
                Spacer(Modifier.width(6.dp))
                Text(date, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
            Text(
              text = c.subject.ifBlank { "(Không tiêu đề)" },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}

/** Interactive Smart Entity Chips extracted from assistant responses (dates -> reminder, emails -> compose, money -> copy). */
@Composable
fun SmartEntityChipsRow(
  chips: List<SmartEntityChip>,
  onChipClick: (SmartEntityChip) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (chips.isEmpty()) return
  Row(
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    modifier = modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState()),
  ) {
    chips.forEach { chip ->
      val icon = when (chip.kind) {
        EntityChipKind.DATE -> Icons.Outlined.CalendarToday
        EntityChipKind.EMAIL -> Icons.Outlined.MailOutline
        EntityChipKind.AMOUNT -> Icons.Outlined.Payments
      }
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
        onClick = { onChipClick(chip) },
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
          Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(13.dp))
          Spacer(Modifier.width(5.dp))
          Text(chip.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
        }
      }
    }
  }
}

/** Color-coded impact badge for PendingApprovalCard actions. */
@Composable
fun ActionImpactBadge(tier: ActionTier, toolName: String) {
  val (label, color) = when {
    toolName.contains("trash") || toolName.contains("delete") || toolName == "batch_email_action" || toolName == "mail_merge_send" ->
      "Cảnh báo cao" to MaterialTheme.colorScheme.error
    tier == ActionTier.SENSITIVE || toolName == "mail_merge_test" || toolName == "analyze_writing_style" ->
      "Cần xác nhận" to MailAiPalette.WarningAmber
    else ->
      "An toàn" to MailAiPalette.SuccessMint
  }
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = color.copy(alpha = 0.16f),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)) {
      Icon(Icons.Outlined.Shield, contentDescription = null, tint = color, modifier = Modifier.size(12.dp))
      Spacer(Modifier.width(4.dp))
      Text(label, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold), color = color)
    }
  }
}

/** Clean ChatGPT/Claude-style ModalBottomSheet using shared provider & searchable Kilo Free model picker synced with Settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelAndPersonaSheet(
  conversation: ChatConversation?,
  activeProvider: AiProviderId,
  activeKiloModelId: String,
  activeGeminiModelId: String = GEMINI_PRIMARY_MODEL,
  geminiThinkingLevel: GeminiThinkingMode = GeminiThinkingMode.AUTO,
  kiloModels: List<AiModelInfo>,
  isLoadingKiloModels: Boolean,
  kiloModelsError: String?,
  searchDepth: SearchDepth,
  onSelectProvider: (AiProviderId) -> Unit,
  onSelectModel: (String) -> Unit,
  onSelectGeminiThinkingLevel: (GeminiThinkingMode) -> Unit = {},
  onRefreshKiloModels: () -> Unit,
  onSelectPersona: (AiPersona) -> Unit,
  onToggleMemory: (Boolean) -> Unit,
  onSelectSearchDepth: (SearchDepth) -> Unit,
  onDismiss: () -> Unit,
) {
  var modelQuery by remember { mutableStateOf("") }
  val filteredKilo = remember(kiloModels, modelQuery) { filterKiloModels(kiloModels, modelQuery) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
  ) {
    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 580.dp)
        .padding(horizontal = 16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      item {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
          Text("Mô hình & Trợ lý", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
          IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = "Đóng") }
        }
      }

      item {
        Text("Nhà cung cấp", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        AiProviderSelectorRow(
          activeProvider = activeProvider,
          onSelectProvider = onSelectProvider,
          modifier = Modifier.padding(top = 4.dp),
        )
      }

      if (activeProvider == AiProviderId.KILO_FREE) {
        kiloModelPickerItems(
          kiloModels = kiloModels,
          filteredModels = filteredKilo,
          selectedModelId = activeKiloModelId,
          query = modelQuery,
          onQueryChange = { modelQuery = it },
          isLoading = isLoadingKiloModels,
          errorMessage = kiloModelsError,
          onRefresh = onRefreshKiloModels,
          onSelectModel = {
            onSelectModel(it)
            onDismiss()
          },
        )
      } else {
        val currentGeminiModelId = conversation?.modelId?.takeIf { it.startsWith("gemini-") } ?: activeGeminiModelId
        geminiModelPickerItems(
          selectedModelId = currentGeminiModelId,
          onSelectModel = {
            onSelectModel(it)
            onDismiss()
          },
        )
        item(key = "gemini_thinking_level") {
          Spacer(Modifier.height(4.dp))
          Text(
            text = "Mức độ suy luận",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
          ) {
            GeminiThinkingMode.entries.forEach { mode ->
              val selected = geminiThinkingLevel == mode
              Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                onClick = { onSelectGeminiThinkingLevel(mode) },
                modifier = Modifier.testTag("chat_thinking_${mode.name.lowercase()}"),
              ) {
                Text(
                  text = mode.labelVi,
                  style = MaterialTheme.typography.labelSmall,
                  color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
              }
            }
          }
          val hint = if (currentGeminiModelId == GEMINI_PRIMARY_MODEL && geminiThinkingLevel == GeminiThinkingMode.MINIMAL) {
            "Gemini 4 Hydrogen tự dùng mức Thấp để tránh lỗi 400."
          } else {
            geminiThinkingLevel.summaryVi
          }
          Text(
            text = hint,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
          )
        }
      }

      item {
        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        Text("Phong cách trợ lý (Persona)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
          AiPersona.BUILT_INS.forEach { persona ->
            val selected = conversation?.personaId == persona.id
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
              onClick = { onSelectPersona(persona) },
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(persona.name, style = MaterialTheme.typography.bodyMedium)
                  Text(persona.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (selected) Icon(Icons.Outlined.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
              }
            }
          }
        }
      }

      item {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        ) {
          Text("Dùng trí nhớ cho hội thoại này", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
          Switch(checked = conversation?.useMemory ?: true, onCheckedChange = onToggleMemory)
        }
        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        Text("Độ sâu tìm kiếm web", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 20.dp),
        ) {
          SearchDepth.entries.forEach { depth ->
            val selected = searchDepth == depth
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
              onClick = { onSelectSearchDepth(depth) },
            ) {
              Text(
                text = depth.labelVi,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
              )
            }
          }
        }
      }
    }
  }
}
