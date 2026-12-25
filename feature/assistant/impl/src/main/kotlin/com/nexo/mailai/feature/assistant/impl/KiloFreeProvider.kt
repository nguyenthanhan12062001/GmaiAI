package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.common.AppError
import com.nexo.mailai.core.network.ApiException
import com.nexo.mailai.core.network.HarnessFreeLimit
import com.nexo.mailai.core.network.RetryPolicy
import com.nexo.mailai.core.network.SseStreamReader
import com.nexo.mailai.core.network.jsonArrayOrAbsent
import com.nexo.mailai.core.network.jsonObjectOrAbsent
import com.nexo.mailai.core.network.parseOpenAiChunkError
import com.nexo.mailai.core.network.primitiveOrAbsent
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeoutException
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

const val KILO_BASE_URL = "https://api.kilo.ai/api/gateway"
const val KILO_DEFAULT_MODEL = "kilo-auto/free"
private const val KILO_STREAM_IDLE_TIMEOUT_MS = 35_000L

/**
 * Pure OpenAI-compatible SSE chunk parser/accumulator for Kilo Free Gateway:
 * - Merges tool_calls when gateways rotate `id` on name-less argument fragments
 * - Supports `delta.content` as string or JsonArray of text parts, and streams `<think>...</think>` into ReasoningDelta
 * - Replaces (instead of appending) when `function.arguments` is a JsonObject snapshot
 * - Clears accumulators on in-band error chunks or `finish_reason == "error"`
 */
internal class KiloChunkParser {
  private enum class ThinkTagState { CHECKING_START, IN_THINK, NORMAL_TEXT }

  private val toolAccumulators = LinkedHashMap<String, Triple<StringBuilder, StringBuilder, StringBuilder>>()
  private val indexToId = HashMap<Int, String>()
  private var thinkState = ThinkTagState.CHECKING_START
  private val thinkTagBuf = StringBuilder()
  var lastUsage: LlmUsage? = null
    private set

