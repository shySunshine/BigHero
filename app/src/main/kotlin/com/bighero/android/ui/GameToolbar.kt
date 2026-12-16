package com.bighero.android.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val DEFAULT_HANDLE_POSITION = 0.54f
private const val AUTO_TUCK_DELAY_MS = 3000L
private const val AUTO_COLLAPSE_MENU_DELAY_MS = 4000L

private fun View.performSubtleTick() {
  val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
    HapticFeedbackConstants.TEXT_HANDLE_MOVE
  } else {
    HapticFeedbackConstants.CLOCK_TICK
  }
  performHapticFeedback(code)
}

private fun View.performConfirmTap() {
  val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    HapticFeedbackConstants.CONFIRM
  } else {
    HapticFeedbackConstants.CONTEXT_CLICK
  }
  performHapticFeedback(code)
}

@Composable
internal fun ImmersiveGameEffect(window: Window?) {
  if (window == null) return
  DisposableEffect(window) {
    val decor = window.decorView
    val controller = WindowCompat.getInsetsController(window, decor)
    val bars = WindowInsetsCompat.Type.systemBars()
    val previousBehavior = controller.systemBarsBehavior
    controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    controller.hide(bars)
    // 通知栏、弹窗或切后台返回时恢复沉浸模式，系统边缘手势仍可临时唤出系统栏。
    val listener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
      if (focused) controller.hide(bars)
    }
    decor.viewTreeObserver.addOnWindowFocusChangeListener(listener)
    onDispose {
      decor.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
      controller.systemBarsBehavior = previousBehavior
      if (decor.isAttachedToWindow) controller.show(bars)
    }
  }
}

