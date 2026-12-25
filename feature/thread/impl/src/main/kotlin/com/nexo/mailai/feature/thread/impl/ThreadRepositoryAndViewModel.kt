package com.nexo.mailai.feature.thread.impl

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.FollowUpState
import com.nexo.mailai.core.common.MailSafetyRules
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.EmailTemplateDao
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.database.ThreadAiCacheDao
import com.nexo.mailai.core.database.ThreadAiCacheEntity
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.model.EmailTemplate
import com.nexo.mailai.core.model.MailAttachment
import com.nexo.mailai.core.model.MailMessage
import com.nexo.mailai.core.model.PhishingAssessment
import com.nexo.mailai.core.model.SmartCardData
import com.nexo.mailai.core.model.SmartReplySuggestion
import com.nexo.mailai.core.model.ThreadDetail
import com.nexo.mailai.core.network.AccountTokenProvider
import com.nexo.mailai.core.network.GmailApiService
import com.nexo.mailai.core.network.GmailMimeCodec
import com.nexo.mailai.core.network.toAppError
import com.nexo.mailai.feature.assistant.api.AiTextHelper
import com.nexo.mailai.feature.inbox.api.MailRepository
import com.nexo.mailai.feature.thread.api.ThreadRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ThreadRepositoryImpl @Inject constructor(
  private val api: GmailApiService,
  private val tokenProvider: AccountTokenProvider,
  private val mailDao: MailDao,
  private val dispatchers: AppDispatchers,
) : ThreadRepository {

  override suspend fun getThreadDetail(accountId: String, threadId: String): Result<ThreadDetail> =
    runCatchingCancellable {
      withContext(dispatchers.io) {
        val token = tokenProvider.getAccessToken(accountId).getOrThrow()
        val dto = try {
          api.getThread("Bearer $token", threadId)
        } catch (e: Throwable) {
          throw e.toAppError()
        }
        val cached = mailDao.getThread(accountId, threadId)
        GmailMimeCodec.toThreadDetail(accountId, dto).copy(
          cachedAiSummary = cached?.cachedAiSummary,
          cachedAiSummaryAtMs = cached?.cachedAiSummaryAtMs ?: 0L,
        )
      }
    }

  override suspend fun saveCachedAiSummary(accountId: String, threadId: String, summary: String): Result<Unit> =
    runCatchingCancellable {
      mailDao.saveAiSummary(accountId, threadId, summary, System.currentTimeMillis())
    }

  override suspend fun downloadAttachment(
    accountId: String,
    messageId: String,
    attachmentId: String,
  ): Result<ByteArray> = runCatchingCancellable {
    withContext(dispatchers.io) {
      val token = tokenProvider.getAccessToken(accountId).getOrThrow()
      val dto = try {
        api.getAttachment("Bearer $token", messageId, attachmentId)
      } catch (e: Throwable) {
        throw e.toAppError()
      }
      GmailMimeCodec.decodeBase64UrlBytes(dto.data)
    }
  }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ThreadBindingsModule {
  @Binds
  @Singleton
  abstract fun bindThreadRepository(impl: ThreadRepositoryImpl): ThreadRepository
}

data class ThreadUiState(
  val isLoading: Boolean = true,
  val thread: ThreadDetail? = null,
  val summaryText: String? = null,
  val isSummarizing: Boolean = false,
  val summaryError: String? = null,
  val errorMessage: String? = null,
  val quickTemplates: List<EmailTemplate> = emptyList(),
  val downloadingAttachmentId: String? = null,
  val unsubscribing: Boolean = false,
  val unsubscribed: Boolean = false,
  // G1 Phishing
  val phishingAssessment: PhishingAssessment? = null,
  val isCheckingPhishing: Boolean = false,
  // G2 Smart Card
  val smartCard: SmartCardData? = null,
  val isExtractingCard: Boolean = false,
  // G4 Smart Replies
  val aiSmartReplies: List<SmartReplySuggestion> = emptyList(),
  val isLoadingSmartReplies: Boolean = false,
  // G6 Follow-up state
  val followUpState: FollowUpState? = null,
  // G8 Inline Translate
  val needsTranslation: Boolean = false,
  val translatedBody: String? = null,
  val isTranslating: Boolean = false,
  val showTranslated: Boolean = false,
  val translateError: String? = null,
)

private object ThreadAiCacheKinds {
  const val PHISHING = "phishing"
  const val SMART_CARD = "smart_card"
  const val SMART_REPLIES = "smart_replies"
  const val TRANSLATE = "translate"
}

@HiltViewModel
class ThreadViewModel @Inject constructor(
  private val threadRepo: ThreadRepository,
  private val mailRepo: MailRepository,
  private val aiTextHelper: AiTextHelper,
  private val prefs: UserPreferencesDataSource,
  private val templateDao: EmailTemplateDao,
  private val accountDao: AccountDao,
  private val threadAiCacheDao: ThreadAiCacheDao,
  private val okHttpClient: OkHttpClient,
  private val dispatchers: AppDispatchers,
) : ViewModel() {

  private val json = Json { ignoreUnknownKeys = true }
  private val _uiState = MutableStateFlow(ThreadUiState())
  val uiState: StateFlow<ThreadUiState> = _uiState.asStateFlow()
  private var activeThreadId: String? = null
  private var activeLastMsgKey: String = ""

  fun load(accountId: String, threadId: String) {
    activeThreadId = threadId
    viewModelScope.launch {
      _uiState.update {
        it.copy(
          isLoading = true,
          errorMessage = null,
          unsubscribed = false,
          phishingAssessment = null,
          smartCard = null,
          aiSmartReplies = emptyList(),
          followUpState = null,
          needsTranslation = false,
          translatedBody = null,
          showTranslated = false,
          translateError = null,
        )
      }
      val templates = runCatching {
        templateDao.getTemplates(accountId).map {
          EmailTemplate(it.id, it.accountId, it.name, it.body, it.shortcut, it.updatedAtMs)
        }
      }.getOrDefault(emptyList())
      val accountEmail = runCatching {
        accountDao.getAccounts().firstOrNull { it.accountId == accountId }?.email.orEmpty()
      }.getOrDefault("")
      threadRepo.getThreadDetail(accountId, threadId)
        .onSuccess { detail ->
          if (activeThreadId != threadId) return@onSuccess
          val lastMsg = detail.messages.lastOrNull()
          val lastMsgKey = "${lastMsg?.messageId.orEmpty()}:${detail.messages.size}"
          activeLastMsgKey = lastMsgKey
          val hasUnsub = !detail.unsubscribeUrl.isNullOrBlank() || !detail.unsubscribeMailto.isNullOrBlank()
          val heuristicPhishing = lastMsg?.let {
            val h = MailSafetyRules.assessPhishingHeuristic(
              fromEmail = it.fromEmail,
              replyToEmail = it.replyToEmail,
              subject = detail.subject,
              body = it.plainText,
            )
            if (h.riskLevel == "safe") null else PhishingAssessment(
              riskLevel = h.riskLevel,
              reasons = h.reasons,
              source = "heuristic",
            )
          }
          val followUp = lastMsg?.let {
            MailSafetyRules.classifyFollowUp(
              lastSenderEmail = it.fromEmail,
              accountEmail = accountEmail,
              lastTimestampMs = it.dateMs,
              hasUnsubscribe = hasUnsub,
            )
          }
          val needsTranslate = lastMsg != null && MailSafetyRules.needsVietnameseTranslation(lastMsg.plainText)
          _uiState.update {
            it.copy(
              isLoading = false,
              thread = detail,
              summaryText = detail.cachedAiSummary,
              quickTemplates = templates,
              phishingAssessment = heuristicPhishing,
              followUpState = followUp,
              needsTranslation = needsTranslate,
            )
          }
          mailRepo.setUnread(accountId, threadId, false)
          if (lastMsg != null) {
            hydrateAiCachesAndAutoAnalyze(accountId, detail, lastMsg, lastMsgKey, hasUnsub)
          }
        }
        .onFailure { e ->
          _uiState.update { it.copy(isLoading = false, errorMessage = e.localizedMessage ?: "Không thể tải nội dung thư.") }
        }
    }
  }

  private fun hydrateAiCachesAndAutoAnalyze(
    accountId: String,
    detail: ThreadDetail,
    lastMsg: MailMessage,
    lastMsgKey: String,
    hasUnsub: Boolean,
  ) {
    viewModelScope.launch {
      val threadId = detail.threadId
      val p = prefs.preferences.first()

      val cachedPhishing = readCache(accountId, threadId, ThreadAiCacheKinds.PHISHING, lastMsgKey)
      if (cachedPhishing != null) {
        runCatching { json.decodeFromString<PhishingAssessment>(cachedPhishing) }.getOrNull()?.let { parsed ->
          if (activeThreadId == threadId) _uiState.update { it.copy(phishingAssessment = parsed) }
        }
      }

      val cachedTranslate = readCache(accountId, threadId, ThreadAiCacheKinds.TRANSLATE, lastMsgKey)
      if (!cachedTranslate.isNullOrBlank() && activeThreadId == threadId) {
        _uiState.update { it.copy(translatedBody = cachedTranslate) }
      }

      val cachedCard = readCache(accountId, threadId, ThreadAiCacheKinds.SMART_CARD, lastMsgKey)
      if (cachedCard != null) {
        runCatching { json.decodeFromString<SmartCardData>(cachedCard) }.getOrNull()?.let { card ->
          if (activeThreadId == threadId && card.type != "none") {
            _uiState.update { it.copy(smartCard = card) }
          }
        }
      } else if (MailSafetyRules.detectSmartCardCandidate(detail.subject, lastMsg.plainText)) {
        _uiState.update { it.copy(isExtractingCard = true) }
        aiTextHelper.extractSmartCard(detail, p.aiProvider, p.kiloModelId)
          .onSuccess { card ->
            writeCache(accountId, threadId, ThreadAiCacheKinds.SMART_CARD, lastMsgKey, json.encodeToString(card))
            if (activeThreadId == threadId) {
              _uiState.update { it.copy(isExtractingCard = false, smartCard = card.takeIf { c -> c.type != "none" }) }
            }
          }
          .onFailure {
            if (activeThreadId == threadId) _uiState.update { it.copy(isExtractingCard = false) }
          }
      }

      if (!MailSafetyRules.isNoReplyOrAutomated(lastMsg.fromEmail, hasUnsub)) {
        val cachedReplies = readCache(accountId, threadId, ThreadAiCacheKinds.SMART_REPLIES, lastMsgKey)
        if (cachedReplies != null) {
          runCatching { json.decodeFromString<List<SmartReplySuggestion>>(cachedReplies) }.getOrNull()?.let { replies ->
            if (activeThreadId == threadId) _uiState.update { it.copy(aiSmartReplies = replies) }
          }
        } else {
          _uiState.update { it.copy(isLoadingSmartReplies = true) }
          aiTextHelper.suggestSmartReplies(detail, p.aiProvider, p.kiloModelId)
            .onSuccess { replies ->
              writeCache(accountId, threadId, ThreadAiCacheKinds.SMART_REPLIES, lastMsgKey, json.encodeToString(replies))
              if (activeThreadId == threadId) {
                _uiState.update { it.copy(isLoadingSmartReplies = false, aiSmartReplies = replies) }
              }
            }
            .onFailure {
              if (activeThreadId == threadId) _uiState.update { it.copy(isLoadingSmartReplies = false) }
            }
        }
      }
    }
  }

  fun analyzePhishingDeep() {
    val detail = _uiState.value.thread ?: return
    val key = activeLastMsgKey
    viewModelScope.launch {
      _uiState.update { it.copy(isCheckingPhishing = true) }
      val p = prefs.preferences.first()
      aiTextHelper.assessPhishing(detail, p.aiProvider, p.kiloModelId)
        .onSuccess { res ->
          writeCache(detail.accountId, detail.threadId, ThreadAiCacheKinds.PHISHING, key, json.encodeToString(res))
          if (activeThreadId == detail.threadId) {
            _uiState.update { it.copy(isCheckingPhishing = false, phishingAssessment = res) }
          }
        }
        .onFailure {
          if (activeThreadId == detail.threadId) {
            _uiState.update { it.copy(isCheckingPhishing = false) }
          }
        }
    }
  }

  fun translateLastMessage() {
    val detail = _uiState.value.thread ?: return
    val lastMsg = detail.messages.lastOrNull() ?: return
    val existing = _uiState.value.translatedBody
    if (!existing.isNullOrBlank()) {
      _uiState.update { it.copy(showTranslated = true, translateError = null) }
      return
    }
    val key = activeLastMsgKey
    viewModelScope.launch {
      _uiState.update { it.copy(isTranslating = true, translateError = null) }
      val p = prefs.preferences.first()
      aiTextHelper.translateToVietnamese(lastMsg.plainText, p.aiProvider, p.kiloModelId)
        .onSuccess { translated ->
          writeCache(detail.accountId, detail.threadId, ThreadAiCacheKinds.TRANSLATE, key, translated)
          if (activeThreadId == detail.threadId) {
            _uiState.update { it.copy(isTranslating = false, translatedBody = translated, showTranslated = true) }
          }
        }
        .onFailure { err ->
          if (activeThreadId == detail.threadId) {
            _uiState.update {
              it.copy(
                isTranslating = false,
                translateError = err.localizedMessage ?: "Không thể dịch nội dung thư.",
              )
            }
          }
        }
    }
  }

  fun toggleTranslatedView() {
    _uiState.update { it.copy(showTranslated = !it.showTranslated) }
  }

  private suspend fun readCache(accountId: String, threadId: String, kind: String, lastMsgKey: String): String? =
    runCatching {
      withContext(dispatchers.io) {
        threadAiCacheDao.get(accountId, threadId, kind)
          ?.takeIf { it.lastMessageKey == lastMsgKey }
          ?.payloadJson
      }
    }.getOrNull()

  private suspend fun writeCache(accountId: String, threadId: String, kind: String, lastMsgKey: String, payloadJson: String) {
    runCatching {
      withContext(dispatchers.io) {
        threadAiCacheDao.upsert(
          ThreadAiCacheEntity(
            accountId = accountId,
            threadId = threadId,
            kind = kind,
            lastMessageKey = lastMsgKey,
            payloadJson = payloadJson,
            updatedAtMs = System.currentTimeMillis(),
          ),
        )
      }
    }
  }

  fun downloadAttachment(accountId: String, att: MailAttachment, onReady: (ByteArray) -> Unit, onError: (String) -> Unit) {
    viewModelScope.launch {
      _uiState.update { it.copy(downloadingAttachmentId = att.id) }
      threadRepo.downloadAttachment(accountId, att.messageId, att.id)
        .onSuccess { bytes ->
          _uiState.update { it.copy(downloadingAttachmentId = null) }
          onReady(bytes)
        }
        .onFailure { e ->
          _uiState.update { it.copy(downloadingAttachmentId = null) }
          onError(e.localizedMessage ?: "Không thể tải tệp đính kèm.")
        }
    }
  }

  fun unsubscribeOneClick(url: String, onResult: (Boolean, String) -> Unit) {
    viewModelScope.launch {
      _uiState.update { it.copy(unsubscribing = true) }
      val ok = withContext(dispatchers.io) {
        runCatching {
          val body = "List-Unsubscribe=One-Click".toRequestBody("application/x-www-form-urlencoded".toMediaType())
          val req = Request.Builder().url(url).post(body).build()
          okHttpClient.newCall(req).execute().use { resp -> resp.isSuccessful }
        }.getOrDefault(false)
      }
      _uiState.update { it.copy(unsubscribing = false, unsubscribed = ok) }
      onResult(ok, if (ok) "Đã gửi yêu cầu hủy đăng ký." else "Hủy đăng ký tự động thất bại — hãy mở liên kết.")
    }
  }

  fun summarize() {
    val detail = _uiState.value.thread ?: return
    viewModelScope.launch {
      _uiState.update { it.copy(isSummarizing = true, summaryError = null) }
      val p = prefs.preferences.first()
      aiTextHelper.summarizeThread(detail, p.aiProvider, p.kiloModelId)
        .onSuccess { text ->
          threadRepo.saveCachedAiSummary(detail.accountId, detail.threadId, text)
          _uiState.update { it.copy(isSummarizing = false, summaryText = text) }
        }
        .onFailure { e ->
          _uiState.update { it.copy(isSummarizing = false, summaryError = e.localizedMessage ?: "Không thể tóm tắt thư.") }
        }
    }
  }

  fun toggleStar() {
    val detail = _uiState.value.thread ?: return
    val next = !detail.isStarred
    _uiState.update { it.copy(thread = detail.copy(isStarred = next)) }
    viewModelScope.launch { mailRepo.setStarred(detail.accountId, detail.threadId, next) }
  }

  fun archive(onDone: () -> Unit) {
    val detail = _uiState.value.thread ?: return
    viewModelScope.launch {
      mailRepo.archiveThread(detail.accountId, detail.threadId)
      onDone()
    }
  }

  fun trash(onDone: () -> Unit) {
    val detail = _uiState.value.thread ?: return
    viewModelScope.launch {
      mailRepo.trashThread(detail.accountId, detail.threadId)
      onDone()
    }
  }

  fun markUnread(onDone: () -> Unit) {
    val detail = _uiState.value.thread ?: return
    viewModelScope.launch {
      mailRepo.setUnread(detail.accountId, detail.threadId, true)
      onDone()
    }
  }
}
