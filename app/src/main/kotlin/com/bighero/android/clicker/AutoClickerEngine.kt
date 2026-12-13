package com.bighero.android.clicker

import com.bighero.android.model.ClickerPreset
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.random.Random

interface ClickDispatcher {
  fun isRunning(accountId: String): Boolean
  fun dispatchClick(accountId: String, rx: Float, ry: Float, offsetPx: Int, showRipple: Boolean)
}

class AutoClickerEngine(
  private val dispatcher: ClickDispatcher,
  workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
  private val scope = CoroutineScope(SupervisorJob() + workDispatcher)
  private val jobs = ConcurrentHashMap<String, Job>()

  private val _runningCounts = MutableStateFlow<Map<String, Long>>(emptyMap())
  val runningCounts: StateFlow<Map<String, Long>> = _runningCounts.asStateFlow()

  fun isRunning(accountId: String): Boolean = jobs[accountId]?.isActive == true

  fun start(
    accountId: String,
    presetProvider: () -> ClickerPreset?,
    showRippleProvider: () -> Boolean,
  ): Result<Unit> {
    if (!dispatcher.isRunning(accountId)) {
      return Result.failure(IllegalStateException("请先启动该账号后再开启连点"))
    }
    val initial = presetProvider()
    if (initial == null || initial.points.isEmpty()) {
      return Result.failure(IllegalStateException("当前方案还没有点击点位，请先点击「画面选点」"))
    }

    stop(accountId)
    _runningCounts.update { it + (accountId to 0L) }

    lateinit var currentJob: Job
    currentJob = scope.launch(start = CoroutineStart.LAZY) {
      var idx = 0
      var count = 0L
      try {
        while (isActive) {
          if (!dispatcher.isRunning(accountId)) break
          val preset = presetProvider() ?: break
          val points = preset.points
          if (points.isEmpty()) break

          val pt = points[idx % points.size]
          idx++
          dispatcher.dispatchClick(
            accountId = accountId,
            rx = pt.rx,
            ry = pt.ry,
            offsetPx = preset.offsetPx,
            showRipple = showRippleProvider(),
          )
          count++
          _runningCounts.update { map ->
            if (jobs[accountId] === currentJob) map + (accountId to count) else map
          }

          val base = max(1L, preset.intervalMs)
          val jitter = preset.jitterPct.coerceIn(0, 50)
          val waitMs = if (jitter > 0) {
            val delta = (base * jitter / 100.0).toLong()
            if (delta > 0) base + Random.nextLong(-delta, delta + 1) else base
          } else {
            base
          }
          delay(max(1L, waitMs))
        }
      } finally {
        // Only remove our own job entry; never wipe a newer replacement job for the same accountId
        if (jobs.remove(accountId, currentJob)) {
          _runningCounts.update { it - accountId }
        }
      }
    }
    jobs[accountId] = currentJob
    currentJob.start()
    return Result.success(Unit)
  }

  fun stop(accountId: String) {
    jobs.remove(accountId)?.cancel()
    _runningCounts.update { map ->
      if (map.containsKey(accountId)) map - accountId else map
    }
  }

  fun stopAll() {
    val snapshot = jobs.values.toList()
    jobs.clear()
    snapshot.forEach { it.cancel() }
    _runningCounts.value = emptyMap()
  }

  fun shutdown() {
    stopAll()
    scope.cancel()
  }
}
