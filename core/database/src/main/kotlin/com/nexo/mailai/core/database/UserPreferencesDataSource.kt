package com.nexo.mailai.core.database

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.AppPreferences
import com.nexo.mailai.core.model.GeminiThinkingMode
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SwipeAction
import com.nexo.mailai.core.model.ThemeMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.mailAiDataStore: DataStore<Preferences> by preferencesDataStore(name = "mailai_prefs")

@Singleton
class UserPreferencesDataSource @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  private object Keys {
    val THEME = stringPreferencesKey("theme_mode")
    val ACTIVE_ACCOUNT = stringPreferencesKey("active_account_id")
    val AI_PROVIDER = stringPreferencesKey("ai_provider")
    val GEMINI_MODEL = stringPreferencesKey("gemini_model_id")
    val GEMINI_THINKING_LEVEL = stringPreferencesKey("gemini_thinking_level")
    val KILO_CONSENT = booleanPreferencesKey("kilo_enabled_with_consent")
    val KILO_MODEL = stringPreferencesKey("kilo_model_id")
    val MEMORY_ENABLED = booleanPreferencesKey("memory_enabled")
    val DEFAULT_PERSONA = stringPreferencesKey("default_persona_id")
    val SWIPE_LEFT = stringPreferencesKey("swipe_left_action")
    val SWIPE_RIGHT = stringPreferencesKey("swipe_right_action")
    val STALL_NOTICE_S = intPreferencesKey("stall_notice_seconds")
    val STALL_TIMEOUT_S = intPreferencesKey("stall_timeout_seconds")
    val SHOW_TODO_PILL = booleanPreferencesKey("show_todo_pill")
    val SEARCH_DEPTH = stringPreferencesKey("search_depth")
    val DISABLED_SEARCH_PROVIDERS = stringSetPreferencesKey("disabled_search_providers")
    val SYNC_ENABLED = booleanPreferencesKey("sync_enabled")
    val SYNC_INTERVAL_MIN = intPreferencesKey("sync_interval_minutes")
    val SYNC_WIFI_ONLY = booleanPreferencesKey("sync_wifi_only")
    val NOTIFY_NEW_MAIL = booleanPreferencesKey("notify_new_mail")
    val NOTIFY_IMPORTANT_ONLY = booleanPreferencesKey("notify_important_only")
    val VIP_SENDERS = stringSetPreferencesKey("vip_senders")
    val AUTO_FALLBACK_KILO = booleanPreferencesKey("auto_fallback_kilo")
    val ACCOUNT_SIGNATURES_JSON = stringPreferencesKey("account_signatures_json")
    val CUSTOM_ABOUT_ME = stringPreferencesKey("custom_about_me")
    val CUSTOM_RESPONSE_STYLE = stringPreferencesKey("custom_response_style")
    val SHOW_CACHE_BADGE = booleanPreferencesKey("show_cache_badge")
    val DEFER_TOOLS = booleanPreferencesKey("defer_tools")
    val AUTO_COMPACT_TOKENS = intPreferencesKey("auto_compact_tokens")
    val LAST_NOTIFIED_THREAD_IDS = stringSetPreferencesKey("last_notified_thread_ids")
    val DAILY_BRIEFING_ENABLED = booleanPreferencesKey("daily_briefing_enabled")
    val DAILY_BRIEFING_MORNING_HOUR = intPreferencesKey("daily_briefing_morning_hour")
    val DAILY_BRIEFING_EVENING_HOUR = intPreferencesKey("daily_briefing_evening_hour")
    val LAST_BRIEFING_SLOT_KEY = stringPreferencesKey("last_briefing_slot_key")
  }

  private val prefsJson = Json { ignoreUnknownKeys = true }

  val preferences: Flow<AppPreferences> = context.mailAiDataStore.data.map { p ->
    val sigMap: Map<String, String> = p[Keys.ACCOUNT_SIGNATURES_JSON]?.let { raw ->
      runCatching {
        prefsJson.decodeFromString<Map<String, String>>(raw)
      }.getOrDefault(emptyMap())
    } ?: emptyMap()

    AppPreferences(
      themeMode = p[Keys.THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.DARK,
      activeAccountId = p[Keys.ACTIVE_ACCOUNT],
      aiProvider = p[Keys.AI_PROVIDER]?.let { runCatching { AiProviderId.valueOf(it) }.getOrNull() } ?: AiProviderId.GEMINI,
      geminiModelId = p[Keys.GEMINI_MODEL]?.ifBlank { null } ?: "gemini-4-hydrogen",
      geminiThinkingLevel = p[Keys.GEMINI_THINKING_LEVEL]?.let { runCatching { GeminiThinkingMode.valueOf(it) }.getOrNull() } ?: GeminiThinkingMode.AUTO,
      kiloEnabledWithConsent = p[Keys.KILO_CONSENT] ?: false,
      kiloModelId = p[Keys.KILO_MODEL] ?: "kilo-auto/free",
      memoryEnabled = p[Keys.MEMORY_ENABLED] ?: true,
      defaultPersonaId = p[Keys.DEFAULT_PERSONA] ?: AiPersona.DEFAULT.id,
      swipeLeftAction = p[Keys.SWIPE_LEFT]?.let { runCatching { SwipeAction.valueOf(it) }.getOrNull() } ?: SwipeAction.ARCHIVE,
      swipeRightAction = p[Keys.SWIPE_RIGHT]?.let { runCatching { SwipeAction.valueOf(it) }.getOrNull() } ?: SwipeAction.TOGGLE_READ,
      stallNoticeSeconds = p[Keys.STALL_NOTICE_S] ?: 20,
      stallTimeoutSeconds = p[Keys.STALL_TIMEOUT_S] ?: 90,
      showTodoPill = p[Keys.SHOW_TODO_PILL] ?: true,
      searchDepth = p[Keys.SEARCH_DEPTH]?.let { runCatching { SearchDepth.valueOf(it) }.getOrNull() } ?: SearchDepth.STANDARD,
      disabledSearchProviders = p[Keys.DISABLED_SEARCH_PROVIDERS] ?: emptySet(),
      syncEnabled = p[Keys.SYNC_ENABLED] ?: false,
      syncIntervalMinutes = p[Keys.SYNC_INTERVAL_MIN] ?: 60,
      syncWifiOnly = p[Keys.SYNC_WIFI_ONLY] ?: false,
      notifyNewMail = p[Keys.NOTIFY_NEW_MAIL] ?: true,
      notifyImportantOnly = p[Keys.NOTIFY_IMPORTANT_ONLY] ?: false,
      vipSenders = p[Keys.VIP_SENDERS] ?: emptySet(),
      autoFallbackToKilo = p[Keys.AUTO_FALLBACK_KILO] ?: true,
      accountSignatures = sigMap,
      customAboutMe = p[Keys.CUSTOM_ABOUT_ME].orEmpty(),
      customResponseStyle = p[Keys.CUSTOM_RESPONSE_STYLE].orEmpty(),
      showCacheBadge = p[Keys.SHOW_CACHE_BADGE] ?: true,
      deferTools = p[Keys.DEFER_TOOLS] ?: true,
      autoCompactTokens = p[Keys.AUTO_COMPACT_TOKENS] ?: 0,
      dailyBriefingEnabled = p[Keys.DAILY_BRIEFING_ENABLED] ?: false,
      dailyBriefingMorningHour = p[Keys.DAILY_BRIEFING_MORNING_HOUR] ?: 8,
      dailyBriefingEveningHour = p[Keys.DAILY_BRIEFING_EVENING_HOUR] ?: 20,
    )
  }

  suspend fun updateTheme(mode: ThemeMode) {
    context.mailAiDataStore.edit { it[Keys.THEME] = mode.name }
  }

  suspend fun setActiveAccount(accountId: String?) {
    context.mailAiDataStore.edit {
      if (accountId == null) it.remove(Keys.ACTIVE_ACCOUNT) else it[Keys.ACTIVE_ACCOUNT] = accountId
    }
  }

  suspend fun setAiProvider(provider: AiProviderId, kiloConsent: Boolean? = null) {
    context.mailAiDataStore.edit {
      it[Keys.AI_PROVIDER] = provider.name
      if (kiloConsent != null) it[Keys.KILO_CONSENT] = kiloConsent
    }
  }

  suspend fun setKiloModel(modelId: String) {
    context.mailAiDataStore.edit { it[Keys.KILO_MODEL] = modelId }
  }

  suspend fun setGeminiModel(modelId: String) {
    context.mailAiDataStore.edit {
      it[Keys.GEMINI_MODEL] = modelId.ifBlank { "gemini-4-hydrogen" }
    }
  }

  suspend fun setGeminiThinkingLevel(level: GeminiThinkingMode) {
    context.mailAiDataStore.edit {
      it[Keys.GEMINI_THINKING_LEVEL] = level.name
    }
  }

  suspend fun setMemoryEnabled(enabled: Boolean) {
    context.mailAiDataStore.edit { it[Keys.MEMORY_ENABLED] = enabled }
  }

  suspend fun setDefaultPersona(personaId: String) {
    context.mailAiDataStore.edit { it[Keys.DEFAULT_PERSONA] = personaId }
  }

  suspend fun setSwipeActions(left: SwipeAction, right: SwipeAction) {
    context.mailAiDataStore.edit {
      it[Keys.SWIPE_LEFT] = left.name
      it[Keys.SWIPE_RIGHT] = right.name
    }
  }

  suspend fun setStallTimeouts(noticeSeconds: Int, timeoutSeconds: Int) {
    context.mailAiDataStore.edit {
      it[Keys.STALL_NOTICE_S] = noticeSeconds.coerceIn(10, 60)
      it[Keys.STALL_TIMEOUT_S] = timeoutSeconds.coerceIn(30, 180)
    }
  }

  suspend fun setShowTodoPill(enabled: Boolean) {
    context.mailAiDataStore.edit { it[Keys.SHOW_TODO_PILL] = enabled }
  }

  suspend fun setSearchDepth(depth: SearchDepth) {
    context.mailAiDataStore.edit { it[Keys.SEARCH_DEPTH] = depth.name }
  }

  suspend fun setSearchProviderEnabled(providerId: String, enabled: Boolean) {
    val clean = providerId.trim().lowercase()
    if (clean.isEmpty()) return
    context.mailAiDataStore.edit { prefs ->
      val current = prefs[Keys.DISABLED_SEARCH_PROVIDERS]?.toMutableSet() ?: mutableSetOf()
      if (enabled) current.remove(clean) else current.add(clean)
      prefs[Keys.DISABLED_SEARCH_PROVIDERS] = current
    }
  }

  suspend fun setSyncSettings(
    enabled: Boolean,
    intervalMinutes: Int,
    wifiOnly: Boolean,
    notifyNewMail: Boolean,
    notifyImportantOnly: Boolean,
  ) {
    context.mailAiDataStore.edit {
      it[Keys.SYNC_ENABLED] = enabled
      it[Keys.SYNC_INTERVAL_MIN] = intervalMinutes.coerceIn(15, 720)
      it[Keys.SYNC_WIFI_ONLY] = wifiOnly
      it[Keys.NOTIFY_NEW_MAIL] = notifyNewMail
      it[Keys.NOTIFY_IMPORTANT_ONLY] = notifyImportantOnly
    }
  }

  suspend fun setVipSenders(senders: Set<String>) {
    context.mailAiDataStore.edit {
      it[Keys.VIP_SENDERS] = senders.map { s -> s.trim().lowercase() }.filter { s -> s.isNotBlank() }.toSet()
    }
  }

  suspend fun setAutoFallbackToKilo(enabled: Boolean) {
    context.mailAiDataStore.edit { it[Keys.AUTO_FALLBACK_KILO] = enabled }
  }

  suspend fun setAccountSignature(accountId: String, signature: String) {
    if (accountId.isBlank()) return
    context.mailAiDataStore.edit { p ->
      val current = p[Keys.ACCOUNT_SIGNATURES_JSON]?.let { raw ->
        runCatching { prefsJson.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
      }?.toMutableMap() ?: mutableMapOf()
      if (signature.isBlank()) current.remove(accountId) else current[accountId] = signature.trim()
      p[Keys.ACCOUNT_SIGNATURES_JSON] = prefsJson.encodeToString(
        kotlinx.serialization.serializer<Map<String, String>>(),
        current,
      )
    }
  }

  suspend fun setCustomInstructions(aboutMe: String, responseStyle: String) {
    context.mailAiDataStore.edit {
      it[Keys.CUSTOM_ABOUT_ME] = aboutMe.trim().take(2000)
      it[Keys.CUSTOM_RESPONSE_STYLE] = responseStyle.trim().take(2000)
    }
  }

  suspend fun setShowCacheBadge(enabled: Boolean) {
    context.mailAiDataStore.edit { it[Keys.SHOW_CACHE_BADGE] = enabled }
  }

  suspend fun setDeferTools(enabled: Boolean) {
    context.mailAiDataStore.edit { it[Keys.DEFER_TOOLS] = enabled }
  }

  suspend fun setAutoCompactTokens(tokens: Int) {
    context.mailAiDataStore.edit { it[Keys.AUTO_COMPACT_TOKENS] = tokens.coerceIn(0, 200_000) }
  }

  suspend fun markThreadIdsNotified(ids: Set<String>) {
    context.mailAiDataStore.edit { p ->
      val merged = (p[Keys.LAST_NOTIFIED_THREAD_IDS] ?: emptySet()) + ids
      p[Keys.LAST_NOTIFIED_THREAD_IDS] = merged.toList().takeLast(200).toSet()
    }
  }

  val notifiedThreadIds: Flow<Set<String>> = context.mailAiDataStore.data.map { it[Keys.LAST_NOTIFIED_THREAD_IDS] ?: emptySet() }

  suspend fun setDailyBriefingSettings(enabled: Boolean, morningHour: Int, eveningHour: Int) {
    context.mailAiDataStore.edit {
      it[Keys.DAILY_BRIEFING_ENABLED] = enabled
      it[Keys.DAILY_BRIEFING_MORNING_HOUR] = morningHour.coerceIn(5, 11)
      it[Keys.DAILY_BRIEFING_EVENING_HOUR] = eveningHour.coerceIn(17, 23)
    }
  }

  val lastBriefingSlotKey: Flow<String?> = context.mailAiDataStore.data.map { it[Keys.LAST_BRIEFING_SLOT_KEY] }

  suspend fun setLastBriefingSlotKey(slotKey: String) {
    context.mailAiDataStore.edit { it[Keys.LAST_BRIEFING_SLOT_KEY] = slotKey }
  }
}
