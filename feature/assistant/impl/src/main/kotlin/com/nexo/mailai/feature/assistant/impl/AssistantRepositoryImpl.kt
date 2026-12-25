package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.database.ChatDao
import com.nexo.mailai.core.database.ChatFolderDao
import com.nexo.mailai.core.database.MailMergeDao
import com.nexo.mailai.core.database.PromptTemplateDao
import com.nexo.mailai.core.database.PromptTemplateEntity
import com.nexo.mailai.core.database.QueuedMessageEntity
import com.nexo.mailai.core.database.ReminderDao
import com.nexo.mailai.core.database.UsageEventDao
import com.nexo.mailai.core.database.UsageStatDao
import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.ChatFolder
import com.nexo.mailai.core.model.ChatHistoryMatch
import com.nexo.mailai.core.model.ChatMemoryReceipt
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.ChatMessageVariant
import com.nexo.mailai.core.model.PromptTemplate
import com.nexo.mailai.core.model.QueuedUserMessage
import com.nexo.mailai.core.model.ReminderItem
import com.nexo.mailai.core.model.UsageEventRecord
import com.nexo.mailai.feature.assistant.api.AssistantRepository
import com.nexo.mailai.feature.assistant.api.MemoryConsolidateSummary
import com.nexo.mailai.feature.assistant.api.MemoryImportSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

data class MemoryToolSaveResult(
  val receipt: ChatMemoryReceipt? = null,
  val similarWarning: String? = null,
)

