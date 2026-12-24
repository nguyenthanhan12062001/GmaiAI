package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.feature.assistant.api.MemoryImportSummary
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.Normalizer
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln

internal object MemoryMatch {
  private val wordRegex = Regex("[\\p{L}\\p{N}]+")
  private val filler = setOf(
    "a", "an", "the", "i", "my", "me", "user", "users", "is", "are", "am",
    "to", "of", "and", "for", "in", "on", "it", "this", "that", "please", "remember",
    "tôi", "mình", "bạn", "của", "và", "là", "có", "cho", "về", "nhớ", "ghi", "hãy",
  )

  fun key(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFKC)
      .lowercase(Locale.ROOT)
      .replace(Regex("\\s+"), " ")
      .trim()
      .trimEnd('.', '!', '?')

  fun tokens(text: String): Set<String> =
    wordRegex.findAll(key(text))
      .map { it.value }
      .filter { it.length >= 2 && it !in filler }
      .toSet()

  fun parseKeywords(raw: String): List<String> =
    raw.split(',', ';', '\n')
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .distinctBy { key(it) }
      .take(12)

  fun matchesKeywords(keywordsRaw: String, query: String): Boolean {
    val qKey = key(query)
    if (qKey.isBlank()) return false
    val qTokens = tokens(query)
    val kws = parseKeywords(keywordsRaw)
    if (kws.isEmpty()) return false
    return kws.any { kw ->
      val kwKey = key(kw)
      kwKey.isNotBlank() && (kwKey in qKey || tokens(kw).let { it.isNotEmpty() && it.all { t -> t in qTokens } })
    }
  }

  fun relevance(text: String, keywordsRaw: String, query: String): Double {
    val terms = tokens(query)
    if (terms.isEmpty()) return 0.0
    val content = tokens(text) + tokens(keywordsRaw)
    val matches = terms.intersect(content).size
    val base = matches.toDouble() / terms.size
    val phraseBonus = if (key(query).isNotBlank() && key(text).contains(key(query))) 1.0 else 0.0
    val kwBonus = if (matchesKeywords(keywordsRaw, query)) 0.8 else 0.0
    return base + phraseBonus + kwBonus
  }

  /** Suggests an update rather than duplicating a closely overlapping memory. */
  fun similar(a: String, b: String): Boolean {
    val left = tokens(a)
    val right = tokens(b)
    if (left.isEmpty() || right.isEmpty()) return false
    val common = left.intersect(right).size
    val minSize = minOf(left.size, right.size)
    val maxSize = maxOf(left.size, right.size)
    val overlap = common.toDouble() / minSize
    return overlap >= 0.8 && common >= 3 && minSize.toDouble() / maxSize >= 0.65
  }
}

internal object MemoryUse {
  private const val HALF_LIFE_DAYS = 30.0
  private const val DAY_MS = 86_400_000.0

  fun decayWeight(item: AiMemoryItem, nowMs: Long = System.currentTimeMillis()): Double {
    val refMs = when {
      item.lastUsedAtMs > 0L -> item.lastUsedAtMs
      item.updatedAtMs > 0L -> item.updatedAtMs
      else -> nowMs
    }
    val ageDays = ((nowMs - refMs).coerceAtLeast(0L)) / DAY_MS
    val recency = exp(-ln(2.0) * ageDays / HALF_LIFE_DAYS)
    val freq = 1.0 + ln(1.0 + item.accessCount.coerceAtLeast(0))
    return freq * recency
  }
}

internal object MemoryPromptBuilder {
  const val MAX_CAP_PER_ACCOUNT = 400
  const val MAX_PROMPT_ITEMS = 20
  const val MAX_PROMPT_CHARS = 4_000

  /** Scales memory prompt character budget to the model's effective context window. */
  fun budgetFor(contextLimitTokens: Int): Int = when {
    contextLimitTokens <= 0 -> 2_200
    contextLimitTokens < 16_384 -> 1_200
    contextLimitTokens < 32_768 -> 2_200
    contextLimitTokens < 65_536 -> 3_000
    else -> MAX_PROMPT_CHARS
  }

  data class PromptSelection(
    val picked: List<AiMemoryItem>,
    val overflowCount: Int,
  )

  fun selectForPrompt(
    memories: List<AiMemoryItem>,
    query: String,
    maxItems: Int = MAX_PROMPT_ITEMS,
    maxChars: Int = MAX_PROMPT_CHARS,
    nowMs: Long = System.currentTimeMillis(),
  ): List<AiMemoryItem> = selectWithOverflow(memories, query, maxItems, maxChars, nowMs).picked

