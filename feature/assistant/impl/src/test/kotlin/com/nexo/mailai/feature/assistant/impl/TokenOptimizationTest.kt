package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.AiMemoryItem
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenOptimizationTest {

  private fun dummySchema(name: String, desc: String = "desc $name") = ToolSchema(
    name = name,
    description = desc,
    tier = ActionTier.READ_ONLY,
    parametersJson = buildJsonObject { put("type", "object") },
  )

  private fun sampleAllTools(): List<ToolSchema> = listOf(
    "search_emails",
    "get_inbox_summary",
    "read_thread",
    "web_search",
    "web_fetch",
    "tool_search",
    "create_draft",
    "send_email",
    "template_list",
    "rule_suggest",
    "remember",
    "reminder_set",
  ).map { dummySchema(it) }

  @Test
  fun deferredToolsSplitPreservesCoreAndAppendsLoadedToolsInOrder() {
    val all = sampleAllTools()
    val turn1 = DeferredTools.split(all, hasGmailAccount = true, loadedInOrder = emptyList())
    assertEquals(DeferredTools.GMAIL_CORE, turn1.attached.map { it.name }.toSet())
    assertEquals(6, turn1.deferred.size)

    // Append-only ordering keeps cache prefix stable
    val turn2 = DeferredTools.split(
      allTools = all,
      hasGmailAccount = true,
      loadedInOrder = listOf("template_list", "create_draft", "search_emails", "template_list"),
    )
    assertEquals(
      listOf(
        "search_emails",
        "get_inbox_summary",
        "read_thread",
        "web_search",
        "web_fetch",
        "tool_search",
        "template_list",
        "create_draft",
      ),
      turn2.attached.map { it.name },
    )
    assertFalse(turn2.deferred.any { it.name == "create_draft" || it.name == "template_list" })

    val guest = DeferredTools.split(all, hasGmailAccount = false, loadedInOrder = emptyList())
    assertEquals(DeferredTools.GUEST_CORE, guest.attached.map { it.name }.toSet())
  }

  @Test
  fun deferredToolsSkipsDeferringWhenTooFewOrDisabled() {
    val tiny = listOf(
      dummySchema("web_search"),
      dummySchema("web_fetch"),
      dummySchema("tool_search"),
      dummySchema("remember"),
      dummySchema("recall"),
    )
    // Only 2 non-core in guest mode (< MIN_DEFERRED = 3) -> attach all
    val splitSmall = DeferredTools.split(tiny, hasGmailAccount = false, loadedInOrder = emptyList())
    assertEquals(tiny.size, splitSmall.attached.size)
    assertTrue(splitSmall.deferred.isEmpty())

    val fullDisabled = DeferredTools.split(
      allTools = sampleAllTools(),
      hasGmailAccount = true,
      loadedInOrder = emptyList(),
      deferEnabled = false,
    )
    assertEquals(sampleAllTools().size, fullDisabled.attached.size)
    assertTrue(fullDisabled.deferred.isEmpty())
  }

  @Test
  fun deferredToolsReplaysLoadedNamesFromHistoryAndIndexLinesStayCompact() {
    val history = listOf(
      LlmMessage(LlmRole.USER, "Soạn giúp tôi"),
      LlmMessage(
        role = LlmRole.ASSISTANT,
        toolCalls = listOf(LlmToolCall("c1", "tool_search", """{"query":"select:create_draft,template_list"}""")),
      ),
      LlmMessage(
        role = LlmRole.TOOL,
        toolResult = LlmToolResult(
          callId = "c1",
          toolName = "tool_search",
          output = "Loaded tools: create_draft, template_list. Full schemas are now available for the next step.",
        ),
      ),
      LlmMessage(
        role = LlmRole.ASSISTANT,
        toolCalls = listOf(LlmToolCall("c2", "send_email", "{}")),
      ),
    )
    assertEquals(listOf("create_draft", "template_list", "send_email"), DeferredTools.loadedFromHistory(history))

    val index = DeferredTools.index(sampleAllTools())
    index.lines().drop(1).forEach { line ->
      assertTrue("Summary line too long: $line", line.length <= DeferredTools.MAX_SUMMARY_CHARS + 32)
    }
  }

  @Test
  fun toolSearchSupportsExactSelectAndKeywordMatching() {
    val catalog = listOf(
      dummySchema("create_draft", "Create Gmail draft"),
      dummySchema("send_email", "Send email"),
      dummySchema("unsubscribe_candidates", "Find newsletter senders with List-Unsubscribe"),
    )

    val exact = ToolSearchTool.execute(
      availableTools = catalog,
      args = buildJsonObject { put("query", "select:create_draft,send_email") },
    )
    assertFalse(exact.isError)
    assertTrue(exact.outputForModel.startsWith("Loaded tools: create_draft, send_email"))

    val kw = ToolSearchTool.execute(
      availableTools = catalog,
      args = buildJsonObject { put("query", "newsletter unsubscribe") },
    )
    assertFalse(kw.isError)
    assertTrue(kw.outputForModel.contains("unsubscribe_candidates"))

    val missing = ToolSearchTool.execute(
      availableTools = catalog,
      args = buildJsonObject { put("query", "select:nonexistent_tool") },
    )
    assertTrue(missing.isError)
  }

  @Test
  fun contextOverflowDetectsLengthErrorsExcludesRateLimitsAndCalibratesScale() {
    // Must ignore HTTP 429 / quota errors
    assertNull(ContextOverflow.detect("HTTP 429 Too Many Requests: tokens per min limit exceeded"))
    assertNull(ContextOverflow.detect("rate_limit_exceeded: quota exceeded"))
    assertNull(ContextOverflow.detect("RESOURCE_EXHAUSTED 429"))

    val openAi = ContextOverflow.detect(
      "This model's maximum context length is 32768 tokens. However, your messages resulted in 41200 tokens.",
    )
    assertNotNull(openAi)
    assertEquals(32768, openAi!!.reportedLimit)
    assertEquals(41200, openAi.reportedTokens)

    // Calibrates Vietnamese/JSON estimate scale bounded by 4.0x
    val calibrated = ContextOverflow.calibrateScale(estimatedTokens = 20_000, reportedTokens = 41_200)
    assertTrue(calibrated > 2.0 && calibrated <= 4.0)
    assertEquals(4.0, ContextOverflow.calibrateScale(5_000, 40_000), 0.001)
    assertEquals(32_000, ContextOverflow.effectiveLimit(reportedLimit = 1024, configuredAutoCompact = 0))
    assertEquals(64_000, ContextOverflow.effectiveLimit(reportedLimit = 32_768, configuredAutoCompact = 64_000))
  }

  @Test
  fun contextBreakdownPartitionsSlicesAndEmitsActionableHints() {
    val staticPrompt = """
      You are MailAI.

      ## User Instructions (below Security)
      About: Software engineer

      ## Memory
      - [m1|work] Prefer short replies
    """.trimIndent()
    val hugeToolOut = "A".repeat(8_000)
    val messages = listOf(
      LlmMessage(LlmRole.USER, "Check my inbox"),
      LlmMessage(LlmRole.TOOL, toolResult = LlmToolResult("call_1", "read_thread", hugeToolOut)),
    )
    val breakdown = ContextBreakdown.ofLlmRequest(
      staticPrompt = staticPrompt,
      attachedTools = listOf(dummySchema("search_emails")),
      deferredTools = listOf(dummySchema("create_draft"), dummySchema("send_email")),
      messages = messages,
      contextLimitTokens = 2_500,
    )
    assertTrue(breakdown.slices.any { it.id == "tools" && it.labelVi.contains("1 gắn + 2 hoãn") })
    assertEquals("read_thread", breakdown.largestResults.first().toolName)
    assertTrue(breakdown.hints.any { it.contains("80%") })
    assertTrue(breakdown.hints.any { it.contains("read_thread") })
  }

  @Test
  fun memoryBudgetScalesWithContextWindowAndMatchedIdsSkipFiller() {
    assertEquals(1_200, MemoryPromptBuilder.budgetFor(8_192))
    assertEquals(2_200, MemoryPromptBuilder.budgetFor(24_000))
    assertEquals(3_000, MemoryPromptBuilder.budgetFor(48_000))
    assertEquals(4_000, MemoryPromptBuilder.budgetFor(128_000))

    val items = (1..10).map { i ->
      AiMemoryItem(
        id = "m$i",
        accountId = "a1",
        content = "Ghi chú công việc số $i " + "X".repeat(220),
        folder = "work",
        keywords = if (i == 1) "báo giá, khách hàng" else "chung",
      )
    }
    val selection = MemoryPromptBuilder.selectWithOverflow(items, query = "gửi báo giá", maxChars = 600)
    assertTrue(selection.picked.size < items.size)
    assertTrue(selection.overflowCount > 0)

    val matched = MemoryPromptBuilder.matchedIdsForQuery(items, query = "tôi cần gửi báo giá")
    assertEquals(listOf("m1"), matched)
  }

  @Test
  fun compactorSplitPointAvoidsBreakingUtf16SurrogatePairs() {
    // Surrogate emoji at the middle boundary should not be cut between high and low surrogates
    val text = "AB\uD83D\uDE00CD"
    val split = LlmHistoryCompactor.splitPoint(text)
    assertFalse(split > 0 && text[split - 1].isHighSurrogate() && text[split].isLowSurrogate())

    val big = ChatMessage(
      id = "m1",
      conversationId = "c1",
      role = MessageRole.USER,
      content = "Xin chào \uD83D\uDE80".repeat(20),
      createdAtMs = 1L,
    )
    val chunks = LlmHistoryCompactor.transcriptChunks(listOf(big), previousSummary = null, limit = 80).toList()
    assertTrue(chunks.size >= 2)
    chunks.forEach { chunk ->
      assertFalse(chunk.last().isHighSurrogate())
    }
  }
}
