package com.nexo.mailai.feature.assistant.impl

import androidx.lifecycle.viewModelScope
import com.nexo.mailai.core.common.GUEST_ACCOUNT_ID
import com.nexo.mailai.core.model.AiProviderId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
internal fun AssistantViewModel.observeAllStreams() {
  viewModelScope.launch {
    combine(
      authRepository.activeAccount.flatMapLatest { acc ->
        repository.observeConversations(acc?.accountId ?: GUEST_ACCOUNT_ID)
      },
      runManager.incognitoConversations,
      authRepository.activeAccount,
    ) { dbList, incogMap, acc ->
      Triple(dbList, incogMap, acc)
    }.collect { (dbList, incogMap, acc) ->
      _uiState.update { state ->
        val currentId = activeConversationId.value
        val activeIncog = currentId?.let { incogMap[it] }
        val chosen = activeIncog ?: dbList.firstOrNull { it.id == currentId } ?: dbList.firstOrNull()
        if (chosen != null && currentId != chosen.id) activeConversationId.value = chosen.id
        state.copy(
          activeAccount = acc,
          conversations = dbList,
          activeConversation = chosen,
          isIncognitoActive = chosen?.isIncognito == true,
        )
      }
    }
  }

  viewModelScope.launch {
    combine(
      activeConversationId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else repository.observeMessages(id)
      },
      runManager.incognitoMessages,
      activeConversationId,
    ) { dbMsgs, incogMsgs, id ->
      if (id != null && incogMsgs.containsKey(id)) incogMsgs[id].orEmpty() else dbMsgs
    }.collect { msgs ->
      _uiState.update { it.copy(messages = msgs) }
    }
  }

  viewModelScope.launch {
    activeConversationId.flatMapLatest { id ->
      if (id == null || runManager.isIncognito(id)) flowOf(emptyList()) else repository.observeQueued(id)
    }.collect { queued ->
      _uiState.update { it.copy(queuedMessages = queued) }
    }
  }

  viewModelScope.launch {
    combine(activeConversationId, runManager.runs) { id, runs -> id?.let { runs[it] } }
      .collect { run ->
        _uiState.update {
          it.copy(
            isRunning = run?.isRunning == true,
            isSentToModel = run?.isSentToModel == true,
            stallNotice = run?.stallNotice,
            streamingMessage = run?.streamingMessage,
          )
        }
      }
  }

  viewModelScope.launch {
    combine(
      activeConversationId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else repository.observeUsageEventsForConversation(id)
      },
      runManager.incognitoUsageEvents,
      activeConversationId,
    ) { dbEvents, incogEvents, id ->
      if (id != null && incogEvents.containsKey(id)) incogEvents[id].orEmpty() else dbEvents
    }.collect { events ->
      _uiState.update { it.copy(conversationUsageEvents = events) }
    }
  }

  viewModelScope.launch {
    combine(prefs.preferences, authRepository.activeAccount) { p, acc -> p to acc }
      .collect { (p, acc) ->
        val sig = acc?.accountId?.let { p.accountSignatures[it] }.orEmpty()
        val shouldLoadModels = p.aiProvider == AiProviderId.KILO_FREE &&
          _uiState.value.kiloModels.isEmpty() &&
          !_uiState.value.isLoadingKiloModels
        _uiState.update {
          it.copy(
            showTodoPill = p.showTodoPill,
            searchDepth = p.searchDepth,
            accountSignature = sig,
            selectedProvider = p.aiProvider,
            selectedGeminiModelId = p.geminiModelId.takeIf { m -> m.startsWith("gemini-") } ?: GEMINI_PRIMARY_MODEL,
            geminiThinkingLevel = p.geminiThinkingLevel,
            selectedKiloModelId = p.kiloModelId.ifBlank { KILO_DEFAULT_MODEL },
            kiloEnabledWithConsent = p.kiloEnabledWithConsent,
            showCacheBadge = p.showCacheBadge,
            autoCompactTokens = p.autoCompactTokens,
          )
        }
        if (shouldLoadModels) loadKiloModels()
      }
  }

  viewModelScope.launch {
    combine(runManager.contextBreakdowns, activeConversationId) { map, id ->
      id?.let { map[it] }
    }.collect { bd ->
      _uiState.update { it.copy(activeBreakdown = bd) }
    }
  }

  viewModelScope.launch {
    authRepository.activeAccount.flatMapLatest { acc ->
      repository.observeMemories(acc?.accountId ?: GUEST_ACCOUNT_ID)
    }.collect { memories ->
      _uiState.update { it.copy(accountMemories = memories) }
    }
  }

  viewModelScope.launch {
    authRepository.activeAccount.flatMapLatest { acc ->
      repository.observeFolders(acc?.accountId ?: GUEST_ACCOUNT_ID)
    }.collect { folders ->
      _uiState.update { it.copy(folders = folders) }
    }
  }

  viewModelScope.launch {
    authRepository.activeAccount.flatMapLatest { acc ->
      repository.observePromptTemplates(acc?.accountId ?: GUEST_ACCOUNT_ID)
    }.collect { templates ->
      _uiState.update { it.copy(promptTemplates = templates) }
    }
  }

  viewModelScope.launch {
    authRepository.activeAccount.flatMapLatest { acc ->
      if (acc == null) flowOf(emptyList())
      else mailDao.observeThreads(acc.accountId, "INBOX")
    }.collect { threads ->
      _uiState.update {
        it.copy(
          unreadInboxCount = threads.count { t -> t.isUnread },
          importantInboxCount = threads.count { t -> t.isImportant },
          recentThreads = threads.take(10).map { t -> t.threadId to t.subject },
        )
      }
    }
  }

  viewModelScope.launch {
    authRepository.activeAccount.flatMapLatest { acc ->
      if (acc == null) flowOf(emptyList())
      else mailDao.observeLabels(acc.accountId)
    }.collect { labels ->
      _uiState.update {
        it.copy(availableLabels = labels.filter { l -> l.type == "user" }.map { l -> l.name })
      }
    }
  }

  viewModelScope.launch {
    combine(todoStore.todos, todoStore.owner, activeConversationId) { todos, owner, activeId ->
      if (activeId != null && owner == activeId) todos else emptyList()
    }.collect { active ->
      _uiState.update { it.copy(activeTodos = active) }
    }
  }
}
