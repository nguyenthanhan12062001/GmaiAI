package com.example

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.nexo.mailai.core.database.MailThreadEntity
import com.nexo.mailai.core.model.LocalRuleAction
import com.nexo.mailai.core.model.MailFolder
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.network.GmailMimeCodec
import com.nexo.mailai.core.network.GmailModifyRequestDto
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.encodeToString

class MailSyncWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  companion object {
    const val KEY_OUTBOX_ID = "outbox_id"
    const val KEY_WAIT_REPLY_ID = "wait_reply_id"
  }

  override suspend fun doWork(): Result {
    val entry = EntryPointAccessors.fromApplication(applicationContext, MailSyncEntryPoint::class.java)
    val prefs = entry.prefs().preferences.first()
    val accounts = entry.accountDao().getAccounts()
    val api = entry.api()
    val tokenProvider = entry.tokenProvider()
    val mailDao = entry.mailDao()
    val outboxDao = entry.outboxDao()
    val localRuleDao = entry.localRuleDao()
    val trackedRecordDao = entry.trackedRecordDao()
    val json = entry.json()

    // Dedicated OneTimeWorkRequest path for a specific queued/scheduled email (works even when sync & briefing are off).
    val targetOutboxId = inputData.getString(KEY_OUTBOX_ID)
    if (!targetOutboxId.isNullOrBlank()) {
      val item = outboxDao.getById(targetOutboxId) ?: return Result.success()
      val sentOrSkipped = sendOutboxItem(applicationContext, item, accounts, api, tokenProvider, outboxDao, json)
      return if (sentOrSkipped) Result.success() else Result.retry()
    }

    // Dedicated OneTimeWorkRequest path for wait-for-reply check at due time.
    val targetWaitId = inputData.getString(KEY_WAIT_REPLY_ID)
    if (!targetWaitId.isNullOrBlank()) {
      val rec = trackedRecordDao.getById(targetWaitId) ?: return Result.success()
      checkAndNotifyWaitingReply(applicationContext, rec, accounts, api, tokenProvider, trackedRecordDao)
      return Result.success()
    }

    // 1. Flush due scheduled or offline-queued outbox emails & due wait-reply checks even if sync notifications are off
    val nowMs = System.currentTimeMillis()
    val dueItems = runCatching { outboxDao.getDueItems(nowMs) }.getOrDefault(emptyList())
    for (item in dueItems) {
      sendOutboxItem(applicationContext, item, accounts, api, tokenProvider, outboxDao, json)
    }
    val dueWaits = runCatching { trackedRecordDao.getDueWaitingReplies(nowMs) }.getOrDefault(emptyList())
    for (rec in dueWaits) {
      checkAndNotifyWaitingReply(applicationContext, rec, accounts, api, tokenProvider, trackedRecordDao)
    }
    // Due recurring tasks (never auto-send email — notify user to review/run in Chat)
    val recurringTaskDao = entry.recurringTaskDao()
    val dueTasks = runCatching { recurringTaskDao.getDue(nowMs) }.getOrDefault(emptyList())
    for (task in dueTasks) {
      MailSyncScheduler.notifyRecurringTask(applicationContext, task.id, task.title, task.prompt)
      val nextMs = nowMs + task.intervalDays.coerceIn(1, 30) * 86_400_000L
      runCatching { recurringTaskDao.markRan(task.id, nowMs, nextMs) }
    }

    if (!prefs.syncEnabled) {
      maybeSendDailyBriefing(applicationContext, entry, prefs, accounts, mailDao, json)
      MailAiWidgetProvider.refreshAll(applicationContext)
      return Result.success()
    }

    val notifiedIds = entry.prefs().notifiedThreadIds.first()
    val newlyNotifiable = mutableListOf<MailThreadSummary>()
    val toMarkNotified = mutableSetOf<String>()
    val attachmentSaveRuleDao = entry.attachmentSaveRuleDao()

    for (acc in accounts) {
      val token = tokenProvider.getAccessToken(acc.accountId).getOrNull() ?: continue
      // Incremental sync (§8.2): use latest synced inbox timestamp with 1h overlap window instead of fixed top-15.
      val latestMs = runCatching { mailDao.getTopInboxThreads(acc.accountId, 1).firstOrNull()?.timestampMs ?: 0L }
        .getOrDefault(0L)
      val syncQuery = if (latestMs > 0L) {
        val afterSec = (latestMs / 1000L - 3600L).coerceAtLeast(0L)
        "in:inbox after:$afterSec"
      } else {
        "in:inbox"
      }
      val listDto = runCatching {
        api.listThreads(auth = "Bearer $token", query = syncQuery, maxResults = if (latestMs > 0L) 30 else 25)
      }.getOrNull() ?: continue

      val metadataSemaphore = Semaphore(permits = 4)
      val summaries = coroutineScope {
        listDto.threads.orEmpty().map { ref ->
          async {
            metadataSemaphore.withPermit {
              runCatching { api.getThreadMetadata("Bearer $token", ref.id) }
                .getOrNull()?.let { GmailMimeCodec.toThreadSummary(acc.accountId, it) }
            }
          }
        }.awaitAll().filterNotNull()
      }
      if (summaries.isEmpty()) continue

      mailDao.upsertThreads(
        summaries.map { s ->
          MailThreadEntity(
            accountId = acc.accountId,
            threadId = s.threadId,
            folderKey = MailFolder.ALL_INBOXES.name,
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
        },
      )

      // Apply local rules in background
      val rules = runCatching { localRuleDao.getEnabledRules(acc.accountId) }.getOrDefault(emptyList())
      for (s in summaries) {
        for (rule in rules) {
          if (rule.fromContains.isBlank() && rule.subjectContains.isBlank()) continue
          val fromOk = rule.fromContains.isBlank() ||
            s.senderEmail.contains(rule.fromContains.trim(), ignoreCase = true) ||
            s.senderName.contains(rule.fromContains.trim(), ignoreCase = true)
          val subjOk = rule.subjectContains.isBlank() ||
            s.subject.contains(rule.subjectContains.trim(), ignoreCase = true)
          if (!fromOk || !subjOk) continue
          when (runCatching { LocalRuleAction.valueOf(rule.action) }.getOrNull()) {
            LocalRuleAction.MARK_READ -> if (s.isUnread) {
              runCatching {
                api.modifyThread("Bearer $token", s.threadId, GmailModifyRequestDto(removeLabelIds = listOf("UNREAD")))
                mailDao.setUnread(acc.accountId, s.threadId, false)
              }
            }
            LocalRuleAction.STAR -> if (!s.isStarred) {
              runCatching {
                api.modifyThread("Bearer $token", s.threadId, GmailModifyRequestDto(addLabelIds = listOf("STARRED")))
                mailDao.setStarred(acc.accountId, s.threadId, true)
              }
            }
            LocalRuleAction.ARCHIVE -> runCatching {
              api.modifyThread("Bearer $token", s.threadId, GmailModifyRequestDto(removeLabelIds = listOf("INBOX")))
              mailDao.deleteThread(acc.accountId, s.threadId)
            }
            LocalRuleAction.APPLY_LABEL -> {
              val labelId = rule.labelId?.takeIf { it.isNotBlank() }
              if (labelId != null && labelId !in s.labelIds) {
                runCatching {
                  api.modifyThread("Bearer $token", s.threadId, GmailModifyRequestDto(addLabelIds = listOf(labelId)))
                }
              }
            }
            LocalRuleAction.MARK_IMPORTANT -> if (!s.isImportant) {
              runCatching {
                api.modifyThread("Bearer $token", s.threadId, GmailModifyRequestDto(addLabelIds = listOf("IMPORTANT")))
              }
            }
            LocalRuleAction.TRASH -> runCatching {
              api.modifyThread("Bearer $token", s.threadId, GmailModifyRequestDto(addLabelIds = listOf("TRASH"), removeLabelIds = listOf("INBOX")))
              mailDao.deleteThread(acc.accountId, s.threadId)
            }
            null -> Unit
          }
        }
      }

      // Auto-save matching attachments per user-approved rules (§8 — never auto-opens files).
      runAutoSaveAttachmentRules(applicationContext, acc.accountId, token, api, summaries, attachmentSaveRuleDao, json)

      if (prefs.notifyNewMail) {
        summaries.filter { s ->
          s.isUnread &&
            s.threadId !in notifiedIds &&
            "CATEGORY_PROMOTIONS" !in s.labelIds &&
            (
              !prefs.notifyImportantOnly ||
                s.isImportant ||
                prefs.vipSenders.any { vip -> s.senderEmail.contains(vip, ignoreCase = true) }
              )
        }.forEach { s ->
          newlyNotifiable += s
          toMarkNotified += s.threadId
        }
      }
    }

    if (newlyNotifiable.isNotEmpty()) {
      MailSyncScheduler.notifyNewMails(applicationContext, newlyNotifiable)
      entry.prefs().markThreadIdsNotified(toMarkNotified)
    }

    maybeSendDailyBriefing(applicationContext, entry, prefs, accounts, mailDao, json)
    MailAiWidgetProvider.refreshAll(applicationContext)
    return Result.success()
  }
}
