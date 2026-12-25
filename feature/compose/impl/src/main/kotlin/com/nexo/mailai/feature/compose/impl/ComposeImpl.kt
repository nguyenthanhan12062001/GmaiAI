package com.nexo.mailai.feature.compose.impl

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.AppError
import com.nexo.mailai.core.common.EmailValidator
import com.nexo.mailai.core.common.MailSafetyRules
import com.nexo.mailai.core.common.RichTextHtmlCodec
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.EmailTemplateDao
import com.nexo.mailai.core.database.EmailTemplateEntity
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.database.UserPreferencesDataSource
import android.content.Context
import com.nexo.mailai.core.model.ComposeDraft
import com.nexo.mailai.core.model.DraftPreview
import com.nexo.mailai.core.model.EmailTemplate
import com.nexo.mailai.core.model.OutboxItem
import com.nexo.mailai.core.model.PreSendCheckResult
import com.nexo.mailai.core.network.AccountTokenProvider
import com.nexo.mailai.core.network.GmailApiService
import com.nexo.mailai.core.network.GmailDraftRequestDto
import com.nexo.mailai.core.network.GmailDraftSendRequestDto
import com.nexo.mailai.core.network.GmailMimeCodec
import com.nexo.mailai.core.network.GmailSendRequestDto
import com.nexo.mailai.core.network.OutboxAttachmentHelper
import com.nexo.mailai.core.network.toAppError
import com.nexo.mailai.feature.assistant.api.AiTextHelper
import com.nexo.mailai.feature.compose.api.ComposeRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import com.nexo.mailai.feature.inbox.api.MailRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ComposeRepositoryImpl @Inject constructor(
  @ApplicationContext private val appContext: Context,
  private val api: GmailApiService,
  private val tokenProvider: AccountTokenProvider,
  private val accountDao: AccountDao,
  private val mailRepo: MailRepository,
  private val dispatchers: AppDispatchers,
) : ComposeRepository {

  private fun parseEmails(raw: String): List<String> =
    raw.split(',', ';').map { it.trim() }.filter { it.isNotBlank() && '@' in it }

  override suspend fun sendEmail(draft: ComposeDraft): Result<Unit> = runCatchingCancellable {
    val toList = parseEmails(draft.to)
    if (toList.isEmpty()) throw AppError.Validation("Vui lòng nhập ít nhất 1 địa chỉ email người nhận hợp lệ.")
    val ccList = parseEmails(draft.cc)
    val bccList = parseEmails(draft.bcc)
    val accountEmail = accountDao.getAccounts().firstOrNull { it.accountId == draft.accountId }?.email
      ?: throw AppError.AuthExpired()

    val attachments = withContext(dispatchers.io) {
      OutboxAttachmentHelper.readAttachments(appContext, draft.attachmentUris)
    }
    val raw = GmailMimeCodec.buildRfc2822Raw(
      fromEmail = accountEmail,
      to = toList,
      cc = ccList,
      bcc = bccList,
      subject = draft.subject,
      body = draft.body,
      inReplyTo = draft.inReplyToHeader,
      htmlBody = draft.htmlBody,
      attachments = attachments,
    )
    try {
      withContext(dispatchers.io) {
        val token = tokenProvider.getAccessToken(draft.accountId).getOrThrow()
        api.sendMessage(
          "Bearer $token",
          GmailSendRequestDto(
            raw = GmailMimeCodec.encodeBase64Url(raw),
            threadId = draft.replyToThreadId?.takeIf { it.isNotBlank() },
          ),
        )
      }
    } catch (e: Throwable) {
      val mapped = e.toAppError(accountEmail)
      if (mapped is AppError.Network && mapped.code == null) {
        val outboxId = "outbox_${UUID.randomUUID()}"
        val persistedUris = withContext(dispatchers.io) {
          OutboxAttachmentHelper.persistForOutbox(appContext, outboxId, draft.attachmentUris)
        }
        mailRepo.enqueueOutbox(
          OutboxItem(
            id = outboxId,
            accountId = draft.accountId,
            to = toList,
            cc = ccList,
            bcc = bccList,
            subject = draft.subject,
            body = draft.body,
            replyToThreadId = draft.replyToThreadId?.takeIf { it.isNotBlank() },
            inReplyToHeader = draft.inReplyToHeader,
            attachmentUris = persistedUris,
            lastError = "Đang chờ có mạng",
            createdAtMs = System.currentTimeMillis(),
            htmlBody = draft.htmlBody,
          ),
        )
        throw AppError.Network(message = "Không có mạng — đã lưu thư vào Hộp thư đi (Outbox).")
      }
      throw mapped
    }
  }

  override suspend fun saveDraft(draft: ComposeDraft): Result<String> = runCatchingCancellable {
    val accountEmail = accountDao.getAccounts().firstOrNull { it.accountId == draft.accountId }?.email
      ?: throw AppError.AuthExpired()
    val attachments = withContext(dispatchers.io) {
      OutboxAttachmentHelper.readAttachments(appContext, draft.attachmentUris)
    }
    val raw = GmailMimeCodec.buildRfc2822Raw(
      fromEmail = accountEmail,
      to = parseEmails(draft.to).ifEmpty { listOf(accountEmail) },
      cc = parseEmails(draft.cc),
      bcc = parseEmails(draft.bcc),
      subject = draft.subject,
      body = draft.body,
      inReplyTo = draft.inReplyToHeader,
      htmlBody = draft.htmlBody,
      attachments = attachments,
    )
    withContext(dispatchers.io) {
      val token = tokenProvider.getAccessToken(draft.accountId).getOrThrow()
      api.createDraft(
        "Bearer $token",
        GmailDraftRequestDto(GmailSendRequestDto(GmailMimeCodec.encodeBase64Url(raw), draft.replyToThreadId?.takeIf { it.isNotBlank() })),
      ).id
    }
  }

  override suspend fun sendDraft(accountId: String, draftId: String): Result<Unit> = runCatchingCancellable {
    withContext(dispatchers.io) {
      val token = tokenProvider.getAccessToken(accountId).getOrThrow()
      api.sendDraft("Bearer $token", GmailDraftSendRequestDto(draftId))
    }
  }

  override suspend fun getDraftPreview(accountId: String, draftId: String): Result<DraftPreview> = runCatchingCancellable {
    withContext(dispatchers.io) {
      val token = tokenProvider.getAccessToken(accountId).getOrThrow()
      val dto = api.getDraft("Bearer $token", draftId, format = "full")
      val msg = dto.message
      val headers = msg?.payload?.headers.orEmpty()
      val to = headers.firstOrNull { it.name.equals("To", ignoreCase = true) }?.value.orEmpty()
      val cc = headers.firstOrNull { it.name.equals("Cc", ignoreCase = true) }?.value.orEmpty()
      val subject = headers.firstOrNull { it.name.equals("Subject", ignoreCase = true) }?.value.orEmpty()
      val body = msg?.let {
        GmailMimeCodec.toThreadDetail(
          accountId,
          com.nexo.mailai.core.network.GmailThreadDto(id = it.threadId ?: draftId, messages = listOf(it)),
        ).messages.firstOrNull()?.plainText
      }.orEmpty().ifBlank { msg?.snippet.orEmpty() }
      DraftPreview(
        draftId = draftId,
        to = to,
        cc = cc,
        subject = subject,
        bodyPreview = body.take(400),
      )
    }
  }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ComposeBindingsModule {
  @Binds
  @Singleton
  abstract fun bindComposeRepository(impl: ComposeRepositoryImpl): ComposeRepository
}

data class ComposeUiState(
  val isSending: Boolean = false,
  val isAssisting: Boolean = false,
  val aiPreviewText: String? = null,
  val aiErrorMessage: String? = null,
  val isCheckingPreSend: Boolean = false,
  val preSendCheckResult: PreSendCheckResult? = null,
  val message: String? = null,
  val errorMessage: String? = null,
  val savedDraftLabel: String? = null,
  val attachments: List<ComposeAttachmentMeta> = emptyList(),
  val signature: String = "",
  val templates: List<EmailTemplate> = emptyList(),
  val suggestions: List<Pair<String, String>> = emptyList(),
)

@HiltViewModel
class ComposeViewModel @Inject constructor(
  private val composeRepo: ComposeRepository,
  private val mailRepo: MailRepository,
  private val mailDao: MailDao,
  private val templateDao: EmailTemplateDao,
  private val aiTextHelper: AiTextHelper,
  private val prefs: UserPreferencesDataSource,
  private val dispatchers: AppDispatchers,
) : ViewModel() {

  private val _uiState = MutableStateFlow(ComposeUiState())
  val uiState: StateFlow<ComposeUiState> = _uiState.asStateFlow()
  private var aiJob: Job? = null

  fun initAccount(accountId: String) {
    viewModelScope.launch {
      val p = prefs.preferences.first()
      val sig = p.accountSignatures[accountId].orEmpty()
      val templates = runCatching {
        templateDao.getTemplates(accountId).map {
          EmailTemplate(it.id, it.accountId, it.name, it.body, it.shortcut, it.updatedAtMs)
        }
      }.getOrDefault(emptyList())
      _uiState.update { it.copy(signature = sig, templates = templates) }
    }
  }

  fun searchSenders(accountId: String, query: String) {
    if (query.trim().length < 2) {
      _uiState.update { it.copy(suggestions = emptyList()) }
      return
    }
    viewModelScope.launch {
      val hits = withContext(dispatchers.io) {
        runCatching { mailDao.searchSenders(accountId, query.trim(), 5) }.getOrDefault(emptyList())
      }
      _uiState.update { it.copy(suggestions = hits.map { h -> h.senderName to h.senderEmail }.distinctBy { p -> p.second }) }
    }
  }

  fun addAttachment(meta: ComposeAttachmentMeta) {
    _uiState.update { st ->
      if (st.attachments.any { it.uriString == meta.uriString }) st
      else st.copy(attachments = st.attachments + meta)
    }
  }

  fun removeAttachment(uriString: String) {
    _uiState.update { st -> st.copy(attachments = st.attachments.filterNot { it.uriString == uriString }) }
  }

  fun send(draft: ComposeDraft, onSuccess: () -> Unit) {
    viewModelScope.launch {
      _uiState.update { it.copy(isSending = true, errorMessage = null, message = null) }
      val plainBody = RichTextHtmlCodec.toPlainText(draft.body)
      val htmlBody = RichTextHtmlCodec.toHtmlOrNull(draft.body)
      val finalDraft = draft.copy(
        body = plainBody,
        htmlBody = htmlBody,
        attachmentUris = _uiState.value.attachments.map { it.uriString },
      )
      composeRepo.sendEmail(finalDraft)
        .onSuccess {
          _uiState.update { it.copy(isSending = false) }
          onSuccess()
        }
        .onFailure { e ->
          _uiState.update { it.copy(isSending = false, errorMessage = e.localizedMessage) }
        }
    }
  }

  fun scheduleSend(draft: ComposeDraft, scheduledAtMs: Long, onScheduled: () -> Unit) {
    viewModelScope.launch {
      val toList = EmailValidator.parseList(draft.to).filter { EmailValidator.isValid(it) }
      if (toList.isEmpty()) {
        _uiState.update { it.copy(errorMessage = "Vui lòng nhập ít nhất 1 email người nhận hợp lệ.") }
        return@launch
      }
      val item = OutboxItem(
        id = "sched_${UUID.randomUUID()}",
        accountId = draft.accountId,
        to = toList,
        cc = EmailValidator.parseList(draft.cc),
        bcc = EmailValidator.parseList(draft.bcc),
        subject = draft.subject,
        body = RichTextHtmlCodec.toPlainText(draft.body),
        htmlBody = RichTextHtmlCodec.toHtmlOrNull(draft.body),
        replyToThreadId = draft.replyToThreadId?.takeIf { it.isNotBlank() },
        inReplyToHeader = draft.inReplyToHeader,
        attachmentUris = _uiState.value.attachments.map { it.uriString },
        scheduledAtMs = scheduledAtMs,
        createdAtMs = System.currentTimeMillis(),
        lastError = "Đã hẹn giờ gửi",
      )
      mailRepo.enqueueOutbox(item)
        .onSuccess {
          _uiState.update { it.copy(message = "Đã hẹn giờ gửi email.") }
          onScheduled()
        }
        .onFailure { e -> _uiState.update { it.copy(errorMessage = e.localizedMessage) } }
    }
  }

  fun saveDraft(draft: ComposeDraft, silent: Boolean = false) {
    viewModelScope.launch {
      if (!silent) _uiState.update { it.copy(isSending = true, errorMessage = null) }
      val plainBody = RichTextHtmlCodec.toPlainText(draft.body)
      val htmlBody = RichTextHtmlCodec.toHtmlOrNull(draft.body)
      composeRepo.saveDraft(
        draft.copy(
          body = plainBody,
          htmlBody = htmlBody,
          attachmentUris = _uiState.value.attachments.map { it.uriString },
        ),
      )
        .onSuccess {
          val hhmm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
          _uiState.update {
            it.copy(
              isSending = false,
              savedDraftLabel = "Đã lưu nháp lúc $hhmm",
              message = if (silent) it.message else "Đã lưu thư nháp.",
            )
          }
        }
        .onFailure { e ->
          if (!silent) _uiState.update { it.copy(isSending = false, errorMessage = e.localizedMessage) }
        }
    }
  }

  fun saveAsTemplate(accountId: String, name: String, body: String) {
    if (name.isBlank() || body.isBlank()) return
    viewModelScope.launch {
      val now = System.currentTimeMillis()
      val entity = EmailTemplateEntity(safeId("tpl_$now"), accountId, name.trim().take(60), body.trim(), "", now)
      templateDao.upsert(entity)
      val refreshed = templateDao.getTemplates(accountId).map {
        EmailTemplate(it.id, it.accountId, it.name, it.body, it.shortcut, it.updatedAtMs)
      }
      _uiState.update { it.copy(templates = refreshed, message = "Đã lưu mẫu \"${entity.name}\".") }
    }
  }

  fun runAiCoWriter(
    accountId: String,
    replyToThreadId: String?,
    instruction: String,
    subject: String,
    body: String,
  ) {
    aiJob?.cancel()
    aiJob = viewModelScope.launch {
      _uiState.update { it.copy(isAssisting = true, aiErrorMessage = null) }
      val p = prefs.preferences.first()
      val replyContext = if (!replyToThreadId.isNullOrBlank()) {
        withContext(dispatchers.io) {
          runCatching { mailDao.getThread(accountId, replyToThreadId) }.getOrNull()
        }?.let { t ->
          "Ngữ cảnh thư đang trả lời — Từ: ${t.senderName} <${t.senderEmail}>, Tiêu đề: ${t.subject}, Nội dung tóm tắt: ${t.snippet}"
        }
      } else null
      val finalInstruction = if (replyContext != null) "$instruction\n$replyContext" else instruction
      aiTextHelper.assistCompose(finalInstruction, body, subject, p.aiProvider, p.kiloModelId)
        .onSuccess { result ->
          _uiState.update { it.copy(isAssisting = false, aiPreviewText = result, aiErrorMessage = null) }
        }
        .onFailure { e ->
          if (e is kotlinx.coroutines.CancellationException) return@onFailure
          val providerLabel = if (p.aiProvider == com.nexo.mailai.core.model.AiProviderId.KILO_FREE) "Kilo Free" else "Gemini"
          val formatted = MailSafetyRules.formatAiError(null, e.localizedMessage ?: e.message, providerLabel)
          _uiState.update {
            it.copy(
              isAssisting = false,
              aiErrorMessage = "${formatted.title}: ${formatted.message}",
            )
          }
        }
    }
  }

  fun cancelAiCoWriter() {
    aiJob?.cancel()
    aiJob = null
    _uiState.update { it.copy(isAssisting = false) }
  }

  fun updateAiPreview(text: String) {
    _uiState.update { it.copy(aiPreviewText = text) }
  }

  fun clearAiError() {
    _uiState.update { it.copy(aiErrorMessage = null) }
  }

  fun clearAiPreview() {
    aiJob?.cancel()
    aiJob = null
    _uiState.update { it.copy(isAssisting = false, aiPreviewText = null, aiErrorMessage = null) }
  }

  fun runPreSendAiCheck(subject: String, body: String, to: String, cc: String) {
    viewModelScope.launch {
      _uiState.update { it.copy(isCheckingPreSend = true, errorMessage = null, preSendCheckResult = null) }
      val p = prefs.preferences.first()
      aiTextHelper.preSendCheck(
        subject = subject,
        body = RichTextHtmlCodec.toPlainText(body),
        to = to,
        cc = cc,
        attachmentCount = _uiState.value.attachments.size,
        provider = p.aiProvider,
        kiloModelId = p.kiloModelId,
      ).onSuccess { result ->
        _uiState.update { it.copy(isCheckingPreSend = false, preSendCheckResult = result) }
      }.onFailure { e ->
        _uiState.update {
          it.copy(
            isCheckingPreSend = false,
            errorMessage = e.localizedMessage ?: "Không thể kiểm tra email bằng AI.",
          )
        }
      }
    }
  }

  fun clearPreSendCheckResult() {
    _uiState.update { it.copy(preSendCheckResult = null) }
  }
}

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

  // Undo/Redo stack for body edits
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

  // 4.7 Auto-save draft locally after 3s idle when content changes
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

        // Borderless Subject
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

        // Compact AI Co-Writer & utility chip strip
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
          AssistChip(
            onClick = { showAiSheet = true },
            leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) },
            label = { Text("Trợ lý AI") },
            modifier = Modifier.testTag("compose_ai_chip"),
          )
          AssistChip(
            onClick = {
              viewModel.runPreSendAiCheck(
                subject = subject,
                body = body,
                to = effectiveTo().joinToString(", "),
                cc = effectiveCc().joinToString(", "),
              )
            },
            enabled = !state.isCheckingPreSend && (subject.isNotBlank() || body.isNotBlank()),
            leadingIcon = {
              if (state.isCheckingPreSend) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
              } else {
                Icon(Icons.Filled.FactCheck, contentDescription = null, modifier = Modifier.size(16.dp))
              }
            },
            label = { Text(if (state.isCheckingPreSend) "Đang kiểm tra…" else "Kiểm tra AI") },
            modifier = Modifier.testTag("compose_presend_check_chip"),
          )
          FilterChip(
            selected = showRichToolbar,
            onClick = { showRichToolbar = !showRichToolbar },
            label = { Text("Định dạng Aa") },
          )
          if (state.signature.isNotBlank()) {
            FilterChip(
              selected = includeSignature,
              onClick = { includeSignature = !includeSignature },
              label = { Text("Chữ ký") },
            )
          }
          if (undoStack.isNotEmpty()) {
            IconButton(
              onClick = {
                val prev = undoStack.lastOrNull() ?: return@IconButton
                undoStack = undoStack.dropLast(1)
                redoStack = redoStack + body
                body = prev
              },
              modifier = Modifier.testTag("compose_undo_button"),
            ) {
              Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Hoàn tác", modifier = Modifier.size(18.dp))
            }
          }
          if (redoStack.isNotEmpty()) {
            IconButton(
              onClick = {
                val next = redoStack.lastOrNull() ?: return@IconButton
                redoStack = redoStack.dropLast(1)
                undoStack = undoStack + body
                body = next
              },
              modifier = Modifier.testTag("compose_redo_button"),
            ) {
              Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Làm lại", modifier = Modifier.size(18.dp))
            }
          }
        }

        // G3 Instant 0-token heuristic warning banner
        val instantWarning = remember(subject, body, state.attachments.size) {
          MailSafetyRules.missingAttachmentWarning(subject, body, state.attachments.isNotEmpty())
        }
        if (instantWarning != null) {
          Surface(
            color = MaterialTheme.colorScheme.tertiaryContainer,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 4.dp)
              .testTag("compose_missing_attachment_banner"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
              Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text(
                text = instantWarning,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f),
              )
              TextButton(onClick = { docPicker.launch(arrayOf("*/*")) }) {
                Text("Đính kèm")
              }
            }
          }
        }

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

        // Borderless Body filling remaining height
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

  if (showAiSheet) {
    AiCoWriterBottomSheet(
      isAssisting = state.isAssisting,
      hasExistingBody = body.isNotBlank(),
      isReplying = !replyToThreadId.isNullOrBlank(),
      previewText = state.aiPreviewText,
      errorMessage = state.aiErrorMessage,
      selectedTone = aiTone,
      selectedLength = aiLength,
      onSelectTone = { aiTone = it },
      onSelectLength = { aiLength = it },
      canUndo = undoStack.isNotEmpty(),
      canRedo = redoStack.isNotEmpty(),
      onUndo = {
        val prev = undoStack.lastOrNull() ?: return@AiCoWriterBottomSheet
        undoStack = undoStack.dropLast(1)
        redoStack = redoStack + body
        body = prev
      },
      onRedo = {
        val next = redoStack.lastOrNull() ?: return@AiCoWriterBottomSheet
        redoStack = redoStack.dropLast(1)
        undoStack = undoStack + body
        body = next
      },
      onRunPrompt = { inst ->
        viewModel.runAiCoWriter(accountId, replyToThreadId, inst, subject, body)
      },
      onCancelAssist = viewModel::cancelAiCoWriter,
      onPreviewChange = viewModel::updateAiPreview,
      onClearError = viewModel::clearAiError,
      onApplyReplace = { text ->
        setBodyWithUndo(text, forceSnapshot = true)
        viewModel.clearAiPreview()
        showAiSheet = false
      },
      onApplyAppend = { text ->
        setBodyWithUndo(if (body.isBlank()) text else "${body.trimEnd()}\n\n$text", forceSnapshot = true)
        viewModel.clearAiPreview()
        showAiSheet = false
      },
      onDismiss = { viewModel.clearAiPreview(); showAiSheet = false },
    )
  }

  if (showScheduleDialog) {
    ScheduleSendDialog(
      onSchedule = { ts ->
        showScheduleDialog = false
        viewModel.scheduleSend(buildDraft(), ts, onSent)
      },
      onDismiss = { showScheduleDialog = false },
    )
  }

  if (showTemplatePicker) {
    AlertDialog(
      onDismissRequest = { showTemplatePicker = false },
      title = { Text("Chèn mẫu email") },
      text = {
        if (state.templates.isEmpty()) {
          Text("Chưa có mẫu nào. Bạn có thể tạo mẫu trong Cài đặt hoặc chọn \"Lưu làm mẫu\".", style = MaterialTheme.typography.bodySmall)
        } else {
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            state.templates.forEach { tpl ->
              Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().clickable {
                  setBodyWithUndo(if (body.isBlank()) tpl.body else "${body.trimEnd()}\n\n${tpl.body}")
                  showTemplatePicker = false
                },
              ) {
                Column(modifier = Modifier.padding(10.dp)) {
                  Text(tpl.name, style = MaterialTheme.typography.titleSmall)
                  Text(tpl.body.take(80), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
              }
            }
          }
        }
      },
      confirmButton = {},
      dismissButton = { TextButton(onClick = { showTemplatePicker = false }) { Text("Đóng") } },
    )
  }

  if (showSaveTemplateDialog) {
    var tplName by remember { mutableStateOf(subject.take(40)) }
    AlertDialog(
      onDismissRequest = { showSaveTemplateDialog = false },
      title = { Text("Lưu làm mẫu email") },
      text = { OutlinedTextField(value = tplName, onValueChange = { tplName = it }, label = { Text("Tên mẫu") }, singleLine = true) },
      confirmButton = {
        TextButton(onClick = {
          viewModel.saveAsTemplate(accountId, tplName, body)
          showSaveTemplateDialog = false
        }) { Text("Lưu") }
      },
      dismissButton = { TextButton(onClick = { showSaveTemplateDialog = false }) { Text("Hủy") } },
    )
  }

  preSendWarning?.let { warning ->
    AlertDialog(
      onDismissRequest = { preSendWarning = null },
      title = { Text("Kiểm tra trước khi gửi") },
      text = { Text(warning) },
      confirmButton = {
        TextButton(onClick = {
          preSendWarning = null
          viewModel.send(buildDraft(), onSent)
        }) { Text("Vẫn gửi") }
      },
      dismissButton = {
        TextButton(onClick = { preSendWarning = null }) { Text("Quay lại") }
      },
    )
  }

  state.preSendCheckResult?.let { res ->
    AlertDialog(
      onDismissRequest = viewModel::clearPreSendCheckResult,
      icon = {
        Icon(
          imageVector = if (res.ok && res.warnings.isEmpty()) Icons.Filled.FactCheck else Icons.Filled.WarningAmber,
          contentDescription = null,
          tint = if (res.ok && res.warnings.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
      },
      title = { Text(if (res.ok && res.warnings.isEmpty()) "Email sẵn sàng gửi" else "Lưu ý trước khi gửi") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          if (res.warnings.isEmpty()) {
            Text("Không phát hiện lỗi đính kèm, giọng điệu, người nhận hoặc rò rỉ dữ liệu nhạy cảm.")
          } else {
            res.warnings.forEach { w ->
              Text("• $w", style = MaterialTheme.typography.bodySmall)
            }
          }
          if (res.suggestion.isNotBlank()) {
            Text(
              text = "Gợi ý: ${res.suggestion}",
              style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }
      },
      confirmButton = {
        TextButton(onClick = {
          viewModel.clearPreSendCheckResult()
          viewModel.send(buildDraft(), onSent)
        }) { Text("Vẫn gửi") }
      },
      dismissButton = {
        TextButton(onClick = viewModel::clearPreSendCheckResult) { Text("Sửa tiếp") }
      },
    )
  }

  if (showExitDialog) {
    AlertDialog(
      onDismissRequest = { showExitDialog = false },
      title = { Text("Thay đổi chưa lưu") },
      text = { Text("Bạn muốn lưu email này vào Thư nháp trước khi thoát không?") },
      confirmButton = {
        TextButton(onClick = {
          showExitDialog = false
          viewModel.saveDraft(buildDraft())
          onBack()
        }) { Text("Lưu nháp") }
      },
      dismissButton = {
        Row {
          TextButton(onClick = { showExitDialog = false; onBack() }) { Text("Hủy bỏ", color = MaterialTheme.colorScheme.error) }
          TextButton(onClick = { showExitDialog = false }) { Text("Tiếp tục soạn") }
        }
      },
    )
  }
}
