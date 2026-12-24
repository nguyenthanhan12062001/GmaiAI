package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.ActionTier
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Meta-tool that loads deferred tool schemas on demand via exact `select:a,b` or keyword matching.
 * Returns a deterministic `Loaded tools: ...` line so [DeferredTools.loadedFromHistory] can replay it.
 */
internal object ToolSearchTool {
  private const val DEFAULT_MAX_RESULTS = 6

  val schema: ToolSchema = ToolSchema(
    name = DeferredTools.TOOL_SEARCH_NAME,
    description = "Load deferred tools into context. Use 'select:name1,name2' or keywords.",
    tier = ActionTier.READ_ONLY,
    parametersJson = buildJsonObject {
      put("type", "object")
      put("properties", buildJsonObject {
        put("query", buildJsonObject {
          put("type", "string")
          put("description", "'select:tool_a,tool_b' or search keywords.")
        })
        put("max_results", buildJsonObject {
          put("type", "integer")
          put("description", "Max tools to load (default 6).")
        })
      })
      put("required", buildJsonArray { add(JsonPrimitive("query")) })
    },
  )

  fun execute(availableTools: List<ToolSchema>, args: JsonObject): ToolExecutionResult {
    val query = args["query"]?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }.orEmpty().trim()
    if (query.isEmpty()) {
      return ToolExecutionResult(
        outputForModel = "Missing query. Use 'select:tool_name' or keywords.",
        previewForUi = "Thiếu từ khóa tìm công cụ",
        isError = true,
      )
    }
    val maxResults = (args["max_results"]?.jsonPrimitive?.intOrNull ?: DEFAULT_MAX_RESULTS).coerceIn(1, 15)
    val searchable = availableTools.filter { it.name != DeferredTools.TOOL_SEARCH_NAME }

    val matched: List<ToolSchema> = if (query.startsWith("select:", ignoreCase = true)) {
      val requested = query.substringAfter(':').split(',')
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }
      val byName = searchable.associateBy { it.name.lowercase() }
      val found = requested.mapNotNull { byName[it] }.distinctBy { it.name }.take(maxResults)
      if (found.isEmpty()) {
        val names = searchable.joinToString(", ") { it.name }
        return ToolExecutionResult(
          outputForModel = "No matching tool for '$query'. Available: $names",
          previewForUi = "Không tìm thấy công cụ",
          isError = true,
        )
      }
      found
    } else {
      val tokens = query.lowercase().split(Regex("[^a-z0-9_\\p{L}]+")).filter { it.length >= 2 }
      searchable
        .map { tool ->
          val haystack = "${tool.name} ${tool.description}".lowercase()
          val score = tokens.count { tok -> tok in haystack } +
            if (tool.name.lowercase().contains(query.lowercase())) 3 else 0
          tool to score
        }
        .filter { it.second > 0 }
        .sortedByDescending { it.second }
        .take(maxResults)
        .map { it.first }
    }

    if (matched.isEmpty()) {
      return ToolExecutionResult(
        outputForModel = "No deferred tools matched '$query'. Available: ${searchable.joinToString(", ") { it.name }}",
        previewForUi = "Không thấy công cụ phù hợp",
        isError = true,
      )
    }

    val loadedNames = matched.joinToString(", ") { it.name }
    val out = "${DeferredTools.LOADED_PREFIX} $loadedNames. Full schemas are now available for the next step."
    return ToolExecutionResult(
      outputForModel = out,
      previewForUi = "Đã nạp ${matched.size} công cụ: $loadedNames",
      fullOutput = out,
    )
  }
}
