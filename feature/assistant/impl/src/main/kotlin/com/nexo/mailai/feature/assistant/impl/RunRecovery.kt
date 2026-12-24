package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.AgentStep
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.StepStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Recovery helpers for interrupted multi-step runs:
 * - Closes orphan tool calls so providers never receive dangling open calls.
 * - Tracks prior succeeded mutating calls via [RecoveryLedger] so resuming never duplicates
 *   writes like creating drafts, updating flags, sending emails, trashing threads, or setting reminders.
 */
object RunRecovery {
  val MUTATING_TOOLS = setOf(
    "create_draft",
    "set_thread_flags",
    "send_email",
    "send_draft",
    "trash_threads",
    "reminder_set",
    "reminder_cancel",
  )

  private val canonicalJson = Json { ignoreUnknownKeys = true }

  fun canonicalArgs(rawArgsJson: String): String {
    val parsed = runCatching { canonicalJson.parseToJsonElement(rawArgsJson) }.getOrNull()
      ?: return rawArgsJson.trim()
    return canonicalizeElement(parsed).toString()
  }

  private fun canonicalizeElement(element: JsonElement): JsonElement = when (element) {
    is JsonObject -> JsonObject(
      element.entries
        .sortedBy { it.key }
        .associate { (k, v) -> k to canonicalizeElement(v) },
    )
    is JsonArray -> JsonArray(element.map { canonicalizeElement(it) })
    else -> element
  }

  fun closeOrphanSteps(steps: List<AgentStep>): List<AgentStep> = steps.map { step ->
    if (step.status == StepStatus.RUNNING) {
      step.copy(
        status = StepStatus.TERMINATED,
        outputPreview = step.outputPreview.ifBlank { "Interrupted: outcome unknown." },
        endedAtMs = step.endedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
      )
    } else {
      step
    }
  }
}

class RecoveryLedger private constructor(
  private val completedMutations: Map<String, String>,
) {
  fun findCompleted(toolName: String, rawArgsJson: String): String? {
    if (toolName !in RunRecovery.MUTATING_TOOLS) return null
    val key = fingerprint(toolName, rawArgsJson)
    return completedMutations[key]
  }

  companion object {
    val EMPTY = RecoveryLedger(emptyMap())

    fun fingerprint(toolName: String, rawArgsJson: String): String =
      "$toolName::${RunRecovery.canonicalArgs(rawArgsJson)}"

    /**
     * Collects succeeded mutating steps produced after the most recent user prompt
     * so resuming an interrupted turn returns the prior result without repeating side effects.
     */
    fun fromConversationHistory(messages: List<ChatMessage>): RecoveryLedger {
      val lastUserIdx = messages.indexOfLast { it.role == MessageRole.USER }
      val tail = if (lastUserIdx >= 0) messages.drop(lastUserIdx + 1) else messages
      val map = linkedMapOf<String, String>()
      tail.forEach { msg ->
        msg.steps
          .filter { it.status == StepStatus.SUCCESS && it.toolName in RunRecovery.MUTATING_TOOLS }
          .forEach { step ->
            val key = fingerprint(step.toolName, step.inputJson)
            val summary = step.outputPreview.ifBlank { "Đã hoàn tất ở lần chạy trước (${step.title})." }
            map[key] = summary
          }
      }
      return RecoveryLedger(map)
    }
  }
}
