package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.AiMemoryEntity
import com.nexo.mailai.core.database.ChatConversationEntity
import com.nexo.mailai.core.database.ChatDao
import com.nexo.mailai.core.database.ChatFolderDao
import com.nexo.mailai.core.database.ChatFolderEntity
import com.nexo.mailai.core.database.ChatMessageEntity
import com.nexo.mailai.core.database.MailMergeDao
import com.nexo.mailai.core.database.PromptTemplateDao
import com.nexo.mailai.core.database.PromptTemplateEntity
import com.nexo.mailai.core.database.QueuedMessageEntity
import com.nexo.mailai.core.database.ReminderDao
import com.nexo.mailai.core.database.ReminderEntity
import com.nexo.mailai.core.database.UsageEventDao
import com.nexo.mailai.core.database.UsageEventEntity
import com.nexo.mailai.core.database.UsageStatDao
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
import com.nexo.mailai.core.model.PromptTemplate
import com.nexo.mailai.core.model.QueuedUserMessage
import com.nexo.mailai.core.model.ReminderItem
import com.nexo.mailai.core.model.ReminderRepeat
import com.nexo.mailai.core.model.UsageEventRecord
import com.nexo.mailai.core.model.WebSourceReceipt
import com.nexo.mailai.feature.assistant.api.AiTextHelper
import com.nexo.mailai.feature.assistant.api.AssistantRepository
import com.nexo.mailai.feature.assistant.api.MemoryConsolidateSummary
import com.nexo.mailai.feature.assistant.api.MemoryImportSummary
import com.nexo.mailai.feature.assistant.api.WebSearchSettingsRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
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
  private val chatDao: ChatDao,
  private val chatFolderDao: ChatFolderDao,
  private val reminderDao: ReminderDao,
  private val usageStatDao: UsageStatDao,
  private val usageEventDao: UsageEventDao,
  private val promptTemplateDao: PromptTemplateDao,
  private val mailMergeDao: MailMergeDao,
  private val workspaceFileManager: WorkspaceFileManager,
  private val json: Json,
  private val dispatchers: AppDispatchers,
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
    chatDao.updateConversationTags(id, json.encodeToString(tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct()), System.currentTimeMillis())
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
    saveMemoryFromTool(
      accountId = accountId,
      content = content,
      category = category,
      allowSimilar = true,
    ).map { Unit }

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
  ): Result<MemoryToolSaveResult> = withContext(dispatchers.io) {
    runCatchingCancellable {
      val clean = content.trim().take(500)
      require(clean.isNotEmpty()) { "Nội dung ghi nhớ trống." }
      val cleanCategory = category.trim().ifBlank { "general" }.take(32)
      val cleanFolder = folder?.trim()?.takeIf { it.isNotEmpty() }?.take(48) ?: cleanCategory
      val cleanKeywords = MemoryMatch.parseKeywords(keywords).joinToString(", ")
      val cleanTriggerOnly = triggerOnly && cleanKeywords.isNotEmpty()
      val now = System.currentTimeMillis()
      val existing = chatDao.getMemories(accountId).map { it.toDomain() }

      if (!memoryId.isNullOrBlank()) {
        val current = existing.firstOrNull { it.id == memoryId }
          ?: throw IllegalArgumentException("Không tìm thấy ghi nhớ với id='$memoryId'.")
        if (previousText.isNullOrBlank() ||
          MemoryMatch.key(current.content) != MemoryMatch.key(previousText)
        ) {
          throw IllegalStateException("Xung đột cập nhật: previous_text không khớp nội dung hiện tại ('${current.content.take(120)}').")
        }
        val unchanged = MemoryMatch.key(current.content) == MemoryMatch.key(clean) &&
          current.folder == cleanFolder &&
          current.keywords == cleanKeywords &&
          current.triggerOnly == cleanTriggerOnly
        if (unchanged) {
          chatDao.touchMemoryUsed(current.id, now)
          return@runCatchingCancellable MemoryToolSaveResult(
            receipt = ChatMemoryReceipt(current.id, "unchanged", current.content.take(90), current.category, current.isEnabled),
          )
        }
        val updated = current.copy(
          content = clean,
          category = cleanCategory,
          folder = cleanFolder,
          keywords = cleanKeywords,
          triggerOnly = cleanTriggerOnly,
          updatedAtMs = now,
          lastUsedAtMs = now,
          accessCount = current.accessCount + 1,
        )
        chatDao.upsertMemory(updated.toEntity())
        return@runCatchingCancellable MemoryToolSaveResult(
          receipt = ChatMemoryReceipt(updated.id, "updated", updated.content.take(90), updated.category, updated.isEnabled),
        )
      }

      val exactDup = existing.firstOrNull { MemoryMatch.key(it.content) == MemoryMatch.key(clean) }
      if (exactDup != null) {
        val mergedKeywords = cleanKeywords.ifBlank { exactDup.keywords }
        val updated = exactDup.copy(
          content = clean,
          category = cleanCategory,
          folder = cleanFolder,
          keywords = mergedKeywords,
          triggerOnly = if (cleanKeywords.isNotBlank()) cleanTriggerOnly else exactDup.triggerOnly,
          isEnabled = true,
          updatedAtMs = now,
          lastUsedAtMs = now,
          accessCount = exactDup.accessCount + 1,
        )
        chatDao.upsertMemory(updated.toEntity())
        val action = if (MemoryMatch.key(exactDup.content) == MemoryMatch.key(clean) && exactDup.isEnabled) "unchanged" else "updated"
        return@runCatchingCancellable MemoryToolSaveResult(
          receipt = ChatMemoryReceipt(updated.id, action, updated.content.take(90), updated.category, true),
        )
      }

      if (!allowSimilar) {
        val nearDup = existing.firstOrNull { it.isEnabled && MemoryMatch.similar(it.content, clean) }
        if (nearDup != null) {
          return@runCatchingCancellable MemoryToolSaveResult(
            similarWarning = "Đã có ghi nhớ gần giống (id=${nearDup.id}): \"${nearDup.content}\". Nếu muốn cập nhật hãy gọi lại `remember` với memory_id=\"${nearDup.id}\" và previous_text=\"${nearDup.content}\", hoặc đặt allow_similar=true để lưu mới.",
          )
        }
      }

      val overflowIds = MemoryPromptBuilder.softDisableOverflowIds(existing, incomingNewCount = 1)
      overflowIds.forEach { id -> chatDao.setMemoryEnabled(id, false) }

      val newItem = AiMemoryItem(
        id = safeId("mem_$now"),
        accountId = accountId,
        content = clean,
        category = cleanCategory,
        updatedAtMs = now,
        accessCount = 1,
        keywords = cleanKeywords,
        triggerOnly = cleanTriggerOnly,
        folder = cleanFolder,
        isPinned = false,
        isEnabled = true,
        lastUsedAtMs = now,
      )
      chatDao.upsertMemory(newItem.toEntity())
      MemoryToolSaveResult(
        receipt = ChatMemoryReceipt(newItem.id, "saved", newItem.content.take(90), newItem.category, true),
      )
    }
  }

  override suspend fun upsertMemory(item: AiMemoryItem): Result<Unit> = withContext(dispatchers.io) {
    runCatchingCancellable {
      val cleanContent = item.content.trim().take(500)
      require(cleanContent.isNotEmpty()) { "Nội dung ghi nhớ trống." }
      val cleanKw = MemoryMatch.parseKeywords(item.keywords).joinToString(", ")
      val now = System.currentTimeMillis()
      val existing = chatDao.getMemories(item.accountId).map { it.toDomain() }
      val isNewOrReEnabled = existing.none { it.id == item.id && it.isEnabled }
      if (item.isEnabled && isNewOrReEnabled) {
        MemoryPromptBuilder.softDisableOverflowIds(existing, incomingNewCount = 1)
          .filter { it != item.id }
          .forEach { chatDao.setMemoryEnabled(it, false) }
      }
      val normalized = item.copy(
        content = cleanContent,
        keywords = cleanKw,
        triggerOnly = item.triggerOnly && cleanKw.isNotEmpty(),
        folder = item.folder.ifBlank { item.category.ifBlank { "general" } }.take(48),
        updatedAtMs = now,
      )
      chatDao.upsertMemory(normalized.toEntity())
    }
  }

  override suspend fun setMemoryEnabled(id: String, enabled: Boolean): Result<Unit> = withContext(dispatchers.io) {
    runCatchingCancellable {
      if (enabled) {
        val current = chatDao.getMemory(id)?.toDomain()
        if (current != null && !current.isEnabled) {
          val existing = chatDao.getMemories(current.accountId).map { it.toDomain() }
          MemoryPromptBuilder.softDisableOverflowIds(existing, incomingNewCount = 1)
            .filter { it != id }
            .forEach { chatDao.setMemoryEnabled(it, false) }
        }
      }
      chatDao.setMemoryEnabled(id, enabled)
    }
  }

  override suspend fun setMemoryPinned(id: String, pinned: Boolean): Result<Unit> = withContext(dispatchers.io) {
    runCatchingCancellable { chatDao.setMemoryPinned(id, pinned) }
  }

  override suspend fun exportMemoriesJson(accountId: String): Result<String> = withContext(dispatchers.io) {
    runCatchingCancellable {
      val all = chatDao.getMemories(accountId).map { it.toDomain() }
      MemoryBackupCodec.encode(accountId, all, json)
    }
  }

  override suspend fun importMemoriesJson(accountId: String, jsonString: String): Result<MemoryImportSummary> =
    withContext(dispatchers.io) {
      runCatchingCancellable {
        val existing = chatDao.getMemories(accountId).map { it.toDomain() }
        val plan = MemoryBackupCodec.decodeAndPlanMerge(accountId, existing, jsonString, json).getOrThrow()
        plan.toDisableIds.forEach { chatDao.setMemoryEnabled(it, false) }
        plan.toInsert.forEach { chatDao.upsertMemory(it.toEntity()) }
        plan.summary
      }
    }

  override suspend fun consolidateMemories(accountId: String): Result<MemoryConsolidateSummary> =
    withContext(dispatchers.io) {
      runCatchingCancellable {
        val existing = chatDao.getMemories(accountId).map { it.toDomain() }
        val clusters = MemoryConsolidation.plan(existing)
        val now = System.currentTimeMillis()
        var mergedCount = 0
        clusters.forEachIndexed { idx, cluster ->
          val digest = AiMemoryItem(
            id = safeId("mem_dig_${now}_$idx"),
            accountId = accountId,
            content = cluster.digestContent,
            category = "digest",
            updatedAtMs = now,
            accessCount = cluster.originals.sumOf { it.accessCount }.coerceAtLeast(1),
            folder = cluster.folder,
            isPinned = false,
            isEnabled = true,
            lastUsedAtMs = now,
          )
          chatDao.upsertMemory(digest.toEntity())
          cluster.originals.forEach { orig ->
            chatDao.setMemoryEnabled(orig.id, false)
            mergedCount++
          }
        }
        MemoryConsolidateSummary(mergedCount = mergedCount, digestCount = clusters.size)
      }
    }

  override suspend fun deleteMemory(id: String): Result<Unit> = withContext(dispatchers.io) {
    runCatchingCancellable { chatDao.deleteMemory(id) }
  }

  override suspend fun clearMemories(accountId: String): Result<Unit> = withContext(dispatchers.io) {
    runCatchingCancellable { chatDao.clearMemories(accountId) }
  }

  // --- Cross-chat recall strictly scoped by accountId ---

  suspend fun searchChats(
    accountId: String,
    currentConversationId: String,
    query: String,
    limit: Int = 5,
  ): List<ChatHistoryMatch> = withContext(dispatchers.io) {
    val clean = query.trim()
    if (clean.length < 2) return@withContext emptyList()
    val escaped = escapeLike(clean)
    val titleHits = chatDao.searchConversationsByTitle(accountId, escaped, 20)
    val msgHits = chatDao.searchMessagesByContent(accountId, escaped, 40)
    val convCache = titleHits.associateBy { it.id }.toMutableMap()
    val bestPerConv = linkedMapOf<String, ChatHistoryMatch>()

    for (msg in msgHits) {
      if (msg.conversationId == currentConversationId) continue
      val conv = convCache.getOrPut(msg.conversationId) {
        chatDao.getConversation(msg.conversationId) ?: continue
      }
      if (conv.accountId != accountId) continue
      if (msg.conversationId !in bestPerConv) {
        bestPerConv[msg.conversationId] = ChatHistoryMatch(
          conversationId = conv.id,
          messageId = msg.id,
          title = conv.title.ifBlank { "Hội thoại cũ" }.take(80),
          excerpt = EmailTextSanitizer.toCleanPlainText(msg.content, 200),
          updatedAtMs = msg.createdAtMs,
        )
      }
    }

    for (conv in titleHits) {
      if (conv.id == currentConversationId || conv.id in bestPerConv) continue
      bestPerConv[conv.id] = ChatHistoryMatch(
        conversationId = conv.id,
        messageId = null,
        title = conv.title.ifBlank { "Hội thoại cũ" }.take(80),
        excerpt = conv.compactSummary?.take(180).orEmpty(),
        updatedAtMs = conv.updatedAtMs,
      )
    }

    bestPerConv.values
      .sortedByDescending { it.updatedAtMs }
      .take(limit.coerceIn(1, 8))
  }

  suspend fun recentChats(
    accountId: String,
    currentConversationId: String,
    limit: Int = 8,
  ): List<ChatHistoryMatch> = withContext(dispatchers.io) {
    chatDao.getRecentConversations(accountId, (limit + 2).coerceAtMost(20))
      .asSequence()
      .filter { it.id != currentConversationId && it.title.isNotBlank() }
      .take(limit.coerceIn(1, 12))
      .map { conv ->
        ChatHistoryMatch(
          conversationId = conv.id,
          messageId = null,
          title = conv.title.take(80),
          excerpt = conv.compactSummary?.take(140).orEmpty(),
          updatedAtMs = conv.updatedAtMs,
        )
      }
      .toList()
  }

  suspend fun readChatSnippet(
    accountId: String,
    conversationId: String,
    messageId: String?,
    around: Int = 1,
  ): Pair<ChatHistoryMatch, String>? = withContext(dispatchers.io) {
    val conv = chatDao.getConversation(conversationId) ?: return@withContext null
    if (conv.accountId != accountId) return@withContext null
    val visible = chatDao.getMessages(conversationId)
      .filter { !it.isSystemNotice && (it.role == MessageRole.USER.name || it.role == MessageRole.ASSISTANT.name) && it.content.isNotBlank() }
    if (visible.isEmpty()) return@withContext null

    val step = around.coerceIn(0, 3)
    val targetIdx = if (messageId.isNullOrBlank()) visible.lastIndex else visible.indexOfFirst { it.id == messageId }
    val window = if (targetIdx >= 0) {
      visible.subList((targetIdx - step).coerceAtLeast(0), (targetIdx + step).coerceAtMost(visible.lastIndex) + 1)
    } else {
      visible.takeLast(step * 2 + 1)
    }
    val anchor = visible.getOrNull(targetIdx) ?: visible.last()
    val body = buildString {
      appendLine("Hội thoại: \"${conv.title.take(80)}\"")
      window.forEach { m ->
        val speaker = if (m.role == MessageRole.USER.name) "Người dùng" else "MailAI"
        appendLine("$speaker: ${m.content.replace("\n", " ").take(450)}")
      }
    }.trim().take(2_500)

    val match = ChatHistoryMatch(
      conversationId = conv.id,
      messageId = anchor.id,
      title = conv.title.ifBlank { "Hội thoại cũ" }.take(80),
      excerpt = anchor.content.replace("\n", " ").take(180),
      updatedAtMs = anchor.createdAtMs,
    )
    match to body
  }

  // --- Email reminders ---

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

  private fun escapeLike(raw: String): String =
    raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
}

