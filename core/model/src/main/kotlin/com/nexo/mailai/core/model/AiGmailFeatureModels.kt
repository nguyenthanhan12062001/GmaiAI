package com.nexo.mailai.core.model

import kotlinx.serialization.Serializable

/** AI-compiled draft of an inbox automation playbook before saving to LocalRule. */
@Serializable
data class PlaybookCompilationDraft(
  val name: String,
  val fromContains: String = "",
  val subjectContains: String = "",
  val action: LocalRuleAction = LocalRuleAction.STAR,
  val labelName: String = "",
  val explanation: String = "",
)

@Serializable
data class RadarTimelineEntry(
  val threadId: String = "",
  val dateLabel: String = "",
  val summary: String = "",
  val direction: String = "", // received | sent | task
)

/** Executive relationship / project synthesis synthesized across threads & local records. */
@Serializable
data class ContactRadarReport(
  val targetQuery: String,
  val relationshipSummary: String,
  val openCommitments: List<String> = emptyList(),
  val timeline: List<RadarTimelineEntry> = emptyList(),
  val nextSuggestedAction: String = "",
)

/** Multimodal Gemini Vision output for receipts, documents, or snap-to-email drafts. */
@Serializable
data class VisionAnalysisResult(
  val mode: String = "receipt", // receipt | document | draft
  val title: String = "",
  val summary: String = "",
  val amount: String = "",
  val currency: String = "VND",
  val merchantOrSender: String = "",
  val dateIso: String = "",
  val suggestedEmailSubject: String = "",
  val suggestedEmailBody: String = "",
)

/** Aggregated newsletter / marketing subscription sender with RFC 8058 unsubscribe metadata. */
@Serializable
data class SubscriptionSenderSummary(
  val senderEmail: String,
  val senderName: String,
  val latestSubject: String,
  val messageCount: Int,
  val unreadCount: Int,
  val unsubscribeUrl: String? = null,
  val unsubscribeMailto: String? = null,
  val unsubscribePostOneClick: Boolean = false,
  val threadIds: List<String> = emptyList(),
)
