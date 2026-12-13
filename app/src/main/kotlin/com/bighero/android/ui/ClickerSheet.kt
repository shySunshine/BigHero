package com.bighero.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bighero.android.BigHeroUiState
import com.bighero.android.timer.ServerClockSync
import com.bighero.android.timer.TimerPhase
import com.bighero.android.timer.TimerScheduler
import com.bighero.android.timer.TimerState
import com.bighero.android.ui.theme.BigHeroTheme
import java.time.format.DateTimeFormatter

private enum class PresetEditMode { Create, Rename }

private val CLOCK_24H_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

@Composable
internal fun ClickerSheetContent(
  state: BigHeroUiState,
  clickerCountsFlow: StateFlow<Map<String, Long>>,
  timerStateFlow: StateFlow<TimerState>,
  onToggle: () -> Unit,
  onStopAll: () -> Unit,
  onScheduleTimer: (hour: Int, minute: Int, second: Int, durationSeconds: Long, autoLockScreen: Boolean) -> Unit,
  onStartTimerNow: () -> Unit,
  onCancelTimer: () -> Unit,
  onSelectPreset: (String) -> Unit,
  onCreatePreset: (String) -> Unit,
  onRenamePreset: (String) -> Unit,
  onDeletePreset: () -> Unit,
  onUpdateParams: (Long, Int, Int) -> Unit,
  onToggleRipple: (Boolean) -> Unit,
  onBeginPick: () -> Unit,
  onDeletePoint: (String) -> Unit,
  onClearPoints: () -> Unit,
) {
  val palette = BigHeroTheme.palette
  val clickerCounts by clickerCountsFlow.collectAsStateWithLifecycle()
  val timerState by timerStateFlow.collectAsStateWithLifecycle()
  val activeAcc = state.activeAccount
  val isAccRunning = activeAcc != null && state.runningAccountIds.contains(activeAcc.id)
  val isRunning = activeAcc != null && state.clickingAccountIds.contains(activeAcc.id)
  val clickCount = activeAcc?.let { clickerCounts[it.id] } ?: 0L
  val preset = state.currentPreset

  var showTimerDialog by remember { mutableStateOf(false) }
  val isClockSynced by ServerClockSync.isSynced.collectAsStateWithLifecycle()
  var currentClockText by remember { mutableStateOf(ServerClockSync.nowLocalDateTime().format(CLOCK_24H_FMT)) }
  LaunchedEffect(Unit) {
    // Trigger quiet background calibration when opening Clicker sheet (throttled to 5 min)
    ServerClockSync.syncIfNeeded(state.activeAccount?.url ?: state.settings.defaultUrl)
  }
  LaunchedEffect(Unit) {
    // Wake up right after each whole-second boundary (+8ms) to eliminate 0-999ms visual lag
    while (true) {
      currentClockText = ServerClockSync.nowLocalDateTime().format(CLOCK_24H_FMT)
      delay(ServerClockSync.msUntilNextSecond())
    }
  }

  var intervalText by remember(preset.id) { mutableStateOf(preset.intervalMs.toString()) }
  var jitterText by remember(preset.id) { mutableStateOf(preset.jitterPct.toString()) }
  var offsetText by remember(preset.id) { mutableStateOf(preset.offsetPx.toString()) }

  val latestInterval by rememberUpdatedState(intervalText)
  val latestJitter by rememberUpdatedState(jitterText)
  val latestOffset by rememberUpdatedState(offsetText)
  val latestPreset by rememberUpdatedState(preset)

  fun commitParamsNow(ivStr: String, jtStr: String, ofStr: String, fallback: com.bighero.android.model.ClickerPreset) {
    val iv = ivStr.toLongOrNull() ?: fallback.intervalMs
    val jt = if (jtStr.isEmpty()) 0 else (jtStr.toIntOrNull() ?: fallback.jitterPct)
    val of = if (ofStr.isEmpty()) 0 else (ofStr.toIntOrNull() ?: fallback.offsetPx)
    if (iv != fallback.intervalMs || jt != fallback.jitterPct || of != fallback.offsetPx) {
      onUpdateParams(iv, jt, of)
    }
  }

  // Debounce disk persistence while typing without fighting cursor or overwriting mid-input digits,
  // and flush immediately if sheet is dismissed early.
  LaunchedEffect(preset.id, intervalText, jitterText, offsetText) {
    delay(350L)
    commitParamsNow(intervalText, jitterText, offsetText, latestPreset)
  }
  DisposableEffect(preset.id) {
    onDispose {
      commitParamsNow(latestInterval, latestJitter, latestOffset, latestPreset)
    }
  }

  var presetEditMode by remember { mutableStateOf<PresetEditMode?>(null) }
  var presetDraftName by remember { mutableStateOf("") }
  val presetFocusRequester = remember { FocusRequester() }

  LaunchedEffect(presetEditMode) {
    if (presetEditMode != null) {
      presetFocusRequester.requestFocus()
    }
  }

  fun submitPresetEdit() {
    val clean = presetDraftName.trim()
    if (clean.isEmpty()) return
    when (presetEditMode) {
      PresetEditMode.Create -> onCreatePreset(clean)
      PresetEditMode.Rename -> onRenamePreset(clean)
      null -> Unit
    }
    presetEditMode = null
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .imePadding()
      .navigationBarsPadding()
      .padding(horizontal = 16.dp, vertical = 4.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // 0. Live 24-hour clock banner at the very top of Auto-Clicker (HH:mm:ss)
    Surface(
      shape = RoundedCornerShape(12.dp),
      color = palette.subtle,
      border = BorderStroke(1.dp, palette.borderSubtle),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.Schedule,
            contentDescription = null,
            tint = palette.primary,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = if (isClockSynced) "当前时间 · 已校时" else "当前时间",
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = palette.secondary,
          )
        }
        Text(
          text = currentClockText,
          fontFamily = FontFamily.Monospace,
          fontSize = 16.sp,
          fontWeight = FontWeight.Bold,
          color = palette.ink,
          modifier = Modifier.testTag("clicker_live_clock"),
        )
      }
    }

    // 1. Account & Live Status Card
    Surface(
      shape = RoundedCornerShape(13.dp),
      color = palette.card,
      border = BorderStroke(1.dp, palette.border),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = activeAcc?.name ?: "未选择账号",
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          Spacer(Modifier.width(8.dp))
          Surface(
            shape = RoundedCornerShape(999.dp),
            color = if (isRunning) palette.greenSoft else palette.subtle,
            border = BorderStroke(1.dp, if (isRunning) palette.greenBorder else palette.border),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              LiveStatusDot(active = isRunning, size = 6.5.dp)
              Text(
                text = if (isRunning) "运行中 · $clickCount 次" else "未运行",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (isRunning) palette.green else palette.secondary,
              )
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Button(
            onClick = onToggle,
            enabled = isAccRunning,
            colors = ButtonDefaults.buttonColors(
              containerColor = if (isRunning) palette.dangerSolid else palette.primary,
              contentColor = if (isRunning) MaterialTheme.colorScheme.onError else palette.onPrimary,
            ),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
              .weight(1f)
              .height(44.dp)
              .testTag("clicker_toggle_btn"),
          ) {
            Icon(
              imageVector = if (isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
              text = if (isRunning) "停止" else "启动",
              fontSize = 14.sp,
              fontWeight = FontWeight.SemiBold,
            )
          }

          OutlinedButton(
            onClick = { showTimerDialog = true },
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(
              1.dp,
              if (timerState.isActive) palette.greenBorder else palette.accentBorder,
            ),
            modifier = Modifier
              .height(44.dp)
              .testTag("clicker_timer_btn"),
            contentPadding = PaddingValues(horizontal = 13.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.Timer,
              contentDescription = null,
              tint = if (timerState.isActive) palette.green else palette.primary,
              modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
              text = "定时启动",
              fontSize = 13.sp,
              fontWeight = FontWeight.SemiBold,
              color = if (timerState.isActive) palette.green else palette.primary,
            )
          }

          val otherClickingNames = state.accounts
            .filter { it.id != activeAcc?.id && state.clickingAccountIds.contains(it.id) }
            .map { it.name }

          if (state.clickingAccountIds.size > 1 || otherClickingNames.isNotEmpty()) {
            OutlinedButton(
              onClick = onStopAll,
              shape = RoundedCornerShape(10.dp),
              border = BorderStroke(1.dp, palette.border),
              modifier = Modifier.height(44.dp),
              contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
              Text("全停", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.ink)
            }
          }
        }

        val otherClickingLabels = state.accounts
          .filter { it.id != activeAcc?.id && state.clickingAccountIds.contains(it.id) }
          .map { it.name }
        if (otherClickingLabels.isNotEmpty()) {
          Text(
            text = "后台连点中：${otherClickingLabels.joinToString("、")}",
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = palette.green,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        // Scheduled timer live countdown strip inside Clicker card
        if (timerState.isActive) {
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = palette.greenSoft,
            border = BorderStroke(1.dp, palette.greenBorder),
            modifier = Modifier
              .fillMaxWidth()
              .testTag("clicker_timer_status_card"),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
              ) {
                val targetPrefix = if (
                  timerState.targetAccountName.isNotBlank() &&
                  timerState.targetAccountId != null &&
                  timerState.targetAccountId != activeAcc?.id
                ) {
                  "${timerState.targetAccountName} · "
                } else {
                  ""
                }
                val titleText = if (timerState.phase == TimerPhase.WAITING) {
                  "${targetPrefix}将于 ${timerState.targetClockLabel} 启动"
                } else {
                  "${targetPrefix}定时运行中"
                }
                val subText = if (timerState.phase == TimerPhase.RUNNING && timerState.durationSeconds <= 0L) {
                  "持续运行中"
                } else {
                  val prefix = if (timerState.phase == TimerPhase.WAITING) "距启动 " else "剩余 "
                  prefix + TimerScheduler.formatCountdown(timerState.remainingSec)
                }
                Text(
                  text = titleText,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.SemiBold,
                  color = palette.ink,
                )
                Text(
                  text = subText,
                  fontFamily = FontFamily.Monospace,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Bold,
                  color = palette.green,
                  modifier = Modifier.testTag("clicker_timer_countdown"),
                )
              }
              Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (timerState.phase == TimerPhase.WAITING) {
                  TextButton(
                    onClick = onStartTimerNow,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.testTag("clicker_timer_start_now_btn"),
                  ) {
                    Text("立即", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.primary)
                  }
                }
                TextButton(
                  onClick = onCancelTimer,
                  contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                  modifier = Modifier.testTag("clicker_timer_cancel_btn"),
                ) {
                  Text(
                    text = if (timerState.phase == TimerPhase.WAITING) "取消" else "结束",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.danger,
                  )
                }
              }
            }
          }
        }
      }
    }

    // 2. Presets Card
    Surface(
      shape = RoundedCornerShape(13.dp),
      color = palette.card,
      border = BorderStroke(1.dp, palette.border),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "连点方案",
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.secondary,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            GhostActionChip(
              label = "新建",
              onClick = {
                presetDraftName = "方案 ${state.clickerConfig.presets.size + 1}"
                presetEditMode = PresetEditMode.Create
              },
            )
            GhostActionChip(
              label = "改名",
              onClick = {
                presetDraftName = preset.name
                presetEditMode = PresetEditMode.Rename
              },
            )
            if (state.clickerConfig.presets.size > 1) {
              GhostActionChip(
                label = "删除",
                danger = true,
                onClick = onDeletePreset,
              )
            }
          }
        }

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
          state.clickerConfig.presets.forEach { p ->
            val selected = p.id == preset.id
            Surface(
              onClick = { onSelectPreset(p.id) },
              shape = RoundedCornerShape(999.dp),
              color = if (selected) palette.accentSoft else palette.subtle,
              border = BorderStroke(1.dp, if (selected) palette.accentBorder else palette.border),
            ) {
              Text(
                text = p.name,
                fontSize = 12.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) palette.primary else palette.secondary,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
              )
            }
          }
        }

        if (presetEditMode != null) {
          HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Box(
              contentAlignment = Alignment.CenterStart,
              modifier = Modifier
                .weight(1f)
                .height(38.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(palette.subtle)
                .border(1.dp, palette.primary, RoundedCornerShape(9.dp))
                .padding(horizontal = 10.dp),
            ) {
              BasicTextField(
                value = presetDraftName,
                onValueChange = { presetDraftName = it },
                singleLine = true,
                textStyle = TextStyle(
                  color = palette.ink,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.Medium,
                ),
                cursorBrush = SolidColor(palette.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submitPresetEdit() }),
                modifier = Modifier
                  .fillMaxWidth()
                  .focusRequester(presetFocusRequester),
                decorationBox = { innerTextField ->
                  if (presetDraftName.isEmpty()) {
                    Text(
                      text = "输入方案名称",
                      fontSize = 13.sp,
                      color = palette.muted,
                    )
                  }
                  innerTextField()
                },
              )
            }
            Button(
              onClick = { submitPresetEdit() },
              shape = RoundedCornerShape(9.dp),
              colors = ButtonDefaults.buttonColors(
                containerColor = palette.primary,
                contentColor = palette.onPrimary,
              ),
              contentPadding = PaddingValues(horizontal = 12.dp),
              modifier = Modifier.height(38.dp),
            ) {
              Text("确定", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
              onClick = { presetEditMode = null },
              shape = RoundedCornerShape(9.dp),
              border = BorderStroke(1.dp, palette.border),
              contentPadding = PaddingValues(horizontal = 10.dp),
              modifier = Modifier.height(38.dp),
            ) {
              Text("取消", fontSize = 12.5.sp, color = palette.secondary)
            }
          }
        }
      }
    }

    // 3. Parameters Card (compact custom numeric boxes — zero label clipping on 360dp phones)
    Surface(
      shape = RoundedCornerShape(13.dp),
      color = palette.card,
      border = BorderStroke(1.dp, palette.border),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "参数设置",
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.secondary,
          )
          Text(
            text = "间隔≥1ms · 波动≤50% · 微调≤30",
            fontSize = 10.5.sp,
            color = palette.muted,
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          CompactParamField(
            label = "点击间隔",
            value = intervalText,
            unit = "毫秒",
            onValueChange = {
              intervalText = it.filter(Char::isDigit).take(5)
            },
            onFocusLost = {
              val clamped = (intervalText.toLongOrNull() ?: latestPreset.intervalMs).coerceIn(1L, 60000L)
              intervalText = clamped.toString()
              commitParamsNow(intervalText, jitterText, offsetText, latestPreset)
            },
            modifier = Modifier.weight(1f),
          )
          CompactParamField(
            label = "随机波动",
            value = jitterText,
            unit = "%",
            onValueChange = {
              jitterText = it.filter(Char::isDigit).take(2)
            },
            onFocusLost = {
              val clamped = (if (jitterText.isEmpty()) 0 else (jitterText.toIntOrNull() ?: latestPreset.jitterPct))
                .coerceIn(0, 50)
              jitterText = clamped.toString()
              commitParamsNow(intervalText, jitterText, offsetText, latestPreset)
            },
            modifier = Modifier.weight(1f),
          )
          CompactParamField(
            label = "随机微调",
            value = offsetText,
            unit = "点",
            onValueChange = {
              offsetText = it.filter(Char::isDigit).take(2)
            },
            onFocusLost = {
              val clamped = (if (offsetText.isEmpty()) 0 else (offsetText.toIntOrNull() ?: latestPreset.offsetPx))
                .coerceIn(0, 30)
              offsetText = clamped.toString()
              commitParamsNow(intervalText, jitterText, offsetText, latestPreset)
            },
            modifier = Modifier.weight(1f),
          )
        }
      }
    }

    // 4. Ripple Switch Card
    Surface(
      onClick = { onToggleRipple(!state.clickerConfig.showRipple) },
      shape = RoundedCornerShape(13.dp),
      color = palette.card,
      border = BorderStroke(1.dp, palette.border),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "显示点击提示",
          fontSize = 13.5.sp,
          fontWeight = FontWeight.Medium,
          color = palette.ink,
          modifier = Modifier.weight(1f),
        )
        Switch(
          checked = state.clickerConfig.showRipple,
          onCheckedChange = onToggleRipple,
        )
      }
    }

    // 5. Points List Card
    Surface(
      shape = RoundedCornerShape(13.dp),
      color = palette.card,
      border = BorderStroke(1.dp, palette.border),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .background(palette.subtle)
            .padding(horizontal = 12.dp, vertical = 9.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
              text = "点位列表",
              fontSize = 12.5.sp,
              fontWeight = FontWeight.SemiBold,
              color = palette.secondary,
            )
            Surface(
              shape = RoundedCornerShape(999.dp),
              color = palette.accentSoft,
              border = BorderStroke(1.dp, palette.accentBorder),
            ) {
              Text(
                text = "${preset.points.size}",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = palette.primary,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
              )
            }
          }

          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Surface(
              onClick = onBeginPick,
              shape = RoundedCornerShape(8.dp),
              color = palette.accentSoft,
              border = BorderStroke(1.dp, palette.accentBorder),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Icon(
                  imageVector = Icons.Rounded.GpsFixed,
                  contentDescription = null,
                  tint = palette.primary,
                  modifier = Modifier.size(14.dp),
                )
                Text(
                  text = "画面选点",
                  fontSize = 12.sp,
                  fontWeight = FontWeight.SemiBold,
                  color = palette.primary,
                )
              }
            }
            Surface(
              onClick = onClearPoints,
              enabled = preset.points.isNotEmpty(),
              shape = RoundedCornerShape(8.dp),
              color = palette.card,
              border = BorderStroke(1.dp, palette.border),
            ) {
              Text(
                text = "清空",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (preset.points.isNotEmpty()) palette.secondary else palette.muted.copy(alpha = 0.5f),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
              )
            }
          }
        }

        HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)

        if (preset.points.isEmpty()) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 22.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(palette.subtle)
                .border(1.dp, palette.border, CircleShape),
            ) {
              Icon(
                imageVector = Icons.Rounded.GpsFixed,
                contentDescription = null,
                tint = palette.muted,
                modifier = Modifier.size(18.dp),
              )
            }
            Text(
              text = "暂无点击点位",
              fontSize = 13.sp,
              fontWeight = FontWeight.SemiBold,
              color = palette.ink,
            )
            Text(
              text = "点击「画面选点」，在游戏画面直接点选 1 个或多个位置",
              fontSize = 11.5.sp,
              color = palette.muted,
            )
          }
        } else {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            preset.points.forEachIndexed { idx, pt ->
              Surface(
                shape = RoundedCornerShape(9.dp),
                color = palette.subtle,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                      .size(22.dp)
                      .clip(CircleShape)
                      .background(palette.accentSoft)
                      .border(1.dp, palette.accentBorder, CircleShape),
                  ) {
                    Text(
                      text = "${idx + 1}",
                      fontFamily = FontFamily.Monospace,
                      fontSize = 11.sp,
                      fontWeight = FontWeight.Bold,
                      color = palette.primary,
                    )
                  }
                  Text(
                    text = "(${"%.1f".format(pt.rx * 100)}%, ${"%.1f".format(pt.ry * 100)}%)",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.ink,
                    modifier = Modifier.weight(1f),
                  )
                  Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                      .size(30.dp)
                      .clip(RoundedCornerShape(7.dp))
                      .clickable { onDeletePoint(pt.id) },
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.Close,
                      contentDescription = "删除点位 ${idx + 1}",
                      tint = palette.muted,
                      modifier = Modifier.size(16.dp),
                    )
                  }
                }
              }
            }
          }
        }
      }
    }

    Spacer(Modifier.height(10.dp))
  }

  if (showTimerDialog) {
    ClickerTimerDialog(
      initialState = timerState,
      onDismiss = { showTimerDialog = false },
      onConfirm = { hour, minute, second, durationSec, autoLock ->
        onScheduleTimer(hour, minute, second, durationSec, autoLock)
        showTimerDialog = false
      },
    )
  }
}

