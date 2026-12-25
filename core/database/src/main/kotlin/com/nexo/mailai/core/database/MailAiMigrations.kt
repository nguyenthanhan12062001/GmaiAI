package com.nexo.mailai.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object MailAiMigrations {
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

  val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL(
        """CREATE TABLE IF NOT EXISTS user_skills (
          accountId TEXT NOT NULL,
          name TEXT NOT NULL,
          summary TEXT NOT NULL,
          instructions TEXT NOT NULL,
          updatedAtMs INTEGER NOT NULL,
          PRIMARY KEY(accountId, name)
        )""".trimIndent(),
      )
      db.execSQL("CREATE INDEX IF NOT EXISTS index_user_skills_accountId_updatedAtMs ON user_skills (accountId, updatedAtMs)")

      db.execSQL(
        """CREATE TABLE IF NOT EXISTS contact_profiles (
          accountId TEXT NOT NULL,
          email TEXT NOT NULL,
          displayName TEXT NOT NULL DEFAULT '',
          role TEXT NOT NULL DEFAULT '',
          salutation TEXT NOT NULL DEFAULT '',
          language TEXT NOT NULL DEFAULT 'vi',
          tone TEXT NOT NULL DEFAULT '',
          notes TEXT NOT NULL DEFAULT '',
          updatedAtMs INTEGER NOT NULL,
          PRIMARY KEY(accountId, email)
        )""".trimIndent(),
      )
      db.execSQL("CREATE INDEX IF NOT EXISTS index_contact_profiles_accountId_updatedAtMs ON contact_profiles (accountId, updatedAtMs)")

      db.execSQL(
        """CREATE TABLE IF NOT EXISTS draft_edit_patterns (
          accountId TEXT NOT NULL,
          patternKey TEXT NOT NULL,
          labelVi TEXT NOT NULL,
          count INTEGER NOT NULL DEFAULT 0,
          status TEXT NOT NULL DEFAULT 'tracking',
          updatedAtMs INTEGER NOT NULL,
          PRIMARY KEY(accountId, patternKey)
        )""".trimIndent(),
      )

      db.execSQL(
        """CREATE TABLE IF NOT EXISTS recurring_tasks (
          id TEXT NOT NULL PRIMARY KEY,
          accountId TEXT NOT NULL,
          title TEXT NOT NULL,
          prompt TEXT NOT NULL,
          intervalDays INTEGER NOT NULL DEFAULT 7,
          hourOfDay INTEGER NOT NULL DEFAULT 9,
          enabled INTEGER NOT NULL DEFAULT 1,
          lastRunAtMs INTEGER NOT NULL DEFAULT 0,
          nextRunAtMs INTEGER NOT NULL DEFAULT 0,
          createdAtMs INTEGER NOT NULL
        )""".trimIndent(),
      )
      db.execSQL("CREATE INDEX IF NOT EXISTS index_recurring_tasks_accountId_enabled_nextRunAtMs ON recurring_tasks (accountId, enabled, nextRunAtMs)")

      db.execSQL(
        """CREATE TABLE IF NOT EXISTS attachment_save_rules (
          id TEXT NOT NULL PRIMARY KEY,
          accountId TEXT NOT NULL,
          name TEXT NOT NULL,
          senderContains TEXT NOT NULL,
          folderName TEXT NOT NULL,
          fileExtFilter TEXT NOT NULL DEFAULT '',
          enabled INTEGER NOT NULL DEFAULT 1,
          savedKeysJson TEXT NOT NULL DEFAULT '[]',
          createdAtMs INTEGER NOT NULL
        )""".trimIndent(),
      )
      db.execSQL("CREATE INDEX IF NOT EXISTS index_attachment_save_rules_accountId_enabled ON attachment_save_rules (accountId, enabled)")

      db.execSQL(
        """CREATE TABLE IF NOT EXISTS mcp_servers (
          id TEXT NOT NULL PRIMARY KEY,
          accountId TEXT NOT NULL,
          name TEXT NOT NULL,
          endpointUrl TEXT NOT NULL,
          enabled INTEGER NOT NULL DEFAULT 1,
          createdAtMs INTEGER NOT NULL
        )""".trimIndent(),
      )
      db.execSQL("CREATE INDEX IF NOT EXISTS index_mcp_servers_accountId_enabled ON mcp_servers (accountId, enabled)")

      db.execSQL(
        """CREATE TABLE IF NOT EXISTS email_embeddings (
          accountId TEXT NOT NULL,
          threadId TEXT NOT NULL,
          subject TEXT NOT NULL,
          senderName TEXT NOT NULL,
          snippet TEXT NOT NULL,
          vectorJson TEXT NOT NULL,
          updatedAtMs INTEGER NOT NULL,
          PRIMARY KEY(accountId, threadId)
        )""".trimIndent(),
      )
      db.execSQL("CREATE INDEX IF NOT EXISTS index_email_embeddings_accountId_updatedAtMs ON email_embeddings (accountId, updatedAtMs)")
    }
  }
}
