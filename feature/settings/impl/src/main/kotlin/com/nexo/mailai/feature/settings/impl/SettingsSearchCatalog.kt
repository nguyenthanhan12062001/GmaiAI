package com.nexo.mailai.feature.settings.impl

import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.AppPreferences
import com.nexo.mailai.core.model.MailAccount
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.ThemeMode
import com.nexo.mailai.core.model.WebSearchProviderInfo
import java.text.Normalizer
import java.util.Locale

enum class SettingsGroupId(
  val title: String,
  val keywords: List<String>,
) {
  ACCOUNTS(
    title = "Tài khoản & Kết nối",
    keywords = listOf("tai khoan", "account", "gmail", "google", "oauth", "dang nhap", "dang xuat", "cache"),
  ),
  AI_MEMORY(
    title = "Trợ lý AI & Trí nhớ",
    keywords = listOf("ai", "tro ly", "assistant", "gemini", "hydrogen", "kilo", "model", "tri nho", "memory", "todo", "tac vu", "huong dan", "custom", "cache", "token", "compact", "fallback"),
  ),
  WEB_SEARCH(
    title = "Tìm kiếm Internet & Web",
    keywords = listOf("web", "search", "tim kiem", "internet", "api", "key", "pool", "duckduckgo", "bing", "brave", "google", "deep research", "chuyen sau"),
  ),
  SYNC_MAIL(
    title = "Đồng bộ, Thông báo & Thư",
    keywords = listOf("dong bo", "sync", "thong bao", "notification", "wifi", "vip", "vuot", "swipe", "mau", "template", "quy tac", "rule", "filter", "loc", "chu ky", "signature", "email", "thu"),
  ),
  APPEARANCE_SYSTEM(
    title = "Giao diện & Hệ thống",
    keywords = listOf("giao dien", "theme", "sang", "toi", "dark", "light", "system", "he thong", "thong ke", "usage", "stats", "token", "cache", "about", "tac gia", "phien ban", "version"),
  ),
}

