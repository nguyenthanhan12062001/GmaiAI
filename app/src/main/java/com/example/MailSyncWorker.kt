package com.example

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.LocalRuleDao
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.database.MailThreadEntity
import com.nexo.mailai.core.database.OutboxDao
import com.nexo.mailai.core.database.TrackedRecordDao
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.model.LocalRuleAction
import com.nexo.mailai.core.model.MailFolder
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.OutboxStatus
import com.nexo.mailai.core.network.AccountTokenProvider
import com.nexo.mailai.core.network.GmailApiService
import com.nexo.mailai.core.network.GmailMimeCodec
import com.nexo.mailai.core.network.GmailModifyRequestDto
import com.nexo.mailai.core.network.GmailSendRequestDto
import com.nexo.mailai.core.network.OutboxAttachmentHelper
import com.nexo.mailai.core.network.OutboxWorkScheduler
import com.nexo.mailai.core.network.WaitReplyScheduler
import com.nexo.mailai.feature.assistant.api.AiTextHelper
import dagger.Binds
import dagger.Module
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

@EntryPoint
@InstallIn(SingletonComponent::class)
interface MailSyncEntryPoint {
  fun prefs(): UserPreferencesDataSource
  fun accountDao(): AccountDao
  fun mailDao(): MailDao
  fun outboxDao(): OutboxDao
  fun localRuleDao(): LocalRuleDao
  fun trackedRecordDao(): TrackedRecordDao
  fun api(): GmailApiService
  fun tokenProvider(): AccountTokenProvider
  fun json(): Json
  fun aiTextHelper(): AiTextHelper
}

@Singleton
class WorkManagerOutboxScheduler @Inject constructor(
  @ApplicationContext private val context: Context,
) : OutboxWorkScheduler {
  override fun schedule(outboxId: String, scheduledAtMs: Long) {
    val delayMs = if (scheduledAtMs > 0L) (scheduledAtMs - System.currentTimeMillis()).coerceAtLeast(0L) else 0L
    val constraints = Constraints.Builder()
      .setRequiredNetworkType(NetworkType.CONNECTED)
      .build()
    val request = OneTimeWorkRequestBuilder<MailSyncWorker>()
      .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
      .setConstraints(constraints)
      .setInputData(Data.Builder().putString(MailSyncWorker.KEY_OUTBOX_ID, outboxId).build())
      .build()
    WorkManager.getInstance(context.applicationContext)
      .enqueueUniqueWork(uniqueName(outboxId), ExistingWorkPolicy.REPLACE, request)
  }

  override fun cancel(outboxId: String) {
    WorkManager.getInstance(context.applicationContext).cancelUniqueWork(uniqueName(outboxId))
  }

  private fun uniqueName(outboxId: String) = "mailai_outbox_$outboxId"
}

@Singleton
class WorkManagerWaitReplyScheduler @Inject constructor(
  @ApplicationContext private val context: Context,
) : WaitReplyScheduler {
  override fun schedule(recordId: String, checkAtMs: Long) {
    val delayMs = (checkAtMs - System.currentTimeMillis()).coerceAtLeast(0L)
    val constraints = Constraints.Builder()
      .setRequiredNetworkType(NetworkType.CONNECTED)
      .build()
    val request = OneTimeWorkRequestBuilder<MailSyncWorker>()
      .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
      .setConstraints(constraints)
      .setInputData(Data.Builder().putString(MailSyncWorker.KEY_WAIT_REPLY_ID, recordId).build())
      .build()
    WorkManager.getInstance(context.applicationContext)
      .enqueueUniqueWork(uniqueName(recordId), ExistingWorkPolicy.REPLACE, request)
  }

  override fun cancel(recordId: String) {
    WorkManager.getInstance(context.applicationContext).cancelUniqueWork(uniqueName(recordId))
  }

  private fun uniqueName(recordId: String) = "mailai_wait_reply_$recordId"
}

@Module
@InstallIn(SingletonComponent::class)
abstract class OutboxSchedulerModule {
  @Binds
  @Singleton
  abstract fun bindOutboxWorkScheduler(impl: WorkManagerOutboxScheduler): OutboxWorkScheduler

  @Binds
  @Singleton
  abstract fun bindWaitReplyScheduler(impl: WorkManagerWaitReplyScheduler): WaitReplyScheduler
}

object MailSyncScheduler {
  const val UNIQUE_WORK_NAME = "mailai_periodic_sync"
  const val CHANNEL_ID = "mailai_new_mail"
  const val BRIEFING_CHANNEL_ID = "mailai_daily_briefing"
  private const val GROUP_KEY = "mailai_new_mail_group"
  private const val SUMMARY_ID = 900100
  private const val BRIEFING_NOTIF_ID = 900200

