package com.nexo.mailai.feature.settings.impl

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.nexo.mailai.core.designsystem.AccountAvatar
import com.nexo.mailai.core.designsystem.AiProviderSelectorRow
import com.nexo.mailai.core.designsystem.KiloModelBadgesRow
import com.nexo.mailai.core.designsystem.KiloModelPickerBottomSheet
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.formatAiModelLabel
import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.AppPreferences
import com.nexo.mailai.core.model.EmailTemplate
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
import com.nexo.mailai.feature.settings.api.AppBuildMeta
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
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

  fun saveSyncSettings(
    enabled: Boolean,
    intervalMinutes: Int,
    wifiOnly: Boolean,
    notifyNewMail: Boolean,
    notifyImportantOnly: Boolean,
  ) = viewModelScope.launch {
    prefsSource.setSyncSettings(enabled, intervalMinutes, wifiOnly, notifyNewMail, notifyImportantOnly)
    _uiState.update { it.copy(notice = "Đã cập nhật cài đặt đồng bộ & thông báo.") }
  }

  fun saveVipSenders(senders: Set<String>) = viewModelScope.launch {
    prefsSource.setVipSenders(senders)
    _uiState.update { it.copy(notice = "Đã lưu danh sách người gửi VIP.") }
  }

  fun saveDailyBriefing(enabled: Boolean, morningHour: Int, eveningHour: Int) = viewModelScope.launch {
    prefsSource.setDailyBriefingSettings(enabled, morningHour, eveningHour)
    _uiState.update {
      it.copy(notice = if (enabled) "Đã bật bản tin tóm tắt sáng/tối." else "Đã tắt bản tin tóm tắt sáng/tối.")
    }
  }

  fun saveAutoFallback(enabled: Boolean) = viewModelScope.launch {
    prefsSource.setAutoFallbackToKilo(enabled)
  }

  fun setShowCacheBadge(enabled: Boolean) = viewModelScope.launch {
    prefsSource.setShowCacheBadge(enabled)
  }

  fun setDeferTools(enabled: Boolean) = viewModelScope.launch {
    prefsSource.setDeferTools(enabled)
  }

  fun setAutoCompactTokens(tokens: Int) = viewModelScope.launch {
    prefsSource.setAutoCompactTokens(tokens)
  }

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

  fun upsertRule(
    name: String,
    fromContains: String,
    subjectContains: String,
    action: LocalRuleAction,
    labelId: String?,
  ) = viewModelScope.launch {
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
  fun setMemoryEnabled(enabled: Boolean) = viewModelScope.launch { prefsSource.setMemoryEnabled(enabled) }
  fun setShowTodoPill(enabled: Boolean) = viewModelScope.launch { prefsSource.setShowTodoPill(enabled) }
  fun setSwipeActions(left: SwipeAction, right: SwipeAction) = viewModelScope.launch { prefsSource.setSwipeActions(left, right) }

  fun setSearchDepth(depth: SearchDepth) = viewModelScope.launch {
    webSearchRepo.setSearchDepth(depth)
  }

  fun setSearchProviderEnabled(providerId: String, enabled: Boolean) = viewModelScope.launch {
    webSearchRepo.setProviderEnabled(providerId, enabled)
  }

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
        if (entry.key == cleanKey) entry.copy(label = label.trim().ifBlank { entry.label }, enabled = true)
        else entry
      }
    } else {
      val entryLabel = label.trim().ifBlank { "Key #${existingPool.entries.size + 1}" }
      existingPool.entries + SearchKeyEntry(
        id = safeId("sk_${System.nanoTime()}"),
        label = entryLabel,
        key = cleanKey,
        enabled = true,
      )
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

  fun clearSearchKeyCheck() {
    _uiState.update { it.copy(searchKeyCheck = null) }
  }

  fun showNotice(message: String) {
    _uiState.update { it.copy(notice = message) }
  }

  fun toggleSearchKeyEntry(providerId: String, keyId: String, enabled: Boolean) = viewModelScope.launch {
    val pool = _uiState.value.searchKeyPools[providerId] ?: return@launch
    val updated = pool.copy(entries = pool.entries.map { if (it.id == keyId) it.copy(enabled = enabled) else it })
    webSearchRepo.putKeyPool(providerId, updated)
  }

  fun deleteSearchKeyEntry(providerId: String, keyId: String) = viewModelScope.launch {
    val pool = _uiState.value.searchKeyPools[providerId] ?: return@launch
    val remaining = pool.entries.filterNot { it.id == keyId }
    if (remaining.isEmpty()) webSearchRepo.removeKeys(providerId)
    else webSearchRepo.putKeyPool(providerId, pool.copy(entries = remaining))
  }

  private fun effectiveAccountId(): String =
    _uiState.value.activeAccount?.accountId ?: GUEST_ACCOUNT_ID

  fun upsertMemory(item: AiMemoryItem) = viewModelScope.launch {
    val accountId = effectiveAccountId()
    val now = System.currentTimeMillis()
    val prepared = if (item.id.isBlank()) {
      item.copy(
        id = safeId("mem_${System.nanoTime()}"),
        accountId = accountId,
        updatedAtMs = now,
        lastUsedAtMs = now,
      )
    } else {
      item.copy(accountId = accountId, updatedAtMs = now)
    }
    assistantRepo.upsertMemory(prepared)
      .onSuccess { _uiState.update { it.copy(notice = "Đã lưu ghi nhớ cá nhân.") } }
      .onFailure { err -> _uiState.update { it.copy(notice = "Lưu thất bại: ${err.message}") } }
  }

  fun setMemoryItemEnabled(id: String, enabled: Boolean) = viewModelScope.launch {
    assistantRepo.setMemoryEnabled(id, enabled)
  }

  fun setMemoryItemPinned(id: String, pinned: Boolean) = viewModelScope.launch {
    assistantRepo.setMemoryPinned(id, pinned)
  }

  fun deleteMemory(id: String) = viewModelScope.launch { assistantRepo.deleteMemory(id) }

  fun consolidateMemories() = viewModelScope.launch {
    val accountId = effectiveAccountId()
    assistantRepo.consolidateMemories(accountId)
      .onSuccess { summary ->
        val msg = if (summary.digestCount == 0) {
          "Chưa đủ ghi nhớ cùng nhóm để gom (cần từ 3 mục cùng thư mục)."
        } else {
          "Đã gom ${summary.mergedCount} ghi nhớ thành ${summary.digestCount} bản tóm tắt."
        }
        _uiState.update { it.copy(notice = msg) }
      }
      .onFailure { err -> _uiState.update { it.copy(notice = "Gom nhóm thất bại: ${err.message}") } }
  }

  fun exportMemoriesToUri(uri: Uri) = viewModelScope.launch {
    val accountId = effectiveAccountId()
    assistantRepo.exportMemoriesJson(accountId).onSuccess { jsonStr ->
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
    val accountId = effectiveAccountId()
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
    assistantRepo.importMemoriesJson(accountId, rawJson)
      .onSuccess { res ->
        _uiState.update {
          it.copy(notice = "Đã khôi phục ${res.added} ghi nhớ (bỏ qua ${res.skippedDuplicates} trùng lặp).")
        }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
  onBack: () -> Unit,
  onAddAccount: () -> Unit,
  onOpenAbout: () -> Unit,
  versionName: String = "",
  viewModel: SettingsViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  var showKiloPrivacyDialog by remember { mutableStateOf(false) }
  var searchQuery by remember { mutableStateOf("") }
  var manuallyExpanded by remember { mutableStateOf<Set<SettingsGroupId>>(emptySet()) }

  val searchResult = remember(searchQuery) { SettingsSearchCatalog.filter(searchQuery) }
  val isGroupExpanded: (SettingsGroupId) -> Boolean = { groupId ->
    if (searchResult.isSearching) groupId in searchResult.visibleGroups else groupId in manuallyExpanded
  }
  val toggleGroup: (SettingsGroupId) -> Unit = { groupId ->
    if (!searchResult.isSearching) {
      manuallyExpanded = if (groupId in manuallyExpanded) manuallyExpanded - groupId else manuallyExpanded + groupId
    }
  }

  LaunchedEffect(state.prefs.aiProvider) {
    if (state.prefs.aiProvider == AiProviderId.KILO_FREE) viewModel.loadKiloModels()
  }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    topBar = {
      TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        navigationIcon = {
          IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back_button")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại")
          }
        },
        title = {
          Text(
            text = "Cài đặt",
            style = MaterialTheme.typography.titleLarge,
          )
        },
        actions = {
          if (!searchResult.isSearching) {
            val allExpanded = manuallyExpanded.size == SettingsGroupId.entries.size
            TextButton(
              onClick = {
                manuallyExpanded = if (allExpanded) emptySet() else SettingsGroupId.entries.toSet()
              },
              modifier = Modifier.testTag("settings_toggle_all_groups"),
            ) {
              Text(if (allExpanded) "Thu gọn" else "Mở hết")
            }
          }
        },
      )
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
    ) {
      // Sticky Quick Search Bar directly under TopAppBar
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp)
          .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        SettingsSearchBar(
          query = searchQuery,
          onQueryChange = { searchQuery = it },
        )
        if (searchResult.isSearching && searchResult.visibleGroups.isNotEmpty()) {
          Text(
            text = "Tìm thấy ${searchResult.visibleGroups.size} nhóm phù hợp (đã tự mở rộng)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 4.dp),
          )
        }
      }

      Column(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp)
          .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        state.notice?.let { noticeText ->
          Surface(
            color = MailAiPalette.MintBadge.copy(alpha = 0.14f),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = noticeText,
              style = MaterialTheme.typography.bodySmall,
              color = MailAiPalette.MintBadge,
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
          }
        }

        if (searchResult.isSearching && searchResult.visibleGroups.isEmpty()) {
          Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.SearchOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(36.dp),
              )
              Text(
                text = "Không tìm thấy mục cài đặt phù hợp với \"$searchQuery\"",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              TextButton(onClick = { searchQuery = "" }) {
                Text("Xóa tìm kiếm")
              }
            }
          }
        }

        // Nhóm 1: Tài khoản & Kết nối
        if (SettingsGroupId.ACCOUNTS in searchResult.visibleGroups) {
          SettingsAccordionGroup(
            title = SettingsGroupId.ACCOUNTS.title,
            summary = SettingsSearchCatalog.formatAccountsSummary(state.accounts),
            icon = Icons.Rounded.ManageAccounts,
            expanded = isGroupExpanded(SettingsGroupId.ACCOUNTS),
            onToggle = { toggleGroup(SettingsGroupId.ACCOUNTS) },
            matchCount = searchResult.matchCountByGroup[SettingsGroupId.ACCOUNTS] ?: 0,
            testTag = "settings_group_accounts",
          ) {
            SettingsItemBlock(
              highlighted = SettingsItemId.GMAIL_ACCOUNTS in searchResult.matchedItems,
            ) {
              if (state.accounts.isEmpty()) {
                Text(
                  text = "Chưa đăng nhập Gmail. Trợ lý AI và Tìm kiếm Web đang chạy cục bộ và sẽ tự chuyển sang tài khoản Google khi bạn đăng nhập.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              } else {
                state.accounts.forEachIndexed { idx, acc ->
                  if (idx > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                  }
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                      .fillMaxWidth()
                      .padding(vertical = 4.dp),
                  ) {
                    AccountAvatar(account = acc, size = 38.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                      Text(
                        text = acc.displayName,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                      Text(
                        text = acc.email,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                    TextButton(onClick = { viewModel.clearCache(acc.accountId) }) {
                      Text("Xóa cache")
                    }
                    IconButton(onClick = { viewModel.removeAccount(acc.accountId) }) {
                      Icon(
                        Icons.Filled.DeleteOutline,
                        contentDescription = "Đăng xuất",
                        tint = MaterialTheme.colorScheme.error,
                      )
                    }
                  }
                }
              }
              OutlinedButton(
                onClick = onAddAccount,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("settings_add_account"),
              ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (state.accounts.isEmpty()) "Đăng nhập tài khoản Google" else "Thêm tài khoản Google")
              }
            }
          }
        }

        // Nhóm 2: Trợ lý AI & Trí nhớ
        if (SettingsGroupId.AI_MEMORY in searchResult.visibleGroups) {
          SettingsAccordionGroup(
            title = SettingsGroupId.AI_MEMORY.title,
            summary = SettingsSearchCatalog.formatAiMemorySummary(state.prefs, state.memories),
            icon = Icons.Rounded.AutoAwesome,
            expanded = isGroupExpanded(SettingsGroupId.AI_MEMORY),
            onToggle = { toggleGroup(SettingsGroupId.AI_MEMORY) },
            matchCount = searchResult.matchCountByGroup[SettingsGroupId.AI_MEMORY] ?: 0,
            testTag = "settings_group_ai_memory",
          ) {
            SettingsItemBlock(
              highlighted = SettingsItemId.AI_PROVIDER in searchResult.matchedItems,
              title = "Nhà cung cấp AI",
              subtitle = if (state.prefs.aiProvider == AiProviderId.GEMINI) {
                "Mặc định · Bảo mật qua App Check · Không cần API key"
              } else {
                "Dự phòng miễn phí · Đồng bộ trực tiếp với màn hình Chat"
              },
            ) {
              AiProviderSelectorRow(
                activeProvider = state.prefs.aiProvider,
                onSelectProvider = { provider ->
                  if (provider == AiProviderId.KILO_FREE && !state.prefs.kiloEnabledWithConsent) {
                    showKiloPrivacyDialog = true
                  } else {
                    viewModel.setProvider(provider)
                  }
                },
              )
              if (state.prefs.aiProvider == AiProviderId.KILO_FREE) {
                var showKiloSheet by remember { mutableStateOf(false) }
                val activeModelInfo = state.kiloModels.firstOrNull { it.id == state.prefs.kiloModelId }
                val activeKiloLabel = formatAiModelLabel(
                  provider = AiProviderId.KILO_FREE,
                  kiloModelId = state.prefs.kiloModelId,
                  kiloModels = state.kiloModels,
                  maxLength = 40,
                )
                HorizontalDivider(
                  modifier = Modifier.padding(vertical = 4.dp),
                  color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                )
                Text(
                  text = if (state.kiloModels.isNotEmpty()) "Model Kilo Free (${state.kiloModels.size} model)" else "Model Kilo Free",
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                  onClick = {
                    showKiloSheet = true
                    if (state.kiloModels.isEmpty() && !state.isLoadingKiloModels) viewModel.loadKiloModels()
                  },
                  shape = RoundedCornerShape(14.dp),
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(activeKiloLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (activeModelInfo != null) {
                      KiloModelBadgesRow(activeModelInfo)
                    } else if (state.isLoadingKiloModels) {
                      Text(
                        "Đang tải danh sách model…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                    }
                  }
                }
                if (showKiloSheet) {
                  KiloModelPickerBottomSheet(
                    kiloModels = state.kiloModels,
                    selectedModelId = state.prefs.kiloModelId,
                    isLoading = state.isLoadingKiloModels,
                    errorMessage = state.kiloModelsError,
                    onRefresh = { viewModel.loadKiloModels() },
                    onSelectModel = { viewModel.setKiloModel(it) },
                    onDismiss = { showKiloSheet = false },
                  )
                }
              }
            }

            MemorySummaryBlock(
              memories = state.memories,
              memoryEnabled = state.prefs.memoryEnabled,
              showTodoPill = state.prefs.showTodoPill,
              activeAccountEmail = state.activeAccount?.email ?: "guest",
              hasActiveAccount = true,
              highlighted = SettingsItemId.MEMORY_AND_TODO in searchResult.matchedItems,
              onToggleMemoryEnabled = viewModel::setMemoryEnabled,
              onToggleShowTodoPill = viewModel::setShowTodoPill,
              onUpsertMemory = viewModel::upsertMemory,
              onToggleItemEnabled = viewModel::setMemoryItemEnabled,
              onToggleItemPinned = viewModel::setMemoryItemPinned,
              onDeleteMemory = viewModel::deleteMemory,
              onConsolidate = viewModel::consolidateMemories,
              onClearAll = viewModel::clearMemories,
              onExportToUri = viewModel::exportMemoriesToUri,
              onImportFromUri = viewModel::importMemoriesFromUri,
            )

            CustomInstructionsBlock(
              aboutMe = state.prefs.customAboutMe,
              responseStyle = state.prefs.customResponseStyle,
              highlighted = SettingsItemId.CUSTOM_INSTRUCTIONS in searchResult.matchedItems,
              onSaveCustomInstructions = viewModel::saveCustomInstructions,
            )

            AiOptimizationBlock(
              prefs = state.prefs,
              highlighted = SettingsItemId.AI_OPTIMIZATION in searchResult.matchedItems,
              onSaveAutoFallback = viewModel::saveAutoFallback,
              onSaveDeferTools = viewModel::setDeferTools,
              onSaveShowCacheBadge = viewModel::setShowCacheBadge,
              onSaveAutoCompactTokens = viewModel::setAutoCompactTokens,
            )
          }
        }

        // Nhóm 3: Tìm kiếm Internet & Web
        if (SettingsGroupId.WEB_SEARCH in searchResult.visibleGroups) {
          SettingsAccordionGroup(
            title = SettingsGroupId.WEB_SEARCH.title,
            summary = SettingsSearchCatalog.formatWebSearchSummary(
              searchDepth = state.prefs.searchDepth,
              providers = state.searchProviders,
              disabledProviders = state.prefs.disabledSearchProviders,
            ),
            icon = Icons.Rounded.Language,
            expanded = isGroupExpanded(SettingsGroupId.WEB_SEARCH),
            onToggle = { toggleGroup(SettingsGroupId.WEB_SEARCH) },
            matchCount = searchResult.matchCountByGroup[SettingsGroupId.WEB_SEARCH] ?: 0,
            testTag = "settings_group_web_search",
          ) {
            WebSearchAccordionContent(
              searchDepth = state.prefs.searchDepth,
              disabledProviders = state.prefs.disabledSearchProviders,
              providers = state.searchProviders,
              keyPools = state.searchKeyPools,
              keyCheck = state.searchKeyCheck,
              isTestingKey = state.isTestingSearchKey,
              matchedItems = searchResult.matchedItems,
              onSelectDepth = viewModel::setSearchDepth,
              onToggleProvider = viewModel::setSearchProviderEnabled,
              onSaveKey = viewModel::addOrUpdateSearchKey,
              onTestKey = viewModel::testSearchKey,
              onClearCheck = viewModel::clearSearchKeyCheck,
              onToggleKeyEntry = viewModel::toggleSearchKeyEntry,
              onDeleteKeyEntry = viewModel::deleteSearchKeyEntry,
              onNotify = viewModel::showNotice,
            )
          }
        }

        // Nhóm 4: Đồng bộ, Thông báo & Thư
        if (SettingsGroupId.SYNC_MAIL in searchResult.visibleGroups) {
          SettingsAccordionGroup(
            title = SettingsGroupId.SYNC_MAIL.title,
            summary = SettingsSearchCatalog.formatSyncMailSummary(
              prefs = state.prefs,
              templateCount = state.templates.size,
              ruleCount = state.rules.size,
            ),
            icon = Icons.Rounded.NotificationsActive,
            expanded = isGroupExpanded(SettingsGroupId.SYNC_MAIL),
            onToggle = { toggleGroup(SettingsGroupId.SYNC_MAIL) },
            matchCount = searchResult.matchCountByGroup[SettingsGroupId.SYNC_MAIL] ?: 0,
            testTag = "settings_group_sync_mail",
          ) {
            SyncAndNotificationsBlock(
              prefs = state.prefs,
              highlighted = SettingsItemId.SYNC_NOTIFICATIONS in searchResult.matchedItems,
              onSaveSyncSettings = viewModel::saveSyncSettings,
              onSaveVipSenders = viewModel::saveVipSenders,
              onSaveDailyBriefing = viewModel::saveDailyBriefing,
            )

            SettingsItemBlock(
              highlighted = SettingsItemId.SWIPE_ACTIONS in searchResult.matchedItems,
              title = "Thao tác vuốt thư",
            ) {
              Text("Vuốt trái: ${state.prefs.swipeLeftAction.labelVi}", style = MaterialTheme.typography.labelMedium)
              Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(SwipeAction.ARCHIVE, SwipeAction.TRASH, SwipeAction.TOGGLE_READ).forEach { act ->
                  TextButton(onClick = { viewModel.setSwipeActions(act, state.prefs.swipeRightAction) }) {
                    Text(
                      text = act.labelVi,
                      color = if (state.prefs.swipeLeftAction == act) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
              Text("Vuốt phải: ${state.prefs.swipeRightAction.labelVi}", style = MaterialTheme.typography.labelMedium)
              Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(SwipeAction.TOGGLE_READ, SwipeAction.STAR, SwipeAction.ARCHIVE).forEach { act ->
                  TextButton(onClick = { viewModel.setSwipeActions(state.prefs.swipeLeftAction, act) }) {
                    Text(
                      text = act.labelVi,
                      color = if (state.prefs.swipeRightAction == act) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
            }

            TemplatesSummaryBlock(
              templates = state.templates,
              highlighted = SettingsItemId.EMAIL_TEMPLATES in searchResult.matchedItems,
              onUpsertTemplate = viewModel::upsertTemplate,
              onDeleteTemplate = viewModel::deleteTemplate,
            )

            RulesSummaryBlock(
              rules = state.rules,
              highlighted = SettingsItemId.LOCAL_RULES in searchResult.matchedItems,
              onUpsertRule = viewModel::upsertRule,
              onToggleRule = viewModel::toggleRule,
              onDeleteRule = viewModel::deleteRule,
            )

            state.activeAccount?.email?.let { activeEmail ->
              AccountSignatureBlock(
                activeAccountEmail = activeEmail,
                accountSignature = state.activeAccount?.accountId?.let { state.prefs.accountSignatures[it] }.orEmpty(),
                highlighted = SettingsItemId.ACCOUNT_SIGNATURE in searchResult.matchedItems,
                onSaveSignature = viewModel::saveAccountSignature,
              )
            }
          }
        }

        // Nhóm 5: Giao diện & Hệ thống
        if (SettingsGroupId.APPEARANCE_SYSTEM in searchResult.visibleGroups) {
          SettingsAccordionGroup(
            title = SettingsGroupId.APPEARANCE_SYSTEM.title,
            summary = SettingsSearchCatalog.formatAppearanceSummary(state.prefs.themeMode, versionName),
            icon = Icons.Rounded.Palette,
            expanded = isGroupExpanded(SettingsGroupId.APPEARANCE_SYSTEM),
            onToggle = { toggleGroup(SettingsGroupId.APPEARANCE_SYSTEM) },
            matchCount = searchResult.matchCountByGroup[SettingsGroupId.APPEARANCE_SYSTEM] ?: 0,
            testTag = "settings_group_appearance_system",
          ) {
            SettingsItemBlock(
              highlighted = SettingsItemId.THEME_MODE in searchResult.matchedItems,
              title = "Chế độ giao diện",
            ) {
              ThemeMode.entries.forEach { mode ->
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.setTheme(mode) }
                    .padding(vertical = 2.dp),
                ) {
                  RadioButton(selected = state.prefs.themeMode == mode, onClick = { viewModel.setTheme(mode) })
                  Text(mode.labelVi, style = MaterialTheme.typography.bodyMedium)
                }
              }
            }

            UsageStatsSummaryBlock(
              usageStats = state.usageStats,
              usageEvents = state.usageEvents,
              highlighted = SettingsItemId.USAGE_STATS in searchResult.matchedItems,
              onClearUsageStats = viewModel::clearUsageStats,
            )

            SettingsItemBlock(
              highlighted = SettingsItemId.ABOUT_APP in searchResult.matchedItems,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable(onClick = onOpenAbout)
                  .padding(vertical = 6.dp)
                  .testTag("settings_about_row"),
              ) {
                Icon(Icons.Filled.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                  Text("About — Nguyen Thanh An & MailAI", style = MaterialTheme.typography.titleSmall)
                  if (versionName.isNotBlank()) {
                    Text(
                      text = "Phiên bản v$versionName",
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
                Icon(
                  imageVector = Icons.Rounded.ChevronRight,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }
      }
    }
  }

  if (showKiloPrivacyDialog) {
    AlertDialog(
      onDismissRequest = { showKiloPrivacyDialog = false },
      icon = { Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = MailAiPalette.WarningAmber) },
      title = { Text("Cảnh báo quyền riêng tư") },
      text = {
        Text("Khi chuyển sang Kilo Free Gateway, nội dung câu hỏi và trích đoạn email bạn gửi cho AI sẽ đi qua gateway miễn phí bên thứ ba (api.kilo.ai). Khuyên dùng Gemini (Firebase AI Logic) cho email nhạy cảm.")
      },
      confirmButton = {
        TextButton(onClick = {
          showKiloPrivacyDialog = false
          viewModel.setProvider(AiProviderId.KILO_FREE, kiloConsent = true)
        }) { Text("Tôi hiểu và bật Kilo Free") }
      },
      dismissButton = {
        TextButton(onClick = { showKiloPrivacyDialog = false }) { Text("Giữ Gemini") }
      },
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
  meta: AppBuildMeta,
  onBack: () -> Unit,
) {
  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    topBar = {
      TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        navigationIcon = {
          IconButton(onClick = onBack, modifier = Modifier.testTag("about_back_button")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại")
          }
        },
        title = { Text("About") },
      )
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MailAiPalette.MintBadge)
            Spacer(Modifier.width(8.dp))
            Text(meta.appName, style = MaterialTheme.typography.headlineSmall)
          }
          Text("Phiên bản: ${meta.versionName} (code ${meta.versionCode}) · kênh ${meta.channel.uppercase()}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Text("Package: ${meta.packageName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text("Tác giả", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
          Text("Nguyen Thanh An", style = MaterialTheme.typography.titleMedium)
          Text("thanhann224@gmail.com", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text("Công nghệ & Kiến trúc", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
          Text("• Kotlin + Jetpack Compose + Material 3 (Đa module API/Impl, Hilt, MVI)", style = MaterialTheme.typography.bodySmall)
          Text("• Gmail REST API v1 (OAuth2 gmail.modify, đa tài khoản, Outbox offline)", style = MaterialTheme.typography.bodySmall)
          Text("• Room + DataStore cục bộ · WebView sandboxed · Photo/Document Picker", style = MaterialTheme.typography.bodySmall)
          Text("• Trợ lý AI: Gemini (Firebase AI Logic + App Check) & Kilo Free Gateway", style = MaterialTheme.typography.bodySmall)
        }
      }
    }
  }
}
