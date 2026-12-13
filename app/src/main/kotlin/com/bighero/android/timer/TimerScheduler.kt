package com.bighero.android.timer

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

enum class TimerPhase {
  IDLE,
  WAITING,
  RUNNING,
}

data class TimerState(
  val phase: TimerPhase = TimerPhase.IDLE,
  val targetHour: Int = 0,
  val targetMinute: Int = 0,
  val targetSecond: Int = 0,
  val isTomorrow: Boolean = false,
  val durationSeconds: Long = 60L,
  val autoLockScreen: Boolean = false,
  val remainingSec: Long = 0L,
  val targetAccountId: String? = null,
  val targetAccountName: String = "",
) {
  val isActive: Boolean
    get() = phase != TimerPhase.IDLE

  val targetClockLabel: String
    get() = "${if (isTomorrow) "明日 " else "今日 "}%02d:%02d:%02d".format(targetHour, targetMinute, targetSecond)
}

/**
 * Zero-drift, millisecond-accurate auto-clicker countdown scheduler:
 * - Uses absolute epoch-millisecond deadlines anchored to [nowEpochMsProvider] (calibrated by
 *   [ServerClockSync]) instead of accumulating `delay(1000)` loop drift.
 * - Supports 24-hour `HH:mm:ss` start time and second-based run duration (`0` = unlimited).
 */
