package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.ActionTier
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.UsageEventRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptCacheTest {

  private val json = Json { ignoreUnknownKeys = true }

  @Test
  fun staticSystemPromptRemainsByteIdenticalAcrossVolatileChangesAndOmitsToolListByDefault() {
    val tool = ToolSchema(
      name = "search_threads",
      description = "Search Gmail threads",
      tier = ActionTier.READ_ONLY,
      parametersJson = buildJsonObject {},
    )
    val staticA = HarnessEnvironmentPrompt.buildStaticSystemPrompt(
      modelIdentity = "Kilo / nvidia/nemotron",
      activeAccountEmail = "user@example.com",
      persona = AiPersona.DEFAULT,
      tools = listOf(tool),
      memories = emptyList(),
      useMemory = true,
      searchDepth = SearchDepth.STANDARD,
      includeToolList = false,
    )
    val staticB = HarnessEnvironmentPrompt.buildStaticSystemPrompt(
      modelIdentity = "Kilo / nvidia/nemotron",
      activeAccountEmail = "user@example.com",
      persona = AiPersona.DEFAULT,
      tools = listOf(tool),
      memories = emptyList(),
      useMemory = true,
      searchDepth = SearchDepth.STANDARD,
      includeToolList = false,
    )
    assertEquals(staticA, staticB)
    assertFalse(staticA.contains("## Available Tools"))
    assertFalse(staticA.contains("Current date & time:"))

    val withToolList = HarnessEnvironmentPrompt.buildStaticSystemPrompt(
      modelIdentity = "Kilo / nvidia/nemotron",
      activeAccountEmail = "user@example.com",
      persona = AiPersona.DEFAULT,
      tools = listOf(tool),
      memories = emptyList(),
      useMemory = true,
      includeToolList = true,
    )
    assertTrue(withToolList.contains("## Available Tools"))
    assertTrue(withToolList.contains("search_threads"))

    val dyn1 = HarnessEnvironmentPrompt.buildDynamicContextBlock(
      currentDateIso = "2026-12-24 07:00 ICT",
      compactSummary = "Summary A",
      todoSection = "Todo 1",
      routingHintSection = "Hint 1",
    )
    val dyn2 = HarnessEnvironmentPrompt.buildDynamicContextBlock(
      currentDateIso = "2026-12-24 07:05 ICT",
      compactSummary = "Summary B",
      todoSection = "Todo 2",
      routingHintSection = "Hint 2",
    )
    assertTrue(dyn1 != dyn2)
    assertTrue(dyn1.contains("2026-12-24 07:00 ICT"))
    assertTrue(dyn2.contains("Summary B"))
  }

  @Test
  fun promptCachePolicyAllowsOnlyOpenAiAndOpenRouter() {
    assertTrue(PromptCachePolicy.supportsKey("https://api.openai.com/v1"))
    assertTrue(PromptCachePolicy.supportsKey("https://openrouter.ai/api/v1"))
    assertFalse(PromptCachePolicy.supportsKey("https://api.kilo.ai/api/gateway"))
    assertFalse(PromptCachePolicy.supportsKey("https://example.com/v1"))
    assertFalse(PromptCachePolicy.supportsKey("not-a-url"))
  }

  @Test
  fun kiloChunkParserExtractsCacheAndReasoningUsageVariants() {
    val p1 = KiloChunkParser()
    p1.feed(
      json.parseToJsonElement(
        """
        {
          "usage": {
            "prompt_tokens": 1200,
            "completion_tokens": 180,
            "prompt_tokens_details": {
              "cached_tokens": 900,
              "cache_creation_input_tokens": 100
            },
            "completion_tokens_details": {
              "reasoning_tokens": 45
            }
          }
        }
        """.trimIndent(),
      ),
    )
    val u1 = p1.lastUsage
    assertNotNull(u1)
    assertEquals(1200, u1!!.inputTokens)
    assertEquals(180, u1.outputTokens)
    assertEquals(900, u1.cachedInputTokens)
    assertEquals(100, u1.cacheWriteTokens)
    assertTrue(u1.cacheReported)
    assertEquals(45, u1.reasoningTokens)
    assertEquals(75, u1.cacheHitPercent)

    // DeepSeek/top-level cache hit & write fallback
    val p2 = KiloChunkParser()
    p2.feed(
      json.parseToJsonElement(
        """
        {
          "usage": {
            "input_tokens": 500,
            "output_tokens": 50,
            "prompt_cache_hit_tokens": 400,
            "cache_write_tokens": 25
          }
        }
        """.trimIndent(),
      ),
    )
    val u2 = p2.lastUsage!!
    assertEquals(500, u2.inputTokens)
    assertEquals(50, u2.outputTokens)
    assertEquals(400, u2.cachedInputTokens)
    assertEquals(25, u2.cacheWriteTokens)
    assertTrue(u2.cacheReported)
    assertEquals(80, u2.cacheHitPercent)

    // Omitted cache fields -> cacheReported = false
    val p3 = KiloChunkParser()
    p3.feed(
      json.parseToJsonElement(
        """{"usage":{"prompt_tokens":300,"completion_tokens":40}}""",
      ),
    )
    val u3 = p3.lastUsage!!
    assertFalse(u3.cacheReported)
    assertEquals(0, u3.cachedInputTokens)
    assertNull(u3.reasoningTokens)
  }

  @Test
  fun toolOutputPrunerKeepsRecentTwoGroupsAndTruncatesOlderBulkyOutputs() {
    val bigText = "X".repeat(1200)
    fun toolMsg(id: String, name: String, out: String) = LlmMessage(
      role = LlmRole.TOOL,
      toolResult = LlmToolResult(callId = id, toolName = name, output = out),
    )

    val history = listOf(
      LlmMessage(role = LlmRole.USER, text = "q1"),
      toolMsg("c1", "search_threads", bigText),
      LlmMessage(role = LlmRole.ASSISTANT, text = "a1"),
      toolMsg("c2", "read_thread", bigText),
      LlmMessage(role = LlmRole.ASSISTANT, text = "a2"),
      toolMsg("c3", "web_fetch", bigText),
    )

    val head = "H".repeat(600)
    val tail = "T".repeat(600)
    val mixedText = head + tail
    val mixedHistory = listOf(
      LlmMessage(role = LlmRole.USER, text = "q1"),
      toolMsg("c1", "search_threads", mixedText),
      LlmMessage(role = LlmRole.ASSISTANT, text = "a1"),
      toolMsg("c2", "read_thread", bigText),
      LlmMessage(role = LlmRole.ASSISTANT, text = "a2"),
      toolMsg("c3", "web_fetch", bigText),
    )
    val pruned = ToolOutputPruner.pruneForHistory(mixedHistory, keepRecentToolGroups = 2, maxOldChars = 400)
    val oldOut = pruned[1].toolResult!!.output
    val recentOut1 = pruned[3].toolResult!!.output
    val recentOut2 = pruned[5].toolResult!!.output

    assertTrue(oldOut.length < mixedText.length)
    assertTrue(oldOut.contains("pruned search_threads"))
    assertTrue(oldOut.startsWith("HHHH"))
    assertTrue(oldOut.endsWith("TTTT"))
    assertEquals(bigText, recentOut1)
    assertEquals(bigText, recentOut2)
  }

  @Test
  fun historyCompactorAppliesLowerThresholdsAndHardTokenBudgetGuard() {
    assertEquals(12, HistoryCompactor.MAX_MESSAGES_BEFORE_COMPACT)
    assertEquals(6, HistoryCompactor.KEEP_RECENT_MESSAGES)
    assertEquals(12_000, HistoryCompactor.MAX_CHAR_BUDGET)
    assertEquals(14_000, HistoryCompactor.MAX_ESTIMATED_TOKENS)

    // 8 messages (below MAX_MESSAGES_BEFORE_COMPACT=12) but huge content -> Hard Budget Guard triggers!
    val huge = "A".repeat(8_000)
    val bigMsgs = (1..8).map { i ->
      ChatMessage(
        id = "m$i",
        conversationId = "c1",
        role = if (i % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT,
        content = huge,
        createdAtMs = i.toLong(),
      )
    }
    assertTrue(HistoryCompactor.shouldCompact(bigMsgs))

    // 6 short messages -> below KEEP_RECENT_MESSAGES
    val smallMsgs = (1..6).map { i ->
      ChatMessage(
        id = "s$i",
        conversationId = "c1",
        role = if (i % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT,
        content = "hi $i",
        createdAtMs = i.toLong(),
      )
    }
    assertFalse(HistoryCompactor.shouldCompact(smallMsgs))
  }

  @Test
  fun cacheUsageHelpersComputeSummaryValidityAndPercentagesAccurately() {
    val hitRow = UsageEventRecord(
      id = 1L,
      conversationId = "c1",
      turnId = "t1",
      providerName = "Kilo",
      model = "m",
      inputTokens = 1000L,
      outputTokens = 100L,
      cachedTokens = 750L,
      cacheWriteTokens = 50L,
      cacheReported = true,
      createdAtMs = 1L,
    )
    val unknownRow = UsageEventRecord(
      id = 2L,
      conversationId = "c1",
      turnId = "t1",
      providerName = "Kilo",
      model = "m",
      inputTokens = 500L,
      outputTokens = 40L,
      cachedTokens = 0L,
      cacheReported = false,
      createdAtMs = 2L,
    )
    val invalidRow = hitRow.copy(id = 3L, cachedTokens = 1200L) // cached > input

    assertTrue(validCacheUsage(hitRow))
    assertFalse(validCacheUsage(unknownRow))
    assertFalse(validCacheUsage(invalidRow))

    assertEquals("0", cachePercentage(0, 0))
    assertEquals("100", cachePercentage(1000, 1000))
    assertEquals("75", cachePercentage(750, 1000))
    assertEquals("<0.01", cachePercentage(1, 100_000))
    assertEquals("99.99", cachePercentage(99_999, 100_000))

    val summary = cacheUsageSummary(listOf(hitRow, unknownRow))
    assertEquals(1000L, summary.input)
    assertEquals(750L, summary.cached)
    assertEquals(50L, summary.cacheWrite)
    assertEquals(140L, summary.output)
    assertEquals(1500L, summary.totalInput)
    assertEquals(1, summary.hits)
    assertEquals(0, summary.misses)
    assertEquals(1, summary.unknown)
    assertEquals(75.0, summary.rate!!, 0.001)

    // While running, indicator uses only latest request (unknown row must NOT reuse older hit)
    val runningIndicator = cacheIndicatorSummary(listOf(hitRow, unknownRow), running = true)
    assertNull(runningIndicator.rate)
    assertEquals(1, runningIndicator.unknown)

    val idleIndicator = cacheIndicatorSummary(listOf(hitRow, unknownRow), running = false)
    assertEquals(75.0, idleIndicator.rate!!, 0.001)
  }
}
