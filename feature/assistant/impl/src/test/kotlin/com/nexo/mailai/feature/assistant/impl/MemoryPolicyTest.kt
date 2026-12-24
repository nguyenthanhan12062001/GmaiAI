package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.AiMemoryItem
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryPolicyTest {

  private val json = Json { ignoreUnknownKeys = true }

  @Test
  fun similarityAndKeywordMatchingWorkForVietnameseAndEnglish() {
    assertTrue(
      MemoryMatch.similar(
        "Luôn ký tên là Nguyen Thanh Binh ở cuối email công việc",
        "Luôn ký tên là Nguyen Thanh Binh ở cuối email đối ngoại",
      ),
    )
    assertFalse(
      MemoryMatch.similar(
        "Gửi báo cáo doanh thu mỗi sáng thứ hai",
        "Sếp ưu tiên trả lời ngắn gọn bằng tiếng Anh",
      ),
    )
    assertTrue(MemoryMatch.matchesKeywords("hóa đơn, thanh toán", "Tìm giúp tôi hóa đơn tháng trước"))
    assertFalse(MemoryMatch.matchesKeywords("hóa đơn, thanh toán", "Họp dự án ngày mai"))
  }

  @Test
  fun thirtyDayHalfLifeDecayReducesWeightForOlderMemories() {
    val now = 1_750_000_000_000L
    val fresh = AiMemoryItem(
      id = "m1",
      accountId = "acc",
      content = "Fresh preference",
      updatedAtMs = now,
      lastUsedAtMs = now,
      accessCount = 1,
    )
    val thirtyDaysOld = fresh.copy(
      id = "m2",
      updatedAtMs = now - 30L * 86_400_000L,
      lastUsedAtMs = now - 30L * 86_400_000L,
    )
    val freshWeight = MemoryUse.decayWeight(fresh, now)
    val oldWeight = MemoryUse.decayWeight(thirtyDaysOld, now)
    assertEquals(freshWeight * 0.5, oldWeight, 0.01)
  }

  @Test
  fun promptBuilderEnforcesTriggerOnlyAndPinnedPriority() {
    val now = 1_750_000_000_000L
    val memories = listOf(
      AiMemoryItem(id = "disabled", accountId = "a", content = "Disabled", isEnabled = false, updatedAtMs = now),
      AiMemoryItem(
        id = "trigger_only_miss",
        accountId = "a",
        content = "Payroll rule",
        keywords = "lương, bảng lương",
        triggerOnly = true,
        updatedAtMs = now,
      ),
      AiMemoryItem(
        id = "trigger_only_hit",
        accountId = "a",
        content = "Invoice rule",
        keywords = "hóa đơn, vat",
        triggerOnly = true,
        updatedAtMs = now,
      ),
      AiMemoryItem(id = "pinned", accountId = "a", content = "Always greet politely", isPinned = true, updatedAtMs = now - 5_000),
    )

    val selected = MemoryPromptBuilder.selectForPrompt(memories, query = "Kiểm tra hóa đơn VAT", nowMs = now)
    val ids = selected.map { it.id }
    assertFalse("disabled" in ids)
    assertFalse("trigger_only_miss" in ids)
    assertTrue("trigger_only_hit" in ids)
    assertEquals("pinned", ids.first())
  }

  @Test
  fun softDisableOverflowProtectsPinnedEntriesAtCap() {
    val list = listOf(
      AiMemoryItem(id = "pin_old", accountId = "a", content = "Pinned", isPinned = true, isEnabled = true, lastUsedAtMs = 1L),
      AiMemoryItem(id = "old_1", accountId = "a", content = "Old 1", isPinned = false, isEnabled = true, lastUsedAtMs = 10L),
      AiMemoryItem(id = "old_2", accountId = "a", content = "Old 2", isPinned = false, isEnabled = true, lastUsedAtMs = 20L),
      AiMemoryItem(id = "new_3", accountId = "a", content = "New 3", isPinned = false, isEnabled = true, lastUsedAtMs = 30L),
    )
    val toDisable = MemoryPromptBuilder.softDisableOverflowIds(list, maxCount = 3, incomingNewCount = 1)
    assertEquals(listOf("old_1", "old_2"), toDisable)
  }

  @Test
  fun backupCodecAndConsolidationPreserveDataCleanly() {
    val existing = listOf(
      AiMemoryItem(id = "m1", accountId = "acc1", content = "VIP: Giám đốc Minh", folder = "vip", updatedAtMs = 100L),
      AiMemoryItem(id = "m2", accountId = "acc1", content = "VIP: Chị Lan kế toán", folder = "vip", updatedAtMs = 200L),
      AiMemoryItem(id = "m3", accountId = "acc1", content = "Ghim quan trọng", folder = "vip", isPinned = true, updatedAtMs = 300L),
    )
    val raw = MemoryBackupCodec.encode("acc1", existing, json, nowMs = 500L)
    val reimport = MemoryBackupCodec.decodeAndPlanMerge(
      accountId = "acc1",
      existing = listOf(existing.first()),
      rawJson = raw,
      json = json,
      nowMs = 600L,
    ).getOrThrow()

    assertEquals(2, reimport.toInsert.size)
    assertEquals(1, reimport.summary.skippedDuplicates)

    val clusters = MemoryConsolidation.plan(existing)
    assertEquals(1, clusters.size)
    assertEquals(2, clusters.first().originals.size)
    assertTrue(clusters.first().digestContent.contains("Giám đốc Minh"))
    assertFalse(clusters.first().digestContent.contains("Ghim quan trọng"))
  }
}
