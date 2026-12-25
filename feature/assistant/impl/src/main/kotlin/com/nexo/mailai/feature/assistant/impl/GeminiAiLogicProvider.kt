package com.nexo.mailai.feature.assistant.impl

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.GenerateContentResponse
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseStoppedException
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import java.security.MessageDigest
import java.util.concurrent.TimeoutException
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "GeminiAiLogicProvider"

/**
 * Firebase AI Logic provider with lazy model creation, explicit thinkingConfig,
 * recursive OpenAPI tool schemas, ResponseStoppedException(MAX_TOKENS) recovery,
 * and split-timeout failover (25s primary -> 35s fallback).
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
        id = GEMINI_HELIUM_MODEL,
        displayName = "Gemini Helium",
        provider = AiProviderId.GEMINI,
        supportsTools = true,
        isFree = true,
        description = "Mới · Nhanh, hỗ trợ Thinking Minimal/Low",
      ),
      AiModelInfo(
        id = GEMINI_AUTO_MODEL,
        displayName = "Gemini Tự động",
        provider = AiProviderId.GEMINI,
        supportsTools = true,
        isFree = true,
        description = "Tự chọn Flash-Lite cho việc nhanh, Hydrogen cho phân tích/nhiều bước",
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
    val (primaryId, primaryLevel) = resolveGeminiModelAndThinking(
      requestedModelId = request.modelId,
      disableThinking = request.disableThinking,
      preferredLevel = request.thinkingLevel,
    )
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

    var fallbackTargetId = GEMINI_FALLBACK_MODEL
    var fallbackThinking = ThinkingLevel.MINIMAL
    var emittedAnyOutput = false
    val (primaryIdleMs, primaryThinkingMs) = primaryTimeoutsForModel(primaryId, primaryLevel)
    try {
      runStreamWithIdleTimeout(
        idleTimeoutMs = primaryIdleMs,
        thinkingOnlyTimeoutMs = primaryThinkingMs,
      ) { onChunkActivity, onVisibleOutput ->
        streamFromModel(primaryModel, primaryContents) { event ->
          onChunkActivity()
          if (event is StreamEvent.TextDelta || event is StreamEvent.ToolCallComplete) {
            emittedAnyOutput = true
            onVisibleOutput()
          }
          emit(event)
        }
      }
      return@flow
    } catch (e: TimeoutException) {
      currentCoroutineContext().ensureActive()
      if (!canFailover || emittedAnyOutput) throw mapGeminiTerminalException(e)
      Log.w(TAG, "Primary model $primaryId stalled/timed out before visible output; failing over", e)
      emit(StreamEvent.ModelSwitched(primaryId, GEMINI_FALLBACK_MODEL, "Quá thời gian phản hồi"))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      val heliumFailover = if (!emittedAnyOutput) heliumFailoverTargetIfUnsupported(e, primaryId) else null
      if (heliumFailover != null) {
        fallbackTargetId = heliumFailover.first
        fallbackThinking = if (fallbackTargetId == GEMINI_PRIMARY_MODEL) ThinkingLevel.LOW else ThinkingLevel.MINIMAL
        Log.w(TAG, "Gemini Helium rejected request; failing over to $fallbackTargetId (${heliumFailover.second})", e)
        emit(StreamEvent.ModelSwitched(primaryId, fallbackTargetId, heliumFailover.second))
      } else {
        if (!canFailover || emittedAnyOutput || !isTransientAiFailure(e)) {
          val causeSummary = e.cause?.let { "${it::class.simpleName}: ${it.message}" } ?: "none"
          Log.e(TAG, "Gemini call failed (model=$primaryId, type=${e::class.simpleName}, cause=$causeSummary)", e)
          throw mapGeminiTerminalException(e)
        }
        Log.w(TAG, "Primary model $primaryId hit transient failure; failing over", e)
        emit(StreamEvent.ModelSwitched(primaryId, GEMINI_FALLBACK_MODEL, "Quá tải hoặc giới hạn tốc độ tạm thời"))
      }
    }

    // Re-build contents bound to fallbackTargetId so thoughtSignatures from primaryId are not replayed across models.
    val activeFallbackModel = if (fallbackTargetId == GEMINI_FALLBACK_MODEL) {
      fallbackModel
    } else {
      getOrCreateModel(fallbackTargetId, fallbackThinking, fullSystemPrompt, request.tools, request.maxOutputTokens)
    }
    val fallbackContents = buildContents(nonSystemMessages, fallbackTargetId)
    try {
      runStreamWithIdleTimeout(
        idleTimeoutMs = FALLBACK_IDLE_TIMEOUT_MS,
        thinkingOnlyTimeoutMs = null,
      ) { onChunkActivity, onVisibleOutput ->
        streamFromModel(activeFallbackModel, fallbackContents) { event ->
          onChunkActivity()
          if (event is StreamEvent.TextDelta || event is StreamEvent.ToolCallComplete) {
            onVisibleOutput()
          }
          emit(event)
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      val causeSummary = e.cause?.let { "${it::class.simpleName}: ${it.message}" } ?: "none"
      Log.e(TAG, "Gemini fallback failed (model=$fallbackTargetId, type=${e::class.simpleName}, cause=$causeSummary)", e)
      throw mapGeminiTerminalException(e)
    }
  }

  private suspend fun streamFromModel(
    model: GenerativeModel,
    contents: List<Content>,
    emitEvent: suspend (StreamEvent) -> Unit,
  ) {
    var lastUsage: LlmUsage? = null
    var truncatedByMaxTokens = false
    try {
      model.generateContentStream(contents).collect { chunk ->
        val (usage, truncated) = processResponseChunk(chunk, emitEvent)
        if (usage != null) lastUsage = usage
        if (truncated) truncatedByMaxTokens = true
      }
    } catch (stopped: ResponseStoppedException) {
      // CloudGenerativeModelProvider.validate() throws ResponseStoppedException for ANY finishReason != STOP,
      // including MAX_TOKENS on the final chunk. Flush that chunk's parts/usage before handling finishReason.
      val (usage, _) = processResponseChunk(stopped.response, emitEvent)
      if (usage != null) lastUsage = usage
      val reason = stopped.response.candidates.firstOrNull()?.finishReason
      if (isMaxTokensFinishReason(reason)) {
        truncatedByMaxTokens = true
      } else {
        lastUsage?.let { emitEvent(StreamEvent.Usage(it)) }
        throw IllegalStateException(formatResponseStoppedMessage(reason), stopped)
      }
    }
    if (truncatedByMaxTokens) {
      emitEvent(StreamEvent.Truncated("length"))
    }
    lastUsage?.let { emitEvent(StreamEvent.Usage(it)) }
    emitEvent(StreamEvent.Done)
  }

  private suspend fun processResponseChunk(
    chunk: GenerateContentResponse,
    emitEvent: suspend (StreamEvent) -> Unit,
  ): Pair<LlmUsage?, Boolean> {
    val firstCandidate = chunk.candidates.firstOrNull()
    val isMaxTokens = isMaxTokensFinishReason(firstCandidate?.finishReason)
    val candidateParts = firstCandidate?.content?.parts.orEmpty()
    if (candidateParts.isNotEmpty()) {
      candidateParts.forEachIndexed { idx, part ->
        when (part) {
          is TextPart -> {
            if (part.isThought) {
              if (part.text.isNotEmpty()) emitEvent(StreamEvent.ReasoningDelta(part.text))
            } else if (part.text.isNotEmpty()) {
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
    val usage = chunk.usageMetadata?.let { u ->
      val cached = runCatching { u.cachedContentTokenCount }.getOrNull()
      val thoughts = runCatching { u.thoughtsTokenCount }.getOrNull()
      // Keep outputTokens = candidatesTokenCount and reasoningTokens = thoughtsTokenCount separately
      // so UI totals never double-count reasoning tokens.
      LlmUsage(
        inputTokens = u.promptTokenCount ?: 0,
        outputTokens = u.candidatesTokenCount ?: 0,
        cachedInputTokens = cached ?: 0,
        cacheWriteTokens = 0,
        cacheReported = cached != null,
        reasoningTokens = thoughts,
      )
    }
    return usage to isMaxTokens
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
        includeThoughts = level != ThinkingLevel.MINIMAL
      }
    }
    val systemContent = if (systemPrompt.isNotBlank()) content { text(systemPrompt) } else null
    val toolDefs = if (tools.isNotEmpty()) {
      listOf(Tool.functionDeclarations(tools.sortedBy { it.name }.map(::toGeminiFunctionDeclaration)))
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

  @OptIn(PublicPreviewAPI::class)
  private fun buildContents(messages: List<LlmMessage>, activeModelId: String): List<Content> {
    val safeMessages = rewriteUnsignedToolHistoryForModel(messages, activeModelId)
    val raw = buildList {
      // Only attach FunctionResponsePart.id when the matching FunctionCallPart carries the same native id for this model.
      val nativeCallIds = safeMessages.asSequence()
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
      while (i < safeMessages.size) {
        val msg = safeMessages[i]
        when (msg.role) {
          LlmRole.SYSTEM -> i++
          LlmRole.USER -> {
            add(
              content("user") {
                text(msg.text.ifBlank { " " })
                msg.images.forEach { img ->
                  inlineData(img.bytes, img.mimeType)
                }
              },
            )
            i++
          }
          LlmRole.ASSISTANT -> {
            val preserveNative = msg.sourceProvider == AiProviderId.GEMINI && msg.sourceModelId == activeModelId
            val built = content("model") {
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
              } else if (preserveNative) {
                if (msg.text.isNotBlank()) text(msg.text)
                msg.toolCalls.forEach { call ->
                  part(toFunctionCallPart(call, preserveSignature = true))
                }
              } else {
                if (msg.text.isNotBlank()) text(msg.text)
                // Defensive: never emit an unsigned FunctionCallPart if a turn bypassed rewriting.
                msg.toolCalls.forEach { call ->
                  text("[Đã gọi công cụ: ${call.name}(${call.argumentsJson.take(400)})]")
                }
              }
            }
            if (built.parts.isNotEmpty()) {
              add(built)
            }
            i++
          }
          LlmRole.TOOL -> {
            // Group consecutive tool responses into a single 'user' Content (Gemini rejects role 'function').
            val toolResults = mutableListOf<LlmToolResult>()
            while (i < safeMessages.size && safeMessages[i].role == LlmRole.TOOL) {
              safeMessages[i].toolResult?.let { toolResults.add(it) }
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
    return sanitizeTurnsForGemini(raw)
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
}

/**
 * Ensures strict user/model turn alternation and prevents trailing `model` prefill turns
 * (explicitly rejected with HTTP 400 by `gemini-helium`).
 */
internal fun sanitizeTurnsForGemini(turns: List<Content>): List<Content> {
  val merged = mutableListOf<Content>()
  for (turn in turns) {
    if (turn.parts.isEmpty()) continue
    val role = turn.role ?: "user"
    val last = merged.lastOrNull()
    if (last != null && (last.role ?: "user") == role) {
      merged[merged.lastIndex] = content(role) {
        last.parts.forEach { part(it) }
        turn.parts.forEach { part(it) }
      }
    } else {
      merged.add(turn)
    }
  }
  while (merged.isNotEmpty() && merged.first().role == "model") {
    merged.removeAt(0)
  }
  while (merged.isNotEmpty() && merged.last().role == "model") {
    merged.removeAt(merged.lastIndex)
  }
  return merged
}
