package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.ChatMessageVariant
import com.nexo.mailai.core.model.UsageEventRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Unified storage router for normal (Room-backed) and incognito (RAM-only) conversations.
 * Ensures incognito state is never persisted to disk.
 */
internal class RunIncognitoStore(
  private val repository: AssistantRepositoryImpl,
  private val workspaceFileManager: WorkspaceFileManager,
  private val json: Json,
) {
  private val _incognitoConversations = MutableStateFlow<Map<String, ChatConversation>>(emptyMap())
  private val _incognitoMessages = MutableStateFlow<Map<String, List<ChatMessage>>>(emptyMap())
  private val _incognitoUsageEvents = MutableStateFlow<Map<String, List<UsageEventRecord>>>(emptyMap())

  val incognitoConversations: StateFlow<Map<String, ChatConversation>> = _incognitoConversations.asStateFlow()
  val incognitoMessages: StateFlow<Map<String, List<ChatMessage>>> = _incognitoMessages.asStateFlow()
  val incognitoUsageEvents: StateFlow<Map<String, List<UsageEventRecord>>> = _incognitoUsageEvents.asStateFlow()

  fun isIncognito(conversationId: String): Boolean = _incognitoConversations.value.containsKey(conversationId)

  fun createIncognitoConversation(
    accountId: String,
    provider: AiProviderId = AiProviderId.GEMINI,
    modelId: String = GEMINI_PRIMARY_MODEL,
  ): ChatConversation {
    val now = System.currentTimeMillis()
    val resolvedModel = when (provider) {
      AiProviderId.KILO_FREE -> modelId
      AiProviderId.GEMINI -> modelId.takeIf { it.startsWith("gemini-") } ?: GEMINI_PRIMARY_MODEL
    }
    val conv = ChatConversation(
      id = safeId("incog_$now"),
      accountId = accountId,
      title = "Trò chuyện ẩn danh",
      createdAtMs = now,
      updatedAtMs = now,
      providerId = provider,
      modelId = resolvedModel,
      personaId = AiPersona.NO_MEMORY.id,
      personaSnapshotJson = json.encodeToString(AiPersona.NO_MEMORY),
      useMemory = false,
      isIncognito = true,
    )
    _incognitoConversations.value = _incognitoConversations.value + (conv.id to conv)
    _incognitoMessages.value = _incognitoMessages.value + (conv.id to emptyList())
    return conv
  }

  fun updateIncognitoModel(conversationId: String, provider: AiProviderId, modelId: String) {
    val cur = _incognitoConversations.value[conversationId] ?: return
    val resolvedModel = when (provider) {
      AiProviderId.KILO_FREE -> modelId
      AiProviderId.GEMINI -> modelId.takeIf { it.startsWith("gemini-") } ?: GEMINI_PRIMARY_MODEL
    }
    val updated = cur.copy(
      providerId = provider,
      modelId = resolvedModel,
      updatedAtMs = System.currentTimeMillis(),
    )
    _incognitoConversations.value = _incognitoConversations.value + (conversationId to updated)
  }

  fun clearIncognito(conversationId: String) {
    val conv = _incognitoConversations.value[conversationId]
    _incognitoConversations.value = _incognitoConversations.value - conversationId
    _incognitoMessages.value = _incognitoMessages.value - conversationId
    _incognitoUsageEvents.value = _incognitoUsageEvents.value - conversationId
    if (conv != null) {
      workspaceFileManager.deleteConversationWorkspace(conv.accountId, conversationId)
    } else {
      workspaceFileManager.deleteConversationWorkspaceById(conversationId)
    }
  }

  suspend fun recordUsageAny(event: UsageEventRecord) {
    if (isIncognito(event.conversationId)) {
      val list = _incognitoUsageEvents.value[event.conversationId].orEmpty() + event
      _incognitoUsageEvents.value = _incognitoUsageEvents.value + (event.conversationId to list)
    } else {
      repository.recordUsageEvent(event)
      if (event.inputTokens > 0L) {
        repository.recordStat("llm_input_tokens_total", event.inputTokens.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        repository.recordStat("llm_requests_total", 1)
      }
      if (event.outputTokens > 0L) {
        repository.recordStat("llm_output_tokens_total", event.outputTokens.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
      }
      if (event.cacheReported && event.cachedTokens > 0L) {
        repository.recordStat("llm_cached_tokens_total", event.cachedTokens.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        repository.recordStat("llm_cache_hit_requests", 1)
      }
    }
  }

  suspend fun loadConversationAny(id: String): ChatConversation? =
    _incognitoConversations.value[id] ?: repository.getConversation(id)

  suspend fun loadMessagesAny(id: String): List<ChatMessage> =
    if (isIncognito(id)) _incognitoMessages.value[id].orEmpty() else repository.getMessages(id)

  suspend fun saveConversationAny(conv: ChatConversation) {
    if (conv.isIncognito || isIncognito(conv.id)) {
      _incognitoConversations.value = _incognitoConversations.value + (conv.id to conv)
    } else {
      repository.upsertConversation(conv)
    }
  }

  suspend fun saveMessageAny(accountId: String, msg: ChatMessage) {
    if (isIncognito(msg.conversationId)) {
      val list = _incognitoMessages.value[msg.conversationId].orEmpty().toMutableList()
      val idx = list.indexOfFirst { it.id == msg.id }
      if (idx >= 0) list[idx] = msg else list.add(msg)
      _incognitoMessages.value = _incognitoMessages.value + (msg.conversationId to list.sortedBy { it.createdAtMs })
    } else {
      repository.upsertMessage(accountId, msg)
    }
  }

  suspend fun updateTaskStateAny(conversationId: String, status: String, reason: String?) {
    if (isIncognito(conversationId)) {
      _incognitoConversations.value[conversationId]?.let { c ->
        _incognitoConversations.value = _incognitoConversations.value + (
          conversationId to c.copy(taskStatus = status, taskPauseReason = reason)
        )
      }
    } else {
      repository.updateTaskState(conversationId, status, reason)
    }
  }

  suspend fun deleteMessagesFromAny(conversationId: String, fromTimestampMs: Long) {
    if (isIncognito(conversationId)) {
      val kept = _incognitoMessages.value[conversationId].orEmpty()
        .filter { it.createdAtMs < fromTimestampMs }
      _incognitoMessages.value = _incognitoMessages.value + (conversationId to kept)
    } else {
      repository.deleteMessagesFrom(conversationId, fromTimestampMs)
    }
  }

  suspend fun selectVariantAny(
    conversationId: String,
    messageId: String,
    chosen: ChatMessageVariant,
    variants: List<ChatMessageVariant>,
    index: Int,
  ) {
    if (isIncognito(conversationId)) {
      val next = _incognitoMessages.value[conversationId].orEmpty().map { m ->
        if (m.id == messageId) {
          m.copy(
            content = chosen.content,
            reasoningContent = chosen.reasoningContent,
            modelId = chosen.modelId,
            activeVariantIndex = index,
          )
        } else m
      }
      _incognitoMessages.value = _incognitoMessages.value + (conversationId to next)
    } else {
      repository.updateMessageVariantSelection(messageId, chosen, variants, index)
    }
  }
}
