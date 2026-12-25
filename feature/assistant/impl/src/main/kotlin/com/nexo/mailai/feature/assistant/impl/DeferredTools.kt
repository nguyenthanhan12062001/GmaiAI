package com.nexo.mailai.feature.assistant.impl

/**
 * Splits MailAI tools into a compact always-attached core set plus deferred tools loaded on demand
 * via `tool_search`. Loaded tool names are appended in order of first load and re-derived from
 * conversation history so prompt prefix caching stays warm across rounds and app restarts.
 */
internal object DeferredTools {
  const val TOOL_SEARCH_NAME = "tool_search"
  const val LOADED_PREFIX = "Loaded tools:"
  const val MIN_DEFERRED = 3
  const val MAX_SUMMARY_CHARS = 110

  internal fun shortSummariesForTest(): Map<String, String> = shortSummaries

  /** Tools always attached with full JSON schema when Gmail is connected. */
  val GMAIL_CORE: Set<String> = setOf(
    "search_emails",
    "get_inbox_summary",
    "read_thread",
    "web_search",
    "web_fetch",
    TOOL_SEARCH_NAME,
  )

  /** Tools always attached with full JSON schema in Guest mode (no Gmail account). */
  val GUEST_CORE: Set<String> = setOf(
    "web_search",
    "web_fetch",
    TOOL_SEARCH_NAME,
  )

  /** One-line summaries (<= 110 chars) shown in the `## Deferred tools` index section. */
  private val shortSummaries: Map<String, String> = mapOf(
    "list_labels" to "List Gmail labels and unread counts",
    "apply_label" to "Add a label to threadIds",
    "remove_label" to "Remove a label from threadIds",
    "create_label" to "Create a new Gmail label",
    "read_attachment" to "Read text from attachment (TXT/CSV/JSON/HTML/PDF/DOCX/XLSX)",
    "batch_email_action" to "Bulk archive/read/star/trash/label by Gmail query (approval)",
    "contact_brief" to "Summarize email history with a contact",
    "create_draft" to "Create a Gmail draft (opens inline editor)",
    "set_thread_flags" to "Mark read/unread, star/unstar, or archive threads",
    "send_email" to "Send an email (requires approval)",
    "send_draft" to "Send an existing draft by draftId (requires approval)",
    "trash_threads" to "Move threads to Trash (requires approval)",
    "remember" to "Save or update user preference in Memory",
    "recall" to "Search saved user memories",
    "consolidate_memories" to "Group folder memories into compact digests",
    "browser_read" to "Render JS/SPA webpage via background WebView",
    "search_chats" to "Search prior MailAI conversations",
    "recent_chats" to "List recent MailAI conversations",
    "read_chat_snippet" to "Read snippet around a message in a prior chat",
    "todo_write" to "Create or update step progress checklist",
    "reminder_set" to "Schedule local notification reminder (approval)",
    "reminder_list" to "List active local reminders",
    "reminder_cancel" to "Cancel a reminder by id",
    "template_list" to "List saved email reply templates",
    "template_save" to "Save a reusable email template (approval)",
    "rule_suggest" to "Create auto-filter inbox rule (approval)",
    "unsubscribe_candidates" to "Find newsletter senders with List-Unsubscribe headers",
    "calculate_stats" to "Evaluate math expressions, currency sums (VND/USD), avg/min/max/median",
    "ask_user" to "Ask user a clarifying question with selectable option buttons",
    "list_files" to "List files in this chat workspace",
    "read_file" to "Read text/CSV/XLSX/PDF slice from a workspace file",
    "create_file" to "Create downloadable TXT/MD/CSV/JSON/HTML/XLSX/DOCX/PDF file card",
    "unzip_file" to "Safely extract non-password ZIP file in workspace",
    "zip_files" to "Compress workspace files into a ZIP archive",
    "save_attachment" to "Save an email attachment into the chat workspace",
    "delete_file" to "Delete a workspace file (approval)",
    "inspect_table" to "Inspect CSV/XLSX columns, row counts & masked sample rows",
    "merge_tables" to "Merge multiple CSV/XLSX files into one clean CSV",
    "read_table" to "Read paginated rows from a CSV/XLSX table",
    "filter_rows" to "Filter CSV/XLSX rows by condition and save new CSV",
    "dedupe_rows" to "Remove duplicate rows by key column and save clean CSV",
    "summarize_table" to "Exact BigDecimal count/sum/avg/min/max & group-by on table",
    "map_columns" to "Rename/standardize CSV/XLSX columns into new CSV (approval)",
    "validate_recipients" to "Validate email column and filter invalid/duplicate recipients",
    "mail_merge_preview" to "Create Room-persisted mail merge preview with {{placeholders}}",
    "mail_merge_test" to "Send 1-3 sample mail merge emails to your own Gmail (approval)",
    "mail_merge_send" to "Send approved mail merge individually per recipient (approval)",
    "mail_merge_status" to "Check mail merge progress and export CSV report",
    "mail_merge_pause" to "Pause a running or preview mail merge job",
    "mail_merge_resume" to "Resume a paused mail merge job (approval)",
    "mail_merge_cancel" to "Cancel a mail merge job and pending rows",
    "check_bounces" to "Search Gmail for mailer-daemon bounces matching merge job",
    "check_replies" to "Check Gmail for replies from merge job recipients",
    "export_report" to "Export mail merge report as CSV or XLSX artifact",
    "match_attachments" to "Match workspace files to mail merge recipients (approval)",
    "load_skill" to "Load step-by-step instructions for a MailAI workflow skill",
    "scan_records" to "Scan Gmail for subscriptions, warranties, orders, or trips",
    "list_records" to "List saved personal records (subscription/warranty/order/trip)",
    "update_record" to "Update or delete a saved personal record",
    "attachment_rule_manage" to "List/add/remove sender attachment auto-save rules (approval)",
    "recurring_task_create" to "Create weekly/periodic summary task (approval, no auto-send)",
    "recurring_task_list" to "List active recurring summary tasks",
    "recurring_task_cancel" to "Cancel a recurring summary task by id",
    "deep_research_plan" to "Run planned multi-query web research with cited sources",
    "mcp_server_manage" to "List/add/remove HTTPS MCP server endpoints (approval)",
    "mcp_call_tool" to "Invoke external HTTPS MCP server JSON-RPC tool (approval)",
    "user_skill_save" to "Save custom /name skill in Room (approval)",
    "user_skill_list" to "List saved custom /name skills",
    "user_skill_delete" to "Delete a custom /name skill",
    "contact_profile_propose" to "Save contact role/salutation/tone profile (approval)",
    "contact_profile_list" to "List saved contact profiles",
    "contact_profile_delete" to "Delete a saved contact profile",
    "draft_learning_status" to "Review/accept/dismiss repeated AI draft edit habits",
    "semantic_index_emails" to "Build private local semantic index of synced inbox threads",
    "semantic_search_emails" to "Search locally indexed emails by meaning",
    "create_chart" to "Render native Compose bar/line/pie chart card in chat",
    "create_calendar_event" to "Create 1-tap Android Calendar ACTION_INSERT event card",
    "search_contacts" to "Search contacts by name/email from synced threads",
    "commitment_scan" to "Scan promises ledger & auto-close on counterparty replies",
    "commitment_update" to "Add manual commitment or mark open/done/dismissed",
    "morning_triage" to "Build interactive triage cards for unread Primary emails",
    "expense_ledger" to "Extract bills, compute exact BigDecimal totals & export CSV",
    "propose_meeting_slots" to "Draft meeting time slot reply + calendar card",
    "watch_thread_reply" to "Schedule due check that notifies only if counterparty did not reply",
    "sender_cleanup_report" to "Rank high-volume unread senders for inbox cleanup",
    "analyze_writing_style" to "Analyze sent emails style and confirm before saving to Memory",
    "index_attachments" to "Extract and locally index text from recent email attachments",
    "search_attachments" to "Full-text search inside indexed email attachments",
  )