  fun selectWithOverflow(
    memories: List<AiMemoryItem>,
    query: String,
    maxItems: Int = MAX_PROMPT_ITEMS,
    maxChars: Int = MAX_PROMPT_CHARS,
    nowMs: Long = System.currentTimeMillis(),
  ): PromptSelection {
    if (memories.isEmpty()) return PromptSelection(emptyList(), 0)
    val eligible = memories.filter { item ->
      if (!item.isEnabled) return@filter false
      if (!item.triggerOnly) return@filter true
      MemoryMatch.matchesKeywords(item.keywords, query)
    }
    val ranked = eligible.sortedByDescending { item ->
      val pinBoost = if (item.isPinned) 100.0 else 0.0
      val rel = MemoryMatch.relevance(item.content, item.keywords, query)
      val decay = MemoryUse.decayWeight(item, nowMs)
      pinBoost + rel * 25.0 + decay * 3.0
    }
    val picked = mutableListOf<AiMemoryItem>()
    var totalChars = 0
    for (item in ranked) {
      if (picked.size >= maxItems) break
      val entryCost = item.content.length + item.folder.length + 24
      if (picked.isNotEmpty() && totalChars + entryCost > maxChars) break
      picked += item
      totalChars += entryCost
    }
    val overflow = (eligible.size - picked.size).coerceAtLeast(0)
    return PromptSelection(picked, overflow)
  }

  /** Returns only IDs that genuinely matched the user query (prevents inflating filler memory scores). */
  fun matchedIdsForQuery(memories: List<AiMemoryItem>, query: String): List<String> {
    if (query.isBlank()) return emptyList()
    return memories
      .filter { MemoryMatch.relevance(it.content, it.keywords, query) > 0.0 }
      .map { it.id }
  }

  /** Returns IDs of oldest unpinned enabled entries that should be soft-disabled when exceeding [maxCount]. */
  fun softDisableOverflowIds(
    memories: List<AiMemoryItem>,
    maxCount: Int = MAX_CAP_PER_ACCOUNT,
    incomingNewCount: Int = 0,
  ): List<String> {
    val enabled = memories.filter { it.isEnabled }
    val excess = (enabled.size + incomingNewCount) - maxCount
    if (excess <= 0) return emptyList()
    return enabled
      .filter { !it.isPinned }
      .sortedBy { item -> item.lastUsedAtMs.takeIf { it > 0L } ?: item.updatedAtMs }
      .take(excess)
      .map { it.id }
  }
}

@Serializable
data class BackupMemoryEntry(
  val id: String,
  val content: String,
  val category: String = "general",
  val folder: String = category,
  val keywords: String = "",
  val triggerOnly: Boolean = false,
  val isPinned: Boolean = false,
  val isEnabled: Boolean = true,
  val updatedAtMs: Long = 0L,
  val lastUsedAtMs: Long = 0L,
  val accessCount: Int = 1,
)

@Serializable
data class BackupMemoryEnvelope(
  val version: Int = 1,
  val exportedAtMs: Long = 0L,
  val accountId: String = "",
  val memories: List<BackupMemoryEntry> = emptyList(),
)

internal data class MemoryImportPlan(
  val toInsert: List<AiMemoryItem>,
  val toDisableIds: List<String>,
  val summary: MemoryImportSummary,
)

internal object MemoryBackupCodec {
  private const val CURRENT_VERSION = 1

  fun encode(accountId: String, memories: List<AiMemoryItem>, json: Json, nowMs: Long = System.currentTimeMillis()): String {
    val envelope = BackupMemoryEnvelope(
      version = CURRENT_VERSION,
      exportedAtMs = nowMs,
      accountId = accountId,
      memories = memories.map {
        BackupMemoryEntry(
          id = it.id,
          content = it.content,
          category = it.category,
          folder = it.folder,
          keywords = it.keywords,
          triggerOnly = it.triggerOnly,
          isPinned = it.isPinned,
          isEnabled = it.isEnabled,
          updatedAtMs = it.updatedAtMs,
          lastUsedAtMs = it.lastUsedAtMs,
          accessCount = it.accessCount,
        )
      },
    )
    return json.encodeToString(envelope)
  }

