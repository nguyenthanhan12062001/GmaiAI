package com.nexo.mailai.feature.thread.impl

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.ReplyAll
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Unsubscribe
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.FollowUpState
import com.nexo.mailai.core.common.MailSafetyRules
import com.nexo.mailai.core.common.formatByteSize
import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.EmailTemplateDao
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.database.ThreadAiCacheDao
import com.nexo.mailai.core.database.ThreadAiCacheEntity
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.SenderAvatar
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
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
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
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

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

      // G1: Cached AI phishing result
      val cachedPhishing = readCache(accountId, threadId, ThreadAiCacheKinds.PHISHING, lastMsgKey)
      if (cachedPhishing != null) {
        runCatching { json.decodeFromString<PhishingAssessment>(cachedPhishing) }.getOrNull()?.let { parsed ->
          if (activeThreadId == threadId) _uiState.update { it.copy(phishingAssessment = parsed) }
        }
      }

      // G8: Cached Vietnamese translation
      val cachedTranslate = readCache(accountId, threadId, ThreadAiCacheKinds.TRANSLATE, lastMsgKey)
      if (!cachedTranslate.isNullOrBlank() && activeThreadId == threadId) {
        _uiState.update { it.copy(translatedBody = cachedTranslate) }
      }

      // G2: Smart Card (cached or auto-extract if heuristic detects candidate)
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

      // G4: Smart Replies (skip automated / no-reply / newsletters)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadDetailScreen(
  accountId: String,
  threadId: String,
  onBack: () -> Unit,
  onReply: (to: String, subject: String, body: String, replyThreadId: String, inReplyTo: String?) -> Unit,
  onAskAi: (threadId: String, subject: String) -> Unit,
  onContactBrief: (contactEmail: String, contactName: String) -> Unit = { _, _ -> },
  onAskAiPrompt: ((String) -> Unit)? = null,
  showBackButton: Boolean = true,
  viewModel: ThreadViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  var previewAttachment by remember { mutableStateOf<Pair<MailAttachment, File>?>(null) }
  var showUnsubConfirm by remember { mutableStateOf(false) }

  LaunchedEffect(accountId, threadId) {
    viewModel.load(accountId, threadId)
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    containerColor = MaterialTheme.colorScheme.background,
    topBar = {
      TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        navigationIcon = {
          if (showBackButton) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("thread_back_button")) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại")
            }
          }
        },
        title = {},
        actions = {
          IconButton(onClick = { viewModel.archive(onBack) }, modifier = Modifier.testTag("thread_archive_button")) {
            Icon(Icons.Filled.Archive, contentDescription = "Lưu trữ")
          }
          IconButton(onClick = { viewModel.trash(onBack) }, modifier = Modifier.testTag("thread_trash_button")) {
            Icon(Icons.Filled.DeleteOutline, contentDescription = "Chuyển vào Thùng rác")
          }
          IconButton(onClick = { viewModel.markUnread(onBack) }) {
            Icon(Icons.Filled.MarkEmailUnread, contentDescription = "Đánh dấu chưa đọc")
          }
          IconButton(onClick = viewModel::toggleStar) {
            val starred = state.thread?.isStarred == true
            Icon(
              imageVector = if (starred) Icons.Filled.Star else Icons.Outlined.StarOutline,
              contentDescription = "Gắn dấu sao",
              tint = if (starred) MailAiPalette.WarningAmber else MaterialTheme.colorScheme.onSurface,
            )
          }
        },
      )
    },
    bottomBar = {
      val lastMsg = state.thread?.messages?.lastOrNull()
      if (lastMsg != null) {
        Surface(
          color = MaterialTheme.colorScheme.surfaceContainer,
          tonalElevation = 2.dp,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.navigationBarsPadding()) {
            // G4 AI Smart Replies (fallback to EmailTemplateDao / concise defaults)
            val replyChips = remember(state.aiSmartReplies, state.quickTemplates) {
              when {
                state.aiSmartReplies.isNotEmpty() -> state.aiSmartReplies
                state.quickTemplates.isNotEmpty() -> state.quickTemplates.take(4).map { SmartReplySuggestion(it.name, it.body) }
                else -> listOf(
                  SmartReplySuggestion("Đã nhận", "Cảm ơn bạn, mình đã nhận được thông tin."),
                  SmartReplySuggestion("Sẽ phản hồi sau", "Cảm ơn bạn đã gửi. Mình sẽ kiểm tra và phản hồi sớm nhất."),
                )
              }
            }
            Row(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
              if (state.isLoadingSmartReplies) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
              }
              replyChips.forEachIndexed { idx, tpl ->
                AssistChip(
                  onClick = {
                    onReply(
                      lastMsg.fromEmail,
                      if (lastMsg.subject.startsWith("Re:", true)) lastMsg.subject else "Re: ${lastMsg.subject}",
                      tpl.body,
                      threadId,
                      lastMsg.rfcMessageId,
                    )
                  },
                  leadingIcon = if (state.aiSmartReplies.isNotEmpty()) {
                    { Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp), tint = MailAiPalette.MintBadge) }
                  } else null,
                  label = { Text(tpl.label, maxLines = 1) },
                  modifier = Modifier.testTag("thread_smart_reply_$idx"),
                )
              }
            }
            Row(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            ) {
            OutlinedButton(
              onClick = {
                onReply(
                  lastMsg.fromEmail,
                  if (lastMsg.subject.startsWith("Re:", true)) lastMsg.subject else "Re: ${lastMsg.subject}",
                  "",
                  threadId,
                  lastMsg.rfcMessageId,
                )
              },
              modifier = Modifier.weight(1f).testTag("thread_reply_button"),
            ) {
              Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(4.dp))
              Text("Trả lời", maxLines = 1)
            }
            OutlinedButton(
              onClick = {
                val all = (listOf(lastMsg.fromEmail) + lastMsg.ccList).distinct().joinToString(", ")
                onReply(
                  all,
                  if (lastMsg.subject.startsWith("Re:", true)) lastMsg.subject else "Re: ${lastMsg.subject}",
                  "",
                  threadId,
                  lastMsg.rfcMessageId,
                )
              },
              modifier = Modifier.weight(1f),
            ) {
              Icon(Icons.AutoMirrored.Filled.ReplyAll, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(4.dp))
              Text("Tất cả", maxLines = 1)
            }
            OutlinedButton(
              onClick = {
                onReply(
                  "",
                  if (lastMsg.subject.startsWith("Fwd:", true)) lastMsg.subject else "Fwd: ${lastMsg.subject}",
                  "\n\n---------- Thư được chuyển tiếp ----------\nTừ: ${lastMsg.fromName} <${lastMsg.fromEmail}>\nTiêu đề: ${lastMsg.subject}\n\n${lastMsg.plainText}",
                  "",
                  null,
                )
              },
              modifier = Modifier.weight(1f),
            ) {
              Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(4.dp))
              Text("Chuyển", maxLines = 1)
            }
          }
          }
        }
      }
    },
  ) { innerPadding ->
    when {
      state.isLoading -> Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
      }
      state.errorMessage != null -> Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(24.dp),
      ) {
        Text(state.errorMessage.orEmpty(), color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = { viewModel.load(accountId, threadId) }) { Text("Thử lại") }
      }
      state.thread != null -> {
        val thread = state.thread!!
        LazyColumn(
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .padding(horizontal = 16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          item {
            Text(
              text = thread.subject,
              style = MaterialTheme.typography.titleLarge,
              color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(10.dp))
            val lastSender = thread.messages.lastOrNull()
            Row(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
              AssistChip(
                onClick = viewModel::summarize,
                leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp)) },
                label = { Text(if (state.summaryText == null) "Tóm tắt AI" else "Tóm tắt lại") },
                modifier = Modifier.testTag("thread_summarize_chip"),
              )
              AssistChip(
                onClick = { onAskAi(thread.threadId, thread.subject) },
                leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp), tint = MailAiPalette.MintBadge) },
                label = { Text("Hỏi AI về thư này") },
                modifier = Modifier.testTag("thread_ask_ai_chip"),
              )
              if (lastSender != null && lastSender.fromEmail.isNotBlank()) {
                AssistChip(
                  onClick = { onContactBrief(lastSender.fromEmail, lastSender.fromName) },
                  leadingIcon = { Icon(Icons.Filled.PersonSearch, contentDescription = null, modifier = Modifier.size(18.dp)) },
                  label = { Text("Tóm tắt liên hệ") },
                  modifier = Modifier.testTag("thread_contact_brief_chip"),
                )
              }
              if (state.followUpState == FollowUpState.AWAITING_REPLY && lastSender != null) {
                AssistChip(
                  onClick = {
                    onReply(
                      lastSender.toList.firstOrNull().orEmpty(),
                      if (thread.subject.startsWith("Re:", true)) thread.subject else "Re: ${thread.subject}",
                      "Chào bạn, mình xin phép nhắc nhẹ email trước đó. Khi thuận tiện bạn phản hồi giúp mình nhé. Cảm ơn bạn!",
                      thread.threadId,
                      lastSender.rfcMessageId,
                    )
                  },
                  leadingIcon = { Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp)) },
                  label = { Text("Nhắc nhẹ") },
                  modifier = Modifier.testTag("thread_followup_nudge_chip"),
                )
              }
            }
          }

          // G1 Phishing / Risk Warning Banner
          state.phishingAssessment?.let { assessment ->
            if (assessment.riskLevel != "safe" || assessment.reasons.isNotEmpty()) {
              item(key = "phishing_banner") {
                PhishingWarningBanner(
                  assessment = assessment,
                  isAnalyzing = state.isCheckingPhishing,
                  onAnalyzeDeep = viewModel::analyzePhishingDeep,
                  onAskAi = {
                    val prompt = "Hãy kiểm tra kỹ xem email \"${thread.subject}\" có dấu hiệu lừa đảo (phishing) hoặc rủi ro bảo mật nào không."
                    if (onAskAiPrompt != null) onAskAiPrompt(prompt) else onAskAi(thread.threadId, thread.subject)
                  },
                )
              }
            }
          }

          // G2 Smart Card (Invoice / Flight / Order / OTP / Meeting)
          state.smartCard?.let { card ->
            if (card.type != "none") {
              item(key = "smart_card") {
                ThreadSmartCard(
                  card = card,
                  onCopyText = { label, value ->
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText(label, value))
                    scope.launch { snackbarHostState.showSnackbar("Đã sao chép $label: $value") }
                  },
                  onAddToCalendar = { c ->
                    val ok = openCalendarInsertIntent(context, thread.subject, c)
                    if (!ok) scope.launch { snackbarHostState.showSnackbar("Không mở được ứng dụng Lịch.") }
                  },
                  onRemindPayment = { c ->
                    val amt = listOf(c.amount, c.currency).filter { it.isNotBlank() }.joinToString(" ")
                    val prompt = "Đặt lời nhắc thanh toán hóa đơn \"${c.title.ifBlank { thread.subject }}\"${if (amt.isNotBlank()) " số tiền $amt" else ""}${if (c.dueDateIso.isNotBlank()) " trước ngày ${c.dueDateIso}" else ""}."
                    if (onAskAiPrompt != null) onAskAiPrompt(prompt) else onAskAi(thread.threadId, thread.subject)
                  },
                )
              }
            }
          }

          // G8 Inline Translate Bar (only shown for non-Vietnamese emails)
          if (state.needsTranslation) {
            item(key = "inline_translate_bar") {
              InlineTranslateBar(
                isTranslating = state.isTranslating,
                isTranslated = !state.translatedBody.isNullOrBlank(),
                showTranslated = state.showTranslated,
                errorMessage = state.translateError,
                onTranslate = viewModel::translateLastMessage,
                onToggleOriginal = viewModel::toggleTranslatedView,
              )
            }
          }

          // 1.4 One-Tap Unsubscribe Banner
          if (!thread.unsubscribeUrl.isNullOrBlank() || !thread.unsubscribeMailto.isNullOrBlank()) {
            item {
              Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                  Icon(Icons.Filled.Unsubscribe, contentDescription = null, modifier = Modifier.size(18.dp))
                  Spacer(Modifier.width(8.dp))
                  Text(
                    text = if (state.unsubscribed) "Đã gửi yêu cầu hủy đăng ký" else "Email bản tin — có thể hủy đăng ký nhanh",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                  )
                  if (!state.unsubscribed) {
                    TextButton(
                      onClick = {
                        val url = thread.unsubscribeUrl
                        if (thread.unsubscribePostOneClick && !url.isNullOrBlank()) {
                          viewModel.unsubscribeOneClick(url) { _, msg ->
                            scope.launch { snackbarHostState.showSnackbar(msg) }
                          }
                        } else {
                          showUnsubConfirm = true
                        }
                      },
                      enabled = !state.unsubscribing,
                      modifier = Modifier.testTag("thread_unsubscribe_button"),
                    ) {
                      Text(if (state.unsubscribing) "Đang hủy…" else "Hủy đăng ký")
                    }
                  }
                }
              }
            }
          }

          item {
            AnimatedVisibility(visible = state.isSummarizing || state.summaryText != null || state.summaryError != null) {
              Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Column(modifier = Modifier.padding(14.dp)) {
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MailAiPalette.MintBadge, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Tóm tắt AI", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                  }
                  Spacer(Modifier.height(6.dp))
                  when {
                    state.isSummarizing -> CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    state.summaryError != null -> Text(state.summaryError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    else -> Text(state.summaryText.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                  }
                }
              }
            }
          }

          items(thread.messages, key = { it.messageId }) { msg ->
            val isLast = msg.messageId == thread.messages.lastOrNull()?.messageId
            MessageCard(
              message = msg,
              translatedOverrideText = if (isLast && state.showTranslated) state.translatedBody else null,
              downloadingAttachmentId = state.downloadingAttachmentId,
              onOpenAttachment = { att ->
                viewModel.downloadAttachment(
                  accountId = accountId,
                  att = att,
                  onReady = { bytes ->
                    val file = AttachmentFileHelper.writeToCache(context, att, bytes)
                    previewAttachment = att to file
                  },
                  onError = { err -> scope.launch { snackbarHostState.showSnackbar(err) } },
                )
              },
            )
          }
          item { Spacer(Modifier.height(24.dp)) }
        }
      }
    }
  }

  previewAttachment?.let { (att, file) ->
    AttachmentPreviewDialog(
      attachment = att,
      file = file,
      onSave = {
        AttachmentFileHelper.saveToDownloads(context, file, att.fileName, att.mimeType)
          .onSuccess { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
          .onFailure { err -> scope.launch { snackbarHostState.showSnackbar(err.localizedMessage ?: "Lỗi lưu tệp") } }
      },
      onShare = { AttachmentFileHelper.shareFile(context, file, att.mimeType) },
      onDismiss = { previewAttachment = null },
    )
  }

  if (showUnsubConfirm) {
    val thread = state.thread
    AlertDialog(
      onDismissRequest = { showUnsubConfirm = false },
      title = { Text("Hủy đăng ký nhận thư?") },
      text = { Text("MailAI sẽ mở liên kết hủy đăng ký từ người gửi này để bạn xác nhận.") },
      confirmButton = {
        TextButton(onClick = {
          showUnsubConfirm = false
          val target = thread?.unsubscribeUrl ?: thread?.unsubscribeMailto
          if (!target.isNullOrBlank()) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
          }
        }) { Text("Mở liên kết") }
      },
      dismissButton = {
        TextButton(onClick = { showUnsubConfirm = false }) { Text("Đóng") }
      },
    )
  }
}

