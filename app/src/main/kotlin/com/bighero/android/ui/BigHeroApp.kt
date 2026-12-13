package com.bighero.android.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.view.Display
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.bighero.android.BigHeroUiState
import com.bighero.android.BigHeroViewModel
import com.bighero.android.R
import com.bighero.android.data.SecurityUtils
import com.bighero.android.model.ClickPoint
import com.bighero.android.timer.TimerState
import com.bighero.android.ui.theme.BigHeroTheme
import com.bighero.android.ui.theme.CeladonColors
import com.bighero.android.web.AccountRuntimeRouter
import com.bighero.android.web.RippleEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BigHeroApp(viewModel: BigHeroViewModel) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val palette = BigHeroTheme.palette
  val context = LocalContext.current
  val snackbarHostState = remember { SnackbarHostState() }

  var showAccountsSheet by remember { mutableStateOf(false) }
  var showClickerSheet by remember { mutableStateOf(false) }
  var showSettingsSheet by remember { mutableStateOf(false) }
  var showAddAccountDialog by remember { mutableStateOf(false) }
  var showImportDialog by remember { mutableStateOf(false) }

  val timerState by viewModel.timerState.collectAsStateWithLifecycle()

  // Keep screen awake while accounts or auto-clickers are running so synthetic WebView touches
  // don't allow Android's idle screen timeout to dim/throttle or lock the display prematurely.
  val keepScreenOn = state.runningAccountIds.isNotEmpty() || state.clickingAccountIds.isNotEmpty()
  DisposableEffect(context, keepScreenOn) {
    val window = (context as? Activity)?.window
    if (window != null && keepScreenOn) {
      window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    onDispose {
      if (window != null && keepScreenOn) {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      }
    }
  }

  LaunchedEffect(state.toastMessage) {
    val msg = state.toastMessage ?: return@LaunchedEffect
    snackbarHostState.showSnackbar(msg)
    viewModel.clearToast()
  }

  Box(modifier = Modifier.fillMaxSize()) {
  Scaffold(
    snackbarHost = {
      SnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier
          .navigationBarsPadding()
          .padding(horizontal = 16.dp, vertical = 12.dp),
      ) { data ->
        Surface(
          shape = RoundedCornerShape(999.dp),
          color = if (palette.isDark) Color(0xF2222D2A) else Color(0xF2182422),
          border = BorderStroke(1.dp, palette.accentBorder),
          shadowElevation = 6.dp,
        ) {
          Text(
            text = data.visuals.message,
            color = Color(0xFFF5F8F6),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
          )
        }
      }
    },
    containerColor = palette.stage,
    topBar = {
      TopShellBar(
        state = state,
        isTimerActive = timerState.isActive,
        onOpenAccounts = { showAccountsSheet = true },
        onStartAll = { viewModel.startAllAccounts() },
        onLockScreen = { viewModel.setScreenLocked(true) },
        onReload = { viewModel.reloadActiveAccount() },
        onOpenClicker = { showClickerSheet = true },
        onOpenSettings = { showSettingsSheet = true },
      )
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .background(palette.stage),
    ) {
      val activeId = state.activeAccountId
      if (activeId != null && state.runningAccountIds.contains(activeId)) {
        GameWebViewStage(
          viewModel = viewModel,
          activeAccountId = activeId,
          runningAccountIds = state.runningAccountIds,
          reloadNonce = state.reloadNonce,
          isPickingPoints = state.isPickingPoints,
          points = state.currentPreset.points,
          onAddPoint = { rx, ry -> viewModel.addClickPoint(rx, ry) },
          onUndoPoint = { viewModel.undoLastClickPoint() },
          onDonePicking = {
            viewModel.setPickingPoints(false)
            showClickerSheet = true
          },
        )
      } else if (state.isInitialized) {
        EmptyStageCard(
          accountCount = state.accounts.size,
          activeAccountName = state.activeAccount?.name,
          onStartFirst = {
            val target = state.activeAccountId ?: state.accounts.firstOrNull()?.id
            if (target != null) viewModel.startAccount(target) else showAddAccountDialog = true
          },
          onAddAccount = { showAddAccountDialog = true },
          onImportLogin = { showImportDialog = true },
        )
      }
    }
  }

  if (showAccountsSheet) {
    ModalBottomSheet(
      onDismissRequest = { showAccountsSheet = false },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = palette.stage,
      dragHandle = {
        BottomSheetDefaults.DragHandle(color = palette.border)
      },
    ) {
      AccountsSheetContent(
        state = state,
        clickerCountsFlow = viewModel.clickerCounts,
        loadStatesFlow = viewModel.accountLoadStates,
        onSelect = { id ->
          viewModel.selectAccount(id)
          showAccountsSheet = false
        },
        onStart = { id -> viewModel.startAccount(id) },
        onStop = { id -> viewModel.stopAccount(id) },
        onRename = { id, name, note -> viewModel.renameAccount(id, name, note) },
        onDelete = { id -> viewModel.deleteAccount(id) },
        onAdd = {
          showAccountsSheet = false
          showAddAccountDialog = true
        },
        onImport = {
          showAccountsSheet = false
          showImportDialog = true
        },
        onExportActive = {
          viewModel.exportActiveLoginToken { token ->
            copyToClipboard(context, token)
          }
        },
      )
    }
  }

  if (showClickerSheet) {
    ModalBottomSheet(
      onDismissRequest = { showClickerSheet = false },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = palette.stage,
      dragHandle = {
        BottomSheetDefaults.DragHandle(color = palette.border)
      },
    ) {
      ClickerSheetContent(
        state = state,
        clickerCountsFlow = viewModel.clickerCounts,
        timerStateFlow = viewModel.timerState,
        onToggle = { viewModel.toggleClickerForActive() },
        onStopAll = { viewModel.stopAllClickers() },
        onScheduleTimer = { h, m, s, durSec, autoLock ->
          viewModel.scheduleClickerTimer(h, m, s, durSec, autoLock)
        },
        onStartTimerNow = { viewModel.startTimerNow() },
        onCancelTimer = { viewModel.cancelTimer() },
        onSelectPreset = { viewModel.selectPreset(it) },
        onCreatePreset = { viewModel.createPreset(it) },
        onRenamePreset = { viewModel.renameCurrentPreset(it) },
        onDeletePreset = { viewModel.deleteCurrentPreset() },
        onUpdateParams = { i, j, o -> viewModel.updatePresetParams(i, j, o) },
        onToggleRipple = { viewModel.setShowRipple(it) },
        onBeginPick = {
          showClickerSheet = false
          viewModel.setPickingPoints(true)
        },
        onDeletePoint = { viewModel.deleteClickPoint(it) },
        onClearPoints = { viewModel.clearClickPoints() },
      )
    }
  }

  if (showSettingsSheet) {
    ModalBottomSheet(
      onDismissRequest = { showSettingsSheet = false },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = palette.stage,
      dragHandle = {
        BottomSheetDefaults.DragHandle(color = palette.border)
      },
    ) {
      SettingsSheetContent(
        state = state,
        onToggleDarkTheme = { viewModel.setDarkTheme(it) },
        onUpdateSettings = { next -> viewModel.updateSettings(next) },
      )
    }
  }

  if (showAddAccountDialog) {
    AddAccountDialog(
      defaultName = "账号 ${state.accounts.size + 1}",
      defaultUrl = state.settings.defaultUrl,
      onDismiss = { showAddAccountDialog = false },
      onConfirm = { name, note, url ->
        viewModel.addAccount(name, note, url)
        showAddAccountDialog = false
      },
    )
  }

  if (showImportDialog) {
    ImportLoginDialog(
      hasActiveAccount = state.activeAccount != null,
      activeAccountName = state.activeAccount?.name.orEmpty(),
      onPasteClipboard = { readFromClipboard(context) },
      onReadFileUri = { uri -> readTextFromUriAsync(context, uri) },
      onInspectToken = { raw -> viewModel.inspectLoginTokenAsync(raw) },
      onDismiss = { showImportDialog = false },
      onConfirm = { token, name, overwrite ->
        viewModel.importLoginToken(token, name, overwrite)
        showImportDialog = false
      },
    )
  }

  if (state.isScreenLocked) {
    BlackScreenLockOverlay(
      onlineCount = state.runningAccountIds.size,
      clickingCount = state.clickingAccountIds.size,
      timerStateFlow = viewModel.timerState,
      onUnlock = { viewModel.setScreenLocked(false) },
    )
  }
  }
}

