package com.nexo.mailai.feature.assistant.api

import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SearchKeyCheckResult
import com.nexo.mailai.core.model.SearchKeyPool
import com.nexo.mailai.core.model.ThreadDetail
import com.nexo.mailai.core.model.WebSearchProviderInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

@Serializable
data class AssistantRoute(
  val conversationId: String? = null,
  val attachedThreadId: String? = null,
  val attachedThreadSubject: String? = null,
)

/** Unified text-generation helper reused by Thread Summary & Compose AI without leaking :impl. */
interface AiTextHelper {
  suspend fun summarizeThread(thread: ThreadDetail, provider: AiProviderId, kiloModelId: String): Result<String>
  suspend fun assistCompose(
    instruction: String,
    currentBody: String,
    subject: String,
    provider: AiProviderId,
    kiloModelId: String,
  ): Result<String>
  suspend fun fetchKiloFreeModels(): Result<List<AiModelInfo>>
}

/** Exposes Web Search provider configuration, key pools, and live key verification via :api. */
interface WebSearchSettingsRepository {
  fun observeProviders(): Flow<List<WebSearchProviderInfo>>
  fun observeKeyPools(): Flow<Map<String, SearchKeyPool>>
  suspend fun setSearchDepth(depth: SearchDepth)
  suspend fun setProviderEnabled(providerId: String, enabled: Boolean)
  suspend fun putKeyPool(providerId: String, pool: SearchKeyPool)
  suspend fun removeKeys(providerId: String)
  suspend fun testKey(providerId: String, key: String): SearchKeyCheckResult
}

@Serializable
data class MemoryImportSummary(
  val added: Int,
  val skippedDuplicates: Int,
  val softDisabledOverflow: Int,
  val totalActive: Int,
)

@Serializable
data class MemoryConsolidateSummary(
  val mergedCount: Int,
  val digestCount: Int,
)

interface AssistantRepository {
  fun observeConversations(accountId: String): Flow<List<ChatConversation>>
  fun observeMessages(conversationId: String): Flow<List<ChatMessage>>
  fun observeMemories(accountId: String): Flow<List<AiMemoryItem>>
  suspend fun remember(accountId: String, content: String, category: String = "general"): Result<Unit>
  suspend fun upsertMemory(item: AiMemoryItem): Result<Unit>
  suspend fun setMemoryEnabled(id: String, enabled: Boolean): Result<Unit>
  suspend fun setMemoryPinned(id: String, pinned: Boolean): Result<Unit>
  suspend fun exportMemoriesJson(accountId: String): Result<String>
  suspend fun importMemoriesJson(accountId: String, jsonString: String): Result<MemoryImportSummary>
  suspend fun consolidateMemories(accountId: String): Result<MemoryConsolidateSummary>
  suspend fun deleteMemory(id: String): Result<Unit>
  suspend fun clearMemories(accountId: String): Result<Unit>
}
