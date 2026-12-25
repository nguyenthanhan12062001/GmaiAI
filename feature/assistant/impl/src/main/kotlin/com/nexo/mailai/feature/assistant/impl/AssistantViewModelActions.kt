package com.nexo.mailai.feature.assistant.impl

import androidx.lifecycle.viewModelScope
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.SideQuestionEntry
import com.nexo.mailai.core.network.OutboxAttachmentHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun AssistantViewModel.handleSend(steerImmediately: Boolean) {
  val raw = _uiState.value.composerText.trim()
  if (raw.isEmpty()) return
  if (raw.startsWith("/btw ", ignoreCase = true)) {
    _uiState.update { it.copy(composerText = "", showSideSheet = true) }
    handleSideQuestion(raw.drop(5).trim())
    return
  }
  val chips = _uiState.value.contextChips
  viewModelScope.launch {
    val accId = currentAccountId()
    val convId = activeConversationId.value ?: runManager.createNewConversation(accId).id.also {
      activeConversationId.value = it
    }
    composerDraftsByConvId.remove(convId)
    _uiState.update { it.copy(composerText = "", contextChips = emptyList()) }

    val imageParts = mutableListOf<LlmImagePart>()
    val augmented = if (chips.isEmpty()) {
      raw
    } else {
      val contextBlocks = withContext(Dispatchers.IO) {
        chips.map { c ->
          when (c.kind) {
            "label" -> "[Phạm vi nhãn Gmail: ${c.label}]"
            "file" -> {
              val uriStr = c.detail.ifBlank { c.id }
              val read = OutboxAttachmentHelper.readAttachments(appContext, listOf(uriStr)).firstOrNull()
              if (read == null) {
                "[Không thể đọc tệp đính kèm: ${c.label}]"
              } else if (read.mimeType.startsWith("image/", ignoreCase = true)) {
                if (read.bytes.size <= 4 * 1024 * 1024) {
                  imageParts += LlmImagePart(
                    mimeType = read.mimeType,
                    bytes = read.bytes,
                    label = c.label.ifBlank { read.fileName },
                  )
                  "[Ảnh đính kèm: ${c.label.ifBlank { read.fileName }} (${read.bytes.size} bytes)]"
                } else {
                  "[Ảnh đính kèm quá lớn (>4MB): ${c.label.ifBlank { read.fileName }}]"
                }
              } else {
                val extracted = AttachmentTextExtractor.extract(read.fileName.ifBlank { c.label }, read.bytes)
                "<attached_file name=\"${c.label.ifBlank { read.fileName }}\" bytes=\"${read.bytes.size}\">\n$extracted\n</attached_file>"
              }
            }
            else -> "[Ngữ cảnh: ${c.label}]"
          }
        }
      }
      "${contextBlocks.joinToString("\n\n")}\n\n$raw"
    }
    if (imageParts.isNotEmpty()) {
      runManager.attachTurnImages(convId, imageParts)
    }
    runManager.sendOrQueue(convId, accId, augmented, steerImmediately)
  }
}

internal fun AssistantViewModel.handleSelectProvider(provider: AiProviderId) {
  if (provider == AiProviderId.KILO_FREE) {
    if (!_uiState.value.kiloEnabledWithConsent) {
      _uiState.update { it.copy(showKiloConsentDialog = true) }
      return
    }
    viewModelScope.launch {
      val savedModel = _uiState.value.selectedKiloModelId.ifBlank { KILO_DEFAULT_MODEL }
      prefs.setAiProvider(AiProviderId.KILO_FREE)
      switchConversationProvider(AiProviderId.KILO_FREE, savedModel)
      if (_uiState.value.kiloModels.isEmpty()) loadKiloModels()
    }
    return
  }
  viewModelScope.launch {
    val savedGemini = _uiState.value.selectedGeminiModelId.ifBlank { GEMINI_PRIMARY_MODEL }
    prefs.setAiProvider(AiProviderId.GEMINI)
    switchConversationProvider(AiProviderId.GEMINI, savedGemini)
  }
}

internal suspend fun AssistantViewModel.switchConversationProvider(provider: AiProviderId, modelId: String) {
  val conv = _uiState.value.activeConversation ?: return
  if (conv.isIncognito) {
    runManager.updateIncognitoModel(conv.id, provider, modelId)
  } else {
    repository.upsertConversation(conv.copy(providerId = provider, modelId = modelId))
  }
}

