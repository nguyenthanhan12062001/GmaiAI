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
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.AppPreferences
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SwipeAction
import com.nexo.mailai.core.model.ThemeMode
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Database(
  entities = [
    AccountEntity::class,
    MailThreadEntity::class,
    MailLabelEntity::class,
    OutboxEntity::class,
    ChatConversationEntity::class,
    ChatMessageEntity::class,
    AiMemoryEntity::class,
    QueuedMessageEntity::class,
    ReminderEntity::class,
    EmailTemplateEntity::class,
    LocalRuleEntity::class,
    ChatFolderEntity::class,
    UsageStatEntity::class,
    UsageEventEntity::class,
    ThreadAiCacheEntity::class,
    PromptTemplateEntity::class,
    TrackedRecordEntity::class,
    IndexedAttachmentEntity::class,
    MailMergeJobEntity::class,
    MailMergeRowEntity::class,
  ],
  version = 8,
  exportSchema = false,
)
abstract class MailAiDatabase : RoomDatabase() {
  abstract fun accountDao(): AccountDao
  abstract fun mailDao(): MailDao
  abstract fun outboxDao(): OutboxDao
  abstract fun chatDao(): ChatDao
  abstract fun reminderDao(): ReminderDao
  abstract fun emailTemplateDao(): EmailTemplateDao
  abstract fun localRuleDao(): LocalRuleDao
  abstract fun chatFolderDao(): ChatFolderDao
  abstract fun usageStatDao(): UsageStatDao
  abstract fun usageEventDao(): UsageEventDao
  abstract fun threadAiCacheDao(): ThreadAiCacheDao
  abstract fun promptTemplateDao(): PromptTemplateDao
  abstract fun trackedRecordDao(): TrackedRecordDao
  abstract fun indexedAttachmentDao(): IndexedAttachmentDao
  abstract fun mailMergeDao(): MailMergeDao

