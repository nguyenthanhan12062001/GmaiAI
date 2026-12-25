package com.nexo.mailai.feature.assistant.impl

import com.google.firebase.ai.type.FinishReason
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.UnknownException
import com.nexo.mailai.core.common.AppError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

const val GEMINI_PRIMARY_MODEL = "gemini-4-hydrogen"
const val GEMINI_HELIUM_MODEL = "gemini-helium"
const val GEMINI_FALLBACK_MODEL = "gemini-3.5-flash-lite"
const val GEMINI_AUTO_MODEL = "gemini-auto"
internal const val PRIMARY_IDLE_TIMEOUT_MS = 25_000L
internal const val PRIMARY_THINKING_ONLY_TIMEOUT_MS = 25_000L
internal const val HELIUM_IDLE_TIMEOUT_MS = 45_000L
internal const val HELIUM_THINKING_ONLY_TIMEOUT_MS = 45_000L
internal const val MEDIUM_THINKING_TIMEOUT_MS = 45_000L
internal const val HIGH_THINKING_TIMEOUT_MS = 60_000L
internal const val FALLBACK_IDLE_TIMEOUT_MS = 35_000L

internal fun primaryTimeoutsForModel(
  modelId: String,
  thinkingLevel: ThinkingLevel = ThinkingLevel.LOW,
): Pair<Long, Long> {
  val levelBudget = when (thinkingLevel) {
    ThinkingLevel.HIGH -> HIGH_THINKING_TIMEOUT_MS
    ThinkingLevel.MEDIUM -> MEDIUM_THINKING_TIMEOUT_MS
    else -> if (modelId == GEMINI_HELIUM_MODEL) HELIUM_IDLE_TIMEOUT_MS else PRIMARY_IDLE_TIMEOUT_MS
  }
  val thinkingBudget = if (modelId == GEMINI_HELIUM_MODEL) {
    maxOf(levelBudget, HELIUM_THINKING_ONLY_TIMEOUT_MS)
  } else {
    levelBudget
  }
  return thinkingBudget to thinkingBudget
}

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|502|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403|404)\\b")
private val QUOTA_PHRASES = listOf(
  "429",
  "resource exhausted",
  "resource_exhausted",
  "quota",
  "rate limit",
  "too many requests",
)
private val TRANSIENT_PHRASES = QUOTA_PHRASES + listOf(
  "unavailable",
  "overloaded",
  "high demand",
  "deadline exceeded",
  "temporarily",
)

internal fun toGeminiFunctionDeclaration(schema: ToolSchema): FunctionDeclaration {
  val (paramsMap, optionalParams) = buildGeminiParameterSchemas(schema)
  return FunctionDeclaration(
    name = schema.name,
    description = schema.description,
    parameters = paramsMap,
    optionalParameters = optionalParams,
  )
}

internal fun buildGeminiParameterSchemas(schema: ToolSchema): Pair<Map<String, Schema>, List<String>> {
  val props = schema.parametersJson["properties"]?.jsonObject.orEmpty()
  val requiredSet = schema.parametersJson["required"]?.jsonArray
    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
    ?.toSet()
    .orEmpty()

  val paramsMap = props.mapValues { (_, rawDef) ->
    jsonSchemaElementToFirebaseSchema(rawDef)
  }
  val optionalParams = paramsMap.keys.filter { it !in requiredSet }
  return paramsMap to optionalParams
}

