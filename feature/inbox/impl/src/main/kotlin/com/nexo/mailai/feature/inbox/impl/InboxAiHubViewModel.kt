package com.nexo.mailai.feature.inbox.impl

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.ContactProfileDao
import com.nexo.mailai.core.database.LocalRuleDao
import com.nexo.mailai.core.database.LocalRuleEntity
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.database.MailThreadEntity
import com.nexo.mailai.core.database.TrackedRecordDao
import com.nexo.mailai.core.database.TrackedRecordEntity
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.model.LocalRule
import com.nexo.mailai.core.model.LocalRuleAction
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.OutboxItem
import com.nexo.mailai.core.model.SubscriptionSenderSummary
import com.nexo.mailai.core.model.TriageThreadCardItem
import com.nexo.mailai.feature.assistant.api.AiTextHelper
import com.nexo.mailai.feature.auth.api.AuthRepository
import com.nexo.mailai.feature.inbox.api.MailRepository
import com.nexo.mailai.feature.thread.api.ThreadRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class InboxAiHubViewModel @Inject constructor(
  private val authRepository: AuthRepository,
  private val mailRepository: MailRepository,
  private val threadRepository: ThreadRepository,
  private val aiTextHelper: AiTextHelper,
  private val prefsSource: UserPreferencesDataSource,
  private val mailDao: MailDao,
  private val localRuleDao: LocalRuleDao,
  private val trackedRecordDao: TrackedRecordDao,
  private val contactProfileDao: ContactProfileDao,
  private val okHttpClient: OkHttpClient,
  private val dispatchers: AppDispatchers,
) : ViewModel() {

  private val _uiState = MutableStateFlow(InboxAiHubState())
  val uiState: StateFlow<InboxAiHubState> = _uiState.asStateFlow()

  private val _effects = Channel<InboxAiHubEffect>(Channel.BUFFERED)
  val effects = _effects.receiveAsFlow()

  private var rulesJob: Job? = null

  init {
    rulesJob = viewModelScope.launch {
      authRepository.activeAccount.flatMapLatest { acc ->
        if (acc == null) flowOf(emptyList()) else localRuleDao.observeRules(acc.accountId)
      }.collect { entities ->
        _uiState.update { st ->
          st.copy(
            rules = entities.map { e ->
              LocalRule(
                id = e.id,
                accountId = e.accountId,
                name = e.name,
                fromContains = e.fromContains,
                subjectContains = e.subjectContains,
                action = runCatching { LocalRuleAction.valueOf(e.action) }.getOrDefault(LocalRuleAction.MARK_READ),
                labelId = e.labelId,
                enabled = e.enabled,
                createdAtMs = e.createdAtMs,
              )
            },
          )
        }
      }
    }
  }

  fun onEvent(event: InboxAiHubEvent) {
    when (event) {
      is InboxAiHubEvent.OpenSheet -> {
        _uiState.update { it.copy(activeSheet = event.sheet) }
        when (event.sheet) {
          InboxAiSheet.TRIAGE -> if (_uiState.value.triageCards.isEmpty()) loadTriageDeck()
          InboxAiSheet.RADAR -> loadRadarSuggestions()
          InboxAiSheet.SUBSCRIPTIONS -> if (_uiState.value.subscriptions.isEmpty()) scanSubscriptions()
          else -> Unit
        }
      }
      InboxAiHubEvent.CloseSheet -> _uiState.update { it.copy(activeSheet = InboxAiSheet.NONE) }
      InboxAiHubEvent.RefreshTriage -> loadTriageDeck()
      is InboxAiHubEvent.TriageArchive -> archiveTriageCard(event.card)
      is InboxAiHubEvent.TriageRemindLater -> remindLaterTriageCard(event.card)
      is InboxAiHubEvent.TriageQuickReply -> quickReplyTriageCard(event.card, event.replyBody)
      is InboxAiHubEvent.UpdatePlaybookInput -> _uiState.update { it.copy(playbookInput = event.text, playbookError = null) }
      InboxAiHubEvent.CompilePlaybook -> compilePlaybook()
      InboxAiHubEvent.SavePlaybookDraft -> savePlaybookDraft(runImmediately = false)
      InboxAiHubEvent.RunPlaybookDraftNow -> savePlaybookDraft(runImmediately = true)
      InboxAiHubEvent.ClearPlaybookDraft -> _uiState.update { it.copy(playbookDraft = null, playbookError = null) }
      is InboxAiHubEvent.ToggleRule -> viewModelScope.launch { localRuleDao.setEnabled(event.id, event.enabled) }
      is InboxAiHubEvent.DeleteRule -> viewModelScope.launch { localRuleDao.deleteById(event.id) }
      is InboxAiHubEvent.UpdateRadarQuery -> _uiState.update { it.copy(radarQuery = event.text, radarError = null) }
      is InboxAiHubEvent.RunRadar -> runRadar(event.targetQuery ?: _uiState.value.radarQuery)
      is InboxAiHubEvent.SetVisionMode -> _uiState.update { it.copy(visionMode = event.mode, visionError = null) }
      is InboxAiHubEvent.UpdateVisionPrompt -> _uiState.update { it.copy(visionPrompt = event.text) }
      is InboxAiHubEvent.SetVisionImage -> _uiState.update {
        it.copy(visionImagePreviewBytes = event.bytes, visionMimeType = event.mimeType, visionResult = null, visionError = null)
      }
      InboxAiHubEvent.AnalyzeVisionImage -> analyzeVisionImage()
      InboxAiHubEvent.SaveVisionReceiptToExpenses -> saveVisionReceipt()
      InboxAiHubEvent.OpenVisionDraftInCompose -> openVisionDraftInCompose()
      InboxAiHubEvent.SendVisionSummaryToChat -> sendVisionSummaryToChat()
      InboxAiHubEvent.ScanSubscriptions -> scanSubscriptions()
      is InboxAiHubEvent.UnsubscribeSender -> unsubscribeSender(event.item)
      is InboxAiHubEvent.ArchiveSenderThreads -> bulkModifySenderThreads(event.item, trash = false)
      is InboxAiHubEvent.TrashSenderThreads -> bulkModifySenderThreads(event.item, trash = true)
    }
  }

  private fun loadTriageDeck() = viewModelScope.launch {
    val acc = authRepository.activeAccount.value ?: return@launch
    val p = prefsSource.preferences.firstOrNull() ?: return@launch
    _uiState.update { it.copy(isLoadingTriage = true, triageError = null, triageDoneCount = 0) }
    val threads = runCatching {
      mailRepository.searchThreads(acc.accountId, "in:inbox is:unread", maxResults = 8).getOrNull()
        ?.takeIf { it.isNotEmpty() }
        ?: mailRepository.searchThreads(acc.accountId, "in:inbox", maxResults = 8).getOrNull()
        ?: mailDao.getTopInboxThreads(acc.accountId, 8).map { it.toSummary() }
    }.getOrDefault(emptyList())

    if (threads.isEmpty()) {
      _uiState.update { it.copy(isLoadingTriage = false, triageCards = emptyList(), triageError = "Hộp thư đến hiện đang trống.") }
      return@launch
    }
    aiTextHelper.generateTriageCards(threads, p.aiProvider, p.kiloModelId)
      .onSuccess { cards ->
        _uiState.update { it.copy(isLoadingTriage = false, triageCards = cards) }
      }
      .onFailure { err ->
        _uiState.update { it.copy(isLoadingTriage = false, triageError = err.message ?: "Không thể phân loại hộp thư.") }
      }
  }

  private fun removeTriageCard(threadId: String) {
    _uiState.update { st ->
      st.copy(
        triageCards = st.triageCards.filterNot { it.threadId == threadId },
        triageDoneCount = st.triageDoneCount + 1,
      )
    }
  }

  private fun archiveTriageCard(card: TriageThreadCardItem) = viewModelScope.launch {
    val acc = authRepository.activeAccount.value ?: return@launch
    mailRepository.archiveThread(acc.accountId, card.threadId)
      .onSuccess {
        removeTriageCard(card.threadId)
        _effects.trySend(InboxAiHubEffect.ShowMessage("Đã lưu trữ: ${card.subject.take(36)}"))
      }
      .onFailure { err -> _effects.trySend(InboxAiHubEffect.ShowMessage(err.message ?: "Lỗi lưu trữ thư.")) }
  }

  private fun remindLaterTriageCard(card: TriageThreadCardItem) = viewModelScope.launch {
    val acc = authRepository.activeAccount.value ?: return@launch
    val now = System.currentTimeMillis()
    trackedRecordDao.upsert(
      TrackedRecordEntity(
        id = safeId("triage_rem_${now}"),
        accountId = acc.accountId,
        type = "commitment",
        title = "Xem lại: ${card.subject.take(80)}",
        counterparty = card.senderEmail,
        dueAtMs = now + 24L * 60L * 60L * 1000L,
        status = "open",
        threadId = card.threadId,
        notes = card.summary,
        createdAtMs = now,
        updatedAtMs = now,
      ),
    )
    removeTriageCard(card.threadId)
    _effects.trySend(InboxAiHubEffect.ShowMessage("Đã thêm nhắc việc sau 24 giờ."))
  }

  private fun quickReplyTriageCard(card: TriageThreadCardItem, replyBody: String) = viewModelScope.launch {
    val acc = authRepository.activeAccount.value ?: return@launch
    val cleanBody = replyBody.trim()
    if (cleanBody.isEmpty()) {
      _effects.trySend(InboxAiHubEffect.OpenCompose(acc.accountId, card.senderEmail, "Re: ${card.subject}", "", card.threadId))
      return@launch
    }
    val item = OutboxItem(
      id = safeId("out_tr_${System.currentTimeMillis()}"),
      accountId = acc.accountId,
      to = listOf(card.senderEmail),
      subject = if (card.subject.startsWith("Re:", ignoreCase = true)) card.subject else "Re: ${card.subject}",
      body = cleanBody,
      replyToThreadId = card.threadId,
      createdAtMs = System.currentTimeMillis(),
    )
    mailRepository.enqueueOutbox(item)
      .onSuccess {
        removeTriageCard(card.threadId)
        _effects.trySend(InboxAiHubEffect.ShowMessage("Đã đưa phản hồi vào hàng đợi gửi."))
      }
      .onFailure { err -> _effects.trySend(InboxAiHubEffect.ShowMessage(err.message ?: "Không gửi được phản hồi.")) }
  }

  private fun compilePlaybook() = viewModelScope.launch {
    val acc = authRepository.activeAccount.value ?: return@launch
    val instruction = _uiState.value.playbookInput.trim()
    if (instruction.isEmpty()) {
      _uiState.update { it.copy(playbookError = "Nhập yêu cầu quy tắc bằng tiếng Việt.") }
      return@launch
    }
    val p = prefsSource.preferences.firstOrNull() ?: return@launch
    _uiState.update { it.copy(isCompilingPlaybook = true, playbookError = null) }
    val labels = mailRepository.observeLabels(acc.accountId).firstOrNull().orEmpty()
      .filter { it.type == "user" }.map { it.name }
    aiTextHelper.compilePlaybookRule(instruction, labels, p.aiProvider, p.kiloModelId)
      .onSuccess { draft ->
        _uiState.update { it.copy(isCompilingPlaybook = false, playbookDraft = draft) }
      }
      .onFailure { err ->
        _uiState.update { it.copy(isCompilingPlaybook = false, playbookError = err.message ?: "Không thể tạo quy tắc.") }
      }
  }

  private fun savePlaybookDraft(runImmediately: Boolean) = viewModelScope.launch {
    val acc = authRepository.activeAccount.value ?: return@launch
    val draft = _uiState.value.playbookDraft ?: return@launch
    _uiState.update { it.copy(isRunningPlaybook = true, playbookError = null) }
    var resolvedLabelId: String? = null
    if (draft.action == LocalRuleAction.APPLY_LABEL && draft.labelName.isNotBlank()) {
      val existing = mailRepository.observeLabels(acc.accountId).firstOrNull().orEmpty()
        .firstOrNull { it.name.equals(draft.labelName, ignoreCase = true) }
      resolvedLabelId = existing?.id ?: mailRepository.createLabel(acc.accountId, draft.labelName).getOrNull()?.id
    }
    val entity = LocalRuleEntity(
      id = safeId("rule_${System.currentTimeMillis()}"),
      accountId = acc.accountId,
      name = draft.name,
      fromContains = draft.fromContains,
      subjectContains = draft.subjectContains,
      action = draft.action.name,
      labelId = resolvedLabelId,
      enabled = true,
      createdAtMs = System.currentTimeMillis(),
    )
    localRuleDao.upsert(entity)
    var appliedCount = 0
    if (runImmediately && (draft.fromContains.isNotBlank() || draft.subjectContains.isNotBlank())) {
      val queryParts = buildList {
        if (draft.fromContains.isNotBlank()) add("from:${draft.fromContains.trim()}")
        if (draft.subjectContains.isNotBlank()) add("subject:${draft.subjectContains.trim()}")
      }
      val matched = mailRepository.searchThreads(acc.accountId, queryParts.joinToString(" "), maxResults = 15)
        .getOrDefault(emptyList())
      matched.forEach { t ->
        val ok = when (draft.action) {
          LocalRuleAction.MARK_READ -> mailRepository.setUnread(acc.accountId, t.threadId, false).isSuccess
          LocalRuleAction.STAR -> mailRepository.setStarred(acc.accountId, t.threadId, true).isSuccess
          LocalRuleAction.ARCHIVE -> mailRepository.archiveThread(acc.accountId, t.threadId).isSuccess
          LocalRuleAction.MARK_IMPORTANT -> mailRepository.modifyLabels(acc.accountId, t.threadId, listOf("IMPORTANT"), emptyList()).isSuccess
          LocalRuleAction.TRASH -> mailRepository.trashThread(acc.accountId, t.threadId).isSuccess
          LocalRuleAction.APPLY_LABEL -> if (resolvedLabelId != null) {
            mailRepository.modifyLabels(acc.accountId, t.threadId, listOf(resolvedLabelId), emptyList()).isSuccess
          } else false
        }
        if (ok) appliedCount++
      }
    }
    _uiState.update { it.copy(isRunningPlaybook = false, playbookDraft = null, playbookInput = "") }
    val msg = if (runImmediately) "Đã lưu và áp dụng quy tắc cho $appliedCount email." else "Đã lưu quy tắc tự động mới."
    _effects.trySend(InboxAiHubEffect.ShowMessage(msg))
  }

  private fun loadRadarSuggestions() = viewModelScope.launch {
    val acc = authRepository.activeAccount.value ?: return@launch
    val recent = runCatching { mailDao.getRecentCachedThreads(acc.accountId, 30) }.getOrDefault(emptyList())
    val pairs = recent
      .map { (it.senderName.ifBlank { it.senderEmail }) to it.senderEmail }
      .filter { it.second.isNotBlank() }
      .distinctBy { it.second.lowercase() }
      .take(8)
    _uiState.update { it.copy(radarSuggestions = pairs) }
  }

  private fun runRadar(target: String) = viewModelScope.launch {
    val acc = authRepository.activeAccount.value ?: return@launch
    val q = target.trim()
    if (q.isEmpty()) {
      _uiState.update { it.copy(radarError = "Nhập tên liên hệ, email hoặc từ khóa dự án.") }
      return@launch
    }
    val p = prefsSource.preferences.firstOrNull() ?: return@launch
    _uiState.update { it.copy(radarQuery = q, isLoadingRadar = true, radarError = null, radarReport = null) }
    val liveHits = mailRepository.searchThreads(acc.accountId, q, maxResults = 12).getOrDefault(emptyList())
    val cachedHits = runCatching {
      mailDao.getRecentCachedThreads(acc.accountId, 60)
        .filter {
          it.senderEmail.contains(q, ignoreCase = true) ||
            it.senderName.contains(q, ignoreCase = true) ||
            it.subject.contains(q, ignoreCase = true) ||
            it.snippet.contains(q, ignoreCase = true)
        }
        .map { it.toSummary() }
    }.getOrDefault(emptyList())
    val merged = (liveHits + cachedHits).distinctBy { it.threadId }.take(12)
    val snippets = merged.map { t ->
      "threadId=${t.threadId} | ${t.senderName} <${t.senderEmail}> | ${t.subject} | ${t.snippet.take(220)}"
    }.toMutableList()
    val profile = runCatching { contactProfileDao.getByEmail(acc.accountId, q) }.getOrNull()
    if (profile != null) {
      snippets.add(0, "Hồ sơ lưu cục bộ: ${profile.displayName} (${profile.role}) - ${profile.notes}")
    }
    val commitments = runCatching {
      trackedRecordDao.getOpenByType(acc.accountId, "commitment")
        .filter { it.counterparty.contains(q, ignoreCase = true) || it.title.contains(q, ignoreCase = true) }
    }.getOrDefault(emptyList())
    commitments.forEach { c -> snippets.add("Việc đang mở: ${c.title} (${c.notes})") }

    aiTextHelper.synthesizeProjectRadar(q, snippets, p.aiProvider, p.kiloModelId)
      .onSuccess { report -> _uiState.update { it.copy(isLoadingRadar = false, radarReport = report) } }
      .onFailure { err -> _uiState.update { it.copy(isLoadingRadar = false, radarError = err.message ?: "Không phân tích được Radar.") } }
  }

  private fun analyzeVisionImage() = viewModelScope.launch {
    val st = _uiState.value
    val bytes = st.visionImagePreviewBytes ?: run {
      _uiState.update { it.copy(visionError = "Chụp hoặc chọn một ảnh trước.") }
      return@launch
    }
    val p = prefsSource.preferences.firstOrNull() ?: return@launch
    _uiState.update { it.copy(isAnalyzingVision = true, visionError = null) }
    aiTextHelper.analyzeVisionImage(bytes, st.visionMimeType, st.visionMode, st.visionPrompt, p.aiProvider, p.kiloModelId)
      .onSuccess { res -> _uiState.update { it.copy(isAnalyzingVision = false, visionResult = res) } }
      .onFailure { err -> _uiState.update { it.copy(isAnalyzingVision = false, visionError = err.message ?: "Không đọc được ảnh.") } }
  }

  private fun saveVisionReceipt() = viewModelScope.launch {
    val acc = authRepository.activeAccount.value ?: return@launch
    val res = _uiState.value.visionResult ?: return@launch
    val now = System.currentTimeMillis()
    trackedRecordDao.upsert(
      TrackedRecordEntity(
        id = safeId("exp_vis_$now"),
        accountId = acc.accountId,
        type = "expense",
        title = res.title.ifBlank { "Hóa đơn quét ảnh" },
        counterparty = res.merchantOrSender,
        amount = res.amount,
        currency = res.currency.ifBlank { "VND" },
        status = "open",
        notes = buildString {
          if (res.dateIso.isNotBlank()) append("Ngày: ${res.dateIso}. ")
          append(res.summary)
        },
        createdAtMs = now,
        updatedAtMs = now,
      ),
    )
    _effects.trySend(InboxAiHubEffect.ShowMessage("Đã lưu khoản chi vào danh sách theo dõi."))
  }

  private fun openVisionDraftInCompose() {
    val acc = authRepository.activeAccount.value ?: return
    val res = _uiState.value.visionResult ?: return
    _uiState.update { it.copy(activeSheet = InboxAiSheet.NONE) }
    _effects.trySend(
      InboxAiHubEffect.OpenCompose(
        accountId = acc.accountId,
        to = "",
        subject = res.suggestedEmailSubject.ifBlank { res.title },
        body = res.suggestedEmailBody.ifBlank { res.summary },
      ),
    )
  }

  private fun sendVisionSummaryToChat() {
    val res = _uiState.value.visionResult ?: return
    _uiState.update { it.copy(activeSheet = InboxAiSheet.NONE) }
    _effects.trySend(InboxAiHubEffect.AskAiPrompt("Tài liệu vừa quét: ${res.title}\n\n${res.summary}\n\nHãy giúp tôi phân tích chi tiết và đề xuất bước xử lý tiếp theo."))
  }

  private fun scanSubscriptions() = viewModelScope.launch {
    val acc = authRepository.activeAccount.value ?: return@launch
    _uiState.update { it.copy(isScanningSubscriptions = true, subscriptionError = null) }
    val promo = mailRepository.searchThreads(acc.accountId, "category:promotions OR unsubscribe", maxResults = 24)
      .getOrDefault(emptyList())
    val details = mutableMapOf<String, com.nexo.mailai.core.model.ThreadDetail>()
    // Inspect latest thread per distinct sender (capped at 12 calls for fast responsive UX).
    promo.distinctBy { it.senderEmail.lowercase() }.take(12).forEach { s ->
      threadRepository.getThreadDetail(acc.accountId, s.threadId).getOrNull()?.let { d ->
        details[s.threadId] = d
      }
    }
    val grouped = SubscriptionGrouping.groupBySender(promo, details)
    _uiState.update {
      it.copy(
        isScanningSubscriptions = false,
        subscriptions = grouped,
        subscriptionError = if (grouped.isEmpty()) "Không tìm thấy bản tin hoặc email quảng cáo gần đây." else null,
      )
    }
  }

  private fun unsubscribeSender(item: SubscriptionSenderSummary) = viewModelScope.launch {
    _uiState.update { it.copy(subscriptionBusySender = item.senderEmail) }
    val url = item.unsubscribeUrl
    if (url != null && item.unsubscribePostOneClick && SubscriptionGrouping.isSafeHttpsUrl(url)) {
      val ok = withContext(dispatchers.io) {
        runCatching {
          val body = FormBody.Builder().add("List-Unsubscribe", "One-Click").build()
          val req = Request.Builder().url(url).post(body).build()
          okHttpClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
      }
      _uiState.update { it.copy(subscriptionBusySender = null) }
      if (ok) {
        _effects.trySend(InboxAiHubEffect.ShowMessage("Đã gửi yêu cầu hủy đăng ký 1 chạm tới ${item.senderName}."))
      } else {
        _effects.trySend(InboxAiHubEffect.OpenExternalUrl(url))
      }
      return@launch
    }
    _uiState.update { it.copy(subscriptionBusySender = null) }
    when {
      url != null -> _effects.trySend(InboxAiHubEffect.OpenExternalUrl(url))
      !item.unsubscribeMailto.isNullOrBlank() -> _effects.trySend(
        InboxAiHubEffect.OpenExternalUrl(if (SubscriptionGrouping.isSafeMailto(item.unsubscribeMailto)) item.unsubscribeMailto!! else "mailto:${item.unsubscribeMailto}"),
      )
      else -> _effects.trySend(InboxAiHubEffect.ShowMessage("Email này chưa hỗ trợ header hủy đăng ký tự động."))
    }
  }

  private fun bulkModifySenderThreads(item: SubscriptionSenderSummary, trash: Boolean) = viewModelScope.launch {
    val acc = authRepository.activeAccount.value ?: return@launch
    _uiState.update { it.copy(subscriptionBusySender = item.senderEmail) }
    var count = 0
    item.threadIds.forEach { tid ->
      val res = if (trash) mailRepository.trashThread(acc.accountId, tid) else mailRepository.archiveThread(acc.accountId, tid)
      if (res.isSuccess) count++
    }
    _uiState.update { st ->
      st.copy(
        subscriptionBusySender = null,
        subscriptions = st.subscriptions.filterNot { it.senderEmail == item.senderEmail },
      )
    }
    _effects.trySend(
      InboxAiHubEffect.ShowMessage(
        if (trash) "Đã chuyển $count thư của ${item.senderName} vào thùng rác."
        else "Đã lưu trữ $count thư của ${item.senderName}.",
      ),
    )
  }

  private fun MailThreadEntity.toSummary() = MailThreadSummary(
    accountId = accountId,
    threadId = threadId,
    senderName = senderName,
    senderEmail = senderEmail,
    subject = subject,
    snippet = snippet,
    timestampMs = timestampMs,
    isUnread = isUnread,
    isStarred = isStarred,
    isImportant = isImportant,
    hasAttachments = hasAttachments,
    labelIds = emptyList(),
    messageCount = messageCount,
    avatarColorIndex = avatarColorIndex,
  )
}
