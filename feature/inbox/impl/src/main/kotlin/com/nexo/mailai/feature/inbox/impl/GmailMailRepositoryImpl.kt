package com.nexo.mailai.feature.inbox.impl

import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.AppError
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.LocalRuleDao
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.database.MailLabelEntity
import com.nexo.mailai.core.database.MailThreadEntity
import com.nexo.mailai.core.database.OutboxDao
import com.nexo.mailai.core.database.OutboxEntity
import com.nexo.mailai.core.model.LocalRuleAction
import com.nexo.mailai.core.model.MailFolder
import com.nexo.mailai.core.model.MailLabel
import com.nexo.mailai.core.model.MailSearchPage
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.OutboxItem
import com.nexo.mailai.core.model.OutboxStatus
import com.nexo.mailai.core.network.AccountTokenProvider
import com.nexo.mailai.core.network.GmailApiService
import com.nexo.mailai.core.network.GmailCreateLabelRequestDto
import com.nexo.mailai.core.network.GmailMimeCodec
import com.nexo.mailai.core.network.GmailModifyRequestDto
import android.content.Context
import com.nexo.mailai.core.network.GmailSendRequestDto
import com.nexo.mailai.core.network.OutboxAttachmentHelper
import com.nexo.mailai.core.network.OutboxWorkScheduler
import com.nexo.mailai.core.network.toAppError
import com.nexo.mailai.feature.inbox.api.MailRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GmailMailRepositoryImpl @Inject constructor(
  @ApplicationContext private val appContext: Context,
  private val api: GmailApiService,
  private val tokenProvider: AccountTokenProvider,
  private val accountDao: AccountDao,
  private val mailDao: MailDao,
  private val outboxDao: OutboxDao,
  private val localRuleDao: LocalRuleDao,
  private val outboxWorkScheduler: OutboxWorkScheduler,
  private val json: Json,
  private val dispatchers: AppDispatchers,
) : MailRepository {

  private val metadataSemaphore = Semaphore(permits = 4)

  private suspend fun <T> withAuth(accountId: String, block: suspend (String) -> T): T {
    val token = tokenProvider.getAccessToken(accountId).getOrThrow()
    return try {
      block("Bearer $token")
    } catch (e: HttpException) {
      if (e.code() == 401) {
        tokenProvider.invalidateToken(accountId, token)
        val refreshed = tokenProvider.getAccessToken(accountId).getOrElse {
          throw AppError.AuthExpired()
        }
        try {
          block("Bearer $refreshed")
        } catch (retryError: Throwable) {
          throw retryError.toAppError()
        }
      } else {
        throw e.toAppError()
      }
    } catch (e: Throwable) {
      throw e.toAppError()
    }
  }

  override fun observeThreads(accountId: String, folderKey: String): Flow<List<MailThreadSummary>> =
    mailDao.observeThreads(accountId, folderKey).map { list -> list.map { it.toDomain() } }

  override fun observeLabels(accountId: String): Flow<List<MailLabel>> =
    mailDao.observeLabels(accountId).map { list -> list.map { it.toDomain() } }

  override fun observeOutbox(accountId: String): Flow<List<OutboxItem>> =
    outboxDao.observeOutbox(accountId).map { list -> list.map { it.toDomain() } }

  override fun observePendingOutboxCount(accountId: String): Flow<Int> =
    outboxDao.observePendingCount(accountId)

  override suspend fun refreshFolder(
    accountId: String,
    folder: MailFolder,
    customLabelId: String?,
    searchQuery: String,
    pageToken: String?,
  ): Result<String?> = runCatchingCancellable {
    if (folder == MailFolder.OUTBOX) return@runCatchingCancellable null
    val folderKey = folderStorageKey(folder, customLabelId)
    val effectiveQuery = buildString {
      when {
        searchQuery.isNotBlank() -> append(searchQuery.trim())
        folder == MailFolder.CUSTOM && !customLabelId.isNullOrBlank() -> append("label:").append(customLabelId)
        else -> append(folder.gmailQuery)
      }
    }.trim()

    withContext(dispatchers.io) {
      val listDto = withAuth(accountId) { auth ->
        api.listThreads(
          auth = auth,
          query = effectiveQuery.ifBlank { null },
          maxResults = 20,
          pageToken = pageToken,
        )
      }
      val refs = listDto.threads.orEmpty()
      val summaries = coroutineScope {
        refs.map { ref ->
          async {
            metadataSemaphore.withPermit {
              runCatching {
                withAuth(accountId) { auth -> api.getThreadMetadata(auth, ref.id) }
              }.getOrNull()?.let { GmailMimeCodec.toThreadSummary(accountId, it) }
            }
          }
        }.awaitAll().filterNotNull()
      }
      if (pageToken == null && searchQuery.isBlank()) {
        mailDao.clearFolder(accountId, folderKey)
      }
      if (summaries.isNotEmpty()) {
        val entities = summaries.map { s ->
          MailThreadEntity(
            accountId = accountId,
            threadId = s.threadId,
            folderKey = folderKey,
            senderName = s.senderName,
            senderEmail = s.senderEmail,
            subject = s.subject,
            snippet = s.snippet,
            timestampMs = s.timestampMs,
            isUnread = s.isUnread,
            isStarred = s.isStarred,
            isImportant = s.isImportant,
            hasAttachments = s.hasAttachments,
            labelIdsJson = json.encodeToString(s.labelIds),
            messageCount = s.messageCount,
            avatarColorIndex = s.avatarColorIndex,
          )
        }
        mailDao.upsertThreads(entities)
        if (pageToken == null && searchQuery.isBlank() &&
          (folder == MailFolder.ALL_INBOXES || folder == MailFolder.PRIMARY)
        ) {
          applyLocalRules(accountId, summaries)
        }
      }
      listDto.nextPageToken
    }
  }

  private suspend fun applyLocalRules(accountId: String, summaries: List<MailThreadSummary>) {
    val rules = runCatching { localRuleDao.getEnabledRules(accountId) }.getOrDefault(emptyList())
    if (rules.isEmpty()) return
    for (s in summaries) {
      for (rule in rules) {
        val fromMatch = rule.fromContains.isBlank() ||
          s.senderEmail.contains(rule.fromContains.trim(), ignoreCase = true) ||
          s.senderName.contains(rule.fromContains.trim(), ignoreCase = true)
        val subjMatch = rule.subjectContains.isBlank() ||
          s.subject.contains(rule.subjectContains.trim(), ignoreCase = true)
        if (!fromMatch || !subjMatch) continue
        if (rule.fromContains.isBlank() && rule.subjectContains.isBlank()) continue
        when (runCatching { LocalRuleAction.valueOf(rule.action) }.getOrNull()) {
          LocalRuleAction.MARK_READ -> if (s.isUnread) runCatching { setUnread(accountId, s.threadId, false) }
          LocalRuleAction.STAR -> if (!s.isStarred) runCatching { setStarred(accountId, s.threadId, true) }
          LocalRuleAction.ARCHIVE -> runCatching { archiveThread(accountId, s.threadId) }
          LocalRuleAction.APPLY_LABEL -> {
            val labelId = rule.labelId?.takeIf { it.isNotBlank() }
            if (labelId != null && labelId !in s.labelIds) {
              runCatching { modifyLabels(accountId, s.threadId, addLabelIds = listOf(labelId), removeLabelIds = emptyList()) }
            }
          }
          LocalRuleAction.MARK_IMPORTANT -> if (!s.isImportant) {
            runCatching { modifyLabels(accountId, s.threadId, addLabelIds = listOf("IMPORTANT"), removeLabelIds = emptyList()) }
          }
          LocalRuleAction.TRASH -> runCatching { trashThread(accountId, s.threadId) }
          null -> Unit
        }
      }
    }
  }

  override suspend fun refreshLabels(accountId: String): Result<List<MailLabel>> = runCatchingCancellable {
    withContext(dispatchers.io) {
      val dto = withAuth(accountId) { auth -> api.listLabels(auth) }
      val labels = dto.labels.orEmpty().map { l ->
        val detail = if (l.id in setOf("INBOX", "CATEGORY_PROMOTIONS", "CATEGORY_SOCIAL", "DRAFT", "SPAM", "TRASH")) {
          runCatching { withAuth(accountId) { auth -> api.getLabel(auth, l.id) } }.getOrDefault(l)
        } else {
          l
        }
        MailLabel(
          accountId = accountId,
          id = detail.id,
          name = detail.name,
          type = detail.type ?: "user",
          unreadCount = detail.threadsUnread ?: detail.messagesUnread ?: 0,
          totalCount = detail.threadsTotal ?: detail.messagesTotal ?: 0,
        )
      }
      mailDao.clearLabels(accountId)
      mailDao.upsertLabels(
        labels.map {
          MailLabelEntity(it.accountId, it.id, it.name, it.type, it.unreadCount, it.totalCount)
        },
      )
      labels
    }
  }

  override suspend fun createLabel(accountId: String, name: String): Result<MailLabel> =
    runCatchingCancellable {
      withContext(dispatchers.io) {
        val dto = withAuth(accountId) { auth ->
          api.createLabel(auth, GmailCreateLabelRequestDto(name = name.trim()))
        }
        val label = MailLabel(accountId, dto.id, dto.name, dto.type ?: "user", 0, 0)
        mailDao.upsertLabels(listOf(MailLabelEntity(accountId, dto.id, dto.name, label.type, 0, 0)))
        label
      }
    }

  override suspend fun searchThreads(
    accountId: String,
    query: String,
    maxResults: Int,
  ): Result<List<MailThreadSummary>> = searchThreadsPage(accountId, query, maxResults, null).map { it.threads }

  override suspend fun searchThreadsPage(
    accountId: String,
    query: String,
    maxResults: Int,
    pageToken: String?,
  ): Result<MailSearchPage> = runCatchingCancellable {
    withContext(dispatchers.io) {
      val listDto = withAuth(accountId) { auth ->
        api.listThreads(
          auth = auth,
          query = query.ifBlank { null },
          maxResults = maxResults.coerceIn(1, 30),
          pageToken = pageToken?.takeIf { it.isNotBlank() },
        )
      }
      val threads = coroutineScope {
        listDto.threads.orEmpty().map { ref ->
          async {
            metadataSemaphore.withPermit {
              runCatching { withAuth(accountId) { auth -> api.getThreadMetadata(auth, ref.id) } }
                .getOrNull()?.let { GmailMimeCodec.toThreadSummary(accountId, it) }
            }
          }
        }.awaitAll().filterNotNull()
      }
      MailSearchPage(
        threads = threads,
        nextPageToken = listDto.nextPageToken?.takeIf { it.isNotBlank() },
        resultSizeEstimate = listDto.resultSizeEstimate ?: threads.size,
      )
    }
  }

  override suspend fun setUnread(accountId: String, threadId: String, unread: Boolean): Result<Unit> =
    runCatchingCancellable {
      mailDao.setUnread(accountId, threadId, unread)
      withContext(dispatchers.io) {
        withAuth(accountId) { auth ->
          api.modifyThread(
            auth,
            threadId,
            GmailModifyRequestDto(
              addLabelIds = if (unread) listOf("UNREAD") else emptyList(),
              removeLabelIds = if (unread) emptyList() else listOf("UNREAD"),
            ),
          )
        }
      }
    }

  override suspend fun setStarred(accountId: String, threadId: String, starred: Boolean): Result<Unit> =
    runCatchingCancellable {
      mailDao.setStarred(accountId, threadId, starred)
      withContext(dispatchers.io) {
        withAuth(accountId) { auth ->
          api.modifyThread(
            auth,
            threadId,
            GmailModifyRequestDto(
              addLabelIds = if (starred) listOf("STARRED") else emptyList(),
              removeLabelIds = if (starred) emptyList() else listOf("STARRED"),
            ),
          )
        }
      }
    }

  override suspend fun archiveThread(accountId: String, threadId: String): Result<Unit> =
    runCatchingCancellable {
      withContext(dispatchers.io) {
        withAuth(accountId) { auth ->
          api.modifyThread(auth, threadId, GmailModifyRequestDto(removeLabelIds = listOf("INBOX")))
        }
        mailDao.deleteThread(accountId, threadId)
      }
    }

  override suspend fun trashThread(accountId: String, threadId: String): Result<Unit> =
    runCatchingCancellable {
      withContext(dispatchers.io) {
        withAuth(accountId) { auth -> api.trashThread(auth, threadId) }
        mailDao.deleteThread(accountId, threadId)
      }
    }

  override suspend fun untrashThread(accountId: String, threadId: String): Result<Unit> =
    runCatchingCancellable {
      withContext(dispatchers.io) {
        withAuth(accountId) { auth -> api.untrashThread(auth, threadId) }
        mailDao.deleteThread(accountId, threadId)
      }
    }

  override suspend fun modifyLabels(
    accountId: String,
    threadId: String,
    addLabelIds: List<String>,
    removeLabelIds: List<String>,
  ): Result<Unit> = runCatchingCancellable {
    withContext(dispatchers.io) {
      withAuth(accountId) { auth ->
        api.modifyThread(auth, threadId, GmailModifyRequestDto(addLabelIds, removeLabelIds))
      }
    }
  }

  override suspend fun enqueueOutbox(item: OutboxItem): Result<Unit> = runCatchingCancellable {
    val persistedUris = withContext(dispatchers.io) {
      OutboxAttachmentHelper.persistForOutbox(appContext, item.id, item.attachmentUris)
    }
    outboxDao.upsert(
      OutboxEntity(
        id = item.id,
        accountId = item.accountId,
        toJson = json.encodeToString(item.to),
        ccJson = json.encodeToString(item.cc),
        bccJson = json.encodeToString(item.bcc),
        subject = item.subject,
        body = item.body,
        replyToThreadId = item.replyToThreadId,
        inReplyToHeader = item.inReplyToHeader,
        attachmentUrisJson = json.encodeToString(persistedUris),
        status = item.status.name,
        lastError = item.lastError,
        createdAtMs = item.createdAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
        retryCount = item.retryCount,
        htmlBody = item.htmlBody,
        scheduledAtMs = item.scheduledAtMs,
      ),
    )
    outboxWorkScheduler.schedule(item.id, item.scheduledAtMs)
  }

  override suspend fun flushOutbox(accountId: String): Result<Int> = runCatchingCancellable {
    withContext(dispatchers.io) {
      val accountEmail = accountDao.getAccounts().firstOrNull { it.accountId == accountId }?.email
        ?: throw AppError.AuthExpired()
      var sentCount = 0
      val nowMs = System.currentTimeMillis()
      val pending = outboxDao.getPendingItems(accountId)
      for (entity in pending) {
        if (entity.scheduledAtMs > nowMs) continue
        val toList = runCatching { json.decodeFromString<List<String>>(entity.toJson) }.getOrDefault(emptyList())
        val ccList = runCatching { json.decodeFromString<List<String>>(entity.ccJson) }.getOrDefault(emptyList())
        val bccList = runCatching { json.decodeFromString<List<String>>(entity.bccJson) }.getOrDefault(emptyList())
        if (toList.isEmpty()) continue
        if (outboxDao.claimForSending(entity.id) == 0) continue
        val uriStrings = runCatching { json.decodeFromString<List<String>>(entity.attachmentUrisJson) }.getOrDefault(emptyList())
        val attachments = OutboxAttachmentHelper.readAttachments(appContext, uriStrings)
        val raw = GmailMimeCodec.buildRfc2822Raw(
          fromEmail = accountEmail,
          to = toList,
          cc = ccList,
          bcc = bccList,
          subject = entity.subject,
          body = entity.body,
          inReplyTo = entity.inReplyToHeader,
          htmlBody = entity.htmlBody,
          attachments = attachments,
        )
        runCatching {
          withAuth(accountId) { auth ->
            api.sendMessage(
              auth,
              GmailSendRequestDto(
                raw = GmailMimeCodec.encodeBase64Url(raw),
                threadId = entity.replyToThreadId,
              ),
            )
          }
        }.onSuccess {
          outboxDao.deleteById(entity.id)
          outboxWorkScheduler.cancel(entity.id)
          OutboxAttachmentHelper.deleteOutboxAttachments(appContext, entity.id)
          sentCount++
        }.onFailure { err ->
          outboxDao.upsert(
            entity.copy(
              status = OutboxStatus.FAILED.name,
              lastError = err.localizedMessage,
              retryCount = entity.retryCount + 1,
            ),
          )
        }
      }
      sentCount
    }
  }

  override suspend fun deleteOutboxItem(id: String): Result<Unit> = runCatchingCancellable {
    outboxWorkScheduler.cancel(id)
    outboxDao.deleteById(id)
    withContext(dispatchers.io) {
      OutboxAttachmentHelper.deleteOutboxAttachments(appContext, id)
    }
  }

  override suspend fun clearAccountCache(accountId: String): Result<Unit> = runCatchingCancellable {
    mailDao.clearAccount(accountId)
    mailDao.clearLabels(accountId)
    outboxDao.clearAccount(accountId)
  }

  private fun MailThreadEntity.toDomain() = MailThreadSummary(
    accountId = accountId,
    threadId = threadId,
    senderName = senderName,
    senderEmail = senderEmail,
    subject = subject,
    snippet = snippet,
    timestampMs = timestampMs,
    isUnread = isUnread,
    isStarred = isStarred,
    isImportant = isImportant,
    hasAttachments = hasAttachments,
    labelIds = runCatching { json.decodeFromString<List<String>>(labelIdsJson) }.getOrDefault(emptyList()),
    messageCount = messageCount,
    avatarColorIndex = avatarColorIndex,
  )

  private fun MailLabelEntity.toDomain() = MailLabel(accountId, id, name, type, unreadCount, totalCount)

  private fun OutboxEntity.toDomain() = OutboxItem(
    id = id,
    accountId = accountId,
    to = runCatching { json.decodeFromString<List<String>>(toJson) }.getOrDefault(emptyList()),
    cc = runCatching { json.decodeFromString<List<String>>(ccJson) }.getOrDefault(emptyList()),
    bcc = runCatching { json.decodeFromString<List<String>>(bccJson) }.getOrDefault(emptyList()),
    subject = subject,
    body = body,
    replyToThreadId = replyToThreadId,
    inReplyToHeader = inReplyToHeader,
    attachmentUris = runCatching { json.decodeFromString<List<String>>(attachmentUrisJson) }.getOrDefault(emptyList()),
    status = runCatching { OutboxStatus.valueOf(status) }.getOrDefault(OutboxStatus.PENDING),
    lastError = lastError,
    createdAtMs = createdAtMs,
    retryCount = retryCount,
    htmlBody = htmlBody,
    scheduledAtMs = scheduledAtMs,
  )
}

fun folderStorageKey(folder: MailFolder, customLabelId: String? = null): String =
  if (folder == MailFolder.CUSTOM && !customLabelId.isNullOrBlank()) "CUSTOM:$customLabelId" else folder.name

@Module
@InstallIn(SingletonComponent::class)
abstract class InboxBindingsModule {
  @Binds
  @Singleton
  abstract fun bindMailRepository(impl: GmailMailRepositoryImpl): MailRepository
}
