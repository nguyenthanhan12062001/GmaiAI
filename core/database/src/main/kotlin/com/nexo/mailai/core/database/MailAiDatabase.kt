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
  ],
  version = 3,
  exportSchema = false,
)
abstract class MailAiDatabase : RoomDatabase() {
  abstract fun accountDao(): AccountDao
  abstract fun mailDao(): MailDao
  abstract fun outboxDao(): OutboxDao
  abstract fun chatDao(): ChatDao
  abstract fun reminderDao(): ReminderDao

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
  }

  val preferences: Flow<AppPreferences> = context.mailAiDataStore.data.map { p ->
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
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
  @Provides
  @Singleton
  fun provideDatabase(@ApplicationContext context: Context): MailAiDatabase =
    Room.databaseBuilder(context, MailAiDatabase::class.java, "mailai.db")
      .addMigrations(MailAiDatabase.MIGRATION_1_2, MailAiDatabase.MIGRATION_2_3)
      .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
      .build()

  @Provides fun provideAccountDao(db: MailAiDatabase): AccountDao = db.accountDao()
  @Provides fun provideMailDao(db: MailAiDatabase): MailDao = db.mailDao()
  @Provides fun provideOutboxDao(db: MailAiDatabase): OutboxDao = db.outboxDao()
  @Provides fun provideChatDao(db: MailAiDatabase): ChatDao = db.chatDao()
  @Provides fun provideReminderDao(db: MailAiDatabase): ReminderDao = db.reminderDao()
}