  fun apply(context: Context, enabled: Boolean, intervalMinutes: Int, wifiOnly: Boolean) {
    val wm = WorkManager.getInstance(context.applicationContext)
    if (!enabled) {
      wm.cancelUniqueWork(UNIQUE_WORK_NAME)
      return
    }
    val constraints = Constraints.Builder()
      .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
      .build()
    val request = PeriodicWorkRequestBuilder<MailSyncWorker>(
      intervalMinutes.coerceAtLeast(15).toLong(),
      TimeUnit.MINUTES,
    )
      .setConstraints(constraints)
      .build()
    wm.enqueueUniquePeriodicWork(UNIQUE_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
  }

  suspend fun rescheduleFromPrefs(context: Context) {
    val entry = EntryPointAccessors.fromApplication(context.applicationContext, MailSyncEntryPoint::class.java)
    val p = entry.prefs().preferences.first()
    apply(context, p.syncEnabled || p.dailyBriefingEnabled, p.syncIntervalMinutes, p.syncWifiOnly)
  }

  internal fun ensureChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = context.getSystemService(NotificationManager::class.java) ?: return
      if (manager.getNotificationChannel(CHANNEL_ID) == null) {
        val channel = NotificationChannel(
          CHANNEL_ID,
          "Email mới",
          NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
          description = "Thông báo email mới và email quan trọng từ MailAI."
        }
        manager.createNotificationChannel(channel)
      }
      if (manager.getNotificationChannel(BRIEFING_CHANNEL_ID) == null) {
        val briefingChannel = NotificationChannel(
          BRIEFING_CHANNEL_ID,
          "Bản tin hộp thư",
          NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
          description = "Bản tin tóm tắt email sáng/tối bằng AI từ MailAI."
        }
        manager.createNotificationChannel(briefingChannel)
      }
    }
  }

  internal fun hasNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
      PackageManager.PERMISSION_GRANTED
  }

  internal fun notifyNewMails(context: Context, threads: List<MailThreadSummary>) {
    if (threads.isEmpty() || !hasNotificationPermission(context)) return
    ensureChannel(context)
    val nm = NotificationManagerCompat.from(context)
    val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }
    val pi = launchIntent?.let {
      PendingIntent.getActivity(context, SUMMARY_ID, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    threads.take(5).forEach { t ->
      val notif = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_dialog_email)
        .setContentTitle(t.senderName.ifBlank { t.senderEmail })
        .setContentText(t.subject)
        .setSubText(t.snippet.take(80))
        .setGroup(GROUP_KEY)
        .setAutoCancel(true)
        .apply { if (pi != null) setContentIntent(pi) }
        .build()
      runCatching { nm.notify(t.threadId.hashCode(), notif) }
    }

    if (threads.size > 1) {
      val summary = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_dialog_email)
        .setContentTitle("${threads.size} email mới")
        .setContentText(threads.take(3).joinToString(", ") { it.senderName.ifBlank { it.senderEmail } })
        .setGroup(GROUP_KEY)
        .setGroupSummary(true)
        .setAutoCancel(true)
        .apply { if (pi != null) setContentIntent(pi) }
        .build()
      runCatching { nm.notify(SUMMARY_ID, summary) }
    }
  }

  internal fun notifyDailyBriefing(context: Context, title: String, summaryText: String) {
    if (summaryText.isBlank() || !hasNotificationPermission(context)) return
    ensureChannel(context)
    val nm = NotificationManagerCompat.from(context)
    val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
      putExtra(MailAiWidgetProvider.EXTRA_OPEN_TAB, MailAiWidgetProvider.TAB_CHAT)
    }
    val pi = launchIntent?.let {
      PendingIntent.getActivity(
        context,
        BRIEFING_NOTIF_ID,
        it,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    }
    val notif = NotificationCompat.Builder(context, BRIEFING_CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_dialog_info)
      .setContentTitle(title)
      .setContentText(summaryText)
      .setStyle(NotificationCompat.BigTextStyle().bigText(summaryText))
      .setAutoCancel(true)
      .apply { if (pi != null) setContentIntent(pi) }
      .build()
    runCatching { nm.notify(BRIEFING_NOTIF_ID, notif) }
  }
}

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
      val sentOrSkipped = sendOutboxItem(item, accounts, api, tokenProvider, outboxDao, json)
      return if (sentOrSkipped) Result.success() else Result.retry()
    }

    // Dedicated OneTimeWorkRequest path for wait-for-reply check at due time.
    val targetWaitId = inputData.getString(KEY_WAIT_REPLY_ID)
    if (!targetWaitId.isNullOrBlank()) {
      val rec = trackedRecordDao.getById(targetWaitId) ?: return Result.success()
      checkAndNotifyWaitingReply(rec, accounts, api, tokenProvider, trackedRecordDao)
      return Result.success()
    }

    // 1. Flush due scheduled or offline-queued outbox emails & due wait-reply checks even if sync notifications are off
    val nowMs = System.currentTimeMillis()
    val dueItems = runCatching { outboxDao.getDueItems(nowMs) }.getOrDefault(emptyList())
    for (item in dueItems) {
      sendOutboxItem(item, accounts, api, tokenProvider, outboxDao, json)
    }
    val dueWaits = runCatching { trackedRecordDao.getDueWaitingReplies(nowMs) }.getOrDefault(emptyList())
    for (rec in dueWaits) {
      checkAndNotifyWaitingReply(rec, accounts, api, tokenProvider, trackedRecordDao)
    }

    if (!prefs.syncEnabled) {
      maybeSendDailyBriefing(entry, prefs, accounts, mailDao, json)
      MailAiWidgetProvider.refreshAll(applicationContext)
      return Result.success()
    }

    val notifiedIds = entry.prefs().notifiedThreadIds.first()
    val newlyNotifiable = mutableListOf<MailThreadSummary>()
    val toMarkNotified = mutableSetOf<String>()

    for (acc in accounts) {
      val token = tokenProvider.getAccessToken(acc.accountId).getOrNull() ?: continue
      val listDto = runCatching {
        api.listThreads(auth = "Bearer $token", query = "in:inbox", maxResults = 15)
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
            null -> Unit
          }
        }
      }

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

    maybeSendDailyBriefing(entry, prefs, accounts, mailDao, json)
    MailAiWidgetProvider.refreshAll(applicationContext)
    return Result.success()
  }

  private suspend fun maybeSendDailyBriefing(
    entry: MailSyncEntryPoint,
    prefs: com.nexo.mailai.core.model.AppPreferences,
    accounts: List<com.nexo.mailai.core.database.AccountEntity>,
    mailDao: MailDao,
    json: Json,
  ) {
    if (!prefs.dailyBriefingEnabled || accounts.isEmpty()) return
    val cal = Calendar.getInstance()
    val hour = cal.get(Calendar.HOUR_OF_DAY)
    val slot = when (hour) {
      prefs.dailyBriefingMorningHour, (prefs.dailyBriefingMorningHour + 1) -> "AM"
      prefs.dailyBriefingEveningHour, (prefs.dailyBriefingEveningHour + 1).coerceAtMost(23) -> "PM"
      else -> null
    } ?: return
    val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    val slotKey = "${dateStr}_$slot"
    if (entry.prefs().lastBriefingSlotKey.first() == slotKey) return

    val active = accounts.firstOrNull { it.isActive } ?: accounts.first()
    val topEntities = runCatching { mailDao.getTopInboxThreads(active.accountId, 15) }.getOrDefault(emptyList())
    if (topEntities.isEmpty()) return
    val summaries = topEntities.map { e ->
      MailThreadSummary(
        accountId = e.accountId,
        threadId = e.threadId,
        senderName = e.senderName,
        senderEmail = e.senderEmail,
        subject = e.subject,
        snippet = e.snippet,
        timestampMs = e.timestampMs,
        isUnread = e.isUnread,
        isStarred = e.isStarred,
        isImportant = e.isImportant,
        hasAttachments = e.hasAttachments,
        labelIds = runCatching { json.decodeFromString<List<String>>(e.labelIdsJson) }.getOrDefault(emptyList()),
        messageCount = e.messageCount,
        avatarColorIndex = e.avatarColorIndex,
      )
    }
    val title = if (slot == "AM") "Bản tin hộp thư buổi sáng" else "Bản tin hộp thư buổi tối"
    entry.aiTextHelper().generateDailyBriefing(summaries, prefs.aiProvider, prefs.kiloModelId)
      .onSuccess { text ->
        entry.prefs().setLastBriefingSlotKey(slotKey)
        MailSyncScheduler.notifyDailyBriefing(applicationContext, title, text.trim())
      }
  }

  private suspend fun sendOutboxItem(
    item: com.nexo.mailai.core.database.OutboxEntity,
    accounts: List<com.nexo.mailai.core.database.AccountEntity>,
    api: GmailApiService,
    tokenProvider: AccountTokenProvider,
    outboxDao: OutboxDao,
    json: Json,
  ): Boolean {
    if (item.scheduledAtMs > System.currentTimeMillis()) return true
    val accEmail = accounts.firstOrNull { it.accountId == item.accountId }?.email ?: return true
    val toList = runCatching { json.decodeFromString<List<String>>(item.toJson) }.getOrDefault(emptyList())
    val ccList = runCatching { json.decodeFromString<List<String>>(item.ccJson) }.getOrDefault(emptyList())
    val bccList = runCatching { json.decodeFromString<List<String>>(item.bccJson) }.getOrDefault(emptyList())
    if (toList.isEmpty()) return true
    if (outboxDao.claimForSending(item.id) == 0) return true

    val token = tokenProvider.getAccessToken(item.accountId).getOrElse { err ->
      outboxDao.upsert(
        item.copy(
          status = OutboxStatus.FAILED.name,
          lastError = err.localizedMessage ?: "Không lấy được quyền truy cập Gmail",
          retryCount = item.retryCount + 1,
        ),
      )
      return false
    }
    val uriStrings = runCatching { json.decodeFromString<List<String>>(item.attachmentUrisJson) }.getOrDefault(emptyList())
    val attachments = OutboxAttachmentHelper.readAttachments(applicationContext, uriStrings)
    val raw = GmailMimeCodec.buildRfc2822Raw(
      fromEmail = accEmail,
      to = toList,
      cc = ccList,
      bcc = bccList,
      subject = item.subject,
      body = item.body,
      inReplyTo = item.inReplyToHeader,
      htmlBody = item.htmlBody,
      attachments = attachments,
    )
    return runCatching {
      api.sendMessage(
        "Bearer $token",
        GmailSendRequestDto(GmailMimeCodec.encodeBase64Url(raw), item.replyToThreadId),
      )
    }.fold(
      onSuccess = {
        outboxDao.deleteById(item.id)
        OutboxAttachmentHelper.deleteOutboxAttachments(applicationContext, item.id)
        true
      },
      onFailure = { err ->
        outboxDao.upsert(
          item.copy(
            status = OutboxStatus.FAILED.name,
            lastError = err.localizedMessage,
            retryCount = item.retryCount + 1,
          ),
        )
        false
      },
    )
  }

  private suspend fun checkAndNotifyWaitingReply(
    rec: com.nexo.mailai.core.database.TrackedRecordEntity,
    accounts: List<com.nexo.mailai.core.database.AccountEntity>,
    api: GmailApiService,
    tokenProvider: AccountTokenProvider,
    trackedRecordDao: TrackedRecordDao,
  ) {
    if (rec.status != "open" || rec.threadId.isBlank()) return
    val acc = accounts.firstOrNull { it.accountId == rec.accountId } ?: return
    val token = tokenProvider.getAccessToken(acc.accountId).getOrNull() ?: return
    val dto = runCatching { api.getThreadMetadata("Bearer $token", rec.threadId) }.getOrNull() ?: return
    val detail = GmailMimeCodec.toThreadDetail(acc.accountId, dto)
    val hasReply = detail.messages.any { m ->
      m.dateMs > rec.createdAtMs && !m.fromEmail.equals(acc.email, ignoreCase = true)
    }
    trackedRecordDao.updateStatus(rec.id, "done", System.currentTimeMillis())
    if (!hasReply && MailSyncScheduler.hasNotificationPermission(applicationContext)) {
      MailSyncScheduler.ensureChannel(applicationContext)
      val launchIntent = applicationContext.packageManager.getLaunchIntentForPackage(applicationContext.packageName)?.apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
      }
      val pi = launchIntent?.let {
        PendingIntent.getActivity(
          applicationContext,
          rec.id.hashCode(),
          it,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      }
      val notif = NotificationCompat.Builder(applicationContext, MailSyncScheduler.CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_dialog_email)
        .setContentTitle("Chưa có phản hồi: ${rec.title}")
        .setContentText(
          buildString {
            append(rec.counterparty.ifBlank { "Đối phương" })
            append(" chưa trả lời thư này.")
            if (rec.notes.isNotBlank()) append(" (${rec.notes})")
          },
        )
        .setAutoCancel(true)
        .apply { if (pi != null) setContentIntent(pi) }
        .build()
      runCatching { NotificationManagerCompat.from(applicationContext).notify(rec.id.hashCode(), notif) }
    }
  }
}
