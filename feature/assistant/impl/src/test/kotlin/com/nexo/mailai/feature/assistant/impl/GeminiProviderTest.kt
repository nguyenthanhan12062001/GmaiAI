package com.nexo.mailai.feature.assistant.impl

import com.google.firebase.ai.type.FinishReason
import com.google.firebase.ai.type.ThinkingLevel
import com.nexo.mailai.core.common.AppError
import com.nexo.mailai.core.model.ActionTier
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeoutException

class GeminiProviderTest {

  @Test
  fun buildGeminiParameterSchemasPreservesNestedArrayObjectNumberEnumsAndFreeformMap() {
    val chartTool = ToolSchema(
      name = "create_chart",
      description = "Tạo biểu đồ",
      parametersJson = buildJsonObject {
        put("type", JsonPrimitive("object"))
        put(
          "properties",
          buildJsonObject {
            put(
              "kind",
              buildJsonObject {
                put("type", JsonPrimitive("string"))
                put("enum", JsonArray(listOf(JsonPrimitive("bar"), JsonPrimitive("line"))))
              },
            )
            put(
              "points",
              buildJsonObject {
                put("type", JsonPrimitive("array"))
                put(
                  "items",
                  buildJsonObject {
                    put("type", JsonPrimitive("object"))
                    put(
                      "properties",
                      buildJsonObject {
                        put("label", buildJsonObject { put("type", JsonPrimitive("string")) })
                        put("value", buildJsonObject { put("type", JsonPrimitive("number")) })
                      },
                    )
                    put("required", JsonArray(listOf(JsonPrimitive("label"), JsonPrimitive("value"))))
                  },
                )
              },
            )
            put(
              "columnMap",
              buildJsonObject {
                put("type", JsonPrimitive("object"))
                put("description", JsonPrimitive("Ánh xạ cột tự do"))
              },
            )
          },
        )
        put("required", JsonArray(listOf(JsonPrimitive("kind"), JsonPrimitive("points"))))
      },
      tier = ActionTier.READ_ONLY,
    )

    val (params, optionalParams) = buildGeminiParameterSchemas(chartTool)
    assertEquals(listOf("columnMap"), optionalParams)

    val kindSchema = params["kind"]!!
    assertEquals(listOf("bar", "line"), kindSchema.enum)

    val pointsSchema = params["points"]!!
    assertEquals("ARRAY", pointsSchema.type)
    val itemObj = pointsSchema.items!!
    assertEquals("OBJECT", itemObj.type)
    assertEquals("NUMBER", itemObj.properties!!["value"]!!.type)
    assertEquals("STRING", itemObj.properties!!["label"]!!.type)

    // Free-form object with empty properties falls back to STRING so OpenAPI schema stays valid.
    val freeformObj = params["columnMap"]!!
    assertEquals("STRING", freeformObj.type)

    // Top-level FunctionDeclaration wrapper remains instantiable even with empty params.
    val emptyDecl = toGeminiFunctionDeclaration(
      ToolSchema(
        name = "list_labels",
        description = "List labels",
        tier = ActionTier.READ_ONLY,
        parametersJson = buildJsonObject { put("type", JsonPrimitive("object")) },
      ),
    )
    assertNotNull(emptyDecl)
  }

  @Test
  fun finishReasonHelpersDistinguishMaxTokensFromSafetyAndToolErrors() {
    assertTrue(isMaxTokensFinishReason(FinishReason.MAX_TOKENS))
    assertFalse(isMaxTokensFinishReason(FinishReason.STOP))
    assertFalse(isMaxTokensFinishReason(FinishReason.SAFETY))

    val safetyMsg = formatResponseStoppedMessage(FinishReason.SAFETY)
    assertTrue(safetyMsg.contains("an toàn"))

    val toolMsg = formatResponseStoppedMessage(FinishReason.MALFORMED_FUNCTION_CALL)
    assertTrue(toolMsg.contains("công cụ"))

    val sigMsg = formatResponseStoppedMessage(FinishReason.MISSING_THOUGHT_SIGNATURE)
    assertTrue(sigMsg.contains("thought_signature"))
  }