  fun feed(chunk: JsonElement): List<StreamEvent> {
    parseOpenAiChunkError(chunk)?.let { err ->
      clear()
      throw err
    }
    val obj = chunk.jsonObjectOrAbsent() ?: return emptyList()
    val events = mutableListOf<StreamEvent>()

    obj["usage"]?.jsonObjectOrAbsent()?.let { u ->
      val input = u["prompt_tokens"]?.primitiveOrAbsent()?.intOrNull
        ?: u["input_tokens"]?.primitiveOrAbsent()?.intOrNull
      val output = u["completion_tokens"]?.primitiveOrAbsent()?.intOrNull
        ?: u["output_tokens"]?.primitiveOrAbsent()?.intOrNull
      val promptDetails = u["prompt_tokens_details"]?.jsonObjectOrAbsent()
        ?: u["input_tokens_details"]?.jsonObjectOrAbsent()
      val cached = promptDetails?.get("cached_tokens")?.primitiveOrAbsent()?.intOrNull
        ?: promptDetails?.get("cache_read_input_tokens")?.primitiveOrAbsent()?.intOrNull
        ?: promptDetails?.get("cache_read_tokens")?.primitiveOrAbsent()?.intOrNull
        ?: promptDetails?.get("cached_prompt_tokens")?.primitiveOrAbsent()?.intOrNull
        ?: promptDetails?.get("cached_tokens_count")?.primitiveOrAbsent()?.intOrNull
        ?: promptDetails?.get("prompt_cache_hit_tokens")?.primitiveOrAbsent()?.intOrNull
        ?: u["prompt_cache_hit_tokens"]?.primitiveOrAbsent()?.intOrNull
        ?: u["cache_read_input_tokens"]?.primitiveOrAbsent()?.intOrNull
        ?: u["cache_read_tokens"]?.primitiveOrAbsent()?.intOrNull
        ?: u["cached_tokens"]?.primitiveOrAbsent()?.intOrNull
        ?: u["cached_prompt_tokens"]?.primitiveOrAbsent()?.intOrNull
        ?: u["prompt_cached_tokens"]?.primitiveOrAbsent()?.intOrNull
        ?: u["cache_hit_tokens"]?.primitiveOrAbsent()?.intOrNull
        ?: u["cachedContentTokenCount"]?.primitiveOrAbsent()?.intOrNull
      val cacheWrite = promptDetails?.get("cache_creation_input_tokens")?.primitiveOrAbsent()?.intOrNull
        ?: promptDetails?.get("cache_write_tokens")?.primitiveOrAbsent()?.intOrNull
        ?: promptDetails?.get("cache_creation_tokens")?.primitiveOrAbsent()?.intOrNull
        ?: u["cache_creation_input_tokens"]?.primitiveOrAbsent()?.intOrNull
        ?: u["cache_write_tokens"]?.primitiveOrAbsent()?.intOrNull
        ?: u["prompt_cache_write_tokens"]?.primitiveOrAbsent()?.intOrNull
        ?: u["cache_creation_tokens"]?.primitiveOrAbsent()?.intOrNull
        ?: 0
      val reasoning = (u["completion_tokens_details"] ?: u["output_tokens_details"])
        ?.jsonObjectOrAbsent()?.get("reasoning_tokens")?.primitiveOrAbsent()?.intOrNull
      if (input != null || output != null) {
        lastUsage = LlmUsage(
          inputTokens = input ?: 0,
          outputTokens = output ?: 0,
          cachedInputTokens = cached ?: 0,
          cacheWriteTokens = cacheWrite,
          cacheReported = cached != null,
          reasoningTokens = reasoning,
        )
      }
    }

    val choice = obj["choices"]?.jsonArrayOrAbsent()?.firstOrNull().jsonObjectOrAbsent() ?: return events
    val delta = choice["delta"]?.jsonObjectOrAbsent()

    val reasoningEl = delta?.get("reasoning_content") ?: delta?.get("reasoning")
    if (reasoningEl is JsonPrimitive && reasoningEl.isString && reasoningEl.content.isNotEmpty()) {
      events += StreamEvent.ReasoningDelta(reasoningEl.content)
    } else {
      delta?.get("reasoning_details")?.jsonArrayOrAbsent()?.let { details ->
        val text = details.joinToString("") { item ->
          val itemObj = item.jsonObjectOrAbsent()
          itemObj?.get("text")?.primitiveOrAbsent()?.contentOrNull
            ?: itemObj?.get("summary")?.primitiveOrAbsent()?.contentOrNull
            ?: ""
        }
        if (text.isNotEmpty()) events += StreamEvent.ReasoningDelta(text)
      }
    }

    delta?.get("content")?.let { content ->
      when {
        content is JsonNull -> Unit
        content is JsonPrimitive && content.isString && content.content.isNotEmpty() -> {
          processContentChunk(content.content, events)
        }
        content is JsonArray -> {
          val text = content.joinToString("") { part ->
            (part as? JsonObject)?.get("text")?.primitiveOrAbsent()?.contentOrNull.orEmpty()
          }
          if (text.isNotEmpty()) processContentChunk(text, events)
        }
      }
    }

    delta?.get("tool_calls")?.jsonArrayOrAbsent()?.forEach { tcEl ->
      val tc = tcEl.jsonObjectOrAbsent() ?: return@forEach
      val index = tc["index"]?.primitiveOrAbsent()?.intOrNull ?: 0
      val newId = tc["id"]?.primitiveOrAbsent()?.contentOrNull?.takeIf { it.isNotBlank() }
      val fn = tc["function"]?.jsonObjectOrAbsent()
      val hasName = fn?.get("name")?.primitiveOrAbsent()?.contentOrNull?.isNotBlank() == true
      val open = indexToId[index] ?: "idx_$index".takeIf { it in toolAccumulators }
      val key = when {
        newId == null -> open ?: "idx_$index"
        newId in toolAccumulators -> newId.also { indexToId[index] = it }
        !hasName && open != null && toolAccumulators[open]?.second?.isNotEmpty() == true -> open
        else -> newId.also { indexToId[index] = it }
      }
      val entry = toolAccumulators.getOrPut(key) {
        Triple(StringBuilder(newId ?: safeId("kilo_call_$index")), StringBuilder(), StringBuilder())
      }
      if (newId != null && entry.first.isEmpty()) entry.first.append(newId)
      if (fn != null) {
        fn["name"]?.primitiveOrAbsent()?.contentOrNull?.let { entry.second.append(it) }
        when (val arguments = fn["arguments"]) {
          is JsonPrimitive -> arguments.contentOrNull?.let { entry.third.append(it) }
          is JsonObject -> {
            entry.third.setLength(0)
            entry.third.append(arguments.toString())
          }
          null -> Unit
          else -> {
            clear()
            throw AppError.Unknown("Gateway trả về định dạng arguments không hợp lệ.")
          }
        }
      }
    }

    val finishReason = choice["finish_reason"]?.primitiveOrAbsent()?.contentOrNull?.lowercase()
    if (finishReason == "error") {
      clear()
      throw ApiException(502, "Gateway kết thúc stream với finish_reason=error")
    } else if (finishReason == "length") {
      events += StreamEvent.Truncated("length")
    }
    return events
  }