enum class SettingsItemId(
  val groupId: SettingsGroupId,
  val label: String,
  val keywords: List<String>,
) {
  // Group 1
  GMAIL_ACCOUNTS(
    groupId = SettingsGroupId.ACCOUNTS,
    label = "Tài khoản Gmail & Đăng nhập Google",
    keywords = listOf("tai khoan", "gmail", "google", "dang nhap", "them tai khoan", "oauth", "dang xuat", "xoa cache", "email", "account"),
  ),

  // Group 2
  AI_PROVIDER(
    groupId = SettingsGroupId.AI_MEMORY,
    label = "Nhà cung cấp AI & Model Kilo Free",
    keywords = listOf("gemini", "hydrogen", "flash", "kilo", "kilo free", "provider", "model", "ai", "tro ly", "app check"),
  ),
  MEMORY_AND_TODO(
    groupId = SettingsGroupId.AI_MEMORY,
    label = "Trí nhớ cá nhân & Tác vụ",
    keywords = listOf("tri nho", "ghi nho", "memory", "todo", "tac vu", "vien thuoc", "sao luu", "khoi phuc", "gom nhom", "ghim"),
  ),
  CUSTOM_INSTRUCTIONS(
    groupId = SettingsGroupId.AI_MEMORY,
    label = "Hướng dẫn tùy chỉnh AI",
    keywords = listOf("huong dan", "ca nhan hoa", "custom instructions", "about me", "phong cach", "style", "vai tro", "giong van"),
  ),
  AI_OPTIMIZATION(
    groupId = SettingsGroupId.AI_MEMORY,
    label = "Ngưỡng nén lịch sử, Dự phòng & Cache",
    keywords = listOf("nen lich su", "auto compact", "compact", "token", "cache", "huy hieu", "defer", "cong cu", "fallback", "du phong", "kilo", "tiet kiem"),
  ),

  // Group 3
  SEARCH_DEPTH(
    groupId = SettingsGroupId.WEB_SEARCH,
    label = "Mức độ tìm kiếm",
    keywords = listOf("muc do", "standard", "tieu chuan", "chuan", "deep", "chuyen sau", "nghien cuu sau", "deep research", "tat", "web", "tim kiem"),
  ),
  KEYLESS_SEARCH(
    groupId = SettingsGroupId.WEB_SEARCH,
    label = "Tìm kiếm công khai không cần key",
    keywords = listOf("cong khai", "keyless", "duckduckgo", "bing", "brave", "google", "mien phi", "webview", "internet"),
  ),
  SEARCH_API_POOLS(
    groupId = SettingsGroupId.WEB_SEARCH,
    label = "API Key & Key Pools",
    keywords = listOf("api", "key", "api key", "key pool", "kiem tra key", "test key", "xoay vong", "tavily", "serper", "exa", "tim kiem"),
  ),

  // Group 4
  SYNC_NOTIFICATIONS(
    groupId = SettingsGroupId.SYNC_MAIL,
    label = "Đồng bộ nền, Bản tin AI & Thông báo VIP",
    keywords = listOf("dong bo", "sync", "nen", "chu ky", "15 phut", "30 phut", "1 gio", "3 gio", "wifi", "thong bao", "notification", "vip", "quang cao", "quan trong", "ban tin", "briefing", "sang", "toi", "tom tat"),
  ),
  SWIPE_ACTIONS(
    groupId = SettingsGroupId.SYNC_MAIL,
    label = "Thao tác vuốt thư",
    keywords = listOf("vuot", "swipe", "vuot trai", "vuot phai", "luu tru", "archive", "thung rac", "trash", "da doc", "gan sao", "star"),
  ),
  EMAIL_TEMPLATES(
    groupId = SettingsGroupId.SYNC_MAIL,
    label = "Mẫu email nhanh",
    keywords = listOf("mau", "mau email", "template", "phim tat", "shortcut", "tra loi nhanh", "soan thu"),
  ),
  LOCAL_RULES(
    groupId = SettingsGroupId.SYNC_MAIL,
    label = "Quy tắc lọc thư cục bộ",
    keywords = listOf("quy tac", "loc", "filter", "rule", "tu dong", "nhan", "label", "cuc bo"),
  ),
  ACCOUNT_SIGNATURE(
    groupId = SettingsGroupId.SYNC_MAIL,
    label = "Chữ ký email theo tài khoản",
    keywords = listOf("chu ky", "signature", "tran trong", "cuoi thu", "sign off"),
  ),

  // Group 5
  THEME_MODE(
    groupId = SettingsGroupId.APPEARANCE_SYSTEM,
    label = "Chế độ giao diện",
    keywords = listOf("giao dien", "theme", "toi", "dark", "sang", "light", "he thong", "system", "mau sac"),
  ),
  USAGE_STATS(
    groupId = SettingsGroupId.APPEARANCE_SYSTEM,
    label = "Thống kê sử dụng & Cache",
    keywords = listOf("thong ke", "usage", "stats", "token", "cache", "cache hit", "xoa cache", "dat lai", "model", "tool", "fallback"),
  ),
  ABOUT_APP(
    groupId = SettingsGroupId.APPEARANCE_SYSTEM,
    label = "About & Thông tin tác giả",
    keywords = listOf("about", "gioi thieu", "tac gia", "nguyen thanh an", "mailai", "phien ban", "version", "package", "cong nghe"),
  ),
}

data class SettingsSearchResult(
  val isSearching: Boolean,
  val visibleGroups: List<SettingsGroupId>,
  val matchedItems: Set<SettingsItemId>,
  val matchCountByGroup: Map<SettingsGroupId, Int>,
)

object SettingsSearchCatalog {
  private val COMBINING_MARKS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")

  fun normalize(input: String): String {
    if (input.isBlank()) return ""
    val decomposed = Normalizer.normalize(input.trim().lowercase(Locale.ROOT), Normalizer.Form.NFD)
    return COMBINING_MARKS_REGEX.replace(decomposed, "")
      .replace('đ', 'd')
      .replace('Đ', 'd')
      .replace(Regex("\\s+"), " ")
  }