  fun decodeAndPlanMerge(
    accountId: String,
    existing: List<AiMemoryItem>,
    rawJson: String,
    json: Json,
    nowMs: Long = System.currentTimeMillis(),
  ): Result<MemoryImportPlan> = runCatching {
    val env = json.decodeFromString<BackupMemoryEnvelope>(rawJson)
    require(env.version == CURRENT_VERSION) { "Phiên bản backup không được hỗ trợ (v${env.version})." }
    val seenIds = existing.mapTo(mutableSetOf()) { it.id }
    val seenKeys = existing.mapTo(mutableSetOf()) { "${MemoryMatch.key(it.content)}\u0000${it.folder.lowercase()}" }
    val inserts = mutableListOf<AiMemoryItem>()
    var skipped = 0

    for (entry in env.memories) {
      val cleanContent = entry.content.trim().take(500)
      if (cleanContent.isBlank()) {
        skipped++
        continue
      }
      val folder = entry.folder.ifBlank { entry.category.ifBlank { "general" } }.trim().take(48)
      val dedupeKey = "${MemoryMatch.key(cleanContent)}\u0000${folder.lowercase()}"
      val targetId = entry.id.trim().take(64).ifBlank { safeId("mem_imp_${nowMs}_${inserts.size}") }
      if (targetId in seenIds || dedupeKey in seenKeys) {
        skipped++
        continue
      }
      seenIds += targetId
      seenKeys += dedupeKey
      val cleanKeywords = MemoryMatch.parseKeywords(entry.keywords).joinToString(", ")
      inserts += AiMemoryItem(
        id = targetId,
        accountId = accountId,
        content = cleanContent,
        category = entry.category.ifBlank { "general" }.take(32),
        updatedAtMs = entry.updatedAtMs.takeIf { it > 0L } ?: nowMs,
        accessCount = entry.accessCount.coerceAtLeast(1),
        keywords = cleanKeywords,
        triggerOnly = entry.triggerOnly && cleanKeywords.isNotEmpty(),
        folder = folder,
        isPinned = entry.isPinned,
        isEnabled = entry.isEnabled,
        lastUsedAtMs = entry.lastUsedAtMs.coerceAtLeast(0L),
      )
    }

    val incomingEnabled = inserts.count { it.isEnabled }
    val disableIds = MemoryPromptBuilder.softDisableOverflowIds(
      memories = existing,
      maxCount = MemoryPromptBuilder.MAX_CAP_PER_ACCOUNT,
      incomingNewCount = incomingEnabled,
    )
    val totalActive = (existing.count { it.isEnabled } - disableIds.size + incomingEnabled)
      .coerceAtLeast(0)
      .coerceAtMost(MemoryPromptBuilder.MAX_CAP_PER_ACCOUNT)

    MemoryImportPlan(
      toInsert = inserts,
      toDisableIds = disableIds,
      summary = MemoryImportSummary(
        added = inserts.size,
        skippedDuplicates = skipped,
        softDisabledOverflow = disableIds.size,
        totalActive = totalActive,
      ),
    )
  }
}

internal data class ConsolidationCluster(
  val folder: String,
  val originals: List<AiMemoryItem>,
  val digestContent: String,
)

internal object MemoryConsolidation {
  private const val MAX_DIGEST_CHARS = 3_000

  /**
   * Groups enabled non-digest entries by folder (with >= 2 entries) into clean bullet digests.
   * Originals remain stored with [AiMemoryItem.isEnabled] = false so nothing is permanently lost.
   */
  fun plan(memories: List<AiMemoryItem>): List<ConsolidationCluster> {
    return memories
      .filter { it.isEnabled && !it.isPinned && it.category != "digest" }
      .groupBy { it.folder.ifBlank { it.category }.lowercase(Locale.ROOT) }
      .values
      .mapNotNull { group ->
        if (group.size < 2) return@mapNotNull null
        val folderLabel = group.first().folder.ifBlank { group.first().category }
        val chosen = mutableListOf<AiMemoryItem>()
        val uniqueLines = linkedSetOf<String>()
        for (item in group.sortedBy { it.updatedAtMs }) {
          val normalized = MemoryMatch.key(item.content)
          val line = "• ${item.content.trim()}"
          val candidate = buildDigest(folderLabel, uniqueLines + line)
          if (candidate.length > MAX_DIGEST_CHARS) break
          chosen += item
          if (normalized.isNotBlank()) uniqueLines += line
        }
        if (chosen.size < 2) null else ConsolidationCluster(folderLabel, chosen, buildDigest(folderLabel, uniqueLines))
      }
  }

  private fun buildDigest(folder: String, lines: Collection<String>): String =
    "[Tổng hợp: $folder]\n" + lines.joinToString("\n")
}