  companion object {
    val MIGRATION_1_2 = object : Migration(1, 2) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE ai_memories ADD COLUMN keywords TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE ai_memories ADD COLUMN triggerOnly INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE ai_memories ADD COLUMN folder TEXT NOT NULL DEFAULT 'general'")
        db.execSQL("ALTER TABLE ai_memories ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE ai_memories ADD COLUMN isEnabled INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE ai_memories ADD COLUMN lastUsedAtMs INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE ai_memories SET folder = category, lastUsedAtMs = updatedAtMs")

        db.execSQL("ALTER TABLE chat_conversations ADD COLUMN taskStatus TEXT NOT NULL DEFAULT 'idle'")
        db.execSQL("ALTER TABLE chat_conversations ADD COLUMN taskPauseReason TEXT")

        db.execSQL("ALTER TABLE chat_messages ADD COLUMN chatHistoryMatchesJson TEXT NOT NULL DEFAULT '[]'")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN memoryReceiptsJson TEXT NOT NULL DEFAULT '[]'")

        db.execSQL(
          """CREATE TABLE IF NOT EXISTS reminders (
            id TEXT NOT NULL PRIMARY KEY,
            accountId TEXT NOT NULL,
            conversationId TEXT NOT NULL,
            text TEXT NOT NULL,
            triggerAtMs INTEGER NOT NULL,
            repeat TEXT NOT NULL DEFAULT 'NONE',
            isCancelled INTEGER NOT NULL DEFAULT 0,
            createdAtMs INTEGER NOT NULL
          )""".trimIndent(),
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_reminders_accountId_isCancelled_triggerAtMs ON reminders (accountId, isCancelled, triggerAtMs)",
        )
      }
    }

    val MIGRATION_2_3 = object : Migration(2, 3) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN webSourcesJson TEXT NOT NULL DEFAULT '[]'")
      }
    }

    val MIGRATION_3_4 = object : Migration(3, 4) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE outbox ADD COLUMN htmlBody TEXT")
        db.execSQL("ALTER TABLE outbox ADD COLUMN scheduledAtMs INTEGER NOT NULL DEFAULT 0")

        db.execSQL("ALTER TABLE chat_conversations ADD COLUMN folder TEXT")
        db.execSQL("ALTER TABLE chat_conversations ADD COLUMN tagsJson TEXT NOT NULL DEFAULT '[]'")
        db.execSQL("ALTER TABLE chat_conversations ADD COLUMN parentConversationId TEXT")
        db.execSQL("ALTER TABLE chat_conversations ADD COLUMN forkedFromMessageId TEXT")

        db.execSQL("ALTER TABLE chat_messages ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN feedback TEXT")

        db.execSQL(
          """CREATE TABLE IF NOT EXISTS email_templates (
            id TEXT NOT NULL PRIMARY KEY,
            accountId TEXT NOT NULL,
            name TEXT NOT NULL,
            body TEXT NOT NULL,
            shortcut TEXT NOT NULL DEFAULT '',
            updatedAtMs INTEGER NOT NULL
          )""".trimIndent(),
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_email_templates_accountId_updatedAtMs ON email_templates (accountId, updatedAtMs)",
        )

        db.execSQL(
          """CREATE TABLE IF NOT EXISTS local_rules (
            id TEXT NOT NULL PRIMARY KEY,
            accountId TEXT NOT NULL,
            name TEXT NOT NULL,
            fromContains TEXT NOT NULL DEFAULT '',
            subjectContains TEXT NOT NULL DEFAULT '',
            action TEXT NOT NULL DEFAULT 'MARK_READ',
            labelId TEXT,
            enabled INTEGER NOT NULL DEFAULT 1,
            createdAtMs INTEGER NOT NULL
          )""".trimIndent(),
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_local_rules_accountId_enabled ON local_rules (accountId, enabled)",
        )

        db.execSQL(
          """CREATE TABLE IF NOT EXISTS chat_folders (
            id TEXT NOT NULL PRIMARY KEY,
            accountId TEXT NOT NULL,
            name TEXT NOT NULL,
            colorHex TEXT NOT NULL DEFAULT '#7B8CFF',
            iconKey TEXT NOT NULL DEFAULT 'folder',
            createdAtMs INTEGER NOT NULL
          )""".trimIndent(),
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_chat_folders_accountId_createdAtMs ON chat_folders (accountId, createdAtMs)",
        )

        db.execSQL(
          """CREATE TABLE IF NOT EXISTS usage_stats (
            statKey TEXT NOT NULL PRIMARY KEY,
            count INTEGER NOT NULL,
            updatedAtMs INTEGER NOT NULL
          )""".trimIndent(),
        )
      }
    }

    val MIGRATION_4_5 = object : Migration(4, 5) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN promptTokens INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN completionTokens INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN reasoningContent TEXT")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN contextSummary TEXT")
      }
    }

    val MIGRATION_5_6 = object : Migration(5, 6) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN cachedInputTokens INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN cacheWriteTokens INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN cacheReported INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
          """CREATE TABLE IF NOT EXISTS usage_events (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            conversationId TEXT NOT NULL,
            turnId TEXT NOT NULL,
            providerName TEXT NOT NULL,
            model TEXT NOT NULL,
            inputTokens INTEGER NOT NULL,
            outputTokens INTEGER NOT NULL,
            cachedTokens INTEGER NOT NULL DEFAULT 0,
            cacheWriteTokens INTEGER NOT NULL DEFAULT 0,
            reasoningTokens INTEGER,
            cacheReported INTEGER NOT NULL DEFAULT 0,
            createdAtMs INTEGER NOT NULL
          )""".trimIndent(),
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_usage_events_conversationId_createdAtMs ON usage_events (conversationId, createdAtMs)",
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_usage_events_createdAtMs ON usage_events (createdAtMs)",
        )
      }
    }

    val MIGRATION_6_7 = object : Migration(6, 7) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN variantsJson TEXT NOT NULL DEFAULT '[]'")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN activeVariantIndex INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
          """CREATE TABLE IF NOT EXISTS thread_ai_cache (
            accountId TEXT NOT NULL,
            threadId TEXT NOT NULL,
            kind TEXT NOT NULL,
            lastMessageKey TEXT NOT NULL,
            payloadJson TEXT NOT NULL,
            updatedAtMs INTEGER NOT NULL,
            PRIMARY KEY(accountId, threadId, kind)
          )""".trimIndent(),
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_thread_ai_cache_accountId_updatedAtMs ON thread_ai_cache (accountId, updatedAtMs)",
        )
        db.execSQL(
          """CREATE TABLE IF NOT EXISTS prompt_templates (
            id TEXT NOT NULL PRIMARY KEY,
            accountId TEXT NOT NULL,
            title TEXT NOT NULL,
            content TEXT NOT NULL,
            category TEXT NOT NULL DEFAULT 'general',
            updatedAtMs INTEGER NOT NULL
          )""".trimIndent(),
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_prompt_templates_accountId_updatedAtMs ON prompt_templates (accountId, updatedAtMs)",
        )
      }
    }

    val MIGRATION_7_8 = object : Migration(7, 8) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """CREATE TABLE IF NOT EXISTS tracked_records (
            id TEXT NOT NULL PRIMARY KEY,
            accountId TEXT NOT NULL,
            type TEXT NOT NULL,
            title TEXT NOT NULL,
            counterparty TEXT NOT NULL DEFAULT '',
            amount TEXT NOT NULL DEFAULT '',
            currency TEXT NOT NULL DEFAULT '',
            dueAtMs INTEGER NOT NULL DEFAULT 0,
            status TEXT NOT NULL DEFAULT 'open',
            threadId TEXT NOT NULL DEFAULT '',
            messageId TEXT NOT NULL DEFAULT '',
            notes TEXT NOT NULL DEFAULT '',
            createdAtMs INTEGER NOT NULL,
            updatedAtMs INTEGER NOT NULL
          )""".trimIndent(),
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_tracked_records_accountId_type_status ON tracked_records (accountId, type, status)",
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_tracked_records_accountId_threadId ON tracked_records (accountId, threadId)",
        )

        db.execSQL(
          """CREATE TABLE IF NOT EXISTS attachment_index (
            id TEXT NOT NULL PRIMARY KEY,
            accountId TEXT NOT NULL,
            threadId TEXT NOT NULL,
            messageId TEXT NOT NULL,
            attachmentId TEXT NOT NULL,
            fileName TEXT NOT NULL,
            senderName TEXT NOT NULL,
            subject TEXT NOT NULL,
            extractedText TEXT NOT NULL,
            indexedAtMs INTEGER NOT NULL
          )""".trimIndent(),
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_attachment_index_accountId_indexedAtMs ON attachment_index (accountId, indexedAtMs)",
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_attachment_index_accountId_threadId ON attachment_index (accountId, threadId)",
        )

        db.execSQL(
          """CREATE TABLE IF NOT EXISTS mail_merge_jobs (
            id TEXT NOT NULL PRIMARY KEY,
            accountId TEXT NOT NULL,
            conversationId TEXT NOT NULL,
            subjectTemplate TEXT NOT NULL,
            bodyTemplate TEXT NOT NULL,
            sourceFilesJson TEXT NOT NULL,
            status TEXT NOT NULL,
            totalCount INTEGER NOT NULL,
            sentCount INTEGER NOT NULL,
            failedCount INTEGER NOT NULL,
            lastError TEXT,
            createdAtMs INTEGER NOT NULL,
            updatedAtMs INTEGER NOT NULL
          )""".trimIndent(),
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_mail_merge_jobs_accountId_updatedAtMs ON mail_merge_jobs (accountId, updatedAtMs)",
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_mail_merge_jobs_conversationId_updatedAtMs ON mail_merge_jobs (conversationId, updatedAtMs)",
        )

        db.execSQL(
          """CREATE TABLE IF NOT EXISTS mail_merge_rows (
            id TEXT NOT NULL PRIMARY KEY,
            jobId TEXT NOT NULL,
            rowIndex INTEGER NOT NULL,
            recipientEmail TEXT NOT NULL,
            rowDataJson TEXT NOT NULL,
            status TEXT NOT NULL,
            error TEXT,
            sentAtMs INTEGER NOT NULL DEFAULT 0
          )""".trimIndent(),
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS index_mail_merge_rows_jobId_status_rowIndex ON mail_merge_rows (jobId, status, rowIndex)",
        )
      }
    }
  }
}

