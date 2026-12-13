package com.bighero.android

import android.Manifest
import android.os.Build
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class TimerAndLockScreenInstrumentedTest {

  companion object {
    @JvmStatic
    @BeforeClass
    fun grantNotificationPermission() {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.uiAutomation.grantRuntimePermission(
          inst.targetContext.packageName,
          Manifest.permission.POST_NOTIFICATIONS,
        )
      }
    }
  }

  @get:Rule
  val composeRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun screenLock_showsCenterDateTimeAndMoyuAboveSlider_responsiveUnlock_noLayoutShrink() {
    composeRule.waitForIdle()

    val lockBtn = composeRule.onNodeWithTag("btn_screen_lock")
    lockBtn.assertIsDisplayed()
    val boundsBeforeLock = lockBtn.getUnclippedBoundsInRoot()

    lockBtn.performClick()
    composeRule.waitForIdle()

    val overlay = composeRule.onNodeWithTag("black_screen_lock_overlay")
    val dateNode = composeRule.onNodeWithTag("lock_date_text")
    val timeNode = composeRule.onNodeWithTag("lock_time_text")
    val moyuLabel = composeRule.onNodeWithTag("lock_moyu_label")
    val slider = composeRule.onNodeWithTag("lock_unlock_slider")

    overlay.assertIsDisplayed()
    dateNode.assertIsDisplayed()
    timeNode.assertIsDisplayed()
    moyuLabel.assertIsDisplayed()
    composeRule.onNodeWithText("摸鱼中").assertIsDisplayed()
    composeRule.onNodeWithText("向右滑动解锁").assertIsDisplayed()
    slider.assertIsDisplayed()

    // Verify center Date ("YYYY年MM月DD日") and 24-hour Time ("HH:mm:ss") format & vertical order
    val dateText = dateNode.fetchSemanticsNode().config[SemanticsProperties.Text].first().text
    val timeText = timeNode.fetchSemanticsNode().config[SemanticsProperties.Text].first().text
    assertTrue("Expected date YYYY年MM月DD日, got '$dateText'", Regex("^\\d{4}年\\d{2}月\\d{2}日$").matches(dateText))
    assertTrue("Expected time HH:mm:ss, got '$timeText'", Regex("^([01]\\d|2[0-3]):[0-5]\\d:[0-5]\\d$").matches(timeText))

    val dateBounds = dateNode.getUnclippedBoundsInRoot()
    val timeBounds = timeNode.getUnclippedBoundsInRoot()
    val moyuBounds = moyuLabel.getUnclippedBoundsInRoot()
    val sliderBounds = slider.getUnclippedBoundsInRoot()
    assertTrue("Expected date above time", dateBounds.bottom <= timeBounds.top)
    assertTrue("Expected time above '摸鱼中'", timeBounds.bottom < moyuBounds.top)
    assertTrue("Expected '摸鱼中' above slider", moyuBounds.bottom < sliderBounds.top)

    // Short accidental drag (< 25%) must NOT unlock
    slider.performTouchInput {
      swipe(
        start = Offset(left + 20f, centerY),
        end = Offset(left + width * 0.25f, centerY),
        durationMillis = 120,
      )
    }
    composeRule.waitForIdle()
    overlay.assertIsDisplayed()

    // Smooth thumb drag (~80% of track) unlocks sensitively
    slider.performTouchInput {
      swipe(
        start = Offset(left + 24f, centerY),
        end = Offset(left + width * 0.80f, centerY),
        durationMillis = 200,
      )
    }
    composeRule.waitForIdle()
    overlay.assertDoesNotExist()
    lockBtn.assertIsDisplayed()

    val boundsAfterUnlock = lockBtn.getUnclippedBoundsInRoot()
    assertTrue(
      "Expected no layout jump after unlock: before=${boundsBeforeLock.top}, after=${boundsAfterUnlock.top}",
      abs(boundsBeforeLock.top.value - boundsAfterUnlock.top.value) < 1.5f,
    )
  }

  @Test
  fun clickerSheet_wheelPickerAndManualStartStopCancelsTimer() {
    composeRule.waitForIdle()

    // Ensure current preset has a click point so timer scheduling & clicker toggle work end-to-end
    composeRule.onNodeWithTag("btn_clicker").assertIsDisplayed().performClick()
    composeRule.waitForIdle()

    // Add a click point if none exists by briefly entering pick mode, tapping center, and finishing
    if (composeRule.onAllNodesWithText("暂无点击点位").fetchSemanticsNodes().isNotEmpty()) {
      composeRule.onNodeWithText("画面选点").performClick()
      composeRule.waitForIdle()
      composeRule.onNodeWithText("点击画面选点 · 已选 0").assertIsDisplayed()
      // Tap near center of screen to add 1 click point
      composeRule.onNodeWithText("完成").performTouchInput {
        val tapX = centerX
        val tapY = bottom + 300f
        down(Offset(tapX, tapY))
        up()
      }
      composeRule.waitForIdle()
      composeRule.onNodeWithText("完成").performClick()
      composeRule.waitForIdle()
    }

    val clockNode = composeRule.onNodeWithTag("clicker_live_clock")
    clockNode.assertIsDisplayed()
    val clockText = clockNode.fetchSemanticsNode().config[SemanticsProperties.Text].first().text
    assertTrue(
      "Expected 24-hour clock HH:mm:ss, got '$clockText'",
      Regex("^([01]\\d|2[0-3]):[0-5]\\d:[0-5]\\d$").matches(clockText),
    )

    // 1. Open "定时启动" dialog and test scroll-wheel time picker
    composeRule.onNodeWithTag("clicker_timer_btn").assertIsDisplayed().performClick()
    composeRule.waitForIdle()

    composeRule.onNodeWithText("定时启动连点").assertIsDisplayed()
    val hourWheel = composeRule.onNodeWithTag("timer_wheel_hour")
    val minWheel = composeRule.onNodeWithTag("timer_wheel_min")
    val secWheel = composeRule.onNodeWithTag("timer_wheel_sec")
    hourWheel.assertIsDisplayed()
    minWheel.assertIsDisplayed()
    secWheel.assertIsDisplayed()

    val previewBefore = composeRule.onNodeWithTag("timer_dialog_target_preview")
      .fetchSemanticsNode().config[SemanticsProperties.Text].first().text
    assertTrue(
      "Expected target preview '今日/明日 HH:mm:ss', got '$previewBefore'",
      Regex("^(今日|明日) ([01]\\d|2[0-3]):[0-5]\\d:[0-5]\\d$").matches(previewBefore),
    )

    // Swipe the seconds wheel upward to verify scroll selection works
    secWheel.performTouchInput { swipeUp() }
    composeRule.waitForIdle()

    // Select 10-second run duration and confirm timer (enters WAITING)
    composeRule.onNodeWithTag("timer_quick_offset_600").performClick()
    composeRule.onNodeWithTag("timer_duration_10").performClick()
    composeRule.onNodeWithTag("clicker_timer_confirm_btn").performClick()
    composeRule.waitForIdle()

    // Timer waiting banner should now be visible inside ClickerSheet
    composeRule.onNodeWithTag("clicker_timer_status_card").assertIsDisplayed()

    // 2. Clicking manual "启动" while timer is WAITING must cancel the waiting timer
    composeRule.onNodeWithTag("clicker_toggle_btn").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("clicker_timer_status_card").assertDoesNotExist()
    // Stop clicker cleanly before testing RUNNING timer cancel
    composeRule.onNodeWithTag("clicker_toggle_btn").performClick()
    composeRule.waitForIdle()

    // 3. Schedule a timer, trigger "立即" so timer enters RUNNING, then click manual "停止" -> must cancel timer!
    composeRule.onNodeWithTag("clicker_timer_btn").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("timer_quick_offset_600").performClick()
    composeRule.onNodeWithTag("timer_duration_60").performClick()
    composeRule.onNodeWithTag("clicker_timer_confirm_btn").performClick()
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("clicker_timer_status_card").assertIsDisplayed()
    composeRule.onNodeWithTag("clicker_timer_start_now_btn").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("定时运行中").assertIsDisplayed()

    // Clicking manual "停止" while timer is RUNNING must cancel the timer AND remove the status card
    composeRule.onNodeWithTag("clicker_toggle_btn").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("clicker_timer_status_card").assertDoesNotExist()
    composeRule.onNodeWithText("定时运行中").assertDoesNotExist()
  }

  @Test
  fun settingsUi_containsNoDeveloperJargon() {
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("btn_settings").performClick()
    composeRule.waitForIdle()

    val forbiddenJargon = listOf(
      "SharedArrayBuffer",
      "SAB",
      "WebGL",
      "多进程",
      "主进程",
      "进程#",
      "WebView",
      "OOM",
      "DPR",
      "0.75x",
      "1.25x",
      "尝鲜",
      "NTP",
      "RTT",
    )
    for (term in forbiddenJargon) {
      val matches = composeRule.onAllNodesWithText(term, substring = true).fetchSemanticsNodes()
      assertTrue("UI must not contain developer jargon '$term'", matches.isEmpty())
    }
    composeRule.onNodeWithText("游戏加载加速").assertExists()
  }
}
