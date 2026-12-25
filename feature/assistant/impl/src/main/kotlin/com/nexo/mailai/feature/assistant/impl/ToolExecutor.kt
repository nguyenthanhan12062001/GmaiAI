package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.isGuestAccountId
import com.nexo.mailai.core.database.DraftEditPatternDao
import com.nexo.mailai.core.database.EmailTemplateDao
import com.nexo.mailai.core.database.LocalRuleDao
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.ChatHistoryMatch
import com.nexo.mailai.core.model.ChatMemoryReceipt
import com.nexo.mailai.core.model.EmailCitation
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.WebSourceReceipt
import com.nexo.mailai.feature.compose.api.ComposeRepository
import com.nexo.mailai.feature.inbox.api.MailRepository
import com.nexo.mailai.feature.thread.api.ThreadRepository
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import javax.inject.Inject
import javax.inject.Singleton

data class ToolExecutionResult(
  val outputForModel: String,
  val previewForUi: String,
  val fullOutput: String? = null,
  val isError: Boolean = false,
  val citations: List<EmailCitation> = emptyList(),
  val webSources: List<WebSourceReceipt> = emptyList(),
  val artifacts: List<AiArtifact> = emptyList(),
  val chatHistoryMatches: List<ChatHistoryMatch> = emptyList(),
  val memoryReceipts: List<ChatMemoryReceipt> = emptyList(),
  val todoUpdated: Boolean = false,
  val pendingAction: PendingAction? = null,
)

/**
 * 3-tier Gmail, Web Search/Reading, Cross-Chat Recall, Memory, Todo, Reminder & extension tool
 * registry facade enforcing explicit user approval for sensitive actions.
 */
