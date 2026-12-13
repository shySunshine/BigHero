package com.bighero.android.clicker

import com.bighero.android.model.ClickPoint
import com.bighero.android.model.ClickerPreset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

@OptIn(ExperimentalCoroutinesApi::class)
class AutoClickerEngineTest {

  private class FakeDispatcher : ClickDispatcher {
    val running = ConcurrentHashMap.newKeySet<String>()
    val clicks = CopyOnWriteArrayList<Triple<String, Float, Float>>()

    override fun isRunning(accountId: String): Boolean = running.contains(accountId)

    override fun dispatchClick(accountId: String, rx: Float, ry: Float, offsetPx: Int, showRipple: Boolean) {
      clicks.add(Triple(accountId, rx, ry))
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

  @Test
  fun start_failsWhenAccountNotRunningOrNoPoints() = runTest {
    val fake = FakeDispatcher()
    val engine = AutoClickerEngine(fake, StandardTestDispatcher(testScheduler))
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
  fun start_cyclesPointsAndStopsCleanly() = runTest {
    val fake = FakeDispatcher()
    fake.running.add("acc1")
    val engine = AutoClickerEngine(fake, StandardTestDispatcher(testScheduler))
    try {
      val res = engine.start("acc1", { samplePreset(intervalMs = 100L) }, { true })
      assertTrue(res.isSuccess)
      assertTrue(engine.isRunning("acc1"))

      runCurrent()
      advanceTimeBy(250L)
      runCurrent()

      // At t=0 (click 1), t=100 (click 2), t=200 (click 3)
      assertEquals(3, fake.clicks.size)
      assertEquals(Triple("acc1", 0.2f, 0.3f), fake.clicks[0])
      assertEquals(Triple("acc1", 0.8f, 0.9f), fake.clicks[1])
      assertEquals(Triple("acc1", 0.2f, 0.3f), fake.clicks[2])
      assertEquals(3L, engine.runningCounts.value["acc1"])

      engine.stop("acc1")
      runCurrent()
      assertFalse(engine.isRunning("acc1"))
      assertFalse(engine.runningCounts.value.containsKey("acc1"))
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun rapidRestart_oldJobCleanupDoesNotWipeReplacementJob() = runTest {
    val fake = FakeDispatcher()
    fake.running.add("acc1")
    val engine = AutoClickerEngine(fake, StandardTestDispatcher(testScheduler))
    try {
      assertTrue(engine.start("acc1", { samplePreset(intervalMs = 100L) }, { false }).isSuccess)
      assertTrue(engine.start("acc1", { samplePreset(intervalMs = 50L) }, { false }).isSuccess)
      runCurrent()
      advanceTimeBy(120L)
      runCurrent()

      assertTrue("Replacement job must remain running", engine.isRunning("acc1"))
      assertTrue("Replacement job counts must stay positive", (engine.runningCounts.value["acc1"] ?: 0L) >= 2L)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun multiAccountConcurrentClicking_tracksIndependentCountsAndAutoStopsWhenAccountStops() = runTest {
    val fake = FakeDispatcher()
    fake.running.addAll(listOf("a1", "a2"))
    val engine = AutoClickerEngine(fake, StandardTestDispatcher(testScheduler))
    try {
      assertTrue(engine.start("a1", { samplePreset(intervalMs = 100L) }, { false }).isSuccess)
      assertTrue(engine.start("a2", { samplePreset(intervalMs = 100L) }, { false }).isSuccess)
      runCurrent()
      advanceTimeBy(150L)
      runCurrent()

      assertEquals(2L, engine.runningCounts.value["a1"])
      assertEquals(2L, engine.runningCounts.value["a2"])

      // Simulate a1 stopping externally
      fake.running.remove("a1")
      advanceTimeBy(150L)
      runCurrent()

      assertFalse(engine.isRunning("a1"))
      assertFalse(engine.runningCounts.value.containsKey("a1"))
      assertTrue(engine.isRunning("a2"))
      assertTrue((engine.runningCounts.value["a2"] ?: 0L) >= 3L)

      engine.stopAll()
      runCurrent()
      assertTrue(engine.runningCounts.value.isEmpty())
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun start_supportsUltraFast1msInterval() = runTest {
    val fake = FakeDispatcher()
    fake.running.add("acc1")
    val engine = AutoClickerEngine(fake, StandardTestDispatcher(testScheduler))
    try {
      val res = engine.start("acc1", { samplePreset(intervalMs = 1L) }, { false })
      assertTrue(res.isSuccess)
      runCurrent()
      advanceTimeBy(10L)
      runCurrent()

      // At t=0..10ms with 1ms interval -> 11 clicks
      assertEquals(11, fake.clicks.size)
      assertEquals(11L, engine.runningCounts.value["acc1"])
    } finally {
      engine.shutdown()
    }
  }
}