private fun ChatConversationEntity.toDomain(json: Json) = ChatConversation(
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

private fun ChatConversation.toEntity(json: Json) = ChatConversationEntity(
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

private fun ChatFolderEntity.toDomain() = ChatFolder(
  id = id,
  accountId = accountId,
  name = name,
  colorHex = colorHex,
  iconKey = iconKey,
  createdAtMs = createdAtMs,
)

private fun ChatFolder.toEntity() = ChatFolderEntity(
  id = id,
  accountId = accountId,
  name = name,
  colorHex = colorHex,
  iconKey = iconKey,
  createdAtMs = createdAtMs,
)

private fun ChatMessageEntity.toDomain(json: Json) = ChatMessage(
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

private fun ChatMessage.toEntity(accountId: String, json: Json) = ChatMessageEntity(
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

private fun UsageEventEntity.toDomain() = UsageEventRecord(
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

private fun UsageEventRecord.toEntity() = UsageEventEntity(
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

private fun AiMemoryEntity.toDomain() = AiMemoryItem(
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

private fun AiMemoryItem.toEntity() = AiMemoryEntity(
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

private fun ReminderEntity.toDomain() = ReminderItem(
  id = id,
  accountId = accountId,
  conversationId = conversationId,
  text = text,
  triggerAtMs = triggerAtMs,
  repeat = runCatching { ReminderRepeat.valueOf(repeat) }.getOrDefault(ReminderRepeat.NONE),
  isCancelled = isCancelled,
  createdAtMs = createdAtMs,
)

private fun ReminderItem.toEntity() = ReminderEntity(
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
