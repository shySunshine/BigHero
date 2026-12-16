package com.bighero.android.clicker

import com.bighero.android.model.ClickPoint
import com.bighero.android.model.ClickerPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

class AutoClickerEngineTest {

  private class FakeDispatcher(
    var acceptClicks: Boolean = true,
  ) : ClickDispatcher {
    val running = ConcurrentHashMap.newKeySet<String>()
    val clicks = CopyOnWriteArrayList<Triple<String, Float, Float>>()
    val rippleFlags = CopyOnWriteArrayList<Boolean>()

    override fun isRunning(accountId: String): Boolean = running.contains(accountId)

    override fun dispatchClick(accountId: String, rx: Float, ry: Float, offsetPx: Int, showRipple: Boolean): Boolean {
      if (!acceptClicks) return false
      clicks.add(Triple(accountId, rx, ry))
      rippleFlags.add(showRipple)
      return true
    }
  }

  private fun samplePreset(intervalMs: Long = 100L) = ClickerPreset(
    id = "p1",
    name = "Test",
    intervalMs = intervalMs,
    jitterPct = 0,
    offsetPx = 0,
    points = listOf(
      ClickPoint(id = "1", rx = 0.2f, ry = 0.3f),
      ClickPoint(id = "2", rx = 0.8f, ry = 0.9f),
    ),
  )

  private fun driveEngine(
    engine: AutoClickerEngine,
    advanceMs: Long,
    clockRef: LongArray,
  ) {
    val targetNs = clockRef[0] + advanceMs * 1_000_000L
    while (true) {
      val waitNs = engine.stepTasksOnce()
      if (waitNs == Long.MAX_VALUE) break
      val nextNs = clockRef[0] + waitNs
      if (nextNs > targetNs) {
        clockRef[0] = targetNs
        break
      }
      clockRef[0] = nextNs
    }
    engine.publishStatsSnapshot(clockRef[0])
  }

