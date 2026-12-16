package com.bighero.android.clicker

import com.bighero.android.model.ClickerPreset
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport
import kotlin.math.max
import kotlin.random.Random

interface ClickDispatcher {
  fun isRunning(accountId: String): Boolean

  /**
   * Dispatches a single click for [accountId].
   * Returns `true` if accepted/enqueued, `false` if dropped due to backpressure or unavailable target.
   */
  fun dispatchClick(
    accountId: String,
    rx: Float,
    ry: Float,
    offsetPx: Int,
    showRipple: Boolean,
  ): Boolean
}

/**
 * High-precision, fixed-rate auto-clicker scheduler:
 * - Single shared lightweight scheduler thread driven by monotonic nanosecond deadlines
 *   (`nextTickNs += waitNs`) + `LockSupport.parkNanos`, eliminating coroutine `delay()` drift.
 * - Anti-avalanche clamp resets the deadline if execution falls behind past the next interval,
 *   preventing missed ticks from replaying in a burst.
 * - Zero per-click Map allocations: counts live in per-account [AtomicLong] and are published
 *   every 200ms alongside a 1-second sliding-window real-time click rate (clicks/sec).
 */
class AutoClickerEngine(
  private val dispatcher: ClickDispatcher,
  private val nanoTimeProvider: () -> Long = { System.nanoTime() },
  private val parkNanos: (Long) -> Unit = { ns -> if (ns > 0L) LockSupport.parkNanos(ns) },
  private val threadPrioritySetter: () -> Unit = {},
  statsDispatcher: CoroutineDispatcher = Dispatchers.Default,
  private val useBackgroundThread: Boolean = true,
) {
  private class ClickTask(
    val accountId: String,
    val presetProvider: () -> ClickerPreset?,
    val showRippleProvider: () -> Boolean,
    @Volatile var nextTickNs: Long,
  ) {
    var pointIdx: Int = 0
    val count = AtomicLong(0L)
    val cancelled = AtomicBoolean(false)
    val rateHistory = ArrayDeque<Pair<Long, Long>>(8)
  }

  private val scope = CoroutineScope(SupervisorJob() + statsDispatcher)
  private val tasks = ConcurrentHashMap<String, ClickTask>()
  private val isShutdown = AtomicBoolean(false)
  private val workerLock = Any()
  @Volatile private var workerThread: Thread? = null
  @Volatile private var statsJob: Job? = null

  private val _runningCounts = MutableStateFlow<Map<String, Long>>(emptyMap())
  val runningCounts: StateFlow<Map<String, Long>> = _runningCounts.asStateFlow()

  private val _runningRates = MutableStateFlow<Map<String, Double>>(emptyMap())
  val runningRates: StateFlow<Map<String, Double>> = _runningRates.asStateFlow()

  fun isRunning(accountId: String): Boolean {
    val task = tasks[accountId] ?: return false
    return !task.cancelled.get()
  }

  fun start(
    accountId: String,
    presetProvider: () -> ClickerPreset?,
    showRippleProvider: () -> Boolean,
  ): Result<Unit> {
    if (isShutdown.get()) {
      return Result.failure(IllegalStateException("连点器已关闭"))
    }
    if (!dispatcher.isRunning(accountId)) {
      return Result.failure(IllegalStateException("请先启动该账号后再开启连点"))
    }
    val initial = presetProvider()
    if (initial == null || initial.points.isEmpty()) {
      return Result.failure(IllegalStateException("当前方案还没有点击点位，请先点击「画面选点」"))
    }

    val now = nanoTimeProvider()
    val task = ClickTask(
      accountId = accountId,
      presetProvider = presetProvider,
      showRippleProvider = showRippleProvider,
      nextTickNs = now,
    )
    task.rateHistory.addLast(now to 0L)
    tasks.put(accountId, task)?.cancelled?.set(true)

    publishStatsSnapshot(now)
    if (useBackgroundThread) {
      ensureWorkerStarted()
      ensureStatsLoopStarted()
      workerThread?.let { LockSupport.unpark(it) }
    }
    return Result.success(Unit)
  }

  fun stop(accountId: String) {
    val removed = tasks.remove(accountId) ?: return
    removed.cancelled.set(true)
    publishStatsSnapshot(nanoTimeProvider())
    workerThread?.let { LockSupport.unpark(it) }
  }

  @Synchronized
  fun stopAll() {
    if (tasks.isNotEmpty()) {
      val snapshot = tasks.values.toList()
      tasks.clear()
      snapshot.forEach { it.cancelled.set(true) }
      workerThread?.let { LockSupport.unpark(it) }
    }
    publishStatsSnapshot(nanoTimeProvider())
  }

  fun shutdown() {
    if (!isShutdown.compareAndSet(false, true)) return
    stopAll()
    statsJob?.cancel()
    statsJob = null
    scope.cancel()
    val t = synchronized(workerLock) {
      val prev = workerThread
      workerThread = null
      prev
    }
    if (t != null) {
      LockSupport.unpark(t)
      t.interrupt()
    }
  }

  private fun ensureWorkerStarted() {
    if (workerThread != null || isShutdown.get()) return
    synchronized(workerLock) {
      if (workerThread != null || isShutdown.get()) return
      val t = Thread({
        runCatching { threadPrioritySetter() }
        while (!isShutdown.get()) {
          val waitNs = stepTasksOnce()
          if (isShutdown.get()) break
          if (waitNs == Long.MAX_VALUE) {
            LockSupport.parkNanos(IDLE_PARK_NS)
          } else if (waitNs > 0L) {
            parkNanos(waitNs)
          }
        }
      }, "bh-clicker-sched").apply {
        isDaemon = true
      }
      workerThread = t
      t.start()
    }
  }

  private fun ensureStatsLoopStarted() {
    synchronized(workerLock) {
      if (statsJob?.isActive == true || isShutdown.get()) return
      statsJob = scope.launch {
        while (isActive && !isShutdown.get()) {
          delay(STATS_SNAPSHOT_INTERVAL_MS)
          synchronized(workerLock) {
            if (tasks.isEmpty()) {
              statsJob = null
              return@launch
            }
          }
          publishStatsSnapshot(nanoTimeProvider())
        }
      }
    }
  }

  /**
   * Processes all due tasks at the current clock time and returns nanoseconds until the next due
   * task (`Long.MAX_VALUE` if no active tasks remain). Exposed internally for deterministic tests.
   */
  internal fun stepTasksOnce(): Long {
    if (tasks.isEmpty()) return Long.MAX_VALUE
    val now = nanoTimeProvider()
    var earliestNextNs = Long.MAX_VALUE
    var anyRemoved = false

    for (task in tasks.values) {
      if (task.cancelled.get()) {
        if (tasks.remove(task.accountId, task)) anyRemoved = true
        continue
      }
      if (now >= task.nextTickNs) {
        if (!dispatcher.isRunning(task.accountId)) {
          task.cancelled.set(true)
          if (tasks.remove(task.accountId, task)) anyRemoved = true
          continue
        }
        val preset = task.presetProvider()
        val points = preset?.points
        if (preset == null || points.isNullOrEmpty()) {
          task.cancelled.set(true)
          if (tasks.remove(task.accountId, task)) anyRemoved = true
          continue
        }

        val pt = points[task.pointIdx % points.size]
        task.pointIdx++
        val baseMs = max(1L, preset.intervalMs)
        val suppressRipple = baseMs <= HIGH_FREQ_RIPPLE_SUPPRESS_MS
        val ripple = !suppressRipple && task.showRippleProvider()
        if (task.cancelled.get() || tasks[task.accountId] !== task) continue
        val accepted = dispatcher.dispatchClick(
          accountId = task.accountId,
          rx = pt.rx,
          ry = pt.ry,
          offsetPx = preset.offsetPx,
          showRipple = ripple,
        )
        if (accepted) {
          task.count.incrementAndGet()
        }

        val jitter = preset.jitterPct.coerceIn(0, 50)
        val waitMs = if (jitter > 0) {
          val delta = (baseMs * jitter / 100.0).toLong()
          if (delta > 0) baseMs + Random.nextLong(-delta, delta + 1) else baseMs
        } else {
          baseMs
        }.coerceAtLeast(1L)

        val waitNs = waitMs * 1_000_000L
        val candidateNext = task.nextTickNs + waitNs
        // Never replay missed ticks in a burst after the UI or system falls behind.
        val completedAtNs = nanoTimeProvider()
        task.nextTickNs = if (candidateNext <= completedAtNs) {
          completedAtNs + waitNs
        } else {
          candidateNext
        }
      }
      if (!task.cancelled.get() && task.nextTickNs < earliestNextNs) {
        earliestNextNs = task.nextTickNs
      }
    }

    if (anyRemoved) {
      publishStatsSnapshot(now)
    }

    if (earliestNextNs == Long.MAX_VALUE) return Long.MAX_VALUE
    val remain = earliestNextNs - nanoTimeProvider()
    return if (remain > 0L) remain else 0L
  }

  @Synchronized
  internal fun publishStatsSnapshot(nowNs: Long = nanoTimeProvider()) {
    if (tasks.isEmpty()) {
      if (_runningCounts.value.isNotEmpty()) _runningCounts.value = emptyMap()
      if (_runningRates.value.isNotEmpty()) _runningRates.value = emptyMap()
      return
    }
    val counts = LinkedHashMap<String, Long>(tasks.size)
    val rates = LinkedHashMap<String, Double>(tasks.size)
    for ((id, task) in tasks) {
      if (task.cancelled.get()) continue
      val curCount = task.count.get()
      counts[id] = curCount

      synchronized(task.rateHistory) {
        task.rateHistory.addLast(nowNs to curCount)
        while (task.rateHistory.size > 2 && nowNs - task.rateHistory.first.first > RATE_WINDOW_NS) {
          task.rateHistory.removeFirst()
        }
        val oldest = task.rateHistory.first
        val dtNs = nowNs - oldest.first
        val cps = if (dtNs >= 150_000_000L) {
          ((curCount - oldest.second).coerceAtLeast(0L) * 1_000_000_000.0) / dtNs.toDouble()
        } else {
          0.0
        }
        rates[id] = cps
      }
    }
    _runningCounts.value = counts
    _runningRates.value = rates
  }

  companion object {
    private const val IDLE_PARK_NS = 500_000_000L
    private const val STATS_SNAPSHOT_INTERVAL_MS = 200L
    private const val RATE_WINDOW_NS = 1_000_000_000L
    private const val HIGH_FREQ_RIPPLE_SUPPRESS_MS = 30L
  }
}
