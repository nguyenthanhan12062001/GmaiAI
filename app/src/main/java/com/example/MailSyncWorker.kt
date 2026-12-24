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
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.LocalRuleDao
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.database.MailThreadEntity
import com.nexo.mailai.core.database.OutboxDao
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
import com.nexo.mailai.feature.assistant.api.AiTextHelper
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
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
  fun api(): GmailApiService
  fun tokenProvider(): AccountTokenProvider
  fun json(): Json
  fun aiTextHelper(): AiTextHelper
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

  override suspend fun doWork(): Result {
    val entry = EntryPointAccessors.fromApplication(applicationContext, MailSyncEntryPoint::class.java)
    val prefs = entry.prefs().preferences.first()
    val accounts = entry.accountDao().getAccounts()
    val api = entry.api()
    val tokenProvider = entry.tokenProvider()
    val mailDao = entry.mailDao()
    val outboxDao = entry.outboxDao()
    val localRuleDao = entry.localRuleDao()
    val json = entry.json()

    // 1. Flush due scheduled outbox emails even if notifications are off
    val nowMs = System.currentTimeMillis()
    val dueItems = runCatching { outboxDao.getDueScheduledItems(nowMs) }.getOrDefault(emptyList())
    for (item in dueItems) {
      val accEmail = accounts.firstOrNull { it.accountId == item.accountId }?.email ?: continue
      val token = tokenProvider.getAccessToken(item.accountId).getOrNull() ?: continue
      val toList = runCatching { json.decodeFromString<List<String>>(item.toJson) }.getOrDefault(emptyList())
      val ccList = runCatching { json.decodeFromString<List<String>>(item.ccJson) }.getOrDefault(emptyList())
      val bccList = runCatching { json.decodeFromString<List<String>>(item.bccJson) }.getOrDefault(emptyList())
      if (toList.isEmpty()) continue
      val raw = GmailMimeCodec.buildRfc2822Raw(
        fromEmail = accEmail,
        to = toList,
        cc = ccList,
        bcc = bccList,
        subject = item.subject,
        body = item.body,
        inReplyTo = item.inReplyToHeader,
        htmlBody = item.htmlBody,
      )
      runCatching {
        api.sendMessage(
          "Bearer $token",
          GmailSendRequestDto(GmailMimeCodec.encodeBase64Url(raw), item.replyToThreadId),
        )
      }.onSuccess {
        outboxDao.deleteById(item.id)
      }.onFailure { err ->
        outboxDao.upsert(
          item.copy(
            status = OutboxStatus.FAILED.name,
            lastError = err.localizedMessage,
            retryCount = item.retryCount + 1,
          ),
        )
      }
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

      val summaries = coroutineScope {
        listDto.threads.orEmpty().map { ref ->
          async {
            runCatching { api.getThreadMetadata("Bearer $token", ref.id) }
              .getOrNull()?.let { GmailMimeCodec.toThreadSummary(acc.accountId, it) }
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
}
