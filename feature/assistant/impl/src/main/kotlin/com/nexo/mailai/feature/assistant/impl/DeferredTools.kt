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
