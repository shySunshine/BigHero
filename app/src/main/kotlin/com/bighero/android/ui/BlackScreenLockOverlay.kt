package com.bighero.android.ui

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bighero.android.timer.ServerClockSync
import com.bighero.android.timer.TimerPhase
import com.bighero.android.timer.TimerScheduler
import com.bighero.android.timer.TimerState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val LOCK_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy年MM月dd日")
private val LOCK_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

/**
 * Fullscreen OLED pure-black power-saving sleep overlay ("摸鱼中" mode).
 *
 * Key smoothness & stability guarantees:
 * - NEVER hides/shows system bars (edge-to-edge pure black already spans behind transparent bars),
 *   so WindowInsets stay 100% constant and unlocking never causes TopBar/WebView layout jitter or shrink.
 * - Uses synchronous pointer tracking (`mutableFloatStateOf`) inside `awaitEachGesture` with zero
 *   async coroutine lag during dragging, making slide-to-unlock 1:1 responsive at 60-120Hz.
 */
@Composable
internal fun BlackScreenLockOverlay(
  onlineCount: Int,
  clickingCount: Int = 0,
  timerStateFlow: StateFlow<TimerState>,
  onUnlock: () -> Unit,
) {
  val context = LocalContext.current
  val density = LocalDensity.current
  val coroutineScope = rememberCoroutineScope()
  val latestOnUnlock by rememberUpdatedState(onUnlock)
  val timerState by timerStateFlow.collectAsStateWithLifecycle()

  var nowDateTime by remember { mutableStateOf(ServerClockSync.nowLocalDateTime()) }
  LaunchedEffect(Unit) {
    // Align updates to exact whole-second boundary (+8ms) using calibrated server time
    while (true) {
      nowDateTime = ServerClockSync.nowLocalDateTime()
      delay(ServerClockSync.msUntilNextSecond())
    }
  }

  // Intercept Back key so accidental presses never exit black-screen sleep mode
  BackHandler(enabled = true) {}

  // Dim window brightness & use dark bar icons WITHOUT touching system bar visibility (zero insets jitter!)
  DisposableEffect(context) {
    val activity = context as? Activity
    val window = activity?.window
    val prevBrightness = window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
    val prevLightStatus = controller?.isAppearanceLightStatusBars
    val prevLightNav = controller?.isAppearanceLightNavigationBars

    if (window != null) {
      runCatching {
        val lp = window.attributes
        lp.screenBrightness = 0.01f
        window.attributes = lp
        controller?.isAppearanceLightStatusBars = false
        controller?.isAppearanceLightNavigationBars = false
      }
    }
    onDispose {
      if (window != null) {
        runCatching {
          val lp = window.attributes
          lp.screenBrightness = prevBrightness
          window.attributes = lp
          if (prevLightStatus != null) controller.isAppearanceLightStatusBars = prevLightStatus
          if (prevLightNav != null) controller.isAppearanceLightNavigationBars = prevLightNav
        }
      }
    }
  }

  val thumbSizeDp = 52.dp
  val trackPadDp = 4.dp
  val thumbPx = with(density) { thumbSizeDp.toPx() }
  val trackPadPx = with(density) { trackPadDp.toPx() }

  var trackWidthPx by remember { mutableFloatStateOf(0f) }
  val maxDragPx = (trackWidthPx - thumbPx - trackPadPx * 2f).coerceAtLeast(1f)

  // Synchronous float state eliminates dropped touch deltas during high-rate 60-120Hz dragging
  var dragOffsetPx by remember { mutableFloatStateOf(0f) }
  var snapBackJob by remember { mutableStateOf<Job?>(null) }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black)
      .pointerInput(Unit) {
        // Consume stray touches outside the slider without merging descendant semantics
        awaitPointerEventScope {
          while (true) {
            awaitPointerEvent().changes.forEach { it.consume() }
          }
        }
      }
      .navigationBarsPadding()
      .testTag("black_screen_lock_overlay"),
  ) {
    // Center ambient Date + 24h Time display (OLED-friendly soft brightness)
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier
        .align(Alignment.Center)
        .padding(bottom = 120.dp),
    ) {
      Text(
        text = nowDateTime.format(LOCK_DATE_FMT),
        fontSize = 16.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = 2.sp,
        color = Color(0x99CBD8D3),
        modifier = Modifier.testTag("lock_date_text"),
      )
      Text(
        text = nowDateTime.format(LOCK_TIME_FMT),
        fontFamily = FontFamily.Monospace,
        fontSize = 44.sp,
        fontWeight = FontWeight.Light,
        letterSpacing = 2.sp,
        color = Color(0xCCF0F6F3),
        modifier = Modifier.testTag("lock_time_text"),
      )
    }

    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Bottom,
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .padding(horizontal = 32.dp, vertical = 72.dp),
    ) {
      // "摸鱼中" title placed cleanly above the unlock slider
      Text(
        text = "摸鱼中",
        fontSize = 26.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 6.sp,
        color = Color(0xB8E5EFEA),
        modifier = Modifier.testTag("lock_moyu_label"),
      )

      Spacer(Modifier.height(10.dp))

      val subStatus = buildString {
        append("已开启省电防断线")
        if (onlineCount > 0) append(" · 在线 $onlineCount 个")
        if (clickingCount > 0) append(" · 连点 $clickingCount 个")
        if (timerState.phase == TimerPhase.WAITING) {
          append(" · ${timerState.targetClockLabel} 开启连点")
        } else if (timerState.phase == TimerPhase.RUNNING && timerState.durationSeconds > 0L) {
          append(" · 剩余 ${TimerScheduler.formatCountdown(timerState.remainingSec)}")
        }
      }
      Text(
        text = subStatus,
        fontSize = 12.sp,
        fontFamily = FontFamily.Monospace,
        color = Color(0x66A8BAB3),
      )

      Spacer(Modifier.height(34.dp))

      // High-sensitivity Slide-to-Unlock pill bar
      Box(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
          .fillMaxWidth()
          .height(60.dp)
          .clip(RoundedCornerShape(999.dp))
          .background(Color(0xFF121716))
          .border(1.dp, Color(0xFF263330), RoundedCornerShape(999.dp))
          .onSizeChanged { trackWidthPx = it.width.toFloat() }
          .pointerInput(maxDragPx) {
            awaitEachGesture {
              val down = awaitFirstDown(requireUnconsumed = false)
              snapBackJob?.cancel()
              snapBackJob = null
              down.consume()

              var unlocked = false
              val pointerId = down.id
              while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                if (!change.pressed) {
                  change.consume()
                  break
                }
                val dx = change.position.x - change.previousPosition.x
                if (dx != 0f) {
                  change.consume()
                  val next = (dragOffsetPx + dx).coerceIn(0f, maxDragPx)
                  dragOffsetPx = next
                  if (next >= maxDragPx * 0.84f) {
                    unlocked = true
                    latestOnUnlock()
                    break
                  }
                }
              }

              if (!unlocked) {
                if (dragOffsetPx >= maxDragPx * 0.58f) {
                  latestOnUnlock()
                } else {
                  val start = dragOffsetPx
                  snapBackJob = coroutineScope.launch {
                    val anim = Animatable(start)
                    anim.animateTo(0f, animationSpec = tween(durationMillis = 180)) {
                      dragOffsetPx = value
                    }
                  }
                }
              }
            }
          }
          .testTag("lock_unlock_slider"),
      ) {
        // Subtle green trail behind the thumb
        Box(
          modifier = Modifier
            .height(60.dp)
            .width(with(density) { (dragOffsetPx + thumbPx + trackPadPx * 2f).toDp() })
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0x2E2E7A6D)),
        )

        // Prompt label fading out smoothly while sliding
        Text(
          text = "向右滑动解锁",
          fontSize = 13.5.sp,
          fontWeight = FontWeight.Medium,
          letterSpacing = 1.5.sp,
          color = Color(0x88B8C8C2),
          modifier = Modifier
            .align(Alignment.Center)
            .graphicsLayer {
              val progress = (dragOffsetPx / maxDragPx).coerceIn(0f, 1f)
              alpha = (1f - progress * 1.4f).coerceIn(0f, 1f)
            },
        )

        // Sliding thumb
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .padding(start = trackPadDp)
            .offset { IntOffset(dragOffsetPx.roundToInt(), 0) }
            .size(thumbSizeDp)
            .clip(CircleShape)
            .background(Color(0xFF286E62))
            .border(1.dp, Color(0x555DC0AE), CircleShape),
        ) {
          Icon(
            imageVector = Icons.Rounded.KeyboardDoubleArrowRight,
            contentDescription = "滑动解锁",
            tint = Color(0xFFEAF4F1),
            modifier = Modifier.size(24.dp),
          )
        }
      }
    }
  }
}
