package com.nexo.mailai.feature.assistant.impl

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.designsystem.MailAiPalette

data class InlineDraftStatus(
  val isBusy: Boolean = false,
  val message: String? = null,
  val isError: Boolean = false,
)

/**
 * Compact, editable mini email composer embedded directly inside an AI reply.
 * Used for both `create_draft` artifacts (save + send) and `send_email` approval cards (edit + send/cancel).
 */
@Composable
fun InlineDraftComposerCard(
  keyId: String,
  headerLabel: String,
  initialTo: String,
  initialSubject: String,
  initialBody: String,
  isSent: Boolean = false,
  status: InlineDraftStatus = InlineDraftStatus(),
  isApprovalMode: Boolean = false,
  onSend: (to: String, subject: String, body: String) -> Unit,
  onSaveDraft: ((to: String, subject: String, body: String) -> Unit)? = null,
  onCancelApproval: ((note: String) -> Unit)? = null,
  onOpenCompose: ((to: String, subject: String, body: String) -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  var to by remember(keyId, initialTo) { mutableStateOf(initialTo) }
  var subject by remember(keyId, initialSubject) { mutableStateOf(initialSubject) }
  var body by remember(keyId, initialBody) { mutableStateOf(initialBody) }
  var denyMode by remember(keyId) { mutableStateOf(false) }
  var denyNote by remember(keyId) { mutableStateOf("") }
  var localError by remember(keyId) { mutableStateOf<String?>(null) }

  val isDirty = !isSent && (to != initialTo || subject != initialSubject || body != initialBody)
  val borderColor = when {
    isSent -> MailAiPalette.MintBadge.copy(alpha = 0.45f)
    isApprovalMode -> MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
  }
  val containerColor = if (isSent) {
    MaterialTheme.colorScheme.surfaceContainerHigh
  } else {
    MaterialTheme.colorScheme.surfaceContainerHighest
  }

  Surface(
    shape = RoundedCornerShape(18.dp),
    color = containerColor,
    border = BorderStroke(1.dp, borderColor),
    tonalElevation = if (isSent) 1.dp else 4.dp,
    modifier = modifier
      .fillMaxWidth()
      .testTag("inline_draft_card_$keyId"),
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      // Header bar
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .fillMaxWidth()
          .background(
            if (isSent) MailAiPalette.MintBadge.copy(alpha = 0.10f)
            else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
          )
          .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
      ) {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(
              if (isSent) MailAiPalette.MintBadge.copy(alpha = 0.2f)
              else MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
            ),
        ) {
          Icon(
            imageVector = if (isSent) Icons.Outlined.CheckCircle else Icons.Outlined.Email,
            contentDescription = null,
            tint = if (isSent) MailAiPalette.MintBadge else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
          )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = if (isSent) "Đã gửi thư" else headerLabel,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = if (isSent) MailAiPalette.MintBadge else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (isDirty) {
            Text(
              text = "Chưa lưu chỉnh sửa",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.tertiary,
            )
          }
        }
        if (!isSent && onOpenCompose != null) {
          IconButton(
            onClick = { onOpenCompose(to.trim(), subject.trim(), body) },
            enabled = !status.isBusy,
            modifier = Modifier.testTag("inline_draft_expand_$keyId"),
          ) {
            Icon(
              imageVector = Icons.Outlined.OpenInFull,
              contentDescription = "Mở trong trình soạn thư đầy đủ",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp),
            )
          }
        } else {
          Spacer(Modifier.width(10.dp))
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

      // To row
      InlineFieldRow(
        label = "Tới",
        value = to,
        onValueChange = { to = it; localError = null },
        placeholder = "nguoinhan@gmail.com",
        readOnly = isSent || status.isBusy,
        keyboardOptions = KeyboardOptions(
          keyboardType = KeyboardType.Email,
          imeAction = ImeAction.Next,
        ),
        testTag = "inline_draft_to_$keyId",
      )

      HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        modifier = Modifier.padding(horizontal = 14.dp),
      )

      // Subject row
      InlineFieldRow(
        label = "Tiêu đề",
        value = subject,
        onValueChange = { subject = it; localError = null },
        placeholder = "Nhập tiêu đề email…",
        readOnly = isSent || status.isBusy,
        boldText = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        testTag = "inline_draft_subject_$keyId",
      )

      HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        modifier = Modifier.padding(horizontal = 14.dp),
      )

      // Body area
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = if (isSent) 48.dp else 96.dp, max = 260.dp)
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 14.dp, vertical = 10.dp),
      ) {
        if (body.isEmpty() && !isSent) {
          Text(
            text = "Nhập nội dung email…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
          )
        }
        BasicTextField(
          value = body,
          onValueChange = { body = it; localError = null },
          readOnly = isSent || status.isBusy,
          textStyle = MaterialTheme.typography.bodyMedium.copy(
            color = if (isSent) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
          ),
          cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("inline_draft_body_$keyId"),
        )
      }

      // Optional inline validation or status feedback
      val displayMessage = localError ?: status.message
      val displayIsError = localError != null || status.isError
      AnimatedVisibility(visible = !displayMessage.isNullOrBlank()) {
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = if (displayIsError) MaterialTheme.colorScheme.errorContainer
          else MailAiPalette.MintBadge.copy(alpha = 0.14f),
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        ) {
          Text(
            text = displayMessage.orEmpty(),
            style = MaterialTheme.typography.labelSmall,
            color = if (displayIsError) MaterialTheme.colorScheme.onErrorContainer else MailAiPalette.MintBadge,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
          )
        }
      }

      if (denyMode && isApprovalMode && !isSent) {
        OutlinedTextField(
          value = denyNote,
          onValueChange = { denyNote = it },
          label = { Text("Lý do hủy (tùy chọn)") },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        )
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

      // Footer actions
      if (isSent) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
          Icon(
            Icons.Outlined.CheckCircle,
            contentDescription = null,
            tint = MailAiPalette.MintBadge,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = "Đã gửi tới ${to.ifBlank { "người nhận" }}",
            style = MaterialTheme.typography.labelMedium,
            color = MailAiPalette.MintBadge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      } else {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
          if (isApprovalMode && onCancelApproval != null) {
            TextButton(
              onClick = {
                if (denyMode) onCancelApproval(denyNote.trim()) else denyMode = true
              },
              enabled = !status.isBusy,
              modifier = Modifier.testTag("deny_action_$keyId"),
            ) {
              Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(if (denyMode) "Gửi hủy" else "Hủy")
            }
          } else if (onSaveDraft != null) {
            TextButton(
              onClick = {
                localError = null
                onSaveDraft(to.trim(), subject.trim(), body)
              },
              enabled = !status.isBusy,
              modifier = Modifier.testTag("inline_draft_save_$keyId"),
            ) {
              Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Lưu nháp")
            }
          }

          Spacer(Modifier.weight(1f))

          Button(
            onClick = {
              val cleanTo = to.trim()
              if (cleanTo.isEmpty() || '@' !in cleanTo) {
                localError = "Vui lòng nhập email người nhận hợp lệ."
                return@Button
              }
              if (subject.trim().isEmpty()) {
                localError = "Vui lòng nhập tiêu đề email."
                return@Button
              }
              localError = null
              onSend(cleanTo, subject.trim(), body)
            },
            enabled = !status.isBusy,
            shape = RoundedCornerShape(22.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
            modifier = Modifier.testTag(if (isApprovalMode) "approve_action_$keyId" else "inline_draft_send_$keyId"),
          ) {
            if (status.isBusy) {
              CircularProgressIndicator(
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(16.dp),
              )
            } else {
              Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text(if (status.isBusy) "Đang gửi…" else "Gửi")
          }
        }
      }
    }
  }
}

@Composable
private fun InlineFieldRow(
  label: String,
  value: String,
  onValueChange: (String) -> Unit,
  placeholder: String,
  readOnly: Boolean,
  boldText: Boolean = false,
  keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
  testTag: String,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 14.dp, vertical = 10.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.width(56.dp),
    )
    Box(modifier = Modifier.weight(1f)) {
      if (value.isEmpty() && !readOnly) {
        Text(
          text = placeholder,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      BasicTextField(
        value = value,
        onValueChange = onValueChange,
        readOnly = readOnly,
        singleLine = true,
        keyboardOptions = keyboardOptions,
        textStyle = MaterialTheme.typography.bodyMedium.copy(
          fontWeight = if (boldText) FontWeight.SemiBold else FontWeight.Normal,
          color = if (readOnly) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = Modifier
          .fillMaxWidth()
          .testTag(testTag),
      )
    }
  }
}
