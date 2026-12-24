package com.nexo.mailai.feature.settings.impl

import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.AppPreferences
import com.nexo.mailai.core.model.MailAccount
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SearchProviderKind
import com.nexo.mailai.core.model.ThemeMode
import com.nexo.mailai.core.model.WebSearchProviderInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchCatalogTest {

  @Test
  fun blankQueryShowsAllFiveGroupsWithoutHighlights() {
    val result = SettingsSearchCatalog.filter("   ")
    assertFalse(result.isSearching)
    assertEquals(5, result.visibleGroups.size)
    assertTrue(result.matchedItems.isEmpty())
    assertTrue(result.matchCountByGroup.isEmpty())
  }

  @Test
  fun signatureQueryAccentedAndUnaccentedExpandsSyncMailGroup() {
    val accented = SettingsSearchCatalog.filter("chữ ký")
    val unaccented = SettingsSearchCatalog.filter("chu ky")

    assertTrue(accented.isSearching)
    assertEquals(listOf(SettingsGroupId.SYNC_MAIL), accented.visibleGroups)
    assertTrue(SettingsItemId.ACCOUNT_SIGNATURE in accented.matchedItems)

    assertEquals(accented.visibleGroups, unaccented.visibleGroups)
    assertEquals(accented.matchedItems, unaccented.matchedItems)
  }

  @Test
  fun kiloQueryMatchesAiProviderAndOptimization() {
    val result = SettingsSearchCatalog.filter("kilo")
    assertEquals(listOf(SettingsGroupId.AI_MEMORY), result.visibleGroups)
    assertTrue(SettingsItemId.AI_PROVIDER in result.matchedItems)
    assertTrue(SettingsItemId.AI_OPTIMIZATION in result.matchedItems)
    assertEquals(2, result.matchCountByGroup[SettingsGroupId.AI_MEMORY])
  }

  @Test
  fun notificationQueryMatchesSyncNotifications() {
    val result = SettingsSearchCatalog.filter("thông báo")
    assertEquals(listOf(SettingsGroupId.SYNC_MAIL), result.visibleGroups)
    assertTrue(SettingsItemId.SYNC_NOTIFICATIONS in result.matchedItems)
  }

  @Test
  fun memoryQueryMatchesMemoryItemOnly() {
    val result = SettingsSearchCatalog.filter("tri nho")
    assertEquals(listOf(SettingsGroupId.AI_MEMORY), result.visibleGroups)
    assertTrue(SettingsItemId.MEMORY_AND_TODO in result.matchedItems)
  }

  @Test
  fun unmatchedQueryReturnsEmptyVisibleGroups() {
    val result = SettingsSearchCatalog.filter("khongtontaitukhoanay")
    assertTrue(result.isSearching)
    assertTrue(result.visibleGroups.isEmpty())
    assertTrue(result.matchedItems.isEmpty())
  }

  @Test
  fun groupSummaryFormattersReflectCurrentState() {
    assertEquals("Chưa đăng nhập", SettingsSearchCatalog.formatAccountsSummary(emptyList()))
    assertEquals(
      "1 tài khoản · Đang hoạt động",
      SettingsSearchCatalog.formatAccountsSummary(
        listOf(MailAccount(accountId = "1", email = "a@gmail.com", displayName = "An", isActive = true)),
      ),
    )
    assertEquals(
      "Gemini (Hydrogen) · 2 ghi nhớ",
      SettingsSearchCatalog.formatAiMemorySummary(
        AppPreferences(aiProvider = AiProviderId.GEMINI, memoryEnabled = true),
        listOf(
          AiMemoryItem("m1", "1", "a"),
          AiMemoryItem("m2", "1", "b"),
        ),
      ),
    )
    assertEquals(
      "Chuẩn · 1 API sẵn sàng",
      SettingsSearchCatalog.formatWebSearchSummary(
        SearchDepth.STANDARD,
        listOf(
          WebSearchProviderInfo("tavily", "Tavily", SearchProviderKind.AI, "https://tavily.com", "good", isReady = true),
          WebSearchProviderInfo("exa", "Exa", SearchProviderKind.AI, "https://exa.ai", "good", isReady = false),
        ),
        disabledProviders = emptySet(),
      ),
    )
    assertEquals(
      "Đồng bộ mỗi 30p · 4 mẫu email · 2 quy tắc",
      SettingsSearchCatalog.formatSyncMailSummary(
        AppPreferences(syncEnabled = true, syncIntervalMinutes = 30),
        templateCount = 4,
        ruleCount = 2,
      ),
    )
    assertEquals(
      "Tối (Dark) · v1.0.0",
      SettingsSearchCatalog.formatAppearanceSummary(ThemeMode.DARK, "1.0.0"),
    )
  }
}