class TimerScheduler(
  workDispatcher: CoroutineDispatcher = Dispatchers.Default,
  private val nowEpochMsProvider: () -> Long = { ServerClockSync.nowEpochMs() },
  private val zoneId: ZoneId = ZoneId.systemDefault(),
  private val onTriggerStart: (accountId: String?, autoLockScreen: Boolean) -> Boolean,
  private val onTriggerStop: (accountId: String?) -> Unit,
) {
  private val scope = CoroutineScope(SupervisorJob() + workDispatcher)
  private var activeJob: Job? = null

  private val _state = MutableStateFlow(TimerState())
  val state: StateFlow<TimerState> = _state.asStateFlow()

  private fun currentLocalDateTime(): LocalDateTime {
    return Instant.ofEpochMilli(nowEpochMsProvider()).atZone(zoneId).toLocalDateTime()
  }

  fun scheduleAtClockTime(
    hour: Int,
    minute: Int,
    second: Int,
    durationSeconds: Long,
    autoLockScreen: Boolean,
    accountId: String?,
    accountName: String,
  ): Pair<Long, Boolean> {
    val safeHour = hour.coerceIn(0, 23)
    val safeMinute = minute.coerceIn(0, 59)
    val safeSecond = second.coerceIn(0, 59)
    val nowMs = nowEpochMsProvider()
    val (targetEpochMs, isTomorrow) = computeTargetEpochMs(nowMs, zoneId, safeHour, safeMinute, safeSecond)
    val delayMs = (targetEpochMs - nowMs).coerceAtLeast(1L)

    scheduleUntilEpochMs(
      targetStartEpochMs = targetEpochMs,
      targetHour = safeHour,
      targetMinute = safeMinute,
      targetSecond = safeSecond,
      isTomorrow = isTomorrow,
      durationSeconds = durationSeconds,
      autoLockScreen = autoLockScreen,
      accountId = accountId,
      accountName = accountName,
    )
    return ((delayMs + 999L) / 1_000L) to isTomorrow
  }

  internal fun scheduleUntilEpochMs(
    targetStartEpochMs: Long,
    targetHour: Int,
    targetMinute: Int,
    targetSecond: Int,
    isTomorrow: Boolean,
    durationSeconds: Long,
    autoLockScreen: Boolean,
    accountId: String?,
    accountName: String,
  ) {
    activeJob?.cancel()
    val safeDurationSec = durationSeconds.coerceIn(0L, 86_400L)

    activeJob = scope.launch {
      val initialRemainMs = (targetStartEpochMs - nowEpochMsProvider()).coerceAtLeast(0L)
      if (initialRemainMs > 0L) {
        _state.value = TimerState(
          phase = TimerPhase.WAITING,
          targetHour = targetHour,
          targetMinute = targetMinute,
          targetSecond = targetSecond,
          isTomorrow = isTomorrow,
          durationSeconds = safeDurationSec,
          autoLockScreen = autoLockScreen,
          remainingSec = (initialRemainMs + 999L) / 1_000L,
          targetAccountId = accountId,
          targetAccountName = accountName,
        )

        // Sleep using absolute target deadline so multi-hour waits never accumulate drift
        while (true) {
          val remainMs = targetStartEpochMs - nowEpochMsProvider()
          if (remainMs <= 0L) break
          _state.update { it.copy(remainingSec = (remainMs + 999L) / 1_000L) }
          val stepMs = if (remainMs <= 1_000L) {
            remainMs
          } else {
            val mod = remainMs % 1_000L
            if (mod == 0L) 1_000L else mod
          }
          delay(stepMs.coerceAtLeast(1L))
        }
      }

      val started = onTriggerStart(accountId, autoLockScreen)
      if (!started) {
        _state.value = TimerState(
          phase = TimerPhase.IDLE,
          targetHour = targetHour,
          targetMinute = targetMinute,
          targetSecond = targetSecond,
          durationSeconds = safeDurationSec,
          autoLockScreen = autoLockScreen,
        )
        return@launch
      }

      _state.value = TimerState(
        phase = TimerPhase.RUNNING,
        targetHour = targetHour,
        targetMinute = targetMinute,
        targetSecond = targetSecond,
        isTomorrow = isTomorrow,
        durationSeconds = safeDurationSec,
        autoLockScreen = autoLockScreen,
        remainingSec = safeDurationSec,
        targetAccountId = accountId,
        targetAccountName = accountName,
      )

      if (safeDurationSec > 0L) {
        val targetEndEpochMs = nowEpochMsProvider() + safeDurationSec * 1_000L
        while (true) {
          val remainMs = targetEndEpochMs - nowEpochMsProvider()
          if (remainMs <= 0L) break
          _state.update { it.copy(remainingSec = (remainMs + 999L) / 1_000L) }
          val stepMs = if (remainMs <= 1_000L) {
            remainMs
          } else {
            val mod = remainMs % 1_000L
            if (mod == 0L) 1_000L else mod
          }
          delay(stepMs.coerceAtLeast(1L))
        }
        onTriggerStop(accountId)
        _state.value = TimerState(
          phase = TimerPhase.IDLE,
          targetHour = targetHour,
          targetMinute = targetMinute,
          targetSecond = targetSecond,
          durationSeconds = safeDurationSec,
          autoLockScreen = autoLockScreen,
        )
      }
    }
  }

  fun startNow() {
    val cur = _state.value
    if (cur.phase != TimerPhase.WAITING) return
    val now = currentLocalDateTime()
    scheduleUntilEpochMs(
      targetStartEpochMs = nowEpochMsProvider(),
      targetHour = now.hour,
      targetMinute = now.minute,
      targetSecond = now.second,
      isTomorrow = false,
      durationSeconds = cur.durationSeconds,
      autoLockScreen = cur.autoLockScreen,
      accountId = cur.targetAccountId,
      accountName = cur.targetAccountName,
    )
  }

  fun cancel(stopIfRunning: Boolean = true) {
    val cur = _state.value
    activeJob?.cancel()
    activeJob = null
    if (stopIfRunning && cur.phase == TimerPhase.RUNNING) {
      onTriggerStop(cur.targetAccountId)
    }
    _state.value = TimerState(
      phase = TimerPhase.IDLE,
      targetHour = cur.targetHour,
      targetMinute = cur.targetMinute,
      targetSecond = cur.targetSecond,
      durationSeconds = cur.durationSeconds,
      autoLockScreen = cur.autoLockScreen,
    )
  }

  fun shutdown() {
    activeJob?.cancel()
    activeJob = null
    scope.cancel()
  }

  companion object {
    /**
     * Computes exact target epoch milliseconds for the next occurrence of [hour]:[minute]:[second].000
     * strictly after [nowEpochMs].
     */
    fun computeTargetEpochMs(
      nowEpochMs: Long,
      zoneId: ZoneId = ZoneId.systemDefault(),
      hour: Int,
      minute: Int,
      second: Int = 0,
    ): Pair<Long, Boolean> {
      val safeHour = hour.coerceIn(0, 23)
      val safeMinute = minute.coerceIn(0, 59)
      val safeSecond = second.coerceIn(0, 59)
      val nowZoned = Instant.ofEpochMilli(nowEpochMs).atZone(zoneId)
      var targetZoned = nowZoned.toLocalDate()
        .atTime(LocalTime.of(safeHour, safeMinute, safeSecond))
        .atZone(zoneId)
      if (targetZoned.toInstant().toEpochMilli() <= nowEpochMs) {
        targetZoned = targetZoned.plusDays(1)
      }
      val isTomorrow = targetZoned.toLocalDate() != nowZoned.toLocalDate()
      return targetZoned.toInstant().toEpochMilli() to isTomorrow
    }

    /**
     * Computes whole seconds from [now] (truncated to seconds) until the next occurrence of [hour]:[minute]:[second].
     */
    fun computeDelaySecondsUntil(
      now: LocalDateTime,
      hour: Int,
      minute: Int,
      second: Int = 0,
    ): Pair<Long, Boolean> {
      val safeHour = hour.coerceIn(0, 23)
      val safeMinute = minute.coerceIn(0, 59)
      val safeSecond = second.coerceIn(0, 59)
      val nowTrunc = now.withNano(0)
      val todayTarget = LocalDateTime.of(nowTrunc.toLocalDate(), LocalTime.of(safeHour, safeMinute, safeSecond))
      val target = if (todayTarget.isAfter(nowTrunc)) todayTarget else todayTarget.plusDays(1)
      val isTomorrow = target.toLocalDate() != nowTrunc.toLocalDate()
      val sec = Duration.between(nowTrunc, target).seconds.coerceAtLeast(1L)
      return sec to isTomorrow
    }

    fun formatDurationLabel(durationSeconds: Long): String {
      if (durationSeconds <= 0L) return "不限时"
      return when {
        durationSeconds % 3600L == 0L -> "持续 ${durationSeconds / 3600L} 小时"
        durationSeconds % 60L == 0L -> "持续 ${durationSeconds / 60L} 分钟"
        else -> "持续 ${durationSeconds} 秒"
      }
    }

    fun formatCountdown(totalSec: Long): String {
      val s = totalSec.coerceAtLeast(0L)
      val hours = s / 3600L
      val minutes = (s % 3600L) / 60L
      val seconds = s % 60L
      return if (hours > 0L) {
        "%02d:%02d:%02d".format(hours, minutes, seconds)
      } else {
        "%02d:%02d".format(minutes, seconds)
      }
    }
  }
}