@Composable
internal fun LiveStatusDot(
  active: Boolean,
  size: Dp = 7.dp,
) {
  val palette = BigHeroTheme.palette
  if (!active) {
    Box(
      modifier = Modifier
        .size(size)
        .clip(CircleShape)
        .background(palette.muted.copy(alpha = 0.5f)),
    )
    return
  }

  val infinite = rememberInfiniteTransition(label = "liveDot")
  val pulseScaleState = infinite.animateFloat(
    initialValue = 1f,
    targetValue = 2.1f,
    animationSpec = infiniteRepeatable(
      animation = tween(1800, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Restart,
    ),
    label = "pulseScale",
  )
  val pulseAlphaState = infinite.animateFloat(
    initialValue = 0.55f,
    targetValue = 0f,
    animationSpec = infiniteRepeatable(
      animation = tween(1800, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Restart,
    ),
    label = "pulseAlpha",
  )

  Box(
    contentAlignment = Alignment.Center,
    modifier = Modifier.size(size + 6.dp),
  ) {
    // Defer animation state reads to Draw phase via graphicsLayer -> 0 recompositions/frame
    Box(
      modifier = Modifier
        .size(size)
        .graphicsLayer {
          val s = pulseScaleState.value
          scaleX = s
          scaleY = s
          alpha = pulseAlphaState.value
        }
        .clip(CircleShape)
        .background(palette.greenDot),
    )
    Box(
      modifier = Modifier
        .size(size)
        .clip(CircleShape)
        .background(palette.greenDot),
    )
  }
}

@Composable
private fun TopShellBar(
  state: BigHeroUiState,
  isTimerActive: Boolean,
  onOpenAccounts: () -> Unit,
  onStartAll: () -> Unit,
  onLockScreen: () -> Unit,
  onReload: () -> Unit,
  onOpenClicker: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  val palette = BigHeroTheme.palette
  val activeAcc = state.activeAccount
  val isActiveRunning = activeAcc != null && state.runningAccountIds.contains(activeAcc.id) && !state.isScreenLocked
  val clickerHighlighted = state.clickingAccountIds.isNotEmpty() || isTimerActive
  val canStartMore = state.runningAccountIds.size < state.settings.maxConcurrent &&
    state.accounts.any { !state.runningAccountIds.contains(it.id) }

  Surface(
    color = palette.toolbar,
    tonalElevation = 0.dp,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.statusBarsPadding()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .height(54.dp)
          .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
      ) {
        // Brand emblem
        Image(
          painter = painterResource(id = R.drawable.ic_bighero_logo),
          contentDescription = "大大英雄",
          contentScale = ContentScale.Crop,
          modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(7.dp))
            .border(1.dp, palette.sealGold, RoundedCornerShape(7.dp)),
        )

        // Wide, readable account switcher pill
        Surface(
          onClick = onOpenAccounts,
          shape = RoundedCornerShape(10.dp),
          color = palette.card,
          border = BorderStroke(1.dp, palette.border),
          modifier = Modifier
            .weight(1f)
            .height(36.dp)
            .testTag("btn_accounts"),
        ) {
          Row(
            modifier = Modifier.padding(start = 7.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            LiveStatusDot(active = isActiveRunning, size = 6.dp)
            Text(
              text = activeAcc?.name ?: "未选择账号",
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.SemiBold,
              color = palette.ink,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            Surface(
              shape = RoundedCornerShape(6.dp),
              color = palette.subtle,
              border = BorderStroke(0.5.dp, palette.borderSubtle),
            ) {
              Text(
                text = "${state.runningAccountIds.size}/${state.settings.maxConcurrent}",
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = palette.secondary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
              )
            }
            Icon(
              imageVector = Icons.Rounded.KeyboardArrowDown,
              contentDescription = "切换账号",
              tint = palette.muted,
              modifier = Modifier.size(15.dp),
            )
          }
        }

        // Start-All icon button
        Surface(
          onClick = onStartAll,
          shape = RoundedCornerShape(9.dp),
          color = if (canStartMore) palette.accentSoft else palette.card,
          border = BorderStroke(1.dp, if (canStartMore) palette.accentBorder else palette.border),
          modifier = Modifier
            .width(36.dp)
            .height(36.dp)
            .testTag("btn_start_all"),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = Icons.Rounded.PlayArrow,
              contentDescription = "一键全启动",
              tint = if (canStartMore) palette.primary else palette.muted,
              modifier = Modifier.size(19.dp),
            )
          }
        }

        // Auto-Clicker icon button with live indicator dot (active when clicking or timer scheduled)
        Surface(
          onClick = onOpenClicker,
          shape = RoundedCornerShape(9.dp),
          color = if (clickerHighlighted) palette.greenSoft else palette.card,
          border = BorderStroke(
            1.dp,
            if (clickerHighlighted) palette.greenBorder else palette.border,
          ),
          modifier = Modifier
            .width(36.dp)
            .height(36.dp)
            .testTag("btn_clicker"),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = Icons.Rounded.GpsFixed,
              contentDescription = "连点器",
              tint = if (clickerHighlighted) palette.green else palette.primary,
              modifier = Modifier.size(18.dp),
            )
            if (clickerHighlighted && !state.isScreenLocked) {
              Box(
                modifier = Modifier
                  .align(Alignment.TopEnd)
                  .padding(3.dp),
              ) {
                LiveStatusDot(active = true, size = 4.5.dp)
              }
            }
          }
        }

        // Black-screen Power-Saving Sleep Lock button
        TopIconButton(
          icon = Icons.Rounded.Lock,
          contentDescription = "黑屏省电",
          onClick = onLockScreen,
          modifier = Modifier.testTag("btn_screen_lock"),
        )

        // Reload & Settings
        TopIconButton(
          icon = Icons.Rounded.Refresh,
          contentDescription = "刷新",
          onClick = onReload,
          modifier = Modifier.testTag("btn_reload"),
        )
        TopIconButton(
          icon = Icons.Rounded.Settings,
          contentDescription = "设置",
          onClick = onOpenSettings,
          modifier = Modifier.testTag("btn_settings"),
        )
      }
      HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)
    }
  }
}

