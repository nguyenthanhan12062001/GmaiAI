package com.nexo.mailai.feature.compose.impl

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.AppError
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.model.ComposeDraft
import com.nexo.mailai.core.model.OutboxItem
import com.nexo.mailai.core.network.AccountTokenProvider
import com.nexo.mailai.core.network.GmailApiService
import com.nexo.mailai.core.network.GmailDraftRequestDto
import com.nexo.mailai.core.network.GmailDraftSendRequestDto
import com.nexo.mailai.core.network.GmailMimeCodec
import com.nexo.mailai.core.network.GmailSendRequestDto
import com.nexo.mailai.core.network.toAppError
import com.nexo.mailai.feature.assistant.api.AiTextHelper
import com.nexo.mailai.feature.compose.api.ComposeRepository
import com.nexo.mailai.feature.inbox.api.MailRepository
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
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ComposeRepositoryImpl @Inject constructor(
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

    val raw = GmailMimeCodec.buildRfc2822Raw(
      fromEmail = accountEmail,
      to = toList,
      cc = ccList,
      bcc = bccList,
      subject = draft.subject,
      body = draft.body,
      inReplyTo = draft.inReplyToHeader,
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
        // Offline: persist in local Outbox queue instead of losing user effort.
        mailRepo.enqueueOutbox(
          OutboxItem(
            id = "outbox_${UUID.randomUUID()}",
            accountId = draft.accountId,
            to = toList,
            cc = ccList,
            bcc = bccList,
            subject = draft.subject,
            body = draft.body,
            replyToThreadId = draft.replyToThreadId?.takeIf { it.isNotBlank() },
            inReplyToHeader = draft.inReplyToHeader,
            attachmentUris = draft.attachmentUris,
            lastError = "Đang chờ có mạng",
            createdAtMs = System.currentTimeMillis(),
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
    val raw = GmailMimeCodec.buildRfc2822Raw(
      fromEmail = accountEmail,
      to = parseEmails(draft.to).ifEmpty { listOf(accountEmail) },
      cc = parseEmails(draft.cc),
      bcc = parseEmails(draft.bcc),
      subject = draft.subject,
      body = draft.body,
      inReplyTo = draft.inReplyToHeader,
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
  val message: String? = null,
  val errorMessage: String? = null,
  val attachments: List<String> = emptyList(),
)

@HiltViewModel
class ComposeViewModel @Inject constructor(
  private val composeRepo: ComposeRepository,
  private val aiTextHelper: AiTextHelper,
  private val prefs: UserPreferencesDataSource,
) : ViewModel() {

  private val _uiState = MutableStateFlow(ComposeUiState())
  val uiState: StateFlow<ComposeUiState> = _uiState.asStateFlow()

  fun addAttachment(uri: String) {
    _uiState.update { it.copy(attachments = (it.attachments + uri).distinct()) }
  }

  fun send(draft: ComposeDraft, onSuccess: () -> Unit) {
    viewModelScope.launch {
      _uiState.update { it.copy(isSending = true, errorMessage = null, message = null) }
      composeRepo.sendEmail(draft.copy(attachmentUris = _uiState.value.attachments))
        .onSuccess {
          _uiState.update { it.copy(isSending = false) }
          onSuccess()
        }
        .onFailure { e ->
          _uiState.update { it.copy(isSending = false, errorMessage = e.localizedMessage) }
        }
    }
  }

  fun saveDraft(draft: ComposeDraft) {
    viewModelScope.launch {
      _uiState.update { it.copy(isSending = true, errorMessage = null) }
      composeRepo.saveDraft(draft)
        .onSuccess { _uiState.update { it.copy(isSending = false, message = "Đã lưu thư nháp.") } }
        .onFailure { e -> _uiState.update { it.copy(isSending = false, errorMessage = e.localizedMessage) } }
    }
  }

  fun assistWithAi(instruction: String, subject: String, body: String, onApply: (String) -> Unit) {
    viewModelScope.launch {
      _uiState.update { it.copy(isAssisting = true, errorMessage = null) }
      val p = prefs.preferences.first()
      aiTextHelper.assistCompose(instruction, body, subject, p.aiProvider, p.kiloModelId)
        .onSuccess { result ->
          _uiState.update { it.copy(isAssisting = false) }
          onApply(result)
        }
        .onFailure { e ->
          _uiState.update { it.copy(isAssisting = false, errorMessage = e.localizedMessage ?: "AI không thể xử lý yêu cầu.") }
        }
    }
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
  onBack: () -> Unit,
  onSent: () -> Unit,
  viewModel: ComposeViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  var to by remember { mutableStateOf(initialTo) }
  var cc by remember { mutableStateOf("") }
  var subject by remember { mutableStateOf(initialSubject) }
  var body by remember { mutableStateOf(initialBody) }

  val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
    uri?.toString()?.let(viewModel::addAttachment)
  }
  val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    uri?.toString()?.let(viewModel::addAttachment)
  }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    topBar = {
      TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        navigationIcon = {
          IconButton(onClick = onBack, modifier = Modifier.testTag("compose_back_button")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Đóng")
          }
        },
        title = { Text("Soạn thư", style = MaterialTheme.typography.titleMedium) },
        actions = {
          IconButton(onClick = {
            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
          }) {
            Icon(Icons.Filled.Image, contentDescription = "Đính kèm ảnh")
          }
          IconButton(onClick = { docPicker.launch(arrayOf("*/*")) }) {
            Icon(Icons.Filled.AttachFile, contentDescription = "Đính kèm tệp")
          }
          IconButton(
            onClick = {
              viewModel.saveDraft(ComposeDraft(accountId = accountId, to = to, cc = cc, subject = subject, body = body, replyToThreadId = replyToThreadId, inReplyToHeader = inReplyToHeader))
            },
            enabled = !state.isSending,
          ) {
            Icon(Icons.Filled.Save, contentDescription = "Lưu nháp")
          }
          IconButton(
            onClick = {
              viewModel.send(ComposeDraft(accountId = accountId, to = to, cc = cc, subject = subject, body = body, replyToThreadId = replyToThreadId, inReplyToHeader = inReplyToHeader), onSent)
            },
            enabled = !state.isSending,
            modifier = Modifier.testTag("compose_send_button"),
          ) {
            if (state.isSending) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            else Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Gửi thư")
          }
        },
      )
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .imePadding()
        .verticalScroll(rememberScrollState())
        .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      OutlinedTextField(
        value = to,
        onValueChange = { to = it },
        label = { Text("Đến") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("compose_to_input"),
      )
      OutlinedTextField(
        value = cc,
        onValueChange = { cc = it },
        label = { Text("Cc (tùy chọn)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
      OutlinedTextField(
        value = subject,
        onValueChange = { subject = it },
        label = { Text("Tiêu đề") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("compose_subject_input"),
      )
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      // AI writing helper strip
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
      ) {
        if (state.isAssisting) {
          CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        }
        AssistChip(
          onClick = { viewModel.assistWithAi("Viết nháp email hoàn chỉnh, tự nhiên theo tiêu đề và nội dung gợi ý.", subject, body) { body = it } },
          leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) },
          label = { Text("AI viết nháp") },
        )
        AssistChip(
          onClick = { viewModel.assistWithAi("Viết lại lịch sự, chuyên nghiệp hơn.", subject, body) { body = it } },
          label = { Text("Trang trọng") },
        )
        AssistChip(
          onClick = { viewModel.assistWithAi("Rút gọn nội dung ngắn gọn, súc tích hơn.", subject, body) { body = it } },
          label = { Text("Ngắn gọn") },
        )
        AssistChip(
          onClick = { viewModel.assistWithAi("Sửa chính tả và ngữ pháp, giữ nguyên ý.", subject, body) { body = it } },
          label = { Text("Sửa chính tả") },
        )
      }

      if (state.errorMessage != null) {
        Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
          Text(state.errorMessage.orEmpty(), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
        }
      }
      if (state.message != null) {
        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
          Text(state.message.orEmpty(), color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
        }
      }

      if (state.attachments.isNotEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
          state.attachments.forEach { uri ->
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(10.dp)) {
              Text(
                text = "📎 ${uri.substringAfterLast('/')}",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
              )
            }
          }
        }
      }

      OutlinedTextField(
        value = body,
        onValueChange = { body = it },
        placeholder = { Text("Soạn nội dung email…") },
        minLines = 10,
        modifier = Modifier.fillMaxWidth().testTag("compose_body_input"),
      )
      Spacer(Modifier.height(16.dp))
    }
  }
}