  fun flushContentTail(): List<StreamEvent> {
    if (thinkTagBuf.isEmpty()) return emptyList()
    val tail = thinkTagBuf.toString()
    thinkTagBuf.setLength(0)
    val ev = if (thinkState == ThinkTagState.IN_THINK) {
      StreamEvent.ReasoningDelta(tail)
    } else {
      StreamEvent.TextDelta(tail)
    }
    thinkState = ThinkTagState.NORMAL_TEXT
    return listOf(ev)
  }

  fun drainToolCalls(): List<LlmToolCall> {
    val calls = toolAccumulators.values.mapNotNull { (idBuf, nameBuf, argsBuf) ->
      val name = nameBuf.toString().trim()
      if (name.isEmpty()) null
      else LlmToolCall(
        id = safeId(idBuf.toString().ifBlank { "kilo_call" }),
        name = name,
        argumentsJson = argsBuf.toString().ifBlank { "{}" },
      )
    }
    clear()
    return calls
  }

  fun clear() {
    toolAccumulators.clear()
    indexToId.clear()
    thinkState = ThinkTagState.CHECKING_START
    thinkTagBuf.setLength(0)
  }

  private fun processContentChunk(chunk: String, out: MutableList<StreamEvent>) {
    when (thinkState) {
      ThinkTagState.NORMAL_TEXT -> out += StreamEvent.TextDelta(chunk)
      ThinkTagState.IN_THINK -> processInThink(chunk, out)
      ThinkTagState.CHECKING_START -> {
        thinkTagBuf.append(chunk)
        val raw = thinkTagBuf.toString()
        val trimmed = raw.trimStart()
        when {
          trimmed.isEmpty() -> {
            if (raw.length > 32) {
              thinkTagBuf.setLength(0)
              thinkState = ThinkTagState.NORMAL_TEXT
              out += StreamEvent.TextDelta(raw)
            }
          }
          trimmed.startsWith("<think>", ignoreCase = true) -> {
            thinkTagBuf.setLength(0)
            thinkState = ThinkTagState.IN_THINK
            val after = trimmed.substring(7)
            if (after.isNotEmpty()) processInThink(after, out)
          }
          "<think>".startsWith(trimmed, ignoreCase = true) -> Unit
          else -> {
            thinkTagBuf.setLength(0)
            thinkState = ThinkTagState.NORMAL_TEXT
            out += StreamEvent.TextDelta(raw)
          }
        }
      }
    }
  }

  private fun processInThink(chunk: String, out: MutableList<StreamEvent>) {
    thinkTagBuf.append(chunk)
    val s = thinkTagBuf.toString()
    val closeIdx = s.indexOf("</think>", ignoreCase = true)
    if (closeIdx >= 0) {
      val thought = s.substring(0, closeIdx)
      if (thought.isNotEmpty()) out += StreamEvent.ReasoningDelta(thought)
      val rest = s.substring(closeIdx + "</think>".length)
      thinkTagBuf.setLength(0)
      thinkState = ThinkTagState.NORMAL_TEXT
      if (rest.isNotEmpty()) out += StreamEvent.TextDelta(rest)
      return
    }
    val lastLt = s.lastIndexOf('<')
    if (lastLt >= 0 && s.length - lastLt < "</think>".length && "</think>".startsWith(s.substring(lastLt), ignoreCase = true)) {
      if (lastLt > 0) out += StreamEvent.ReasoningDelta(s.substring(0, lastLt))
      thinkTagBuf.setLength(0)
      thinkTagBuf.append(s.substring(lastLt))
    } else {
      if (s.isNotEmpty()) out += StreamEvent.ReasoningDelta(s)
      thinkTagBuf.setLength(0)
    }
  }
}

