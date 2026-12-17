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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import androidx.compose.ui.window.DialogWindowProvider
import com.bighero.android.BigHeroUiState
import com.bighero.android.BigHeroViewModel
import com.bighero.android.R
import com.bighero.android.data.SecurityUtils
import com.bighero.android.model.AccountLoadState
import com.bighero.android.model.ClickPoint
import com.bighero.android.ui.theme.BigHeroTheme
import com.bighero.android.ui.theme.CeladonColors
import com.bighero.android.web.AccountRuntimeRouter
import com.bighero.android.web.RippleEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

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
  var toolbarPinned by remember { mutableStateOf(false) }
  val toolbarPositionState = remember { GameToolbarPositionState() }

  val gameId = state.activeAccountId?.takeIf { it in state.runningAccountIds }
  val isFullscreenGame = state.settings.fullscreenMode && (gameId != null || !state.isInitialized)
  LaunchedEffect(isFullscreenGame) {
    if (!isFullscreenGame) toolbarPinned = false
  }
  if (isFullscreenGame) ImmersiveGameEffect((context as? Activity)?.window)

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
        // 这条提示没有操作按钮，允许点击穿过提示到达游戏底栏。
        Box(
          Modifier
            .shadow(6.dp, CircleShape)
            .background(if (palette.isDark) Color(0xF2222D2A) else Color(0xF2182422), CircleShape)
            .border(1.dp, palette.accentBorder, CircleShape),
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
      if (!isFullscreenGame && !state.isPickingPoints && !state.isScreenLocked) {
        TopShellBar(
          state = state,
          onOpenAccounts = { showAccountsSheet = true },
          onStartAll = { viewModel.startAllAccounts() },
          onLockScreen = { viewModel.setScreenLocked(true) },
          onReload = { viewModel.reloadActiveAccount() },
          onOpenClicker = { showClickerSheet = true },
          onOpenSettings = { showSettingsSheet = true },
        )
      }
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        // 全屏模式下游戏、选点和连点始终共用完整窗口，工具栏与系统栏只覆盖画面。
        .padding(if (isFullscreenGame) PaddingValues(0.dp) else innerPadding)
        .background(palette.stage),
    ) {
      if (gameId != null) {
        GameWebViewStage(
          viewModel = viewModel,
          activeAccountId = gameId,
          activeAccountName = state.activeAccount?.name,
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
        if (isFullscreenGame && !state.isPickingPoints && !state.isScreenLocked) {
          GameToolbar(
            gameId = gameId,
            clicking = gameId in state.clickingAccountIds,
            pinned = toolbarPinned,
            onPinnedChange = { toolbarPinned = it },
            positionState = toolbarPositionState,
          ) { collapse, onTogglePin ->
            TopShellBar(
              state = state,
              floating = true,
              pinned = toolbarPinned,
              onTogglePin = onTogglePin,
              onOpenAccounts = {
                collapse()
                showAccountsSheet = true
              },
              onStartAll = {
                collapse()
                viewModel.startAllAccounts()
              },
              onLockScreen = {
                collapse()
                viewModel.setScreenLocked(true)
              },
              onReload = {
                collapse()
                viewModel.reloadActiveAccount()
              },
              onOpenClicker = {
                collapse()
                showClickerSheet = true
              },
              onOpenSettings = {
                collapse()
                showSettingsSheet = true
              },
            )
          }
        }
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
      } else {
        EnteringGameOverlay(accountName = null, onRevealPage = null)
      }
    }
  }

  if (showAccountsSheet) {
    AppBottomSheet(isFullscreenGame, onDismissRequest = { showAccountsSheet = false }) {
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
    AppBottomSheet(isFullscreenGame, onDismissRequest = { showClickerSheet = false }) {
      ClickerSheetContent(
        state = state,
        clickerCountsFlow = viewModel.clickerCounts,
        clickerRatesFlow = viewModel.clickerRates,
        onToggle = { if (viewModel.toggleClickerForActive()) showClickerSheet = false },
        onStopAll = { viewModel.stopAllClickers() },
        onSelectPreset = { viewModel.selectPreset(it) },
        onCreatePreset = { viewModel.createPreset(it) },
        onRenamePreset = { viewModel.renameCurrentPreset(it) },
        onDeletePreset = { viewModel.deleteCurrentPreset() },
        onUpdateParams = viewModel::updatePresetParams,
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
    AppBottomSheet(isFullscreenGame, onDismissRequest = { showSettingsSheet = false }) {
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
      onUnlock = { viewModel.setScreenLocked(false) },
    )
  }
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AppBottomSheet(
  fullscreen: Boolean,
  onDismissRequest: () -> Unit,
  content: @Composable ColumnScope.() -> Unit,
) {
  val palette = BigHeroTheme.palette
  // 固定外侧顶部边距，避免弹层偏移改变内部留白，反复改变高度和展开位置。
  val safeBounds = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
  ModalBottomSheet(
    onDismissRequest = onDismissRequest,
    modifier = Modifier.windowInsetsPadding(safeBounds.only(WindowInsetsSides.Top)),
    contentWindowInsets = { safeBounds.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom) },
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = palette.stage,
    dragHandle = { BottomSheetDefaults.DragHandle(color = palette.border) },
  ) {
    // 弹层有独立窗口，打开面板时也保持全屏，避免系统栏遮住货币和底部菜单。
    if (fullscreen) ImmersiveGameEffect((LocalView.current.parent as? DialogWindowProvider)?.window)
    content()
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
  floating: Boolean = false,
  pinned: Boolean = false,
  onTogglePin: (() -> Unit)? = null,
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
  val clickerHighlighted = state.clickingAccountIds.isNotEmpty()
  val canStartMore = state.runningAccountIds.size < state.settings.maxConcurrent &&
    state.accounts.any { !state.runningAccountIds.contains(it.id) }

  if (floating) {
    // 全屏悬浮工具栏：通透墨玉半透明条，与游戏画面及侧边把手自然融合，避免白底生硬感。
    val hudShape = RoundedCornerShape(15.dp)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(46.dp)
        .clip(hudShape)
        .background(
          Brush.verticalGradient(
            listOf(Color(0xDE162624), Color(0xE8101C1B)),
          ),
        )
        .border(
          1.dp,
          Brush.verticalGradient(listOf(Color(0x528FD6C7), Color(0x265DC0AE))),
          hudShape,
        )
        .padding(horizontal = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      if (onTogglePin != null) {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (pinned) Color(0x335DC0AE) else Color.Transparent)
            .testTag("game_toolbar_pin")
            .semantics {
              role = Role.Button
              contentDescription = if (pinned) "取消置顶工具栏" else "置顶工具栏"
              stateDescription = if (pinned) "已置顶" else "未置顶"
            }
            .clickable(role = Role.Button, onClick = onTogglePin),
        ) {
          Icon(
            imageVector = if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
            contentDescription = null,
            tint = if (pinned) Color(0xFF74F6B2) else Color(0xFFD5E3DF),
            modifier = Modifier.size(18.dp),
          )
        }
        Box(
          modifier = Modifier
            .padding(horizontal = 2.dp)
            .width(1.dp)
            .height(18.dp)
            .background(Color(0x2ED8E6E2)),
        )
      }

      Row(
        modifier = Modifier
          .weight(1f)
          .height(34.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(Color(0x1CFFFFFF))
          .border(0.5.dp, Color(0x1FFFFFFF), RoundedCornerShape(10.dp))
          .clickable(onClick = onOpenAccounts)
          .padding(start = 8.dp, end = 5.dp)
          .testTag("btn_accounts"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
      ) {
        LiveStatusDot(active = isActiveRunning, size = 6.dp)
        Text(
          text = activeAcc?.name ?: "未选择账号",
          style = MaterialTheme.typography.labelLarge,
          fontWeight = FontWeight.Medium,
          color = Color(0xFFF1F7F5),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Text(
          text = "${state.runningAccountIds.size}/${state.settings.maxConcurrent}",
          fontFamily = FontFamily.Monospace,
          fontSize = 10.5.sp,
          fontWeight = FontWeight.Medium,
          color = Color(0xB8C5D8D3),
        )
        Icon(
          imageVector = Icons.Rounded.KeyboardArrowDown,
          contentDescription = "切换账号",
          tint = Color(0xB8C5D8D3),
          modifier = Modifier.size(15.dp),
        )
      }

      FloatingHudIconButton(
        icon = Icons.Rounded.PlayArrow,
        contentDescription = "一键全启动",
        tint = if (canStartMore) Color(0xFF74F6B2) else Color(0x99C5D8D3),
        highlighted = canStartMore,
        iconSize = 19.dp,
        onClick = onStartAll,
        modifier = Modifier.testTag("btn_start_all"),
      )

      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
          .size(34.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(if (clickerHighlighted) Color(0x333FC48B) else Color.Transparent)
          .clickable(onClick = onOpenClicker)
          .testTag("btn_clicker"),
      ) {
        Icon(
          imageVector = Icons.Rounded.GpsFixed,
          contentDescription = "连点器",
          tint = if (clickerHighlighted) Color(0xFF74F6B2) else Color(0xFFE6F1EE),
          modifier = Modifier.size(18.dp),
        )
        if (state.clickingAccountIds.isNotEmpty() && !state.isScreenLocked) {
          Box(
            modifier = Modifier
              .align(Alignment.TopEnd)
              .padding(4.dp),
          ) {
            LiveStatusDot(active = true, size = 4.5.dp)
          }
        }
      }

      FloatingHudIconButton(
        icon = Icons.Rounded.Lock,
        contentDescription = "黑屏省电",
        onClick = onLockScreen,
        modifier = Modifier.testTag("btn_screen_lock"),
      )
      FloatingHudIconButton(
        icon = Icons.Rounded.Refresh,
        contentDescription = "刷新",
        onClick = onReload,
        modifier = Modifier.testTag("btn_reload"),
      )
      FloatingHudIconButton(
        icon = Icons.Rounded.Settings,
        contentDescription = "设置",
        onClick = onOpenSettings,
        modifier = Modifier.testTag("btn_settings"),
      )
    }
    return
  }

  Surface(
    color = palette.toolbar,
    tonalElevation = 0.dp,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = if (state.settings.fullscreenMode && isActiveRunning) Modifier else Modifier.windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
      ),
    ) {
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

        // Auto-Clicker icon button with live indicator dot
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
            if (state.clickingAccountIds.isNotEmpty() && !state.isScreenLocked) {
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
private fun FloatingHudIconButton(
  icon: ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  tint: Color = Color(0xFFE6F1EE),
  highlighted: Boolean = false,
  iconSize: Dp = 17.dp,
) {
  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier
      .size(34.dp)
      .clip(RoundedCornerShape(10.dp))
      .background(if (highlighted) Color(0x245DC0AE) else Color.Transparent)
      .clickable(onClick = onClick),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = tint,
      modifier = Modifier.size(iconSize),
    )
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
  activeAccountName: String?,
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
  val loadStates by viewModel.accountLoadStates.collectAsStateWithLifecycle()
  val currentLoadState = loadStates[activeAccountId]
  var dismissedLoading by remember(activeAccountId, reloadNonce) { mutableStateOf(false) }
  LaunchedEffect(currentLoadState) {
    if (currentLoadState == AccountLoadState.LOADING ||
      currentLoadState == AccountLoadState.READY ||
      currentLoadState == AccountLoadState.LOGIN
    ) {
      dismissedLoading = false
    }
  }
  val isOverlaySuppressed = currentLoadState == AccountLoadState.READY || currentLoadState == AccountLoadState.LOGIN
  val showEnteringOverlay = !isOverlaySuppressed && !dismissedLoading
  BackHandler(enabled = dismissedLoading && !isOverlaySuppressed) {
    dismissedLoading = false
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .testTag("game_stage")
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

    AnimatedVisibility(
      visible = showEnteringOverlay,
      enter = EnterTransition.None,
      exit = fadeOut(tween(160)),
    ) {
      EnteringGameOverlay(
        accountName = activeAccountName,
        loadState = currentLoadState,
        onRetry = viewModel::reloadActiveAccount,
        onRevealPage = { dismissedLoading = true },
      )
    }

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
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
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
private fun EnteringGameOverlay(
  accountName: String?,
  onRevealPage: (() -> Unit)?,
  loadState: AccountLoadState? = null,
  onRetry: (() -> Unit)? = null,
) {
  val retry = loadState == AccountLoadState.DELAYED || loadState == AccountLoadState.ERROR
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(
        Brush.verticalGradient(
          colors = listOf(Color(0xFF101C1B), Color(0xFF142C28), Color(0xFF0A1514)),
        ),
      )
      .pointerInput(Unit) { detectTapGestures { /* 拦截底层未就绪网页的误触 */ } }
      .testTag("entering_game_overlay"),
  ) {
    LoadingLandscape(Modifier.matchParentSize())
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(14.dp),
      modifier = Modifier
        .align(Alignment.Center)
        .padding(horizontal = 28.dp),
    ) {
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
          .size(86.dp)
          .background(Color(0x115DC0AE), CircleShape)
          .border(1.dp, Color(0x475DC0AE), CircleShape),
      ) {
        Image(
          painter = painterResource(id = R.drawable.ic_bighero_logo),
          contentDescription = null,
          contentScale = ContentScale.Crop,
          modifier = Modifier
            .size(70.dp)
            .clip(CircleShape)
            .border(1.dp, Color(0xBBD7BB80), CircleShape),
        )
      }
      Text(
        text = when (loadState) {
          AccountLoadState.ERROR -> "游戏加载失败"
          AccountLoadState.ENTERING -> "正在进入游戏"
          AccountLoadState.DELAYED -> "仍在加载游戏资源"
          else -> "正在启动游戏"
        },
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        color = Color(0xFFF0F6F4),
      )
      if (!accountName.isNullOrBlank()) {
        Text(
          text = accountName,
          fontSize = 12.5.sp,
          color = Color(0xFFB5CFC8),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (loadState != AccountLoadState.ERROR) LoadingDots()
    }

    if (onRevealPage != null && retry) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .navigationBarsPadding()
          .padding(bottom = 92.dp),
      ) {
        Surface(
          onClick = onRevealPage,
          shape = CircleShape,
          color = Color(0x10FFFFFF),
          border = BorderStroke(1.dp, Color(0x33FFFFFF)),
          modifier = Modifier.testTag("show_login"),
        ) {
          Text(
            text = "查看登录页",
            fontSize = 13.sp,
            color = Color(0xFFDCE8E4),
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
          )
        }
        if (onRetry != null) {
          Button(
            onClick = onRetry,
            colors = ButtonDefaults.buttonColors(CeladonColors.DarkPrimary, CeladonColors.DarkOnPrimary),
            modifier = Modifier.testTag("retry_loading"),
          ) { Text("重新加载") }
        }
      }
    }
  }
}

@Composable
private fun LoadingLandscape(modifier: Modifier) {
  Canvas(modifier) {
    val w = size.width
    val h = size.height
    val moon = Offset(w * 0.74f, h * 0.68f)
    val radius = minOf(w, h) * 0.084f
    drawCircle(Brush.radialGradient(listOf(Color(0x33F5DDAB), Color.Transparent), moon, radius * 3), radius * 3, moon)
    drawCircle(Color(0xB8E8D8B1), radius, moon)
    // 远山与近山共用屏幕相对坐标，给下方登录和重试按钮保留深色背景。
    drawPath(Path().apply {
      moveTo(0f, h * 0.62f)
      cubicTo(w * 0.16f, h * 0.64f, w * 0.25f, h * 0.76f, w * 0.45f, h * 0.72f)
      cubicTo(w * 0.62f, h * 0.68f, w * 0.69f, h * 0.74f, w, h * 0.63f)
      lineTo(w, h)
      lineTo(0f, h)
      close()
    }, Color(0xFF25443D))
    drawPath(Path().apply {
      moveTo(0f, h * 0.75f)
      cubicTo(w * 0.23f, h * 0.62f, w * 0.38f, h * 0.8f, w * 0.64f, h * 0.76f)
      cubicTo(w * 0.77f, h * 0.74f, w * 0.84f, h * 0.67f, w, h * 0.7f)
      lineTo(w, h)
      lineTo(0f, h)
      close()
    }, Brush.verticalGradient(listOf(Color(0xFF18322F), Color(0xFF0A1514)), h * 0.7f, h * 0.9f))
  }
}

// 游戏初始化时只更新三个小圆点，避免持续刷新整屏加载动画。
@Composable
private fun LoadingDots() {
  var current by remember { mutableIntStateOf(0) }
  LaunchedEffect(Unit) {
    while (true) {
      delay(380)
      current = (current + 1) % 3
    }
  }
  Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
    repeat(3) { index ->
      val color = if (index == current) CeladonColors.DarkPrimary else Color(0x505DC0AE)
      Box(Modifier.size(6.dp).background(color, CircleShape))
    }
  }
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
