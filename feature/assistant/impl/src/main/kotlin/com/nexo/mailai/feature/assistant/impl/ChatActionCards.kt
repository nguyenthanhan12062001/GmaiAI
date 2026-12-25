package com.nexo.mailai.feature.assistant.impl

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.PendingAction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Composable
fun PendingApprovalCard(
  action: PendingAction,
  status: InlineDraftStatus = InlineDraftStatus(),
  editState: InlineDraftEditState? = null,
  onEditStateChange: ((InlineDraftEditState) -> Unit)? = null,
  senderSuggestions: List<String> = emptyList(),
  onQuerySenders: ((String) -> Unit)? = null,
  accountSignature: String = "",
  onAiRewrite: (suspend (String, String, String) -> Result<String>)? = null,
  onApprove: (overridePayloadJson: String?) -> Unit,
  onDeny: (String) -> Unit,
  onOpenCompose: ((to: String, subject: String, body: String) -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  if (action.toolName == "send_email") {
    val parsed = remember(action.payloadJson) { parseSendEmailPayload(action.payloadJson) }
    InlineDraftComposerCard(
      keyId = action.id,
      headerLabel = "Xác nhận gửi email",
      initialTo = parsed.to,
      initialSubject = parsed.subject,
      initialBody = parsed.body,
      status = status,
      isApprovalMode = true,
      editState = editState,
      onEditStateChange = onEditStateChange,
      senderSuggestions = senderSuggestions,
      onQuerySenders = onQuerySenders,
      accountSignature = accountSignature,
      onAiRewrite = onAiRewrite,
      onSend = { to, subject, body ->
        onApprove(buildSendEmailPayloadJson(to, "", "", subject, body, emptyList(), parsed.replyToThreadId))
      },
      onSendWithExtras = { to, cc, bcc, subject, body, attachments ->
        onApprove(buildSendEmailPayloadJson(to, cc, bcc, subject, body, attachments, parsed.replyToThreadId))
      },
      onCancelApproval = onDeny,
      onOpenCompose = onOpenCompose,
      modifier = modifier,
    )
    return
  }

  if (action.toolName == "ask_user") {
    val parsedAsk = remember(action.payloadJson) { parseAskUserPayload(action.payloadJson, action.title) }
    var customAnswer by remember(action.id) { mutableStateOf("") }
    Surface(
      shape = MailAiChatShapes.RichCard,
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
      tonalElevation = 2.dp,
      modifier = modifier.fillMaxWidth().testTag("ask_user_card_${action.id}"),
    ) {
      Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            parsedAsk.question,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
          )
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
          ) {
            Text(
              "Chọn 1 mục",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
          }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          parsedAsk.options.forEachIndexed { idx, opt ->
            OutlinedButton(
              onClick = { onApprove(buildAskUserPayloadJson(parsedAsk.question, opt)) },
              enabled = !status.isBusy,
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("ask_user_opt_${action.id}_$idx"),
            ) {
              Text(opt, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth())
            }
          }
        }
        if (parsedAsk.allowCustom) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedTextField(
              value = customAnswer,
              onValueChange = { customAnswer = it },
              placeholder = { Text("Hoặc nhập câu trả lời khác…") },
              singleLine = true,
              modifier = Modifier.weight(1f).testTag("ask_user_custom_input_${action.id}"),
            )
            Button(
              onClick = { onApprove(buildAskUserPayloadJson(parsedAsk.question, customAnswer.trim())) },
              enabled = !status.isBusy && customAnswer.isNotBlank(),
              modifier = Modifier.heightIn(min = 48.dp).testTag("ask_user_custom_send_${action.id}"),
            ) {
              Text("Gửi")
            }
          }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
          TextButton(
            onClick = { onDeny("") },
            enabled = !status.isBusy,
            modifier = Modifier.heightIn(min = 48.dp).testTag("ask_user_skip_${action.id}"),
          ) {
            Text("Bỏ qua")
          }
        }
      }
    }
    return
  }

  var denyMode by remember { mutableStateOf(false) }
  var denyNote by remember { mutableStateOf("") }

  Surface(
    shape = MailAiChatShapes.RichCard,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
    tonalElevation = 2.dp,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          action.title,
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.weight(1f),
        )
        ActionImpactBadge(action.tier, action.toolName)
      }
      Text(action.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      if (denyMode) {
        OutlinedTextField(
          value = denyNote,
          onValueChange = { denyNote = it },
          label = { Text("Lý do từ chối (tùy chọn)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = { onApprove(null) },
          enabled = !status.isBusy,
          colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
          modifier = Modifier.weight(1f).testTag("approve_action_${action.id}"),
        ) { Text("Xác nhận") }
        OutlinedButton(
          onClick = { if (denyMode) onDeny(denyNote) else denyMode = true },
          enabled = !status.isBusy,
          modifier = Modifier.weight(1f).testTag("deny_action_${action.id}"),
        ) { Text(if (denyMode) "Gửi từ chối" else "Hủy") }
      }
    }
  }
}