internal fun AssistantViewModel.loadKiloModels() {
  if (_uiState.value.isLoadingKiloModels) return
  viewModelScope.launch {
    _uiState.update { it.copy(isLoadingKiloModels = true, kiloModelsError = null) }
    runManager.fetchKiloFreeModels().onSuccess { models ->
      _uiState.update { it.copy(kiloModels = models, isLoadingKiloModels = false, kiloModelsError = null) }
    }.onFailure { err ->
      _uiState.update { it.copy(isLoadingKiloModels = false, kiloModelsError = err.message) }
      _effects.trySend(AssistantEffect.Snackbar("Không tải được danh sách model Kilo: ${err.message}"))
    }
  }
}

internal fun AssistantViewModel.handleSideQuestion(question: String) {
  val q = question.trim()
  val conv = _uiState.value.activeConversation ?: return
  if (q.isEmpty()) return
  _uiState.update {
    it.copy(sideQuestions = it.sideQuestions + SideQuestionEntry(q, "", isLoading = true))
  }
  viewModelScope.launch {
    val stateNow = _uiState.value
    val modelId = if (stateNow.selectedProvider == AiProviderId.KILO_FREE) {
      stateNow.selectedKiloModelId
    } else {
      val preferred = conv.modelId.takeIf { it.startsWith("gemini-") } ?: stateNow.selectedGeminiModelId
      selectGeminiModelByDifficulty(preferred, suggestHeavyModel = false)
    }
    val res = runManager.askSideQuestion(conv.id, q, stateNow.selectedProvider, modelId)
    _uiState.update { state ->
      state.copy(
        sideQuestions = state.sideQuestions.map { e ->
          if (e.question == q && e.isLoading) {
            res.fold(
              onSuccess = { e.copy(answer = it, isLoading = false) },
              onFailure = { e.copy(error = it.message ?: "Lỗi trả lời nhanh", isLoading = false) },
            )
          } else e
        },
      )
    }
  }
}

internal fun AssistantViewModel.updateInlineStatus(keyId: String, status: InlineDraftStatus?) {
  _uiState.update { state ->
    val next = if (status == null) state.inlineDraftStatus - keyId
    else state.inlineDraftStatus + (keyId to status)
    state.copy(inlineDraftStatus = next)
  }
}

internal fun AssistantViewModel.handleSaveInlineDraft(event: AssistantUiEvent.SaveInlineDraft) {
  val convId = activeConversationId.value ?: return
  val accId = authRepository.activeAccount.value?.accountId ?: run {
    _effects.trySend(AssistantEffect.Snackbar("Đăng nhập tài khoản Google để lưu bản nháp vào Gmail."))
    _effects.trySend(AssistantEffect.RequestReLogin)
    return
  }
  updateInlineStatus(event.artifact.id, InlineDraftStatus(isBusy = true))
  viewModelScope.launch {
    runManager.saveInlineDraft(
      conversationId = convId,
      accountId = accId,
      messageId = event.messageId,
      artifact = event.artifact,
      to = event.to,
      subject = event.subject,
      body = event.body,
      cc = event.cc,
      bcc = event.bcc,
      attachmentUris = event.attachments,
    ).onSuccess {
      updateInlineStatus(event.artifact.id, InlineDraftStatus(message = "Đã lưu bản nháp vào Gmail."))
    }.onFailure { err ->
      updateInlineStatus(
        event.artifact.id,
        InlineDraftStatus(message = "Lưu nháp thất bại: ${err.message}", isError = true),
      )
    }
  }
}

internal fun AssistantViewModel.handleSendInlineDraft(event: AssistantUiEvent.SendInlineDraft) {
  val convId = activeConversationId.value ?: return
  val accId = authRepository.activeAccount.value?.accountId ?: run {
    _effects.trySend(AssistantEffect.Snackbar("Đăng nhập tài khoản Google để gửi email qua Gmail."))
    _effects.trySend(AssistantEffect.RequestReLogin)
    return
  }
  updateInlineStatus(event.artifact.id, InlineDraftStatus(isBusy = true))
  viewModelScope.launch {
    runManager.sendInlineDraft(
      conversationId = convId,
      accountId = accId,
      messageId = event.messageId,
      artifact = event.artifact,
      to = event.to,
      subject = event.subject,
      body = event.body,
      cc = event.cc,
      bcc = event.bcc,
      attachmentUris = event.attachments,
    ).onSuccess {
      updateInlineStatus(event.artifact.id, null)
      _effects.trySend(AssistantEffect.Snackbar("Đã gửi email tới ${event.to.trim()}."))
    }.onFailure { err ->
      updateInlineStatus(
        event.artifact.id,
        InlineDraftStatus(message = "Gửi thất bại: ${err.message}", isError = true),
      )
    }
  }
}
