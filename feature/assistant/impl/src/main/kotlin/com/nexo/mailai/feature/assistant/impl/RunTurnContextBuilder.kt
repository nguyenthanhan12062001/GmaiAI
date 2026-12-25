package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.EmailTextSanitizer
import com.nexo.mailai.core.database.UserSkillDao
import com.nexo.mailai.core.model.AiPersona
import com.nexo.mailai.core.model.AiProviderId
import com.nexo.mailai.core.model.AppPreferences
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.feature.thread.api.ThreadRepository
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

internal class TurnPromptContext(
  val allMessages: List<ChatMessage>,
  val recoveryLedger: RecoveryLedger,
  val initialCompactSummary: String?,
  val effectiveLimit: Int,
  val useMemory: Boolean,
  val searchDepth: SearchDepth,
  val searchBudget: SearchSourceBudget?,
  val allTools: List<ToolSchema>,
  val loadedToolNames: LinkedHashSet<String>,
  val userProvidedUrls: Set<String>,
  val initialHasUntrustedEmail: Boolean,
  val llmMessages: MutableList<LlmMessage>,
  private val activeProviderIdProvider: () -> AiProviderId,
  private val effectiveModelProvider: () -> String,
  private val compactSummaryProvider: () -> String?,
  private val roundsWithoutTodoUpdateProvider: () -> Int,
  private val accountEmail: String,
  private val persona: AiPersona,
  private val memories: List<com.nexo.mailai.core.model.AiMemoryItem>,
  private val memoryOverflowCount: Int,
  private val webSearchNote: String,
  private val hasGmailAccount: Boolean,
  private val isIncog: Boolean,
  private val currentPrefs: AppPreferences,
  private val attachedContext: String?,
  private val remindersSection: String,
  private val effectiveRoutingDecision: SmartRoutingDecision,
  private val userSkillSection: String,
  private val contactProfilesSection: String,
  private val todoStore: TodoStore,
  private val conversationId: String,
) {
  fun currentToolSplit(): DeferredTools.Split = DeferredTools.split(
    allTools = allTools,
    hasGmailAccount = hasGmailAccount,
    loadedInOrder = loadedToolNames.toList(),
    deferEnabled = currentPrefs.deferTools,
  )

  fun buildStaticSystemPrompt(split: DeferredTools.Split): String = HarnessEnvironmentPrompt.buildStaticSystemPrompt(
    modelIdentity = "${activeProviderIdProvider().displayName} / ${effectiveModelProvider()}",
    activeAccountEmail = accountEmail,
    persona = persona,
    tools = split.attached,
    memories = memories,
    useMemory = useMemory,
    webSearchNote = webSearchNote,
    searchDepth = searchDepth,
    hasGmailAccount = hasGmailAccount,
    customAboutMe = if (isIncog) "" else currentPrefs.customAboutMe,
    customResponseStyle = if (isIncog) "" else currentPrefs.customResponseStyle,
    includeToolList = false,
    deferredToolsIndex = DeferredTools.index(split.deferred),
    skillsIndex = MailSkillRegistry.compactIndex(),
    memoryOverflowCount = memoryOverflowCount,
  )

  fun buildDynamicContextBlock(): String = HarnessEnvironmentPrompt.buildDynamicContextBlock(
    attachedThreadContext = attachedContext,
    compactSummary = compactSummaryProvider(),
    todoSection = TodoPrompt.format(
      todos = if (todoStore.owner.value == conversationId) todoStore.todos.value else emptyList(),
      roundsWithoutUpdate = roundsWithoutTodoUpdateProvider(),
    ),
    remindersSection = remindersSection,
    routingHintSection = listOf(effectiveRoutingDecision.toPromptSection(), userSkillSection)
      .filter { it.isNotBlank() }
      .joinToString("\n\n"),
    contactProfilesSection = contactProfilesSection,
  )
}

/**
 * Prepares per-turn memory selection, reminders, attached thread context, user skills,
 * contact profiles, tool schemas, and initial LLM message history.
 */
