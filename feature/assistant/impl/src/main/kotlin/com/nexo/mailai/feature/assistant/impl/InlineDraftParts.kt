package com.nexo.mailai.feature.assistant.impl

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.nexo.mailai.core.common.EmailValidator
import com.nexo.mailai.core.designsystem.MailAiPalette

data class InlineDraftStatus(
  val isBusy: Boolean = false,
  val message: String? = null,
  val isError: Boolean = false,
)

data class InlineAttachmentItem(
  val uri: String,
  val name: String,
  val sizeBytes: Long = 0L,
  val isImage: Boolean = false,
)

data class InlineDraftEditState(
  val to: String = "",
  val cc: String = "",
  val bcc: String = "",
  val subject: String = "",
  val body: String = "",
  val attachments: List<InlineAttachmentItem> = emptyList(),
  val includeSignature: Boolean = true,
  val undoStack: List<String> = emptyList(),
)

@Composable
internal fun InlineDraftHeaderBar(
  keyId: String,
  headerLabel: String,
  isSent: Boolean,
  isDirty: Boolean,
  replyContextSubject: String?,
  isBusy: Boolean,
  pendingSendCountdown: Int,
  onOpenCompose: (() -> Unit)?,
) {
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
      if (!replyContextSubject.isNullOrBlank() && !isSent) {
        Text(
          text = "Trả lời: $replyContextSubject",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      } else if (isDirty) {
        Text(
          text = "Chưa lưu chỉnh sửa",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.tertiary,
        )
      }
    }
    if (!isSent && onOpenCompose != null) {
      IconButton(
        onClick = onOpenCompose,
        enabled = !isBusy && pendingSendCountdown == 0,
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InlineDraftRecipientsSection(
  keyId: String,
  current: InlineDraftEditState,
  isSent: Boolean,
  readOnly: Boolean,
  showCcBcc: Boolean,
  onToggleCcBcc: () -> Unit,
  activeRecipientField: String,
  onActiveFieldChange: (String) -> Unit,
  senderSuggestions: List<String>,
  onQuerySenders: ((String) -> Unit)?,
  onUpdateState: (InlineDraftEditState) -> Unit,
  onClearLocalError: () -> Unit,
) {
  Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
    Box(modifier = Modifier.weight(1f)) {
      InlineFieldRow(
        label = "Tới",
        value = current.to,
        onValueChange = {
          onActiveFieldChange("to")
          onUpdateState(current.copy(to = it))
          onClearLocalError()
          val token = it.substringAfterLast(',').trim()
          if (token.isNotEmpty()) onQuerySenders?.invoke(token)
        },
        placeholder = "nguoinhan@gmail.com",
        readOnly = isSent || readOnly,
        keyboardOptions = KeyboardOptions(
          keyboardType = KeyboardType.Email,
          imeAction = ImeAction.Next,
        ),
        testTag = "inline_draft_to_$keyId",
      )
    }
    if (!isSent) {
      IconButton(
        onClick = onToggleCcBcc,
        modifier = Modifier.testTag("inline_draft_toggle_cc_$keyId"),
      ) {
        Icon(
          imageVector = if (showCcBcc) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
          contentDescription = "Hiện/ẩn Cc và Bcc",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(18.dp),
        )
      }
    }
  }

  val parsedTo = EmailValidator.parseList(current.to)
  if (!isSent && parsedTo.size > 1) {
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
    ) {
      parsedTo.forEach { email ->
        val ok = EmailValidator.isValid(email)
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = if (ok) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer,
        ) {
          Text(
            text = email,
            style = MaterialTheme.typography.labelSmall,
            color = if (ok) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
          )
        }
      }
    }
  }

  if (!isSent && senderSuggestions.isNotEmpty()) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = 14.dp, vertical = 4.dp),
    ) {
      senderSuggestions.take(5).forEach { suggestion ->
        AssistChip(
          onClick = {
            val target = when (activeRecipientField) {
              "cc" -> current.cc
              "bcc" -> current.bcc
              else -> current.to
            }
            val prefix = if (',' in target) target.substringBeforeLast(',') + ", " else ""
            val updated = prefix + suggestion
            onUpdateState(
              when (activeRecipientField) {
                "cc" -> current.copy(cc = updated)
                "bcc" -> current.copy(bcc = updated)
                else -> current.copy(to = updated)
              },
            )
          },
          label = { Text(suggestion, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
        )
      }
    }
  }

  AnimatedVisibility(visible = showCcBcc && !isSent) {
    Column {
      HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        modifier = Modifier.padding(horizontal = 14.dp),
      )
      InlineFieldRow(
        label = "Cc",
        value = current.cc,
        onValueChange = {
          onActiveFieldChange("cc")
          onUpdateState(current.copy(cc = it))
          val token = it.substringAfterLast(',').trim()
          if (token.isNotEmpty()) onQuerySenders?.invoke(token)
        },
        placeholder = "cc@example.com",
        readOnly = readOnly,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        testTag = "inline_draft_cc_$keyId",
      )
      HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        modifier = Modifier.padding(horizontal = 14.dp),
      )
      InlineFieldRow(
        label = "Bcc",
        value = current.bcc,
        onValueChange = {
          onActiveFieldChange("bcc")
          onUpdateState(current.copy(bcc = it))
          val token = it.substringAfterLast(',').trim()
          if (token.isNotEmpty()) onQuerySenders?.invoke(token)
        },
        placeholder = "bcc@example.com",
        readOnly = readOnly,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        testTag = "inline_draft_bcc_$keyId",
      )
    }
  }
}

internal fun resolveInlineAttachment(context: Context, uri: Uri, isImageHint: Boolean): InlineAttachmentItem {
  var name = "tep_dinh_kem"
  var size = 0L
  runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
      if (c.moveToFirst()) {
        name = c.getString(0) ?: name
        size = if (!c.isNull(1)) c.getLong(1) else 0L
      }
    }
  }
  val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
  val isImage = isImageHint || mime.startsWith("image/")
  return InlineAttachmentItem(uri = uri.toString(), name = name, sizeBytes = size, isImage = isImage)
}

@Composable
internal fun InlineFieldRow(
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
