package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole

data class ContextSlice(
  val id: String,
  val labelVi: String,
  val tokens: Int,
)

data class LargestToolResult(
  val callId: String,
  val toolName: String,
  val tokens: Int,
)

/**
 * Splits estimated request/session tokens into transparent categories (Prompt, Tools, Memory,
 * Instructions, Messages) plus top bulky tool outputs and actionable optimization hints.
 */
data class ContextBreakdown(
  val totalTokens: Int,
  val contextLimitTokens: Int,
  val slices: List<ContextSlice>,
  val largestResults: List<LargestToolResult> = emptyList(),
  val hints: List<String> = emptyList(),
) {
  companion object {
    fun estimateFromSession(
      messages: List<ChatMessage>,
      contextLimitTokens: Int = 32_000,
    ): ContextBreakdown {
      var userTokens = 0
      var assistantTokens = 0
      var toolTokens = 0
      val stepOutputs = mutableListOf<LargestToolResult>()
      messages.forEach { msg ->
        when (msg.role) {
          MessageRole.USER, MessageRole.SYSTEM -> userTokens += HistoryCompactor.estimateTokens(msg.content) + 6
          MessageRole.ASSISTANT -> {
            assistantTokens += HistoryCompactor.estimateTokens(msg.content) + 6
            msg.steps.forEach { step ->
              val t = HistoryCompactor.estimateTokens(step.outputPreview)
              toolTokens += t / 2
              if (t >= 300) {
                stepOutputs += LargestToolResult(step.id, step.toolName, t)
              }
            }
          }
        }
      }
      val baseOverhead = 550 // Estimated static prompt + core tool schemas baseline
      val slices = listOfNotNull(
        ContextSlice("core_prompt", "Hệ thống & Tools nền", baseOverhead),
        ContextSlice("user_msgs", "Tin nhắn người dùng", userTokens).takeIf { it.tokens > 0 },
        ContextSlice("assistant_msgs", "Phản hồi trợ lý", assistantTokens).takeIf { it.tokens > 0 },
        ContextSlice("tool_steps", "Kết quả tool (tóm tắt)", toolTokens).takeIf { it.tokens > 0 },
      )
      val total = slices.sumOf { it.tokens }
      val largest = stepOutputs.sortedByDescending { it.tokens }.take(3)
      val hints = buildHints(
        totalTokens = total,
        contextLimitTokens = contextLimitTokens,
        toolResultTokens = toolTokens,
        memoryTokens = 0,
        largest = largest,
      )
      return ContextBreakdown(
        totalTokens = total,
        contextLimitTokens = contextLimitTokens,
        slices = slices,
        largestResults = largest,
        hints = hints,
      )
    }

    fun ofLlmRequest(
      staticPrompt: String,
      attachedTools: List<ToolSchema>,
      deferredTools: List<ToolSchema>,
      messages: List<LlmMessage>,
      contextLimitTokens: Int = 32_000,
    ): ContextBreakdown {
      // Partition staticPrompt back into Core Prompt, Memory, and Custom Instructions
      val memorySection = extractSection(staticPrompt, "## Memory")
      val instructionsSection = extractSection(staticPrompt, "## User Instructions")
      val memoryTokens = HistoryCompactor.estimateTokens(memorySection)
      val instructionsTokens = HistoryCompactor.estimateTokens(instructionsSection)
      val corePromptTokens = (HistoryCompactor.estimateTokens(staticPrompt) - memoryTokens - instructionsTokens)
        .coerceAtLeast(0)

      val toolSchemaTokens = attachedTools.sumOf { tool ->
        HistoryCompactor.estimateTokens(tool.name) +
          HistoryCompactor.estimateTokens(tool.description) +
          HistoryCompactor.estimateTokens(tool.parametersJson.toString()) +
          16
      }

      var userTokens = 0
      var assistantTokens = 0
      var toolCallTokens = 0
      var toolResultTokens = 0
      val largeTools = mutableListOf<LargestToolResult>()

      messages.forEach { msg ->
        when (msg.role) {
          LlmRole.USER -> userTokens += HistoryCompactor.estimateTokens(msg.text) + 6
          LlmRole.SYSTEM -> userTokens += HistoryCompactor.estimateTokens(msg.text) + 6
          LlmRole.ASSISTANT -> {
            assistantTokens += HistoryCompactor.estimateTokens(msg.text) + 6
            msg.toolCalls.forEach { tc ->
              toolCallTokens += HistoryCompactor.estimateTokens(tc.name) +
                HistoryCompactor.estimateTokens(tc.argumentsJson) + 10
            }
          }
          LlmRole.TOOL -> {
            val tr = msg.toolResult
            if (tr != null) {
              val t = HistoryCompactor.estimateTokens(tr.output) + 8
              toolResultTokens += t
              if (t >= 250) {
                largeTools += LargestToolResult(tr.callId, tr.toolName, t)
              }
            }
          }
        }
      }

      val toolsLabel = if (deferredTools.isNotEmpty()) {
        "Tools (${attachedTools.size} gắn + ${deferredTools.size} hoãn)"
      } else {
        "Tools (${attachedTools.size} gắn)"
      }
      val msgTotal = userTokens + assistantTokens + toolCallTokens + toolResultTokens

      val slices = listOfNotNull(
        ContextSlice("core_prompt", "Core Prompt", corePromptTokens).takeIf { it.tokens > 0 },
        ContextSlice("tools", toolsLabel, toolSchemaTokens).takeIf { it.tokens > 0 },
        ContextSlice("memory", "Memory", memoryTokens).takeIf { it.tokens > 0 },
        ContextSlice("instructions", "Custom Instructions", instructionsTokens).takeIf { it.tokens > 0 },
        ContextSlice("messages", "Hội thoại & Tool results", msgTotal).takeIf { it.tokens > 0 },
      )
      val total = slices.sumOf { it.tokens }
      val largest = largeTools.sortedByDescending { it.tokens }.take(3)
      val hints = buildHints(
        totalTokens = total,
        contextLimitTokens = contextLimitTokens,
        toolResultTokens = toolResultTokens,
        memoryTokens = memoryTokens,
        largest = largest,
      )
      return ContextBreakdown(
        totalTokens = total,
        contextLimitTokens = contextLimitTokens,
        slices = slices,
        largestResults = largest,
        hints = hints,
      )
    }

    internal fun buildHints(
      totalTokens: Int,
      contextLimitTokens: Int,
      toolResultTokens: Int,
      memoryTokens: Int,
      largest: List<LargestToolResult>,
    ): List<String> {
      val hints = mutableListOf<String>()
      val safeTotal = totalTokens.coerceAtLeast(1)
      if (contextLimitTokens > 0 && totalTokens >= (contextLimitTokens * 0.80).toInt()) {
        hints += "Ngữ cảnh đã đạt >=80% giới hạn — nên bấm \"Nén lịch sử ngay\"."
      }
      if (toolResultTokens >= 1_500 && toolResultTokens * 100 / safeTotal >= 30) {
        val topName = largest.firstOrNull()?.toolName ?: "tool"
        hints += "Kết quả tool ($topName) chiếm >=30% ngữ cảnh (~$toolResultTokens tok)."
      }
      if (memoryTokens >= 1_500) {
        hints += "Memory đang dùng ~$memoryTokens tok — có thể gộp hoặc tắt bớt trong Cài đặt."
      }
      return hints
    }

    private fun extractSection(prompt: String, headingPrefix: String): String {
      val idx = prompt.indexOf(headingPrefix)
      if (idx < 0) return ""
      val rest = prompt.substring(idx)
      val nextHeading = rest.indexOf("\n## ", startIndex = headingPrefix.length)
      return if (nextHeading > 0) rest.substring(0, nextHeading) else rest
    }
  }
}