  @Test
  fun transientFailureDetectionAndTerminalMappingAlignWithFailover() {
    assertTrue(isTransientGeminiFailure(GeminiErrorKind.QUOTA_EXCEEDED, "Quota exceeded 429"))
    val quotaMapped = mapGeminiFailureByKind(GeminiErrorKind.QUOTA_EXCEEDED, "Quota exceeded 429", RuntimeException())
    assertTrue(quotaMapped is AppError.QuotaExhausted)

    assertTrue(isTransientGeminiFailure(GeminiErrorKind.REQUEST_TIMEOUT, "Timed out"))
    assertTrue(mapGeminiTerminalException(TimeoutException("quá 25s")) is AppError.Network)

    assertTrue(isTransientGeminiFailure(GeminiErrorKind.SERVER, "HTTP 503 Service Unavailable"))
    val netMapped = mapGeminiFailureByKind(GeminiErrorKind.SERVER, "HTTP 503 Service Unavailable", RuntimeException()) as? AppError.Network
    assertNotNull(netMapped)
    assertEquals(503, netMapped!!.code)

    // 403 App Check and 400 Invalid Argument must NOT be treated as transient or mapped to Network.
    assertFalse(isTransientGeminiFailure(GeminiErrorKind.SERVER, "HTTP 403 App Check token rejected"))
    assertNull(mapGeminiFailureByKind(GeminiErrorKind.SERVER, "HTTP 403 App Check token rejected", RuntimeException()))
    assertFalse(isTransientGeminiFailure(GeminiErrorKind.SERVER, "HTTP 400 INVALID_ARGUMENT"))

    // Unknown wrapping IOException stays transient -> Network; Unknown wrapping state preserves detail.
    val ioCause = IOException("Connection reset")
    assertTrue(isTransientGeminiFailure(GeminiErrorKind.UNKNOWN, "Unexpected", ioCause))
    assertTrue(isTransientAiFailure(ioCause))
    assertTrue(mapGeminiTerminalException(ioCause) is AppError.Network)

    val stateCause = IllegalStateException("Firebase AI disabled")
    assertFalse(isTransientGeminiFailure(GeminiErrorKind.UNKNOWN, "Unexpected", stateCause))
    val unknownMapped = mapGeminiFailureByKind(GeminiErrorKind.UNKNOWN, "Unexpected", RuntimeException("wrap", stateCause)) as? AppError.Unknown
    assertNotNull(unknownMapped)
    assertTrue(unknownMapped!!.message.contains("Firebase AI disabled"))
  }

  @Test
  fun geminiHeliumSupportsBothLowAndMinimalThinkingWithoutDowngrade() {
    assertEquals(GEMINI_HELIUM_MODEL, selectGeminiModelByDifficulty(GEMINI_HELIUM_MODEL, suggestHeavyModel = false))
    assertEquals(GEMINI_HELIUM_MODEL, selectGeminiModelByDifficulty(GEMINI_HELIUM_MODEL, suggestHeavyModel = true))
    assertEquals(
      GEMINI_HELIUM_MODEL to ThinkingLevel.LOW,
      resolveGeminiModelAndThinking(GEMINI_HELIUM_MODEL, disableThinking = false),
    )
    assertEquals(
      GEMINI_HELIUM_MODEL to ThinkingLevel.MINIMAL,
      resolveGeminiModelAndThinking(GEMINI_HELIUM_MODEL, disableThinking = true),
    )
  }

  @Test
  fun sanitizeTurnsForGeminiMergesSameRoleAndStripsModelPrefillEdges() {
    val turns = listOf(
      com.google.firebase.ai.type.content("model") { text("leading model") },
      com.google.firebase.ai.type.content("user") { text("u1") },
      com.google.firebase.ai.type.content("user") { text("u2") },
      com.google.firebase.ai.type.content("model") { text("m1") },
      com.google.firebase.ai.type.content("model") { text("trailing model") },
    )
    val sanitized = sanitizeTurnsForGemini(turns)
    assertEquals(1, sanitized.size)
    assertEquals("user", sanitized.first().role)
    assertEquals(2, sanitized.first().parts.size)
  }