@Composable
internal fun GameToolbar(
  gameId: String,
  clicking: Boolean,
  pinned: Boolean,
  onPinnedChange: (Boolean) -> Unit,
  content: @Composable (collapse: () -> Unit, onTogglePin: () -> Unit) -> Unit,
) {
  val density = LocalDensity.current
  val view = LocalView.current
  val viewConfig = LocalViewConfiguration.current
  val scope = rememberCoroutineScope()

  val handleTouchWidth = 28.dp
  val handleTouchHeight = 56.dp
  val handleWidthPx = with(density) { handleTouchWidth.toPx() }
  val handleHeightPx = with(density) { handleTouchHeight.toPx() }
  val tuckDistancePx = with(density) { 8.dp.toPx() }
  val pullPeekDistancePx = with(density) { 16.dp.toPx() }
  val pullDirectExpandPx = with(density) { 44.dp.toPx() }
  val collapseSwipeThresholdPx = with(density) { 20.dp.toPx() }

  var expanded by remember(gameId) { mutableStateOf(pinned) }
  var peeked by remember(gameId) { mutableStateOf(false) }
  var pressed by remember { mutableStateOf(false) }
  var dragging by remember { mutableStateOf(false) }
  var containerSize by remember { mutableStateOf(IntSize.Zero) }
  var hasPositioned by remember { mutableStateOf(false) }
  var dockedRight by remember { mutableStateOf(true) }

  val animX = remember { Animatable(0f) }
  val animY = remember { Animatable(0f) }
  // 0f = 半藏缩进侧边，1f = 完整滑出可点
  val revealProgress = remember { Animatable(0f) }

  val latestPinned by rememberUpdatedState(pinned)
  val latestOnPinnedChange by rememberUpdatedState(onPinnedChange)

  // 置顶时点击菜单内操作不收起工具栏；非置顶时正常收起。
  val collapseIfNotPinned = {
    if (!latestPinned) {
      expanded = false
      peeked = false
    }
  }
  val forceCollapse = {
    if (latestPinned) latestOnPinnedChange(false)
    expanded = false
    peeked = false
  }
  val togglePin = {
    val nextPinned = !latestPinned
    if (nextPinned) view.performConfirmTap() else view.performSubtleTick()
    latestOnPinnedChange(nextPinned)
  }
  BackHandler(enabled = (expanded && !pinned) || peeked, onBack = collapseIfNotPinned)

  // 把手只贴左右侧边，允许拖到与顶部挖孔相同的高度。
  val minX = 0f
  val minY = 0f
  val maxX = if (containerSize.width > 0) {
    (containerSize.width - handleWidthPx).coerceAtLeast(minX)
  } else {
    minX
  }
  val maxY = if (containerSize.height > 0) {
    (containerSize.height - handleHeightPx).coerceAtLeast(minY)
  } else {
    0f
  }

  // 屏幕尺寸变化时，保持把手停靠在有效边界内。
  LaunchedEffect(containerSize, maxX, maxY) {
    if (maxX <= 0f || maxY <= 0f) return@LaunchedEffect
    if (!hasPositioned) {
      animX.snapTo(maxX)
      animY.snapTo(maxY * DEFAULT_HANDLE_POSITION)
      hasPositioned = true
    } else if (!dragging) {
      val clampedX = if (dockedRight) maxX else minX
      val clampedY = animY.value.coerceIn(minY, maxY)
      animX.snapTo(clampedX)
      animY.snapTo(clampedY)
    }
  }

  // 滑出后若几秒内无操作，仅重置状态，由下方动画 Effect 驱动柔和缩回（避免状态变更取消自身动画）。
  LaunchedEffect(peeked, dragging, pressed, expanded) {
    if (peeked && !dragging && !pressed && !expanded) {
      delay(AUTO_TUCK_DELAY_MS)
      peeked = false
    }
  }

  // 非拖拽状态下，始终将滑出进度弹性同步到 peeked 状态。
  LaunchedEffect(peeked, dragging, expanded) {
    if (expanded) {
      revealProgress.snapTo(0f)
    } else if (!dragging) {
      revealProgress.animateTo(
        targetValue = if (peeked) 1f else 0f,
        animationSpec = if (peeked) {
          spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium)
        } else {
          spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
        },
      )
    }
  }

  // 顶部工具栏展开且未置顶时，几秒内无操作自动收起；取消置顶后也会重新开始计时。
  LaunchedEffect(expanded, pinned) {
    if (expanded && !pinned) {
      delay(AUTO_COLLAPSE_MENU_DELAY_MS)
      collapseIfNotPinned()
    }
  }

  val latestPeeked by rememberUpdatedState(peeked)
  val latestDockedRight by rememberUpdatedState(dockedRight)
  val latestMaxX by rememberUpdatedState(maxX)
  val latestMaxY by rememberUpdatedState(maxY)

  val handleScale by animateFloatAsState(
    targetValue = if (pressed || dragging) 1.08f else 1f,
    animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
    label = "toolbar_handle_scale",
  )

  fun openToolbar() {
    view.performConfirmTap()
    peeked = false
    expanded = true
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .onSizeChanged { containerSize = it },
  ) {
    if (expanded && !pinned) {
      // 未置顶且展开时拦截外部点击，收起工具栏的这一指不能点到游戏；置顶时放行触摸以正常游玩。
      Box(Modifier.fillMaxSize().background(Color(0x24121F1C)).pointerInput(Unit) { detectTapGestures { collapseIfNotPinned() } })
    }

    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier = Modifier
        .fillMaxWidth()
        .align(Alignment.TopCenter),
    ) {
      AnimatedVisibility(
        visible = expanded,
        enter = expandVertically(tween(180), expandFrom = Alignment.Top),
        exit = shrinkVertically(tween(150), shrinkTowards = Alignment.Top),
      ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Box(
            Modifier
              .safeDrawingPadding()
              .padding(start = 10.dp, top = 6.dp, end = 10.dp)
              .shadow(8.dp, RoundedCornerShape(15.dp), ambientColor = Color.Black, spotColor = Color.Black),
          ) { content(collapseIfNotPinned, togglePin) }
          Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
              .size(width = 64.dp, height = 30.dp)
              .padding(top = 3.dp)
              .testTag("game_toolbar_collapse")
              .pointerInput(Unit) {
                var distance = 0f
                detectVerticalDragGestures(
                  onDragStart = { distance = 0f },
                  onVerticalDrag = { _, delta -> distance += delta },
                  onDragEnd = {
                    if (distance < -collapseSwipeThresholdPx) {
                      view.performSubtleTick()
                      forceCollapse()
                    }
                  },
                )
              }
              .clickable(role = Role.Button) {
                view.performSubtleTick()
                forceCollapse()
              },
          ) {
            Row(
              modifier = Modifier
                .size(width = 40.dp, height = 16.dp)
                .clip(CircleShape)
                .background(Color(0xA6142321))
                .border(0.5.dp, Color(0x3D8FD6C7), CircleShape),
              horizontalArrangement = Arrangement.Center,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              if (clicking) Box(Modifier.size(5.dp).background(Color(0xFF74F6B2), CircleShape))
              Icon(
                imageVector = Icons.Rounded.KeyboardArrowUp,
                contentDescription = "收起工具栏",
                tint = Color(0xFFE6F1EE),
                modifier = Modifier.size(15.dp),
              )
            }
          }
        }
      }
    }

    if (!expanded && hasPositioned) {
      val progress = revealProgress.value.coerceIn(0f, 1f)
      val visualShiftX = (1f - progress) * tuckDistancePx * (if (dockedRight) 1f else -1f)
      val visualAlpha = 0.83f + 0.17f * progress

      Box(
        contentAlignment = if (dockedRight) Alignment.CenterEnd else Alignment.CenterStart,
        modifier = Modifier
          .offset { IntOffset(animX.value.roundToInt(), animY.value.roundToInt()) }
          .size(width = handleTouchWidth, height = handleTouchHeight)
          .systemGestureExclusion()
          .testTag("game_toolbar_handle")
          .semantics {
            role = Role.Button
            contentDescription = "展开工具栏"
            stateDescription = if (clicking) "连点中" else "已收起"
            onClick {
              openToolbar()
              true
            }
          }
          .pointerInput(Unit) {
            val touchSlop = viewConfig.touchSlop
            awaitEachGesture {
              val down = awaitFirstDown(requireUnconsumed = false)
              pressed = true
              val startedPeeked = latestPeeked
              val startedRight = latestDockedRight
              var totalDx = 0f
              var totalDy = 0f
              var movedPastSlop = false
              var tickedPeek = startedPeeked
              val startX = animX.value
              val startY = animY.value

              try {
                while (true) {
                  val event = awaitPointerEvent()
                  val change = event.changes.firstOrNull { it.id == down.id } ?: break
                  if (!change.pressed) {
                    if (movedPastSlop) change.consume()
                    break
                  }
                  val delta = change.positionChange()
                  if (delta.x == 0f && delta.y == 0f) continue

                  totalDx += delta.x
                  totalDy += delta.y
                  if (!movedPastSlop && hypot(totalDx, totalDy) > touchSlop) {
                    movedPastSlop = true
                    dragging = true
                  }
                  if (!movedPastSlop) continue

                  change.consume()
                  val inwardDx = if (startedRight) -totalDx else totalDx

                  // 使用手势起点计算位置，快速拖动时不依赖上一帧动画的完成顺序。
                  val nextX = (startX + totalDx).coerceIn(minX, latestMaxX)
                  val nextY = (startY + totalDy).coerceIn(minY, latestMaxY)
                  val fraction = ((if (startedPeeked) 1f else 0f) + inwardDx / pullPeekDistancePx).coerceIn(0f, 1f)
                  if (!tickedPeek && fraction >= 0.7f) {
                    tickedPeek = true
                    view.performSubtleTick()
                  }
                  scope.launch {
                    animX.snapTo(nextX)
                    animY.snapTo(nextY)
                    revealProgress.snapTo(fraction)
                  }
                }
              } finally {
                pressed = false
                dragging = false
              }

              if (!movedPastSlop) {
                openToolbar()
              } else {
                val inwardDx = if (startedRight) -totalDx else totalDx
                val snapRight = startX + totalDx > (minX + latestMaxX) / 2f
                val targetX = if (snapRight) latestMaxX else minX

                if (snapRight == startedRight &&
                  inwardDx >= pullDirectExpandPx &&
                  abs(totalDy) < inwardDx * 0.65f
                ) {
                  view.performConfirmTap()
                  dockedRight = snapRight
                  peeked = false
                  expanded = true
                  scope.launch {
                    animX.snapTo(targetX)
                    revealProgress.snapTo(0f)
                  }
                } else {
                  val shouldPeek = snapRight != startedRight || if (startedPeeked) {
                    inwardDx > -pullPeekDistancePx * 0.7f
                  } else {
                    inwardDx >= pullPeekDistancePx * 0.55f
                  }
                  if (snapRight != dockedRight) {
                    view.performSubtleTick()
                  }
                  dockedRight = snapRight
                  peeked = shouldPeek
                  scope.launch {
                    animX.animateTo(
                      targetX,
                      animationSpec = spring(
                        dampingRatio = 0.74f,
                        stiffness = 440f,
                      ),
                    )
                  }
                }
              }
            }
          },
      ) {
        val handleShape = if (dockedRight) {
          RoundedCornerShape(topStart = 11.dp, bottomStart = 11.dp)
        } else {
          RoundedCornerShape(topEnd = 11.dp, bottomEnd = 11.dp)
        }
        Column(
          modifier = Modifier
            .graphicsLayer {
              translationX = visualShiftX
              scaleX = handleScale
              scaleY = handleScale
            }
            .size(width = 24.dp, height = 46.dp)
            .alpha(visualAlpha)
            .clip(handleShape)
            .background(Color(0xE518302D))
            .border(1.dp, Color(0x556DC2B3), handleShape),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
        ) {
          val centerShift = (if (dockedRight) -4 else 4).dp * (1f - progress)
          if (clicking) Box(Modifier.offset(x = centerShift).size(6.dp).background(Color(0xFF74F6B2), CircleShape))
          Icon(
            imageVector = if (dockedRight) {
              Icons.AutoMirrored.Rounded.KeyboardArrowLeft
            } else {
              Icons.AutoMirrored.Rounded.KeyboardArrowRight
            },
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.offset(x = centerShift).size(18.dp),
          )
        }
      }
    }
  }
}
