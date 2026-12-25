package com.nexo.mailai.feature.assistant.impl

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.designsystem.GEMINI_UI_MODELS
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.formatAiModelLabel
import com.nexo.mailai.core.model.AgentStep
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.EmailCitation
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SideQuestionEntry
import com.nexo.mailai.core.model.StepStatus

/** ChatPersonalizationDropdown adapted for MailAI personas, provider/model switching, and per-chat memory toggle. */
@Composable
fun ChatPersonalizationDropdown(
  conversation: ChatConversation?,
  kiloModels: List<AiModelInfo>,
  searchDepth: SearchDepth = SearchDepth.STANDARD,
  onSelectProvider: (AiProviderId) -> Unit,
  onSelectModel: (String) -> Unit,
  onSelectPersona: (AiPersona) -> Unit,
  onToggleMemory: (Boolean) -> Unit,
  onSelectSearchDepth: (SearchDepth) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  var expanded by remember { mutableStateOf(false) }
  Box(modifier = modifier) {
    Surface(
      shape = RoundedCornerShape(18.dp),
      color = MaterialTheme.colorScheme.surfaceVariant,
      onClick = { expanded = true },
      modifier = Modifier.testTag("chat_personalization_button"),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      ) {
        Icon(Icons.Rounded.Psychology, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(6.dp))
        Text(
          text = formatAiModelLabel(
            provider = conversation?.providerId ?: AiProviderId.GEMINI,
            kiloModelId = conversation?.modelId.orEmpty(),
            kiloModels = kiloModels,
            maxLength = 22,
            geminiModelId = conversation?.modelId ?: GEMINI_PRIMARY_MODEL,
          ),
          style = MaterialTheme.typography.labelMedium,
          maxLines = 1,
        )
        Icon(Icons.Outlined.ExpandMore, contentDescription = null, modifier = Modifier.size(16.dp))
      }
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      DropdownMenuItem(
        text = { Text("Gemini 4 Hydrogen (Mặc định)") },
        onClick = { expanded = false; onSelectProvider(AiProviderId.GEMINI) },
      )
      DropdownMenuItem(
        text = { Text("Kilo Free Gateway (Tùy chọn)") },
        onClick = { expanded = false; onSelectProvider(AiProviderId.KILO_FREE) },
      )
      if (conversation?.providerId != AiProviderId.KILO_FREE) {
        HorizontalDivider()
        val currentGemini = conversation?.modelId ?: GEMINI_PRIMARY_MODEL
        GEMINI_UI_MODELS.forEach { m ->
          val prefix = if (currentGemini == m.id) "✓ " else ""
          DropdownMenuItem(
            text = { Text("$prefix${m.displayName}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            onClick = { expanded = false; onSelectModel(m.id) },
          )
        }
      } else if (kiloModels.isNotEmpty()) {
        HorizontalDivider()
        kiloModels.forEach { m ->
          DropdownMenuItem(
            text = { Text(m.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            onClick = { expanded = false; onSelectModel(m.id) },
          )
        }
      }
      HorizontalDivider()
      AiPersona.BUILT_INS.forEach { persona ->
        DropdownMenuItem(
          text = { Text(if (conversation?.personaId == persona.id) "✓ ${persona.name}" else persona.name) },
          onClick = { expanded = false; onSelectPersona(persona) },
        )
      }
      HorizontalDivider()
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 6.dp),
      ) {
        Text("Dùng trí nhớ", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(
          checked = conversation?.useMemory ?: true,
          onCheckedChange = { onToggleMemory(it) },
        )
      }
      HorizontalDivider()
      Text(
        text = "Tìm kiếm Internet",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
      )
      SearchDepth.entries.forEach { depth ->
        DropdownMenuItem(
          text = { Text(if (searchDepth == depth) "✓ ${depth.labelVi}" else depth.labelVi) },
          onClick = { expanded = false; onSelectSearchDepth(depth) },
        )
      }
    }
  }
}

/** Collapsible Thinking Trace summary bar + timeline (3.6). */
@Composable
fun ActivityBlock(
  steps: List<AgentStep>,
  durationMs: Long,
  isRunning: Boolean,
  onInspectStep: (AgentStep) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (steps.isEmpty()) return
  var expanded by remember { mutableStateOf(isRunning) }
  val secs = (durationMs / 1000.0).coerceAtLeast(0.1)
  val header = if (isRunning) "Đang xử lý · ${steps.size} bước"
  else "Đã thực hiện ${steps.size} bước · ${"%.1f".format(secs)}s"

  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(10.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .fillMaxWidth()
          .clickable { expanded = !expanded }
          .padding(horizontal = 4.dp, vertical = 2.dp),
      ) {
        if (isRunning) {
          CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
        } else {
          Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MailAiPalette.MintBadge, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(8.dp))
        Text(header, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
      }
      AnimatedVisibility(visible = expanded) {
        Column(modifier = Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          steps.forEach { step ->
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(enabled = step.detailPending || step.fullOutput != null) { onInspectStep(step) }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
              val tint = when (step.status) {
                StepStatus.SUCCESS -> MailAiPalette.MintBadge
                StepStatus.FAILED, StepStatus.REJECTED -> MaterialTheme.colorScheme.error
                StepStatus.AWAITING_APPROVAL -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.primary
              }
              Icon(
                imageVector = if (step.status == StepStatus.FAILED) Icons.Outlined.ErrorOutline else Icons.Outlined.CheckCircle,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(14.dp),
              )
              Spacer(Modifier.width(8.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(step.title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (step.outputPreview.isNotBlank()) {
                  Text(step.outputPreview, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun CitationPills(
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
      Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        onClick = { onOpenThread(c.accountId, c.threadId) },
        modifier = Modifier.testTag("citation_pill_${c.threadId}"),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
          Icon(Icons.Outlined.MailOutline, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
          Spacer(Modifier.width(6.dp))
          Text(
            text = "${c.senderName.take(14)}: ${c.subject.take(22)}",
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SideQuestionSheet(
  entries: List<SideQuestionEntry>,
  onAsk: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var q by remember { mutableStateOf("") }
  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Hỏi nhanh (/btw)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = "Đóng") }
      }
      Text(
        "Câu hỏi phụ không được lưu vào lịch sử hội thoại chính.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      entries.forEach { e ->
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Q: ${e.question}", style = MaterialTheme.typography.labelMedium)
            val errText = e.error
            if (e.isLoading) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
            else if (errText != null) Text(errText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            else Text(e.answer, style = MaterialTheme.typography.bodySmall)
          }
        }
      }
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = q,
          onValueChange = { q = it },
          placeholder = { Text("Hỏi nhanh một ý…") },
          singleLine = true,
          modifier = Modifier.weight(1f),
        )
        Button(onClick = { if (q.isNotBlank()) { onAsk(q); q = "" } }) { Text("Hỏi") }
      }
      Spacer(Modifier.height(16.dp))
    }
  }
}
