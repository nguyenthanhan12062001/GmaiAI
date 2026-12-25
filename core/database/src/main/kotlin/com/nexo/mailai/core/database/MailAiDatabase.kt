package com.nexo.mailai.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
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
    UserSkillEntity::class,
    ContactProfileEntity::class,
    DraftEditPatternEntity::class,
    RecurringTaskEntity::class,
    AttachmentSaveRuleEntity::class,
    McpServerEntity::class,
    EmailEmbeddingEntity::class,
  ],
  version = 9,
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
  abstract fun userSkillDao(): UserSkillDao
  abstract fun contactProfileDao(): ContactProfileDao
  abstract fun draftEditPatternDao(): DraftEditPatternDao
  abstract fun recurringTaskDao(): RecurringTaskDao
  abstract fun attachmentSaveRuleDao(): AttachmentSaveRuleDao
  abstract fun mcpServerDao(): McpServerDao
  abstract fun emailEmbeddingDao(): EmailEmbeddingDao

  companion object {
    val MIGRATION_1_2 = MailAiMigrations.MIGRATION_1_2
    val MIGRATION_2_3 = MailAiMigrations.MIGRATION_2_3
    val MIGRATION_3_4 = MailAiMigrations.MIGRATION_3_4
    val MIGRATION_4_5 = MailAiMigrations.MIGRATION_4_5
    val MIGRATION_5_6 = MailAiMigrations.MIGRATION_5_6
    val MIGRATION_6_7 = MailAiMigrations.MIGRATION_6_7
    val MIGRATION_7_8 = MailAiMigrations.MIGRATION_7_8
    val MIGRATION_8_9 = MailAiMigrations.MIGRATION_8_9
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
        MailAiDatabase.MIGRATION_8_9,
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
  @Provides fun provideUserSkillDao(db: MailAiDatabase): UserSkillDao = db.userSkillDao()
  @Provides fun provideContactProfileDao(db: MailAiDatabase): ContactProfileDao = db.contactProfileDao()
  @Provides fun provideDraftEditPatternDao(db: MailAiDatabase): DraftEditPatternDao = db.draftEditPatternDao()
  @Provides fun provideRecurringTaskDao(db: MailAiDatabase): RecurringTaskDao = db.recurringTaskDao()
  @Provides fun provideAttachmentSaveRuleDao(db: MailAiDatabase): AttachmentSaveRuleDao = db.attachmentSaveRuleDao()
  @Provides fun provideMcpServerDao(db: MailAiDatabase): McpServerDao = db.mcpServerDao()
  @Provides fun provideEmailEmbeddingDao(db: MailAiDatabase): EmailEmbeddingDao = db.emailEmbeddingDao()
}