  fun filter(rawQuery: String): SettingsSearchResult {
    val query = normalize(rawQuery)
    if (query.isEmpty()) {
      return SettingsSearchResult(
        isSearching = false,
        visibleGroups = SettingsGroupId.entries,
        matchedItems = emptySet(),
        matchCountByGroup = emptyMap(),
      )
    }

    val tokens = query.split(' ').filter { it.isNotBlank() }
    val matchedItems = linkedSetOf<SettingsItemId>()
    val countMap = linkedMapOf<SettingsGroupId, Int>()

    for (item in SettingsItemId.entries) {
      val haystack = normalize(
        buildString {
          append(item.label).append(' ')
          append(item.keywords.joinToString(" ")).append(' ')
          append(item.groupId.title)
        },
      )
      if (tokens.all { token -> haystack.contains(token) }) {
        matchedItems.add(item)
        countMap[item.groupId] = (countMap[item.groupId] ?: 0) + 1
      }
    }

    // Fallback: if no specific item matched, check group title/keywords.
    val visibleGroups = if (matchedItems.isNotEmpty()) {
      SettingsGroupId.entries.filter { it in countMap.keys }
    } else {
      SettingsGroupId.entries.filter { group ->
        val groupHaystack = normalize(group.title + " " + group.keywords.joinToString(" "))
        tokens.all { token -> groupHaystack.contains(token) }
      }
    }

    return SettingsSearchResult(
      isSearching = true,
      visibleGroups = visibleGroups,
      matchedItems = matchedItems,
      matchCountByGroup = countMap,
    )
  }

  fun formatAccountsSummary(accounts: List<MailAccount>): String = when (accounts.size) {
    0 -> "Chưa đăng nhập"
    1 -> "1 tài khoản · Đang hoạt động"
    else -> "${accounts.size} tài khoản · Đang hoạt động"
  }

  fun formatAiMemorySummary(
    prefs: AppPreferences,
    memories: List<AiMemoryItem>,
  ): String {
    val providerLabel = when (prefs.aiProvider) {
      AiProviderId.GEMINI -> "Gemini (Hydrogen)"
      AiProviderId.KILO_FREE -> "Kilo Free"
    }
    val memLabel = if (!prefs.memoryEnabled) {
      "Trí nhớ tắt"
    } else {
      "${memories.size} ghi nhớ"
    }
    return "$providerLabel · $memLabel"
  }

  fun formatWebSearchSummary(
    searchDepth: SearchDepth,
    providers: List<WebSearchProviderInfo>,
    disabledProviders: Set<String>,
  ): String {
    val readyCount = providers.count { it.isReady }
    val depthLabel = when (searchDepth) {
      SearchDepth.OFF -> "Tắt"
      SearchDepth.STANDARD -> "Chuẩn"
      SearchDepth.DEEP -> "Chuyên sâu"
      SearchDepth.DEEP_RESEARCH -> "Nghiên cứu sâu"
    }
    val keylessSuffix = if ("keyless" !in disabledProviders && readyCount == 0) {
      "Tìm kiếm công khai bật"
    } else {
      "$readyCount API sẵn sàng"
    }
    return "$depthLabel · $keylessSuffix"
  }

  fun formatSyncMailSummary(
    prefs: AppPreferences,
    templateCount: Int,
    ruleCount: Int,
  ): String {
    val syncLabel = if (!prefs.syncEnabled) {
      "Đồng bộ tắt"
    } else {
      val interval = when (prefs.syncIntervalMinutes) {
        15 -> "15p"
        30 -> "30p"
        60 -> "1g"
        180 -> "3g"
        else -> "${prefs.syncIntervalMinutes}p"
      }
      "Đồng bộ mỗi $interval"
    }
    return "$syncLabel · $templateCount mẫu email · $ruleCount quy tắc"
  }

  fun formatAppearanceSummary(
    themeMode: ThemeMode,
    versionName: String,
  ): String {
    val themeShort = when (themeMode) {
      ThemeMode.DARK -> "Tối (Dark)"
      ThemeMode.LIGHT -> "Sáng (Light)"
      ThemeMode.SYSTEM -> "Hệ thống"
    }
    val cleanVersion = versionName.trim()
    return if (cleanVersion.isNotEmpty()) "$themeShort · v$cleanVersion" else themeShort
  }
}