  @Test
  fun heliumFailoverRoutes404AndThinking400WithoutOverridingAppCheck403() {
    val notFound = heliumFailoverForFailure(GEMINI_HELIUM_MODEL, GeminiErrorKind.SERVER, "HTTP 404 model not found")
    assertNotNull(notFound)
    assertEquals(GEMINI_PRIMARY_MODEL, notFound!!.first)

    val badThinking = heliumFailoverForFailure(GEMINI_HELIUM_MODEL, GeminiErrorKind.SERVER, "HTTP 400 invalid thinkingConfig")
    assertNotNull(badThinking)
    assertEquals(GEMINI_FALLBACK_MODEL, badThinking!!.first)

    assertNull(heliumFailoverForFailure(GEMINI_HELIUM_MODEL, GeminiErrorKind.SERVER, "HTTP 403 App Check token rejected"))
    assertNull(heliumFailoverForFailure(GEMINI_PRIMARY_MODEL, GeminiErrorKind.SERVER, "HTTP 404 model not found"))
  }

  @Test
  fun primaryTimeoutsForModelGivesHeliumExtendedBudget() {
    assertEquals(HELIUM_IDLE_TIMEOUT_MS to HELIUM_THINKING_ONLY_TIMEOUT_MS, primaryTimeoutsForModel(GEMINI_HELIUM_MODEL))
    assertTrue(HELIUM_IDLE_TIMEOUT_MS >= 45_000L)
    assertTrue(HELIUM_THINKING_ONLY_TIMEOUT_MS >= 45_000L)
    assertEquals(PRIMARY_IDLE_TIMEOUT_MS to PRIMARY_THINKING_ONLY_TIMEOUT_MS, primaryTimeoutsForModel(GEMINI_PRIMARY_MODEL))
    assertEquals(MEDIUM_THINKING_TIMEOUT_MS to MEDIUM_THINKING_TIMEOUT_MS, primaryTimeoutsForModel(GEMINI_PRIMARY_MODEL, ThinkingLevel.MEDIUM))
    assertEquals(HIGH_THINKING_TIMEOUT_MS to HIGH_THINKING_TIMEOUT_MS, primaryTimeoutsForModel(GEMINI_PRIMARY_MODEL, ThinkingLevel.HIGH))
  }

  @Test
  fun resolveGeminiModelAndThinkingRespectsUserPreferenceAndClampsHydrogenMinimal() {
    assertEquals(
      GEMINI_PRIMARY_MODEL to ThinkingLevel.LOW,
      resolveGeminiModelAndThinking(GEMINI_PRIMARY_MODEL, disableThinking = false, preferredLevel = com.nexo.mailai.core.model.GeminiThinkingMode.MINIMAL),
    )
    assertEquals(
      GEMINI_PRIMARY_MODEL to ThinkingLevel.HIGH,
      resolveGeminiModelAndThinking(GEMINI_PRIMARY_MODEL, disableThinking = false, preferredLevel = com.nexo.mailai.core.model.GeminiThinkingMode.HIGH),
    )
    assertEquals(
      GEMINI_HELIUM_MODEL to ThinkingLevel.MEDIUM,
      resolveGeminiModelAndThinking(GEMINI_HELIUM_MODEL, disableThinking = false, preferredLevel = com.nexo.mailai.core.model.GeminiThinkingMode.MEDIUM),
    )
    assertEquals(
      GEMINI_HELIUM_MODEL to ThinkingLevel.MINIMAL,
      resolveGeminiModelAndThinking(GEMINI_HELIUM_MODEL, disableThinking = false, preferredLevel = com.nexo.mailai.core.model.GeminiThinkingMode.MINIMAL),
    )
    assertEquals(
      GEMINI_FALLBACK_MODEL to ThinkingLevel.HIGH,
      resolveGeminiModelAndThinking(GEMINI_FALLBACK_MODEL, disableThinking = false, preferredLevel = com.nexo.mailai.core.model.GeminiThinkingMode.HIGH),
    )
    assertEquals(
      GEMINI_FALLBACK_MODEL to ThinkingLevel.MINIMAL,
      resolveGeminiModelAndThinking(GEMINI_FALLBACK_MODEL, disableThinking = true, preferredLevel = com.nexo.mailai.core.model.GeminiThinkingMode.HIGH),
    )
  }

