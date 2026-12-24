package com.nexo.mailai.feature.assistant.impl

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.database.ReminderDao
import com.nexo.mailai.core.model.ReminderItem
import com.nexo.mailai.core.model.ReminderRepeat
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Pure Kotlin time resolution & formatting for email-derived reminders. */
object ReminderTime {
  private val clockFormatter = DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy")
  private val hmRegex = Regex("""^(\d{1,2})[:hH](\d{2})?$""")

  fun resolveTriggerAtMs(
    inMinutes: Int? = null,
    timeStr: String? = null,
    dayStr: String? = null,
    atIso: String? = null,
    repeat: ReminderRepeat = ReminderRepeat.NONE,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
  ): Result<Long> = runCatching {
    val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zoneId)
    if (inMinutes != null) {
      require(inMinutes in 1..(60 * 24 * 365)) { "Số phút hẹn nhắc phải từ 1 đến 525600." }
      return@runCatching now.plusMinutes(inMinutes.toLong()).atZone(zoneId).toInstant().toEpochMilli()
    }
    if (!atIso.isNullOrBlank()) {
      val trimmed = atIso.trim()
      val parsedMs = runCatching { Instant.parse(trimmed).toEpochMilli() }.getOrNull()
        ?: runCatching {
          LocalDateTime.parse(trimmed).atZone(zoneId).toInstant().toEpochMilli()
        }.getOrNull()
      if (parsedMs != null) {
        require(parsedMs > nowMs - 60_000L) { "Thời điểm nhắc phải nằm ở tương lai." }
        return@runCatching parsedMs
      }
    }

    val parsedTime = parseLocalTime(timeStr) ?: LocalTime.of(9, 0)
    val targetDate = parseTargetDate(dayStr, now, parsedTime, repeat)
    val candidate = LocalDateTime.of(targetDate, parsedTime)
    val resolved = if (dayStr.isNullOrBlank() && !candidate.isAfter(now)) {
      candidate.plusDays(if (repeat == ReminderRepeat.WEEKLY) 7 else 1)
    } else {
      candidate
    }
    resolved.atZone(zoneId).toInstant().toEpochMilli()
  }

  private fun parseLocalTime(raw: String?): LocalTime? {
    val clean = raw?.trim().orEmpty()
    if (clean.isEmpty()) return null
    val m = hmRegex.matchEntire(clean)
      ?: throw IllegalArgumentException("Giờ không hợp lệ '$clean' (ví dụ: 09:00 hoặc 14:30).")
    val hour = m.groupValues[1].toInt()
    val minute = m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: 0
    require(hour in 0..23 && minute in 0..59) { "Giờ phải trong khoảng 00:00 đến 23:59." }
    return LocalTime.of(hour, minute)
  }

  private fun parseTargetDate(
    dayStr: String?,
    now: LocalDateTime,
    targetTime: LocalTime,
    repeat: ReminderRepeat,
  ): LocalDate {
    val clean = dayStr?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (clean.isEmpty()) {
      return if (LocalDateTime.of(now.toLocalDate(), targetTime).isAfter(now)) {
        now.toLocalDate()
      } else {
        now.toLocalDate().plusDays(1)
      }
    }
    return when (clean) {
      "today", "hom nay", "hôm nay" -> now.toLocalDate()
      "tomorrow", "ngay mai", "ngày mai", "mai" -> now.toLocalDate().plusDays(1)
      else -> {
        parseDayOfWeek(clean)?.let { dow ->
          val today = now.toLocalDate()
          val nextOrSame = today.with(TemporalAdjusters.nextOrSame(dow))
          if (nextOrSame == today && !LocalDateTime.of(today, targetTime).isAfter(now)) {
            today.with(TemporalAdjusters.next(dow))
          } else {
            nextOrSame
          }
        } ?: runCatching { LocalDate.parse(clean) }.getOrElse {
          throw IllegalArgumentException("Ngày không hợp lệ '$dayStr' (dùng today, tomorrow, tên thứ hoặc YYYY-MM-DD).")
        }
      }
    }
  }

  private fun parseDayOfWeek(raw: String): DayOfWeek? = when (raw) {
    "mon", "monday", "thứ 2", "thu 2", "t2" -> DayOfWeek.MONDAY
    "tue", "tuesday", "thứ 3", "thu 3", "t3" -> DayOfWeek.TUESDAY
    "wed", "wednesday", "thứ 4", "thu 4", "t4" -> DayOfWeek.WEDNESDAY
    "thu", "thursday", "thứ 5", "thu 5", "t5" -> DayOfWeek.THURSDAY
    "fri", "friday", "thứ 6", "thu 6", "t6" -> DayOfWeek.FRIDAY
    "sat", "saturday", "thứ 7", "thu 7", "t7" -> DayOfWeek.SATURDAY
    "sun", "sunday", "chủ nhật", "chu nhat", "cn" -> DayOfWeek.SUNDAY
    else -> null
  }

  fun nextRepeatTriggerMs(
    currentTriggerMs: Long,
    repeat: ReminderRepeat,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
  ): Long? {
    if (repeat == ReminderRepeat.NONE) return null
    var dt = LocalDateTime.ofInstant(Instant.ofEpochMilli(currentTriggerMs), zoneId)
    val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zoneId)
    do {
      dt = when (repeat) {
        ReminderRepeat.DAILY -> dt.plusDays(1)
        ReminderRepeat.WEEKLY -> dt.plusWeeks(1)
        ReminderRepeat.NONE -> return null
      }
    } while (!dt.isAfter(now))
    return dt.atZone(zoneId).toInstant().toEpochMilli()
  }

  fun describe(
    triggerAtMs: Long,
    repeat: ReminderRepeat,
    zoneId: ZoneId = ZoneId.systemDefault(),
  ): String {
    val dt = LocalDateTime.ofInstant(Instant.ofEpochMilli(triggerAtMs), zoneId)
    val repLabel = when (repeat) {
      ReminderRepeat.NONE -> "một lần"
      ReminderRepeat.DAILY -> "hàng ngày"
      ReminderRepeat.WEEKLY -> "hàng tuần"
    }
    return "${clockFormatter.format(dt)} ($repLabel)"
  }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ReminderReceiverEntryPoint {
  fun reminderDao(): ReminderDao
  fun scheduler(): ReminderScheduler
}

class ReminderReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent?) {
    val reminderId = intent?.getStringExtra(ReminderScheduler.EXTRA_REMINDER_ID) ?: return
    val text = intent.getStringExtra(ReminderScheduler.EXTRA_TEXT).orEmpty().ifBlank { "Lời nhắc từ MailAI" }
    val conversationId = intent.getStringExtra(ReminderScheduler.EXTRA_CONVERSATION_ID)
    val pendingResult = goAsync()
    val appContext = context.applicationContext
    val entry = EntryPointAccessors.fromApplication(appContext, ReminderReceiverEntryPoint::class.java)

    CoroutineScope(SupervisorJob()).launch {
      try {
        val dao = entry.reminderDao()
        val scheduler = entry.scheduler()
        val row = dao.getReminder(reminderId)
        if (row != null && !row.isCancelled) {
          scheduler.postNotification(reminderId, row.text, row.conversationId)
          val repeat = runCatching { ReminderRepeat.valueOf(row.repeat) }.getOrDefault(ReminderRepeat.NONE)
          val nextMs = ReminderTime.nextRepeatTriggerMs(row.triggerAtMs, repeat)
          if (nextMs != null) {
            val updated = row.copy(triggerAtMs = nextMs)
            dao.upsertReminder(updated)
            scheduler.schedule(
              ReminderItem(
                id = updated.id,
                accountId = updated.accountId,
                conversationId = updated.conversationId,
                text = updated.text,
                triggerAtMs = updated.triggerAtMs,
                repeat = repeat,
                isCancelled = false,
                createdAtMs = updated.createdAtMs,
              ),
            )
          } else {
            dao.cancelReminder(row.id)
          }
        } else if (row == null) {
          scheduler.postNotification(reminderId, text, conversationId)
        }
      } finally {
        pendingResult.finish()
      }
    }
  }
}

