package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.ChatHistoryMatch
import com.nexo.mailai.core.model.ChatMemoryReceipt
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.feature.assistant.api.MemoryConsolidateSummary
import com.nexo.mailai.feature.assistant.api.MemoryImportSummary
import kotlinx.coroutines.withContext

internal suspend fun AssistantRepositoryImpl.saveMemoryFromToolImpl(
  accountId: String,
  content: String,
  category: String,
  folder: String?,
  keywords: String,
  triggerOnly: Boolean,
  memoryId: String?,
  previousText: String?,
  allowSimilar: Boolean,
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

internal suspend fun AssistantRepositoryImpl.upsertMemoryImpl(item: AiMemoryItem): Result<Unit> = withContext(dispatchers.io) {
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

internal suspend fun AssistantRepositoryImpl.setMemoryEnabledImpl(id: String, enabled: Boolean): Result<Unit> =
  withContext(dispatchers.io) {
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

internal suspend fun AssistantRepositoryImpl.importMemoriesJsonImpl(
  accountId: String,
  jsonString: String,
): Result<MemoryImportSummary> = withContext(dispatchers.io) {
  runCatchingCancellable {
    val existing = chatDao.getMemories(accountId).map { it.toDomain() }
    val plan = MemoryBackupCodec.decodeAndPlanMerge(accountId, existing, jsonString, json).getOrThrow()
    plan.toDisableIds.forEach { chatDao.setMemoryEnabled(it, false) }
    plan.toInsert.forEach { chatDao.upsertMemory(it.toEntity()) }
    plan.summary
  }
}

internal suspend fun AssistantRepositoryImpl.consolidateMemoriesImpl(
  accountId: String,
): Result<MemoryConsolidateSummary> = withContext(dispatchers.io) {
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

internal suspend fun AssistantRepositoryImpl.searchChatsImpl(
  accountId: String,
  currentConversationId: String,
  query: String,
  limit: Int,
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

internal suspend fun AssistantRepositoryImpl.recentChatsImpl(
  accountId: String,
  currentConversationId: String,
  limit: Int,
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

internal suspend fun AssistantRepositoryImpl.readChatSnippetImpl(
  accountId: String,
  conversationId: String,
  messageId: String?,
  around: Int,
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
