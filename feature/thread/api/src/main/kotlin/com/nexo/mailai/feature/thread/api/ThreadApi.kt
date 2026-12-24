package com.nexo.mailai.feature.thread.api

import com.nexo.mailai.core.model.ThreadDetail
import kotlinx.serialization.Serializable

@Serializable
data class ThreadDetailRoute(val accountId: String, val threadId: String)

interface ThreadRepository {
  suspend fun getThreadDetail(accountId: String, threadId: String): Result<ThreadDetail>
  suspend fun saveCachedAiSummary(accountId: String, threadId: String, summary: String): Result<Unit>
  suspend fun downloadAttachment(accountId: String, messageId: String, attachmentId: String): Result<ByteArray>
}
