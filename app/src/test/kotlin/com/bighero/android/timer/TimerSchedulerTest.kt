package com.bighero.android.timer

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class TimerSchedulerTest {

  private val shanghaiZone: ZoneId = ZoneId.of("Asia/Shanghai")

  private fun epochMs(
    year: Int,
    month: Int,
    day: Int,
    hour: Int,
    minute: Int,
    second: Int,
    millis: Int = 0,
  ): Long {
    return LocalDateTime.of(year, month, day, hour, minute, second, millis * 1_000_000)
      .atZone(shanghaiZone)
      .toInstant()
      .toEpochMilli()
  }

  @Test
  fun computeDelaySecondsUntil_supportsSecondPrecisionAndTomorrowRollover() {
    val now = LocalDateTime.of(2026, 12, 13, 14, 20, 10)

    // 15 seconds later today -> 14:20:25
    val (delaySec1, tomorrow1) = TimerScheduler.computeDelaySecondsUntil(now, 14, 20, 25)
    assertEquals(15L, delaySec1)
    assertFalse(tomorrow1)

    // Exact same second rolls over to tomorrow (24h = 86400s)
    val (delaySec2, tomorrow2) = TimerScheduler.computeDelaySecondsUntil(now, 14, 20, 10)
    assertEquals(86_400L, delaySec2)
    assertTrue(tomorrow2)
  }

  @Test
  fun computeTargetEpochMs_subSecondPrecisionAndZeroDrift() = runTest {
    // Now is 14:20:10.750; target is 14:20:15.000 -> exact wait is 4,250 ms
    val baseMs = epochMs(2026, 12, 13, 14, 20, 10, millis = 750)
    val (targetMs, isTomorrow) = TimerScheduler.computeTargetEpochMs(
      nowEpochMs = baseMs,
      zoneId = shanghaiZone,
      hour = 14,
      minute = 20,
      second = 15,
    )
    assertFalse(isTomorrow)
    assertEquals(4_250L, targetMs - baseMs)

    var triggeredAtVirtualMs = -1L
    val scheduler = TimerScheduler(
      workDispatcher = StandardTestDispatcher(testScheduler),
      nowEpochMsProvider = { baseMs + testScheduler.currentTime },
      zoneId = shanghaiZone,
      onTriggerStart = { _, _ ->
        triggeredAtVirtualMs = testScheduler.currentTime
        true
      },
      onTriggerStop = {},
    )
    try {
      scheduler.scheduleAtClockTime(
        hour = 14,
        minute = 20,
        second = 15,
        durationSeconds = 0L,
        autoLockScreen = false,
        accountId = "acc1",
        accountName = "账号 1",
      )
      runCurrent()
      assertEquals(TimerPhase.WAITING, scheduler.state.value.phase)
      // At 4249ms it must NOT have triggered yet
      advanceTimeBy(4_249L)
      runCurrent()
      assertEquals(-1L, triggeredAtVirtualMs)
      assertEquals(TimerPhase.WAITING, scheduler.state.value.phase)

      // At 4250ms it triggers right on the exact .000 whole-second boundary
      advanceTimeBy(1L)
      runCurrent()
      assertEquals(4_250L, triggeredAtVirtualMs)
      assertEquals(TimerPhase.RUNNING, scheduler.state.value.phase)
    } finally {
      scheduler.shutdown()
    }
  }

  @Test
  fun scheduleAtClockTime_waitsExactSecondsThenRunsForExactDurationSeconds() = runTest {
    var starts = 0
    var stops = 0
    var autoLocked = false
    val baseMs = epochMs(2026, 12, 13, 20, 0, 0)
    val scheduler = TimerScheduler(
      workDispatcher = StandardTestDispatcher(testScheduler),
      nowEpochMsProvider = { baseMs + testScheduler.currentTime },
      zoneId = shanghaiZone,
      onTriggerStart = { _, autoLock ->
        starts++
        autoLocked = autoLock
        true
      },
      onTriggerStop = { _ -> stops++ },
    )
    try {
      // Schedule at 20:00:15 (15s later), run for 10 seconds
      val (delaySec, isTomorrow) = scheduler.scheduleAtClockTime(
        hour = 20,
        minute = 0,
        second = 15,
        durationSeconds = 10L,
        autoLockScreen = true,
        accountId = "acc1",
        accountName = "账号 1",
      )
      assertEquals(15L, delaySec)
      assertFalse(isTomorrow)

      runCurrent()
      assertEquals(TimerPhase.WAITING, scheduler.state.value.phase)
      assertEquals("今日 20:00:15", scheduler.state.value.targetClockLabel)
      assertEquals(15L, scheduler.state.value.remainingSec)
      assertEquals(0, starts)

      advanceTimeBy(15_000L)
      runCurrent()
      assertEquals(1, starts)
      assertTrue(autoLocked)
      assertEquals(TimerPhase.RUNNING, scheduler.state.value.phase)
      assertEquals(10L, scheduler.state.value.remainingSec)

      advanceTimeBy(10_000L)
      runCurrent()
      assertEquals(1, stops)
      assertEquals(TimerPhase.IDLE, scheduler.state.value.phase)
      assertFalse(scheduler.state.value.isActive)
    } finally {
      scheduler.shutdown()
    }
  }

  @Test
  fun startNow_skipsWaitingAndCancelStopsRunningTask() = runTest {
    var starts = 0
    var stops = 0
    val baseMs = epochMs(2026, 12, 13, 10, 0, 0)
    val scheduler = TimerScheduler(
      workDispatcher = StandardTestDispatcher(testScheduler),
      nowEpochMsProvider = { baseMs + testScheduler.currentTime },
      zoneId = shanghaiZone,
      onTriggerStart = { _, _ ->
        starts++
        true
      },
      onTriggerStop = { _ -> stops++ },
    )
    try {
      scheduler.scheduleAtClockTime(
        hour = 11,
        minute = 0,
        second = 30,
        durationSeconds = 0L,
        autoLockScreen = false,
        accountId = "acc1",
        accountName = "账号 1",
      )
      runCurrent()
      assertEquals(TimerPhase.WAITING, scheduler.state.value.phase)

      scheduler.startNow()
      runCurrent()
      assertEquals(1, starts)
      assertEquals(TimerPhase.RUNNING, scheduler.state.value.phase)

      scheduler.cancel(stopIfRunning = true)
      runCurrent()
      assertEquals(1, stops)
      assertEquals(TimerPhase.IDLE, scheduler.state.value.phase)
    } finally {
      scheduler.shutdown()
    }
  }

  @Test
  fun formatHelpers_formatCountdownAndDurationLabelsCleanly() {
    assertEquals("00:00", TimerScheduler.formatCountdown(0L))
    assertEquals("01:05", TimerScheduler.formatCountdown(65L))
    assertEquals("01:02:03", TimerScheduler.formatCountdown(3723L))

    assertEquals("不限时", TimerScheduler.formatDurationLabel(0L))
    assertEquals("持续 10 秒", TimerScheduler.formatDurationLabel(10L))
    assertEquals("持续 5 分钟", TimerScheduler.formatDurationLabel(300L))
    assertEquals("持续 2 小时", TimerScheduler.formatDurationLabel(7200L))
  }
}
