package com.nexo.mailai.feature.assistant.impl

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.common.EmailValidator
import com.nexo.mailai.core.common.MailSafetyRules
import com.nexo.mailai.core.common.formatByteSize
import com.nexo.mailai.core.designsystem.MailAiPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

/**
 * Upgraded inline email composer embedded inside an AI reply (Items 5.1–5.6):
 * lifted edit state, collapsible Cc/Bcc with chips & autocomplete, inline AI rewriter with Undo,
 * direct attachments, reply badge + signature toggle, smart pre-send check & 5s Undo Send.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InlineDraftComposerCard(
  keyId: String,
  headerLabel: String,
  initialTo: String,
  initialSubject: String,
  initialBody: String,
  isSent: Boolean = false,
  sentAtMs: Long? = null,
  status: InlineDraftStatus = InlineDraftStatus(),
  isApprovalMode: Boolean = false,
  replyContextSubject: String? = null,
  accountSignature: String = "",
  editState: InlineDraftEditState? = null,
  onEditStateChange: ((InlineDraftEditState) -> Unit)? = null,
  senderSuggestions: List<String> = emptyList(),
  onQuerySenders: ((String) -> Unit)? = null,
  onAiRewrite: (suspend (instruction: String, currentBody: String, subject: String) -> Result<String>)? = null,
  onSend: (to: String, subject: String, body: String) -> Unit,
  onSendWithExtras: ((to: String, cc: String, bcc: String, subject: String, body: String, attachments: List<String>) -> Unit)? = null,
  onSaveDraft: ((to: String, subject: String, body: String) -> Unit)? = null,
  onSaveDraftWithExtras: ((to: String, cc: String, bcc: String, subject: String, body: String, attachments: List<String>) -> Unit)? = null,
  onCancelApproval: ((note: String) -> Unit)? = null,
  onOpenCompose: ((to: String, subject: String, body: String) -> Unit)? = null,
  onOpenSentThread: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  var localState by remember(keyId, initialTo, initialSubject, initialBody) {
    mutableStateOf(
      InlineDraftEditState(
        to = initialTo,
        subject = initialSubject,
        body = initialBody,
        includeSignature = accountSignature.isNotBlank(),
      ),
    )
  }
  val current = editState ?: localState
  fun updateState(next: InlineDraftEditState) {
    localState = next
    onEditStateChange?.invoke(next)
  }

  var showCcBcc by remember(keyId) { mutableStateOf(current.cc.isNotBlank() || current.bcc.isNotBlank()) }
  var denyMode by remember(keyId) { mutableStateOf(false) }
  var denyNote by remember(keyId) { mutableStateOf("") }
  var localError by remember(keyId) { mutableStateOf<String?>(null) }
  var isRewriting by remember(keyId) { mutableStateOf(false) }
  var showCustomRewriteDialog by remember(keyId) { mutableStateOf(false) }
  var customRewritePrompt by remember(keyId) { mutableStateOf("") }
  var showPreSendWarning by remember(keyId) { mutableStateOf<String?>(null) }
  var pendingSendCountdown by remember(keyId) { mutableIntStateOf(0) }
  var queuedSendAction by remember(keyId) { mutableStateOf<(() -> Unit)?>(null) }
  var activeRecipientField by remember(keyId) { mutableStateOf("to") }

  LaunchedEffect(pendingSendCountdown) {
    if (pendingSendCountdown > 0) {
      delay(1_000L)
      val next = pendingSendCountdown - 1
      pendingSendCountdown = next
      if (next == 0) {
        val action = queuedSendAction
        queuedSendAction = null
        action?.invoke()
      }
    }
  }

  val imagePicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickVisualMedia(),
  ) { uri ->
    if (uri != null) {
      val item = resolveInlineAttachment(context, uri, isImageHint = true)
      updateState(current.copy(attachments = (current.attachments + item).distinctBy { it.uri }))
    }
  }

  val docPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) {
      val item = resolveInlineAttachment(context, uri, isImageHint = false)
      updateState(current.copy(attachments = (current.attachments + item).distinctBy { it.uri }))
    }
  }

  fun composeFinalBody(): String {
    val sig = accountSignature.trim()
    return if (current.includeSignature && sig.isNotBlank() && !current.body.contains(sig)) {
      current.body.trimEnd() + "\n\n--\n" + sig
    } else current.body
  }

  fun runRewrite(instruction: String) {
    val rewriter = onAiRewrite ?: return
    if (isRewriting) return
    if (current.body.isBlank()) {
      localError = "Chưa có nội dung email để chỉnh sửa bằng AI."
      return
    }
    val prevBody = current.body
    isRewriting = true
    localError = null
    scope.launch {
      rewriter(instruction, current.body, current.subject)
        .onSuccess { rewritten ->
          updateState(
            current.copy(
              body = rewritten,
              undoStack = (current.undoStack + prevBody).takeLast(6),
            ),
          )
        }
        .onFailure { err ->
          val formatted = MailSafetyRules.formatAiError(null, err.localizedMessage ?: err.message)
          localError = "${formatted.title}: ${formatted.message}"
        }
      isRewriting = false
    }
  }

  fun executeSend() {
    val cleanTo = current.to.trim()
    val cleanSubject = current.subject.trim()
    val finalBody = composeFinalBody()
    val attUris = current.attachments.map { it.uri }
    if (onSendWithExtras != null) {
      onSendWithExtras(cleanTo, current.cc.trim(), current.bcc.trim(), cleanSubject, finalBody, attUris)
    } else {
      onSend(cleanTo, cleanSubject, finalBody)
    }
  }

  fun triggerSendWithGuard() {
    val cleanTo = current.to.trim()
    val recipients = EmailValidator.parseList(cleanTo)
    if (recipients.isEmpty() || recipients.any { !EmailValidator.isValid(it) }) {
      localError = "Vui lòng nhập email người nhận hợp lệ."
      return
    }
    val attachmentWarning = MailSafetyGuards.missingAttachmentWarning(
      subject = current.subject,
      body = current.body,
      hasAttachments = current.attachments.isNotEmpty(),
    )
    val warning = when {
      current.subject.trim().isEmpty() -> "Email chưa có tiêu đề. Bạn vẫn muốn gửi chứ?"
      attachmentWarning != null -> "$attachmentWarning Bạn vẫn muốn gửi chứ?"
      else -> null
    }
    localError = null
    if (warning != null) {
      showPreSendWarning = warning
    } else {
      queuedSendAction = ::executeSend
      pendingSendCountdown = 5
    }
  }

  val isDirty = !isSent && (
    current.to != initialTo ||
      current.subject != initialSubject ||
      current.body != initialBody ||
      current.cc.isNotBlank() ||
      current.bcc.isNotBlank() ||
      current.attachments.isNotEmpty()
    )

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
            onClick = { onOpenCompose(current.to.trim(), current.subject.trim(), composeFinalBody()) },
            enabled = !status.isBusy && pendingSendCountdown == 0,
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

      if (isRewriting) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
      } else {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
      }

      // To row with Cc/Bcc expander
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(modifier = Modifier.weight(1f)) {
          InlineFieldRow(
            label = "Tới",
            value = current.to,
            onValueChange = {
              activeRecipientField = "to"
              updateState(current.copy(to = it))
              localError = null
              val token = it.substringAfterLast(',').trim()
              if (token.isNotEmpty()) onQuerySenders?.invoke(token)
            },
            placeholder = "nguoinhan@gmail.com",
            readOnly = isSent || status.isBusy || pendingSendCountdown > 0,
            keyboardOptions = KeyboardOptions(
              keyboardType = KeyboardType.Email,
              imeAction = ImeAction.Next,
            ),
            testTag = "inline_draft_to_$keyId",
          )
        }
        if (!isSent) {
          IconButton(
            onClick = { showCcBcc = !showCcBcc },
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

      // Recipient chips preview when multiple or invalid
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

      // Autocomplete suggestions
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
                updateState(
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

      // Collapsible Cc / Bcc rows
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
              activeRecipientField = "cc"
              updateState(current.copy(cc = it))
              val token = it.substringAfterLast(',').trim()
              if (token.isNotEmpty()) onQuerySenders?.invoke(token)
            },
            placeholder = "cc@example.com",
            readOnly = status.isBusy || pendingSendCountdown > 0,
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
              activeRecipientField = "bcc"
              updateState(current.copy(bcc = it))
              val token = it.substringAfterLast(',').trim()
              if (token.isNotEmpty()) onQuerySenders?.invoke(token)
            },
            placeholder = "bcc@example.com",
            readOnly = status.isBusy || pendingSendCountdown > 0,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            testTag = "inline_draft_bcc_$keyId",
          )
        }
      }

      HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        modifier = Modifier.padding(horizontal = 14.dp),
      )

      // Subject row
      InlineFieldRow(
        label = "Tiêu đề",
        value = current.subject,
        onValueChange = { updateState(current.copy(subject = it)); localError = null },
        placeholder = "Nhập tiêu đề email…",
        readOnly = isSent || status.isBusy || pendingSendCountdown > 0,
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
        if (current.body.isEmpty() && !isSent) {
          Text(
            text = "Nhập nội dung email…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
          )
        }
        BasicTextField(
          value = current.body,
          onValueChange = { updateState(current.copy(body = it)); localError = null },
          readOnly = isSent || status.isBusy || isRewriting || pendingSendCountdown > 0,
          textStyle = MaterialTheme.typography.bodyMedium.copy(
            color = if (isSent) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
          ),
          cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("inline_draft_body_$keyId"),
        )
      }

      // Attachments chip strip (5.4)
      if (current.attachments.isNotEmpty()) {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
        ) {
          current.attachments.forEach { att ->
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.surfaceContainerLow,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
              ) {
                Icon(
                  imageVector = if (att.isImage) Icons.Outlined.Image else Icons.Outlined.Description,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                  text = "${att.name.take(20)} (${formatByteSize(att.sizeBytes)})",
                  style = MaterialTheme.typography.labelSmall,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                if (!isSent) {
                  Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Gỡ tệp đính kèm",
                    modifier = Modifier
                      .minimumInteractiveComponentSize()
                      .padding(start = 4.dp)
                      .size(16.dp)
                      .clickable {
                        updateState(current.copy(attachments = current.attachments.filterNot { it.uri == att.uri }))
                      },
                  )
                }
              }
            }
          }
        }
      }

      // Inline AI Rewriter chip strip (5.3)
      if (!isSent && onAiRewrite != null) {
        Row(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
          if (current.undoStack.isNotEmpty()) {
            AssistChip(
              onClick = {
                val prev = current.undoStack.last()
                updateState(current.copy(body = prev, undoStack = current.undoStack.dropLast(1)))
              },
              leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(14.dp)) },
              label = { Text("Hoàn tác", style = MaterialTheme.typography.labelSmall) },
            )
          }
          listOf(
            "Ngắn hơn" to "Viết lại ngắn gọn, súc tích hơn.",
            "Trang trọng hơn" to "Viết lại theo giọng văn trang trọng, chuyên nghiệp hơn.",
            "Thân thiện hơn" to "Viết lại theo giọng văn thân thiện, tự nhiên hơn.",
            "Dịch tiếng Anh" to "Dịch toàn bộ nội dung email này sang tiếng Anh tự nhiên.",
          ).forEach { (label, prompt) ->
            AssistChip(
              onClick = { runRewrite(prompt) },
              enabled = !isRewriting && !status.isBusy,
              label = { Text(label, style = MaterialTheme.typography.labelSmall) },
            )
          }
          AssistChip(
            onClick = { showCustomRewriteDialog = true },
            enabled = !isRewriting && !status.isBusy,
            leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(14.dp)) },
            label = { Text("Yêu cầu khác", style = MaterialTheme.typography.labelSmall) },
          )
        }
      }

      // Signature toggle (5.5)
      if (!isSent && accountSignature.isNotBlank()) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 2.dp),
        ) {
          Text(
            text = "Chèn chữ ký tài khoản",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
          )
          Switch(
            checked = current.includeSignature,
            onCheckedChange = { updateState(current.copy(includeSignature = it)) },
          )
        }
      }

      // 5s Undo Send countdown bar (5.6)
      AnimatedVisibility(visible = pendingSendCountdown > 0) {
        Surface(
          color = MaterialTheme.colorScheme.primaryContainer,
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
          ) {
            Text(
              text = "Đang gửi trong ${pendingSendCountdown}s…",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.weight(1f),
            )
            TextButton(onClick = {
              pendingSendCountdown = 0
              queuedSendAction = null
            }) {
              Text("Hoàn tác")
            }
          }
        }
      }

      // Validation / status banner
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
        val timeText = sentAtMs?.let {
          SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it))
        }
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
          Icon(
            Icons.Outlined.CheckCircle,
            contentDescription = null,
            tint = MailAiPalette.MintBadge,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = buildString {
              append("Đã gửi tới ${current.to.ifBlank { "người nhận" }}")
              if (!timeText.isNullOrBlank()) append(" lúc $timeText")
            },
            style = MaterialTheme.typography.labelMedium,
            color = MailAiPalette.MintBadge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          if (onOpenSentThread != null) {
            TextButton(onClick = onOpenSentThread) {
              Text("Mở thư đã gửi")
            }
          }
        }
      } else {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
          IconButton(
            onClick = { docPicker.launch(arrayOf("*/*")) },
            enabled = !status.isBusy && pendingSendCountdown == 0,
            modifier = Modifier.testTag("inline_draft_attach_file_$keyId"),
          ) {
            Icon(Icons.Outlined.AttachFile, contentDescription = "Đính kèm tệp", modifier = Modifier.size(18.dp))
          }
          IconButton(
            onClick = {
              imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            enabled = !status.isBusy && pendingSendCountdown == 0,
            modifier = Modifier.testTag("inline_draft_attach_image_$keyId"),
          ) {
            Icon(Icons.Outlined.Image, contentDescription = "Đính kèm ảnh", modifier = Modifier.size(18.dp))
          }

          if (isApprovalMode && onCancelApproval != null) {
            TextButton(
              onClick = {
                if (denyMode) onCancelApproval(denyNote.trim()) else denyMode = true
              },
              enabled = !status.isBusy && pendingSendCountdown == 0,
              modifier = Modifier.testTag("deny_action_$keyId"),
            ) {
              Text(if (denyMode) "Gửi hủy" else "Hủy")
            }
          } else if (onSaveDraftWithExtras != null || onSaveDraft != null) {
            TextButton(
              onClick = {
                localError = null
                val finalBody = composeFinalBody()
                if (onSaveDraftWithExtras != null) {
                  onSaveDraftWithExtras(
                    current.to.trim(),
                    current.cc.trim(),
                    current.bcc.trim(),
                    current.subject.trim(),
                    finalBody,
                    current.attachments.map { it.uri },
                  )
                } else {
                  onSaveDraft?.invoke(current.to.trim(), current.subject.trim(), finalBody)
                }
              },
              enabled = !status.isBusy && pendingSendCountdown == 0,
              modifier = Modifier.testTag("inline_draft_save_$keyId"),
            ) {
              Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Lưu")
            }
          }

          Spacer(Modifier.weight(1f))

          Button(
            onClick = ::triggerSendWithGuard,
            enabled = !status.isBusy && pendingSendCountdown == 0 && !isRewriting,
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

  if (showCustomRewriteDialog) {
    AlertDialog(
      onDismissRequest = { showCustomRewriteDialog = false },
      title = { Text("Yêu cầu AI chỉnh sửa") },
      text = {
        OutlinedTextField(
          value = customRewritePrompt,
          onValueChange = { customRewritePrompt = it },
          placeholder = { Text("Ví dụ: Thêm lời cảm ơn và hẹn gọi lại thứ 6…") },
          singleLine = false,
          maxLines = 3,
          modifier = Modifier.fillMaxWidth(),
        )
      },
      confirmButton = {
        TextButton(onClick = {
          val p = customRewritePrompt.trim()
          showCustomRewriteDialog = false
          customRewritePrompt = ""
          if (p.isNotEmpty()) runRewrite(p)
        }) { Text("Chỉnh sửa") }
      },
      dismissButton = {
        TextButton(onClick = { showCustomRewriteDialog = false }) { Text("Hủy") }
      },
    )
  }

  showPreSendWarning?.let { warning ->
    AlertDialog(
      onDismissRequest = { showPreSendWarning = null },
      title = { Text("Kiểm tra trước khi gửi") },
      text = { Text(warning) },
      confirmButton = {
        TextButton(onClick = {
          showPreSendWarning = null
          queuedSendAction = ::executeSend
          pendingSendCountdown = 5
        }) { Text("Vẫn gửi") }
      },
      dismissButton = {
        TextButton(onClick = { showPreSendWarning = null }) { Text("Kiểm tra lại") }
      },
    )
  }
}

private fun resolveInlineAttachment(context: Context, uri: Uri, isImageHint: Boolean): InlineAttachmentItem {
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