  @Test
  fun start_failsWhenAccountNotRunningOrNoPoints() {
    val fake = FakeDispatcher()
    val clock = longArrayOf(0L)
    val engine = AutoClickerEngine(fake, nanoTimeProvider = { clock[0] }, useBackgroundThread = false)
    try {
      assertTrue(engine.start("acc1", { samplePreset() }, { false }).isFailure)

      fake.running.add("acc1")
      val emptyPreset = ClickerPreset(id = "empty", name = "Empty", points = emptyList())
      assertTrue(engine.start("acc1", { emptyPreset }, { false }).isFailure)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun start_cyclesPointsAndStopsCleanly() {
    val fake = FakeDispatcher()
    fake.running.add("acc1")
    val clock = longArrayOf(0L)
    val engine = AutoClickerEngine(fake, nanoTimeProvider = { clock[0] }, useBackgroundThread = false)
    try {
      val res = engine.start("acc1", { samplePreset(intervalMs = 100L) }, { true })
      assertTrue(res.isSuccess)
      assertTrue(engine.isRunning("acc1"))

      driveEngine(engine, advanceMs = 250L, clockRef = clock)

      // At t=0 (click 1), t=100 (click 2), t=200 (click 3)
      assertEquals(3, fake.clicks.size)
      assertEquals(Triple("acc1", 0.2f, 0.3f), fake.clicks[0])
      assertEquals(Triple("acc1", 0.8f, 0.9f), fake.clicks[1])
      assertEquals(Triple("acc1", 0.2f, 0.3f), fake.clicks[2])
      assertTrue(fake.rippleFlags.all { it })
      assertEquals(3L, engine.runningCounts.value["acc1"])

      engine.stop("acc1")
      assertFalse(engine.isRunning("acc1"))
      assertFalse(engine.runningCounts.value.containsKey("acc1"))
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun rapidRestart_oldTaskDoesNotWipeReplacement() {
    val fake = FakeDispatcher()
    fake.running.add("acc1")
    val clock = longArrayOf(0L)
    val engine = AutoClickerEngine(fake, nanoTimeProvider = { clock[0] }, useBackgroundThread = false)
    try {
      assertTrue(engine.start("acc1", { samplePreset(intervalMs = 100L) }, { false }).isSuccess)
      assertTrue(engine.start("acc1", { samplePreset(intervalMs = 50L) }, { false }).isSuccess)
      driveEngine(engine, advanceMs = 120L, clockRef = clock)

      assertTrue("Replacement task must remain running", engine.isRunning("acc1"))
      assertTrue("Replacement task counts must stay positive", (engine.runningCounts.value["acc1"] ?: 0L) >= 3L)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun multipleAccounts_runConcurrentlyAndStopIndependently() {
    val fake = FakeDispatcher()
    fake.running.addAll(listOf("a1", "a2"))
    val clock = longArrayOf(0L)
    val engine = AutoClickerEngine(fake, nanoTimeProvider = { clock[0] }, useBackgroundThread = false)
    try {
      assertTrue(engine.start("a1", { samplePreset(intervalMs = 100L) }, { false }).isSuccess)
      assertTrue(engine.start("a2", { samplePreset(intervalMs = 100L) }, { false }).isSuccess)
      driveEngine(engine, advanceMs = 150L, clockRef = clock)

      assertTrue(engine.isRunning("a1"))
      assertTrue(engine.isRunning("a2"))
      assertEquals(2L, engine.runningCounts.value["a1"])
      assertEquals(2L, engine.runningCounts.value["a2"])

      fake.running.remove("a2")
      driveEngine(engine, advanceMs = 150L, clockRef = clock)
      assertTrue(engine.isRunning("a1"))
      assertFalse(engine.isRunning("a2"))
      engine.stopAll()
      assertTrue(engine.runningCounts.value.isEmpty())
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun tenMillis_dispatchesHundredClicksPerSecondAndSuppressesRipple() {
    val fake = FakeDispatcher()
    fake.running.add("a1")
    val clock = longArrayOf(0L)
    val engine = AutoClickerEngine(fake, nanoTimeProvider = { clock[0] }, useBackgroundThread = false)
    val preset = samplePreset(intervalMs = 10L)
    try {
      assertTrue(engine.start("a1", { preset }, { true }).isSuccess)
      driveEngine(engine, advanceMs = 999L, clockRef = clock)
      assertEquals(100, fake.clicks.size)
      assertTrue(fake.rippleFlags.none { it })
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun start_supportsUltraFast1msIntervalAndSuppressesRipple() {
    val fake = FakeDispatcher()
    fake.running.add("acc1")
    val clock = longArrayOf(0L)
    val engine = AutoClickerEngine(fake, nanoTimeProvider = { clock[0] }, useBackgroundThread = false)
    try {
      val res = engine.start("acc1", { samplePreset(intervalMs = 1L) }, { true })
      assertTrue(res.isSuccess)
      driveEngine(engine, advanceMs = 10L, clockRef = clock)

      // At t=0..10ms with 1ms interval -> 11 clicks, all with ripples suppressed (<= 30ms)
      assertEquals(11, fake.clicks.size)
      assertEquals(11L, engine.runningCounts.value["acc1"])
      assertTrue("High-frequency (<=30ms) must suppress ripple", fake.rippleFlags.none { it })
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun fixedRate15ms_maintainsSubMillisecondAverageErrorAndAccurateRate() {
    val fake = FakeDispatcher()
    fake.running.add("acc1")
    val clock = longArrayOf(0L)
    val clickTimestampsNs = mutableListOf<Long>()
    val trackingDispatcher = object : ClickDispatcher {
      override fun isRunning(accountId: String): Boolean = fake.isRunning(accountId)
      override fun dispatchClick(accountId: String, rx: Float, ry: Float, offsetPx: Int, showRipple: Boolean): Boolean {
        clickTimestampsNs.add(clock[0])
        // Simulate 2ms dispatch jitter on every click
        clock[0] += 2_000_000L
        return fake.dispatchClick(accountId, rx, ry, offsetPx, showRipple)
      }
    }
    val engine = AutoClickerEngine(trackingDispatcher, nanoTimeProvider = { clock[0] }, useBackgroundThread = false)
    try {
      assertTrue(engine.start("acc1", { samplePreset(intervalMs = 15L) }, { false }).isSuccess)
      while (clickTimestampsNs.size < 101) {
        val waitNs = engine.stepTasksOnce()
        if (waitNs > 0L && waitNs != Long.MAX_VALUE) {
          clock[0] += waitNs
        }
        if (clickTimestampsNs.size % 15 == 0) {
          engine.publishStatsSnapshot(clock[0])
        }
      }
      engine.publishStatsSnapshot(clock[0])

      // 100 intervals across 101 clicks must average 15.0ms despite 2ms execution jitter (fixed-rate!)
      val totalDurationMs = (clickTimestampsNs.last() - clickTimestampsNs.first()) / 1_000_000.0
      val avgIntervalMs = totalDurationMs / 100.0
      assertTrue("Expected avg interval ~15.0ms, got $avgIntervalMs", abs(avgIntervalMs - 15.0) < 1.0)

      val rate = engine.runningRates.value["acc1"] ?: 0.0
      assertTrue("Expected rate ~66.7/s, got $rate", rate in 64.0..69.0)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun droppedClicks_doNotInflateCountAndMissedTicksAreNotReplayedInBurst() {
    val fake = FakeDispatcher(acceptClicks = false)
    fake.running.add("acc1")
    val clock = longArrayOf(0L)
    val engine = AutoClickerEngine(fake, nanoTimeProvider = { clock[0] }, useBackgroundThread = false)
    try {
      assertTrue(engine.start("acc1", { samplePreset(intervalMs = 15L) }, { false }).isSuccess)
      driveEngine(engine, advanceMs = 60L, clockRef = clock)
      assertEquals("Dropped clicks must not increment count", 0L, engine.runningCounts.value["acc1"])

      // Re-enable acceptance and simulate a 30ms stall (2 missed 15ms intervals).
      fake.acceptClicks = true
      clock[0] += 30_000_000L
      val waitNs = engine.stepTasksOnce()
      engine.publishStatsSnapshot(clock[0])
      // Fire one click, then wait a full interval instead of replaying missed clicks.
      assertEquals(1L, engine.runningCounts.value["acc1"])
      assertEquals(15_000_000L, waitNs)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun stopAll_synchronizedWithStatsSnapshotNeverLeavesStaleCounts() {
    val fake = FakeDispatcher()
    fake.running.add("acc1")
    fake.running.add("acc2")
    val clock = longArrayOf(0L)
    val engine = AutoClickerEngine(fake, nanoTimeProvider = { clock[0] }, useBackgroundThread = false)
    val snapshotRunning = java.util.concurrent.atomic.AtomicBoolean(true)
    val snapshotThread = Thread {
      while (snapshotRunning.get()) {
        engine.publishStatsSnapshot(clock[0])
      }
    }
    try {
      snapshotThread.start()
      repeat(200) {
        assertTrue(engine.start("acc1", { samplePreset(intervalMs = 50L) }, { false }).isSuccess)
        assertTrue(engine.start("acc2", { samplePreset(intervalMs = 50L) }, { false }).isSuccess)
        engine.stepTasksOnce()
        clock[0] += 200_000_000L
        engine.stopAll()
        assertTrue("runningCounts must be empty right after stopAll", engine.runningCounts.value.isEmpty())
        assertTrue("runningRates must be empty right after stopAll", engine.runningRates.value.isEmpty())
      }
    } finally {
      snapshotRunning.set(false)
      snapshotThread.join(2_000L)
      engine.shutdown()
    }
  }
}
