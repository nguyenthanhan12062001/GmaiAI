package com.nexo.mailai.feature.assistant.impl

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.common.EmailValidator
import com.nexo.mailai.core.common.MailSafetyRules
import com.nexo.mailai.core.designsystem.MailAiPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Upgraded inline email composer embedded inside an AI reply (Items 5.1–5.6):
 * lifted edit state, collapsible Cc/Bcc with chips & autocomplete, inline AI rewriter with Undo,
 * direct attachments, reply badge + signature toggle, smart pre-send check & 5s Undo Send.
 */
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
      InlineDraftHeaderBar(
        keyId = keyId,
        headerLabel = headerLabel,
        isSent = isSent,
        isDirty = isDirty,
        replyContextSubject = replyContextSubject,
        isBusy = status.isBusy,
        pendingSendCountdown = pendingSendCountdown,
        onOpenCompose = onOpenCompose?.let { cb ->
          { cb(current.to.trim(), current.subject.trim(), composeFinalBody()) }
        },
      )

      if (isRewriting) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
      } else {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
      }

      InlineDraftRecipientsSection(
        keyId = keyId,
        current = current,
        isSent = isSent,
        readOnly = status.isBusy || pendingSendCountdown > 0,
        showCcBcc = showCcBcc,
        onToggleCcBcc = { showCcBcc = !showCcBcc },
        activeRecipientField = activeRecipientField,
        onActiveFieldChange = { activeRecipientField = it },
        senderSuggestions = senderSuggestions,
        onQuerySenders = onQuerySenders,
        onUpdateState = ::updateState,
        onClearLocalError = { localError = null },
      )

      HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        modifier = Modifier.padding(horizontal = 14.dp),
      )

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

      InlineDraftAttachmentsStrip(
        attachments = current.attachments,
        isSent = isSent,
        onRemove = { uri ->
          updateState(current.copy(attachments = current.attachments.filterNot { it.uri == uri }))
        },
      )

      if (!isSent && onAiRewrite != null) {
        InlineDraftAiRewriteStrip(
          hasUndo = current.undoStack.isNotEmpty(),
          isRewriting = isRewriting,
          isBusy = status.isBusy,
          onUndo = {
            val prev = current.undoStack.last()
            updateState(current.copy(body = prev, undoStack = current.undoStack.dropLast(1)))
          },
          onQuickRewrite = ::runRewrite,
          onOpenCustomRewrite = { showCustomRewriteDialog = true },
        )
      }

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

      InlineDraftFooterBar(
        keyId = keyId,
        toDisplay = current.to,
        isSent = isSent,
        sentAtMs = sentAtMs,
        isApprovalMode = isApprovalMode,
        denyMode = denyMode,
        isBusy = status.isBusy,
        isRewriting = isRewriting,
        pendingSendCountdown = pendingSendCountdown,
        hasSaveAction = onSaveDraftWithExtras != null || onSaveDraft != null,
        hasCancelApproval = onCancelApproval != null,
        onPickDoc = { docPicker.launch(arrayOf("*/*")) },
        onPickImage = { imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onCancelApprovalClick = {
          if (denyMode) onCancelApproval?.invoke(denyNote.trim()) else denyMode = true
        },
        onSaveClick = {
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
        onSendClick = ::triggerSendWithGuard,
        onOpenSentThread = onOpenSentThread,
      )
    }
  }

  InlineDraftDialogs(
    showCustomRewriteDialog = showCustomRewriteDialog,
    customRewritePrompt = customRewritePrompt,
    onCustomPromptChange = { customRewritePrompt = it },
    onDismissCustomRewrite = { showCustomRewriteDialog = false },
    onSubmitCustomRewrite = {
      val p = customRewritePrompt.trim()
      showCustomRewriteDialog = false
      customRewritePrompt = ""
      if (p.isNotEmpty()) runRewrite(p)
    },
    preSendWarning = showPreSendWarning,
    onDismissPreSendWarning = { showPreSendWarning = null },
    onConfirmSendWithWarning = {
      showPreSendWarning = null
      queuedSendAction = ::executeSend
      pendingSendCountdown = 5
    },
  )
}
