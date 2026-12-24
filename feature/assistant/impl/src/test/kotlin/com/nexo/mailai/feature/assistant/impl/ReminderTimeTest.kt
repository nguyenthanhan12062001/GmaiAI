package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.ReminderRepeat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class ReminderTimeTest {

  private val zone: ZoneId = ZoneOffset.UTC

  @Test
  fun resolveInMinutesCalculatesExactFutureTimestamp() {
    val nowMs = LocalDateTime.of(2026, 5, 10, 9, 0).atZone(zone).toInstant().toEpochMilli()
    val triggerMs = ReminderTime.resolveTriggerAtMs(inMinutes = 45, nowMs = nowMs, zoneId = zone).getOrThrow()
    assertEquals(nowMs + 45 * 60_000L, triggerMs)
  }

  @Test
  fun resolveTimeOnlyRollsToNextDayWhenTimeAlreadyPassedToday() {
    val nowMs = LocalDateTime.of(2026, 5, 10, 15, 0).atZone(zone).toInstant().toEpochMilli()
    val triggerMs = ReminderTime.resolveTriggerAtMs(timeStr = "09:30", nowMs = nowMs, zoneId = zone).getOrThrow()
    val expectedMs = LocalDateTime.of(2026, 5, 11, 9, 30).atZone(zone).toInstant().toEpochMilli()
    assertEquals(expectedMs, triggerMs)
  }

  @Test
  fun resolveDayAndIsoFormatsWorkCleanly() {
    val nowMs = LocalDateTime.of(2026, 5, 10, 9, 0).atZone(zone).toInstant().toEpochMilli()
    val tomorrowMs = ReminderTime.resolveTriggerAtMs(dayStr = "ngày mai", timeStr = "14h15", nowMs = nowMs, zoneId = zone).getOrThrow()
    val expectedTomorrow = LocalDateTime.of(2026, 5, 11, 14, 15).atZone(zone).toInstant().toEpochMilli()
    assertEquals(expectedTomorrow, tomorrowMs)

    val isoMs = ReminderTime.resolveTriggerAtMs(atIso = "2026-05-12T10:00:00Z", nowMs = nowMs, zoneId = zone).getOrThrow()
    val expectedIso = LocalDateTime.of(2026, 5, 12, 10, 0).atZone(zone).toInstant().toEpochMilli()
    assertEquals(expectedIso, isoMs)
  }

  @Test
  fun nextRepeatAdvancesPastNowForDailyAndWeekly() {
    val current = LocalDateTime.of(2026, 5, 1, 9, 0).atZone(zone).toInstant().toEpochMilli()
    val now = LocalDateTime.of(2026, 5, 3, 10, 0).atZone(zone).toInstant().toEpochMilli()

    assertNull(ReminderTime.nextRepeatTriggerMs(current, ReminderRepeat.NONE, now, zone))

    val nextDaily = ReminderTime.nextRepeatTriggerMs(current, ReminderRepeat.DAILY, now, zone)!!
    assertTrue(nextDaily > now)
    assertEquals(LocalDateTime.of(2026, 5, 4, 9, 0).atZone(zone).toInstant().toEpochMilli(), nextDaily)

    val nextWeekly = ReminderTime.nextRepeatTriggerMs(current, ReminderRepeat.WEEKLY, now, zone)!!
    assertEquals(LocalDateTime.of(2026, 5, 8, 9, 0).atZone(zone).toInstant().toEpochMilli(), nextWeekly)
  }
}
