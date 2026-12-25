package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.AttachmentSaveRuleDao
import com.nexo.mailai.core.database.AttachmentSaveRuleEntity
import com.nexo.mailai.core.database.TrackedRecordDao
import com.nexo.mailai.core.database.TrackedRecordEntity
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.feature.inbox.api.MailRepository
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure-Kotlin extractors for personal Gmail records (§8):
 * subscriptions, warranties/orders, and trip itineraries.
 * Always emits "chưa rõ" when a field is missing — never guesses or fabricates.
 */
internal object PersonalRecordExtractor {
  private val priceRegex = Regex(
    """(?<![\p{L}\p{N}])(\d{1,3}(?:[.,]\d{3})+(?:\s?(?:VND|VNĐ|đ|USD|\$))?|\$\s?\d+(?:[.,]\d{1,2})?|\d+(?:[.,]\d+)?\s?(?:USD|EUR|VND|VNĐ|đ))(?![\p{L}\p{N}])""",
    RegexOption.IGNORE_CASE,
  )
  private val orderCodeRegex = Regex(
    """(?:mã đơn|order(?:\s*(?:id|no|#|code))?|booking(?:\s*(?:code|ref))?|pnr|mã đặt chỗ)[:\s#-]*([A-Z0-9-]{5,20})""",
    RegexOption.IGNORE_CASE,
  )
  private val dateRegex = Regex("""(?<![\p{L}\p{N}])(\d{1,2}[/-]\d{1,2}[/-]\d{2,4})(?![\p{L}\p{N}])""")
  private val flightRegex = Regex("""\b([A-Z]{2}\s?\d{2,4})\b""")

  fun extractRecord(accountId: String, type: String, thread: MailThreadSummary, nowMs: Long): TrackedRecordEntity? {
    val text = "${thread.subject}\n${thread.snippet}"
    val lower = text.lowercase(Locale.ROOT)
    val amountMatch = priceRegex.find(text)?.value?.trim().orEmpty()
    val codeMatch = orderCodeRegex.find(text)?.groupValues?.getOrNull(1).orEmpty()
    val dateMatch = dateRegex.find(text)?.value.orEmpty()
    val flightMatch = flightRegex.find(thread.subject)?.groupValues?.getOrNull(1).orEmpty()

    val currency = when {
      amountMatch.contains("USD", true) || amountMatch.contains("$") -> "USD"
      amountMatch.contains("EUR", true) -> "EUR"
      amountMatch.isNotBlank() -> "VND"
      else -> ""
    }

    val matched = when (type) {
      "subscription" -> listOf("gia hạn", "subscription", "renewal", "gói đăng ký", "billing", "monthly", "hàng tháng", "membership", "netflix", "spotify", "icloud", "google one", "chatgpt", "youtube premium").any { it in lower }
      "warranty" -> listOf("bảo hành", "warranty", "phiếu bảo hành", "bảo dưỡng", "serial").any { it in lower }
      "order" -> listOf("đơn hàng", "order", "giao hàng", "shipping", "tracking", "xác nhận đặt", "vận chuyển", "đã giao").any { it in lower }
      "trip" -> listOf("vé máy bay", "flight", "itinerary", "booking", "khách sạn", "hotel", "check-in", "chuyến bay", "lịch trình", "boarding").any { it in lower }
      else -> false
    }
    if (!matched) return null

    val notes = buildString {
      if (codeMatch.isNotBlank()) append("Mã: $codeMatch | ")
      if (flightMatch.isNotBlank()) append("Chuyến: $flightMatch | ")
      append("Ngày ghi nhận: ${dateMatch.ifBlank { "chưa rõ" }}")
      if (type == "warranty") append(" | Hạn bảo hành: chưa rõ (cần bạn nhập)")
      if (type == "subscription") {
        val cycle = when {
          "năm" in lower || "annual" in lower || "yearly" in lower -> "hàng năm"
          "tháng" in lower || "monthly" in lower -> "hàng tháng"
          else -> "chưa rõ"
        }
        append(" | Chu kỳ: $cycle")
      }
    }

    return TrackedRecordEntity(
      id = safeId("${type}_${thread.threadId}"),
      accountId = accountId,
      type = type,
      title = thread.subject.take(90).ifBlank { "Không rõ tiêu đề" },
      counterparty = thread.senderName.ifBlank { thread.senderEmail }.ifBlank { "chưa rõ" },
      amount = amountMatch.ifBlank { "chưa rõ" },
      currency = currency,
      dueAtMs = 0L,
      status = "open",
      threadId = thread.threadId,
      messageId = "",
      notes = notes,
      createdAtMs = thread.timestampMs.takeIf { it > 0L } ?: nowMs,
      updatedAtMs = nowMs,
    )
  }

