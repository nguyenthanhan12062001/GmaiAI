package com.nexo.mailai.feature.inbox.api

import com.nexo.mailai.core.model.MailFolder
import com.nexo.mailai.core.model.MailLabel
import com.nexo.mailai.core.model.MailSearchPage
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.OutboxItem
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

@Serializable
data object InboxRoute

interface MailRepository {
  fun observeThreads(accountId: String, folderKey: String): Flow<List<MailThreadSummary>>
  fun observeLabels(accountId: String): Flow<List<MailLabel>>
  fun observeOutbox(accountId: String): Flow<List<OutboxItem>>
  fun observePendingOutboxCount(accountId: String): Flow<Int>

  suspend fun refreshFolder(
    accountId: String,
    folder: MailFolder,
    customLabelId: String? = null,
    searchQuery: String = "",
    pageToken: String? = null,
  ): Result<String?>

  suspend fun refreshLabels(accountId: String): Result<List<MailLabel>>
  suspend fun createLabel(accountId: String, name: String): Result<MailLabel>
  suspend fun searchThreads(accountId: String, query: String, maxResults: Int = 15): Result<List<MailThreadSummary>>
  suspend fun searchThreadsPage(
    accountId: String,
    query: String,
    maxResults: Int = 15,
    pageToken: String? = null,
  ): Result<MailSearchPage>
  suspend fun setUnread(accountId: String, threadId: String, unread: Boolean): Result<Unit>
  suspend fun setStarred(accountId: String, threadId: String, starred: Boolean): Result<Unit>
  suspend fun archiveThread(accountId: String, threadId: String): Result<Unit>
  suspend fun trashThread(accountId: String, threadId: String): Result<Unit>
  suspend fun untrashThread(accountId: String, threadId: String): Result<Unit>
  suspend fun modifyLabels(
    accountId: String,
    threadId: String,
    addLabelIds: List<String>,
    removeLabelIds: List<String>,
  ): Result<Unit>

  suspend fun enqueueOutbox(item: OutboxItem): Result<Unit>
  suspend fun flushOutbox(accountId: String): Result<Int>
  suspend fun deleteOutboxItem(id: String): Result<Unit>
  suspend fun clearAccountCache(accountId: String): Result<Unit>
}
