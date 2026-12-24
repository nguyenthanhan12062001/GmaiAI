package com.nexo.mailai.feature.assistant.impl

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Optional session routing hints (`prompt_cache_key`, `user`) are endpoint-specific,
 * not a universal OpenAI-compatible capability.
 * Ported from AndroidHarness PromptCachePolicy.
 */
internal object PromptCachePolicy {
  fun supportsKey(baseUrl: String): Boolean = when (baseUrl.toHttpUrlOrNull()?.host?.lowercase()) {
    "api.openai.com", "openrouter.ai" -> true
    else -> false
  }
}
