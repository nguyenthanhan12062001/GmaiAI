package com.nexo.mailai.feature.inbox.impl

import com.nexo.mailai.core.model.MailThreadSummary
import com.nexo.mailai.core.model.ThreadDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionGroupingTest {

  @Test
  fun groupBySenderPrioritizesUnsubscribeAndAggregatesCounts() {
    val threads = listOf(
      MailThreadSummary("a", "t1", "Shopee", "news@shopee.vn", "Sale 12.12", "Giảm 50%", 200L, true, false, false, false, listOf("INBOX")),
      MailThreadSummary("a", "t2", "Shopee", "news@shopee.vn", "Sale 11.11", "Giảm 30%", 100L, false, false, false, false, listOf("INBOX")),
      MailThreadSummary("a", "t3", "Blog", "blog@example.com", "Digest", "Bài viết mới", 300L, true, false, false, false, listOf("INBOX")),
    )
    val details = mapOf(
      "t1" to ThreadDetail(
        accountId = "a",
        threadId = "t1",
        subject = "Sale 12.12",
        messages = emptyList(),
        unsubscribeUrl = "https://shopee.vn/unsub",
        unsubscribePostOneClick = true,
      ),
      "t3" to ThreadDetail(
        accountId = "a",
        threadId = "t3",
        subject = "Digest",
        messages = emptyList(),
        unsubscribeUrl = "javascript:alert(1)",
      ),
    )

    val grouped = SubscriptionGrouping.groupBySender(threads, details)
    assertEquals(2, grouped.size)
    assertEquals("news@shopee.vn", grouped.first().senderEmail)
    assertEquals(2, grouped.first().messageCount)
    assertEquals(1, grouped.first().unreadCount)
    assertTrue(grouped.first().unsubscribePostOneClick)
    assertEquals("https://shopee.vn/unsub", grouped.first().unsubscribeUrl)
    // Reject unsafe non-http(s) URLs.
    assertNull(grouped.last().unsubscribeUrl)
    assertFalse(SubscriptionGrouping.isSafeHttpsUrl("javascript:alert(1)"))
    assertTrue(SubscriptionGrouping.isSafeMailto("mailto:unsub@example.com"))
  }
}
