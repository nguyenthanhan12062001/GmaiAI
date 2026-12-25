package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.database.AiMemoryEntity
import com.nexo.mailai.core.database.ChatConversationEntity
import com.nexo.mailai.core.database.ChatFolderEntity
import com.nexo.mailai.core.database.ChatMessageEntity
import com.nexo.mailai.core.database.ReminderEntity
import com.nexo.mailai.core.database.UsageEventEntity
import com.nexo.mailai.core.model.AgentStep
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.ChatFolder
import com.nexo.mailai.core.model.ChatHistoryMatch
import com.nexo.mailai.core.model.ChatMemoryReceipt
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.ChatMessageVariant
import com.nexo.mailai.core.model.EmailCitation
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.ReminderItem
import com.nexo.mailai.core.model.ReminderRepeat
import com.nexo.mailai.core.model.UsageEventRecord
import com.nexo.mailai.core.model.WebSourceReceipt
import com.nexo.mailai.feature.assistant.api.AiTextHelper
import com.nexo.mailai.feature.assistant.api.AssistantRepository
import com.nexo.mailai.feature.assistant.api.WebSearchSettingsRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal fun ChatConversationEntity.toDomain(json: Json) = ChatConversation(
  id = id,
  accountId = accountId,
  title = title,
  createdAtMs = createdAtMs,
  updatedAtMs = updatedAtMs,
  isPinned = isPinned,
  providerId = runCatching { AiProviderId.valueOf(providerId) }.getOrDefault(AiProviderId.GEMINI),
  modelId = modelId,
  personaId = personaId,
  personaSnapshotJson = personaSnapshotJson,
  useMemory = useMemory,
  attachedThreadId = attachedThreadId,
  attachedThreadSubject = attachedThreadSubject,
  compactSummary = compactSummary,
  taskStatus = taskStatus,
  taskPauseReason = taskPauseReason,
  folder = folder,
  tags = runCatching { json.decodeFromString<List<String>>(tagsJson) }.getOrDefault(emptyList()),
  parentConversationId = parentConversationId,
  forkedFromMessageId = forkedFromMessageId,
)

internal fun ChatConversation.toEntity(json: Json) = ChatConversationEntity(
  id = id,
  accountId = accountId,
  title = title,
  createdAtMs = createdAtMs,
  updatedAtMs = updatedAtMs,
  isPinned = isPinned,
  providerId = providerId.name,
  modelId = modelId,
  personaId = personaId,
  personaSnapshotJson = personaSnapshotJson,
  useMemory = useMemory,
  attachedThreadId = attachedThreadId,
  attachedThreadSubject = attachedThreadSubject,
  compactSummary = compactSummary,
  taskStatus = taskStatus,
  taskPauseReason = taskPauseReason,
  folder = folder,
  tagsJson = json.encodeToString(tags),
  parentConversationId = parentConversationId,
  forkedFromMessageId = forkedFromMessageId,
)

internal fun ChatFolderEntity.toDomain() = ChatFolder(
  id = id,
  accountId = accountId,
  name = name,
  colorHex = colorHex,
  iconKey = iconKey,
  createdAtMs = createdAtMs,
)

internal fun ChatFolder.toEntity() = ChatFolderEntity(
  id = id,
  accountId = accountId,
  name = name,
  colorHex = colorHex,
  iconKey = iconKey,
  createdAtMs = createdAtMs,
)

internal fun ChatMessageEntity.toDomain(json: Json) = ChatMessage(
  id = id,
  conversationId = conversationId,
  role = runCatching { MessageRole.valueOf(role) }.getOrDefault(MessageRole.ASSISTANT),
  content = content,
  createdAtMs = createdAtMs,
  isStreaming = false,
  steps = runCatching { json.decodeFromString<List<AgentStep>>(stepsJson) }.getOrDefault(emptyList()),
  citations = runCatching { json.decodeFromString<List<EmailCitation>>(citationsJson) }.getOrDefault(emptyList()),
  pendingActions = runCatching { json.decodeFromString<List<PendingAction>>(pendingActionsJson) }.getOrDefault(emptyList()),
  artifacts = runCatching { json.decodeFromString<List<AiArtifact>>(artifactsJson) }.getOrDefault(emptyList()),
  chatHistoryMatches = runCatching { json.decodeFromString<List<ChatHistoryMatch>>(chatHistoryMatchesJson) }.getOrDefault(emptyList()),
  memoryReceipts = runCatching { json.decodeFromString<List<ChatMemoryReceipt>>(memoryReceiptsJson) }.getOrDefault(emptyList()),
  webSources = runCatching { json.decodeFromString<List<WebSourceReceipt>>(webSourcesJson) }.getOrDefault(emptyList()),
  errorTitle = errorTitle,
  errorMessage = errorMessage,
  isAuthError = isAuthError,
  isQuotaExhausted = isQuotaExhausted,
  providerLabel = providerLabel,
  modelId = modelId,
  durationMs = durationMs,
  waitedMs = waitedMs,
  isSystemNotice = isSystemNotice,
  isPinned = isPinned,
  feedback = feedback,
  promptTokens = promptTokens,
  completionTokens = completionTokens,
  cachedInputTokens = cachedInputTokens,
  cacheWriteTokens = cacheWriteTokens,
  cacheReported = cacheReported,
  reasoningContent = reasoningContent,
  contextSummary = contextSummary,
  variants = runCatching { json.decodeFromString<List<ChatMessageVariant>>(variantsJson) }.getOrDefault(emptyList()),
  activeVariantIndex = activeVariantIndex,
)