  @Test
  fun rewriteUnsignedToolHistoryPreservesSignedSameModelAndFlattensCrossModelOrUnsigned() {
    val firstSignedCall = LlmToolCall(
      id = "c1",
      name = "web_search",
      argumentsJson = """{"query":"tin cong nghe"}""",
      providerCallId = "pc1",
      thoughtSignature = "sig_abc",
    )
    val parallelSecondCall = LlmToolCall(
      id = "c2",
      name = "search_emails",
      argumentsJson = """{"query":"hoa don"}""",
      providerCallId = "pc2",
      thoughtSignature = null,
    )
    val history = listOf(
      LlmMessage(role = LlmRole.USER, text = "Tìm tin mới"),
      LlmMessage(
        role = LlmRole.ASSISTANT,
        text = "",
        toolCalls = listOf(firstSignedCall, parallelSecondCall),
        providerParts = listOf(
          ProviderTurnPart.ToolCall(firstSignedCall),
          ProviderTurnPart.ToolCall(parallelSecondCall),
        ),
        sourceProvider = com.nexo.mailai.core.model.AiProviderId.GEMINI,
        sourceModelId = GEMINI_HELIUM_MODEL,
      ),
      LlmMessage(
        role = LlmRole.TOOL,
        toolResult = LlmToolResult("c1", "web_search", "6 nguon web", isError = false, providerCallId = "pc1"),
      ),
      LlmMessage(
        role = LlmRole.TOOL,
        toolResult = LlmToolResult("c2", "search_emails", "2 email", isError = false, providerCallId = "pc2"),
      ),
    )

    // Same model with signed first call stays native (parallel second call allowed unsigned per Gemini spec).
    val sameModel = rewriteUnsignedToolHistoryForModel(history, GEMINI_HELIUM_MODEL)
    assertEquals(4, sameModel.size)
    assertEquals(LlmRole.ASSISTANT, sameModel[1].role)
    assertEquals(2, sameModel[1].toolCalls.size)
    assertEquals(LlmRole.TOOL, sameModel[2].role)

    // Cross-model failover (gemini-helium -> gemini-3.5-flash-lite) flattens calls & preserves full tool outputs.
    val failover = rewriteUnsignedToolHistoryForModel(history, GEMINI_FALLBACK_MODEL)
    assertTrue(failover.none { it.role == LlmRole.TOOL })
    assertTrue(failover.all { it.toolCalls.isEmpty() && it.providerParts.isEmpty() })
    assertEquals(LlmRole.ASSISTANT, failover[1].role)
    assertTrue(failover[1].text.contains("web_search"))
    assertEquals(LlmRole.USER, failover[2].role)
    assertTrue(failover[2].text.contains("6 nguon web"))
    assertTrue(failover[2].text.contains("2 email"))

    // Same model with missing signature on first call is safely flattened too.
    val unsignedCall = firstSignedCall.copy(thoughtSignature = null)
    val unsignedHistory = listOf(
      LlmMessage(role = LlmRole.USER, text = "Test"),
      LlmMessage(
        role = LlmRole.ASSISTANT,
        text = "",
        toolCalls = listOf(unsignedCall),
        providerParts = listOf(ProviderTurnPart.ToolCall(unsignedCall)),
        sourceProvider = com.nexo.mailai.core.model.AiProviderId.GEMINI,
        sourceModelId = GEMINI_HELIUM_MODEL,
      ),
      LlmMessage(
        role = LlmRole.TOOL,
        toolResult = LlmToolResult("c1", "web_search", "du lieu", isError = false),
      ),
      LlmMessage(
        role = LlmRole.TOOL,
        toolResult = LlmToolResult("orphan", "read_thread", "ket qua mo coi", isError = false),
      ),
    )
    val flattened = rewriteUnsignedToolHistoryForModel(unsignedHistory, GEMINI_HELIUM_MODEL)
    assertTrue(flattened.none { it.role == LlmRole.TOOL })
    assertTrue(flattened.all { it.toolCalls.isEmpty() })
    assertTrue(flattened.any { it.role == LlmRole.USER && it.text.contains("du lieu") })
    assertTrue(flattened.any { it.role == LlmRole.USER && it.text.contains("ket qua mo coi") })
  }
}
