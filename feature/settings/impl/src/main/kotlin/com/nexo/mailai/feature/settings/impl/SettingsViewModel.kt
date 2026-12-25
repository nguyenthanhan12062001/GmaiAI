package com.nexo.mailai.feature.settings.impl

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.GUEST_ACCOUNT_ID
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.EmailTemplateDao
import com.nexo.mailai.core.database.EmailTemplateEntity
import com.nexo.mailai.core.database.LocalRuleDao
import com.nexo.mailai.core.database.LocalRuleEntity
import com.nexo.mailai.core.database.UsageEventDao
import com.nexo.mailai.core.database.UsageStatDao
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.AppPreferences
import com.nexo.mailai.core.model.EmailTemplate
import com.nexo.mailai.core.model.GeminiThinkingMode
import com.nexo.mailai.core.model.LocalRule
import com.nexo.mailai.core.model.LocalRuleAction
import com.nexo.mailai.core.model.MailAccount
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SearchKeyCheckResult
import com.nexo.mailai.core.model.SearchKeyEntry
import com.nexo.mailai.core.model.SearchKeyPool
import com.nexo.mailai.core.model.SwipeAction
import com.nexo.mailai.core.model.ThemeMode
import com.nexo.mailai.core.model.UsageEventRecord
import com.nexo.mailai.core.model.UsageStatSnapshot
import com.nexo.mailai.core.model.WebSearchProviderInfo
import com.nexo.mailai.feature.assistant.api.AiTextHelper
import com.nexo.mailai.feature.assistant.api.AssistantRepository
import com.nexo.mailai.feature.assistant.api.WebSearchSettingsRepository
import com.nexo.mailai.feature.auth.api.AuthRepository
import com.nexo.mailai.feature.inbox.api.MailRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class SettingsUiState(
  val prefs: AppPreferences = AppPreferences(),
  val accounts: List<MailAccount> = emptyList(),
  val activeAccount: MailAccount? = null,
  val memories: List<AiMemoryItem> = emptyList(),
  val kiloModels: List<AiModelInfo> = emptyList(),
  val isLoadingKiloModels: Boolean = false,
  val kiloModelsError: String? = null,
  val searchProviders: List<WebSearchProviderInfo> = emptyList(),
  val searchKeyPools: Map<String, SearchKeyPool> = emptyMap(),
  val searchKeyCheck: Pair<String, SearchKeyCheckResult>? = null,
  val isTestingSearchKey: Boolean = false,
  val templates: List<EmailTemplate> = emptyList(),
  val rules: List<LocalRule> = emptyList(),
  val usageStats: UsageStatSnapshot = UsageStatSnapshot(),
  val usageEvents: List<UsageEventRecord> = emptyList(),
  val notice: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SettingsViewModel @Inject constructor(
  @ApplicationContext private val appContext: Context,
  private val dispatchers: AppDispatchers,
  private val prefsSource: UserPreferencesDataSource,
  private val authRepo: AuthRepository,
  private val mailRepo: MailRepository,
  private val assistantRepo: AssistantRepository,
  private val webSearchRepo: WebSearchSettingsRepository,
  private val aiTextHelper: AiTextHelper,
  private val templateDao: EmailTemplateDao,
  private val localRuleDao: LocalRuleDao,
  private val usageStatDao: UsageStatDao,
  private val usageEventDao: UsageEventDao,
) : ViewModel() {

  private val _uiState = MutableStateFlow(SettingsUiState())
  val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

  init {
    viewModelScope.launch {
      combine(prefsSource.preferences, authRepo.accounts, authRepo.activeAccount) { p, accs, active ->
        Triple(p, accs, active)
      }.collect { (p, accs, active) ->
        val shouldLoadKilo = p.aiProvider == AiProviderId.KILO_FREE &&
          _uiState.value.kiloModels.isEmpty() &&
          !_uiState.value.isLoadingKiloModels
        _uiState.update { it.copy(prefs = p, accounts = accs, activeAccount = active) }
        if (shouldLoadKilo) loadKiloModels()
      }
    }
    viewModelScope.launch {
      authRepo.activeAccount.flatMapLatest { active ->
        assistantRepo.observeMemories(active?.accountId ?: GUEST_ACCOUNT_ID)
      }.collect { list ->
        _uiState.update { it.copy(memories = list) }
      }
    }
    viewModelScope.launch {
      combine(webSearchRepo.observeProviders(), webSearchRepo.observeKeyPools()) { providers, pools ->
        providers to pools
      }.collect { (providers, pools) ->
        _uiState.update { it.copy(searchProviders = providers, searchKeyPools = pools) }
      }
    }
    viewModelScope.launch {
      authRepo.activeAccount.flatMapLatest { active ->
        templateDao.observeTemplates(active?.accountId ?: GUEST_ACCOUNT_ID)
      }.collect { rows ->
        _uiState.update {
          it.copy(templates = rows.map { r -> EmailTemplate(r.id, r.accountId, r.name, r.body, r.shortcut, r.updatedAtMs) })
        }
      }
    }
    viewModelScope.launch {
      authRepo.activeAccount.flatMapLatest { active ->
        localRuleDao.observeRules(active?.accountId ?: GUEST_ACCOUNT_ID)
      }.collect { rows ->
        _uiState.update {
          it.copy(
            rules = rows.map { r ->
              LocalRule(
                id = r.id,
                accountId = r.accountId,
                name = r.name,
                fromContains = r.fromContains,
                subjectContains = r.subjectContains,
                action = runCatching { LocalRuleAction.valueOf(r.action) }.getOrDefault(LocalRuleAction.MARK_READ),
                labelId = r.labelId,
                enabled = r.enabled,
                createdAtMs = r.createdAtMs,
              )
            },
          )
        }
      }
    }
    viewModelScope.launch {
      usageStatDao.observeAll().collect { rows ->
        val map = rows.associate { it.statKey to it.count }
        val breakdown = map.filterKeys { it.startsWith("tool:") }.mapKeys { it.key.removePrefix("tool:") }
        _uiState.update {
          it.copy(
            usageStats = UsageStatSnapshot(
              toolCallsTotal = map["tool_calls_total"] ?: breakdown.values.sum(),
              webSearchCalls = map["web_search_calls"] ?: 0,
              webSearchCacheHits = map["web_search_cache_hits"] ?: 0,
              fallbackSwitches = map["fallback_switches"] ?: 0,
              toolBreakdown = breakdown,
            ),
          )
        }
      }
    }
    viewModelScope.launch {
      usageEventDao.observeAll().collect { rows ->
        _uiState.update { state ->
          state.copy(
            usageEvents = rows.map { r ->
              UsageEventRecord(
                id = r.id,
                conversationId = r.conversationId,
                turnId = r.turnId,
                providerName = r.providerName,
                model = r.model,
                inputTokens = r.inputTokens,
                outputTokens = r.outputTokens,
                cachedTokens = r.cachedTokens,
                cacheWriteTokens = r.cacheWriteTokens,
                reasoningTokens = r.reasoningTokens,
                cacheReported = r.cacheReported,
                createdAtMs = r.createdAtMs,
              )
            },
          )
        }
      }
    }
  }

  fun saveSyncSettings(enabled: Boolean, intervalMinutes: Int, wifiOnly: Boolean, notifyNewMail: Boolean, notifyImportantOnly: Boolean) = viewModelScope.launch {
    prefsSource.setSyncSettings(enabled, intervalMinutes, wifiOnly, notifyNewMail, notifyImportantOnly)
    _uiState.update { it.copy(notice = "Đã cập nhật cài đặt đồng bộ & thông báo.") }
  }

  fun saveVipSenders(senders: Set<String>) = viewModelScope.launch {
    prefsSource.setVipSenders(senders)
    _uiState.update { it.copy(notice = "Đã lưu danh sách người gửi VIP.") }
  }

  fun saveDailyBriefing(enabled: Boolean, morningHour: Int, eveningHour: Int) = viewModelScope.launch {
    prefsSource.setDailyBriefingSettings(enabled, morningHour, eveningHour)
    _uiState.update { it.copy(notice = if (enabled) "Đã bật bản tin tóm tắt sáng/tối." else "Đã tắt bản tin tóm tắt sáng/tối.") }
  }

  fun saveAutoFallback(enabled: Boolean) = viewModelScope.launch { prefsSource.setAutoFallbackToKilo(enabled) }
  fun setShowCacheBadge(enabled: Boolean) = viewModelScope.launch { prefsSource.setShowCacheBadge(enabled) }
  fun setDeferTools(enabled: Boolean) = viewModelScope.launch { prefsSource.setDeferTools(enabled) }
  fun setAutoCompactTokens(tokens: Int) = viewModelScope.launch { prefsSource.setAutoCompactTokens(tokens) }

  fun clearUsageStats() = viewModelScope.launch {
    usageStatDao.clearAll()
    usageEventDao.clearAll()
    _uiState.update { it.copy(notice = "Đã đặt lại thống kê sử dụng & cache.") }
  }

  fun saveAccountSignature(signature: String) = viewModelScope.launch {
    val accId = _uiState.value.activeAccount?.accountId ?: return@launch
    prefsSource.setAccountSignature(accId, signature)
    _uiState.update { it.copy(notice = "Đã lưu chữ ký email.") }
  }

  fun saveCustomInstructions(aboutMe: String, responseStyle: String) = viewModelScope.launch {
    prefsSource.setCustomInstructions(aboutMe, responseStyle)
    _uiState.update { it.copy(notice = "Đã lưu hướng dẫn cá nhân hóa AI.") }
  }

  fun upsertTemplate(name: String, body: String, shortcut: String) = viewModelScope.launch {
    templateDao.upsert(
      EmailTemplateEntity(
        id = safeId("tpl_${System.nanoTime()}"),
        accountId = effectiveAccountId(),
        name = name.trim(),
        body = body.trim(),
        shortcut = shortcut.trim(),
        updatedAtMs = System.currentTimeMillis(),
      ),
    )
    _uiState.update { it.copy(notice = "Đã lưu mẫu email.") }
  }

  fun deleteTemplate(id: String) = viewModelScope.launch { templateDao.deleteById(id) }

  fun upsertRule(name: String, fromContains: String, subjectContains: String, action: LocalRuleAction, labelId: String?) = viewModelScope.launch {
    localRuleDao.upsert(
      LocalRuleEntity(
        id = safeId("rule_${System.nanoTime()}"),
        accountId = effectiveAccountId(),
        name = name.trim(),
        fromContains = fromContains.trim(),
        subjectContains = subjectContains.trim(),
        action = action.name,
        labelId = labelId,
        enabled = true,
        createdAtMs = System.currentTimeMillis(),
      ),
    )
    _uiState.update { it.copy(notice = "Đã tạo quy tắc lọc cục bộ.") }
  }

  fun toggleRule(id: String, enabled: Boolean) = viewModelScope.launch { localRuleDao.setEnabled(id, enabled) }
  fun deleteRule(id: String) = viewModelScope.launch { localRuleDao.deleteById(id) }
  fun setTheme(mode: ThemeMode) = viewModelScope.launch { prefsSource.updateTheme(mode) }

  fun setProvider(provider: AiProviderId, kiloConsent: Boolean? = null) = viewModelScope.launch {
    prefsSource.setAiProvider(provider, kiloConsent)
    if (provider == AiProviderId.KILO_FREE) loadKiloModels()
  }

  fun setKiloModel(modelId: String) = viewModelScope.launch { prefsSource.setKiloModel(modelId) }
  fun setGeminiModel(modelId: String) = viewModelScope.launch { prefsSource.setGeminiModel(modelId) }
  fun setGeminiThinkingLevel(level: GeminiThinkingMode) = viewModelScope.launch { prefsSource.setGeminiThinkingLevel(level) }
  fun setMemoryEnabled(enabled: Boolean) = viewModelScope.launch { prefsSource.setMemoryEnabled(enabled) }
  fun setShowTodoPill(enabled: Boolean) = viewModelScope.launch { prefsSource.setShowTodoPill(enabled) }
  fun setSwipeActions(left: SwipeAction, right: SwipeAction) = viewModelScope.launch { prefsSource.setSwipeActions(left, right) }
  fun setSearchDepth(depth: SearchDepth) = viewModelScope.launch { webSearchRepo.setSearchDepth(depth) }
  fun setSearchProviderEnabled(providerId: String, enabled: Boolean) = viewModelScope.launch { webSearchRepo.setProviderEnabled(providerId, enabled) }

  fun addOrUpdateSearchKey(providerId: String, label: String, rawKey: String, testFirst: Boolean) = viewModelScope.launch {
    val cleanKey = rawKey.trim()
    if (cleanKey.isEmpty()) return@launch
    if (testFirst) {
      _uiState.update { it.copy(isTestingSearchKey = true, searchKeyCheck = null) }
      val result = webSearchRepo.testKey(providerId, cleanKey)
      _uiState.update { it.copy(isTestingSearchKey = false, searchKeyCheck = providerId to result) }
      if (!result.ok) return@launch
    }
    val existingPool = _uiState.value.searchKeyPools[providerId] ?: SearchKeyPool()
    val updatedEntries = if (existingPool.entries.any { it.key == cleanKey }) {
      existingPool.entries.map { entry ->
        if (entry.key == cleanKey) entry.copy(label = label.trim().ifBlank { entry.label }, enabled = true) else entry
      }
    } else {
      val entryLabel = label.trim().ifBlank { "Key #${existingPool.entries.size + 1}" }
      existingPool.entries + SearchKeyEntry(safeId("sk_${System.nanoTime()}"), entryLabel, cleanKey, enabled = true)
    }
    webSearchRepo.putKeyPool(providerId, existingPool.copy(entries = updatedEntries))
    _uiState.update { it.copy(notice = "Đã lưu API key cho $providerId.") }
  }

  fun testSearchKey(providerId: String, rawKey: String) = viewModelScope.launch {
    val cleanKey = rawKey.trim()
    if (cleanKey.isEmpty()) return@launch
    _uiState.update { it.copy(isTestingSearchKey = true, searchKeyCheck = null) }
    val result = webSearchRepo.testKey(providerId, cleanKey)
    _uiState.update { it.copy(isTestingSearchKey = false, searchKeyCheck = providerId to result) }
  }

  fun clearSearchKeyCheck() { _uiState.update { it.copy(searchKeyCheck = null) } }
  fun showNotice(message: String) { _uiState.update { it.copy(notice = message) } }

  fun toggleSearchKeyEntry(providerId: String, keyId: String, enabled: Boolean) = viewModelScope.launch {
    val pool = _uiState.value.searchKeyPools[providerId] ?: return@launch
    webSearchRepo.putKeyPool(providerId, pool.copy(entries = pool.entries.map { if (it.id == keyId) it.copy(enabled = enabled) else it }))
  }

  fun deleteSearchKeyEntry(providerId: String, keyId: String) = viewModelScope.launch {
    val pool = _uiState.value.searchKeyPools[providerId] ?: return@launch
    val remaining = pool.entries.filterNot { it.id == keyId }
    if (remaining.isEmpty()) webSearchRepo.removeKeys(providerId)
    else webSearchRepo.putKeyPool(providerId, pool.copy(entries = remaining))
  }

  private fun effectiveAccountId(): String = _uiState.value.activeAccount?.accountId ?: GUEST_ACCOUNT_ID

  fun upsertMemory(item: AiMemoryItem) = viewModelScope.launch {
    val accountId = effectiveAccountId()
    val now = System.currentTimeMillis()
    val prepared = if (item.id.isBlank()) {
      item.copy(id = safeId("mem_${System.nanoTime()}"), accountId = accountId, updatedAtMs = now, lastUsedAtMs = now)
    } else {
      item.copy(accountId = accountId, updatedAtMs = now)
    }
    assistantRepo.upsertMemory(prepared)
      .onSuccess { _uiState.update { it.copy(notice = "Đã lưu ghi nhớ cá nhân.") } }
      .onFailure { err -> _uiState.update { it.copy(notice = "Lưu thất bại: ${err.message}") } }
  }

  fun setMemoryItemEnabled(id: String, enabled: Boolean) = viewModelScope.launch { assistantRepo.setMemoryEnabled(id, enabled) }
  fun setMemoryItemPinned(id: String, pinned: Boolean) = viewModelScope.launch { assistantRepo.setMemoryPinned(id, pinned) }
  fun deleteMemory(id: String) = viewModelScope.launch { assistantRepo.deleteMemory(id) }

  fun consolidateMemories() = viewModelScope.launch {
    assistantRepo.consolidateMemories(effectiveAccountId())
      .onSuccess { summary ->
        val msg = if (summary.digestCount == 0) "Chưa đủ ghi nhớ cùng nhóm để gom (cần từ 3 mục cùng thư mục)."
        else "Đã gom ${summary.mergedCount} ghi nhớ thành ${summary.digestCount} bản tóm tắt."
        _uiState.update { it.copy(notice = msg) }
      }
      .onFailure { err -> _uiState.update { it.copy(notice = "Gom nhóm thất bại: ${err.message}") } }
  }

  fun exportMemoriesToUri(uri: Uri) = viewModelScope.launch {
    assistantRepo.exportMemoriesJson(effectiveAccountId()).onSuccess { jsonStr ->
      runCatching {
        withContext(dispatchers.io) {
          appContext.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(jsonStr.toByteArray(Charsets.UTF_8))
          } ?: error("Không mở được tệp để ghi")
        }
      }.onSuccess {
        _uiState.update { it.copy(notice = "Đã sao lưu trí nhớ cá nhân ra tệp JSON.") }
      }.onFailure { err ->
        _uiState.update { it.copy(notice = "Ghi tệp thất bại: ${err.message}") }
      }
    }.onFailure { err ->
      _uiState.update { it.copy(notice = "Xuất JSON thất bại: ${err.message}") }
    }
  }

  fun importMemoriesFromUri(uri: Uri) = viewModelScope.launch {
    val rawJson = runCatching {
      withContext(dispatchers.io) {
        appContext.contentResolver.openInputStream(uri)?.use { input ->
          input.bufferedReader(Charsets.UTF_8).readText()
        } ?: error("Không đọc được tệp đã chọn")
      }
    }.getOrElse { err ->
      _uiState.update { it.copy(notice = "Đọc tệp thất bại: ${err.message}") }
      return@launch
    }
    assistantRepo.importMemoriesJson(effectiveAccountId(), rawJson)
      .onSuccess { res ->
        _uiState.update { it.copy(notice = "Đã khôi phục ${res.added} ghi nhớ (bỏ qua ${res.skippedDuplicates} trùng lặp).") }
      }
      .onFailure { err ->
        _uiState.update { it.copy(notice = "Khôi phục thất bại: ${err.message}") }
      }
  }

  fun clearMemories() = viewModelScope.launch {
    assistantRepo.clearMemories(effectiveAccountId())
    _uiState.update { it.copy(notice = "Đã xóa toàn bộ trí nhớ cá nhân hiện tại.") }
  }

  fun clearCache(accountId: String) = viewModelScope.launch {
    mailRepo.clearAccountCache(accountId)
    _uiState.update { it.copy(notice = "Đã xóa cache email cục bộ.") }
  }

  fun removeAccount(accountId: String) = viewModelScope.launch {
    mailRepo.clearAccountCache(accountId)
    authRepo.removeAccount(accountId)
  }

  fun loadKiloModels() {
    if (_uiState.value.isLoadingKiloModels) return
    viewModelScope.launch {
      _uiState.update { it.copy(isLoadingKiloModels = true, kiloModelsError = null) }
      aiTextHelper.fetchKiloFreeModels().onSuccess { models ->
        _uiState.update { it.copy(kiloModels = models, isLoadingKiloModels = false, kiloModelsError = null) }
      }.onFailure { err ->
        _uiState.update { it.copy(isLoadingKiloModels = false, kiloModelsError = err.message) }
      }
    }
  }
}
