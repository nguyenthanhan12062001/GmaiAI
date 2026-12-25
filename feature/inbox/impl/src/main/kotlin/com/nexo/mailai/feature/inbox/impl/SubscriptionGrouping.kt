package com.nexo.mailai.feature.inbox.impl

import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.SubscriptionSenderSummary
import com.nexo.mailai.core.model.ThreadDetail

/** Pure-Kotlin grouping & URL validation helpers for Subscription Cleaner. */
internal object SubscriptionGrouping {

  fun isSafeHttpsUrl(raw: String?): Boolean {
    val clean = raw?.trim().orEmpty()
    return clean.startsWith("https://", ignoreCase = true) || clean.startsWith("http://", ignoreCase = true)
  }

  fun isSafeMailto(raw: String?): Boolean {
    val clean = raw?.trim().orEmpty()
    return clean.startsWith("mailto:", ignoreCase = true)
  }

  fun groupBySender(
    threads: List<MailThreadSummary>,
    detailsByThreadId: Map<String, ThreadDetail>,
  ): List<SubscriptionSenderSummary> {
    if (threads.isEmpty()) return emptyList()
    return threads
      .groupBy { it.senderEmail.trim().lowercase().ifBlank { it.senderName.trim().lowercase() } }
      .map { (_, items) ->
        val sorted = items.sortedByDescending { it.timestampMs }
        val latest = sorted.first()
        val detailWithUnsub = sorted.firstNotNullOfOrNull { s ->
          detailsByThreadId[s.threadId]?.takeIf {
            !it.unsubscribeUrl.isNullOrBlank() || !it.unsubscribeMailto.isNullOrBlank()
          }
        }
        val latestDetail = detailWithUnsub ?: detailsByThreadId[latest.threadId]
        SubscriptionSenderSummary(
          senderEmail = latest.senderEmail.ifBlank { latest.senderName },
          senderName = latest.senderName.ifBlank { latest.senderEmail },
          latestSubject = latest.subject.ifBlank { "(Không tiêu đề)" },
          messageCount = sorted.size,
          unreadCount = sorted.count { it.isUnread },
          unsubscribeUrl = latestDetail?.unsubscribeUrl?.takeIf { isSafeHttpsUrl(it) },
          unsubscribeMailto = latestDetail?.unsubscribeMailto?.takeIf { it.isNotBlank() },
          unsubscribePostOneClick = latestDetail?.unsubscribePostOneClick == true,
          threadIds = sorted.map { it.threadId }.distinct(),
        )
      }
      .sortedWith(
        compareByDescending<SubscriptionSenderSummary> { it.unsubscribeUrl != null || it.unsubscribeMailto != null }
          .thenByDescending { it.messageCount },
      )
  }
}
