package com.bighero.android.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bighero.android.BigHeroUiState
import com.bighero.android.data.SecurityUtils
import com.bighero.android.model.AppSettings
import com.bighero.android.ui.theme.BigHeroTheme
import kotlinx.coroutines.delay

@Composable
internal fun SettingsSheetContent(
  state: BigHeroUiState,
  onToggleDarkTheme: (Boolean) -> Unit,
  onUpdateSettings: (AppSettings) -> Unit,
) {
  val palette = BigHeroTheme.palette
  val ctx = LocalContext.current
  val windowFocused = LocalWindowInfo.current.isWindowFocused
  val settings = state.settings
  val maxConcurrent = settings.maxConcurrent.coerceIn(1, 8)

  var defaultUrl by remember(settings.defaultUrl) { mutableStateOf(settings.defaultUrl) }

  // Debounce defaultUrl persistence so typing doesn't trigger disk I/O + FGS sync on every keystroke
  LaunchedEffect(defaultUrl) {
    val trimmed = defaultUrl.trim()
    if (trimmed.isEmpty() || trimmed == settings.defaultUrl) return@LaunchedEffect
    delay(450L)
    val sanitized = SecurityUtils.sanitizeGameUrl(trimmed)
    if (sanitized != null && sanitized != settings.defaultUrl) {
      onUpdateSettings(settings.copy(defaultUrl = sanitized))
    }
  }

  fun checkIgnoringBattery(): Boolean {
    val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
    return pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true
  }

  var isIgnoringBattery by remember(ctx) { mutableStateOf(checkIgnoringBattery()) }
  LaunchedEffect(windowFocused) {
    if (windowFocused) {
      isIgnoringBattery = checkIgnoringBattery()
    }
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .imePadding()
      .navigationBarsPadding()
      .padding(horizontal = 16.dp, vertical = 4.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Sheet Header
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
          .size(28.dp)
          .clip(RoundedCornerShape(8.dp))
          .background(palette.accentSoft)
          .border(1.dp, palette.accentBorder, RoundedCornerShape(8.dp)),
      ) {
        Icon(
          imageVector = Icons.Rounded.Settings,
          contentDescription = null,
          tint = palette.primary,
          modifier = Modifier.size(16.dp),
        )
      }
      Text(
        text = "设置",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = palette.ink,
      )
    }

    // 1. Appearance & Display Card
    SettingsGroupCard(title = "外观与显示") {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(palette.subtle)
          .border(1.dp, palette.borderSubtle, RoundedCornerShape(10.dp))
          .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        ThemeSegmentButton(
          label = "宣纸浅色",
          icon = Icons.Rounded.LightMode,
          selected = !state.darkTheme,
          onClick = { onToggleDarkTheme(false) },
          modifier = Modifier.weight(1f),
        )
        ThemeSegmentButton(
          label = "墨青深色",
          icon = Icons.Rounded.DarkMode,
          selected = state.darkTheme,
          onClick = { onToggleDarkTheme(true) },
          modifier = Modifier.weight(1f),
        )
      }

      HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)

      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "画面清晰度",
          fontSize = 13.5.sp,
          fontWeight = FontWeight.Medium,
          color = palette.ink,
        )
        val scaleRows = listOf(
          listOf(0.75f to "极省电", 1.0f to "省电", 1.25f to "流畅"),
          listOf(1.5f to "均衡", 2.0f to "高清", 0f to "超清"),
        )
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.subtle)
            .border(1.dp, palette.borderSubtle, RoundedCornerShape(10.dp))
            .padding(3.dp),
          verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          scaleRows.forEach { rowItems ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              rowItems.forEach { (scaleVal, label) ->
                val selected = kotlin.math.abs(settings.renderScale - scaleVal) < 0.05f
                Surface(
                  onClick = {
                    if (!selected) {
                      onUpdateSettings(settings.copy(renderScale = scaleVal))
                    }
                  },
                  shape = RoundedCornerShape(8.dp),
                  color = if (selected) palette.card else palette.subtle,
                  border = if (selected) BorderStroke(1.dp, palette.accentBorder) else null,
                  shadowElevation = if (selected && !palette.isDark) 1.dp else 0.dp,
                  modifier = Modifier
                    .weight(1f)
                    .height(34.dp),
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Text(
                      text = label,
                      fontSize = 11.5.sp,
                      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                      color = if (selected) palette.primary else palette.secondary,
                    )
                  }
                }
              }
            }
          }
        }
      }

      HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)

      SettingsSwitchRow(
        title = "电脑版画面",
        checked = settings.desktopMode,
        onCheckedChange = { onUpdateSettings(settings.copy(desktopMode = it)) },
      )

      HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)

      SettingsSwitchRow(
        title = "全屏模式",
        checked = settings.fullscreenMode,
        onCheckedChange = { onUpdateSettings(settings.copy(fullscreenMode = it)) },
        switchTestTag = "switch_fullscreen_mode",
      )
    }

    // 2. Multi-account & Power-Saving Card
    SettingsGroupCard(title = "多开与省电") {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "最大同时在线账号数",
          fontSize = 13.5.sp,
          fontWeight = FontWeight.Medium,
          color = palette.ink,
          modifier = Modifier.weight(1f),
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          StepperIconButton(
            icon = Icons.Rounded.Remove,
            contentDescription = "减少",
            enabled = maxConcurrent > 1,
            onClick = {
              onUpdateSettings(settings.copy(maxConcurrent = (maxConcurrent - 1).coerceAtLeast(1)))
            },
          )
          Text(
            text = "$maxConcurrent",
            fontFamily = FontFamily.Monospace,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = palette.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(20.dp),
          )
          StepperIconButton(
            icon = Icons.Rounded.Add,
            contentDescription = "增加",
            enabled = maxConcurrent < 8,
            onClick = {
              onUpdateSettings(settings.copy(maxConcurrent = (maxConcurrent + 1).coerceAtMost(8)))
            },
          )
        }
      }

      HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)

      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "后台省电档位",
          fontSize = 13.5.sp,
          fontWeight = FontWeight.Medium,
          color = palette.ink,
        )
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.subtle)
            .border(1.dp, palette.borderSubtle, RoundedCornerShape(10.dp))
            .padding(3.dp),
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          val fpsOptions = listOf(0 to "不降速", 10 to "轻量", 5 to "标准", 2 to "强力")
          fpsOptions.forEach { (fps, label) ->
            val selected = settings.backgroundFps == fps
            Surface(
              onClick = {
                if (!selected) {
                  onUpdateSettings(settings.copy(backgroundFps = fps))
                }
              },
              shape = RoundedCornerShape(8.dp),
              color = if (selected) palette.card else palette.subtle,
              border = if (selected) BorderStroke(1.dp, palette.accentBorder) else null,
              shadowElevation = if (selected && !palette.isDark) 1.dp else 0.dp,
              modifier = Modifier
                .weight(1f)
                .height(34.dp),
            ) {
              Box(contentAlignment = Alignment.Center) {
                Text(
                  text = label,
                  fontSize = 12.sp,
                  fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                  color = if (selected) palette.primary else palette.secondary,
                )
              }
            }
          }
        }
      }

      HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)

      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "黑屏 / 后台省电强度",
          fontSize = 13.5.sp,
          fontWeight = FontWeight.Medium,
          color = palette.ink,
        )
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.subtle)
            .border(1.dp, palette.borderSubtle, RoundedCornerShape(10.dp))
            .padding(3.dp),
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          val offOptions = listOf(5 to "标准", 2 to "强力", 1 to "极致")
          offOptions.forEach { (fps, label) ->
            val selected = settings.screenOffFps == fps
            Surface(
              onClick = {
                if (!selected) {
                  onUpdateSettings(settings.copy(screenOffFps = fps))
                }
              },
              shape = RoundedCornerShape(8.dp),
              color = if (selected) palette.card else palette.subtle,
              border = if (selected) BorderStroke(1.dp, palette.accentBorder) else null,
              shadowElevation = if (selected && !palette.isDark) 1.dp else 0.dp,
              modifier = Modifier
                .weight(1f)
                .height(34.dp),
            ) {
              Box(contentAlignment = Alignment.Center) {
                Text(
                  text = label,
                  fontSize = 12.sp,
                  fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                  color = if (selected) palette.primary else palette.secondary,
                )
              }
            }
          }
        }
      }

      HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)

      if (state.multiProcessSupported) {
        SettingsSwitchRow(
          title = "多开防卡顿优化",
          checked = settings.multiProcessMode,
          onCheckedChange = { onUpdateSettings(settings.copy(multiProcessMode = it)) },
        )

        HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)
      }

      SettingsSwitchRow(
        title = "后台深度省电",
        checked = settings.backgroundSkipGpu,
        onCheckedChange = { onUpdateSettings(settings.copy(backgroundSkipGpu = it)) },
      )

      HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)

      SettingsSwitchRow(
        title = "游戏加载加速",
        checked = settings.nativeSabMode,
        onCheckedChange = { onUpdateSettings(settings.copy(nativeSabMode = it)) },
      )

      HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)

      SettingsSwitchRow(
        title = "后台运行保护通知",
        checked = settings.keepAliveEnabled,
        onCheckedChange = { onUpdateSettings(settings.copy(keepAliveEnabled = it)) },
      )

      HorizontalDivider(color = palette.borderSubtle, thickness = 1.dp)

      Surface(
        onClick = {
          val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${ctx.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
          runCatching { ctx.startActivity(intent) }.onFailure {
            runCatching {
              ctx.startActivity(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                  addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
              )
            }
          }
        },
        shape = RoundedCornerShape(10.dp),
        color = if (isIgnoringBattery) palette.greenSoft else palette.subtle,
        border = BorderStroke(
          1.dp,
          if (isIgnoringBattery) palette.greenBorder else palette.border,
        ),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Icon(
            imageVector = if (isIgnoringBattery) Icons.Rounded.CheckCircle else Icons.Rounded.BatteryChargingFull,
            contentDescription = null,
            tint = if (isIgnoringBattery) palette.green else palette.primary,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = if (isIgnoringBattery) "后台免杀已开启" else "开启后台免杀",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (isIgnoringBattery) palette.green else palette.ink,
            modifier = Modifier.weight(1f),
          )
        }
      }
    }

    // 3. Default Game URL Card
    SettingsGroupCard(title = "默认游戏地址") {
      OutlinedTextField(
        value = defaultUrl,
        onValueChange = { defaultUrl = it },
        singleLine = true,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
      )
    }

    Spacer(Modifier.height(10.dp))
  }
}