@Composable
private fun ClickerTimerDialog(
  initialState: TimerState,
  onDismiss: () -> Unit,
  onConfirm: (hour: Int, minute: Int, second: Int, durationSeconds: Long, autoLockScreen: Boolean) -> Unit,
) {
  val palette = BigHeroTheme.palette
  val defaultTarget = remember { ServerClockSync.nowLocalDateTime().plusMinutes(1) }
  var hour by remember {
    mutableStateOf(if (initialState.isActive) initialState.targetHour else defaultTarget.hour)
  }
  var minute by remember {
    mutableStateOf(if (initialState.isActive) initialState.targetMinute else defaultTarget.minute)
  }
  var second by remember {
    mutableStateOf(if (initialState.isActive) initialState.targetSecond else defaultTarget.second)
  }
  var durationText by remember {
    mutableStateOf(initialState.durationSeconds.toString())
  }
  var autoLockScreen by remember { mutableStateOf(initialState.autoLockScreen) }

  var nowDateTime by remember { mutableStateOf(ServerClockSync.nowLocalDateTime()) }
  LaunchedEffect(Unit) {
    while (true) {
      nowDateTime = ServerClockSync.nowLocalDateTime()
      delay(ServerClockSync.msUntilNextSecond())
    }
  }

  val durationSec = durationText.toLongOrNull() ?: 0L
  val (_, isTomorrow) = TimerScheduler.computeDelaySecondsUntil(nowDateTime, hour, minute, second)

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = palette.card,
    shape = RoundedCornerShape(20.dp),
    title = {
      Text(
        text = "定时启动连点",
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
        color = palette.ink,
      )
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        // 1. Start Clock Time (24-hour HH:mm:ss)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "几点启动（24小时制）",
              fontSize = 13.sp,
              fontWeight = FontWeight.SemiBold,
              color = palette.ink,
            )
            Text(
              text = "${if (isTomorrow) "明日" else "今日"} %02d:%02d:%02d".format(hour, minute, second),
              fontFamily = FontFamily.Monospace,
              fontSize = 12.sp,
              fontWeight = FontWeight.SemiBold,
              color = palette.primary,
              modifier = Modifier.testTag("timer_dialog_target_preview"),
            )
          }

          // Scroll-wheel 24-hour HH : mm : ss selector
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(12.dp))
              .background(palette.subtle)
              .border(1.dp, palette.borderSubtle, RoundedCornerShape(12.dp))
              .padding(vertical = 4.dp, horizontal = 8.dp),
          ) {
            // Highlighted center selection band behind the 3 wheels
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(palette.accentSoft)
                .border(1.dp, palette.accentBorder, RoundedCornerShape(9.dp)),
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.Center,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              WheelNumberPicker(
                rangeSize = 24,
                value = hour,
                unitLabel = "时",
                onValueChange = { hour = it },
                modifier = Modifier
                  .weight(1f)
                  .testTag("timer_wheel_hour"),
              )
              Text(
                text = ":",
                fontFamily = FontFamily.Monospace,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = palette.primary,
              )
              WheelNumberPicker(
                rangeSize = 60,
                value = minute,
                unitLabel = "分",
                onValueChange = { minute = it },
                modifier = Modifier
                  .weight(1f)
                  .testTag("timer_wheel_min"),
              )
              Text(
                text = ":",
                fontFamily = FontFamily.Monospace,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = palette.primary,
              )
              WheelNumberPicker(
                rangeSize = 60,
                value = second,
                unitLabel = "秒",
                onValueChange = { second = it },
                modifier = Modifier
                  .weight(1f)
                  .testTag("timer_wheel_sec"),
              )
            }
          }

          // Quick relative fill chips that compute exact HH:mm:ss
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            listOf(10L to "10秒后", 60L to "1分钟后", 600L to "10分钟后", 1800L to "30分钟后").forEach { (offsetSec, label) ->
              Surface(
                onClick = {
                  val t = ServerClockSync.nowLocalDateTime().plusSeconds(offsetSec)
                  hour = t.hour
                  minute = t.minute
                  second = t.second
                },
                shape = RoundedCornerShape(8.dp),
                color = palette.subtle,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier
                  .weight(1f)
                  .height(30.dp)
                  .testTag("timer_quick_offset_$offsetSec"),
              ) {
                Box(contentAlignment = Alignment.Center) {
                  Text(
                    text = label,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.secondary,
                    maxLines = 1,
                  )
                }
              }
            }
          }
        }

        HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)

        // 2. Duration in seconds ("启动多久")
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "启动多久（按秒计时）",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
          )
          val durationOptions = listOf(10L to "10秒", 30L to "30秒", 60L to "60秒", 300L to "5分钟", 0L to "不限时")
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            durationOptions.forEach { (secs, label) ->
              val selected = durationSec == secs
              Surface(
                onClick = { durationText = secs.toString() },
                shape = RoundedCornerShape(8.dp),
                color = if (selected) palette.accentSoft else palette.subtle,
                border = BorderStroke(1.dp, if (selected) palette.accentBorder else palette.borderSubtle),
                modifier = Modifier
                  .weight(1f)
                  .height(32.dp)
                  .testTag("timer_duration_$secs"),
              ) {
                Box(contentAlignment = Alignment.Center) {
                  Text(
                    text = label,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) palette.primary else palette.secondary,
                    maxLines = 1,
                  )
                }
              }
            }
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(text = "自定义", fontSize = 12.sp, color = palette.secondary)
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier
                .width(104.dp)
                .height(34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(palette.subtle)
                .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp),
            ) {
              BasicTextField(
                value = durationText,
                onValueChange = { durationText = it.filter(Char::isDigit).take(5) },
                singleLine = true,
                textStyle = TextStyle(
                  color = palette.ink,
                  fontFamily = FontFamily.Monospace,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.SemiBold,
                ),
                cursorBrush = SolidColor(palette.primary),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                  .weight(1f)
                  .testTag("timer_duration_input"),
              )
              Text(text = "秒", fontSize = 11.sp, color = palette.muted)
            }
            Text(text = "0 表示不限时", fontSize = 11.sp, color = palette.muted)
          }
        }

        HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)

        // 3. Auto black-screen sleep switch
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "启动后自动黑屏休眠",
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = palette.ink,
            modifier = Modifier.weight(1f),
          )
          Switch(
            checked = autoLockScreen,
            onCheckedChange = { autoLockScreen = it },
            modifier = Modifier.testTag("timer_auto_lock_switch"),
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(hour, minute, second, durationSec, autoLockScreen) },
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(
          containerColor = palette.primary,
          contentColor = palette.onPrimary,
        ),
        modifier = Modifier.testTag("clicker_timer_confirm_btn"),
      ) {
        Text("确定定时", fontWeight = FontWeight.SemiBold)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("取消", color = palette.secondary)
      }
    },
  )
}