@Singleton
class AssistantRepositoryImpl @Inject constructor(
  internal val chatDao: ChatDao,
  private val chatFolderDao: ChatFolderDao,
  private val reminderDao: ReminderDao,
  private val usageStatDao: UsageStatDao,
  private val usageEventDao: UsageEventDao,
  private val promptTemplateDao: PromptTemplateDao,
  private val mailMergeDao: MailMergeDao,
  private val workspaceFileManager: WorkspaceFileManager,
  internal val json: Json,
  internal val dispatchers: AppDispatchers,
) : AssistantRepository {

  override fun observeConversations(accountId: String): Flow<List<ChatConversation>> =
    chatDao.observeConversations(accountId).map { list -> list.map { it.toDomain(json) } }

  override fun observeMessages(conversationId: String): Flow<List<ChatMessage>> =
    chatDao.observeMessages(conversationId).map { list -> list.map { it.toDomain(json) } }

  override fun observeMemories(accountId: String): Flow<List<AiMemoryItem>> =
    chatDao.observeMemories(accountId).map { list -> list.map { it.toDomain() } }

  fun observeQueued(conversationId: String): Flow<List<QueuedUserMessage>> =
    chatDao.observeQueued(conversationId).map { list ->
      list.map { QueuedUserMessage(it.id, it.conversationId, it.text, it.steerImmediately, it.createdAtMs) }
    }

  suspend fun getConversation(id: String): ChatConversation? = withContext(dispatchers.io) {
    chatDao.getConversation(id)?.toDomain(json)
  }

  suspend fun upsertConversation(conv: ChatConversation) = withContext(dispatchers.io) {
    chatDao.upsertConversation(conv.toEntity(json))
  }

  suspend fun renameConversation(id: String, title: String) = withContext(dispatchers.io) {
    chatDao.renameConversation(id, title.trim().take(80), System.currentTimeMillis())
  }

  suspend fun setPinned(id: String, pinned: Boolean) = withContext(dispatchers.io) {
    chatDao.setPinned(id, pinned)
  }

  suspend fun updateConversationFolder(id: String, folder: String?) = withContext(dispatchers.io) {
    chatDao.updateConversationFolder(id, folder?.trim()?.takeIf { it.isNotEmpty() }, System.currentTimeMillis())
  }

  suspend fun updateConversationTags(id: String, tags: List<String>) = withContext(dispatchers.io) {
    chatDao.updateConversationTags(
      id,
      json.encodeToString(tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct()),
      System.currentTimeMillis(),
    )
  }

  suspend fun setMessagePinned(id: String, pinned: Boolean) = withContext(dispatchers.io) {
    chatDao.setMessagePinned(id, pinned)
  }

  suspend fun setMessageFeedback(id: String, feedback: String?) = withContext(dispatchers.io) {
    chatDao.setMessageFeedback(id, feedback)
  }

  suspend fun updateMessageVariantSelection(
    id: String,
    variant: ChatMessageVariant,
    variants: List<ChatMessageVariant>,
    activeIndex: Int,
  ) = withContext(dispatchers.io) {
    chatDao.updateMessageVariantSelection(
      id = id,
      content = variant.content,
      reasoningContent = variant.reasoningContent,
      modelId = variant.modelId,
      variantsJson = json.encodeToString(variants),
      activeVariantIndex = activeIndex,
    )
  }

  fun observePromptTemplates(accountId: String): Flow<List<PromptTemplate>> =
    promptTemplateDao.observeTemplates(accountId).map { list ->
      list.map { PromptTemplate(it.id, it.accountId, it.title, it.content, it.category, it.updatedAtMs) }
    }

  suspend fun upsertPromptTemplate(template: PromptTemplate) = withContext(dispatchers.io) {
    promptTemplateDao.upsert(
      PromptTemplateEntity(
        id = template.id,
        accountId = template.accountId,
        title = template.title.trim().take(60),
        content = template.content.trim().take(2_000),
        category = template.category.ifBlank { "general" },
        updatedAtMs = System.currentTimeMillis(),
      ),
    )
  }

  suspend fun deletePromptTemplate(id: String) = withContext(dispatchers.io) {
    promptTemplateDao.deleteById(id)
  }

  suspend fun findConversationIdsMatchingContent(accountId: String, query: String): Set<String> =
    withContext(dispatchers.io) {
      val clean = query.trim()
      if (clean.length < 2) emptySet()
      else chatDao.findConversationIdsMatchingContent(accountId, escapeLike(clean)).toSet()
    }

  suspend fun forkConversation(
    accountId: String,
    sourceConversationId: String,
    upToMessageId: String,
    newConversationId: String,
  ): ChatConversation? = withContext(dispatchers.io) {
    val source = chatDao.getConversation(sourceConversationId)?.toDomain(json) ?: return@withContext null
    val allMsgs = chatDao.getMessages(sourceConversationId)
    val cutoffIdx = allMsgs.indexOfFirst { it.id == upToMessageId }
    if (cutoffIdx < 0) return@withContext null
    val slice = allMsgs.subList(0, cutoffIdx + 1)
    val now = System.currentTimeMillis()
    val forked = source.copy(
      id = newConversationId,
      title = "Nhánh: ${source.title.take(56)}",
      createdAtMs = now,
      updatedAtMs = now,
      isPinned = false,
      parentConversationId = source.id,
      forkedFromMessageId = upToMessageId,
      taskStatus = "idle",
      taskPauseReason = null,
      isIncognito = false,
    )
    chatDao.upsertConversation(forked.toEntity(json))
    slice.forEachIndexed { index, msg ->
      chatDao.upsertMessage(
        msg.copy(
          id = "${newConversationId}_m$index",
          conversationId = newConversationId,
          accountId = accountId,
          createdAtMs = msg.createdAtMs,
        ),
      )
    }
    forked
  }

  fun observeFolders(accountId: String): Flow<List<ChatFolder>> =
    chatFolderDao.observeFolders(accountId).map { list -> list.map { it.toDomain() } }

  suspend fun upsertFolder(folder: ChatFolder) = withContext(dispatchers.io) {
    chatFolderDao.upsert(folder.toEntity())
  }

  suspend fun deleteFolder(id: String) = withContext(dispatchers.io) {
    chatFolderDao.deleteById(id)
  }

  suspend fun recordStat(key: String, delta: Int = 1) = withContext(dispatchers.io) {
    runCatching { usageStatDao.increment(key, delta) }
  }

  suspend fun recordUsageEvent(event: UsageEventRecord) = withContext(dispatchers.io) {
    runCatching { usageEventDao.insert(event.toEntity()) }
  }

  fun observeUsageEventsForConversation(conversationId: String): Flow<List<UsageEventRecord>> =
    usageEventDao.observeForConversation(conversationId).map { list -> list.map { it.toDomain() } }

  suspend fun saveCompactSummary(id: String, summary: String) = withContext(dispatchers.io) {
    chatDao.saveCompactSummary(id, summary)
  }

  suspend fun updateTaskState(conversationId: String, status: String, reason: String?) = withContext(dispatchers.io) {
    chatDao.updateTaskState(conversationId, status, reason)
  }

  suspend fun markRunningTasksInterrupted() = withContext(dispatchers.io) {
    chatDao.markRunningTasksInterrupted()
  }

  suspend fun deleteConversation(id: String) = withContext(dispatchers.io) {
    usageEventDao.deleteForConversation(id)
    chatDao.deleteMessagesForConversation(id)
    chatDao.deleteConversation(id)
    runCatching {
      mailMergeDao.deleteRowsForConversation(id)
      mailMergeDao.deleteJobsForConversation(id)
    }
    workspaceFileManager.deleteConversationWorkspaceById(id)
  }

  suspend fun getMessages(conversationId: String): List<ChatMessage> = withContext(dispatchers.io) {
    chatDao.getMessages(conversationId).map { it.toDomain(json) }
  }

  suspend fun upsertMessage(accountId: String, message: ChatMessage) = withContext(dispatchers.io) {
    chatDao.upsertMessage(message.toEntity(accountId, json))
  }

  suspend fun deleteMessagesFrom(conversationId: String, fromMs: Long) = withContext(dispatchers.io) {
    chatDao.deleteMessagesFrom(conversationId, fromMs)
  }

  suspend fun enqueueMessage(item: QueuedUserMessage) = withContext(dispatchers.io) {
    chatDao.upsertQueued(QueuedMessageEntity(item.id, item.conversationId, item.text, item.steerImmediately, item.createdAtMs))
  }

  suspend fun dequeueMessage(id: String) = withContext(dispatchers.io) {
    chatDao.deleteQueued(id)
  }

  suspend fun getQueued(conversationId: String): List<QueuedUserMessage> = withContext(dispatchers.io) {
    chatDao.getQueued(conversationId).map {
      QueuedUserMessage(it.id, it.conversationId, it.text, it.steerImmediately, it.createdAtMs)
    }
  }

  suspend fun editQueuedMessage(id: String, newText: String) = withContext(dispatchers.io) {
    val clean = newText.trim()
    if (clean.isEmpty()) chatDao.deleteQueued(id)
    else chatDao.updateQueuedText(id, clean)
  }

  suspend fun moveQueuedMessage(conversationId: String, id: String, delta: Int) = withContext(dispatchers.io) {
    val list = chatDao.getQueued(conversationId)
    val idx = list.indexOfFirst { it.id == id }
    val targetIdx = idx + delta
    if (idx < 0 || targetIdx !in list.indices) return@withContext
    val a = list[idx]
    val b = list[targetIdx]
    chatDao.updateQueuedOrder(a.id, b.createdAtMs)
    chatDao.updateQueuedOrder(b.id, a.createdAtMs)
  }

  suspend fun getMemory(id: String): AiMemoryItem? = withContext(dispatchers.io) {
    chatDao.getMemory(id)?.toDomain()
  }

  suspend fun getMemoriesList(accountId: String): List<AiMemoryItem> = withContext(dispatchers.io) {
    chatDao.getMemories(accountId).map { it.toDomain() }
  }

  suspend fun touchMemoryUsed(id: String) = withContext(dispatchers.io) {
    chatDao.touchMemoryUsed(id, System.currentTimeMillis())
  }

  override suspend fun remember(accountId: String, content: String, category: String): Result<Unit> =
    saveMemoryFromTool(accountId = accountId, content = content, category = category, allowSimilar = true).map { Unit }

  suspend fun saveMemoryFromTool(
    accountId: String,
    content: String,
    category: String = "general",
    folder: String? = null,
    keywords: String = "",
    triggerOnly: Boolean = false,
    memoryId: String? = null,
    previousText: String? = null,
    allowSimilar: Boolean = false,
  ): Result<MemoryToolSaveResult> = saveMemoryFromToolImpl(
    accountId = accountId,
    content = content,
    category = category,
    folder = folder,
    keywords = keywords,
    triggerOnly = triggerOnly,
    memoryId = memoryId,
    previousText = previousText,
    allowSimilar = allowSimilar,
  )

  override suspend fun upsertMemory(item: AiMemoryItem): Result<Unit> = upsertMemoryImpl(item)

  override suspend fun setMemoryEnabled(id: String, enabled: Boolean): Result<Unit> =
    setMemoryEnabledImpl(id, enabled)

  override suspend fun setMemoryPinned(id: String, pinned: Boolean): Result<Unit> = withContext(dispatchers.io) {
    com.nexo.mailai.core.common.runCatchingCancellable { chatDao.setMemoryPinned(id, pinned) }
  }

  override suspend fun exportMemoriesJson(accountId: String): Result<String> = withContext(dispatchers.io) {
    com.nexo.mailai.core.common.runCatchingCancellable {
      val all = chatDao.getMemories(accountId).map { it.toDomain() }
      MemoryBackupCodec.encode(accountId, all, json)
    }
  }

  override suspend fun importMemoriesJson(accountId: String, jsonString: String): Result<MemoryImportSummary> =
    importMemoriesJsonImpl(accountId, jsonString)

  override suspend fun consolidateMemories(accountId: String): Result<MemoryConsolidateSummary> =
    consolidateMemoriesImpl(accountId)

  override suspend fun deleteMemory(id: String): Result<Unit> = withContext(dispatchers.io) {
    com.nexo.mailai.core.common.runCatchingCancellable { chatDao.deleteMemory(id) }
  }

  override suspend fun clearMemories(accountId: String): Result<Unit> = withContext(dispatchers.io) {
    com.nexo.mailai.core.common.runCatchingCancellable { chatDao.clearMemories(accountId) }
  }

  suspend fun searchChats(
    accountId: String,
    currentConversationId: String,
    query: String,
    limit: Int = 5,
  ): List<ChatHistoryMatch> = searchChatsImpl(accountId, currentConversationId, query, limit)

  suspend fun recentChats(
    accountId: String,
    currentConversationId: String,
    limit: Int = 8,
  ): List<ChatHistoryMatch> = recentChatsImpl(accountId, currentConversationId, limit)

  suspend fun readChatSnippet(
    accountId: String,
    conversationId: String,
    messageId: String?,
    around: Int = 1,
  ): Pair<ChatHistoryMatch, String>? = readChatSnippetImpl(accountId, conversationId, messageId, around)

  suspend fun getActiveReminders(accountId: String): List<ReminderItem> = withContext(dispatchers.io) {
    reminderDao.getActiveReminders(accountId).map { it.toDomain() }
  }

  suspend fun saveReminder(item: ReminderItem) = withContext(dispatchers.io) {
    reminderDao.upsertReminder(item.toEntity())
  }

  suspend fun cancelReminder(accountId: String, id: String): ReminderItem? = withContext(dispatchers.io) {
    val row = reminderDao.getReminder(id) ?: return@withContext null
    if (row.accountId != accountId || row.isCancelled) return@withContext null
    reminderDao.cancelReminder(id)
    row.toDomain().copy(isCancelled = true)
  }

  internal fun escapeLike(raw: String): String =
    raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
}