internal fun ChatMessage.toEntity(accountId: String, json: Json) = ChatMessageEntity(
  id = id,
  conversationId = conversationId,
  accountId = accountId,
  role = role.name,
  content = content,
  createdAtMs = createdAtMs,
  stepsJson = json.encodeToString(steps),
  citationsJson = json.encodeToString(citations),
  pendingActionsJson = json.encodeToString(pendingActions),
  artifactsJson = json.encodeToString(artifacts),
  errorTitle = errorTitle,
  errorMessage = errorMessage,
  isAuthError = isAuthError,
  isQuotaExhausted = isQuotaExhausted,
  providerLabel = providerLabel,
  modelId = modelId,
  durationMs = durationMs,
  waitedMs = waitedMs,
  isSystemNotice = isSystemNotice,
  chatHistoryMatchesJson = json.encodeToString(chatHistoryMatches),
  memoryReceiptsJson = json.encodeToString(memoryReceipts),
  webSourcesJson = json.encodeToString(webSources),
  isPinned = isPinned,
  feedback = feedback,
  promptTokens = promptTokens,
  completionTokens = completionTokens,
  cachedInputTokens = cachedInputTokens,
  cacheWriteTokens = cacheWriteTokens,
  cacheReported = cacheReported,
  reasoningContent = reasoningContent,
  contextSummary = contextSummary,
  variantsJson = json.encodeToString(variants),
  activeVariantIndex = activeVariantIndex,
)

internal fun UsageEventEntity.toDomain() = UsageEventRecord(
  id = id,
  conversationId = conversationId,
  turnId = turnId,
  providerName = providerName,
  model = model,
  inputTokens = inputTokens,
  outputTokens = outputTokens,
  cachedTokens = cachedTokens,
  cacheWriteTokens = cacheWriteTokens,
  reasoningTokens = reasoningTokens,
  cacheReported = cacheReported,
  createdAtMs = createdAtMs,
)

internal fun UsageEventRecord.toEntity() = UsageEventEntity(
  id = id,
  conversationId = conversationId,
  turnId = turnId,
  providerName = providerName,
  model = model,
  inputTokens = inputTokens,
  outputTokens = outputTokens,
  cachedTokens = cachedTokens,
  cacheWriteTokens = cacheWriteTokens,
  reasoningTokens = reasoningTokens,
  cacheReported = cacheReported,
  createdAtMs = createdAtMs,
)

internal fun AiMemoryEntity.toDomain() = AiMemoryItem(
  id = id,
  accountId = accountId,
  content = content,
  category = category,
  updatedAtMs = updatedAtMs,
  accessCount = accessCount,
  keywords = keywords,
  triggerOnly = triggerOnly,
  folder = folder,
  isPinned = isPinned,
  isEnabled = isEnabled,
  lastUsedAtMs = lastUsedAtMs,
)

internal fun AiMemoryItem.toEntity() = AiMemoryEntity(
  id = id,
  accountId = accountId,
  content = content,
  category = category,
  updatedAtMs = updatedAtMs,
  accessCount = accessCount,
  keywords = keywords,
  triggerOnly = triggerOnly,
  folder = folder,
  isPinned = isPinned,
  isEnabled = isEnabled,
  lastUsedAtMs = lastUsedAtMs,
)

internal fun ReminderEntity.toDomain() = ReminderItem(
  id = id,
  accountId = accountId,
  conversationId = conversationId,
  text = text,
  triggerAtMs = triggerAtMs,
  repeat = runCatching { ReminderRepeat.valueOf(repeat) }.getOrDefault(ReminderRepeat.NONE),
  isCancelled = isCancelled,
  createdAtMs = createdAtMs,
)

internal fun ReminderItem.toEntity() = ReminderEntity(
  id = id,
  accountId = accountId,
  conversationId = conversationId,
  text = text,
  triggerAtMs = triggerAtMs,
  repeat = repeat.name,
  isCancelled = isCancelled,
  createdAtMs = createdAtMs,
)

@Module
@InstallIn(SingletonComponent::class)
abstract class AssistantBindingsModule {
  @Binds
  abstract fun bindAssistantRepository(impl: AssistantRepositoryImpl): AssistantRepository

  @Binds
  abstract fun bindAiTextHelper(impl: RunManager): AiTextHelper

  @Binds
  abstract fun bindWebSearchSettingsRepository(impl: WebTools): WebSearchSettingsRepository
}
