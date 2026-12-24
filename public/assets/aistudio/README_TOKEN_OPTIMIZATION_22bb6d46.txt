AndroidHarness - Token/context optimization source files

Production source only. No test files or test directories.

Core input-token/context reduction:
- AgentEngine.kt: assembles system prompt, history, tools and request context; integrates compaction and deferred tools.
- ContextHygiene.kt: shrinks old tool outputs and removes image payloads where appropriate.
- DeferredTools.kt + ToolSearchTool.kt: keeps uncommon tool schemas out of every request until needed.
- HistoryCompactor.kt + AutoCompaction.kt + ChatContextPolicy.kt + ContextOverflow.kt:
  summarize old history and recover when context/input limits are exceeded.
- MemoryNotes.kt + MemoryTopics.kt + MemoryRepository.kt:
  bound and select memory injected into prompts.
- TodoPrompt.kt + ChatImageContext.kt + ChatHistoryPolicy.kt:
  control additional prompt/history/image context.
- AgentBehaviorSection.kt + AgentSettingsCatalog.kt:
  expose relevant controls in settings.
Diagnostics / cost optimization (not necessarily raw token reduction):
- ContextBreakdown.kt: inspect which prompt sections consume context.
- PromptCachePolicy.kt + SideQuestions.kt: preserve/reuse stable prompt prefixes for provider prompt caching.
  Prompt caching can reduce billed input cost/latency but does not necessarily reduce the number of input tokens sent.

All files are placed at ZIP root. Original package paths are encoded in filenames using double underscores.