@Composable
private fun TopIconButton(
  icon: ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val palette = BigHeroTheme.palette
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(9.dp),
    color = palette.card,
    border = BorderStroke(1.dp, palette.border),
    modifier = modifier
      .width(36.dp)
      .height(36.dp),
  ) {
    Box(contentAlignment = Alignment.Center) {
      Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = palette.secondary,
        modifier = Modifier.size(17.dp),
      )
    }
  }
}

@Composable
private fun GameWebViewStage(
  viewModel: BigHeroViewModel,
  activeAccountId: String,
  runningAccountIds: Set<String>,
  reloadNonce: Int,
  isPickingPoints: Boolean,
  points: List<ClickPoint>,
  onAddPoint: (Float, Float) -> Unit,
  onUndoPoint: () -> Unit,
  onDonePicking: () -> Unit,
) {
  var stageSize by remember { mutableStateOf(IntSize.Zero) }
  val density = LocalDensity.current
  val isRemoteActive = viewModel.runtime.isRemoteRunning(activeAccountId)

  Box(
    modifier = Modifier
      .fillMaxSize()
      .onSizeChanged {
        stageSize = it
        viewModel.runtime.updateStageSize(it.width, it.height)
      },
  ) {
    // Local Main-Process WebView host (Slot 0, or all accounts on API < 30 / single-process mode)
    AndroidView(
      modifier = Modifier.fillMaxSize(),
      factory = { ctx ->
        object : FrameLayout(ctx) {
          var passThroughTouches: Boolean = false
          override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
            if (passThroughTouches) return false
            return super.dispatchTouchEvent(ev)
          }
        }.apply {
          layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
          )
        }
      },
      update = { container ->
        container.passThroughTouches = isRemoteActive
        // Read runningAccountIds & reloadNonce so Compose immediately attaches recreated WebViews on hard reload
        runningAccountIds.size
        reloadNonce.hashCode()
        val runningViews = viewModel.runtime.localRunningViews()
        val activeWv = if (isRemoteActive) null else runningViews[activeAccountId]

        // Remove only WebViews that were stopped (keep all running accounts attached so background accounts never freeze)
        for (i in container.childCount - 1 downTo 0) {
          val child = container.getChildAt(i)
          if (runningViews.values.none { it === child }) {
            container.removeViewAt(i)
          }
        }

        for ((id, wv) in runningViews) {
          if (wv.parent !== container) {
            (wv.parent as? ViewGroup)?.removeView(wv)
            container.addView(
              wv,
              FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
              ),
            )
          }
          val isActive = (!isRemoteActive && id == activeAccountId)
          val targetAlpha = if (isActive) 1f else 0f
          if (wv.alpha != targetAlpha) wv.alpha = targetAlpha
          if (wv.isFocusable != isActive) wv.isFocusable = isActive
          if (wv.isFocusableInTouchMode != isActive) wv.isFocusableInTouchMode = isActive
        }
        if (activeWv != null && (container.childCount == 0 || container.getChildAt(container.childCount - 1) !== activeWv)) {
          activeWv.bringToFront()
        }
      },
    )

    // Remote Slot Process SurfaceView host (Slots 1..3 on Android 11+ via SurfaceControlViewHost)
    if (isRemoteActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      RemoteSlotSurfaceStage(
        runtime = viewModel.runtime,
        accountId = activeAccountId,
        reloadNonce = reloadNonce,
      )
    }

    // Isolated composable for click ripples so animation frames never recompose GameWebViewStage / AndroidView
    ClickRippleOverlay(
      rippleFlow = viewModel.runtime.lastRipple,
      stageSize = stageSize,
    )

    if (isPickingPoints) {
      BackHandler(enabled = true) {
        onDonePicking()
      }
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(Color(0x42101514))
          .border(2.dp, Color(0xFF5DC0AE))
          .pointerInput(stageSize) {
            detectTapGestures { offset ->
              if (stageSize.width > 0 && stageSize.height > 0) {
                onAddPoint(offset.x / stageSize.width, offset.y / stageSize.height)
              }
            }
          },
      ) {
        // Draw picked numbered markers with outer halo for high visibility over any game scene
        val markerHalfPx = with(density) { 17.dp.toPx() }
        points.forEachIndexed { idx, pt ->
          if (stageSize.width > 0 && stageSize.height > 0) {
            val px = (pt.rx * stageSize.width - markerHalfPx).roundToInt()
            val py = (pt.ry * stageSize.height - markerHalfPx).roundToInt()
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier
                .offset { IntOffset(px, py) }
                .size(34.dp)
                .clip(CircleShape)
                .background(Color(0x405DC0AE)),
            ) {
              Surface(
                shape = CircleShape,
                color = CeladonColors.LightPrimary,
                border = BorderStroke(2.dp, Color.White),
                shadowElevation = 4.dp,
                modifier = Modifier.size(26.dp),
              ) {
                Box(contentAlignment = Alignment.Center) {
                  Text(
                    text = "${idx + 1}",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                  )
                }
              }
            }
          }
        }

        // Floating pick-mode control bar
        Surface(
          shape = RoundedCornerShape(999.dp),
          color = Color(0xF2121817),
          border = BorderStroke(1.dp, Color(0x885DC0AE)),
          shadowElevation = 8.dp,
          modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        ) {
          Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Box(
              modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(Color(0xFF5DC0AE)),
            )
            Text(
              text = "点击画面选点 · 已选 ${points.size}",
              color = Color(0xFFEAECE6),
              fontSize = 12.5.sp,
              fontWeight = FontWeight.Medium,
            )
            if (points.isNotEmpty()) {
              Surface(
                onClick = onUndoPoint,
                shape = RoundedCornerShape(999.dp),
                color = Color(0x265DC0AE),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                  Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = "撤销",
                    tint = Color(0xFF5DC0AE),
                    modifier = Modifier.size(14.dp),
                  )
                  Text(
                    text = "撤销",
                    color = Color(0xFF5DC0AE),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                  )
                }
              }
            }
            Surface(
              onClick = onDonePicking,
              shape = RoundedCornerShape(999.dp),
              color = Color(0xFF5DC0AE),
            ) {
              Text(
                text = "完成",
                color = Color(0xFF0E1B18),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun EmptyStageCard(
  accountCount: Int,
  activeAccountName: String?,
  onStartFirst: () -> Unit,
  onAddAccount: () -> Unit,
  onImportLogin: () -> Unit,
) {
  val palette = BigHeroTheme.palette

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(
        Brush.radialGradient(
          colors = listOf(
            palette.primary.copy(alpha = if (palette.isDark) 0.11f else 0.08f),
            Color.Transparent,
          ),
          radius = 780f,
        ),
      )
      .verticalScroll(rememberScrollState())
      .navigationBarsPadding()
      .padding(horizontal = 20.dp, vertical = 24.dp),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      shape = RoundedCornerShape(20.dp),
      color = palette.card,
      border = BorderStroke(1.dp, palette.border),
      shadowElevation = if (palette.isDark) 0.dp else 3.dp,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(
        modifier = Modifier.padding(horizontal = 22.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        // Brand emblem with subtle celadon halo
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .size(76.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(palette.accentSoft)
            .border(1.dp, palette.accentBorder, RoundedCornerShape(20.dp)),
        ) {
          Image(
            painter = painterResource(id = R.drawable.ic_bighero_logo),
            contentDescription = "大大英雄",
            contentScale = ContentScale.Crop,
            modifier = Modifier
              .size(62.dp)
              .clip(RoundedCornerShape(15.dp))
              .border(1.5.dp, palette.sealGold, RoundedCornerShape(15.dp)),
          )
        }

        Spacer(Modifier.height(16.dp))

        Text(
          text = "大大英雄",
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          color = palette.ink,
          letterSpacing = (-0.3).sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
          text = "多开挂机游戏助手",
          style = MaterialTheme.typography.bodyMedium,
          color = palette.secondary,
        )

        Spacer(Modifier.height(18.dp))

        // 3 scannable feature pills
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FeatureMiniPill(
            icon = Icons.Rounded.Layers,
            label = "多开隔离",
            modifier = Modifier.weight(1f),
          )
          FeatureMiniPill(
            icon = Icons.Rounded.GpsFixed,
            label = "自动连点",
            modifier = Modifier.weight(1f),
          )
          FeatureMiniPill(
            icon = Icons.Rounded.QrCode2,
            label = "电脑端同步",
            modifier = Modifier.weight(1f),
          )
        }

        Spacer(Modifier.height(22.dp))

        Button(
          onClick = onStartFirst,
          modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
          shape = RoundedCornerShape(12.dp),
          colors = ButtonDefaults.buttonColors(
            containerColor = palette.primary,
            contentColor = palette.onPrimary,
          ),
        ) {
          Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
          Spacer(Modifier.width(6.dp))
          Text(
            text = if (activeAccountName != null) "启动「$activeAccountName」" else "立即启动游戏",
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        Spacer(Modifier.height(10.dp))

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          OutlinedButton(
            onClick = onAddAccount,
            modifier = Modifier
              .weight(1f)
              .height(44.dp),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, palette.border),
            contentPadding = PaddingValues(horizontal = 10.dp),
          ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(5.dp))
            Text("新建账号", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.ink)
          }
          OutlinedButton(
            onClick = onImportLogin,
            modifier = Modifier
              .weight(1f)
              .height(44.dp),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, palette.border),
            contentPadding = PaddingValues(horizontal = 10.dp),
          ) {
            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(5.dp))
            Text("导入登录码", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.ink)
          }
        }

        if (accountCount > 0) {
          Spacer(Modifier.height(14.dp))
          Text(
            text = "已保存 $accountCount 个账号 · 点击顶部账号栏可随时切换",
            fontSize = 11.5.sp,
            color = palette.muted,
            textAlign = TextAlign.Center,
          )
        }
      }
    }
  }
}