@Singleton
class ToolExecutor @Inject constructor(
  mailRepository: MailRepository,
  threadRepository: ThreadRepository,
  composeRepository: ComposeRepository,
  private val assistantRepository: AssistantRepositoryImpl,
  private val todoStore: TodoStore,
  private val reminderScheduler: ReminderScheduler,
  webTools: WebTools,
  emailTemplateDao: EmailTemplateDao,
  localRuleDao: LocalRuleDao,
  private val tableAndMergeTools: TableAndMergeTools,
  private val chartAndContextTools: ChartAndContextTools,
  private val gmailWorkflowTools: GmailWorkflowTools,
  private val personalRecordsTools: PersonalRecordsTools,
  private val powerFeaturesTools: PowerFeaturesTools,
  private val smartMemoryTools: SmartMemoryTools,
  draftEditPatternDao: DraftEditPatternDao,
  private val json: Json,
) {
  private val gmailCore = GmailCoreTools(mailRepository, threadRepository)
  private val draftAndSend = DraftAndSendTools(mailRepository, threadRepository, composeRepository, draftEditPatternDao)
  private val templateRuleWeb = TemplateRuleAndWebTools(mailRepository, threadRepository, webTools, emailTemplateDao, localRuleDao)

  fun toolSchemas(
    useMemory: Boolean,
    searchDepth: SearchDepth = SearchDepth.STANDARD,
    hasGmailAccount: Boolean = true,
  ): List<ToolSchema> = buildList {
    addAll(CoreToolSchemas.schemas(useMemory, searchDepth, hasGmailAccount))
    addAll(AssistantExtraTools.schemas(useMemory))
    add(MailSkillRegistry.schema)
    addAll(tableAndMergeTools.schemas())
    addAll(chartAndContextTools.schemas(hasGmailAccount))
    if (hasGmailAccount) addAll(gmailWorkflowTools.schemas())
    addAll(personalRecordsTools.schemas(hasGmailAccount))
    addAll(powerFeaturesTools.schemas())
    addAll(smartMemoryTools.schemas(hasGmailAccount))
  }

  fun schemaFor(
    name: String,
    useMemory: Boolean,
    searchDepth: SearchDepth = SearchDepth.STANDARD,
    hasGmailAccount: Boolean = true,
  ): ToolSchema? = toolSchemas(useMemory, searchDepth, hasGmailAccount).firstOrNull { it.name == name }

  fun friendlyTitle(toolName: String, argsJson: String): String =
    CoreToolSchemas.friendlyTitle(toolName, argsJson, json)
      ?: tableAndMergeTools.friendlyTitle(toolName, argsJson)
      ?: chartAndContextTools.friendlyTitle(toolName, argsJson)
      ?: gmailWorkflowTools.friendlyTitle(toolName, argsJson)
      ?: personalRecordsTools.friendlyTitle(toolName, argsJson)
      ?: powerFeaturesTools.friendlyTitle(toolName, argsJson)
      ?: smartMemoryTools.friendlyTitle(toolName, argsJson)
      ?: toolName

  /** Executes a tool call, checking [RecoveryLedger] for completed writes and gating sensitive calls. */
  internal suspend fun executeOrRequestApproval(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    approved: Boolean,
    useMemory: Boolean,
    ledger: RecoveryLedger = RecoveryLedger.EMPTY,
    searchDepth: SearchDepth = SearchDepth.STANDARD,
    searchBudget: SearchSourceBudget? = null,
    hasUntrustedEmailContext: Boolean = false,
    userProvidedUrls: Set<String> = emptySet(),
  ): ToolExecutionResult {
    if (!approved) {
      ledger.findCompleted(call.name, call.argumentsJson)?.let { prior ->
        return ToolExecutionResult(
          outputForModel = "Bỏ qua lặp lại (đã hoàn tất trước khi gián đoạn): $prior",
          previewForUi = "Đã thực hiện trước đó",
        )
      }
    }

    val args = runCatching { json.parseToJsonElement(call.argumentsJson).jsonObject }.getOrNull()
      ?: buildJsonObject {}

    val gmailGuestError = "Chưa đăng nhập Gmail. Hãy kết nối tài khoản Google ở tab Hộp thư hoặc biểu tượng tài khoản để dùng công cụ email."
    val isGuest = isGuestAccountId(accountId)
    assistantRepository.recordStat("tool_calls_total")
    assistantRepository.recordStat("tool:${call.name}")
    if (call.name == "web_search") assistantRepository.recordStat("web_search_calls")

    return when (call.name) {
      DeferredTools.TOOL_SEARCH_NAME -> ToolSearchTool.execute(
        availableTools = toolSchemas(useMemory, searchDepth, hasGmailAccount = !isGuest),
        args = args,
      )
      "search_emails" -> if (isGuest) toolErr(gmailGuestError) else gmailCore.runSearch(accountId, args)
      "get_inbox_summary" -> if (isGuest) toolErr(gmailGuestError) else gmailCore.runInboxSummary(accountId, args)
      "read_thread" -> if (isGuest) toolErr(gmailGuestError) else gmailCore.runReadThread(accountId, args)
      "list_labels" -> if (isGuest) toolErr(gmailGuestError) else gmailCore.runListLabels(accountId)
      "apply_label" -> if (isGuest) toolErr(gmailGuestError) else gmailCore.runApplyOrRemoveLabel(accountId, conversationId, call, args, add = true, approved = approved)
      "remove_label" -> if (isGuest) toolErr(gmailGuestError) else gmailCore.runApplyOrRemoveLabel(accountId, conversationId, call, args, add = false, approved = approved)
      "create_label" -> if (isGuest) toolErr(gmailGuestError) else gmailCore.runCreateLabel(accountId, args)
      "read_attachment" -> if (isGuest) toolErr(gmailGuestError) else gmailCore.runReadAttachment(accountId, args)
      "batch_email_action" -> if (isGuest) toolErr(gmailGuestError) else gmailCore.runBatchEmailAction(accountId, conversationId, call, args, approved)
      "contact_brief" -> if (isGuest) toolErr(gmailGuestError) else gmailCore.runContactBrief(accountId, args)
      "create_draft" -> if (isGuest) toolErr(gmailGuestError) else draftAndSend.runCreateDraft(accountId, args)
      "set_thread_flags" -> if (isGuest) toolErr(gmailGuestError) else draftAndSend.runSetFlags(accountId, conversationId, call, args, approved)
      "send_email" -> if (isGuest) toolErr(gmailGuestError) else draftAndSend.runSendEmail(accountId, conversationId, call, args, approved)
      "send_draft" -> if (isGuest) toolErr(gmailGuestError) else draftAndSend.runSendDraft(accountId, conversationId, call, args, approved)
      "trash_threads" -> if (isGuest) toolErr(gmailGuestError) else draftAndSend.runTrashThreads(accountId, conversationId, call, args, approved)
      "template_list" -> if (isGuest) toolErr(gmailGuestError) else templateRuleWeb.runTemplateList(accountId)
      "template_save" -> if (isGuest) toolErr(gmailGuestError) else templateRuleWeb.runTemplateSave(accountId, conversationId, call, args, approved)
      "rule_suggest" -> if (isGuest) toolErr(gmailGuestError) else templateRuleWeb.runRuleSuggest(accountId, conversationId, call, args, approved)
      "unsubscribe_candidates" -> if (isGuest) toolErr(gmailGuestError) else templateRuleWeb.runUnsubscribeCandidates(accountId, args)
      "calculate_stats" -> MathAndStatsTool.execute(args)
      "ask_user" -> AssistantExtraTools.runAskUser(conversationId, call, args, approved)
      MailSkillRegistry.TOOL_NAME -> MailSkillRegistry.execute(args)
      "search_chats" -> AssistantExtraTools.runSearchChats(assistantRepository, accountId, conversationId, args)
      "recent_chats" -> AssistantExtraTools.runRecentChats(assistantRepository, accountId, conversationId, args)
      "read_chat_snippet" -> AssistantExtraTools.runReadChatSnippet(assistantRepository, accountId, args)
      "todo_write" -> AssistantExtraTools.runTodoWrite(todoStore, conversationId, args)
      "reminder_set" -> AssistantExtraTools.runReminderSet(assistantRepository, reminderScheduler, accountId, conversationId, call, args, approved)
      "reminder_list" -> AssistantExtraTools.runReminderList(assistantRepository, accountId)
      "reminder_cancel" -> AssistantExtraTools.runReminderCancel(assistantRepository, reminderScheduler, accountId, args)
      "remember" -> if (!useMemory) toolErr("Tính năng trí nhớ đang tắt trong cuộc trò chuyện này.")
      else AssistantExtraTools.runRemember(assistantRepository, accountId, args)
      "recall" -> if (!useMemory) toolErr("Tính năng trí nhớ đang tắt trong cuộc trò chuyện này.")
      else AssistantExtraTools.runRecall(assistantRepository, accountId, args)
      "consolidate_memories" -> if (!useMemory) toolErr("Tính năng trí nhớ đang tắt trong cuộc trò chuyện này.")
      else AssistantExtraTools.runConsolidateMemories(assistantRepository, accountId)
      "web_search" -> templateRuleWeb.runWebSearch(args, searchDepth, searchBudget)
      "web_fetch" -> templateRuleWeb.runWebFetch(conversationId, call, args, searchBudget, approved, hasUntrustedEmailContext, userProvidedUrls)
      "browser_read" -> templateRuleWeb.runBrowserRead(conversationId, call, args, searchBudget, approved, hasUntrustedEmailContext, userProvidedUrls)
      else -> {
        val hasGmail = !isGuest
        tableAndMergeTools.execute(accountId, conversationId, call, args, approved, hasGmail)
          ?: chartAndContextTools.execute(accountId, call, args, hasGmail)
          ?: (if (hasGmail) gmailWorkflowTools.execute(accountId, conversationId, call, args, approved) else null)
          ?: personalRecordsTools.execute(accountId, conversationId, call, args, approved, hasGmail)
          ?: powerFeaturesTools.execute(accountId, conversationId, call, args, approved, searchDepth)
          ?: smartMemoryTools.execute(accountId, conversationId, call, args, approved, hasGmail)
          ?: toolErr("Công cụ không tồn tại: ${call.name}")
      }
    }
  }
}