  fun queryForType(type: String, rangeDays: Int): String = when (type) {
    "subscription" -> "(subscription OR renewal OR \"gia hạn\" OR membership OR \"google one\" OR netflix OR spotify OR icloud) newer_than:${rangeDays}d"
    "warranty" -> "(\"bảo hành\" OR warranty OR \"phiếu bảo hành\" OR serial) newer_than:${rangeDays}d"
    "order" -> "(\"đơn hàng\" OR \"giao hàng\" OR order OR shipping OR tracking) newer_than:${rangeDays}d"
    "trip" -> "(\"vé máy bay\" OR flight OR itinerary OR hotel OR \"khách sạn\" OR booking OR \"check-in\") newer_than:${rangeDays}d"
    else -> "(subscription OR renewal OR \"bảo hành\" OR \"đơn hàng\" OR flight OR hotel OR booking) newer_than:${rangeDays}d"
  }
}

/**
 * Tools for §8 personal Gmail utilities:
 * scan_records, list_records, update_record, and attachment_rule_manage.
 */
@Singleton
class PersonalRecordsTools @Inject constructor(
  private val mailRepository: MailRepository,
  private val trackedRecordDao: TrackedRecordDao,
  private val attachmentSaveRuleDao: AttachmentSaveRuleDao,
  private val json: Json,
) {

  fun schemas(hasGmailAccount: Boolean): List<ToolSchema> = buildList {
    if (hasGmailAccount) {
      add(
        ToolSchema(
          name = "scan_records",
          description = "Scan Gmail for subscriptions, warranties, orders, or trips and save structured records (missing fields marked 'chưa rõ').",
          tier = ActionTier.LIGHT_WRITE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("type", buildJsonObject { put("type", "string"); put("description", "subscription|warranty|order|trip|all") })
              put("rangeDays", buildJsonObject { put("type", "integer"); put("description", "Lookback days (7..365, default 90).") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("type")) })
          },
        ),
      )
    }
    add(
      ToolSchema(
        name = "list_records",
        description = "List saved personal records (subscription|warranty|order|trip|commitment|expense).",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("type", buildJsonObject { put("type", "string"); put("description", "subscription|warranty|order|trip|commitment|expense") })
            put("filter", buildJsonObject { put("type", "string"); put("description", "Optional keyword or status filter.") })
          })
          put("required", buildJsonArray { add(JsonPrimitive("type")) })
        },
      ),
    )
    add(
      ToolSchema(
        name = "update_record",
        description = "Update notes, status (open|done|dismissed|deleted), amount, or due date of a saved personal record.",
        tier = ActionTier.LIGHT_WRITE,
        isReadOnly = false,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("id", buildJsonObject { put("type", "string") })
            put("status", buildJsonObject { put("type", "string"); put("description", "open|done|dismissed|deleted") })
            put("notes", buildJsonObject { put("type", "string") })
            put("amount", buildJsonObject { put("type", "string") })
            put("dueAtMs", buildJsonObject { put("type", "integer") })
          })
          put("required", buildJsonArray { add(JsonPrimitive("id")) })
        },
      ),
    )
    if (hasGmailAccount) {
      add(
        ToolSchema(
          name = "attachment_rule_manage",
          description = "List, add (approval required), or remove rules to auto-save email attachments by sender into workspace folders.",
          tier = ActionTier.SENSITIVE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("action", buildJsonObject { put("type", "string"); put("description", "list|add|remove") })
              put("id", buildJsonObject { put("type", "string"); put("description", "Rule id for remove.") })
              put("name", buildJsonObject { put("type", "string") })
              put("senderContains", buildJsonObject { put("type", "string") })
              put("folderName", buildJsonObject { put("type", "string"); put("description", "Folder template, e.g. hoa_don") })
              put("fileExtFilter", buildJsonObject { put("type", "string"); put("description", "Optional extension filter, e.g. pdf") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("action")) })
          },
        ),
      )
    }
  }

  fun friendlyTitle(toolName: String, argsJson: String): String? {
    val obj = runCatching { json.parseToJsonElement(argsJson).jsonObject }.getOrNull()
    return when (toolName) {
      "scan_records" -> "Quét ${obj?.str("type").orEmpty()} từ Gmail"
      "list_records" -> "Xem danh sách ${obj?.str("type").orEmpty()}"
      "update_record" -> "Cập nhật bản ghi cá nhân"
      "attachment_rule_manage" -> when (obj?.str("action")?.lowercase()) {
        "add" -> "Chờ duyệt tạo quy tắc lưu tệp tự động"
        "remove" -> "Xóa quy tắc lưu tệp"
        else -> "Xem quy tắc lưu tệp tự động"
      }
      else -> null
    }
  }

  suspend fun execute(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
    hasGmailAccount: Boolean,
  ): ToolExecutionResult? = when (call.name) {
    "scan_records" -> if (!hasGmailAccount) err("Cần kết nối Gmail để quét bản ghi.") else runScanRecords(accountId, args)
    "list_records" -> runListRecords(accountId, args)
    "update_record" -> runUpdateRecord(args)
    "attachment_rule_manage" -> if (!hasGmailAccount) err("Cần kết nối Gmail.") else runAttachmentRuleManage(accountId, conversationId, call, args, approved)
    else -> null
  }

  private suspend fun runScanRecords(accountId: String, args: JsonObject): ToolExecutionResult {
    val rawType = args.str("type").orEmpty().trim().lowercase(Locale.ROOT)
    val types = if (rawType == "all") listOf("subscription", "warranty", "order", "trip") else listOf(rawType)
    if (types.any { it !in setOf("subscription", "warranty", "order", "trip") }) {
      return err("Loại bản ghi không hợp lệ: '$rawType' (hỗ trợ subscription|warranty|order|trip|all).")
    }
    val rangeDays = (args["rangeDays"]?.jsonPrimitive?.intOrNull ?: 90).coerceIn(7, 365)
    val nowMs = System.currentTimeMillis()
    val saved = mutableListOf<TrackedRecordEntity>()

    for (t in types) {
      val query = PersonalRecordExtractor.queryForType(t, rangeDays)
      val threads = mailRepository.searchThreads(accountId, query, 25).getOrDefault(emptyList())
      threads.forEach { thread ->
        PersonalRecordExtractor.extractRecord(accountId, t, thread, nowMs)?.let { rec ->
          trackedRecordDao.upsert(rec)
          saved += rec
        }
      }
    }

    if (saved.isEmpty()) {
      return ToolExecutionResult(
        "Chưa tìm thấy bản ghi `$rawType` phù hợp trong $rangeDays ngày qua (dữ liệu quét phụ thuộc vào thư có trong hộp thư).",
        "0 bản ghi mới",
      )
    }
    val lines = saved.take(20).joinToString("\n") { r ->
      "- [${r.type}] `${r.id}` | **${r.title}** | ${r.counterparty} | Giá: ${r.amount} | ${r.notes} (threadId=`${r.threadId}`)"
    }
    return ToolExecutionResult(
      "Đã quét và lưu **${saved.size}** bản ghi (`$rawType`, $rangeDays ngày qua). Các trường thiếu ghi `chưa rõ`:\n$lines",
      "Đã lưu ${saved.size} bản ghi",
      lines,
    )
  }

  private suspend fun runListRecords(accountId: String, args: JsonObject): ToolExecutionResult {
    val type = args.str("type").orEmpty().trim().lowercase(Locale.ROOT)
    val filter = args.str("filter").orEmpty().trim().lowercase(Locale.ROOT)
    val records = trackedRecordDao.getByType(accountId, type).filter { r ->
      filter.isEmpty() ||
        r.title.lowercase(Locale.ROOT).contains(filter) ||
        r.counterparty.lowercase(Locale.ROOT).contains(filter) ||
        r.status.lowercase(Locale.ROOT).contains(filter) ||
        r.notes.lowercase(Locale.ROOT).contains(filter)
    }
    if (records.isEmpty()) {
      return ToolExecutionResult("Chưa có bản ghi nào thuộc nhóm `$type`.", "0 bản ghi")
    }
    val text = records.take(30).joinToString("\n") { r ->
      "- `${r.id}` [${r.status}] **${r.title}** | ${r.counterparty} | ${r.amount.ifBlank { "chưa rõ" }} | ${r.notes}"
    }
    return ToolExecutionResult(text, "${records.size} bản ghi $type", text)
  }

  private suspend fun runUpdateRecord(args: JsonObject): ToolExecutionResult {
    val id = args.str("id").orEmpty().trim()
    if (id.isEmpty()) return err("Thiếu id bản ghi.")
    val existing = trackedRecordDao.getById(id) ?: return err("Không tìm thấy bản ghi `$id`.")
    val nextStatus = args.str("status")?.trim()?.lowercase(Locale.ROOT) ?: existing.status
    if (nextStatus == "deleted") {
      trackedRecordDao.deleteById(id)
      return ToolExecutionResult("Đã xóa bản ghi `$id`.", "Đã xóa bản ghi")
    }
    val updated = existing.copy(
      status = nextStatus,
      notes = args.str("notes") ?: existing.notes,
      amount = args.str("amount") ?: existing.amount,
      dueAtMs = args["dueAtMs"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: existing.dueAtMs,
      updatedAtMs = System.currentTimeMillis(),
    )
    trackedRecordDao.upsert(updated)
    return ToolExecutionResult("Đã cập nhật bản ghi `$id` (trạng thái: `${updated.status}`).", "Đã cập nhật $id")
  }

  private suspend fun runAttachmentRuleManage(
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val action = args.str("action").orEmpty().trim().lowercase(Locale.ROOT)
    return when (action) {
      "list" -> {
        val rules = attachmentSaveRuleDao.list(accountId)
        if (rules.isEmpty()) return ToolExecutionResult("Chưa có quy tắc tự lưu tệp nào.", "0 quy tắc")
        val text = rules.joinToString("\n") { r ->
          "- `${r.id}` | ${r.name} | từ `${r.senderContains}` → thư mục `${r.folderName}`" +
            (if (r.fileExtFilter.isNotBlank()) " (.${r.fileExtFilter})" else "")
        }
        ToolExecutionResult(text, "${rules.size} quy tắc lưu tệp", text)
      }
      "remove" -> {
        val id = args.str("id").orEmpty().trim()
        if (id.isEmpty()) return err("Thiếu id quy tắc cần xóa.")
        val removed = attachmentSaveRuleDao.deleteById(id)
        if (removed > 0) ToolExecutionResult("Đã xóa quy tắc lưu tệp `$id`.", "Đã xóa quy tắc")
        else err("Không tìm thấy quy tắc `$id`.")
      }
      "add" -> {
        val sender = args.str("senderContains").orEmpty().trim()
        val folder = args.str("folderName").orEmpty().trim().ifBlank { "auto_saved" }
        val name = args.str("name").orEmpty().trim().ifBlank { "Lưu từ $sender" }
        val ext = args.str("fileExtFilter").orEmpty().trim().removePrefix(".").lowercase(Locale.ROOT)
        if (sender.isEmpty()) return err("Thiếu senderContains (chỉ tự lưu cho người gửi bạn chỉ định).")
        if (!approved) {
          return ToolExecutionResult(
            outputForModel = "Chưa lưu quy tắc. Chờ người dùng xác nhận trên thẻ duyệt.",
            previewForUi = "Chờ duyệt quy tắc lưu tệp từ $sender",
            pendingAction = PendingAction(
              id = safeId("pa_${call.id}"),
              conversationId = conversationId,
              toolCallId = call.id,
              toolName = call.name,
              tier = ActionTier.SENSITIVE,
              title = "Tạo quy tắc tự lưu tệp",
              summary = "Tên: $name\nNgười gửi chứa: $sender\nThư mục: workspace/auto/$folder" + (if (ext.isNotBlank()) "\nĐịnh dạng: .$ext" else ""),
              payloadJson = call.argumentsJson,
              affectedCount = 1,
              createdAtMs = System.currentTimeMillis(),
            ),
          )
        }
        val safeFolder = WorkspaceFilePolicy.safeSegment(folder)
        val rule = AttachmentSaveRuleEntity(
          id = safeId("ar_${System.currentTimeMillis()}"),
          accountId = accountId,
          name = name,
          senderContains = sender,
          folderName = safeFolder,
          fileExtFilter = ext,
          enabled = true,
          savedKeysJson = "[]",
          createdAtMs = System.currentTimeMillis(),
        )
        attachmentSaveRuleDao.upsert(rule)
        ToolExecutionResult(
          "Đã lưu quy tắc `${rule.id}`: tự lưu tệp từ `$sender` vào `workspace/auto/$safeFolder/` theo tháng khi đồng bộ (không tự mở tệp).",
          "Đã tạo quy tắc lưu tệp",
        )
      }
      else -> err("Hành động không hợp lệ: '$action' (list|add|remove).")
    }
  }

  private fun err(msg: String) = ToolExecutionResult(msg, msg, isError = true)
  private fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }
}