@Composable
private fun FeatureMiniPill(
  icon: ImageVector,
  label: String,
  modifier: Modifier = Modifier,
) {
  val palette = BigHeroTheme.palette
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = palette.subtle,
    border = BorderStroke(1.dp, palette.borderSubtle),
    modifier = modifier,
  ) {
    Column(
      modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = palette.primary,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = label,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = palette.secondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun RemoteSlotSurfaceStage(
  runtime: AccountRuntimeRouter,
  accountId: String,
  reloadNonce: Int,
) {
  val latestAccountId by rememberUpdatedState(accountId)
  var surfaceViewRef by remember { mutableStateOf<SurfaceView?>(null) }
  var surfaceReady by remember { mutableStateOf(false) }
  var surfaceWidth by remember { mutableIntStateOf(0) }
  var surfaceHeight by remember { mutableIntStateOf(0) }

  DisposableEffect(Unit) {
    onDispose {
      runtime.detachRemoteSurface()
    }
  }

  LaunchedEffect(accountId, reloadNonce, surfaceReady, surfaceWidth, surfaceHeight) {
    val sv = surfaceViewRef ?: return@LaunchedEffect
    if (!surfaceReady || surfaceWidth <= 0 || surfaceHeight <= 0) return@LaunchedEffect
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@LaunchedEffect
    @Suppress("DEPRECATION")
    val hostToken = sv.hostToken ?: return@LaunchedEffect
    val displayId = sv.display?.displayId ?: Display.DEFAULT_DISPLAY
    val pkg = runtime.attachRemoteSurface(
      accountId = accountId,
      hostToken = hostToken,
      displayId = displayId,
      width = surfaceWidth,
      height = surfaceHeight,
    )
    if (pkg != null) {
      sv.setChildSurfacePackage(pkg)
    }
  }

  AndroidView(
    modifier = Modifier.fillMaxSize(),
    factory = { ctx ->
      SurfaceView(ctx).apply {
        isFocusable = true
        isFocusableInTouchMode = true
        layoutParams = ViewGroup.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.MATCH_PARENT,
        )
        holder.addCallback(
          object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
              surfaceReady = true
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
              surfaceWidth = width
              surfaceHeight = height
              surfaceReady = true
              runtime.resizeRemoteSurface(latestAccountId, width, height)
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
              surfaceReady = false
              runtime.detachRemoteSurface(latestAccountId)
            }
          },
        )
        surfaceViewRef = this
      }
    },
    update = { sv ->
      surfaceViewRef = sv
    },
  )
}

