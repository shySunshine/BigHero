package com.bighero.android

import android.Manifest
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.webkit.WebView
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.bighero.android.model.AccountLoadState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class FullscreenAndClickerInstrumentedTest {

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

  @Before
  fun useStaticPage() {
    val page = """
      <!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
      <style>html,body{width:100%;height:100%;margin:0;touch-action:manipulation}</style>
      <body><script>
        window.sample = {pointer:0, touch:0, click:0, intervals:[], first:0};
        let previous;
        addEventListener('pointerdown', () => {
          const now = performance.now();
          if (sample.pointer === 0) sample.first = Date.now();
          if (previous !== undefined) sample.intervals.push(now - previous);
          previous = now;
          sample.pointer++;
        });
        addEventListener('touchstart', () => sample.touch++, {passive:true});
        addEventListener('click', () => sample.click++);
        addEventListener('load', () => window.__bhBridge.postMessage(JSON.stringify({type:'ready'})));
      </script></body>
    """.trimIndent()
    // 隔离外部登录页的持续动画和网络请求，保留真实的挂载、触摸和前后台生命周期。
    val model = composeRule.runOnUiThread { ViewModelProvider(composeRule.activity)[BigHeroViewModel::class.java] }
    composeRule.waitUntil(10_000L) { model.uiState.value.runningAccountIds.isNotEmpty() }
    composeRule.runOnUiThread {
      val id = requireNotNull(model.uiState.value.activeAccountId)
      val view = model.runtime.localRunningViews().getValue(id)
      view.stopLoading()
      view.loadDataWithBaseURL("https://www.wanyiwan.top/", page, "text/html", "UTF-8", null)
    }
    val active = requireNotNull(model.uiState.value.activeAccountId)
    composeRule.waitUntil(10_000L) { model.accountLoadStates.value[active] == AccountLoadState.READY }
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("entering_game_overlay").assertDoesNotExist()
  }

  private fun expandToolbar() {
    val handle = composeRule.onNodeWithTag("game_toolbar_handle").assertIsDisplayed()
    handle.performClick()
    composeRule.waitForIdle()
  }

  private fun openClicker() {
    expandToolbar()
    composeRule.onNodeWithTag("btn_clicker").assertIsDisplayed().performClick()
    composeRule.waitForIdle()
  }

  private fun assertBackInGame() {
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("clicker_toggle_btn").assertDoesNotExist()
    composeRule.onNodeWithTag("btn_clicker").assertDoesNotExist()
    composeRule.onNodeWithTag("game_toolbar_handle").assertIsDisplayed()
  }

  @Test
  fun fullscreen_toolbarGesturesPreserveViewportAndStopRestoresBars() {
    val model = composeRule.runOnIdle { ViewModelProvider(composeRule.activity)[BigHeroViewModel::class.java] }
    val id = requireNotNull(model.uiState.value.activeAccountId)
    val view = composeRule.runOnIdle { model.runtime.localRunningViews().getValue(id) }
    val decor = composeRule.activity.window.decorView
    fun waitForBars(visible: Boolean) {
      composeRule.waitUntil(5_000L) {
        composeRule.runOnUiThread {
          val insets = ViewCompat.getRootWindowInsets(decor)
          insets?.isVisible(WindowInsetsCompat.Type.statusBars()) == visible &&
            insets.isVisible(WindowInsetsCompat.Type.navigationBars()) == visible
        }
      }
    }
    waitForBars(false)
    val stage = composeRule.onNodeWithTag("game_stage")
    val original = stage.getUnclippedBoundsInRoot()
    var downs = 0
    composeRule.runOnIdle {
      assertEquals(decor.height, view.height)
      assertEquals(decor.width, view.width)
      view.setOnTouchListener { _, event ->
        if (event.actionMasked == MotionEvent.ACTION_DOWN) downs++
        false
      }
    }
    val handle = composeRule.onNodeWithTag("game_toolbar_handle")
    assertBackInGame()
    // 从右侧向内滑可直接展开，收起时不会把点击传给游戏。
    handle.performTouchInput { swipe(center, center - Offset(220f, 0f)) }
    composeRule.onNodeWithTag("btn_clicker").assertIsDisplayed()
    stage.performTouchInput { click(center) }
    assertBackInGame()
    val beforeDrag = handle.getUnclippedBoundsInRoot()
    val stageHeight = original.bottom - original.top
    assertTrue(beforeDrag.top > stageHeight * 0.4f && beforeDrag.top < stageHeight * 0.6f)
    handle.performTouchInput { swipe(center, center + Offset(0f, 160f)) }
    composeRule.waitForIdle()
    val afterDrag = handle.getUnclippedBoundsInRoot()
    assertTrue("Floating toolbar handle should move when dragged", afterDrag.top > beforeDrag.top)
    handle.performTouchInput { swipe(center, center - Offset(decor.width * 0.8f, 0f)) }
    composeRule.waitForIdle()
    assertEquals(original.left, handle.getUnclippedBoundsInRoot().left)
    expandToolbar()
    composeRule.onNodeWithTag("btn_clicker").assertIsDisplayed()
    assertEquals(original, stage.getUnclippedBoundsInRoot())
    stage.performTouchInput { click(center) }
    assertBackInGame()
    assertEquals(0, downs)
    stage.performTouchInput { click(center) }
    composeRule.runOnIdle {
      assertEquals(1, downs)
    }
    expandToolbar()
    composeRule.onNodeWithTag("game_toolbar_pin").assertIsDisplayed().performClick()
    composeRule.waitForIdle()
    // 置顶后点击游戏区域可正常透传，工具栏保持常驻。
    stage.performTouchInput { click(center) }
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("btn_clicker").assertIsDisplayed()
    composeRule.runOnIdle { assertEquals(2, downs) }
    // 取消置顶后保持展开，过一段时间无操作会自动收起。
    composeRule.onNodeWithTag("game_toolbar_pin").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("btn_clicker").assertIsDisplayed()
    composeRule.waitUntil(6_000L) {
      composeRule.onAllNodesWithTag("game_toolbar_pin").fetchSemanticsNodes().isEmpty()
    }
    assertBackInGame()
    composeRule.runOnIdle { view.setOnTouchListener(null) }
    expandToolbar()
    composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
    assertBackInGame()
    assertEquals(original, stage.getUnclippedBoundsInRoot())
    composeRule.runOnIdle { model.updateSettings(model.uiState.value.settings.copy(fullscreenMode = false)) }
    composeRule.onNodeWithTag("btn_clicker").assertIsDisplayed()
    handle.assertDoesNotExist()
    waitForBars(true)
    composeRule.runOnIdle { model.updateSettings(model.uiState.value.settings.copy(fullscreenMode = true)) }
    assertBackInGame()
    waitForBars(false)
    composeRule.runOnIdle { model.stopAccount(id) }
    composeRule.onNodeWithTag("btn_clicker").assertIsDisplayed()
    handle.assertDoesNotExist()
    waitForBars(true)
  }

  @Test
  fun fullscreen_expandedMenuBarCanBeDraggedAndRemembersPlacement() {
    val stageBounds = composeRule.onNodeWithTag("game_stage").getUnclippedBoundsInRoot()
    expandToolbar()

    val menu = composeRule.onNodeWithTag("game_toolbar_menu").assertIsDisplayed()
    val beforeDrag = menu.getUnclippedBoundsInRoot()

    // 拖动展开后的菜单栏向下放置，松手不误触内部按钮。
    menu.performTouchInput {
      swipe(
        start = center,
        end = center + Offset(0f, 480f),
        durationMillis = 260,
      )
    }
    composeRule.waitForIdle()

    val afterDrag = menu.getUnclippedBoundsInRoot()
    assertTrue(
      "Expanded menu should move down when dragged: before=${beforeDrag.top}, after=${afterDrag.top}",
      afterDrag.top.value > beforeDrag.top.value + 80f,
    )
    assertTrue(
      "Expanded menu must stay within stage bounds: bottom=${afterDrag.bottom}, stageBottom=${stageBounds.bottom}",
      afterDrag.bottom <= stageBounds.bottom,
    )
    // 拖动过程不应误触连点器或设置弹层。
    composeRule.onNodeWithTag("clicker_toggle_btn").assertDoesNotExist()
    composeRule.onNodeWithTag("btn_clicker").assertIsDisplayed()

    // 置顶后收起再展开，验证菜单栏记住自定义放置位置且按钮可正常点击。
    composeRule.onNodeWithTag("game_toolbar_pin").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("game_toolbar_collapse").performClick()
    assertBackInGame()

    expandToolbar()
    val reopened = composeRule.onNodeWithTag("game_toolbar_menu").assertIsDisplayed().getUnclippedBoundsInRoot()
    assertEquals(afterDrag.top.value, reopened.top.value, 2f)

    // 拖动放置后点击按钮仍正常响应。
    composeRule.onNodeWithTag("btn_clicker").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("clicker_toggle_btn").assertIsDisplayed()
  }

  @Test
  fun loadingOverlay_coversDesktopAndBlankCanvasUntilGamePaints() {
    val model = foregroundModel()
    val id = requireNotNull(model.uiState.value.activeAccountId)
    val view = composeRule.runOnUiThread { model.runtime.localRunningViews().getValue(id) }
    val html = """
      <html><body>Desktop content<iframe id="game-iframe" src="about:blank"></iframe>
      <script>
        const doc = document.querySelector('iframe').contentDocument;
        doc.body.innerHTML = '<div id="game-container"><canvas class="main" style="position:fixed;inset:0;width:100%;height:100%"></canvas></div>';
        const ctx = doc.querySelector('canvas').getContext('2d');
        function paint(color) { ctx.fillStyle = color; ctx.fillRect(0,0,300,150); }
        paint('black');
      </script></body></html>
    """.trimIndent()
    composeRule.runOnUiThread {
      view.loadDataWithBaseURL("https://www.wanyiwan.top/", html, "text/html", "UTF-8", null)
    }
    composeRule.waitUntil(8_000L) { evaluate(view, "typeof paint") == "\"function\"" }
    val cover = composeRule.onNodeWithTag("entering_game_overlay")
    SystemClock.sleep(850)
    cover.assertIsDisplayed()
    val layout = evaluate(view, """
      (function() {
        const rect = document.getElementById('game-iframe').getBoundingClientRect();
        return Math.abs(rect.top / innerWidth - 0.034) < 0.001 && Math.abs(rect.bottom - innerHeight) < 1;
      })()
    """.trimIndent())
    assertEquals("true", layout)
    composeRule.onNodeWithTag("show_login").assertDoesNotExist()
    evaluate(view, "window.__bhBridge.postMessage(JSON.stringify({type:'login'}))")
    composeRule.waitUntil(5_000L) { model.accountLoadStates.value[id] == AccountLoadState.LOGIN }
    composeRule.waitForIdle()
    cover.assertDoesNotExist()
    evaluate(view, "window.__bhBridge.postMessage(JSON.stringify({type:'loading'}))")
    composeRule.waitUntil(5_000L) { model.accountLoadStates.value[id] == AccountLoadState.LOADING }
    composeRule.waitForIdle()
    cover.assertIsDisplayed()
    evaluate(view, "paint('orange')")
    composeRule.waitUntil(8_000L) { model.accountLoadStates.value[id] == AccountLoadState.READY }
    composeRule.waitForIdle()
    cover.assertDoesNotExist()
    // 对齐参考图最下方的菜单，验证顶部留白没有引入触摸偏移。
    evaluate(view, """
      (function() {
        const frame = document.getElementById('game-iframe');
        frame.contentWindow.addEventListener('pointerdown', event => {
          window.bottomHit = [event.clientX / frame.contentWindow.innerWidth, event.clientY / frame.contentWindow.innerHeight];
        }, true);
      })()
    """.trimIndent())
    for (x in listOf(0.09f, 0.5f, 0.91f)) {
      evaluate(view, "window.bottomHit = null")
      composeRule.onNodeWithTag("game_stage").performTouchInput { click(Offset(width * x, height * 0.97f)) }
      composeRule.waitUntil("No bottom hit at x=$x", 4_000L) { evaluate(view, "!!window.bottomHit") == "true" }
      assertEquals(x.toDouble(), evaluate(view, "window.bottomHit[0]").toDouble(), 0.005)
      assertEquals(0.97, evaluate(view, "window.bottomHit[1]").toDouble(), 0.005)
    }
  }

  @Test
  fun loadingOverlay_slowPageKeepsCoverAndRecoversWhenCanvasAppears() {
    val model = foregroundModel()
    val id = requireNotNull(model.uiState.value.activeAccountId)
    val view = composeRule.runOnUiThread { model.runtime.localRunningViews().getValue(id) }
    val html = """
      <html><body>Desktop<iframe id="game-iframe" src="about:blank"></iframe>
      <script>
        function addCanvas() {
          const doc = document.querySelector('iframe').contentDocument;
          doc.body.innerHTML = '<div id="game-container"><canvas class="main" style="position:fixed;inset:0;width:100%;height:100%"></canvas></div>';
          const ctx = doc.querySelector('canvas').getContext('2d');
          ctx.fillStyle = 'orange';
          ctx.fillRect(0,0,300,150);
        }
      </script></body></html>
    """.trimIndent()
    composeRule.runOnUiThread {
      view.loadDataWithBaseURL("https://www.wanyiwan.top/", html, "text/html", "UTF-8", null)
    }
    composeRule.waitUntil(35_000L) { model.accountLoadStates.value[id] == AccountLoadState.DELAYED }
    composeRule.onNodeWithTag("entering_game_overlay").assertIsDisplayed()
    composeRule.onNodeWithTag("retry_loading").assertIsDisplayed()
    composeRule.onNodeWithTag("show_login").assertIsDisplayed().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("entering_game_overlay").assertDoesNotExist()
    composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
    composeRule.onNodeWithTag("entering_game_overlay").assertIsDisplayed()
    evaluate(view, "addCanvas()")
    composeRule.waitUntil(8_000L) { model.accountLoadStates.value[id] == AccountLoadState.READY }
    composeRule.onNodeWithTag("entering_game_overlay").assertDoesNotExist()
  }

  @Test
  fun loadingOverlay_autoRevealsLoginRouteAndRecoversOnSpaGameTransition() {
    val model = foregroundModel()
    val id = requireNotNull(model.uiState.value.activeAccountId)
    val view = composeRule.runOnUiThread { model.runtime.localRunningViews().getValue(id) }
    val loginHtml = """
      <html><body><div id="root"><div>登录游戏中心，畅玩小游戏！</div></div>
      <script>
        function enterGame() {
          history.replaceState(null, '', '/game/xxyx2060170000354938');
          document.body.innerHTML = '<iframe id="game-iframe" src="about:blank"></iframe>';
          const doc = document.getElementById('game-iframe').contentDocument;
          doc.body.innerHTML = '<div id="game-container"><canvas class="main" style="position:fixed;inset:0;width:100%;height:100%"></canvas></div>';
          const ctx = doc.querySelector('canvas').getContext('2d');
          window.paintGame = function() { ctx.fillStyle = 'orange'; ctx.fillRect(0,0,300,150); };
        }
      </script></body></html>
    """.trimIndent()
    composeRule.runOnUiThread {
      view.loadDataWithBaseURL("https://www.wanyiwan.top/login/xxyx2060170000354938", loginHtml, "text/html", "UTF-8", null)
    }
    composeRule.waitUntil(5_000L) { model.accountLoadStates.value[id] == AccountLoadState.LOGIN }
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("entering_game_overlay").assertDoesNotExist()

    evaluate(view, "enterGame()")
    composeRule.waitUntil(5_000L) { model.accountLoadStates.value[id] == AccountLoadState.LOADING }
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("entering_game_overlay").assertIsDisplayed()

    evaluate(view, "paintGame()")
    composeRule.waitUntil(8_000L) { model.accountLoadStates.value[id] == AccountLoadState.READY }
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("entering_game_overlay").assertDoesNotExist()
  }

  @Test
  fun startupDirectories_reuseReadsAndInvalidateAfterRemoval() {
    val model = foregroundModel()
    val id = requireNotNull(model.uiState.value.activeAccountId)
    val view = composeRule.runOnUiThread { model.runtime.localRunningViews().getValue(id) }
    val html = """
      <html><body><script>
        (async function() {
          const root = await navigator.storage.getDirectory();
          const name = 'bh-test-' + Date.now();
          await root.getDirectoryHandle(name, {create:true});
          const first = await root.getDirectoryHandle(name);
          const second = await root.getDirectoryHandle(name);
          await root.removeEntry(name);
          try {
            await root.getDirectoryHandle(name);
            window.result = 'stale';
          } catch (err) {
            window.result = first === second && err.name === 'NotFoundError' ? 'ok' : 'miss';
          }
        })().catch(err => { window.result = err.name; });
      </script></body></html>
    """.trimIndent()
    composeRule.runOnUiThread {
      view.loadDataWithBaseURL("https://www.wanyiwan.top/", html, "text/html", "UTF-8", null)
    }
    composeRule.waitUntil(8_000L) { evaluate(view, "!!window.result") == "true" }
    assertEquals("\"ok\"", evaluate(view, "window.result"))
  }

  @Test
  fun clickerSheet_twoPointsStayStillAndManualStartReturnsToGame() {
    val model = foregroundModel()
    composeRule.runOnIdle {
      model.clearClickPoints()
      model.addClickPoint(0.298f, 0.378f)
      model.addClickPoint(0.784f, 0.828f)
    }
    openClicker()
    // 模拟录屏中的两个点位，跨越时钟刷新检查按钮是否持续上下晃动。
    val toggle = composeRule.onNodeWithTag("clicker_toggle_btn")
    val initial = toggle.getUnclippedBoundsInRoot()
    repeat(16) {
      SystemClock.sleep(75L)
      assertEquals(initial, toggle.getUnclippedBoundsInRoot())
    }
    toggle.performClick()
    assertBackInGame()
    assertTrue(model.clickerCounts.value.isNotEmpty())
    openClicker()
    composeRule.onNodeWithText("停止").performClick()
    toggle.assertIsDisplayed()
    assertTrue(model.clickerCounts.value.isEmpty())
  }

  @Test
  fun screenLock_showsCenterDateTimeAndMoyuAboveSlider_responsiveUnlock_noLayoutShrink() {
    expandToolbar()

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
    assertBackInGame()
    expandToolbar()
    lockBtn.assertIsDisplayed()

    val boundsAfterUnlock = lockBtn.getUnclippedBoundsInRoot()
    assertTrue(
      "Expected no layout jump after unlock: before=${boundsBeforeLock.top}, after=${boundsAfterUnlock.top}",
      abs(boundsBeforeLock.top.value - boundsAfterUnlock.top.value) < 1.5f,
    )
  }

  @Test
  fun clickerSheet_intervalSelectionAndManualStartStop() {
    openClicker()

    if (composeRule.onAllNodesWithText("暂无点击点位").fetchSemanticsNodes().isNotEmpty()) {
      composeRule.onNodeWithText("画面选点").performClick()
      composeRule.waitForIdle()
      composeRule.onNodeWithText("点击画面选点 · 已选 0").assertIsDisplayed()
      composeRule.onNodeWithTag("game_toolbar_handle").assertDoesNotExist()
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

    composeRule.onNodeWithTag("interval_10").performScrollTo().performClick()
    composeRule.onNodeWithText("目标 100.0 次/秒").assertExists()
    composeRule.onNodeWithTag("clicker_timer_btn").assertDoesNotExist()

    composeRule.onNodeWithTag("clicker_toggle_btn").performClick()
    assertBackInGame()
    openClicker()
    composeRule.onNodeWithText("停止").assertIsDisplayed()
    composeRule.onNodeWithTag("clicker_toggle_btn").performClick()
    composeRule.waitForIdle()
  }

  private fun foregroundModel(): BigHeroViewModel {
    val model = composeRule.runOnIdle { ViewModelProvider(composeRule.activity)[BigHeroViewModel::class.java] }
    composeRule.runOnIdle {
      if (model.uiState.value.currentPreset.points.isEmpty()) model.addClickPoint(0.5f, 0.5f)
    }
    return model
  }

  @Test
  @SdkSuppress(minSdkVersion = Build.VERSION_CODES.R)
  fun remoteAccount_dispatchesAndContinuesAcrossSwitch() {
    val model = foregroundModel()
    val original = requireNotNull(model.uiState.value.activeAccountId)
    val settings = model.uiState.value.settings
    val preset = model.uiState.value.currentPreset
    val ripple = model.uiState.value.clickerConfig.showRipple
    val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    thread(isDaemon = true) {
      server.use {
        it.soTimeout = 20_000
        it.accept().use { client ->
          client.soTimeout = 5_000
          val input = client.getInputStream().bufferedReader()
          while (!input.readLine().isNullOrEmpty()) Unit
          client.getOutputStream().write(
            "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nConnection: close\r\n\r\n<body>Ready</body>".toByteArray(),
          )
        }
      }
    }
    composeRule.runOnIdle {
      model.updateSettings(settings.copy(multiProcessMode = true))
      model.addAccount("独立进程测试", "", "http://127.0.0.1:${server.localPort}/")
    }
    val other = model.uiState.value.accounts.last().id
    try {
      composeRule.waitUntil(15_000L) {
        model.uiState.value.activeAccountId == other && model.runtime.isViewVisible(other) &&
          model.accountLoadStates.value[other] == AccountLoadState.READY
      }
      assertTrue(model.runtime.isRemoteRunning(other))
      composeRule.runOnIdle {
        model.updatePresetParams(100, 0, 0)
        model.setShowRipple(true)
        model.toggleClickerForActive()
      }
      composeRule.waitUntil(5_000L) { model.runtime.lastRipple.value != null }
      composeRule.runOnIdle {
        model.selectAccount(original)
        assertTrue(model.clickerCounts.value.containsKey(other))
      }
    } finally {
      composeRule.runOnIdle {
        model.stopAllClickers()
        model.selectAccount(original)
        model.deleteAccount(other)
        model.updateSettings(settings)
        model.updatePresetParams(preset.intervalMs, preset.jitterPct, preset.offsetPx)
        model.setShowRipple(ripple)
      }
    }
  }

  private fun evaluate(view: WebView, script: String): String {
    val result = CompletableFuture<String>()
    composeRule.runOnUiThread { view.evaluateJavascript(script) { result.complete(it) } }
    return result.get(5, TimeUnit.SECONDS)
  }

  @Test
  fun tenMillis_deliversTouchesToLocalWebViewAndStopsManually() {
    val model = foregroundModel()
    val id = requireNotNull(model.uiState.value.activeAccountId)
    val preset = model.uiState.value.currentPreset
    val view = composeRule.runOnIdle { model.runtime.localRunningViews().getValue(id) }
    var nativeDowns = 0
    composeRule.runOnIdle {
      view.setOnTouchListener { _, event ->
        if (event.actionMasked == MotionEvent.ACTION_DOWN) nativeDowns++
        false
      }
      model.updatePresetParams(10L, 0, 0)
    }
    try {
      composeRule.waitUntil(10_000L) { composeRule.runOnUiThread { view.progress == 100 } }
      assertEquals("true", evaluate(view, "!!window.sample"))
      val start = composeRule.runOnIdle {
        model.toggleClickerForActive()
        System.currentTimeMillis()
      }
      SystemClock.sleep(2_000L)
      composeRule.runOnIdle { model.toggleClickerForActive() }
      val elapsed = System.currentTimeMillis() - start
      assertTrue(model.clickerCounts.value.isEmpty())
      val stoppedCount = composeRule.runOnUiThread { nativeDowns }
      SystemClock.sleep(350L)
      assertEquals(stoppedCount, composeRule.runOnUiThread { nativeDowns })
      reportClicks(view, "manual", start, elapsed, stoppedCount)
    } finally {
      composeRule.runOnUiThread {
        view.setOnTouchListener(null)
        model.stopAllClickers()
        model.updatePresetParams(preset.intervalMs, preset.jitterPct, preset.offsetPx)
      }
    }
  }

  private fun reportClicks(view: WebView, mode: String, start: Long, elapsed: Long, native: Int) {
    val sample = JSONObject(evaluate(view, "window.sample"))
    val gaps = sample.getJSONArray("intervals")
    val sorted = List(gaps.length()) { gaps.getDouble(it) }.sorted()
    assertTrue("No pointer events", sorted.isNotEmpty())
    val firstMs = sample.getLong("first") - start
    Log.i("ClickerProbe", "mode=$mode elapsedMs=$elapsed firstMs=$firstMs native=$native pointer=" +
      sample.getInt("pointer") + " touch=" + sample.getInt("touch") + " click=" + sample.getInt("click") +
      " meanMs=" + sorted.average() + " p95Ms=" + sorted[sorted.size * 95 / 100])
    assertTrue(sample.getInt("touch") > 0)
    assertTrue(sample.getInt("click") > 0)
  }

  @Test
  fun settingsUi_containsNoDeveloperJargon() {
    expandToolbar()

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