private val Context.mailAiDataStore: DataStore<Preferences> by preferencesDataStore(name = "mailai_prefs")

@Singleton
class UserPreferencesDataSource @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  private object Keys {
    val THEME = stringPreferencesKey("theme_mode")
    val ACTIVE_ACCOUNT = stringPreferencesKey("active_account_id")
    val AI_PROVIDER = stringPreferencesKey("ai_provider")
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

  private val prefsJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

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

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
  @Provides
  @Singleton
  fun provideDatabase(@ApplicationContext context: Context): MailAiDatabase =
    Room.databaseBuilder(context, MailAiDatabase::class.java, "mailai.db")
      .addMigrations(
        MailAiDatabase.MIGRATION_1_2,
        MailAiDatabase.MIGRATION_2_3,
        MailAiDatabase.MIGRATION_3_4,
        MailAiDatabase.MIGRATION_4_5,
        MailAiDatabase.MIGRATION_5_6,
        MailAiDatabase.MIGRATION_6_7,
        MailAiDatabase.MIGRATION_7_8,
      )
      .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
      .build()

  @Provides fun provideAccountDao(db: MailAiDatabase): AccountDao = db.accountDao()
  @Provides fun provideMailDao(db: MailAiDatabase): MailDao = db.mailDao()
  @Provides fun provideOutboxDao(db: MailAiDatabase): OutboxDao = db.outboxDao()
  @Provides fun provideChatDao(db: MailAiDatabase): ChatDao = db.chatDao()
  @Provides fun provideReminderDao(db: MailAiDatabase): ReminderDao = db.reminderDao()
  @Provides fun provideEmailTemplateDao(db: MailAiDatabase): EmailTemplateDao = db.emailTemplateDao()
  @Provides fun provideLocalRuleDao(db: MailAiDatabase): LocalRuleDao = db.localRuleDao()
  @Provides fun provideChatFolderDao(db: MailAiDatabase): ChatFolderDao = db.chatFolderDao()
  @Provides fun provideUsageStatDao(db: MailAiDatabase): UsageStatDao = db.usageStatDao()
  @Provides fun provideUsageEventDao(db: MailAiDatabase): UsageEventDao = db.usageEventDao()
  @Provides fun provideThreadAiCacheDao(db: MailAiDatabase): ThreadAiCacheDao = db.threadAiCacheDao()
  @Provides fun providePromptTemplateDao(db: MailAiDatabase): PromptTemplateDao = db.promptTemplateDao()
  @Provides fun provideTrackedRecordDao(db: MailAiDatabase): TrackedRecordDao = db.trackedRecordDao()
  @Provides fun provideIndexedAttachmentDao(db: MailAiDatabase): IndexedAttachmentDao = db.indexedAttachmentDao()
  @Provides fun provideMailMergeDao(db: MailAiDatabase): MailMergeDao = db.mailMergeDao()
}
