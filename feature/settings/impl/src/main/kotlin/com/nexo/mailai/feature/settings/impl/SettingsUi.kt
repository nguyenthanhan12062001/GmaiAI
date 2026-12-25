package com.nexo.mailai.feature.settings.impl

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ThemeMode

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
        title = { Text("Cài đặt", style = MaterialTheme.typography.titleLarge) },
        actions = {
          if (!searchResult.isSearching) {
            val allExpanded = manuallyExpanded.size == SettingsGroupId.entries.size
            TextButton(
              onClick = { manuallyExpanded = if (allExpanded) emptySet() else SettingsGroupId.entries.toSet() },
              modifier = Modifier.testTag("settings_toggle_all_groups"),
            ) {
              Text(if (allExpanded) "Thu gọn" else "Mở hết")
            }
          }
        },
      )
    },
  ) { innerPadding ->
    Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        SettingsSearchBar(query = searchQuery, onQueryChange = { searchQuery = it })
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
        modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        state.notice?.let { noticeText ->
          Surface(color = MailAiPalette.MintBadge.copy(alpha = 0.14f), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Text(noticeText, style = MaterialTheme.typography.bodySmall, color = MailAiPalette.MintBadge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
          }
        }

        if (searchResult.isSearching && searchResult.visibleGroups.isEmpty()) {
          Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
            ) {
              Icon(Icons.Rounded.SearchOff, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(36.dp))
              Text("Không tìm thấy mục cài đặt phù hợp với \"$searchQuery\"", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
              TextButton(onClick = { searchQuery = "" }) { Text("Xóa tìm kiếm") }
            }
          }
        }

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
            SettingsAccountsBlock(
              accounts = state.accounts,
              highlighted = SettingsItemId.GMAIL_ACCOUNTS in searchResult.matchedItems,
              onAddAccount = onAddAccount,
              onClearCache = viewModel::clearCache,
              onRemoveAccount = viewModel::removeAccount,
            )
          }
        }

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
            SettingsAiProviderBlock(
              state = state,
              highlighted = SettingsItemId.AI_PROVIDER in searchResult.matchedItems,
              onShowKiloPrivacyDialog = { showKiloPrivacyDialog = true },
              onSelectProvider = viewModel::setProvider,
              onSelectGeminiModel = viewModel::setGeminiModel,
              onSelectGeminiThinkingLevel = viewModel::setGeminiThinkingLevel,
              onLoadKiloModels = viewModel::loadKiloModels,
              onSelectKiloModel = viewModel::setKiloModel,
            )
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

        if (SettingsGroupId.WEB_SEARCH in searchResult.visibleGroups) {
          SettingsAccordionGroup(
            title = SettingsGroupId.WEB_SEARCH.title,
            summary = SettingsSearchCatalog.formatWebSearchSummary(state.prefs.searchDepth, state.searchProviders, state.prefs.disabledSearchProviders),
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

        if (SettingsGroupId.SYNC_MAIL in searchResult.visibleGroups) {
          SettingsAccordionGroup(
            title = SettingsGroupId.SYNC_MAIL.title,
            summary = SettingsSearchCatalog.formatSyncMailSummary(state.prefs, state.templates.size, state.rules.size),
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
            SettingsSwipeActionsBlock(
              left = state.prefs.swipeLeftAction,
              right = state.prefs.swipeRightAction,
              highlighted = SettingsItemId.SWIPE_ACTIONS in searchResult.matchedItems,
              onSetSwipeActions = viewModel::setSwipeActions,
            )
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
            SettingsItemBlock(highlighted = SettingsItemId.THEME_MODE in searchResult.matchedItems, title = "Chế độ giao diện") {
              ThemeMode.entries.forEach { mode ->
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  modifier = Modifier.fillMaxWidth().clickable { viewModel.setTheme(mode) }.padding(vertical = 2.dp),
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
            SettingsItemBlock(highlighted = SettingsItemId.ABOUT_APP in searchResult.matchedItems) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenAbout).padding(vertical = 6.dp).testTag("settings_about_row"),
              ) {
                Icon(Icons.Filled.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                  Text("About — Nguyen Thanh An & MailAI", style = MaterialTheme.typography.titleSmall)
                  if (versionName.isNotBlank()) {
                    Text("Phiên bản v$versionName", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                }
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