@Singleton
class ReminderScheduler @Inject constructor(
  @ApplicationContext private val context: Context,
  private val reminderDao: ReminderDao,
  private val dispatchers: AppDispatchers,
) {
  companion object {
    const val CHANNEL_ID = "mailai_reminders"
    const val EXTRA_REMINDER_ID = "extra_reminder_id"
    const val EXTRA_TEXT = "extra_reminder_text"
    const val EXTRA_CONVERSATION_ID = "extra_conversation_id"
  }

  fun hasNotificationPermission(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
      PackageManager.PERMISSION_GRANTED
  }

  fun ensureChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = context.getSystemService(NotificationManager::class.java) ?: return
      if (manager.getNotificationChannel(CHANNEL_ID) == null) {
        val channel = NotificationChannel(
          CHANNEL_ID,
          "Nhắc việc từ email",
          NotificationManager.IMPORTANCE_HIGH,
        ).apply {
          description = "Thông báo nhắc trả lời hoặc xử lý công việc từ MailAI."
        }
        manager.createNotificationChannel(channel)
      }
    }
  }

  /** Uses Play-compliant inexact/allow-while-idle alarms without USE_EXACT_ALARM. */
  fun schedule(item: ReminderItem) {
    ensureChannel()
    val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
    val pi = buildBroadcastPendingIntent(item.id, item.text, item.conversationId)
    val triggerAt = item.triggerAtMs.coerceAtLeast(System.currentTimeMillis() + 5_000L)
    runCatching {
      alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
    }.onFailure {
      runCatching { alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAt, pi) }
    }
  }

  fun cancel(id: String) {
    val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
    val pi = buildBroadcastPendingIntent(id, "", null)
    alarmManager.cancel(pi)
    pi.cancel()
  }

  suspend fun rescheduleAllActive() = withContext(dispatchers.io) {
    ensureChannel()
    val now = System.currentTimeMillis()
    val rows = reminderDao.getAllActiveReminders()
    rows.forEach { row ->
      val repeat = runCatching { ReminderRepeat.valueOf(row.repeat) }.getOrDefault(ReminderRepeat.NONE)
      val targetMs = if (row.triggerAtMs < now - 60_000L && repeat != ReminderRepeat.NONE) {
        ReminderTime.nextRepeatTriggerMs(row.triggerAtMs, repeat, now)?.also { next ->
          reminderDao.upsertReminder(row.copy(triggerAtMs = next))
        } ?: row.triggerAtMs
      } else {
        row.triggerAtMs
      }
      schedule(
        ReminderItem(
          id = row.id,
          accountId = row.accountId,
          conversationId = row.conversationId,
          text = row.text,
          triggerAtMs = targetMs,
          repeat = repeat,
          isCancelled = row.isCancelled,
          createdAtMs = row.createdAtMs,
        ),
      )
    }
  }

  internal fun postNotification(id: String, text: String, conversationId: String?) {
    if (!hasNotificationPermission()) return
    ensureChannel()
    val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
      if (!conversationId.isNullOrBlank()) {
        putExtra(EXTRA_CONVERSATION_ID, conversationId)
      }
    }
    val contentIntent = launchIntent?.let {
      PendingIntent.getActivity(
        context,
        id.hashCode(),
        it,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    }
    val notif = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_popup_reminder)
      .setContentTitle("Nhắc việc MailAI")
      .setContentText(text)
      .setStyle(NotificationCompat.BigTextStyle().bigText(text))
      .setAutoCancel(true)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .apply { if (contentIntent != null) setContentIntent(contentIntent) }
      .build()
    runCatching {
      NotificationManagerCompat.from(context).notify(id.hashCode(), notif)
    }
  }

  private fun buildBroadcastPendingIntent(id: String, text: String, conversationId: String?): PendingIntent {
    val intent = Intent(context, ReminderReceiver::class.java).apply {
      putExtra(EXTRA_REMINDER_ID, id)
      putExtra(EXTRA_TEXT, text)
      if (!conversationId.isNullOrBlank()) putExtra(EXTRA_CONVERSATION_ID, conversationId)
    }
    return PendingIntent.getBroadcast(
      context,
      id.hashCode(),
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }
}
