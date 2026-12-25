package com.example

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.nexo.mailai.core.database.AccountEntity
import com.nexo.mailai.core.database.AttachmentSaveRuleDao
import com.nexo.mailai.core.database.MailDao
import com.nexo.mailai.core.database.OutboxDao
import com.nexo.mailai.core.database.OutboxEntity
import com.nexo.mailai.core.database.TrackedRecordDao
import com.nexo.mailai.core.database.TrackedRecordEntity
import com.nexo.mailai.core.model.AppPreferences
import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.OutboxStatus
import com.nexo.mailai.core.network.AccountTokenProvider
import com.nexo.mailai.core.network.GmailApiService
import com.nexo.mailai.core.network.GmailMimeCodec
import com.nexo.mailai.core.network.GmailSendRequestDto
import com.nexo.mailai.core.network.OutboxAttachmentHelper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal suspend fun maybeSendDailyBriefing(
  context: Context,
  entry: MailSyncEntryPoint,
  prefs: AppPreferences,
  accounts: List<AccountEntity>,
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
      MailSyncScheduler.notifyDailyBriefing(context, title, text.trim())
    }
}

internal suspend fun sendOutboxItem(
  context: Context,
  item: OutboxEntity,
  accounts: List<AccountEntity>,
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
  val attachments = OutboxAttachmentHelper.readAttachments(context, uriStrings)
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
      OutboxAttachmentHelper.deleteOutboxAttachments(context, item.id)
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

internal suspend fun checkAndNotifyWaitingReply(
  context: Context,
  rec: TrackedRecordEntity,
  accounts: List<AccountEntity>,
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
  if (!hasReply && MailSyncScheduler.hasNotificationPermission(context)) {
    MailSyncScheduler.ensureChannel(context)
    val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }
    val pi = launchIntent?.let {
      PendingIntent.getActivity(
        context,
        rec.id.hashCode(),
        it,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    }
    val notif = NotificationCompat.Builder(context, MailSyncScheduler.CHANNEL_ID)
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
    runCatching { NotificationManagerCompat.from(context).notify(rec.id.hashCode(), notif) }
  }
}

internal suspend fun runAutoSaveAttachmentRules(
  context: Context,
  accountId: String,
  token: String,
  api: GmailApiService,
  summaries: List<MailThreadSummary>,
  ruleDao: AttachmentSaveRuleDao,
  json: Json,
) {
  val rules = runCatching { ruleDao.getEnabled(accountId) }.getOrDefault(emptyList())
  if (rules.isEmpty()) return
  val withAtt = summaries.filter { it.hasAttachments }
  if (withAtt.isEmpty()) return

  val monthFolder = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
  val safeAccount = accountId.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "acc" }

  for (rule in rules) {
    val senderKey = rule.senderContains.trim().lowercase(Locale.ROOT)
    if (senderKey.isEmpty()) continue
    val extFilter = rule.fileExtFilter.trim().lowercase(Locale.ROOT).trimStart('.')
    val savedKeys = runCatching { json.decodeFromString<List<String>>(rule.savedKeysJson) }
      .getOrDefault(emptyList())
      .toMutableSet()
    var ruleChanged = false
    val safeFolder = rule.folderName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "saved" }
    val targetDir = File(context.filesDir, "workspace/$safeAccount/auto/$safeFolder/$monthFolder")

    for (s in withAtt) {
      val matchesSender = s.senderEmail.lowercase(Locale.ROOT).contains(senderKey) ||
        s.senderName.lowercase(Locale.ROOT).contains(senderKey)
      if (!matchesSender) continue
      val dto = runCatching { api.getThread("Bearer $token", s.threadId) }.getOrNull() ?: continue
      val detail = GmailMimeCodec.toThreadDetail(accountId, dto)
      for (msg in detail.messages) {
        for (att in msg.attachments) {
          val dedupeKey = "${msg.messageId}:${att.id}"
          if (dedupeKey in savedKeys) continue
          val ext = att.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
          if (extFilter.isNotEmpty() && ext != extFilter) continue
          val bytes = runCatching {
            val b64 = api.getAttachment("Bearer $token", msg.messageId, att.id).data.orEmpty()
            if (b64.isBlank()) null else {
              android.util.Base64.decode(b64, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP)
            }
          }.getOrNull() ?: continue
          val safeName = att.fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "file" }.take(80)
          runCatching {
            if (!targetDir.exists()) targetDir.mkdirs()
            val outFile = File(targetDir, safeName)
            if (outFile.canonicalPath.startsWith(targetDir.canonicalPath)) {
              outFile.writeBytes(bytes)
              savedKeys += dedupeKey
              ruleChanged = true
            }
          }
        }
      }
    }
    if (ruleChanged) {
      val trimmed = savedKeys.toList().takeLast(300)
      runCatching { ruleDao.upsert(rule.copy(savedKeysJson = json.encodeToString(trimmed))) }
    }
  }
}
