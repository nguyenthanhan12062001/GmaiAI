package com.nexo.mailai.feature.thread.impl

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.SenderAvatar
import com.nexo.mailai.core.model.MailMessage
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
)

@HiltViewModel
class ThreadViewModel @Inject constructor(
  private val threadRepo: ThreadRepository,
  private val mailRepo: MailRepository,
  private val aiTextHelper: AiTextHelper,
  private val prefs: UserPreferencesDataSource,
) : ViewModel() {

  private val _uiState = MutableStateFlow(ThreadUiState())
  val uiState: StateFlow<ThreadUiState> = _uiState.asStateFlow()

  fun load(accountId: String, threadId: String) {
    viewModelScope.launch {
      _uiState.update { it.copy(isLoading = true, errorMessage = null) }
      threadRepo.getThreadDetail(accountId, threadId)
        .onSuccess { detail ->
          _uiState.update {
            it.copy(isLoading = false, thread = detail, summaryText = detail.cachedAiSummary)
          }
          mailRepo.setUnread(accountId, threadId, false)
        }
        .onFailure { e ->
          _uiState.update { it.copy(isLoading = false, errorMessage = e.localizedMessage ?: "Không thể tải nội dung thư.") }
        }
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
  showBackButton: Boolean = true,
  viewModel: ThreadViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  LaunchedEffect(accountId, threadId) {
    viewModel.load(accountId, threadId)
  }

  Scaffold(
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
          Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
              .navigationBarsPadding()
              .padding(horizontal = 16.dp, vertical = 10.dp),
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            MessageCard(message = msg)
          }
          item { Spacer(Modifier.height(24.dp)) }
        }
      }
    }
  }
}

@Composable
private fun MessageCard(message: MailMessage) {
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
      if (!message.htmlBody.isNullOrBlank()) {
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = { showHtml = !showHtml }) {
          Text(if (showHtml) "Xem văn bản thuần" else "Xem định dạng HTML")
        }
      }
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 8.dp))
      if (showHtml && !message.htmlBody.isNullOrBlank()) {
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
            Surface(
              color = MaterialTheme.colorScheme.surfaceContainerHighest,
              shape = RoundedCornerShape(10.dp),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
              ) {
                Icon(Icons.Filled.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(att.fileName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
