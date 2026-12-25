package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.PendingAction
import com.nexo.mailai.core.model.ReminderItem
import com.nexo.mailai.core.model.ReminderRepeat
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object AssistantExtraTools {
  fun schemas(useMemory: Boolean): List<ToolSchema> = buildList {
    add(
      ToolSchema(
        name = "search_chats",
        description = "Search prior chats for this account.",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("query", buildJsonObject { put("type", "string"); put("description", "Keywords (min 2 chars).") })
            put("limit", buildJsonObject { put("type", "integer"); put("description", "Max chats (default 5, max 8).") })
          })
          put("required", buildJsonArray { add(JsonPrimitive("query")) })
        },
      ),
    )
    add(
      ToolSchema(
        name = "recent_chats",
        description = "List recent chats for this account.",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("limit", buildJsonObject { put("type", "integer"); put("description", "Max (default 8).") })
          })
        },
      ),
    )
    add(
      ToolSchema(
        name = "read_chat_snippet",
        description = "Read messages around a prior chat match.",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("conversationId", buildJsonObject { put("type", "string") })
            put("messageId", buildJsonObject { put("type", "string") })
            put("around", buildJsonObject { put("type", "integer"); put("description", "Neighbors (0..3, default 1).") })
          })
          put("required", buildJsonArray { add(JsonPrimitive("conversationId")) })
        },
      ),
    )
    add(
      ToolSchema(
        name = "todo_write",
        description = "Update task checklist pill.",
        tier = ActionTier.LIGHT_WRITE,
        isReadOnly = false,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("todos", buildJsonObject {
              put("type", "string")
              put("description", "JSON array [{\"content\":\"...\",\"status\":\"pending|in_progress|completed\"}].")
            })
          })
          put("required", buildJsonArray { add(JsonPrimitive("todos")) })
        },
      ),
    )
    add(
      ToolSchema(
        name = "reminder_set",
        description = "Schedule local notification reminder (approval required).",
        tier = ActionTier.SENSITIVE,
        isReadOnly = false,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("text", buildJsonObject { put("type", "string") })
            put("in_minutes", buildJsonObject { put("type", "integer"); put("description", "Minutes from now.") })
            put("time", buildJsonObject { put("type", "string"); put("description", "HH:MM (24h).") })
            put("day", buildJsonObject { put("type", "string"); put("description", "today, tomorrow, weekday, YYYY-MM-DD.") })
            put("repeat", buildJsonObject { put("type", "string"); put("description", "none|daily|weekly.") })
          })
          put("required", buildJsonArray { add(JsonPrimitive("text")) })
        },
      ),
    )
    add(
      ToolSchema(
        name = "reminder_list",
        description = "List active reminders and device time.",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {})
        },
      ),
    )
    add(
      ToolSchema(
        name = "reminder_cancel",
        description = "Cancel reminder by id.",
        tier = ActionTier.LIGHT_WRITE,
        isReadOnly = false,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("id", buildJsonObject { put("type", "string") })
          })
          put("required", buildJsonArray { add(JsonPrimitive("id")) })
        },
      ),
    )
    if (useMemory) {
      add(
        ToolSchema(
          name = "consolidate_memories",
          description = "Merge folder memories into digests (originals disabled).",
          tier = ActionTier.LIGHT_WRITE,
          isReadOnly = false,
          parametersJson = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {})
          },
        ),
      )
    }
    add(
      ToolSchema(
        name = "calculate_stats",
        description = "Compute exact math expressions, sum VND/USD currency lists, and compute count/avg/min/max/median.",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("expression", buildJsonObject {
              put("type", "string")
              put("description", "Math formula e.g. 'sum(values) * 1.1' or '(1200000 + 350000) / 2'.")
            })
            put("values", buildJsonObject {
              put("type", "array")
              put("items", buildJsonObject { put("type", "string") })
              put("description", "Numbers or currency strings like '1.250.000đ', '$49.50'.")
            })
            put("items", buildJsonObject {
              put("type", "array")
              put("items", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                  put("label", buildJsonObject { put("type", "string") })
                  put("amount", buildJsonObject { put("type", "string") })
                })
              })
            })
            put("currency", buildJsonObject { put("type", "string") })
          })
        },
      ),
    )
    add(
      ToolSchema(
        name = "ask_user",
        description = "Pause and show an interactive card with selectable option buttons so user can clarify before acting.",
        tier = ActionTier.LIGHT_WRITE,
        isReadOnly = false,
        parametersJson = buildJsonObject {
          put("type", "object")
          put("properties", buildJsonObject {
            put("question", buildJsonObject { put("type", "string") })
            put("options", buildJsonObject {
              put("type", "array")
              put("items", buildJsonObject { put("type", "string") })
              put("description", "2 to 5 short selectable option labels.")
            })
            put("allowCustom", buildJsonObject {
              put("type", "boolean")
              put("description", "Allow user to type custom text reply (default true).")
            })
          })
          put("required", buildJsonArray { add(JsonPrimitive("question")); add(JsonPrimitive("options")) })
        },
      ),
    )
  }

  suspend fun runSearchChats(
    repo: AssistantRepositoryImpl,
    accountId: String,
    conversationId: String,
    args: JsonObject,
  ): ToolExecutionResult {
    val query = args.str("query").orEmpty().trim()
    if (query.length < 2) return err("Cần ít nhất 2 ký tự để tìm hội thoại cũ.")
    val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 5).coerceIn(1, 8)
    val hits = repo.searchChats(accountId, conversationId, query, limit)
    if (hits.isEmpty()) return ToolExecutionResult("Không tìm thấy hội thoại cũ khớp '$query'.", "Không thấy hội thoại cũ")
    val body = buildString {
      appendLine("Tìm thấy ${hits.size} hội thoại cũ:")
      hits.forEachIndexed { idx, hit ->
        appendLine("${idx + 1}. \"${hit.title}\" (${formatMailTimestamp(hit.updatedAtMs)}) · conversationId=${hit.conversationId} · messageId=${hit.messageId ?: ""}")
        if (hit.excerpt.isNotBlank()) appendLine("   ${hit.excerpt}")
      }
    }.trim()
    return ToolExecutionResult(body, "Tìm thấy ${hits.size} hội thoại cũ", body, chatHistoryMatches = hits)
  }

  suspend fun runRecentChats(
    repo: AssistantRepositoryImpl,
    accountId: String,
    conversationId: String,
    args: JsonObject,
  ): ToolExecutionResult {
    val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 8).coerceIn(1, 12)
    val hits = repo.recentChats(accountId, conversationId, limit)
    if (hits.isEmpty()) return ToolExecutionResult("Chưa có hội thoại nào khác.", "Chưa có hội thoại cũ")
    val body = buildString {
      appendLine("Các hội thoại gần đây:")
      hits.forEach { hit ->
        appendLine("- \"${hit.title}\" (${formatMailTimestamp(hit.updatedAtMs)}) · conversationId=${hit.conversationId}")
      }
    }.trim()
    return ToolExecutionResult(body, "${hits.size} hội thoại gần đây", body, chatHistoryMatches = hits)
  }

  suspend fun runReadChatSnippet(
    repo: AssistantRepositoryImpl,
    accountId: String,
    args: JsonObject,
  ): ToolExecutionResult {
    val convId = args.str("conversationId").orEmpty().trim()
    if (convId.isBlank()) return err("Thiếu conversationId.")
    val msgId = args.str("messageId")
    val around = (args["around"]?.jsonPrimitive?.intOrNull ?: 1).coerceIn(0, 3)
    val res = repo.readChatSnippet(accountId, convId, msgId, around)
      ?: return err("Không tìm thấy hội thoại hoặc hội thoại không thuộc tài khoản hiện tại.")
    return ToolExecutionResult(res.second, "Đã đọc trích đoạn hội thoại", res.second, chatHistoryMatches = listOf(res.first))
  }

  suspend fun runRemember(
    repo: AssistantRepositoryImpl,
    accountId: String,
    args: JsonObject,
  ): ToolExecutionResult {
    val content = args.str("content").orEmpty().trim()
    if (content.isBlank()) return err("Nội dung ghi nhớ trống.")
    val category = args.str("category").orEmpty().ifBlank { "general" }
    val folder = args.str("folder")
    val keywords = args.str("keywords").orEmpty()
    val triggerOnly = args["trigger_only"]?.jsonPrimitive?.booleanOrNull
      ?: args["triggerOnly"]?.jsonPrimitive?.booleanOrNull ?: false
    val memoryId = args.str("memory_id") ?: args.str("memoryId")
    val previousText = args.str("previous_text") ?: args.str("previousText")
    val allowSimilar = args["allow_similar"]?.jsonPrimitive?.booleanOrNull
      ?: args["allowSimilar"]?.jsonPrimitive?.booleanOrNull ?: false

    return repo.saveMemoryFromTool(
      accountId = accountId,
      content = content,
      category = category,
      folder = folder,
      keywords = keywords,
      triggerOnly = triggerOnly,
      memoryId = memoryId,
      previousText = previousText,
      allowSimilar = allowSimilar,
    ).fold(
      onSuccess = { outcome ->
        val warning = outcome.similarWarning
        if (warning != null) {
          ToolExecutionResult(warning, "Phát hiện ghi nhớ gần giống")
        } else {
          val rec = outcome.receipt
          ToolExecutionResult(
            outputForModel = "Đã ${rec?.action ?: "saved"} ghi nhớ (id=${rec?.memoryId}): $content",
            previewForUi = if (rec?.action == "updated") "Đã cập nhật ghi nhớ" else "Đã ghi nhớ",
            memoryReceipts = listOfNotNull(rec),
          )
        }
      },
      onFailure = { err(it.message ?: "Không thể lưu ghi nhớ") },
    )
  }

  suspend fun runRecall(
    repo: AssistantRepositoryImpl,
    accountId: String,
    args: JsonObject,
  ): ToolExecutionResult {
    val memoryId = args.str("memory_id") ?: args.str("memoryId")
    val folderFilter = args.str("folder")
    val query = args.str("query").orEmpty()
    val all = repo.getMemoriesList(accountId)

    val picked = if (!memoryId.isNullOrBlank()) {
      listOfNotNull(all.firstOrNull { it.id == memoryId })
    } else {
      val scoped = if (!folderFilter.isNullOrBlank()) {
        all.filter { it.folder.equals(folderFilter, ignoreCase = true) }
      } else all
      MemoryPromptBuilder.selectForPrompt(scoped, query, maxItems = 10)
    }
    picked.forEach { repo.touchMemoryUsed(it.id) }
    val text = if (picked.isEmpty()) "Chưa có ghi nhớ phù hợp."
    else picked.joinToString("\n") { "- [id:${it.id} | ${it.folder}] ${it.content}" }
    return ToolExecutionResult(text, "Tìm thấy ${picked.size} ghi nhớ", text)
  }

  suspend fun runConsolidateMemories(repo: AssistantRepositoryImpl, accountId: String): ToolExecutionResult {
    return repo.consolidateMemories(accountId).fold(
      onSuccess = { summary ->
        if (summary.digestCount == 0) {
          ToolExecutionResult("Chưa có nhóm ghi nhớ cùng thư mục nào đủ điều kiện gộp.", "Không có nhóm cần gộp")
        } else {
          val msg = "Đã gộp ${summary.mergedCount} ghi nhớ thành ${summary.digestCount} bản tóm tắt (bản gốc vẫn được giữ ở trạng thái tắt)."
          ToolExecutionResult(msg, "Đã gộp ${summary.mergedCount} ghi nhớ")
        }
      },
      onFailure = { err("Gộp ghi nhớ thất bại: ${it.message}") },
    )
  }

  fun runTodoWrite(todoStore: TodoStore, conversationId: String, args: JsonObject): ToolExecutionResult {
    return TodoParser.parse(args).fold(
      onSuccess = { items ->
        todoStore.update(conversationId, items)
        val done = items.count { it.status == com.nexo.mailai.core.model.TodoStatus.COMPLETED }
        ToolExecutionResult(
          outputForModel = "Đã cập nhật danh sách công việc ($done/${items.size} hoàn thành).",
          previewForUi = "Tiến độ: $done/${items.size} bước",
          todoUpdated = true,
        )
      },
      onFailure = { err(it.message ?: "Không đọc được danh sách công việc") },
    )
  }

  suspend fun runReminderSet(
    repo: AssistantRepositoryImpl,
    scheduler: ReminderScheduler,
    accountId: String,
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val text = args.str("text").orEmpty().trim().take(240)
    if (text.isEmpty()) return err("Thiếu nội dung lời nhắc (text).")
    val repeat = when (args.str("repeat")?.lowercase(Locale.ROOT) ?: "none") {
      "none", "once" -> ReminderRepeat.NONE
      "daily", "every day" -> ReminderRepeat.DAILY
      "weekly", "every week" -> ReminderRepeat.WEEKLY
      else -> return err("repeat phải là none, daily hoặc weekly.")
    }
    val triggerMs = ReminderTime.resolveTriggerAtMs(
      inMinutes = args["in_minutes"]?.jsonPrimitive?.intOrNull,
      timeStr = args.str("time"),
      dayStr = args.str("day"),
      repeat = repeat,
    ).getOrElse { return err(it.message ?: "Thời gian nhắc không hợp lệ.") }
    val timeLabel = ReminderTime.describe(triggerMs, repeat)

    if (!approved) {
      val conflicts = MailSafetyGuards.findConflictingReminders(triggerMs, repo.getActiveReminders(accountId))
      val conflictNote = MailSafetyGuards.formatConflictNote(conflicts).let {
        if (it.isNotBlank()) "\n⚠ $it" else ""
      }
      val permNote = if (!scheduler.hasNotificationPermission()) {
        "\n(Lưu ý: cần cấp quyền thông báo để nhận lời nhắc đúng giờ.)"
      } else ""
      return ToolExecutionResult(
        outputForModel = if (conflicts.isNotEmpty()) {
          "Chưa lưu lời nhắc (phát hiện trùng giờ: ${MailSafetyGuards.formatConflictNote(conflicts)}). Đang chờ người dùng xác nhận trên thẻ phê duyệt."
        } else {
          "Chưa lưu lời nhắc. Đang chờ người dùng xác nhận trên thẻ phê duyệt."
        },
        previewForUi = if (conflicts.isNotEmpty()) "Chờ duyệt (trùng giờ)" else "Chờ duyệt nhắc lúc $timeLabel",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.SENSITIVE,
          title = "Xác nhận đặt lời nhắc",
          summary = "Thời gian: $timeLabel\nNội dung: $text$conflictNote$permNote",
          payloadJson = call.argumentsJson,
          affectedCount = 1,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }

    val now = System.currentTimeMillis()
    val item = ReminderItem(
      id = safeId("rem_$now"),
      accountId = accountId,
      conversationId = conversationId,
      text = text,
      triggerAtMs = triggerMs,
      repeat = repeat,
      isCancelled = false,
      createdAtMs = now,
    )
    repo.saveReminder(item)
    scheduler.schedule(item)
    val permWarn = if (!scheduler.hasNotificationPermission()) {
      " (Cảnh báo: ứng dụng chưa được cấp quyền thông báo trên máy.)"
    } else ""
    return ToolExecutionResult(
      outputForModel = "Đã đặt lời nhắc (id=${item.id}) lúc $timeLabel: \"$text\".$permWarn",
      previewForUi = "Đã đặt nhắc lúc $timeLabel",
    )
  }

  suspend fun runReminderList(repo: AssistantRepositoryImpl, accountId: String): ToolExecutionResult {
    val nowStr = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy"))
    val items = repo.getActiveReminders(accountId)
    val body = if (items.isEmpty()) {
      "Hiện tại là $nowStr. Không có lời nhắc nào đang bật."
    } else {
      buildString {
        appendLine("Hiện tại là $nowStr. Các lời nhắc đang hoạt động:")
        items.forEach { r ->
          appendLine("- id=${r.id} | ${ReminderTime.describe(r.triggerAtMs, r.repeat)} | \"${r.text}\"")
        }
      }.trim()
    }
    return ToolExecutionResult(body, "Có ${items.size} lời nhắc", body)
  }

  suspend fun runReminderCancel(
    repo: AssistantRepositoryImpl,
    scheduler: ReminderScheduler,
    accountId: String,
    args: JsonObject,
  ): ToolExecutionResult {
    val id = args.str("id").orEmpty().trim()
    if (id.isEmpty()) return err("Thiếu id lời nhắc.")
    val removed = repo.cancelReminder(accountId, id)
      ?: return err("Không tìm thấy lời nhắc id='$id'.")
    scheduler.cancel(id)
    return ToolExecutionResult("Đã hủy lời nhắc \"${removed.text}\".", "Đã hủy lời nhắc")
  }

  fun runAskUser(
    conversationId: String,
    call: LlmToolCall,
    args: JsonObject,
    approved: Boolean,
  ): ToolExecutionResult {
    val question = args.str("question").orEmpty().trim().take(180)
    val options = runCatching {
      args["options"]?.jsonArray?.mapNotNull {
        it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() }
      }
    }.getOrNull().orEmpty().distinct().take(6)
    val allowCustom = args["allowCustom"]?.jsonPrimitive?.booleanOrNull ?: true
    if (question.isEmpty()) return err("Thiếu nội dung câu hỏi (question).")

    if (!approved) {
      if (options.isEmpty() && !allowCustom) return err("Cần ít nhất một lựa chọn cho ask_user.")
      val normalizedPayload = buildJsonObject {
        put("question", JsonPrimitive(question))
        put("options", buildJsonArray { options.forEach { add(JsonPrimitive(it)) } })
        put("allowCustom", JsonPrimitive(allowCustom))
      }.toString()
      val summaryText = if (options.isNotEmpty()) options.joinToString(" • ") else "Nhập câu trả lời"
      return ToolExecutionResult(
        outputForModel = "Đang chờ người dùng chọn câu trả lời ở thẻ bên dưới.",
        previewForUi = "Đang hỏi: ${question.take(48)}",
        pendingAction = PendingAction(
          id = safeId("pa_${call.id}"),
          conversationId = conversationId,
          toolCallId = call.id,
          toolName = call.name,
          tier = ActionTier.LIGHT_WRITE,
          title = question,
          summary = summaryText,
          payloadJson = normalizedPayload,
          affectedCount = 1,
          createdAtMs = System.currentTimeMillis(),
        ),
      )
    }

    val selected = args.str("selected")?.trim()
      ?.takeIf { it.isNotEmpty() }
      ?: args.str("answer")?.trim()?.takeIf { it.isNotEmpty() }
      ?: options.firstOrNull()
      ?: return err("Chưa nhận được lựa chọn của người dùng.")

    return ToolExecutionResult(
      outputForModel = "Người dùng đã trả lời cho \"$question\": \"$selected\". Hãy dựa vào lựa chọn này để tiếp tục.",
      previewForUi = "Đã chọn: ${selected.take(60)}",
      fullOutput = "Câu hỏi: $question\nLựa chọn: $selected",
    )
  }

  private fun err(msg: String) = ToolExecutionResult(msg, msg, isError = true)

  private fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }
}