/**
 * Optional Kilo Free Gateway provider (OpenAI-compatible SSE).
 * Strictly filters /models to free pricing + tools support, uses SseStreamReader,
 * accumulates parallel tool_calls with fragment-id recovery, and separates retryable 429 vs hourly quota.
 */
@Singleton
class KiloFreeProvider @Inject constructor(
  private val httpClient: OkHttpClient,
  @Named("sse") private val sseClient: OkHttpClient,
  private val json: Json,
  private val dispatchers: AppDispatchers,
) : LlmProvider {

  override val providerId: AiProviderId = AiProviderId.KILO_FREE

  @Volatile private var cachedFreeModels: List<AiModelInfo> = emptyList()

  override suspend fun listModels(): Result<List<AiModelInfo>> = withContext(dispatchers.io) {
    runCatchingCancellable {
      val req = Request.Builder()
        .url("$KILO_BASE_URL/models")
        .header("Accept", "application/json")
        .get()
        .build()
      httpClient.newCall(req).execute().use { res ->
        val raw = res.body?.string().orEmpty()
        if (!res.isSuccessful) {
          throw ApiException(res.code, raw.ifBlank { res.message }, res.header("Retry-After")?.toLongOrNull())
        }
        val root = json.parseToJsonElement(raw).jsonObjectOrAbsent()
        val data = root?.get("data")?.jsonArrayOrAbsent().orEmpty()
        val parsed = data.mapNotNull { el ->
          val obj = el.jsonObjectOrAbsent() ?: return@mapNotNull null
          val id = obj["id"]?.primitiveOrAbsent()?.contentOrNull ?: return@mapNotNull null
          val pricing = obj["pricing"]?.jsonObjectOrAbsent()
          val promptPrice = pricing?.get("prompt")?.primitiveOrAbsent()?.contentOrNull?.toDoubleOrNull()
            ?: pricing?.get("prompt")?.primitiveOrAbsent()?.doubleOrNull
            ?: -1.0
          val completionPrice = pricing?.get("completion")?.primitiveOrAbsent()?.contentOrNull?.toDoubleOrNull()
            ?: pricing?.get("completion")?.primitiveOrAbsent()?.doubleOrNull
            ?: -1.0
          val isFree = (promptPrice == 0.0 && completionPrice == 0.0) ||
            id.endsWith(":free", ignoreCase = true) ||
            id.contains("/free", ignoreCase = true) ||
            id == KILO_DEFAULT_MODEL
          if (!isFree) return@mapNotNull null
          val supportedParams = obj["supported_parameters"]?.jsonArrayOrAbsent()
            ?.mapNotNull { it.primitiveOrAbsent()?.contentOrNull }
            .orEmpty()
          val supportsTools = "tools" in supportedParams || id == KILO_DEFAULT_MODEL
          AiModelInfo(
            id = id,
            displayName = obj["name"]?.primitiveOrAbsent()?.contentOrNull ?: id,
            provider = AiProviderId.KILO_FREE,
            supportsTools = supportsTools,
            isFree = true,
            contextWindow = obj["context_length"]?.primitiveOrAbsent()?.intOrNull,
            description = obj["description"]?.primitiveOrAbsent()?.contentOrNull.orEmpty().take(120),
          )
        }.sortedWith(
          compareByDescending<AiModelInfo> { it.id == KILO_DEFAULT_MODEL }
            .thenByDescending { it.supportsTools }
            .thenByDescending { it.id.contains("nemotron", ignoreCase = true) || it.id.contains("nvidia", ignoreCase = true) }
            .thenBy { it.displayName.lowercase() },
        )
        val withDefault = if (parsed.any { it.id == KILO_DEFAULT_MODEL }) {
          parsed
        } else {
          listOf(
            AiModelInfo(
              id = KILO_DEFAULT_MODEL,
              displayName = "Kilo Auto Free",
              provider = AiProviderId.KILO_FREE,
              supportsTools = true,
              isFree = true,
              description = "Auto-router chọn model miễn phí hỗ trợ tool calling",
            ),
          ) + parsed
        }
        cachedFreeModels = withDefault
        withDefault
      }
    }
  }

  /** Falls back safely to kilo-auto/free if a saved model is no longer in the free+tools catalog. */
  fun sanitizeModelId(requestedId: String): String {
    if (requestedId.isBlank()) return KILO_DEFAULT_MODEL
    if (cachedFreeModels.isEmpty()) return requestedId
    return if (cachedFreeModels.any { it.id == requestedId }) requestedId else KILO_DEFAULT_MODEL
  }

  fun contextWindowFor(modelId: String): Int? =
    cachedFreeModels.firstOrNull { it.id == modelId }?.contextWindow

  override fun stream(request: LlmRequest): Flow<StreamEvent> = flow {
    val modelId = sanitizeModelId(request.modelId)
    var effectiveMaxTokens = request.maxOutputTokens

    var attempt = 0
    var emittedAny = false
    while (true) {
      attempt++
      val payload = buildRequestBody(request.copy(maxOutputTokens = effectiveMaxTokens), modelId)
      val httpReq = Request.Builder()
        .url("$KILO_BASE_URL/chat/completions")
        .header("Content-Type", "application/json")
        .header("Accept", "text/event-stream")
        .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        .build()

      val parser = KiloChunkParser()
      try {
        runStreamWithIdleTimeout(
          idleTimeoutMs = KILO_STREAM_IDLE_TIMEOUT_MS,
          thinkingOnlyTimeoutMs = null,
        ) { onChunkActivity, onVisibleOutput ->
          SseStreamReader.sseJson(sseClient, httpReq).collect { chunk ->
            onChunkActivity()
            parser.feed(chunk).forEach { ev ->
              if (ev is StreamEvent.TextDelta || ev is StreamEvent.ToolCallComplete) {
                emittedAny = true
                onVisibleOutput()
              }
              emit(ev)
            }
          }
        }

        parser.flushContentTail().forEach { ev ->
          if (ev is StreamEvent.TextDelta) emittedAny = true
          emit(ev)
        }
        parser.drainToolCalls().forEach { call ->
          emittedAny = true
          emit(StreamEvent.ToolCallComplete(call))
        }
        parser.lastUsage?.let { emit(StreamEvent.Usage(it)) }
        emit(StreamEvent.Done)
        return@flow
      } catch (e: ApiException) {
        parser.clear()
        val classified = HarnessFreeLimit.classify(e.code, e.errorCode, e.message, e.retryAfterSeconds)
        if (classified is AppError.QuotaExhausted) {
          throw classified
        }
        // Some free models cap max_tokens at 4096/2048 and reject 8192 with HTTP 400.
        if (!emittedAny && e.code == 400 && isMaxTokensRejected(e.message) && effectiveMaxTokens > 2_048) {
          effectiveMaxTokens = if (effectiveMaxTokens > 4_096) 4_096 else 2_048
          continue
        }
        val canRetry = !emittedAny && RetryPolicy.isRetryable(e, e.message, e.code)
        val maxAttempts = if (e.code == 429) RetryPolicy.FREE_RATE_RETRIES else RetryPolicy.MAX_RETRIES
        if (!canRetry || attempt > maxAttempts) {
          throw classified ?: e
        }
        delay(
          if (e.code == 429) RetryPolicy.freeRateDelayMs(attempt, e.retryAfterSeconds)
          else RetryPolicy.delayMs(attempt),
        )
      } catch (e: TimeoutException) {
        parser.clear()
        if (emittedAny || attempt > RetryPolicy.MAX_RETRIES) {
          throw AppError.Network(message = e.message ?: "Kilo Free không gửi dữ liệu mới quá lâu.", cause = e)
        }
        delay(RetryPolicy.delayMs(attempt))
      } catch (e: IOException) {
        parser.clear()
        val canRetry = !emittedAny && RetryPolicy.isRetryable(e, e.message)
        if (!canRetry || attempt > RetryPolicy.MAX_RETRIES) {
          throw e
        }
        delay(RetryPolicy.delayMs(attempt))
      }
    }
  }

  private fun isMaxTokensRejected(message: String): Boolean {
    val lower = message.lowercase()
    return ("max_tokens" in lower || "max_completion_tokens" in lower || "max_output_tokens" in lower) &&
      ("exceed" in lower || "maximum" in lower || "too large" in lower || "must be" in lower || "invalid" in lower || "limit" in lower)
  }

  internal fun buildRequestBody(request: LlmRequest, modelId: String): JsonObject = buildJsonObject {
    put("model", modelId)
    put("stream", true)
    put("stream_options", buildJsonObject { put("include_usage", true) })
    put("max_tokens", request.maxOutputTokens)
    // Sticky cache routing hints gated by PromptCachePolicy so gateways that reject unknown fields never 400.
    if (request.cacheKey != null && PromptCachePolicy.supportsKey(KILO_BASE_URL)) {
      val cleanKey = request.cacheKey.take(64)
      put("prompt_cache_key", cleanKey)
      put("user", "pc_$cleanKey")
    }

    val normalized = CompatHistory.normalize(request.messages)
    val systemNotes = normalized
      .filter { it.role == LlmRole.SYSTEM && it.text.isNotBlank() }
      .map { it.text.trim() }
    val baseSystemPrompt = if (systemNotes.isEmpty()) {
      request.systemPrompt
    } else {
      buildString {
        if (request.systemPrompt.isNotBlank()) append(request.systemPrompt.trimEnd()).append("\n\n")
        append("[Notes recorded earlier in this conversation]\n")
        append(systemNotes.joinToString("\n\n"))
      }
    }
    val fullSystemPrompt = if (request.disableThinking) {
      buildString {
        if (baseSystemPrompt.isNotBlank()) append(baseSystemPrompt.trimEnd()).append("\n\n")
        append("[Direct Answer Mode] Do not write long chain-of-thought reasoning. Output the final answer directly and concisely right away.")
      }
    } else {
      baseSystemPrompt
    }
    val history = ToolOutputPruner.pruneForHistory(
      normalized.filter { it.role != LlmRole.SYSTEM },
      keepRecentToolGroups = 2,
      maxOldChars = 400,
    )

    put(
      "messages",
      buildJsonArray {
        if (fullSystemPrompt.isNotBlank()) {
          add(buildJsonObject {
            put("role", "system")
            put("content", fullSystemPrompt)
          })
        }
        history.forEach { msg ->
          when (msg.role) {
            LlmRole.SYSTEM -> Unit
            LlmRole.USER -> add(buildJsonObject {
              put("role", "user")
              val textWithImageNote = if (msg.images.isNotEmpty()) {
                val labels = msg.images.joinToString(", ") { it.label.ifBlank { it.mimeType } }
                "${msg.text}\n\n[Lưu ý hệ thống: Người dùng có đính kèm ${msg.images.size} ảnh ($labels), nhưng Kilo Free hiện không hỗ trợ đọc ảnh trực tiếp. Hãy đề nghị người dùng chuyển sang Gemini nếu cần phân tích hình ảnh.]".trim()
              } else {
                msg.text
              }
              put("content", textWithImageNote)
            })
            LlmRole.ASSISTANT -> add(buildJsonObject {
              put("role", "assistant")
              put("content", msg.text)
              if (msg.toolCalls.isNotEmpty()) {
                put(
                  "tool_calls",
                  buildJsonArray {
                    msg.toolCalls.forEach { call ->
                      add(buildJsonObject {
                        put("id", call.id)
                        put("type", "function")
                        put("function", buildJsonObject {
                          put("name", call.name)
                          put("arguments", call.argumentsJson)
                        })
                      })
                    }
                  },
                )
              }
            })
            LlmRole.TOOL -> {
              val tr = msg.toolResult ?: return@forEach
              add(buildJsonObject {
                put("role", "tool")
                put("tool_call_id", tr.callId)
                put("content", tr.output)
              })
            }
          }
        }
      },
    )
    if (request.tools.isNotEmpty()) {
      put(
        "tools",
        buildJsonArray {
          request.tools.sortedBy { it.name }.forEach { t ->
            add(buildJsonObject {
              put("type", "function")
              put("function", buildJsonObject {
                put("name", t.name)
                put("description", t.description)
                put("parameters", t.parametersJson)
              })
            })
          }
        },
      )
    }
  }
}