@Composable
fun ArtifactCard(
  artifact: AiArtifact,
  status: InlineDraftStatus = InlineDraftStatus(),
  editState: InlineDraftEditState? = null,
  onEditStateChange: ((InlineDraftEditState) -> Unit)? = null,
  senderSuggestions: List<String> = emptyList(),
  onQuerySenders: ((String) -> Unit)? = null,
  accountSignature: String = "",
  replyContextSubject: String? = null,
  onAiRewrite: (suspend (String, String, String) -> Result<String>)? = null,
  onOpenCompose: (to: String, subject: String, body: String) -> Unit,
  onSaveDraft: (to: String, cc: String, bcc: String, subject: String, body: String, attachments: List<String>) -> Unit = { _, _, _, _, _, _ -> },
  onSendDraft: (to: String, cc: String, bcc: String, subject: String, body: String, attachments: List<String>) -> Unit = { _, _, _, _, _, _ -> },
  onOpenSentThread: (() -> Unit)? = null,
  onAttachToCompose: ((fileUri: String, fileName: String) -> Unit)? = null,
  onOpenThread: ((String) -> Unit)? = null,
  onNotify: (String) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  when (artifact.kind) {
    "draft" -> {
      InlineDraftComposerCard(
        keyId = artifact.id,
        headerLabel = "Bản nháp email",
        initialTo = artifact.toEmail.orEmpty(),
        initialSubject = artifact.subject.orEmpty(),
        initialBody = artifact.content,
        isSent = artifact.isSent,
        sentAtMs = artifact.sentAtMs,
        status = status,
        replyContextSubject = replyContextSubject,
        accountSignature = accountSignature,
        editState = editState,
        onEditStateChange = onEditStateChange,
        senderSuggestions = senderSuggestions,
        onQuerySenders = onQuerySenders,
        onAiRewrite = onAiRewrite,
        onSend = { to, subj, body -> onSendDraft(to, "", "", subj, body, emptyList()) },
        onSendWithExtras = onSendDraft,
        onSaveDraft = { to, subj, body -> onSaveDraft(to, "", "", subj, body, emptyList()) },
        onSaveDraftWithExtras = onSaveDraft,
        onOpenCompose = onOpenCompose,
        onOpenSentThread = onOpenSentThread,
        modifier = modifier,
      )
      return
    }
    "file" -> {
      FileArtifactCard(
        artifact = artifact,
        onAttachToCompose = onAttachToCompose,
        onNotify = onNotify,
        modifier = modifier,
      )
      return
    }
    "chart" -> {
      ChartArtifactCard(artifact = artifact, modifier = modifier)
      return
    }
    "calendar" -> {
      CalendarArtifactCard(artifact = artifact, onNotify = onNotify, modifier = modifier)
      return
    }
    "triage" -> {
      TriageDeckArtifactCard(
        artifact = artifact,
        onOpenThread = { tid -> onOpenThread?.invoke(tid) },
        onOpenCompose = onOpenCompose,
        modifier = modifier,
      )
      return
    }
  }

  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceVariant,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Description, contentDescription = null, tint = MailAiPalette.MintBadge, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(artifact.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      Text(artifact.content.take(260), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

private data class SendEmailPayload(
  val to: String,
  val subject: String,
  val body: String,
  val replyToThreadId: String?,
)

private val payloadJsonCodec = Json { ignoreUnknownKeys = true }

private fun parseSendEmailPayload(raw: String): SendEmailPayload {
  val obj = runCatching { payloadJsonCodec.parseToJsonElement(raw).jsonObject }.getOrNull()
  return SendEmailPayload(
    to = obj?.get("to")?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }.orEmpty(),
    subject = obj?.get("subject")?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }.orEmpty(),
    body = obj?.get("body")?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }.orEmpty(),
    replyToThreadId = obj?.get("replyToThreadId")?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" || it.isBlank() },
  )
}

private fun buildSendEmailPayloadJson(
  to: String,
  cc: String,
  bcc: String,
  subject: String,
  body: String,
  attachmentUris: List<String>,
  replyToThreadId: String?,
): String = buildJsonObject {
  put("to", JsonPrimitive(to))
  if (cc.isNotBlank()) put("cc", JsonPrimitive(cc))
  if (bcc.isNotBlank()) put("bcc", JsonPrimitive(bcc))
  put("subject", JsonPrimitive(subject))
  put("body", JsonPrimitive(body))
  if (attachmentUris.isNotEmpty()) {
    put("attachmentUris", buildJsonArray { attachmentUris.forEach { add(JsonPrimitive(it)) } })
  }
  if (!replyToThreadId.isNullOrBlank()) {
    put("replyToThreadId", JsonPrimitive(replyToThreadId))
  }
}.toString()

private data class AskUserPayload(
  val question: String,
  val options: List<String>,
  val allowCustom: Boolean,
)

private fun parseAskUserPayload(raw: String, fallbackQuestion: String): AskUserPayload {
  val obj = runCatching { payloadJsonCodec.parseToJsonElement(raw).jsonObject }.getOrNull()
  val q = obj?.get("question")?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" || it.isBlank() }
    ?: fallbackQuestion
  val opts = runCatching {
    obj?.get("options")?.jsonArray?.mapNotNull {
      it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() && s != "null" }
    }
  }.getOrNull().orEmpty()
  val allowCustom = obj?.get("allowCustom")?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: true
  return AskUserPayload(q, opts, allowCustom)
}

private fun buildAskUserPayloadJson(question: String, selected: String): String = buildJsonObject {
  put("question", JsonPrimitive(question))
  put("selected", JsonPrimitive(selected))
}.toString()
