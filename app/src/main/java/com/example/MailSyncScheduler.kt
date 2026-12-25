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
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.AttachmentSaveRuleDao
import com.nexo.mailai.core.database.LocalRuleDao
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.database.OutboxDao
import com.nexo.mailai.core.database.RecurringTaskDao
import com.nexo.mailai.core.database.TrackedRecordDao
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.network.AccountTokenProvider
import com.nexo.mailai.core.network.GmailApiService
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
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

@EntryPoint
@InstallIn(SingletonComponent::class)
interface MailSyncEntryPoint {
  fun prefs(): UserPreferencesDataSource
  fun accountDao(): AccountDao
  fun mailDao(): MailDao
  fun outboxDao(): OutboxDao
  fun localRuleDao(): LocalRuleDao
  fun trackedRecordDao(): TrackedRecordDao
  fun recurringTaskDao(): RecurringTaskDao
  fun attachmentSaveRuleDao(): AttachmentSaveRuleDao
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

  internal fun notifyRecurringTask(context: Context, taskId: String, title: String, prompt: String) {
    if (!hasNotificationPermission(context)) return
    ensureChannel(context)
    val nm = NotificationManagerCompat.from(context)
    val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
      putExtra(MailAiWidgetProvider.EXTRA_OPEN_TAB, MailAiWidgetProvider.TAB_CHAT)
    }
    val pi = launchIntent?.let {
      PendingIntent.getActivity(
        context,
        taskId.hashCode(),
        it,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    }
    val body = "Tác vụ định kỳ đến lịch (chỉ nhắc, không tự gửi mail): ${prompt.take(180)}"
    val notif = NotificationCompat.Builder(context, BRIEFING_CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_dialog_info)
      .setContentTitle(title)
      .setContentText(body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setAutoCancel(true)
      .apply { if (pi != null) setContentIntent(pi) }
      .build()
    runCatching { nm.notify(taskId.hashCode(), notif) }
  }
}