@Composable
private fun WheelNumberPicker(
  rangeSize: Int,
  value: Int,
  unitLabel: String,
  onValueChange: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  val palette = BigHeroTheme.palette
  val itemHeight = 36.dp
  val totalCount = rangeSize * 400
  val midBase = (totalCount / 2) - ((totalCount / 2) % rangeSize)
  val safeValue = value.coerceIn(0, rangeSize - 1)

  val listState = rememberLazyListState(initialFirstVisibleItemIndex = midBase + safeValue)
  val flingBehavior = rememberSnapFlingBehavior(lazyListState = listState)
  val coroutineScope = rememberCoroutineScope()
  val latestOnChange by rememberUpdatedState(onValueChange)
  var lastCenteredVal by remember { mutableStateOf(safeValue) }

  // Track which item sits closest to the vertical center of the 3-row viewport
  LaunchedEffect(listState, rangeSize) {
    snapshotFlow {
      val info = listState.layoutInfo
      val items = info.visibleItemsInfo
      if (items.isEmpty()) return@snapshotFlow null
      val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
      val centered = items.minByOrNull { abs((it.offset + it.size / 2) - center) }
      centered?.let { it.index % rangeSize }
    }
      .mapNotNull { it }
      .distinctUntilChanged()
      .collect { centeredVal ->
        lastCenteredVal = centeredVal
        latestOnChange(centeredVal)
      }
  }

  // Sync wheel ONLY when value changes externally (e.g. clicking "10秒后" / "1分钟后" quick chips)
  LaunchedEffect(safeValue) {
    if (safeValue != lastCenteredVal) {
      lastCenteredVal = safeValue
      listState.scrollToItem(midBase + safeValue)
    }
  }

  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier.height(itemHeight * 3),
  ) {
    LazyColumn(
      state = listState,
      flingBehavior = flingBehavior,
      contentPadding = PaddingValues(vertical = itemHeight),
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier = Modifier
        .fillMaxWidth()
        .height(itemHeight * 3),
    ) {
      items(count = totalCount) { idx ->
        val num = idx % rangeSize
        val isSelected = num == safeValue
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .fillMaxWidth()
            .height(itemHeight)
            .clickable {
              coroutineScope.launch { listState.animateScrollToItem(idx) }
            },
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            Text(
              text = "%02d".format(num),
              fontFamily = FontFamily.Monospace,
              fontSize = if (isSelected) 19.sp else 14.sp,
              fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
              color = if (isSelected) palette.primary else palette.muted.copy(alpha = 0.55f),
              textAlign = TextAlign.Center,
            )
            if (isSelected) {
              Text(
                text = unitLabel,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = palette.primary.copy(alpha = 0.8f),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun GhostActionChip(
  label: String,
  danger: Boolean = false,
  onClick: () -> Unit,
) {
  val palette = BigHeroTheme.palette
  Text(
    text = label,
    fontSize = 12.sp,
    fontWeight = FontWeight.Medium,
    color = if (danger) palette.danger else palette.secondary,
    modifier = Modifier
      .clip(RoundedCornerShape(6.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 8.dp, vertical = 4.dp),
  )
}

@Composable
private fun CompactParamField(
  label: String,
  value: String,
  unit: String,
  onValueChange: (String) -> Unit,
  onFocusLost: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val palette = BigHeroTheme.palette
  var focused by remember { mutableStateOf(false) }
  val latestOnFocusLost by rememberUpdatedState(onFocusLost)

  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Text(
      text = label,
      fontSize = 11.5.sp,
      fontWeight = FontWeight.Medium,
      color = palette.secondary,
      modifier = Modifier.padding(start = 2.dp),
    )
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .height(40.dp)
        .clip(RoundedCornerShape(9.dp))
        .background(if (focused) palette.card else palette.subtle)
        .border(
          width = if (focused) 1.5.dp else 1.dp,
          color = if (focused) palette.primary else palette.border,
          shape = RoundedCornerShape(9.dp),
        )
        .padding(horizontal = 10.dp),
    ) {
      BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(
          color = palette.ink,
          fontFamily = FontFamily.Monospace,
          fontSize = 14.sp,
          fontWeight = FontWeight.SemiBold,
        ),
        cursorBrush = SolidColor(palette.primary),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier
          .weight(1f)
          .onFocusChanged { fs ->
            val wasFocused = focused
            focused = fs.isFocused
            if (wasFocused && !fs.isFocused) {
              latestOnFocusLost()
            }
          },
      )
      Spacer(Modifier.width(3.dp))
      Text(
        text = unit,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        color = palette.muted,
      )
    }
  }
}
