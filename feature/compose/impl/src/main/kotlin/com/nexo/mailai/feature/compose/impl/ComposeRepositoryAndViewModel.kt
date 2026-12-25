package com.nexo.mailai.feature.compose.impl

import android.content.Context
import androidx.lifecycle.ViewModel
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
import com.nexo.mailai.feature.inbox.api.MailRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Job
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