  data class Split(
    val attached: List<ToolSchema>,
    val deferred: List<ToolSchema>,
  )

  /**
   * Computes attached vs deferred tools.
   * When [deferEnabled] is false or fewer than [MIN_DEFERRED] tools would be deferred,
   * returns all tools attached so overhead never outweighs savings.
   */
  fun split(
    allTools: List<ToolSchema>,
    hasGmailAccount: Boolean,
    loadedInOrder: List<String>,
    deferEnabled: Boolean = true,
  ): Split {
    if (!deferEnabled) return Split(attached = allTools, deferred = emptyList())
    val coreNames = if (hasGmailAccount) GMAIL_CORE else GUEST_CORE
    val byName = allTools.associateBy { it.name }
    val core = allTools.filter { it.name in coreNames }
    val remainingCount = allTools.count { it.name !in coreNames }
    if (remainingCount < MIN_DEFERRED) {
      return Split(attached = allTools, deferred = emptyList())
    }
    // Append-only ordering for loaded deferred tools to protect prefix cache stability.
    val appendedLoaded = linkedSetOf<String>()
    loadedInOrder.forEach { name ->
      if (name !in coreNames && name in byName) appendedLoaded += name
    }
    val attached = core + appendedLoaded.mapNotNull { byName[it] }
    val attachedNames = attached.mapTo(mutableSetOf()) { it.name }
    val deferred = allTools.filter { it.name !in attachedNames }
    return Split(attached = attached, deferred = deferred)
  }

  /** Renders the compact `## Deferred tools` section (empty when nothing is deferred). */
  fun index(deferred: List<ToolSchema>): String {
    if (deferred.isEmpty()) return ""
    return buildString {
      appendLine("## Deferred tools (call tool_search to load full schema before calling)")
      deferred.forEach { tool ->
        val summary = (shortSummaries[tool.name] ?: tool.description)
          .replace('\n', ' ')
          .trim()
          .take(MAX_SUMMARY_CHARS)
        appendLine("- ${tool.name}: $summary")
      }
    }.trimEnd()
  }

  /**
   * Extracts previously loaded tool names in chronological (append-only) order from message history
   * so tool availability survives restarts and stays cache-stable.
   */
  fun loadedFromHistory(messages: List<LlmMessage>): List<String> {
    val ordered = linkedSetOf<String>()
    for (msg in messages) {
      if (msg.role == LlmRole.ASSISTANT) {
        msg.toolCalls.forEach { call ->
          if (call.name != TOOL_SEARCH_NAME && call.name.isNotBlank()) {
            ordered += call.name
          }
        }
      }
      val tr = msg.toolResult
      if (msg.role == LlmRole.TOOL && tr != null && tr.toolName == TOOL_SEARCH_NAME && !tr.isError) {
        parseLoadedLine(tr.output).forEach { ordered += it }
      }
    }
    return ordered.toList()
  }

  /** Parses `"Loaded tools: a, b, c..."` returned by [ToolSearchTool]. */
  fun parseLoadedLine(output: String): List<String> {
    val line = output.lineSequence()
      .map { it.trim() }
      .firstOrNull { it.startsWith(LOADED_PREFIX) }
      ?: return emptyList()
    val payload = line.removePrefix(LOADED_PREFIX).substringBefore('.').substringBefore('\n')
    return payload.split(',')
      .map { it.trim().trim('`') }
      .filter { it.matches(Regex("[a-z0-9_]+")) }
  }
}
