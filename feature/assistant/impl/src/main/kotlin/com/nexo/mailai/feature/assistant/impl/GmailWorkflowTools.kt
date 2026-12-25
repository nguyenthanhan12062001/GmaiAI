package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.common.UntrustedTagWrapper
import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.IndexedAttachmentDao
import com.nexo.mailai.core.database.IndexedAttachmentEntity
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.database.TrackedRecordDao
import com.nexo.mailai.core.database.TrackedRecordEntity
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.CalendarProposalMeta
import com.nexo.mailai.core.model.ComposeDraft
import com.nexo.mailai.core.model.EmailCitation
import com.nexo.mailai.core.model.MailFolder
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.TriageDeckMeta
import com.nexo.mailai.core.model.TriageThreadCardItem
import com.nexo.mailai.core.network.WaitReplyScheduler
import com.nexo.mailai.feature.compose.api.ComposeRepository
import com.nexo.mailai.feature.inbox.api.MailRepository
import com.nexo.mailai.feature.thread.api.ThreadRepository
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Section 3 Gmail Productivity & Smart Workflows (3.1 – 3.8), deferred behind `tool_search`.
 */
@Singleton
class GmailWorkflowTools @Inject constructor(
  private val mailRepository: MailRepository,
  private val threadRepository: ThreadRepository,
  private val composeRepository: ComposeRepository,
  private val mailDao: MailDao,
  private val accountDao: AccountDao,
  private val trackedRecordDao: TrackedRecordDao,
  private val indexedAttachmentDao: IndexedAttachmentDao,
  private val assistantRepository: AssistantRepositoryImpl,
  private val workspace: WorkspaceFileManager,
  private val waitReplyScheduler: WaitReplyScheduler,
  private val chartAndContextTools: ChartAndContextTools,
  private val json: Json,
) {

  fun schemas(): List<ToolSchema> = listOf(
    ToolSchema(
      name = "commitment_scan",
      description = "Scan sent & inbox threads for commitments/promises, auto-close replied items, and list open ledger.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("scanMail", buildJsonObject { put("type", "boolean"); put("description", "Refresh from recent sent/inbox threads (default true).") })
          put("limit", buildJsonObject { put("type", "integer"); put("description", "Max threads per folder (default 8).") })
        })
      },
    ),
    ToolSchema(
      name = "commitment_update",
      description = "Add a manual commitment/promise or mark an existing commitment id as done/dismissed.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("id", buildJsonObject { put("type", "string") })
          put("status", buildJsonObject { put("type", "string"); put("description", "open|done|dismissed") })
          put("title", buildJsonObject { put("type", "string") })
          put("counterparty", buildJsonObject { put("type", "string") })
          put("threadId", buildJsonObject { put("type", "string") })
          put("dueIso", buildJsonObject { put("type", "string") })
        })
      },
    ),
    ToolSchema(
      name = "morning_triage",
      description = "Build interactive morning triage cards for unread inbox threads (summary, priority, quick reply/archive).",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("limit", buildJsonObject { put("type", "integer"); put("description", "Max unread threads, default 6, max 10.") })
        })
      },
    ),
    ToolSchema(
      name = "expense_ledger",
      description = "Scan invoice/bill emails, persist local expense ledger, compute exact BigDecimal totals & optional CSV.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("scanMail", buildJsonObject { put("type", "boolean"); put("description", "Scan recent invoice emails (default true).") })
          put("exportCsv", buildJsonObject { put("type", "boolean"); put("description", "Generate downloadable CSV in workspace.") })
        })
      },
    ),
    ToolSchema(
      name = "propose_meeting_slots",
      description = "Create a reply draft proposing candidate meeting time slots plus a 1-tap Calendar card.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("to", buildJsonObject { put("type", "string") })
          put("subject", buildJsonObject { put("type", "string") })
          put("title", buildJsonObject { put("type", "string") })
          put("slots", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
          put("primaryStartIso", buildJsonObject { put("type", "string") })
          put("location", buildJsonObject { put("type", "string") })
          put("replyToThreadId", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("to")); add(JsonPrimitive("slots")) })
      },
    ),
    ToolSchema(
      name = "watch_thread_reply",
      description = "Watch a thread and notify at due time ONLY if the counterparty still has not replied.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("threadId", buildJsonObject { put("type", "string") })
          put("delayHours", buildJsonObject { put("type", "integer"); put("description", "Hours before checking reply, default 72.") })
          put("note", buildJsonObject { put("type", "string") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("threadId")) })
      },
    ),
    ToolSchema(
      name = "sender_cleanup_report",
      description = "Rank top high-volume unread senders from Inbox/Promotions with List-Unsubscribe status for cleanup.",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("limit", buildJsonObject { put("type", "integer"); put("description", "Top N senders, default 10.") })
        })
      },
    ),
    ToolSchema(
      name = "analyze_writing_style",
      description = "Extract user's personal writing style from sent emails and ask confirmation before saving to Memory.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("saveToMemory", buildJsonObject { put("type", "boolean"); put("description", "Request approval card to save style to Memory.") })
          put("customStyleSummary", buildJsonObject { put("type", "string"); put("description", "Edited style summary when user approves.") })
        })
      },
    ),
    ToolSchema(
      name = "index_attachments",
      description = "Extract & index text from recent Gmail email attachments (PDF/DOCX/XLSX/TXT) into local search table.",
      tier = ActionTier.LIGHT_WRITE,
      isReadOnly = false,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("query", buildJsonObject { put("type", "string"); put("description", "Gmail query, default has:attachment.") })
          put("maxThreads", buildJsonObject { put("type", "integer"); put("description", "1..15, default 8.") })
        })
      },
    ),
    ToolSchema(
      name = "search_attachments",
      description = "Full-text search inside locally indexed email attachments (auto-indexes latest attachments if empty).",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
          put("query", buildJsonObject { put("type", "string") })
          put("autoIndexIfEmpty", buildJsonObject { put("type", "boolean") })
        })
        put("required", buildJsonArray { add(JsonPrimitive("query")) })
      },
    ),
  )

  fun friendlyTitle(toolName: String, argsJson: String): String? {
    val obj = runCatching { json.parseToJsonElement(argsJson).jsonObject }.getOrNull()
    return when (toolName) {
      "commitment_scan" -> "Kiểm tra sổ cam kết & việc đang chờ"
      "commitment_update" -> "Cập nhật cam kết"
      "morning_triage" -> "Phân loại nhanh hộp thư cần xử lý"
      "expense_ledger" -> "Tổng hợp sổ chi tiêu & hóa đơn từ email"
      "propose_meeting_slots" -> "Soạn đề xuất khung giờ họp"
      "watch_thread_reply" -> "Theo dõi phản hồi chuỗi thư"
      "sender_cleanup_report" -> "Thống kê người gửi làm đầy hộp thư"
      "analyze_writing_style" -> "Phân tích văn phong từ thư đã gửi"
      "index_attachments" -> "Lập chỉ mục văn bản tệp đính kèm"
      "search_attachments" -> "Tìm trong tệp đính kèm: \"${obj?.str("query").orEmpty().take(24)}\""
      else -> null
    }
  }

  suspend fun execute(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult? = when (call.name) {
    "commitment_scan" -> runCommitmentScan(accountId, args)
    "commitment_update" -> runCommitmentUpdate(accountId, args)
    "morning_triage" -> runMorningTriage(accountId, args)
    "expense_ledger" -> runExpenseLedger(accountId, conversationId, args)
    "propose_meeting_slots" -> runProposeMeetingSlots(accountId, args)
    "watch_thread_reply" -> runWatchThreadReply(accountId, args)
    "sender_cleanup_report" -> runSenderCleanupReport(accountId, args)
    "analyze_writing_style" -> runAnalyzeWritingStyle(accountId, conversationId, call, args, approved)
    "index_attachments" -> runIndexAttachments(accountId, args)
    "search_attachments" -> runSearchAttachments(accountId, args)
    else -> null
  }

  private suspend fun runCommitmentScan(accountId: String, args: JsonObject): ToolExecutionResult {
    val scanMail = args["scanMail"]?.jsonPrimitive?.booleanOrNull ?: true
    val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 8).coerceIn(1, 15)
    val myEmail = accountDao.getAccounts().firstOrNull { it.accountId == accountId }?.email.orEmpty()
    val now = System.currentTimeMillis()
    var autoClosed = 0

    // Auto-close existing open commitments if counterparty replied after creation
    val existingOpen = trackedRecordDao.getOpenByType(accountId, "commitment")
    for (rec in existingOpen) {
      if (rec.threadId.isBlank()) continue
      val detail = threadRepository.getThreadDetail(accountId, rec.threadId).getOrNull() ?: continue
      val pairs = detail.messages.map { it.fromEmail to it.dateMs }
      if (GmailWorkflowParsers.hasCounterpartyReplyAfter(pairs, myEmail, rec.createdAtMs)) {
        trackedRecordDao.updateStatus(rec.id, "done", now)
        autoClosed++
      }
    }

    if (scanMail) {
      val threads = mailRepository.searchThreads(accountId, "in:sent OR in:inbox", limit).getOrDefault(emptyList())
      val toUpsert = mutableListOf<TrackedRecordEntity>()
      for (t in threads.take(limit)) {
        val id = "commit_${accountId}_${t.threadId}"
        if (trackedRecordDao.getById(id) != null) continue
        val detail = threadRepository.getThreadDetail(accountId, t.threadId).getOrNull() ?: continue
        val last = detail.messages.lastOrNull() ?: continue
        val body = last.plainText.ifBlank { EmailTextSanitizer.toCleanPlainText(last.htmlBody.orEmpty(), 1500) }
        val cue = GmailWorkflowParsers.detectCommitmentSnippet(body) ?: continue
        val pairs = detail.messages.map { it.fromEmail to it.dateMs }
        val isFromMe = myEmail.isNotBlank() && last.fromEmail.equals(myEmail, ignoreCase = true)
        val alreadyClosed = isFromMe && GmailWorkflowParsers.hasCounterpartyReplyAfter(pairs, myEmail, last.dateMs)
        if (!alreadyClosed) {
          toUpsert += TrackedRecordEntity(
            id = id,
            accountId = accountId,
            type = "commitment",
            title = cue.take(140),
            counterparty = "${t.senderName} <${t.senderEmail}>",
            dueAtMs = last.dateMs + 3 * 86_400_000L,
            status = "open",
            threadId = t.threadId,
            messageId = last.messageId,
            notes = t.subject,
            createdAtMs = last.dateMs,
            updatedAtMs = now,
          )
        }
      }
      if (toUpsert.isNotEmpty()) trackedRecordDao.upsertAll(toUpsert)
    }

    val all = trackedRecordDao.getByType(accountId, "commitment")
    val open = all.filter { it.status == "open" }
    val citations = open.take(6).mapNotNull { r ->
      r.threadId.takeIf { it.isNotBlank() }?.let {
        EmailCitation(accountId, it, r.notes.ifBlank { r.title }, r.counterparty, r.updatedAtMs)
      }
    }
    val inner = buildString {
      appendLine("Sổ cam kết & việc đang chờ (Mở: ${open.size} | Tự đóng khi có phản hồi: $autoClosed):")
      if (open.isEmpty()) {
        appendLine("Hiện chưa có cam kết nào còn mở.")
      } else {
        open.take(15).forEach { r ->
          val due = if (r.dueAtMs > 0L) " | Theo dõi đến: ${formatMailTimestamp(r.dueAtMs)}" else ""
          appendLine("- [id=${r.id}] ${r.title} (${r.counterparty}$due | threadId=${r.threadId})")
        }
      }
    }.trimEnd()
    val wrapped = UntrustedTagWrapper.wrap("untrusted_email_list", inner)
    return ToolExecutionResult(wrapped, "${open.size} cam kết mở (tự đóng $autoClosed)", wrapped, citations = citations)
  }

  private suspend fun runCommitmentUpdate(accountId: String, args: JsonObject): ToolExecutionResult {
    val id = args.str("id")?.takeIf { it.isNotBlank() }
    val status = args.str("status")?.lowercase()?.takeIf { it in setOf("open", "done", "dismissed") } ?: "done"
    val now = System.currentTimeMillis()
    if (id != null) {
      val existing = trackedRecordDao.getById(id) ?: return err("Không tìm thấy cam kết id=$id.")
      trackedRecordDao.updateStatus(existing.id, status, now)
      return ToolExecutionResult("Đã cập nhật cam kết '${existing.title}' sang `$status`.", "Đã cập nhật cam kết")
    }
    val title = args.str("title").orEmpty().trim()
    if (title.isEmpty()) return err("Cần `id` để cập nhật hoặc `title` để thêm cam kết mới.")
    val dueMs = args.str("dueIso")?.let(chartAndContextTools::parseIsoToEpochMs) ?: (now + 3 * 86_400_000L)
    val newId = safeId("commit_manual_$now")
    trackedRecordDao.upsert(
      TrackedRecordEntity(
        id = newId,
        accountId = accountId,
        type = "commitment",
        title = title,
        counterparty = args.str("counterparty").orEmpty().trim(),
        dueAtMs = dueMs,
        status = status,
        threadId = args.str("threadId").orEmpty().trim(),
        createdAtMs = now,
        updatedAtMs = now,
      ),
    )
    return ToolExecutionResult("Đã ghi cam kết '$title' (id=$newId).", "Đã thêm cam kết")
  }

  private suspend fun runMorningTriage(accountId: String, args: JsonObject): ToolExecutionResult {
    val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 6).coerceIn(1, 10)
    mailRepository.refreshFolder(accountId, MailFolder.PRIMARY)
    val threads = mailRepository.searchThreads(accountId, "in:inbox is:unread category:primary", limit)
      .getOrDefault(emptyList())
      .ifEmpty { mailRepository.observeThreads(accountId, MailFolder.PRIMARY.name).firstOrNull().orEmpty().filter { it.isUnread }.take(limit) }

    if (threads.isEmpty()) {
      return ToolExecutionResult("Hộp thư Chính không có email chưa đọc nào cần xử lý.", "Hộp thư gọn gàng")
    }

    val cards = threads.map { t ->
      val priority = when {
        t.isImportant || t.isStarred -> "high"
        "?" in t.snippet || "hạn" in t.snippet.lowercase() || "urgent" in t.subject.lowercase() -> "high"
        else -> "normal"
      }
      val hint = if ("newsletter" in t.subject.lowercase() || "khuyến mãi" in t.subject.lowercase()) "archive" else "reply"
      TriageThreadCardItem(
        threadId = t.threadId,
        senderName = t.senderName.ifBlank { t.senderEmail },
        senderEmail = t.senderEmail,
        subject = t.subject,
        summary = EmailTextSanitizer.toCleanPlainText(t.snippet, 160),
        suggestedReply = if (hint == "reply") "Chào ${t.senderName.ifBlank { "bạn" }},\n\nMình đã nhận được email về \"${t.subject}\". Mình sẽ xem và phản hồi sớm.\n\nTrân trọng." else "",
        priority = priority,
        actionHint = hint,
      )
    }

    val artifact = AiArtifact(
      id = safeId("triage_${System.nanoTime()}"),
      kind = "triage",
      title = "Xử lý nhanh ${cards.size} email sáng nay",
      content = cards.joinToString("\n") { "• [${it.priority.uppercase()}] ${it.senderName}: ${it.subject}" },
      metaJson = json.encodeToString(TriageDeckMeta(cards)),
    )
    val citations = threads.map { EmailCitation(accountId, it.threadId, it.subject, it.senderName, it.timestampMs) }
    val wrapped = UntrustedTagWrapper.wrap(
      "untrusted_email_list",
      cards.joinToString("\n") { "- threadId=${it.threadId} | ${it.senderName} <${it.senderEmail}> | ${it.subject} — ${it.summary}" },
    )
    return ToolExecutionResult(
      outputForModel = "Đã gom ${cards.size} email chưa đọc vào thẻ xử lý tương tác trong chat.\n$wrapped",
      previewForUi = "${cards.size} thư cần xử lý",
      citations = citations,
      artifacts = listOf(artifact),
    )
  }

  private suspend fun runExpenseLedger(
    accountId: String,
    conversationId: String,
    args: JsonObject,
  ): ToolExecutionResult {
    val scanMail = args["scanMail"]?.jsonPrimitive?.booleanOrNull ?: true
    val exportCsv = args["exportCsv"]?.jsonPrimitive?.booleanOrNull ?: false
    val now = System.currentTimeMillis()

    if (scanMail) {
      val threads = mailRepository.searchThreads(
        accountId,
        "(hóa đơn OR invoice OR receipt OR thanh toán OR payment OR cước)",
        12,
      ).getOrDefault(emptyList())

      val entities = mutableListOf<TrackedRecordEntity>()
      for (t in threads) {
        val id = "exp_${accountId}_${t.threadId}"
        val detail = threadRepository.getThreadDetail(accountId, t.threadId).getOrNull() ?: continue
        val last = detail.messages.lastOrNull() ?: continue
        val body = last.plainText.ifBlank { EmailTextSanitizer.toCleanPlainText(last.htmlBody.orEmpty(), 2000) }
        val extracted = GmailWorkflowParsers.extractExpense(t.subject, body) ?: continue
        entities += TrackedRecordEntity(
          id = id,
          accountId = accountId,
          type = "expense",
          title = t.subject.take(120),
          counterparty = t.senderName.ifBlank { t.senderEmail },
          amount = extracted.amount.toPlainString(),
          currency = extracted.currency,
          dueAtMs = last.dateMs,
          status = "open",
          threadId = t.threadId,
          messageId = last.messageId,
          notes = if (extracted.dueDateHint.isNotBlank()) "Hạn: ${extracted.dueDateHint}" else extracted.amountFormatted,
          createdAtMs = last.dateMs,
          updatedAtMs = now,
        )
      }
      if (entities.isNotEmpty()) trackedRecordDao.upsertAll(entities)
    }

    val rows = trackedRecordDao.getByType(accountId, "expense")
    if (rows.isEmpty()) {
      return ToolExecutionResult("Chưa tìm thấy hóa đơn/khoản chi tiêu có số tiền rõ ràng trong email.", "0 hóa đơn")
    }

    // Deterministic BigDecimal totals computed strictly by code
    val totalsByCur = GmailWorkflowParsers.sumExpensesByCurrency(rows.map { it.amount to it.currency })
    val totalStr = totalsByCur.entries.joinToString(" | ") { (cur, sum) ->
      if (cur == "VND") "%,d VND".format(Locale.US, sum.toLong()) else "${sum.toPlainString()} $cur"
    }

    val artifacts = mutableListOf<AiArtifact>()
    var exportNote = ""
    if (exportCsv) {
      val headers = listOf("Tieu_de", "Nha_cung_cap", "So_tien", "Tien_te", "Ghi_chu", "Ngay", "ThreadId")
      val matrix = rows.map { r ->
        listOf(r.title, r.counterparty, r.amount, r.currency, r.notes, formatMailTimestamp(r.dueAtMs), r.threadId)
      }
      val csvBytes = WorkspaceFilePolicy.encodeCsvWithBom(headers, matrix)
      workspace.writeVersionedFile(accountId, conversationId, "so_chi_tieu.csv", "csv", csvBytes).onSuccess { info ->
        artifacts += AiArtifact(
          id = safeId("exp_csv_${System.nanoTime()}"),
          kind = "file",
          title = info.fileName,
          content = "Xuất ${rows.size} khoản chi tiêu ($totalStr)",
          fileName = info.fileName,
          filePath = info.absolutePath,
          mimeType = "text/csv",
          sizeBytes = info.sizeBytes,
        )
        exportNote = "\nĐã xuất file `${info.fileName}`."
      }
    }

    val inner = buildString {
      appendLine("Tổng cộng xác thực từ ${rows.size} hóa đơn: **$totalStr**")
      rows.take(20).forEach { r ->
        appendLine("- ${r.counterparty}: **${r.amount} ${r.currency}** — ${r.title} (${r.notes})")
      }
    }.trimEnd() + exportNote

    val citations = rows.take(6).mapNotNull { r ->
      r.threadId.takeIf { it.isNotBlank() }?.let { EmailCitation(accountId, it, r.title, r.counterparty, r.dueAtMs) }
    }
    val wrapped = UntrustedTagWrapper.wrap("untrusted_email_list", inner)
    return ToolExecutionResult(wrapped, "${rows.size} hóa đơn · $totalStr", wrapped, citations = citations, artifacts = artifacts)
  }

  private suspend fun runProposeMeetingSlots(accountId: String, args: JsonObject): ToolExecutionResult {
    val to = args.str("to").orEmpty().trim()
    val slots = args["slots"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }.orEmpty()
    if (to.isEmpty() || slots.isEmpty()) return err("Thiếu người nhận (to) hoặc danh sách khung giờ (slots).")

    val title = args.str("title")?.takeIf { it.isNotBlank() } ?: "Trao đổi công việc"
    val subject = args.str("subject")?.takeIf { it.isNotBlank() } ?: "Đề xuất lịch hẹn: $title"
    val location = args.str("location").orEmpty().trim()
    val replyThreadId = args.str("replyToThreadId")?.takeIf { it.isNotBlank() }

    val draftBody = buildString {
      appendLine("Chào bạn,")
      appendLine()
      appendLine("Mình xin đề xuất các khung giờ phù hợp để trao đổi về \"$title\":")
      slots.forEachIndexed { idx, slot -> appendLine("${idx + 1}. $slot") }
      if (location.isNotEmpty()) appendLine("\nĐịa điểm / Link: $location")
      appendLine("\nBạn chọn giúp mình khung giờ thuận tiện nhất nhé.")
      append("\nTrân trọng.")
    }

    val inReplyTo = replyThreadId?.let { tid ->
      threadRepository.getThreadDetail(accountId, tid).getOrNull()?.messages?.lastOrNull { !it.rfcMessageId.isNullOrBlank() }?.rfcMessageId
    }
    val draftId = composeRepository.saveDraft(
      ComposeDraft(accountId = accountId, to = to, subject = subject, body = draftBody, replyToThreadId = replyThreadId, inReplyToHeader = inReplyTo),
    ).getOrNull()

    val artifacts = mutableListOf(
      AiArtifact(
        id = safeId("meet_draft_${System.nanoTime()}"),
        kind = "draft",
        title = "Bản nháp mời họp: $subject",
        content = draftBody,
        toEmail = to,
        subject = subject,
        replyToThreadId = replyThreadId,
        draftId = draftId,
      ),
    )

    val startIso = args.str("primaryStartIso")
    val startMs = startIso?.let(chartAndContextTools::parseIsoToEpochMs) ?: (System.currentTimeMillis() + 86_400_000L)
    val calMeta = CalendarProposalMeta(
      title = title,
      description = "Các khung giờ đã đề xuất:\n" + slots.joinToString("\n"),
      location = location,
      startAtMs = startMs,
      endAtMs = startMs + 3_600_000L,
      attendees = listOf(to),
    )
    artifacts += AiArtifact(
      id = safeId("meet_cal_${System.nanoTime()}"),
      kind = "calendar",
      title = "Lịch: $title",
      content = "Bấm \"Thêm vào Lịch\" sau khi chốt giờ (${formatMailTimestamp(startMs)}).",
      metaJson = json.encodeToString(calMeta),
    )

    return ToolExecutionResult(
      "Đã tạo bản nháp đề xuất ${slots.size} khung giờ cho $to và thẻ Lịch tương tác.",
      "Đã tạo đề xuất lịch họp (${slots.size} khung giờ)",
      artifacts = artifacts,
    )
  }

  private suspend fun runWatchThreadReply(accountId: String, args: JsonObject): ToolExecutionResult {
    val threadId = args.str("threadId").orEmpty().trim()
    if (threadId.isEmpty()) return err("Thiếu threadId.")
    val delayHours = (args["delayHours"]?.jsonPrimitive?.intOrNull ?: 72).coerceIn(1, 24 * 30)
    val note = args.str("note").orEmpty().trim()

    val detail = threadRepository.getThreadDetail(accountId, threadId).getOrElse {
      return err("Không đọc được chuỗi thư $threadId: ${it.message}")
    }
    val now = System.currentTimeMillis()
    val checkAtMs = now + delayHours * 3_600_000L
    val recId = safeId("wait_${accountId}_$threadId")
    val lastMsg = detail.messages.lastOrNull()
    trackedRecordDao.upsert(
      TrackedRecordEntity(
        id = recId,
        accountId = accountId,
        type = "waiting_reply",
        title = detail.subject.ifBlank { "Theo dõi phản hồi" },
        counterparty = lastMsg?.let { "${it.fromName} <${it.fromEmail}>" }.orEmpty(),
        dueAtMs = checkAtMs,
        status = "open",
        threadId = threadId,
        messageId = lastMsg?.messageId.orEmpty(),
        notes = note,
        createdAtMs = now,
        updatedAtMs = now,
      ),
    )
    waitReplyScheduler.schedule(recId, checkAtMs)
    return ToolExecutionResult(
      "Đã đặt theo dõi chuỗi '${detail.subject}'. Hệ thống sẽ tự kiểm tra vào ${formatMailTimestamp(checkAtMs)} và chỉ nhắc bạn nếu vẫn chưa có phản hồi.",
      "Theo dõi sau ${delayHours}h",
    )
  }

  private suspend fun runSenderCleanupReport(accountId: String, args: JsonObject): ToolExecutionResult {
    val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 10).coerceIn(1, 20)
    mailRepository.refreshFolder(accountId, MailFolder.PROMOTIONS)
    val cached = mailDao.getRecentCachedThreads(accountId, 160).map { e ->
      com.nexo.mailai.core.model.MailThreadSummary(
        accountId = e.accountId,
        threadId = e.threadId,
        senderName = e.senderName,
        senderEmail = e.senderEmail,
        subject = e.subject,
        snippet = e.snippet,
        timestampMs = e.timestampMs,
        isUnread = e.isUnread,
        isStarred = e.isStarred,
        isImportant = e.isImportant,
        hasAttachments = e.hasAttachments,
        labelIds = emptyList(),
        messageCount = e.messageCount,
        avatarColorIndex = e.avatarColorIndex,
      )
    }
    val ranked = GmailWorkflowParsers.rankCleanupSenders(cached, limit)
    if (ranked.isEmpty()) {
      return ToolExecutionResult("Chưa có đủ dữ liệu thư đã đồng bộ để thống kê người gửi.", "0 thống kê")
    }
    val inner = buildString {
      appendLine("Top ${ranked.size} người gửi chiếm nhiều thư nhất (từ ${cached.size} thư đã đồng bộ):")
      ranked.forEachIndexed { idx, s ->
        appendLine("${idx + 1}. **${s.senderName}** <${s.senderEmail}> — Tổng: ${s.totalThreads}, Chưa đọc: ${s.unreadThreads} | Mẫu: ${s.sampleSubject}")
      }
      appendLine("\nGợi ý: Bạn có thể dùng `unsubscribe_candidates` để lấy link hủy đăng ký, `batch_email_action` để lưu trữ hàng loạt, hoặc `rule_suggest` để tự động lọc.")
    }.trimEnd()
    val wrapped = UntrustedTagWrapper.wrap("untrusted_email_list", inner)
    return ToolExecutionResult(wrapped, "Thống kê ${ranked.size} người gửi", wrapped)
  }

  private suspend fun runAnalyzeWritingStyle(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val saveToMemory = args["saveToMemory"]?.jsonPrimitive?.booleanOrNull ?: false
    val customSummary = args.str("customStyleSummary")?.trim().orEmpty()

    if (approved && customSummary.isNotEmpty()) {
      assistantRepository.remember(accountId, "Phong cách viết email cá nhân: $customSummary", "style")
      return ToolExecutionResult("Đã lưu phong cách viết vào Memory để dùng khi soạn nháp.", "Đã lưu văn phong vào Memory")
    }

    val sentThreads = mailRepository.searchThreads(accountId, "in:sent", 10).getOrDefault(emptyList())
    val myEmail = accountDao.getAccounts().firstOrNull { it.accountId == accountId }?.email.orEmpty()
    val sentBodies = mutableListOf<String>()
    for (t in sentThreads.take(8)) {
      val detail = threadRepository.getThreadDetail(accountId, t.threadId).getOrNull() ?: continue
      detail.messages
        .filter { myEmail.isBlank() || it.fromEmail.equals(myEmail, ignoreCase = true) }
        .forEach { m ->
          val txt = m.plainText.ifBlank { EmailTextSanitizer.toCleanPlainText(m.htmlBody.orEmpty(), 1200) }
          if (txt.isNotBlank()) sentBodies += txt
        }
    }

    val profile = GmailWorkflowParsers.analyzeWritingStyleFromSentBodies(sentBodies)
    val finalText = customSummary.ifBlank { profile.summaryLine }

    if (saveToMemory && !approved && profile.sampleCount > 0) {
      val payload = buildJsonObject {
        put("saveToMemory", true)
        put("customStyleSummary", finalText)
      }.toString()
      return ToolExecutionResult(
        outputForModel = "Đã phân tích ${profile.sampleCount} thư đã gửi. Đang chờ người dùng xem trước và xác nhận lưu vào Memory.",
        previewForUi = "Chờ duyệt lưu phong cách viết",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.LIGHT_WRITE,
          title = "Lưu phong cách viết của bạn vào Memory",
          summary = finalText,
          payloadJson = payload,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }

    return ToolExecutionResult(
      "Phân tích ${profile.sampleCount} thư đã gửi:\n$finalText\n(Gọi lại với `saveToMemory=true` nếu bạn muốn lưu vào Memory.)",
      "Phân tích ${profile.sampleCount} thư đã gửi",
    )
  }

  private suspend fun runIndexAttachments(accountId: String, args: JsonObject): ToolExecutionResult {
    val query = args.str("query")?.takeIf { it.isNotBlank() } ?: "has:attachment"
    val maxThreads = (args["maxThreads"]?.jsonPrimitive?.intOrNull ?: 8).coerceIn(1, 15)
    val threads = mailRepository.searchThreads(accountId, query, maxThreads).getOrElse {
      return err("Lỗi tìm email có đính kèm: ${it.message}")
    }
    var indexedCount = 0
    val toInsert = mutableListOf<IndexedAttachmentEntity>()
    val now = System.currentTimeMillis()

    for (t in threads) {
      val detail = threadRepository.getThreadDetail(accountId, t.threadId).getOrNull() ?: continue
      for (m in detail.messages) {
        for (att in m.attachments) {
          if (att.sizeBytes > 8 * 1024 * 1024L) continue
          val bytes = threadRepository.downloadAttachment(accountId, m.messageId, att.id).getOrNull() ?: continue
          val text = AttachmentTextExtractor.extract(att.fileName, bytes)
          if (text.isBlank()) continue
          toInsert += IndexedAttachmentEntity(
            id = "${accountId}_${m.messageId}_${att.id}",
            accountId = accountId,
            threadId = detail.threadId,
            messageId = m.messageId,
            attachmentId = att.id,
            fileName = att.fileName,
            senderName = m.fromName.ifBlank { m.fromEmail },
            subject = detail.subject,
            extractedText = text.take(24_000),
            indexedAtMs = now,
          )
          indexedCount++
          if (indexedCount >= 20) break
        }
        if (indexedCount >= 20) break
      }
      if (indexedCount >= 20) break
    }

    if (toInsert.isNotEmpty()) indexedAttachmentDao.upsertAll(toInsert)
    return ToolExecutionResult(
      "Đã trích & lập chỉ mục $indexedCount tệp đính kèm từ ${threads.size} chuỗi thư vào CSDL cục bộ.",
      "Đã lập chỉ mục $indexedCount tệp đính kèm",
    )
  }

  private suspend fun runSearchAttachments(accountId: String, args: JsonObject): ToolExecutionResult {
    val query = args.str("query").orEmpty().trim()
    if (query.isEmpty()) return err("Thiếu từ khóa tìm kiếm trong tệp đính kèm.")
    val autoIndex = args["autoIndexIfEmpty"]?.jsonPrimitive?.booleanOrNull ?: true
    if (autoIndex && indexedAttachmentDao.countForAccount(accountId) == 0) {
      runIndexAttachments(accountId, buildJsonObject { put("maxThreads", 6) })
    }
    val escaped = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
    val hits = indexedAttachmentDao.search(accountId, escaped, 10)
    if (hits.isEmpty()) {
      val total = indexedAttachmentDao.countForAccount(accountId)
      return ToolExecutionResult(
        "Không tìm thấy đoạn văn khớp \"$query\" trong $total tệp đính kèm đã lập chỉ mục. Bạn có thể gọi `index_attachments` với truy vấn hẹp hơn.",
        "0 tệp khớp",
      )
    }
    val citations = hits.take(6).map { EmailCitation(accountId, it.threadId, "${it.subject} (${it.fileName})", it.senderName, it.indexedAtMs) }.distinctBy { it.threadId }
    val inner = hits.joinToString("\n") { h ->
      val snippet = GmailWorkflowParsers.extractMatchingSnippet(h.extractedText, query)
      "- [${h.fileName}] Thư: \"${h.subject}\" (${h.senderName}) | threadId=${h.threadId} | messageId=${h.messageId} attachmentId=${h.attachmentId}\n  Trích đoạn: $snippet"
    }
    val wrapped = UntrustedTagWrapper.wrap("untrusted_email_list", inner)
    return ToolExecutionResult(wrapped, "Tìm thấy ${hits.size} tệp đính kèm khớp", wrapped, citations = citations)
  }

  private fun err(msg: String) = ToolExecutionResult(msg, msg, isError = true)
  private fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }
}