@Composable
private fun ClickRippleOverlay(
  rippleFlow: StateFlow<RippleEvent?>,
  stageSize: IntSize,
) {
  val lastRipple by rippleFlow.collectAsStateWithLifecycle()
  val rp = lastRipple ?: return
  if (stageSize.width <= 0 || stageSize.height <= 0) return

  val density = LocalDensity.current
  val progress = remember(rp.id) { Animatable(0f) }
  LaunchedEffect(rp.id) {
    progress.animateTo(1f, animationSpec = tween(durationMillis = 320))
  }
  val halfPx = with(density) { 15.dp.toPx() }
  val px = (rp.rx * stageSize.width - halfPx).roundToInt()
  val py = (rp.ry * stageSize.height - halfPx).roundToInt()

  Box(
    modifier = Modifier
      .offset { IntOffset(px, py) }
      .size(30.dp)
      .graphicsLayer {
        val p = progress.value
        val s = 0.55f + p * 1.15f
        scaleX = s
        scaleY = s
        alpha = (1f - p).coerceIn(0f, 1f)
      }
      .clip(CircleShape)
      .background(Color(0x385DC0AE))
      .border(2.dp, Color(0xCC5DC0AE), CircleShape),
  )
}

private fun copyToClipboard(context: Context, text: String) {
  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
  val clip = ClipData.newPlainText("BHLOGIN1", text)
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    clip.description.extras = PersistableBundle().apply {
      putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
    }
  }
  cm.setPrimaryClip(clip)
}

private fun readFromClipboard(context: Context): String {
  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
  val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
  return if (text.length > SecurityUtils.MAX_RAW_TOKEN_CHARS) "" else text
}

private suspend fun readTextFromUriAsync(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
  runCatching {
    context.contentResolver.openInputStream(uri)?.use { stream ->
      val maxBytes = SecurityUtils.MAX_RAW_TOKEN_CHARS
      val buf = ByteArray(8 * 1024)
      val out = java.io.ByteArrayOutputStream()
      var total = 0
      while (true) {
        val n = stream.read(buf)
        if (n <= 0) break
        total += n
        if (total > maxBytes) return@use ""
        out.write(buf, 0, n)
      }
      out.toString(Charsets.UTF_8.name())
    }.orEmpty()
  }.getOrDefault("")
}
