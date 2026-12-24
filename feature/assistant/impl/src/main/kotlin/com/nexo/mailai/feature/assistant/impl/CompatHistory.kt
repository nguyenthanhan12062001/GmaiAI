package com.nexo.mailai.feature.assistant.impl

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Normalizes only the outbound LLM request view of interrupted or malformed tool exchanges,
 * leaving persisted Room messages untouched.
 */
internal object CompatHistory {
  private val json = Json { ignoreUnknownKeys = true }

  fun normalize(messages: List<LlmMessage>): List<LlmMessage> {
    val out = ArrayList<LlmMessage>(messages.size)
    val seenIds = HashSet<String>()
    var i = 0
    while (i < messages.size) {
      val msg = messages[i++]
      if (msg.role == LlmRole.ASSISTANT && msg.toolCalls.isNotEmpty()) {
        val results = mutableListOf<LlmMessage>()
        while (i < messages.size && messages[i].role == LlmRole.TOOL) {
          results += messages[i++]
        }
        val ids = msg.toolCalls.map { it.id }
        val resultIds = results.mapNotNull { it.toolResult?.callId }.toSet()
        val valid = ids.all { it.isNotBlank() && it !in seenIds } &&
          ids.distinct().size == ids.size &&
          msg.toolCalls.all {
            it.name.isNotBlank() && runCatching { json.parseToJsonElement(it.argumentsJson) is JsonObject }.getOrDefault(false)
          } &&
          results.size == ids.size &&
          resultIds == ids.toSet()
        seenIds += ids
        if (valid) {
          out += msg
          out += results
        } else {
          val summary = buildString {
            if (msg.text.isNotBlank()) appendLine(msg.text.trimEnd())
            appendLine("[Earlier tool activity; recorded outcomes only, do not repeat automatically]")
            msg.toolCalls.forEach { call ->
              append(call.name).append(": ").append(call.argumentsJson).append('\n')
            }
            results.forEach { r ->
              val tr = r.toolResult
              if (tr != null) append(tr.toolName).append(": ").append(tr.output.take(1_200)).append('\n')
            }
            if (results.size < ids.size) {
              append("Some tool outcomes were interrupted; inspect current state before acting.\n")
            }
          }.trimEnd()
          out += msg.copy(
            text = summary,
            toolCalls = emptyList(),
            providerParts = emptyList(),
            sourceProvider = null,
            sourceModelId = null,
          )
        }
      } else if (msg.role == LlmRole.TOOL) {
        val tr = msg.toolResult
        val text = if (tr != null) {
          "[Recorded ${tr.toolName} result from earlier activity]\n${tr.output.take(1_500)}"
        } else {
          msg.text
        }
        out += LlmMessage(role = LlmRole.USER, text = text)
      } else {
        out += msg
      }
    }
    return out
  }
}
