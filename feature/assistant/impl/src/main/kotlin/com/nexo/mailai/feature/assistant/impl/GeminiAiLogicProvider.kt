package com.nexo.mailai.feature.assistant.impl

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.TextPart
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.model.AiModelInfo
import com.nexo.mailai.core.model.AiProviderId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "GeminiAiLogicProvider"
const val GEMINI_PRIMARY_MODEL = "gemini-4-hydrogen"
const val GEMINI_FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
  "unavailable",
  "overloaded",
  "high demand",
  "resource exhausted",
  "resource_exhausted",
  "quota",
  "rate limit",
  "too many requests",
  "deadline exceeded",
)

/**
 * Firebase AI Logic provider with lazy model creation, explicit thinkingConfig,
 * split-timeout failover (25s primary -> 35s fallback), and transparent error propagation.
 */
@Singleton
class GeminiAiLogicProvider @Inject constructor(
  private val json: Json,
) : LlmProvider {

  override val providerId: AiProviderId = AiProviderId.GEMINI

  private data class ModelCacheKey(
    val modelName: String,
    val level: ThinkingLevel,
    val systemPromptDigest: String,
    val toolNames: String,
    val maxOutputTokens: Int,
  )

  private val modelCacheLock = Any()
  private val modelCache = object : LinkedHashMap<ModelCacheKey, GenerativeModel>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ModelCacheKey, GenerativeModel>?): Boolean = size > 6
  }

  private fun getOrCreateModel(
    modelName: String,
    level: ThinkingLevel,
    systemPrompt: String,
    tools: List<ToolSchema>,
    maxOutputTokens: Int,
  ): GenerativeModel {
    val digest = sha256Short(systemPrompt)
    val toolNames = tools.asSequence().map { it.name }.sorted().joinToString(",")
    val key = ModelCacheKey(modelName, level, digest, toolNames, maxOutputTokens)
    synchronized(modelCacheLock) {
      modelCache[key]?.let { return it }
      return buildModel(modelName, level, systemPrompt, tools, maxOutputTokens).also {
        modelCache[key] = it
      }
    }
  }

  private fun sha256Short(input: String): String {
    if (input.isEmpty()) return "0"
    val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
    return bytes.take(12).joinToString("") { "%02x".format(it) } + ":${input.length}"
  }

  override suspend fun listModels(): Result<List<AiModelInfo>> = Result.success(
    listOf(
      AiModelInfo(
        id = GEMINI_PRIMARY_MODEL,
        displayName = "Gemini 4 Hydrogen",
        provider = AiProviderId.GEMINI,
        supportsTools = true,
        isFree = true,
        description = "Mặc định · Cân bằng tốc độ và suy luận (LOW)",
      ),
      AiModelInfo(
        id = GEMINI_FALLBACK_MODEL,
        displayName = "Gemini 3.5 Flash-Lite",
        provider = AiProviderId.GEMINI,
        supportsTools = true,
        isFree = true,
        description = "Siêu nhanh · Tự động dự phòng khi quá tải",
      ),
    ),
  )

  override fun stream(request: LlmRequest): Flow<StreamEvent> = flow {
    val primaryId = request.modelId.takeIf { it == GEMINI_FALLBACK_MODEL } ?: GEMINI_PRIMARY_MODEL
    val primaryLevel = if (request.disableThinking || primaryId == GEMINI_FALLBACK_MODEL) {
      ThinkingLevel.MINIMAL
    } else {
      ThinkingLevel.LOW
    }
    val canFailover = primaryId != GEMINI_FALLBACK_MODEL

    val normalized = CompatHistory.normalize(request.messages)
    val systemNotes = normalized
      .filter { it.role == LlmRole.SYSTEM && it.text.isNotBlank() }
      .map { it.text.trim() }
    val fullSystemPrompt = if (systemNotes.isEmpty()) {
      request.systemPrompt
    } else {
      buildString {
        if (request.systemPrompt.isNotBlank()) append(request.systemPrompt.trimEnd()).append("\n\n")
        append("[Notes recorded earlier in this conversation]\n")
        append(systemNotes.joinToString("\n\n"))
      }
    }
    val nonSystemMessages = ToolOutputPruner.pruneForHistory(
      normalized.filter { it.role != LlmRole.SYSTEM },
      keepRecentToolGroups = 2,
      maxOldChars = 400,
    )

    val primaryContents = buildContents(nonSystemMessages, primaryId)
    val primaryModel by lazy {
      getOrCreateModel(primaryId, primaryLevel, fullSystemPrompt, request.tools, request.maxOutputTokens)
    }
    val fallbackModel by lazy {
      getOrCreateModel(GEMINI_FALLBACK_MODEL, ThinkingLevel.MINIMAL, fullSystemPrompt, request.tools, request.maxOutputTokens)
    }

    var emittedAnyOutput = false
    try {
      withTimeout(PRIMARY_TIMEOUT_MS) {
        streamFromModel(primaryModel, primaryContents) { event ->
          if (event is StreamEvent.TextDelta || event is StreamEvent.ToolCallComplete) {
            emittedAnyOutput = true
          }
          emit(event)
        }
      }
      return@flow
    } catch (e: TimeoutCancellationException) {
      currentCoroutineContext().ensureActive()
      if (!canFailover || emittedAnyOutput) throw e
      Log.w(TAG, "Primary model $primaryId timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
      emit(StreamEvent.ModelSwitched(primaryId, GEMINI_FALLBACK_MODEL, "Quá thời gian phản hồi"))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (!canFailover || emittedAnyOutput || !isTransientAiFailure(e)) {
        Log.e(TAG, "Gemini call failed (non-transient or post-stream)", e)
        throw e
      }
      Log.w(TAG, "Primary model $primaryId hit transient failure; failing over", e)
      emit(StreamEvent.ModelSwitched(primaryId, GEMINI_FALLBACK_MODEL, "Quá tải hoặc giới hạn tốc độ tạm thời"))
    }

    // Re-build contents bound to GEMINI_FALLBACK_MODEL so thoughtSignatures from primaryId are not replayed across models.
    val fallbackContents = buildContents(nonSystemMessages, GEMINI_FALLBACK_MODEL)
    withTimeout(FALLBACK_TIMEOUT_MS) {
      streamFromModel(fallbackModel, fallbackContents) { event -> emit(event) }
    }
  }

  private suspend fun streamFromModel(
    model: GenerativeModel,
    contents: List<Content>,
    emitEvent: suspend (StreamEvent) -> Unit,
  ) {
    var lastUsage: LlmUsage? = null
    model.generateContentStream(contents).collect { chunk ->
      val candidateParts = chunk.candidates.firstOrNull()?.content?.parts.orEmpty()
      if (candidateParts.isNotEmpty()) {
        candidateParts.forEachIndexed { idx, part ->
          when (part) {
            is TextPart -> {
              if (!part.isThought && part.text.isNotEmpty()) {
                emitEvent(StreamEvent.TextDelta(part.text))
              }
              if (part.text.isNotEmpty() || part.isThought || !part.thoughtSignature.isNullOrEmpty()) {
                emitEvent(
                  StreamEvent.ProviderPartCaptured(
                    ProviderTurnPart.Text(
                      text = part.text,
                      isThought = part.isThought,
                      thoughtSignature = part.thoughtSignature,
                    ),
                  ),
                )
              }
            }
            is FunctionCallPart -> {
              val argsJson = argsToJsonObject(part.args).toString()
              val call = LlmToolCall(
                id = safeId("gem_${System.nanoTime()}_$idx"),
                name = part.name,
                argumentsJson = argsJson,
                providerCallId = part.id,
                isThought = part.isThought,
                thoughtSignature = part.thoughtSignature,
              )
              emitEvent(StreamEvent.ToolCallComplete(call))
            }
            else -> Unit
          }
        }
      } else {
        val delta = chunk.text
        if (!delta.isNullOrEmpty()) {
          emitEvent(StreamEvent.TextDelta(delta))
        }
        chunk.functionCalls.forEachIndexed { idx, call ->
          val argsJson = argsToJsonObject(call.args).toString()
          emitEvent(
            StreamEvent.ToolCallComplete(
              LlmToolCall(
                id = safeId("gem_${System.nanoTime()}_$idx"),
                name = call.name,
                argumentsJson = argsJson,
                providerCallId = call.id,
                isThought = call.isThought,
                thoughtSignature = call.thoughtSignature,
              ),
            ),
          )
        }
      }
      chunk.usageMetadata?.let { u ->
        val cached = runCatching { u.cachedContentTokenCount }.getOrNull()
        val thoughts = runCatching { u.thoughtsTokenCount }.getOrNull()
        // Keep outputTokens = candidatesTokenCount and reasoningTokens = thoughtsTokenCount separately
        // so UI totals never double-count reasoning tokens.
        lastUsage = LlmUsage(
          inputTokens = u.promptTokenCount ?: 0,
          outputTokens = u.candidatesTokenCount ?: 0,
          cachedInputTokens = cached ?: 0,
          cacheWriteTokens = 0,
          cacheReported = cached != null,
          reasoningTokens = thoughts,
        )
      }
    }
    lastUsage?.let { emitEvent(StreamEvent.Usage(it)) }
    emitEvent(StreamEvent.Done)
  }

  private fun buildModel(
    modelName: String,
    level: ThinkingLevel,
    systemPrompt: String,
    tools: List<ToolSchema>,
    maxOutputTokens: Int,
  ): GenerativeModel {
    val config = generationConfig {
      this.maxOutputTokens = maxOutputTokens
      thinkingConfig = thinkingConfig {
        thinkingLevel = level
      }
    }
    val systemContent = if (systemPrompt.isNotBlank()) content { text(systemPrompt) } else null
    val toolDefs = if (tools.isNotEmpty()) {
      listOf(Tool.functionDeclarations(tools.sortedBy { it.name }.map(::toFunctionDeclaration)))
    } else {
      null
    }
    return Firebase.ai.generativeModel(
      modelName = modelName,
      generationConfig = config,
      systemInstruction = systemContent,
      tools = toolDefs,
    )
  }

  private fun toFunctionDeclaration(schema: ToolSchema): FunctionDeclaration {
    val props = schema.parametersJson["properties"]?.jsonObject.orEmpty()
    val requiredSet = schema.parametersJson["required"]?.jsonArray
      ?.mapNotNull { it.jsonPrimitive.contentOrNull }
      ?.toSet()
      .orEmpty()

    val paramsMap = props.mapValues { (_, rawDef) ->
      val obj = rawDef.jsonObject
      val desc = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
      when (obj["type"]?.jsonPrimitive?.contentOrNull) {
        "integer" -> Schema.integer(description = desc)
        "boolean" -> Schema.boolean(description = desc)
        "array" -> Schema.array(Schema.string(), description = desc)
        else -> Schema.string(description = desc)
      }
    }
    val optionalParams = paramsMap.keys.filter { it !in requiredSet }
    return FunctionDeclaration(
      name = schema.name,
      description = schema.description,
      parameters = paramsMap,
      optionalParameters = optionalParams,
    )
  }

  @OptIn(PublicPreviewAPI::class)
  private fun buildContents(messages: List<LlmMessage>, activeModelId: String): List<Content> = buildList {
    // Only attach FunctionResponsePart.id when the matching FunctionCallPart carries the same native id for this model.
    val nativeCallIds = messages.asSequence()
      .filter {
        it.role == LlmRole.ASSISTANT &&
          it.sourceProvider == AiProviderId.GEMINI &&
          it.sourceModelId == activeModelId
      }
      .flatMap { msg ->
        if (msg.providerParts.isNotEmpty()) {
          msg.providerParts.asSequence().filterIsInstance<ProviderTurnPart.ToolCall>().mapNotNull { it.call.providerCallId }
        } else {
          msg.toolCalls.asSequence().mapNotNull { it.providerCallId }
        }
      }
      .toSet()

    var i = 0
    while (i < messages.size) {
      val msg = messages[i]
      when (msg.role) {
        LlmRole.SYSTEM -> i++
        LlmRole.USER -> {
          add(content("user") { text(msg.text.ifBlank { " " }) })
          i++
        }
        LlmRole.ASSISTANT -> {
          val preserveNative = msg.sourceProvider == AiProviderId.GEMINI && msg.sourceModelId == activeModelId
          add(
            content("model") {
              if (preserveNative && msg.providerParts.isNotEmpty()) {
                msg.providerParts.forEach { p ->
                  when (p) {
                    is ProviderTurnPart.Text -> {
                      if (p.isThought || !p.thoughtSignature.isNullOrEmpty()) {
                        part(TextPart.createWithThinking(p.text, p.isThought, p.thoughtSignature))
                      } else if (p.text.isNotEmpty()) {
                        text(p.text)
                      }
                    }
                    is ProviderTurnPart.ToolCall -> {
                      part(toFunctionCallPart(p.call, preserveSignature = true))
                    }
                  }
                }
              } else {
                if (msg.text.isNotBlank()) text(msg.text)
                msg.toolCalls.forEach { call ->
                  part(toFunctionCallPart(call, preserveSignature = false))
                }
              }
            },
          )
          i++
        }
        LlmRole.TOOL -> {
          // Group consecutive tool responses into a single 'user' Content (Gemini rejects role 'function').
          val toolResults = mutableListOf<LlmToolResult>()
          while (i < messages.size && messages[i].role == LlmRole.TOOL) {
            messages[i].toolResult?.let { toolResults.add(it) }
            i++
          }
          if (toolResults.isNotEmpty()) {
            add(
              content("user") {
                toolResults.forEach { tr ->
                  val responseObj = buildJsonObject {
                    put("result", JsonPrimitive(tr.output))
                    put("isError", JsonPrimitive(tr.isError))
                  }
                  val matchedNativeId = tr.providerCallId?.takeIf { it in nativeCallIds }
                  if (matchedNativeId != null) {
                    part(FunctionResponsePart(tr.toolName, responseObj, matchedNativeId))
                  } else {
                    part(FunctionResponsePart(tr.toolName, responseObj))
                  }
                }
              },
            )
          }
        }
      }
    }
  }

  @OptIn(PublicPreviewAPI::class)
  private fun toFunctionCallPart(call: LlmToolCall, preserveSignature: Boolean): FunctionCallPart {
    val args = runCatching { json.parseToJsonElement(call.argumentsJson).jsonObject }.getOrNull().orEmpty()
    return if (preserveSignature && (call.isThought || !call.thoughtSignature.isNullOrEmpty())) {
      FunctionCallPart.createWithThinking(
        name = call.name,
        args = args,
        id = call.providerCallId,
        isThought = call.isThought,
        thoughtSignature = call.thoughtSignature,
      )
    } else if (preserveSignature && call.providerCallId != null) {
      FunctionCallPart(call.name, args, call.providerCallId)
    } else {
      FunctionCallPart(call.name, args)
    }
  }

  private fun argsToJsonObject(args: Map<String, JsonElement>): JsonObject =
    buildJsonObject {
      args.forEach { (k, v) -> put(k, v) }
    }

  private fun isTransientAiFailure(e: Exception): Boolean {
    if (e is RequestTimeoutException || e is QuotaExceededException) return true
    if (e is ServerException) {
      val message = e.message.orEmpty().lowercase()
      if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
        return false
      }
      return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
        TRANSIENT_PHRASES.any { it in message }
    }
    return false
  }
}