internal fun jsonSchemaElementToFirebaseSchema(rawDef: JsonElement): Schema {
  val obj = rawDef as? JsonObject ?: return Schema.string()
  val desc = obj["description"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
  val type = obj["type"]?.jsonPrimitive?.contentOrNull?.lowercase()
  val enumValues = (obj["enum"] as? JsonArray)
    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    ?.filter { it.isNotBlank() }
    .orEmpty()
  if (enumValues.isNotEmpty() && (type == null || type == "string")) {
    return Schema.enumeration(values = enumValues, description = desc)
  }
  return when (type) {
    "integer" -> Schema.integer(description = desc)
    "number" -> Schema.double(description = desc)
    "boolean" -> Schema.boolean(description = desc)
    "array" -> {
      val itemSchema = obj["items"]?.let(::jsonSchemaElementToFirebaseSchema) ?: Schema.string()
      Schema.array(items = itemSchema, description = desc)
    }
    "object" -> {
      val nestedProps = (obj["properties"] as? JsonObject).orEmpty()
      if (nestedProps.isEmpty()) {
        // Free-form key/value object (e.g., columnMap): Gemini OpenAPI rejects OBJECT with empty properties.
        Schema.string(description = desc ?: "JSON object string")
      } else {
        val nestedRequired = (obj["required"] as? JsonArray)
          ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
          ?.toSet()
          .orEmpty()
        val converted = nestedProps.mapValues { (_, v) -> jsonSchemaElementToFirebaseSchema(v) }
        val optional = converted.keys.filter { it !in nestedRequired }
        Schema.obj(properties = converted, optionalProperties = optional, description = desc)
      }
    }
    else -> Schema.string(description = desc)
  }
}

internal enum class GeminiErrorKind {
  QUOTA_EXCEEDED,
  REQUEST_TIMEOUT,
  SERVER,
  UNKNOWN,
  RESPONSE_STOPPED,
  IO,
  OTHER,
}

internal fun errorKindOf(e: Throwable): GeminiErrorKind = when (e) {
  is QuotaExceededException -> GeminiErrorKind.QUOTA_EXCEEDED
  is RequestTimeoutException, is TimeoutException -> GeminiErrorKind.REQUEST_TIMEOUT
  is ServerException -> GeminiErrorKind.SERVER
  is UnknownException -> GeminiErrorKind.UNKNOWN
  is ResponseStoppedException -> GeminiErrorKind.RESPONSE_STOPPED
  is IOException -> GeminiErrorKind.IO
  else -> GeminiErrorKind.OTHER
}

internal fun isTransientAiFailure(e: Throwable): Boolean {
  if (e is CancellationException) return false
  return isTransientGeminiFailure(
    kind = errorKindOf(e),
    message = buildString {
      append(e.message.orEmpty())
      e.cause?.message?.let { append(' ').append(it) }
    },
    cause = e.cause,
  )
}

internal fun isTransientGeminiFailure(
  kind: GeminiErrorKind,
  message: String,
  cause: Throwable? = null,
): Boolean {
  if (kind == GeminiErrorKind.RESPONSE_STOPPED) return false
  if (kind == GeminiErrorKind.REQUEST_TIMEOUT || kind == GeminiErrorKind.QUOTA_EXCEEDED || kind == GeminiErrorKind.IO) {
    return true
  }
  val lower = message.lowercase()
  if (
    "app check" in lower ||
    "attestation" in lower ||
    "servicedisabled" in lower ||
    "service_disabled" in lower ||
    "api not configured" in lower ||
    NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(lower)
  ) {
    return false
  }
  if (kind == GeminiErrorKind.SERVER || kind == GeminiErrorKind.UNKNOWN) {
    return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(lower) ||
      TRANSIENT_PHRASES.any { it in lower } ||
      (cause != null && isTransientAiFailure(cause))
  }
  return false
}

/**
 * Returns `(fallbackModelId, reason)` when `gemini-helium` is not yet rolled out on the
 * current Firebase AI Logic project (HTTP 404 / not found) or rejects a config parameter (HTTP 400),
 * so the turn fails over gracefully instead of aborting.
 */
internal fun heliumFailoverTargetIfUnsupported(
  e: Throwable,
  primaryId: String,
): Pair<String, String>? {
  if (primaryId != GEMINI_HELIUM_MODEL) return null
  val msg = buildString {
    append(e.message.orEmpty())
    e.cause?.message?.let { append(' ').append(it) }
  }
  return heliumFailoverForFailure(primaryId, errorKindOf(e), msg)
}

internal fun heliumFailoverForFailure(
  primaryId: String,
  kind: GeminiErrorKind,
  message: String,
): Pair<String, String>? {
  if (primaryId != GEMINI_HELIUM_MODEL) return null
  val lower = message.lowercase()
  if ("app check" in lower || "attestation" in lower || "401" in lower || "403" in lower) return null
  if ("thinking" in lower && ("400" in lower || "invalid" in lower || "not supported" in lower)) {
    return GEMINI_FALLBACK_MODEL to "Gemini Helium chưa hỗ trợ tham số thinking trên dự án này"
  }
  val isNotFoundOrUnsupported = Regex("\\b404\\b").containsMatchIn(lower) ||
    "not found" in lower ||
    "is not supported" in lower ||
    "unsupported model" in lower ||
    "does not exist" in lower ||
    (Regex("\\b400\\b").containsMatchIn(lower) && (kind == GeminiErrorKind.SERVER || kind == GeminiErrorKind.OTHER || "invalid" in lower || "model" in lower))
  if (isNotFoundOrUnsupported) {
    return GEMINI_PRIMARY_MODEL to "Gemini Helium tạm chưa mở hoặc chưa hỗ trợ yêu cầu này trên dự án Firebase"
  }
  return null
}

internal fun mapGeminiTerminalException(e: Throwable): Throwable {
  if (e is CancellationException || e is AppError) return e
  val fullMsg = buildString {
    append(e.message.orEmpty())
    e.cause?.message?.let {
      if (it.isNotBlank() && it !in e.message.orEmpty()) append(" (").append(it).append(')')
    }
  }.trim()
  return mapGeminiFailureByKind(errorKindOf(e), fullMsg, e) ?: e
}

internal fun mapGeminiFailureByKind(
  kind: GeminiErrorKind,
  message: String,
  rawThrowable: Throwable,
): AppError? {
  val lower = message.lowercase()
  if (kind == GeminiErrorKind.QUOTA_EXCEEDED || QUOTA_PHRASES.any { it in lower }) {
    return AppError.QuotaExhausted(
      providerName = "Gemini",
      message = message.ifBlank { "Gemini đã chạm giới hạn lượt gọi tạm thời (429)." },
    )
  }
  if (
    kind == GeminiErrorKind.REQUEST_TIMEOUT ||
    kind == GeminiErrorKind.IO ||
    TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(lower) ||
    "unavailable" in lower ||
    "overloaded" in lower ||
    "high demand" in lower
  ) {
    val httpCode = when {
      "503" in lower -> 503
      "504" in lower -> 504
      "502" in lower -> 502
      else -> null
    }
    return AppError.Network(
      code = httpCode,
      message = message.ifBlank { "Kết nối Gemini bị gián đoạn hoặc quá tải tạm thời." },
      cause = rawThrowable,
    )
  }
  if (kind == GeminiErrorKind.UNKNOWN) {
    val detail = rawThrowable.cause?.message?.takeIf { it.isNotBlank() }
      ?: rawThrowable.cause?.let { it::class.simpleName }
    if (detail != null) {
      return AppError.Unknown(message = "Lỗi Gemini không xác định: $detail", cause = rawThrowable)
    }
  }
  return null
}

internal fun isMaxTokensFinishReason(reason: FinishReason?): Boolean =
  reason == FinishReason.MAX_TOKENS ||
    reason?.name?.contains("MAX_TOKENS", ignoreCase = true) == true

internal fun formatResponseStoppedMessage(reason: FinishReason?): String = when (reason) {
  FinishReason.SAFETY,
  FinishReason.IMAGE_SAFETY,
  -> "Phản hồi bị bộ lọc an toàn của Gemini tạm dừng (${reason.name})."
  FinishReason.RECITATION,
  FinishReason.IMAGE_RECITATION,
  -> "Phản hồi bị tạm dừng do trùng lặp nội dung tham chiếu (${reason.name})."
  FinishReason.BLOCKLIST,
  FinishReason.PROHIBITED_CONTENT,
  FinishReason.SPII,
  -> "Nội dung chạm giới hạn chính sách của Gemini (${reason.name})."
  FinishReason.MALFORMED_FUNCTION_CALL,
  FinishReason.UNEXPECTED_TOOL_CALL,
  FinishReason.TOO_MANY_TOOL_CALLS,
  -> "Gemini tạo lời gọi công cụ chưa hợp lệ (${reason.name}). Hãy thử lại."
  FinishReason.MISSING_THOUGHT_SIGNATURE,
  -> "Thiếu chữ ký suy luận (thought_signature) trong chuỗi gọi công cụ. Hãy thử lại."
  else -> "Gemini dừng phản hồi (${reason?.name ?: "không rõ"}). Hãy thử lại hoặc đổi mô hình."
}

/**
 * Selects a compatible (modelId, ThinkingLevel) pair for Firebase AI Logic.
 * - gemini-4-hydrogen rejects ThinkingLevel.MINIMAL with HTTP 400, so disableThinking routes
 *   to gemini-3.5-flash-lite with ThinkingLevel.MINIMAL instead.
 * - gemini-helium supports both ThinkingLevel.LOW and ThinkingLevel.MINIMAL directly.
 */
internal fun selectGeminiModelByDifficulty(
  requestedModelId: String,
  suggestHeavyModel: Boolean,
): String = when (requestedModelId) {
  GEMINI_HELIUM_MODEL -> GEMINI_HELIUM_MODEL
  GEMINI_FALLBACK_MODEL -> GEMINI_FALLBACK_MODEL
  GEMINI_AUTO_MODEL -> if (suggestHeavyModel) GEMINI_PRIMARY_MODEL else GEMINI_FALLBACK_MODEL
  else -> GEMINI_PRIMARY_MODEL
}

internal fun resolveGeminiModelAndThinking(
  requestedModelId: String,
  disableThinking: Boolean,
  preferredLevel: com.nexo.mailai.core.model.GeminiThinkingMode = com.nexo.mailai.core.model.GeminiThinkingMode.AUTO,
): Pair<String, ThinkingLevel> {
  val explicitLevel = when (preferredLevel) {
    com.nexo.mailai.core.model.GeminiThinkingMode.AUTO -> null
    com.nexo.mailai.core.model.GeminiThinkingMode.MINIMAL -> ThinkingLevel.MINIMAL
    com.nexo.mailai.core.model.GeminiThinkingMode.LOW -> ThinkingLevel.LOW
    com.nexo.mailai.core.model.GeminiThinkingMode.MEDIUM -> ThinkingLevel.MEDIUM
    com.nexo.mailai.core.model.GeminiThinkingMode.HIGH -> ThinkingLevel.HIGH
  }
  return when {
    requestedModelId == GEMINI_FALLBACK_MODEL ->
      GEMINI_FALLBACK_MODEL to if (disableThinking) ThinkingLevel.MINIMAL else (explicitLevel ?: ThinkingLevel.MINIMAL)
    requestedModelId == GEMINI_HELIUM_MODEL ->
      GEMINI_HELIUM_MODEL to if (disableThinking) ThinkingLevel.MINIMAL else (explicitLevel ?: ThinkingLevel.LOW)
    disableThinking ->
      GEMINI_FALLBACK_MODEL to ThinkingLevel.MINIMAL
    else ->
      // gemini-4-hydrogen rejects ThinkingLevel.MINIMAL with HTTP 400; clamp safely to LOW.
      GEMINI_PRIMARY_MODEL to (explicitLevel?.takeIf { it != ThinkingLevel.MINIMAL } ?: ThinkingLevel.LOW)
  }
}

/**
 * Rewrites historical tool-call turns into plain-text assistant/user messages whenever they
 * cannot be replayed natively with a valid `thought_signature` for [activeModelId] (e.g.
 * cross-model failover `gemini-helium -> gemini-3.5-flash-lite`, mid-chat model switch, or
 * resumed turns lacking signatures), preserving full tool outputs without triggering HTTP 400.
 */
internal fun rewriteUnsignedToolHistoryForModel(
  messages: List<LlmMessage>,
  activeModelId: String,
): List<LlmMessage> {
  val out = ArrayList<LlmMessage>(messages.size)
  var i = 0
  while (i < messages.size) {
    val msg = messages[i]
    val partCalls = msg.providerParts.filterIsInstance<ProviderTurnPart.ToolCall>()
    val hasToolCalls = msg.role == LlmRole.ASSISTANT && (msg.toolCalls.isNotEmpty() || partCalls.isNotEmpty())
    if (hasToolCalls) {
      i++
      val toolMsgs = mutableListOf<LlmMessage>()
      while (i < messages.size && messages[i].role == LlmRole.TOOL) {
        toolMsgs += messages[i++]
      }
      val firstSigPresent = if (partCalls.isNotEmpty()) {
        !partCalls.first().call.thoughtSignature.isNullOrEmpty()
      } else {
        !msg.toolCalls.firstOrNull()?.thoughtSignature.isNullOrEmpty()
      }
      val canPreserveNative = msg.sourceProvider == com.nexo.mailai.core.model.AiProviderId.GEMINI &&
        msg.sourceModelId == activeModelId &&
        firstSigPresent
      if (canPreserveNative) {
        out += msg
        out += toolMsgs
      } else {
        val callsToDescribe = if (partCalls.isNotEmpty()) partCalls.map { it.call } else msg.toolCalls
        val assistantSummary = buildString {
          if (msg.text.isNotBlank()) appendLine(msg.text.trimEnd())
          callsToDescribe.forEach { call ->
            append("[Đã gọi công cụ: ").append(call.name).append('(').append(call.argumentsJson.take(400)).append(")]\n")
          }
        }.trimEnd()
        if (assistantSummary.isNotBlank()) {
          out += msg.copy(
            text = assistantSummary,
            toolCalls = emptyList(),
            providerParts = emptyList(),
            sourceProvider = null,
            sourceModelId = null,
          )
        }
        val resultsSummary = buildString {
          toolMsgs.forEach { tm ->
            val tr = tm.toolResult ?: return@forEach
            val label = if (tr.isError) " (lỗi)" else ""
            append("[Kết quả công cụ ").append(tr.toolName).append(label).append("]\n").append(tr.output).append("\n\n")
          }
        }.trimEnd()
        if (resultsSummary.isNotBlank()) {
          out += LlmMessage(role = LlmRole.USER, text = resultsSummary)
        }
      }
    } else if (msg.role == LlmRole.TOOL) {
      i++
      val tr = msg.toolResult
      val text = if (tr != null) {
        val label = if (tr.isError) " (lỗi)" else ""
        "[Kết quả công cụ ${tr.toolName}$label]\n${tr.output}"
      } else {
        msg.text
      }
      if (text.isNotBlank()) {
        out += LlmMessage(role = LlmRole.USER, text = text)
      }
    } else {
      out += msg
      i++
    }
  }
  return out
}

/**
 * Watches a streaming call using chunk-inactivity and thinking-only thresholds instead of a
 * hard wall-clock cap, so actively streaming long answers are never cut off mid-sentence.
 */
internal suspend fun runStreamWithIdleTimeout(
  idleTimeoutMs: Long,
  thinkingOnlyTimeoutMs: Long?,
  pollIntervalMs: Long = 1_000L,
  nowMs: () -> Long = { System.currentTimeMillis() },
  block: suspend (onChunkActivity: () -> Unit, onVisibleOutput: () -> Unit) -> Unit,
) {
  val startMs = nowMs()
  val lastChunkMs = AtomicLong(startMs)
  val hasVisibleOutput = AtomicBoolean(false)
  val timeoutError = AtomicReference<TimeoutException?>(null)

  try {
    coroutineScope {
      val scope = this
      val watcher = launch {
        while (isActive) {
          delay(pollIntervalMs)
          val now = nowMs()
          if (now - lastChunkMs.get() >= idleTimeoutMs) {
            val err = TimeoutException("Mô hình không gửi dữ liệu mới quá ${idleTimeoutMs / 1000}s.")
            timeoutError.set(err)
            scope.cancel(CancellationException(err.message, err))
            break
          }
          if (thinkingOnlyTimeoutMs != null && !hasVisibleOutput.get() && now - startMs >= thinkingOnlyTimeoutMs) {
            val err = TimeoutException("Mô hình suy luận quá ${thinkingOnlyTimeoutMs / 1000}s chưa xuất câu trả lời.")
            timeoutError.set(err)
            scope.cancel(CancellationException(err.message, err))
            break
          }
        }
      }

      // Run block directly on the collector's coroutine so Flow.emit() preserves SafeCollector invariants.
      try {
        block(
          { lastChunkMs.set(nowMs()) },
          { hasVisibleOutput.set(true) },
        )
      } finally {
        watcher.cancel()
      }
    }
  } catch (e: CancellationException) {
    val timedOut = timeoutError.get()
    if (timedOut != null && currentCoroutineContext().isActive) {
      throw timedOut
    }
    throw e
  }
}
