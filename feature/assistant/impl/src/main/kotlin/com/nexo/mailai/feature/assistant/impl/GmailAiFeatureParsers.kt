package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.ContactRadarReport
import com.nexo.mailai.core.model.LocalRuleAction
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.PlaybookCompilationDraft
import com.nexo.mailai.core.model.RadarTimelineEntry
import com.nexo.mailai.core.model.TriageThreadCardItem
import com.nexo.mailai.core.model.VisionAnalysisResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Pure-Kotlin JSON parsers for the 5 AI Gmail productivity tools
 * (Swipe Triage, Playbooks, Contact Radar, Vision Scanner).
 */
internal object GmailAiFeatureParsers {
  private val json = Json { ignoreUnknownKeys = true; isLenient = true }

  @Serializable
  private data class TriageEnvelope(val cards: List<TriageItemRaw> = emptyList())

  @Serializable
  private data class TriageItemRaw(
    val threadId: String = "",
    val summary: String = "",
    val suggestedReply: String = "",
    val priority: String = "normal",
    val actionHint: String = "reply",
  )

  fun parseTriageCards(raw: String, sourceThreads: List<MailThreadSummary>): List<TriageThreadCardItem> {
    val byId = sourceThreads.associateBy { it.threadId }
    val decoded = runCatching {
      json.decodeFromString<TriageEnvelope>(GmailAiJsonParsers.extractJsonObject(raw))
    }.getOrNull()

    val mapped = decoded?.cards.orEmpty().mapNotNull { item ->
      val thread = byId[item.threadId] ?: return@mapNotNull null
      val normPriority = when (item.priority.lowercase()) {
        "high", "urgent" -> "high"
        "low" -> "low"
        else -> "normal"
      }
      val normHint = when (item.actionHint.lowercase()) {
        "archive", "reply", "remind" -> item.actionHint.lowercase()
        else -> if (item.suggestedReply.isNotBlank()) "reply" else "archive"
      }
      TriageThreadCardItem(
        threadId = thread.threadId,
        senderName = thread.senderName.ifBlank { thread.senderEmail },
        senderEmail = thread.senderEmail,
        subject = thread.subject.ifBlank { "(Không tiêu đề)" },
        summary = item.summary.trim().ifBlank { thread.snippet.ifBlank { thread.subject } },
        suggestedReply = item.suggestedReply.trim(),
        priority = normPriority,
        actionHint = normHint,
      )
    }
    if (mapped.isNotEmpty()) return mapped

    return sourceThreads.map { t ->
      TriageThreadCardItem(
        threadId = t.threadId,
        senderName = t.senderName.ifBlank { t.senderEmail },
        senderEmail = t.senderEmail,
        subject = t.subject.ifBlank { "(Không tiêu đề)" },
        summary = t.snippet.ifBlank { t.subject },
        suggestedReply = "",
        priority = if (t.isImportant) "high" else "normal",
        actionHint = if (t.isUnread) "reply" else "archive",
      )
    }
  }

  @Serializable
  private data class PlaybookRaw(
    val name: String = "",
    val fromContains: String = "",
    val subjectContains: String = "",
    val action: String = "STAR",
    val labelName: String = "",
    val explanation: String = "",
  )

  fun parsePlaybookCompilation(raw: String, fallbackInstruction: String): PlaybookCompilationDraft {
    val decoded = json.decodeFromString<PlaybookRaw>(GmailAiJsonParsers.extractJsonObject(raw))
    val normalizedAction = when (decoded.action.trim().uppercase()) {
      "ARCHIVE" -> LocalRuleAction.ARCHIVE
      "MARK_READ", "READ" -> LocalRuleAction.MARK_READ
      "APPLY_LABEL", "LABEL" -> LocalRuleAction.APPLY_LABEL
      "MARK_IMPORTANT", "IMPORTANT" -> LocalRuleAction.MARK_IMPORTANT
      "TRASH", "DELETE" -> LocalRuleAction.TRASH
      else -> LocalRuleAction.STAR
    }
    return PlaybookCompilationDraft(
      name = decoded.name.trim().ifBlank { fallbackInstruction.trim().take(42) },
      fromContains = decoded.fromContains.trim(),
      subjectContains = decoded.subjectContains.trim(),
      action = normalizedAction,
      labelName = decoded.labelName.trim(),
      explanation = decoded.explanation.trim().ifBlank { "Quy tắc tự động: ${normalizedAction.labelVi}" },
    )
  }

  @Serializable
  private data class RadarRaw(
    val relationshipSummary: String = "",
    val openCommitments: List<String> = emptyList(),
    val timeline: List<RadarTimelineEntry> = emptyList(),
    val nextSuggestedAction: String = "",
  )

  fun parseContactRadar(raw: String, targetQuery: String): ContactRadarReport {
    val decoded = json.decodeFromString<RadarRaw>(GmailAiJsonParsers.extractJsonObject(raw))
    return ContactRadarReport(
      targetQuery = targetQuery,
      relationshipSummary = decoded.relationshipSummary.trim().ifBlank { "Chưa đủ dữ liệu để tóm tắt chi tiết." },
      openCommitments = decoded.openCommitments.map { it.trim() }.filter { it.isNotBlank() }.take(8),
      timeline = decoded.timeline
        .filter { it.summary.isNotBlank() }
        .take(12),
      nextSuggestedAction = decoded.nextSuggestedAction.trim(),
    )
  }

  @Serializable
  private data class VisionRaw(
    val mode: String = "receipt",
    val title: String = "",
    val summary: String = "",
    val amount: String = "",
    val currency: String = "VND",
    val merchantOrSender: String = "",
    val dateIso: String = "",
    val suggestedEmailSubject: String = "",
    val suggestedEmailBody: String = "",
  )

  fun parseVisionAnalysis(raw: String, fallbackMode: String): VisionAnalysisResult {
    val decoded = json.decodeFromString<VisionRaw>(GmailAiJsonParsers.extractJsonObject(raw))
    val modeNorm = when (decoded.mode.trim().lowercase()) {
      "document", "doc" -> "document"
      "draft", "email" -> "draft"
      "receipt", "invoice", "bill" -> "receipt"
      else -> fallbackMode
    }
    return VisionAnalysisResult(
      mode = modeNorm,
      title = decoded.title.trim().ifBlank { "Kết quả phân tích ảnh" },
      summary = decoded.summary.trim(),
      amount = decoded.amount.trim(),
      currency = decoded.currency.trim().ifBlank { "VND" },
      merchantOrSender = decoded.merchantOrSender.trim(),
      dateIso = decoded.dateIso.trim(),
      suggestedEmailSubject = decoded.suggestedEmailSubject.trim(),
      suggestedEmailBody = decoded.suggestedEmailBody.trim(),
    )
  }
}
