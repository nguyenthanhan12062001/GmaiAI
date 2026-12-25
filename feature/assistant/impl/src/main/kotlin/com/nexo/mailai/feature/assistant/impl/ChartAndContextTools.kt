package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.CalendarProposalMeta
import com.nexo.mailai.core.model.ChartArtifactData
import com.nexo.mailai.core.model.ChartDataPoint
import com.nexo.mailai.feature.inbox.api.MailRepository
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure Jetpack Compose chart artifact tool (`create_chart`),
 * zero-permission contact directory lookup (`search_contacts`),
 * and zero-permission Android Calendar `ACTION_INSERT` builder (`create_calendar_event`).
 */
@Singleton
class ChartAndContextTools @Inject constructor(
  private val mailDao: MailDao,
  private val mailRepository: MailRepository,
  private val json: Json,
) {

  fun schemas(hasGmailAccount: Boolean): List<ToolSchema> = buildList {
    add(
      ToolSchema(
        name = "create_chart",
        description = "Create a native Jetpack Compose bar/line/pie chart card in chat from labeled numeric data.",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("chartType", buildJsonObject { put("type", "string"); put("description", "bar|line|pie") })
            put("title", buildJsonObject { put("type", "string") })
            put("subtitle", buildJsonObject { put("type", "string") })
            put("unit", buildJsonObject { put("type", "string"); put("description", "e.g., VND, USD, thư") })
            put("points", buildJsonObject {
              put("type", "array")
              put("items", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                  put("label", buildJsonObject { put("type", "string") })
                  put("value", buildJsonObject { put("type", "number") })
                  put("valueFormatted", buildJsonObject { put("type", "string") })
                })
                put("required", buildJsonArray { add(JsonPrimitive("label")); add(JsonPrimitive("value")) })
              })
            })
          })
          put("required", buildJsonArray { add(JsonPrimitive("title")); add(JsonPrimitive("points")) })
        },
      ),
    )
    add(
      ToolSchema(
        name = "create_calendar_event",
        description = "Create an interactive calendar card so user can add an event to Android Calendar with 1 tap (zero extra permission).",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("title", buildJsonObject { put("type", "string") })
            put("startIso", buildJsonObject { put("type", "string"); put("description", "ISO date-time (YYYY-MM-DDTHH:mm) or YYYY-MM-DD") })
            put("endIso", buildJsonObject { put("type", "string") })
            put("location", buildJsonObject { put("type", "string") })
            put("description", buildJsonObject { put("type", "string") })
            put("attendees", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
            put("allDay", buildJsonObject { put("type", "boolean") })
          })
          put("required", buildJsonArray { add(JsonPrimitive("title")); add(JsonPrimitive("startIso")) })
        },
      ),
    )
    if (hasGmailAccount) {
      add(
        ToolSchema(
          name = "search_contacts",
          description = "Search known email contacts by name or domain from synced threads & Gmail (zero READ_CONTACTS permission).",
          tier = ActionTier.READ_ONLY,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
              put("query", buildJsonObject { put("type", "string") })
              put("limit", buildJsonObject { put("type", "integer"); put("description", "1..20, default 10.") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("query")) })
          },
        ),
      )
    }
  }

  fun friendlyTitle(toolName: String, argsJson: String): String? {
    val obj = runCatching { json.parseToJsonElement(argsJson).jsonObject }.getOrNull()
    return when (toolName) {
      "create_chart" -> "Vẽ biểu đồ: ${obj?.str("title").orEmpty().take(32)}"
      "create_calendar_event" -> "Tạo thẻ lịch: ${obj?.str("title").orEmpty().take(32)}"
      "search_contacts" -> "Tìm liên hệ: \"${obj?.str("query").orEmpty().take(28)}\""
      else -> null
    }
  }

  suspend fun execute(
    accountId: String,
    call: LlmToolCall,
    args: JsonObject,
    hasGmailAccount: Boolean,
  ): ToolExecutionResult? = when (call.name) {
    "create_chart" -> runCreateChart(args)
    "create_calendar_event" -> runCreateCalendarEvent(args)
    "search_contacts" -> if (!hasGmailAccount) {
      ToolExecutionResult("Cần kết nối Gmail để tra cứu danh bạ email.", "Chưa đăng nhập Gmail", isError = true)
    } else {
      runSearchContacts(accountId, args)
    }
    else -> null
  }

  private fun runCreateChart(args: JsonObject): ToolExecutionResult {
    val title = args.str("title").orEmpty().trim()
    if (title.isEmpty()) return err("Thiếu tiêu đề biểu đồ (title).")
    val type = args.str("chartType")?.lowercase()?.takeIf { it in setOf("bar", "line", "pie") } ?: "bar"
    val subtitle = args.str("subtitle").orEmpty().trim()
    val unit = args.str("unit").orEmpty().trim()
    val points = args["points"]?.jsonArray?.mapNotNull { el ->
      val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
      val label = obj.str("label")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
      val value = obj["value"]?.jsonPrimitive?.doubleOrNull
        ?: obj["value"]?.jsonPrimitive?.contentOrNull?.replace(",", "")?.toDoubleOrNull()
        ?: return@mapNotNull null
      val formatted = obj.str("valueFormatted")?.takeIf { it.isNotBlank() }
        ?: formatCompactValue(value, unit)
      ChartDataPoint(label = label.take(28), value = value, valueFormatted = formatted)
    }.orEmpty()

    if (points.isEmpty()) return err("Cần ít nhất 1 điểm dữ liệu hợp lệ (label, value).")

    val chartData = ChartArtifactData(
      chartType = type,
      title = title,
      subtitle = subtitle,
      unit = unit,
      points = points.take(18),
    )
    val chartJson = json.encodeToString(chartData)
    val summary = points.joinToString(" | ") { "${it.label}: ${it.valueFormatted}" }
    val artifact = AiArtifact(
      id = safeId("chart_${System.nanoTime()}"),
      kind = "chart",
      title = title,
      content = summary,
      chartJson = chartJson,
    )
    return ToolExecutionResult(
      outputForModel = "Đã vẽ biểu đồ $type \"$title\" (${points.size} mục) và gắn thẻ trong chat.",
      previewForUi = "Biểu đồ: $title (${points.size} mục)",
      artifacts = listOf(artifact),
    )
  }

  private fun runCreateCalendarEvent(args: JsonObject): ToolExecutionResult {
    val title = args.str("title").orEmpty().trim()
    val startRaw = args.str("startIso").orEmpty().trim()
    if (title.isEmpty() || startRaw.isEmpty()) return err("Thiếu tiêu đề sự kiện hoặc thời gian bắt đầu.")

    val startMs = parseIsoToEpochMs(startRaw)
      ?: return err("Không hiểu định dạng thời gian '$startRaw'. Hãy dùng ISO YYYY-MM-DDTHH:mm hoặc YYYY-MM-DD.")
    val allDay = args["allDay"]?.jsonPrimitive?.booleanOrNull ?: (!startRaw.contains('T') && !startRaw.contains(':'))
    val endMs = args.str("endIso")?.let(::parseIsoToEpochMs)
      ?: if (allDay) startMs + 86_400_000L else startMs + 3_600_000L
    val location = args.str("location").orEmpty().trim()
    val description = args.str("description").orEmpty().trim()
    val attendees = args["attendees"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }.orEmpty()

    val meta = CalendarProposalMeta(
      title = title,
      description = description,
      location = location,
      startAtMs = startMs,
      endAtMs = endMs,
      attendees = attendees,
      allDay = allDay,
    )
    val timeLabel = formatMailTimestamp(startMs)
    val summary = buildString {
      append("Thời gian: $timeLabel")
      if (location.isNotEmpty()) append(" • Địa điểm: $location")
      if (attendees.isNotEmpty()) append("\nKhách mời: ${attendees.joinToString(", ")}")
      if (description.isNotEmpty()) append("\n${description.take(180)}")
    }
    val artifact = AiArtifact(
      id = safeId("cal_${System.nanoTime()}"),
      kind = "calendar",
      title = title,
      content = summary,
      metaJson = json.encodeToString(meta),
    )
    return ToolExecutionResult(
      outputForModel = "Đã tạo thẻ sự kiện lịch \"$title\" ($timeLabel). Người dùng có thể bấm \"Thêm vào Lịch\" ngay trên thẻ.",
      previewForUi = "Thẻ lịch: $title",
      artifacts = listOf(artifact),
    )
  }

  private suspend fun runSearchContacts(accountId: String, args: JsonObject): ToolExecutionResult {
    val query = args.str("query").orEmpty().trim()
    if (query.isEmpty()) return err("Thiếu từ khóa tìm liên hệ.")
    val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 10).coerceIn(1, 20)

    val escaped = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
    val cachedMatches = mailDao.searchSenders(accountId, escaped, limit)

    data class ContactHit(val name: String, val email: String, val lastTs: Long, val sampleSubj: String)
    val merged = linkedMapOf<String, ContactHit>()
    cachedMatches.forEach { t ->
      val key = t.senderEmail.lowercase()
      if (key.isNotBlank() && key !in merged) {
        merged[key] = ContactHit(t.senderName, t.senderEmail, t.timestampMs, t.subject)
      }
    }

    if (merged.size < limit) {
      val gmailQuery = if ('@' in query) query else "from:$query OR to:$query OR $query"
      mailRepository.searchThreads(accountId, gmailQuery, limit).getOrNull()?.forEach { t ->
        val key = t.senderEmail.lowercase()
        if (key.isNotBlank() && (t.senderEmail.contains(query, true) || t.senderName.contains(query, true) || merged.size < 3)) {
          val existing = merged[key]
          if (existing == null || t.timestampMs > existing.lastTs) {
            merged[key] = ContactHit(t.senderName, t.senderEmail, t.timestampMs, t.subject)
          }
        }
      }
    }

    val list = merged.values.sortedByDescending { it.lastTs }.take(limit)
    if (list.isEmpty()) {
      return ToolExecutionResult("Không tìm thấy địa chỉ liên hệ nào khớp \"$query\" trong hộp thư.", "0 liên hệ khớp")
    }
    val text = list.joinToString("\n") { c ->
      val namePart = c.name.ifBlank { "(Không tên)" }
      "- $namePart <${c.email}> | Gần nhất: ${formatMailTimestamp(c.lastTs)} | ${EmailTextSanitizer.toCleanPlainText(c.sampleSubj, 60)}"
    }
    return ToolExecutionResult(text, "Tìm thấy ${list.size} liên hệ", text)
  }

  internal fun parseIsoToEpochMs(raw: String): Long? {
    val clean = raw.trim()
    clean.toLongOrNull()?.let { if (it > 1_000_000_000_000L) return it }
    runCatching { return Instant.parse(clean).toEpochMilli() }
    runCatching { return ZonedDateTime.parse(clean).toInstant().toEpochMilli() }
    runCatching {
      return LocalDateTime.parse(clean.replace(' ', 'T'), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    runCatching {
      return LocalDate.parse(clean.take(10), DateTimeFormatter.ISO_LOCAL_DATE)
        .atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    return null
  }

  private fun formatCompactValue(v: Double, unit: String): String {
    val base = if (v == v.toLong().toDouble() && kotlin.math.abs(v) < 1e12) {
      "%,d".format(v.toLong())
    } else {
      "%,.2f".format(v)
    }
    return if (unit.isNotBlank()) "$base $unit" else base
  }

  private fun err(msg: String) = ToolExecutionResult(msg, msg, isError = true)
  private fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }
}
