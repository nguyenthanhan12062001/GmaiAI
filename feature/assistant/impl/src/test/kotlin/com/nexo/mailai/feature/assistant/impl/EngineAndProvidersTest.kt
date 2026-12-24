package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.GUEST_ACCOUNT_ID
import com.nexo.mailai.core.common.isGuestAccountId
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.SearchDepth
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineAndProvidersTest {

  private val json = Json { ignoreUnknownKeys = true }

  @Test
  fun compatHistoryPreservesValidToolSequenceAndCollapsesDanglingCall() {
    val validCall = LlmToolCall(id = "c1", name = "search_threads", argumentsJson = """{"query":"invoice"}""")
    val validResult = LlmToolResult(callId = "c1", toolName = "search_threads", output = "ok")
    val danglingCall = LlmToolCall(id = "c2", name = "read_thread", argumentsJson = """{"threadId":"t9"}""")

    val input = listOf(
      LlmMessage(role = LlmRole.USER, text = "Find invoices"),
      LlmMessage(role = LlmRole.ASSISTANT, text = "", toolCalls = listOf(validCall)),
      LlmMessage(role = LlmRole.TOOL, toolResult = validResult),
      LlmMessage(role = LlmRole.ASSISTANT, text = "Checking thread", toolCalls = listOf(danglingCall)),
      LlmMessage(role = LlmRole.USER, text = "Next turn"),
      LlmMessage(role = LlmRole.TOOL, toolResult = LlmToolResult(callId = "orphan", toolName = "x", output = "stale")),
    )

    val out = CompatHistory.normalize(input)
    assertEquals(LlmRole.USER, out[0].role)
    assertEquals(LlmRole.ASSISTANT, out[1].role)
    assertEquals(1, out[1].toolCalls.size)
    assertEquals(LlmRole.TOOL, out[2].role)
    // Dangling assistant call gets collapsed into summary text with empty toolCalls
    assertEquals(LlmRole.ASSISTANT, out[3].role)
    assertTrue(out[3].toolCalls.isEmpty())
    assertTrue(out[3].text.contains("interrupted"))
    // Standalone orphan TOOL after USER becomes USER summary
    assertEquals(LlmRole.USER, out[4].role)
    assertEquals(LlmRole.USER, out[5].role)
    assertTrue(out[5].text.contains("Recorded x result"))
  }

  @Test
  fun kiloChunkParserMergesRotatedIdsAndSupportsArrayContentAndObjectArgs() {
    val parser = KiloChunkParser()
    val c1 = json.parseToJsonElement(
      """{"choices":[{"delta":{"content":[{"type":"text","text":"Hello "},{"type":"text","text":"world"}]}}]}""",
    )
    val ev1 = parser.feed(c1)
    assertEquals(listOf(StreamEvent.TextDelta("Hello world")), ev1)

    // Tool fragment 1: id="call_a", name="search_threads"
    parser.feed(
      json.parseToJsonElement(
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_a","function":{"name":"search_threads","arguments":"{\"query\":"}}]}}]}""",
      ),
    )
    // Tool fragment 2: gateway rotates id="call_rotated" with no name -> must merge into call_a!
    parser.feed(
      json.parseToJsonElement(
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_rotated","function":{"arguments":"\"abc\"}"}}]}}]}""",
      ),
    )
    // Tool index 1 sends JsonObject snapshot directly -> replaces string args
    parser.feed(
      json.parseToJsonElement(
        """{"choices":[{"delta":{"tool_calls":[{"index":1,"id":"call_b","function":{"name":"recent_chats","arguments":{"limit":5}}}]}}]}""",
      ),
    )

    val drained = parser.drainToolCalls()
    assertEquals(2, drained.size)
    assertEquals("search_threads", drained[0].name)
    assertEquals("""{"query":"abc"}""", drained[0].argumentsJson)
    assertEquals("recent_chats", drained[1].name)
    assertEquals("""{"limit":5}""", drained[1].argumentsJson)
  }

  @Test(expected = com.nexo.mailai.core.network.ApiException::class)
  fun kiloChunkParserClearsAccumulatorsOnFinishError() {
    val parser = KiloChunkParser()
    parser.feed(
      json.parseToJsonElement(
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_x","function":{"name":"read_thread","arguments":"{}"}}]}}]}""",
      ),
    )
    try {
      parser.feed(json.parseToJsonElement("""{"choices":[{"delta":{},"finish_reason":"error"}]}"""))
    } finally {
      assertTrue(parser.drainToolCalls().isEmpty())
    }
  }

  @Test
  fun llmHistoryCompactorSplitsAndFallsBackToLocalSummaryOnFailure() = runTest {
    val older = (1..8).map { i ->
      ChatMessage(
        id = "m$i",
        conversationId = "c1",
        role = if (i % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT,
        content = "Message number $i regarding invoice INV-$i and deadline Friday.",
        createdAtMs = i.toLong(),
      )
    }

    val workingProvider = object : LlmProvider {
      override val providerId = AiProviderId.GEMINI
      override fun stream(request: LlmRequest): Flow<StreamEvent> = flow {
        emit(StreamEvent.TextDelta("Compact summary of invoices INV-1..8"))
        emit(StreamEvent.Done)
      }
      override suspend fun listModels(): Result<List<AiModelInfo>> = Result.success(emptyList())
    }

    val llmSummary = LlmHistoryCompactor.summarizeWithLlm(workingProvider, "gemini-4-hydrogen", older, null)
    assertTrue(llmSummary.contains("Compact summary"))

    val failingProvider = object : LlmProvider {
      override val providerId = AiProviderId.GEMINI
      override fun stream(request: LlmRequest): Flow<StreamEvent> = flow {
        error("Simulated offline error")
      }
      override suspend fun listModels(): Result<List<AiModelInfo>> = Result.success(emptyList())
    }

    val fallback = LlmHistoryCompactor.summarizeWithLlm(failingProvider, "gemini-4-hydrogen", older, "Prior note")
    assertTrue(fallback.isNotBlank())
    assertTrue(fallback.contains("Prior note") || fallback.contains("INV-"))
  }

  @Test
  fun guestAccountHelperAndPromptFramingWorkWithoutGmail() {
    assertTrue(isGuestAccountId(GUEST_ACCOUNT_ID))
    assertTrue(isGuestAccountId(null))
    assertTrue(isGuestAccountId(""))
    assertFalse(isGuestAccountId("google_sub_12345"))

    val prompt = HarnessEnvironmentPrompt.build(
      modelIdentity = "Gemini / gemini-4-hydrogen",
      activeAccountEmail = "Chế độ khách",
      persona = AiPersona.DEFAULT,
      tools = emptyList(),
      memories = emptyList(),
      useMemory = true,
      attachedThreadContext = null,
      compactSummary = null,
      searchDepth = SearchDepth.STANDARD,
      hasGmailAccount = false,
    )
    assertTrue(prompt.contains("Guest mode"))
    assertTrue(prompt.contains("Gmail is not connected yet"))
    assertFalse(prompt.contains("Active Gmail account:"))
  }
}