@Composable
private fun MessageCard(
  message: MailMessage,
  translatedOverrideText: String? = null,
  downloadingAttachmentId: String? = null,
  onOpenAttachment: (MailAttachment) -> Unit = {},
) {
  var showHtml by remember(message.messageId) { mutableStateOf(!message.htmlBody.isNullOrBlank()) }
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(18.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        SenderAvatar(name = message.fromName, colorIndex = abs(message.fromEmail.hashCode()), size = 38.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = message.fromName,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "đến ${message.toList.joinToString(", ").ifBlank { "tôi" }}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Text(
          text = formatMailTimestamp(message.dateMs),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (!message.htmlBody.isNullOrBlank() && translatedOverrideText == null) {
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = { showHtml = !showHtml }) {
          Text(if (showHtml) "Xem văn bản thuần" else "Xem định dạng HTML")
        }
      }
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 8.dp))
      if (translatedOverrideText != null) {
        Text(
          text = translatedOverrideText,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
      } else if (showHtml && !message.htmlBody.isNullOrBlank()) {
        SandboxedEmailWebView(html = message.htmlBody.orEmpty())
      } else {
        Text(
          text = message.plainText,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
      if (message.attachments.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          message.attachments.forEach { att ->
            val isLoadingAtt = downloadingAttachmentId == att.id
            Surface(
              color = MaterialTheme.colorScheme.surfaceContainerHighest,
              shape = RoundedCornerShape(10.dp),
              modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !isLoadingAtt) { onOpenAttachment(att) }
                .testTag("attachment_chip_${att.id}"),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
              ) {
                if (isLoadingAtt) {
                  CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                  Icon(Icons.Filled.AttachFile, contentDescription = "Tệp đính kèm", modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                  Text(att.fileName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  if (att.sizeBytes > 0L) {
                    Text(formatByteSize(att.sizeBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                }
                Text("Xem", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
              }
            }
          }
        }
      }
    }
  }
}

/** Sandboxed HTML email renderer: JS disabled, file/content access blocked, dark theme safe wrapper. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SandboxedEmailWebView(html: String) {
  val wrappedHtml = remember(html) {
    """
    <!doctype html>
    <html><head>
      <meta name="viewport" content="width=device-width, initial-scale=1.0">
      <meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src https: data:; style-src 'unsafe-inline';">
      <style>
        body { background:#1D202A; color:#E5E7EE; font-family:sans-serif; font-size:14px; line-height:1.5; margin:0; word-wrap:break-word; }
        a { color:#B4C2FF; }
        img { max-width:100%; height:auto; border-radius:8px; }
        table { max-width:100% !important; }
      </style>
    </head><body>$html</body></html>
    """.trimIndent()
  }
  AndroidView(
    factory = { ctx ->
      WebView(ctx).apply {
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        settings.apply {
          javaScriptEnabled = false
          allowFileAccess = false
          allowContentAccess = false
          mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
          loadWithOverviewMode = true
          useWideViewPort = true
        }
        webViewClient = object : WebViewClient() {
          override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
        }
      }
    },
    update = { webView ->
      webView.loadDataWithBaseURL(null, wrappedHtml, "text/html", "UTF-8", null)
    },
    modifier = Modifier
      .fillMaxWidth()
      .height(340.dp),
  )
}
