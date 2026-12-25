package com.nexo.mailai.feature.compose.api

import com.nexo.mailai.core.model.ComposeDraft
import com.nexo.mailai.core.model.DraftPreview
import kotlinx.serialization.Serializable

@Serializable
data class ComposeRoute(
  val accountId: String,
  val replyToThreadId: String? = null,
  val initialTo: String = "",
  val initialSubject: String = "",
  val initialBody: String = "",
  val inReplyToHeader: String? = null,
  val initialAttachmentUris: List<String> = emptyList(),
)

interface ComposeRepository {
  suspend fun sendEmail(draft: ComposeDraft): Result<Unit>
  suspend fun saveDraft(draft: ComposeDraft): Result<String>
  suspend fun sendDraft(accountId: String, draftId: String): Result<Unit>
  suspend fun getDraftPreview(accountId: String, draftId: String): Result<DraftPreview>
}
