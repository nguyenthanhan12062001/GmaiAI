package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.common.UntrustedTagWrapper
import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.IndexedAttachmentDao
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.database.TrackedRecordDao
import com.nexo.mailai.core.database.TrackedRecordEntity
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.CalendarProposalMeta
import com.nexo.mailai.core.model.ComposeDraft
import com.nexo.mailai.core.model.EmailCitation
import com.nexo.mailai.core.model.MailFolder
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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Section 3 Gmail Productivity & Smart Workflows (3.1 – 3.8), deferred behind `tool_search`.
 */
@Singleton
class GmailWorkflowTools @Inject constructor(
  internal val mailRepository: MailRepository,
  internal val threadRepository: ThreadRepository,
  private val composeRepository: ComposeRepository,
  internal val mailDao: MailDao,
  internal val accountDao: AccountDao,
  private val trackedRecordDao: TrackedRecordDao,
  internal val indexedAttachmentDao: IndexedAttachmentDao,
  internal val assistantRepository: AssistantRepositoryImpl,
  private val workspace: WorkspaceFileManager,
  private val waitReplyScheduler: WaitReplyScheduler,
  private val chartAndContextTools: ChartAndContextTools,
  private val json: Json,
) {

  fun schemas(): List<ToolSchema> = GmailWorkflowSchemas.schemas()

  fun friendlyTitle(toolName: String, argsJson: String): String? =
    GmailWorkflowSchemas.friendlyTitle(toolName, argsJson, json)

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

  internal fun err(msg: String) = ToolExecutionResult(msg, msg, isError = true)
  internal fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }
}
