package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.TodoItem
import com.nexo.mailai.core.model.TodoStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Holds the live checklist for the active AI turn, scoped strictly by conversation owner
 * so switching chats never leaks another conversation's pill.
 */
@Singleton
class TodoStore @Inject constructor() {
  private val _todos = MutableStateFlow<List<TodoItem>>(emptyList())
  val todos: StateFlow<List<TodoItem>> = _todos.asStateFlow()

  private val _owner = MutableStateFlow<String?>(null)
  val owner: StateFlow<String?> = _owner.asStateFlow()

  fun beginRun(conversationId: String) {
    _owner.value = conversationId
    _todos.value = emptyList()
  }

  fun update(conversationId: String, items: List<TodoItem>) {
    val currentOwner = _owner.value
    if (currentOwner != null && currentOwner != conversationId) return
    _owner.value = conversationId
    _todos.value = items
  }

  fun clearIfOwner(conversationId: String) {
    if (_owner.value == conversationId) {
      _todos.value = emptyList()
      _owner.value = null
    }
  }
}

object TodoParser {
  private const val MAX_ITEMS = 20
  private const val MAX_CONTENT_CHARS = 180

  private val lenientJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
  }

  private val lenientPairRegex = Regex(
    """(?is)["']?content["']?\s*:\s*["']([^"'\n\r]+)["'][^}]*?["']?status["']?\s*:\s*["']([^"'\n\r]+)["']""",
  )
  private val reversePairRegex = Regex(
    """(?is)["']?status["']?\s*:\s*["']([^"'\n\r]+)["'][^}]*?["']?content["']?\s*:\s*["']([^"'\n\r]+)["']""",
  )

  fun parse(args: JsonObject): Result<List<TodoItem>> {
    val rawElement: JsonElement = args["todos"]
      ?: return Result.failure(IllegalArgumentException("Thiếu tham số 'todos'."))

    val parsed = when (rawElement) {
      is JsonArray -> parseArray(rawElement)
      is JsonPrimitive -> parseFromString(rawElement.contentOrNull.orEmpty())
      else -> emptyList()
    }

    if (parsed.isEmpty()) {
      return Result.failure(IllegalArgumentException("Không đọc được danh sách công việc hợp lệ từ 'todos'."))
    }
    return Result.success(normalize(parsed))
  }

  private fun parseFromString(raw: String): List<TodoItem> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return emptyList()
    if (trimmed == "[]") return emptyList()
    val jsonAttempt = runCatching {
      val el = lenientJson.parseToJsonElement(trimmed)
      if (el is JsonArray) parseArray(el) else emptyList()
    }.getOrNull()
    if (!jsonAttempt.isNullOrEmpty()) return jsonAttempt

    // Lenient regex fallback for malformed arrays (e.g., missing comma between objects).
    val items = mutableListOf<TodoItem>()
    lenientPairRegex.findAll(trimmed).forEach { m ->
      val content = m.groupValues[1].trim()
      val status = mapStatus(m.groupValues[2])
      if (content.isNotEmpty()) items += TodoItem(content, status)
    }
    if (items.isNotEmpty()) return items

    reversePairRegex.findAll(trimmed).forEach { m ->
      val status = mapStatus(m.groupValues[1])
      val content = m.groupValues[2].trim()
      if (content.isNotEmpty()) items += TodoItem(content, status)
    }
    return items
  }

  private fun parseArray(array: JsonArray): List<TodoItem> = array.mapNotNull { elem ->
    when (elem) {
      is JsonObject -> {
        val content = elem["content"]?.jsonPrimitive?.contentOrNull?.trim()
          ?: elem["title"]?.jsonPrimitive?.contentOrNull?.trim()
          ?: elem["task"]?.jsonPrimitive?.contentOrNull?.trim()
          ?: return@mapNotNull null
        if (content.isEmpty()) return@mapNotNull null
        val statusRaw = elem["status"]?.jsonPrimitive?.contentOrNull
          ?: elem["state"]?.jsonPrimitive?.contentOrNull
          ?: "pending"
        TodoItem(content = content, status = mapStatus(statusRaw))
      }
      is JsonPrimitive -> {
        val content = elem.contentOrNull?.trim().orEmpty()
        if (content.isEmpty()) null else TodoItem(content = content, status = TodoStatus.PENDING)
      }
      else -> null
    }
  }

  fun mapStatus(raw: String?): TodoStatus {
    return when (raw?.trim()?.lowercase(Locale.ROOT)) {
      "completed", "complete", "done", "finished" -> TodoStatus.COMPLETED
      "in_progress", "in-progress", "in progress", "active", "started", "working", "doing", "running" ->
        TodoStatus.IN_PROGRESS
      "pending", "waiting", "todo", "open", "" -> TodoStatus.PENDING
      else -> TodoStatus.PENDING
    }
  }

  private fun normalize(items: List<TodoItem>): List<TodoItem> {
    var seenActive = false
    return items
      .map { it.copy(content = it.content.replace("\n", " ").trim().take(MAX_CONTENT_CHARS)) }
      .filter { it.content.isNotEmpty() }
      .take(MAX_ITEMS)
      .map { item ->
        if (item.status == TodoStatus.IN_PROGRESS) {
          if (seenActive) item.copy(status = TodoStatus.PENDING)
          else {
            seenActive = true
            item
          }
        } else {
          item
        }
      }
  }
}

object TodoPrompt {
  const val NUDGE_AFTER_ROUNDS = 3

  fun format(todos: List<TodoItem>, roundsWithoutUpdate: Int): String {
    if (todos.isEmpty()) return ""
    val hasRemaining = todos.any { it.status != TodoStatus.COMPLETED }
    return buildString {
      appendLine("## Active Task Checklist")
      todos.forEachIndexed { idx, item ->
        val mark = when (item.status) {
          TodoStatus.COMPLETED -> "[x]"
          TodoStatus.IN_PROGRESS -> "[>]"
          TodoStatus.PENDING -> "[ ]"
        }
        appendLine("${idx + 1}. $mark ${item.content}")
      }
      if (hasRemaining && roundsWithoutUpdate >= NUDGE_AFTER_ROUNDS) {
        appendLine("Reminder: You have not updated `todo_write` for $roundsWithoutUpdate tool rounds. Call `todo_write` now to mark completed/active items accurately before wrapping up.")
      }
    }.trim()
  }
}
