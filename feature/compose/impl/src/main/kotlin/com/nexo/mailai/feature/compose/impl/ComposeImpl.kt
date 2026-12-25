package com.nexo.mailai.feature.compose.impl

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexo.mailai.core.common.EmailValidator
import com.nexo.mailai.core.common.MailSafetyRules
import com.nexo.mailai.core.common.RichTextHtmlCodec
import com.nexo.mailai.core.model.ComposeDraft
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposeScreen(
  accountId: String,
  initialTo: String = "",
  initialSubject: String = "",
  initialBody: String = "",
  replyToThreadId: String? = null,
  inReplyToHeader: String? = null,
  initialAttachmentUris: List<String> = emptyList(),
  onBack: () -> Unit,
  onSent: () -> Unit,
  viewModel: ComposeViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current

  LaunchedEffect(accountId, initialAttachmentUris) {
    viewModel.initAccount(accountId)
    initialAttachmentUris.forEach { uriStr ->
      if (uriStr.isNotBlank()) viewModel.addAttachment(resolveAttachmentMeta(context, uriStr))
    }
  }

  var toList by remember { mutableStateOf(EmailValidator.parseList(initialTo)) }
  var toInput by remember { mutableStateOf("") }
  var ccList by remember { mutableStateOf<List<String>>(emptyList()) }
  var ccInput by remember { mutableStateOf("") }
  var bccList by remember { mutableStateOf<List<String>>(emptyList()) }
  var bccInput by remember { mutableStateOf("") }
  var showCcBcc by remember { mutableStateOf(false) }

  var subject by remember { mutableStateOf(initialSubject) }
  var body by remember { mutableStateOf(initialBody) }
  var includeSignature by remember { mutableStateOf(true) }
  var showRichToolbar by remember { mutableStateOf(false) }

  var undoStack by remember { mutableStateOf<List<String>>(emptyList()) }
  var redoStack by remember { mutableStateOf<List<String>>(emptyList()) }

  var showMenu by remember { mutableStateOf(false) }
  var showAiSheet by remember { mutableStateOf(false) }
  var aiTone by remember { mutableStateOf("Trung lập") }
  var aiLength by remember { mutableStateOf("Vừa") }
  var showScheduleDialog by remember { mutableStateOf(false) }
  var showTemplatePicker by remember { mutableStateOf(false) }
  var showSaveTemplateDialog by remember { mutableStateOf(false) }
  var showExitDialog by remember { mutableStateOf(false) }
  var preSendWarning by remember { mutableStateOf<String?>(null) }

  fun pushUndoSnapshot(snapshot: String = body) {
    if (undoStack.lastOrNull() == snapshot) return
    undoStack = (undoStack + snapshot).takeLast(15)
    redoStack = emptyList()
  }

  fun setBodyWithUndo(newBody: String, forceSnapshot: Boolean = false) {
    if (newBody == body) return
    val deltaLen = kotlin.math.abs(newBody.length - body.length)
    val boundary = forceSnapshot || body.isEmpty() || deltaLen > 8 ||
      newBody.endsWith('\n') || (newBody.endsWith(' ') && !body.endsWith(' '))
    if (boundary) pushUndoSnapshot(body)
    body = newBody
  }

  fun effectiveTo(): List<String> = (toList + EmailValidator.parseList(toInput)).distinct()
  fun effectiveCc(): List<String> = (ccList + EmailValidator.parseList(ccInput)).distinct()
  fun effectiveBcc(): List<String> = (bccList + EmailValidator.parseList(bccInput)).distinct()
  fun effectiveBody(): String {
    val sig = state.signature.trim()
    return if (includeSignature && sig.isNotEmpty() && !body.contains(sig)) {
      if (body.isBlank()) "\n\n--\n$sig" else "${body.trimEnd()}\n\n--\n$sig"
    } else body
  }

  fun buildDraft() = ComposeDraft(
    accountId = accountId,
    to = effectiveTo().joinToString(", "),
    cc = effectiveCc().joinToString(", "),
    bcc = effectiveBcc().joinToString(", "),
    subject = subject,
    body = effectiveBody(),
    replyToThreadId = replyToThreadId,
    inReplyToHeader = inReplyToHeader,
  )

  val isDirty = remember(toList, toInput, ccList, bccList, subject, body, state.attachments) {
    (toList.joinToString(", ") != EmailValidator.parseList(initialTo).joinToString(", ")) ||
      toInput.isNotBlank() || ccList.isNotEmpty() || bccList.isNotEmpty() ||
      subject != initialSubject || body != initialBody || state.attachments.isNotEmpty()
  }

  LaunchedEffect(subject, body, toList) {
    if (!isDirty || body.isBlank() && subject.isBlank()) return@LaunchedEffect
    delay(3_000L)
    viewModel.saveDraft(buildDraft(), silent = true)
  }

  val handleBack: () -> Unit = {
    if (isDirty) showExitDialog = true else onBack()
  }
  BackHandler(onBack = handleBack)

  val triggerSend: () -> Unit = {
    val missingAttachmentHint = MailSafetyRules.missingAttachmentWarning(subject, body, state.attachments.isNotEmpty())
    val blankSubject = subject.isBlank()
    when {
      blankSubject -> preSendWarning = "Email chưa có tiêu đề. Bạn vẫn muốn gửi chứ?"
      missingAttachmentHint != null -> preSendWarning = "$missingAttachmentHint Vẫn gửi?"
      else -> viewModel.send(buildDraft(), onSent)
    }
  }

  val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
    uri?.toString()?.let { viewModel.addAttachment(resolveAttachmentMeta(context, it)) }
  }
  val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    uri?.toString()?.let { viewModel.addAttachment(resolveAttachmentMeta(context, it)) }
  }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    topBar = {
      TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        navigationIcon = {
          IconButton(onClick = handleBack, modifier = Modifier.testTag("compose_back_button")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Đóng")
          }
        },
        title = {
          Column {
            Text(if (replyToThreadId != null) "Trả lời" else "Soạn thư", style = MaterialTheme.typography.titleMedium)
            state.savedDraftLabel?.let { lbl ->
              Text(lbl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        },
        actions = {
          IconButton(onClick = { docPicker.launch(arrayOf("*/*")) }) {
            Icon(Icons.Filled.AttachFile, contentDescription = "Đính kèm tệp")
          }
          IconButton(onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
            Icon(Icons.Filled.Image, contentDescription = "Đính kèm ảnh")
          }
          Button(
            onClick = triggerSend,
            enabled = !state.isSending,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.padding(end = 4.dp).testTag("compose_send_button"),
          ) {
            if (state.isSending) {
              CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            } else {
              Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Gửi")
            }
          }
          Box {
            IconButton(onClick = { showMenu = true }) {
              Icon(Icons.Filled.MoreVert, contentDescription = "Tùy chọn khác")
            }
            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
              DropdownMenuItem(text = { Text("Hẹn giờ gửi") }, onClick = { showMenu = false; showScheduleDialog = true })
              DropdownMenuItem(text = { Text("Lưu nháp") }, onClick = { showMenu = false; viewModel.saveDraft(buildDraft()) })
              DropdownMenuItem(text = { Text("Chèn mẫu") }, onClick = { showMenu = false; showTemplatePicker = true })
              DropdownMenuItem(text = { Text("Lưu làm mẫu") }, onClick = { showMenu = false; showSaveTemplateDialog = true })
            }
          }
        },
      )
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .imePadding(),
    ) {
      Column(
        modifier = Modifier
          .weight(1f)
          .verticalScroll(rememberScrollState()),
      ) {
        RecipientChipsRow(
          label = "Đến",
          recipients = toList,
          inputText = toInput,
          suggestions = state.suggestions,
          onInputChange = {
            toInput = it
            viewModel.searchSenders(accountId, it)
          },
          onAddRecipient = { email -> if (email !in toList) toList = toList + email },
          onRemoveRecipient = { email -> toList = toList - email },
          trailing = {
            IconButton(onClick = { showCcBcc = !showCcBcc }) {
              Icon(
                imageVector = if (showCcBcc) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = "Hiện/ẩn Cc và Bcc",
              )
            }
          },
          inputTestTag = "compose_to_input",
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        AnimatedVisibility(visible = showCcBcc || ccList.isNotEmpty() || bccList.isNotEmpty()) {
          Column {
            RecipientChipsRow(
              label = "Cc",
              recipients = ccList,
              inputText = ccInput,
              suggestions = state.suggestions,
              onInputChange = { ccInput = it; viewModel.searchSenders(accountId, it) },
              onAddRecipient = { email -> if (email !in ccList) ccList = ccList + email },
              onRemoveRecipient = { email -> ccList = ccList - email },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            RecipientChipsRow(
              label = "Bcc",
              recipients = bccList,
              inputText = bccInput,
              suggestions = state.suggestions,
              onInputChange = { bccInput = it; viewModel.searchSenders(accountId, it) },
              onAddRecipient = { email -> if (email !in bccList) bccList = bccList + email },
              onRemoveRecipient = { email -> bccList = bccList - email },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          }
        }

        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
          if (subject.isEmpty()) {
            Text("Tiêu đề", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f))
          }
          BasicTextField(
            value = subject,
            onValueChange = { subject = it },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
              color = MaterialTheme.colorScheme.onSurface,
              fontWeight = FontWeight.Medium,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth().testTag("compose_subject_input"),
          )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        val instantWarning = remember(subject, body, state.attachments.size) {
          MailSafetyRules.missingAttachmentWarning(subject, body, state.attachments.isNotEmpty())
        }
        ComposeToolbarStrip(
          isCheckingPreSend = state.isCheckingPreSend,
          canRunPreSendCheck = subject.isNotBlank() || body.isNotBlank(),
          showRichToolbar = showRichToolbar,
          hasSignature = state.signature.isNotBlank(),
          includeSignature = includeSignature,
          canUndo = undoStack.isNotEmpty(),
          canRedo = redoStack.isNotEmpty(),
          instantWarning = instantWarning,
          onOpenAiSheet = { showAiSheet = true },
          onRunPreSendCheck = {
            viewModel.runPreSendAiCheck(
              subject = subject,
              body = body,
              to = effectiveTo().joinToString(", "),
              cc = effectiveCc().joinToString(", "),
            )
          },
          onToggleRichToolbar = { showRichToolbar = !showRichToolbar },
          onToggleSignature = { includeSignature = !includeSignature },
          onUndo = {
            val prev = undoStack.lastOrNull() ?: return@ComposeToolbarStrip
            undoStack = undoStack.dropLast(1)
            redoStack = redoStack + body
            body = prev
          },
          onRedo = {
            val next = redoStack.lastOrNull() ?: return@ComposeToolbarStrip
            redoStack = redoStack.dropLast(1)
            undoStack = undoStack + body
            body = next
          },
          onAttachFile = { docPicker.launch(arrayOf("*/*")) },
        )

        if (state.errorMessage != null) {
          Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(state.errorMessage.orEmpty(), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
          }
        }
        if (state.message != null) {
          Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(state.message.orEmpty(), color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
          }
        }

        VisualAttachmentStrip(attachments = state.attachments, onRemove = viewModel::removeAttachment)

        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
          if (body.isEmpty()) {
            Text("Soạn nội dung email…", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
          }
          BasicTextField(
            value = body,
            onValueChange = { setBodyWithUndo(it) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 340.dp)
              .testTag("compose_body_input"),
          )
        }

        if (includeSignature && state.signature.isNotBlank()) {
          Text(
            text = "--\n${state.signature}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
          )
        }
      }

      if (showRichToolbar) {
        RichTextToolbar(
          onWrap = { pre, suf -> setBodyWithUndo(body + if (body.isEmpty() || body.endsWith(" ") || body.endsWith("\n")) "$pre$suf" else " $pre$suf") },
          onPrefixLine = { pre -> setBodyWithUndo(if (body.isEmpty() || body.endsWith("\n")) "$body$pre" else "$body\n$pre") },
          onClearFormatting = { setBodyWithUndo(RichTextHtmlCodec.toPlainText(body)) },
          onInsertLink = { label, url -> setBodyWithUndo("$body [$label]($url)") },
        )
      }
    }
  }

  ComposeDialogsHost(
    accountId = accountId,
    replyToThreadId = replyToThreadId,
    subject = subject,
    body = body,
    state = state,
    showAiSheet = showAiSheet,
    onDismissAiSheet = { showAiSheet = false },
    aiTone = aiTone,
    aiLength = aiLength,
    onSelectTone = { aiTone = it },
    onSelectLength = { aiLength = it },
    canUndo = undoStack.isNotEmpty(),
    canRedo = redoStack.isNotEmpty(),
    onUndo = {
      val prev = undoStack.lastOrNull() ?: return@ComposeDialogsHost
      undoStack = undoStack.dropLast(1)
      redoStack = redoStack + body
      body = prev
    },
    onRedo = {
      val next = redoStack.lastOrNull() ?: return@ComposeDialogsHost
      redoStack = redoStack.dropLast(1)
      undoStack = undoStack + body
      body = next
    },
    onSetBodyWithUndo = ::setBodyWithUndo,
    showScheduleDialog = showScheduleDialog,
    onDismissScheduleDialog = { showScheduleDialog = false },
    showTemplatePicker = showTemplatePicker,
    onDismissTemplatePicker = { showTemplatePicker = false },
    showSaveTemplateDialog = showSaveTemplateDialog,
    onDismissSaveTemplateDialog = { showSaveTemplateDialog = false },
    preSendWarning = preSendWarning,
    onDismissPreSendWarning = { preSendWarning = null },
    showExitDialog = showExitDialog,
    onDismissExitDialog = { showExitDialog = false },
    buildDraft = ::buildDraft,
    viewModel = viewModel,
    onBack = onBack,
    onSent = onSent,
  )
}