@Composable
private fun SettingsGroupCard(
  title: String,
  content: @Composable () -> Unit,
) {
  val palette = BigHeroTheme.palette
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
      Text(
        text = title,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = palette.secondary,
      )
      content()
    }
  }
}

@Composable
private fun SettingsSwitchRow(
  title: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  switchTestTag: String? = null,
) {
  val palette = BigHeroTheme.palette
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = title,
      fontSize = 13.5.sp,
      fontWeight = FontWeight.Medium,
      color = palette.ink,
      modifier = Modifier.weight(1f),
    )
    Spacer(Modifier.width(8.dp))
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = if (switchTestTag != null) Modifier.testTag(switchTestTag) else Modifier,
    )
  }
}

@Composable
private fun ThemeSegmentButton(
  label: String,
  icon: ImageVector,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val palette = BigHeroTheme.palette
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(8.dp),
    color = if (selected) palette.card else palette.subtle,
    border = if (selected) BorderStroke(1.dp, palette.accentBorder) else null,
    shadowElevation = if (selected && !palette.isDark) 1.dp else 0.dp,
    modifier = modifier.height(36.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
      modifier = Modifier.padding(horizontal = 8.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = if (selected) palette.primary else palette.muted,
        modifier = Modifier.size(16.dp),
      )
      Spacer(Modifier.width(6.dp))
      Text(
        text = label,
        fontSize = 12.5.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        color = if (selected) palette.primary else palette.secondary,
      )
    }
  }
}

@Composable
private fun StepperIconButton(
  icon: ImageVector,
  contentDescription: String,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  val palette = BigHeroTheme.palette
  Surface(
    onClick = onClick,
    enabled = enabled,
    shape = RoundedCornerShape(8.dp),
    color = palette.subtle,
    border = BorderStroke(1.dp, palette.border),
    modifier = Modifier.size(34.dp),
  ) {
    Box(contentAlignment = Alignment.Center) {
      Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = if (enabled) palette.ink else palette.muted.copy(alpha = 0.4f),
        modifier = Modifier.size(16.dp),
      )
    }
  }
}
