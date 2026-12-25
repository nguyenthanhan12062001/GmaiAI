package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.MailMergeDao
import com.nexo.mailai.feature.compose.api.ComposeRepository
import com.nexo.mailai.feature.inbox.api.MailRepository
import com.nexo.mailai.feature.thread.api.ThreadRepository
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Facade delegating workspace file, tabular data, and crash-safe mail-merge tool calls
 * to focused helper modules while preserving the existing Hilt API.
 */
@Singleton
class TableAndMergeTools @Inject constructor(
  workspace: WorkspaceFileManager,
  mailMergeDao: MailMergeDao,
  accountDao: AccountDao,
  composeRepository: ComposeRepository,
  threadRepository: ThreadRepository,
  mailRepository: MailRepository,
  private val json: Json,
) {
  private val fileTools = WorkspaceFileTools(workspace, threadRepository)
  private val tableTools = TabularOpsTools(workspace)
  private val mergeCore = MailMergeCoreTools(workspace, mailMergeDao, accountDao, composeRepository, json)
  private val mergeControl = MailMergeControlAndReportTools(workspace, mailMergeDao, mailRepository, mergeCore, json)

  fun schemas(): List<ToolSchema> = TableAndMergeSchemas.schemas()

  fun friendlyTitle(toolName: String, argsJson: String): String? =
    TableAndMergeSchemas.friendlyTitle(toolName, argsJson, json)

  suspend fun execute(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
    hasGmailAccount: Boolean,
  ): ToolExecutionResult? = when (call.name) {
    "list_files" -> fileTools.runListFiles(accountId, conversationId)
    "read_file" -> fileTools.runReadFile(accountId, conversationId, args)
    "create_file" -> fileTools.runCreateFile(accountId, conversationId, args)
    "unzip_file" -> fileTools.runUnzipFile(accountId, conversationId, args)
    "zip_files" -> fileTools.runZipFiles(accountId, conversationId, args)
    "save_attachment" -> if (!hasGmailAccount) gmailRequiredErr() else fileTools.runSaveAttachment(accountId, conversationId, args)
    "delete_file" -> fileTools.runDeleteFile(accountId, conversationId, call, args, approved)
    "inspect_table" -> tableTools.runInspectTable(accountId, conversationId, args)
    "merge_tables" -> tableTools.runMergeTables(accountId, conversationId, args)
    "read_table" -> tableTools.runReadTable(accountId, conversationId, args)
    "filter_rows" -> tableTools.runFilterRows(accountId, conversationId, args)
    "dedupe_rows" -> tableTools.runDedupeRows(accountId, conversationId, args)
    "summarize_table" -> tableTools.runSummarizeTable(accountId, conversationId, args)
    "map_columns" -> tableTools.runMapColumns(accountId, conversationId, call, args, approved)
    "validate_recipients" -> tableTools.runValidateRecipients(accountId, conversationId, args)
    "mail_merge_preview" -> mergeCore.runMailMergePreview(accountId, conversationId, args)
    "mail_merge_test" -> if (!hasGmailAccount) gmailRequiredErr() else mergeCore.runMailMergeTest(accountId, conversationId, call, args, approved)
    "mail_merge_send" -> if (!hasGmailAccount) gmailRequiredErr() else mergeCore.runMailMergeSend(accountId, conversationId, call, args, approved)
    "mail_merge_status" -> mergeCore.runMailMergeStatus(accountId, conversationId, args)
    "mail_merge_pause" -> mergeControl.runMailMergePause(args)
    "mail_merge_resume" -> if (!hasGmailAccount) gmailRequiredErr() else mergeControl.runMailMergeResume(accountId, conversationId, call, args, approved)
    "mail_merge_cancel" -> mergeControl.runMailMergeCancel(args)
    "check_bounces" -> if (!hasGmailAccount) gmailRequiredErr() else mergeControl.runCheckBounces(accountId, conversationId, args)
    "check_replies" -> if (!hasGmailAccount) gmailRequiredErr() else mergeControl.runCheckReplies(accountId, conversationId, args)
    "export_report" -> mergeControl.runExportReport(accountId, conversationId, args)
    "match_attachments" -> mergeControl.runMatchAttachments(accountId, conversationId, call, args, approved)
    else -> null
  }
}