internal class RunTurnContextBuilder(
  private val store: RunIncognitoStore,
  private val repository: AssistantRepositoryImpl,
  private val kiloProvider: KiloFreeProvider,
  private val toolExecutor: ToolExecutor,
  private val webTools: WebTools,
  private val todoStore: TodoStore,
  private val threadRepository: ThreadRepository,
  private val smartMemoryTools: SmartMemoryTools,
  private val userSkillDao: UserSkillDao,
  private val json: Json,
  private val pendingTurnImages: ConcurrentHashMap<String, List<LlmImagePart>>,
) {
  suspend fun build(
    conv: ChatConversation,
    conversationId: String,
    accountId: String,
    accountEmail: String,
    userText: String,
    isIncog: Boolean,
    isResume: Boolean,
    hasGmailAccount: Boolean,
    currentPrefs: AppPreferences,
    routingDecision: SmartRoutingDecision,
    initialProvider: LlmProvider,
    initialProviderId: AiProviderId,
    initialModel: String,
    initialCompactSummary: String?,
    activeProviderIdProvider: () -> AiProviderId,
    effectiveModelProvider: () -> String,
    compactSummaryProvider: () -> String?,
    roundsWithoutTodoUpdateProvider: () -> Int,
    onActivity: () -> Unit,
  ): TurnPromptContext {
    val allMessages = store.loadMessagesAny(conversationId)
    val recoveryLedger = if (isResume) RecoveryLedger.fromConversationHistory(allMessages) else RecoveryLedger.EMPTY
    onActivity()

    var compactSummary = initialCompactSummary
    val modelHistoryMessages = if (!isIncog && HistoryCompactor.shouldCompact(allMessages)) {
      val (older, recent) = HistoryCompactor.recentWindow(allMessages)
      val newSummary = LlmHistoryCompactor.summarizeWithLlm(initialProvider, initialModel, older, compactSummary)
      compactSummary = newSummary
      repository.saveCompactSummary(conversationId, newSummary)
      onActivity()
      recent
    } else {
      allMessages
    }

    val effectiveLimit = ContextOverflow.effectiveLimit(
      reportedLimit = if (initialProviderId == AiProviderId.KILO_FREE) kiloProvider.contextWindowFor(initialModel) else null,
      configuredAutoCompact = currentPrefs.autoCompactTokens,
      fallbackLimit = 32_000,
    )
    val useMemory = !isIncog && currentPrefs.memoryEnabled && conv.useMemory
    val memorySelection = if (useMemory) {
      val allMem = repository.getMemoriesList(accountId)
      val budget = MemoryPromptBuilder.budgetFor(effectiveLimit)
      val sel = MemoryPromptBuilder.selectWithOverflow(allMem, userText, maxChars = budget)
      if (!isResume) {
        MemoryPromptBuilder.matchedIdsForQuery(sel.picked, userText).forEach { id ->
          repository.touchMemoryUsed(id)
        }
      }
      sel
    } else {
      MemoryPromptBuilder.PromptSelection(emptyList(), 0)
    }
    val activeReminders = repository.getActiveReminders(accountId)
    val remindersSection = if (activeReminders.isEmpty()) "" else buildString {
      appendLine("## Active User Reminders")
      activeReminders.take(10).forEach { r ->
        appendLine("- id=${r.id}: ${ReminderTime.describe(r.triggerAtMs, r.repeat)} — \"${r.text}\"")
      }
    }.trim()

    val persona = runCatching { json.decodeFromString<AiPersona>(conv.personaSnapshotJson) }
      .getOrDefault(AiPersona.BUILT_INS.firstOrNull { it.id == conv.personaId } ?: AiPersona.DEFAULT)

    val attachedContext = if (!hasGmailAccount) null else conv.attachedThreadId?.let { tid ->
      threadRepository.getThreadDetail(accountId, tid).getOrNull()?.let { d ->
        buildString {
          appendLine("Tiêu đề: ${d.subject}")
          d.messages.takeLast(4).forEach { m ->
            appendLine("Từ: ${m.fromName} <${m.fromEmail}>")
            if (MailSafetyGuards.isReplyToMismatch(m.fromEmail, m.replyToEmail)) {
              appendLine("[WARNING: Reply-To=${m.replyToEmail} != From=${m.fromEmail}]")
            }
            appendLine(m.plainText.ifBlank { EmailTextSanitizer.toCleanPlainText(m.htmlBody.orEmpty(), 2_000) }.take(1_800))
          }
        }
      }
    }

    val searchDepth = currentPrefs.searchDepth
    val searchBudget = searchDepth.maxSources?.let {
      SearchSourceBudget(it, researchReadLimit(searchDepth), researchReadMinimum(searchDepth))
    }
    val webSearchNote = webTools.configurationPromptNote()
    val allTools = toolExecutor.toolSchemas(useMemory, searchDepth, hasGmailAccount)
    val effectiveRoutingDecision = if (!attachedContext.isNullOrBlank() && conv.attachedThreadId.isNullOrBlank()) {
      SmartContextRouter.classify(
        rawQuery = userText,
        hasGmail = hasGmailAccount,
        hasAttachedThread = true,
      )
    } else {
      routingDecision
    }

    val matchedUserSkill = Regex("""^/([a-zA-Z0-9_-]{2,40})\b""").find(userText.trim())?.groupValues?.getOrNull(1)?.let { slug ->
      runCatching { userSkillDao.getByName(accountId, slug) }.getOrNull()
    }
    val userSkillSection = matchedUserSkill?.let { skill ->
      "## Active User Skill (/${skill.name})\n${skill.instructions}\n(Always keep approval cards for sensitive/mutating actions.)"
    }.orEmpty()
    val contactProfilesSection = smartMemoryTools.buildActiveContactContext(
      accountId = accountId,
      contextText = "$userText\n${attachedContext.orEmpty()}",
    )

    val userProvidedUrls = UrlSecurityHelper.extractUserUrls(allMessages, extraPrompt = userText)
    val hasUntrustedEmailInSession = !attachedContext.isNullOrBlank() ||
      ConversationReceiptBuilder.hasEmailContextInHistory(allMessages)

    val llmMessages = ConversationReceiptBuilder.buildLlmMessages(
      modelHistoryMessages = modelHistoryMessages,
      providerId = conv.providerId,
      effectiveModel = initialModel,
    )
    if (isResume) {
      llmMessages.add(LlmMessage(LlmRole.USER, userText))
    }
    val attachedImages = pendingTurnImages.remove(conversationId).orEmpty()
    if (attachedImages.isNotEmpty()) {
      val lastUserIdx = llmMessages.indexOfLast { it.role == LlmRole.USER }
      if (lastUserIdx >= 0) {
        val u = llmMessages[lastUserIdx]
        llmMessages[lastUserIdx] = u.copy(images = attachedImages)
      }
    }

    val loadedToolNames = linkedSetOf<String>().apply {
      addAll(ConversationReceiptBuilder.extractLoadedToolNames(allMessages))
      addAll(DeferredTools.loadedFromHistory(llmMessages))
    }

    return TurnPromptContext(
      allMessages = allMessages,
      recoveryLedger = recoveryLedger,
      initialCompactSummary = compactSummary,
      effectiveLimit = effectiveLimit,
      useMemory = useMemory,
      searchDepth = searchDepth,
      searchBudget = searchBudget,
      allTools = allTools,
      loadedToolNames = loadedToolNames,
      userProvidedUrls = userProvidedUrls,
      initialHasUntrustedEmail = hasUntrustedEmailInSession,
      llmMessages = llmMessages,
      activeProviderIdProvider = activeProviderIdProvider,
      effectiveModelProvider = effectiveModelProvider,
      compactSummaryProvider = compactSummaryProvider,
      roundsWithoutTodoUpdateProvider = roundsWithoutTodoUpdateProvider,
      accountEmail = accountEmail,
      persona = persona,
      memories = memorySelection.picked,
      memoryOverflowCount = memorySelection.overflowCount,
      webSearchNote = webSearchNote,
      hasGmailAccount = hasGmailAccount,
      isIncog = isIncog,
      currentPrefs = currentPrefs,
      attachedContext = attachedContext,
      remindersSection = remindersSection,
      effectiveRoutingDecision = effectiveRoutingDecision,
      userSkillSection = userSkillSection,
      contactProfilesSection = contactProfilesSection,
      todoStore = todoStore,
      conversationId = conversationId,
    )
  }
}
