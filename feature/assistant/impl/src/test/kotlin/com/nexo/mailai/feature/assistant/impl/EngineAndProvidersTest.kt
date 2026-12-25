package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.GUEST_ACCOUNT_ID
import com.nexo.mailai.core.common.isGuestAccountId
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.SearchDepth
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.nexo.mailai.core.common.AppError
import java.util.concurrent.TimeoutException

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

    val hangingProvider = object : LlmProvider {
      override val providerId = AiProviderId.GEMINI
      override fun stream(request: LlmRequest): Flow<StreamEvent> = flow {
        delay(60_000L)
      }
      override suspend fun listModels(): Result<List<AiModelInfo>> = Result.success(emptyList())
    }

    val timedOutFallback = LlmHistoryCompactor.summarizeWithLlm(
      provider = hangingProvider,
      modelId = "gemini-4-hydrogen",
      older = older,
      previousSummary = "Existing summary",
      timeoutMs = 500L,
    )
    assertTrue(timedOutFallback.contains("Existing summary"))
    assertTrue(timedOutFallback.contains("INV-"))
  }

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  @Test
  fun executeWithStallWatchdogCancelsOnlyHungChildAndPreservesTimeoutError() = runTest {
    var activity = 0L
    var noticeSeen = false
    val outcome = executeWithStallWatchdog(
      watchdogScope = this,
      timeoutMs = 5_000L,
      noticeMs = 2_000L,
      pollIntervalMs = 1_000L,
      nowMs = { currentTime },
      isPaused = { false },
      lastActivityMs = { activity },
      resetActivityMs = { activity = currentTime },
      onNotice = { noticeSeen = true },
      timeoutErrorFactory = { AppError.Network(message = "Stalled > 5s") },
    ) {
      delay(60_000L)
    }
    assertTrue(noticeSeen)
    assertTrue(outcome.timedOut)
    assertNotNull(outcome.error)
    assertEquals("Stalled > 5s", outcome.error?.message)

    // Pre-stream runtime exception must also be captured without leaking silently.
    val preStreamErrorOutcome = executeWithStallWatchdog(
      watchdogScope = this,
      timeoutMs = 5_000L,
      noticeMs = 2_000L,
      pollIntervalMs = 1_000L,
      nowMs = { currentTime },
      isPaused = { false },
      lastActivityMs = { currentTime },
      resetActivityMs = {},
      onNotice = {},
      timeoutErrorFactory = { AppError.Network(message = "Stalled") },
    ) {
      throw IllegalStateException("Unexpected compaction state")
    }
    assertFalse(preStreamErrorOutcome.timedOut)
    assertEquals("Unexpected compaction state", preStreamErrorOutcome.error?.message)

    // Caller cancellation (e.g., user Stop) must still propagate CancellationException.
    val job = async {
      executeWithStallWatchdog(
        watchdogScope = this,
        timeoutMs = 10_000L,
        noticeMs = 4_000L,
        pollIntervalMs = 1_000L,
        nowMs = { currentTime },
        isPaused = { false },
        lastActivityMs = { currentTime },
        resetActivityMs = {},
        onNotice = {},
        timeoutErrorFactory = { AppError.Network(message = "Stalled") },
      ) {
        delay(30_000L)
      }
    }
    delay(500L)
    job.cancel()
    assertTrue(job.isCancelled)
  }

  @Test
  fun syntaxHighlighterHandlesHugeJsonWithoutTruncatingTextOrLagging() {
    val entries = (1..800).joinToString(",") { i -> """"key_$i":"value_$i"""" }
    val hugeJson = "{$entries,\"tail_marker\":\"end\"}"
    assertTrue(hugeJson.length > SyntaxHighlighter.MAX_HIGHLIGHT_CHARS)

    val t0 = System.nanoTime()
    val highlighted = SyntaxHighlighter.highlight(hugeJson, "json", isDark = true)
    val elapsedMs = (System.nanoTime() - t0) / 1_000_000L

    assertEquals(hugeJson, highlighted.text)
    assertTrue(highlighted.text.endsWith("\"tail_marker\":\"end\"}"))
    assertTrue("Syntax highlighting huge JSON took too long: ${elapsedMs}ms", elapsedMs < 2_000L)
    assertTrue(highlighted.spanStyles.isNotEmpty())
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

  @Test
  fun userMessageDeliveryStatusSwitchesOnceDispatchedToModelOrStreaming() {
    val preparingState = AssistantUiState(
      isRunning = true,
      isSentToModel = false,
      streamingMessage = ChatMessage(
        id = "a1",
        conversationId = "c1",
        role = MessageRole.ASSISTANT,
        content = "",
        createdAtMs = 1L,
        isStreaming = true,
      ),
    )
    assertTrue(isUserMessagePendingDelivery(isUser = true, isLatestUserMessage = true, state = preparingState))
    assertFalse(isUserMessagePendingDelivery(isUser = true, isLatestUserMessage = false, state = preparingState))

    val dispatchedState = preparingState.copy(isSentToModel = true)
    assertFalse(isUserMessagePendingDelivery(isUser = true, isLatestUserMessage = true, state = dispatchedState))

    val streamingTextState = preparingState.copy(
      isSentToModel = false,
      streamingMessage = preparingState.streamingMessage?.copy(content = "Đang phân tích"),
    )
    assertFalse(isUserMessagePendingDelivery(isUser = true, isLatestUserMessage = true, state = streamingTextState))

    val finishedState = AssistantUiState(isRunning = false, isSentToModel = false)
    assertFalse(isUserMessagePendingDelivery(isUser = true, isLatestUserMessage = true, state = finishedState))
  }

  @Test
  fun kiloChunkParserParsesReasoningDetailsAndLengthTruncation() {
    val parser = KiloChunkParser()
    val reasoningEvents = parser.feed(
      json.parseToJsonElement(
        """{"choices":[{"delta":{"reasoning_details":[{"type":"reasoning.text","text":"Bước 1: Kiểm tra..."}]}}]}""",
      ),
    )
    assertEquals(listOf(StreamEvent.ReasoningDelta("Bước 1: Kiểm tra...")), reasoningEvents)

    val truncatedEvents = parser.feed(
      json.parseToJsonElement("""{"choices":[{"delta":{},"finish_reason":"length"}]}"""),
    )
    assertEquals(listOf(StreamEvent.Truncated("length")), truncatedEvents)
  }

  @Test
  fun turnResponseRecoveryHandlesLongReasoningOnlyAndTruncatedAnswers() {
    // 1) Reasoning-only round with NO tool calls must nudge with disableThinking = true.
    val reasoningOnlyPlan = TurnResponseRecovery.nextContinuation(
      roundText = "",
      roundReasoning = "Suy luận chi tiết: kết luận đáp án là A.",
      roundTruncated = true,
      hasPriorToolsOrToolResult = false,
      continuationsUsed = 0,
    )
    assertNotNull(reasoningOnlyPlan)
    assertTrue(reasoningOnlyPlan!!.disableThinking)
    assertNull(reasoningOnlyPlan.assistantPartialText)
    assertTrue(reasoningOnlyPlan.nudgeUserPrompt.contains("kết luận đáp án là A"))

    // 2) Truncated long answer must resume seamlessly from partial text.
    val truncatedAnswerPlan = TurnResponseRecovery.nextContinuation(
      roundText = "Đây là phần đầu câu trả lời bị cắt",
      roundReasoning = "",
      roundTruncated = true,
      hasPriorToolsOrToolResult = false,
      continuationsUsed = 0,
    )
    assertNotNull(truncatedAnswerPlan)
    assertEquals("Đây là phần đầu câu trả lời bị cắt", truncatedAnswerPlan!!.assistantPartialText)
    assertTrue(truncatedAnswerPlan.disableThinking)

    // 3) Exhausting continuations stops retrying and emptyCompletionError exposes actionable copy.
    assertNull(
      TurnResponseRecovery.nextContinuation(
        roundText = "",
        roundReasoning = "thought",
        roundTruncated = true,
        hasPriorToolsOrToolResult = false,
        continuationsUsed = TurnResponseRecovery.MAX_CONTINUATIONS,
      ),
    )
    val err = TurnResponseRecovery.emptyCompletionError(reasoningChars = 900)
    assertTrue(err.message.contains("900"))
    assertTrue(err.message.contains("Thử lại"))
  }

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  @Test
  fun runStreamWithIdleTimeoutAllowsLongActiveStreamAndCatchesThinkingStall() = runTest {
    // Long active stream (total > idleTimeoutMs) completes cleanly because chunks reset idle clock.
    var completed = false
    runStreamWithIdleTimeout(
      idleTimeoutMs = 10_000L,
      thinkingOnlyTimeoutMs = 10_000L,
      pollIntervalMs = 1_000L,
      nowMs = { currentTime },
    ) { onChunkActivity, onVisibleOutput ->
      delay(2_000L)
      onChunkActivity()
      onVisibleOutput()
      repeat(8) {
        delay(4_000L)
        onChunkActivity()
      }
      completed = true
    }
    assertTrue(completed)

    // Stream emitting only thought chunks beyond thinkingOnlyTimeoutMs times out for failover.
    var timedOut = false
    try {
      runStreamWithIdleTimeout(
        idleTimeoutMs = 20_000L,
        thinkingOnlyTimeoutMs = 5_000L,
        pollIntervalMs = 1_000L,
        nowMs = { currentTime },
      ) { onChunkActivity, _ ->
        repeat(15) {
          delay(1_000L)
          onChunkActivity()
        }
      }
    } catch (_: TimeoutException) {
      timedOut = true
    }
    assertTrue(timedOut)
  }

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  @Test
  fun runStreamWithIdleTimeoutPreservesFlowEmitInvariantAndFailover() = runTest {
    val emitted = mutableListOf<String>()
    flow {
      try {
        runStreamWithIdleTimeout(
          idleTimeoutMs = 3_000L,
          thinkingOnlyTimeoutMs = null,
          pollIntervalMs = 500L,
          nowMs = { currentTime },
        ) { onChunkActivity, onVisibleOutput ->
          onChunkActivity()
          onVisibleOutput()
          emit("chunk-1")
          delay(1_000L)
          onChunkActivity()
          emit("chunk-2")
        }
      } catch (_: TimeoutException) {
        emit("fallback")
      }
    }.collect { emitted.add(it) }
    assertEquals(listOf("chunk-1", "chunk-2"), emitted)

    // Verify idle timeout throws TimeoutException so caller inside flow{} can emit failover event.
    val failoverEmitted = mutableListOf<String>()
    flow {
      try {
        runStreamWithIdleTimeout(
          idleTimeoutMs = 2_000L,
          thinkingOnlyTimeoutMs = null,
          pollIntervalMs = 500L,
          nowMs = { currentTime },
        ) { _, _ ->
          delay(10_000L)
          emit("should-not-emit")
        }
      } catch (_: TimeoutException) {
        emit("fallback-ok")
      }
    }.collect { failoverEmitted.add(it) }
    assertEquals(listOf("fallback-ok"), failoverEmitted)
  }

  @Test
  fun resolveGeminiModelAndThinkingAvoidsMinimalOnHydrogen() {
    assertEquals(
      GEMINI_PRIMARY_MODEL to com.google.firebase.ai.type.ThinkingLevel.LOW,
      resolveGeminiModelAndThinking(GEMINI_PRIMARY_MODEL, disableThinking = false),
    )
    assertEquals(
      GEMINI_FALLBACK_MODEL to com.google.firebase.ai.type.ThinkingLevel.MINIMAL,
      resolveGeminiModelAndThinking(GEMINI_PRIMARY_MODEL, disableThinking = true),
    )
    assertEquals(
      GEMINI_FALLBACK_MODEL to com.google.firebase.ai.type.ThinkingLevel.MINIMAL,
      resolveGeminiModelAndThinking(GEMINI_FALLBACK_MODEL, disableThinking = false),
    )
  }

  @Test
  fun kiloChunkParserSplitsThinkTagsAcrossChunksWithoutDelayingNormalText() {
    val parser = KiloChunkParser()
    val ev1 = parser.feed(json.parseToJsonElement("""{"choices":[{"delta":{"content":"<thi"}}]}"""))
    assertTrue(ev1.isEmpty())

    val ev2 = parser.feed(json.parseToJsonElement("""{"choices":[{"delta":{"content":"nk>Bước 1\nPhân tích</thi"}}]}"""))
    assertEquals(listOf(StreamEvent.ReasoningDelta("Bước 1\nPhân tích")), ev2)

    val ev3 = parser.feed(json.parseToJsonElement("""{"choices":[{"delta":{"content":"nk>Trả lời chính"}}]}"""))
    assertEquals(listOf(StreamEvent.TextDelta("Trả lời chính")), ev3)

    // Normal text that doesn't start with <think> must emit immediately on chunk 1 with 0 buffering.
    val normalParser = KiloChunkParser()
    val immediate = normalParser.feed(json.parseToJsonElement("""{"choices":[{"delta":{"content":"Xin"}}]}"""))
    assertEquals(listOf(StreamEvent.TextDelta("Xin")), immediate)

    // Truncated stream inside <think> flushes tail to ReasoningDelta while keeping roundText empty.
    val truncatedThink = KiloChunkParser()
    assertTrue(truncatedThink.feed(json.parseToJsonElement("""{"choices":[{"delta":{"content":"<think>Đang nghĩ</thi"}}]}""")).isNotEmpty())
    val flushed = truncatedThink.flushContentTail()
    assertEquals(listOf(StreamEvent.ReasoningDelta("</thi")), flushed)
  }
}
