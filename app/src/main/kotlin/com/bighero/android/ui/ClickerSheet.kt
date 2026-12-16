package com.bighero.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bighero.android.BigHeroUiState
import com.bighero.android.ui.theme.BigHeroTheme

private enum class PresetEditMode { Create, Rename }

@Composable
internal fun ClickerSheetContent(
  state: BigHeroUiState,
  clickerCountsFlow: StateFlow<Map<String, Long>>,
  clickerRatesFlow: StateFlow<Map<String, Double>>,
  onToggle: () -> Unit,
  onStopAll: () -> Unit,
  onSelectPreset: (String) -> Unit,
  onCreatePreset: (String) -> Unit,
  onRenamePreset: (String) -> Unit,
  onDeletePreset: () -> Unit,
  onUpdateParams: (Long, Int, Int, String) -> Unit,
  onToggleRipple: (Boolean) -> Unit,
  onBeginPick: () -> Unit,
  onDeletePoint: (String) -> Unit,
  onClearPoints: () -> Unit,
) {
  val palette = BigHeroTheme.palette
  val clickerCounts by clickerCountsFlow.collectAsStateWithLifecycle()
  val clickerRates by clickerRatesFlow.collectAsStateWithLifecycle()
  val activeAcc = state.activeAccount
  val isAccRunning = activeAcc != null && state.runningAccountIds.contains(activeAcc.id)
  val isRunning = activeAcc != null && state.clickingAccountIds.contains(activeAcc.id)
  val clickCount = activeAcc?.let { clickerCounts[it.id] } ?: 0L
  val clickRate = activeAcc?.let { clickerRates[it.id] } ?: 0.0
  val preset = state.currentPreset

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
      onUpdateParams(iv, jt, of, fallback.id)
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
      if (latestPreset.id == preset.id) {
        commitParamsNow(latestInterval, latestJitter, latestOffset, latestPreset)
      }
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
      PresetEditMode.Create -> {
        commitParamsNow(intervalText, jitterText, offsetText, latestPreset)
        onCreatePreset(clean)
      }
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
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(20.dp))
        .background(Brush.linearGradient(listOf(palette.primary.copy(alpha = 0.84f), palette.primary)))
        .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(Modifier.weight(1f)) {
          Text(
            activeAcc?.name ?: "未选择账号",
            fontWeight = FontWeight.SemiBold,
            color = palette.onPrimary,
            fontSize = 18.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            when {
              isRunning -> "已提交 $clickCount 次 · ${"%.1f".format(clickRate)} 次/秒"
              !isAccRunning -> "请先启动账号"
              preset.points.isEmpty() -> "请先在游戏画面选点"
              else -> "${preset.points.size} 个点位 · 支持多号独立连点"
            },
            color = palette.onPrimary.copy(alpha = 0.78f),
            fontSize = 12.sp,
          )
        }
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Button(
          onClick = {
            if (!isRunning) {
              commitParamsNow(intervalText, jitterText, offsetText, latestPreset)
            }
            onToggle()
          },
          enabled = isAccRunning && (isRunning || preset.points.isNotEmpty()),
          colors = ButtonDefaults.buttonColors(
            containerColor = if (isRunning) palette.dangerSolid else palette.onPrimary,
            contentColor = if (isRunning) Color.White else palette.primary,
            disabledContainerColor = palette.onPrimary.copy(alpha = 0.16f),
            disabledContentColor = palette.onPrimary.copy(alpha = 0.65f),
          ),
          shape = RoundedCornerShape(13.dp),
          contentPadding = PaddingValues(horizontal = 8.dp),
          modifier = Modifier.weight(1f).height(48.dp).testTag("clicker_toggle_btn"),
        ) {
          Icon(if (isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null, Modifier.size(21.dp))
          Spacer(Modifier.width(5.dp))
          Text(if (isRunning) "停止" else "立即启动", fontWeight = FontWeight.SemiBold)
        }
        val otherClickingCount = state.clickingAccountIds.count { it != activeAcc?.id }
        if (otherClickingCount > 0) {
          OutlinedButton(
            onClick = onStopAll,
            colors = ButtonDefaults.outlinedButtonColors(
              contentColor = palette.onPrimary,
            ),
            shape = RoundedCornerShape(13.dp),
            border = BorderStroke(1.dp, palette.onPrimary.copy(alpha = 0.5f)),
            modifier = Modifier.height(48.dp).testTag("clicker_stop_all_btn"),
            contentPadding = PaddingValues(horizontal = 14.dp),
          ) {
            Text("停全部(${state.clickingAccountIds.size})", fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }

    // 连点方案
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
              onClick = {
                commitParamsNow(intervalText, jitterText, offsetText, latestPreset)
                onSelectPreset(p.id)
              },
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
            text = "点击间隔",
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
          )
          val interval = intervalText.toLongOrNull()?.coerceIn(1, 60_000) ?: preset.intervalMs
          Text(
            text = "目标 ${"%.1f".format(1000.0 / interval)} 次/秒",
            fontSize = 12.sp,
            color = palette.primary,
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(10L, 20L, 50L, 100L).forEach { ms ->
            ChoiceChip(
              label = "$ms 毫秒",
              selected = intervalText.toLongOrNull() == ms && jitterText.toIntOrNull() == 0,
              modifier = Modifier.weight(1f).testTag("interval_$ms"),
            ) {
              intervalText = ms.toString()
              jitterText = "0"
              commitParamsNow(intervalText, jitterText, offsetText, latestPreset)
            }
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          CompactParamField(
            label = "自定义间隔",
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
            unit = "像素",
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

    // 高速连点时关闭点击提示，减少重绘。
    Surface(
      enabled = preset.intervalMs > 30,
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
          text = if (preset.intervalMs <= 30) "高速连点时自动隐藏提示" else "显示点击提示",
          fontSize = 13.5.sp,
          fontWeight = FontWeight.Medium,
          color = palette.ink,
          modifier = Modifier.weight(1f),
        )
        Switch(
          enabled = preset.intervalMs > 30,
          checked = state.clickerConfig.showRipple && preset.intervalMs > 30,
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
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
  val palette = BigHeroTheme.palette
  Surface(
    onClick = onClick,
    modifier = modifier.heightIn(min = 38.dp),
    shape = RoundedCornerShape(10.dp),
    color = if (selected) palette.primary else palette.subtle,
  ) {
    Box(contentAlignment = Alignment.Center) {
      Text(
        label,
        color = if (selected) palette.onPrimary else palette.secondary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        maxLines = 1,
      )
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
  modifier: Modifier = Modifier,
  onFocusLost: () -> Unit = {},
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
