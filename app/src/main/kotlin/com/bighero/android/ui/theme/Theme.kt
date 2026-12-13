package com.bighero.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// 清雅水墨青瓷风（宣纸天青浅色 / 墨青竹影深色），与 PC 端 tokens.css 保持同一套视觉语言
object CeladonColors {
  val LightFrame = Color(0xFFE3ECE9)
  val LightToolbar = Color(0xFFF8FAF9)
  val LightStage = Color(0xFFF7F8F4)
  val LightCard = Color(0xFFFDFDFB)
  val LightSubtle = Color(0xFFF2F6F4)
  val LightBorder = Color(0xFFD4E0DB)
  val LightBorderSubtle = Color(0xFFE2EBE7)
  val LightInk = Color(0xFF182422)
  val LightSecondary = Color(0xFF465955)
  val LightMuted = Color(0xFF627671)
  val LightPrimary = Color(0xFF1D6F63)
  val LightOnPrimary = Color(0xFFF9FBF9)
  val LightAccentSoft = Color(0x1A1D6F63)
  val LightAccentBorder = Color(0x4D1D6F63)
  val LightSealGold = Color(0x5CB0863A)
  val LightGreen = Color(0xFF1A7F5A)
  val LightGreenDot = Color(0xFF209B6F)
  val LightGreenSoft = Color(0x1C1A7F5A)
  val LightGreenBorder = Color(0x471A7F5A)
  val LightDanger = Color(0xFFBD3B36)
  val LightDangerSoft = Color(0x1AB83A35)
  val LightDangerBorder = Color(0x47B83A35)

  val DarkFrame = Color(0xFF121817)
  val DarkToolbar = Color(0xFF18201E)
  val DarkStage = Color(0xFF101514)
  val DarkCard = Color(0xFF1B2422)
  val DarkSubtle = Color(0xFF151D1B)
  val DarkBorder = Color(0xFF283633)
  val DarkBorderSubtle = Color(0xFF202C29)
  val DarkInk = Color(0xFFEAECE6)
  val DarkSecondary = Color(0xFFA3B3AE)
  val DarkMuted = Color(0xFF7E908A)
  val DarkPrimary = Color(0xFF5DC0AE)
  val DarkOnPrimary = Color(0xFF0E1B18)
  val DarkAccentSoft = Color(0x245DC0AE)
  val DarkAccentBorder = Color(0x575DC0AE)
  val DarkSealGold = Color(0x5CC9A45A)
  val DarkGreen = Color(0xFF52D19A)
  val DarkGreenDot = Color(0xFF3FC48B)
  val DarkGreenSoft = Color(0x243FC48B)
  val DarkGreenBorder = Color(0x4D3FC48B)
  val DarkDanger = Color(0xFFE57069)
  val DarkDangerSolid = Color(0xFFC2413B)
  val DarkDangerSoft = Color(0x24E57069)
  val DarkDangerBorder = Color(0x52E57069)
}

@Immutable
data class CeladonPalette(
  val isDark: Boolean,
  val frame: Color,
  val toolbar: Color,
  val stage: Color,
  val card: Color,
  val subtle: Color,
  val border: Color,
  val borderSubtle: Color,
  val ink: Color,
  val secondary: Color,
  val muted: Color,
  val primary: Color,
  val onPrimary: Color,
  val accentSoft: Color,
  val accentBorder: Color,
  val sealGold: Color,
  val green: Color,
  val greenDot: Color,
  val greenSoft: Color,
  val greenBorder: Color,
  val danger: Color,
  val dangerSolid: Color,
  val dangerSoft: Color,
  val dangerBorder: Color,
)

private val LightPalette = CeladonPalette(
  isDark = false,
  frame = CeladonColors.LightFrame,
  toolbar = CeladonColors.LightToolbar,
  stage = CeladonColors.LightStage,
  card = CeladonColors.LightCard,
  subtle = CeladonColors.LightSubtle,
  border = CeladonColors.LightBorder,
  borderSubtle = CeladonColors.LightBorderSubtle,
  ink = CeladonColors.LightInk,
  secondary = CeladonColors.LightSecondary,
  muted = CeladonColors.LightMuted,
  primary = CeladonColors.LightPrimary,
  onPrimary = CeladonColors.LightOnPrimary,
  accentSoft = CeladonColors.LightAccentSoft,
  accentBorder = CeladonColors.LightAccentBorder,
  sealGold = CeladonColors.LightSealGold,
  green = CeladonColors.LightGreen,
  greenDot = CeladonColors.LightGreenDot,
  greenSoft = CeladonColors.LightGreenSoft,
  greenBorder = CeladonColors.LightGreenBorder,
  danger = CeladonColors.LightDanger,
  dangerSolid = CeladonColors.LightDanger,
  dangerSoft = CeladonColors.LightDangerSoft,
  dangerBorder = CeladonColors.LightDangerBorder,
)

private val DarkPalette = CeladonPalette(
  isDark = true,
  frame = CeladonColors.DarkFrame,
  toolbar = CeladonColors.DarkToolbar,
  stage = CeladonColors.DarkStage,
  card = CeladonColors.DarkCard,
  subtle = CeladonColors.DarkSubtle,
  border = CeladonColors.DarkBorder,
  borderSubtle = CeladonColors.DarkBorderSubtle,
  ink = CeladonColors.DarkInk,
  secondary = CeladonColors.DarkSecondary,
  muted = CeladonColors.DarkMuted,
  primary = CeladonColors.DarkPrimary,
  onPrimary = CeladonColors.DarkOnPrimary,
  accentSoft = CeladonColors.DarkAccentSoft,
  accentBorder = CeladonColors.DarkAccentBorder,
  sealGold = CeladonColors.DarkSealGold,
  green = CeladonColors.DarkGreen,
  greenDot = CeladonColors.DarkGreenDot,
  greenSoft = CeladonColors.DarkGreenSoft,
  greenBorder = CeladonColors.DarkGreenBorder,
  danger = CeladonColors.DarkDanger,
  dangerSolid = CeladonColors.DarkDangerSolid,
  dangerSoft = CeladonColors.DarkDangerSoft,
  dangerBorder = CeladonColors.DarkDangerBorder,
)

val LocalCeladonPalette = staticCompositionLocalOf { LightPalette }

private val LightColors = lightColorScheme(
  primary = CeladonColors.LightPrimary,
  onPrimary = CeladonColors.LightOnPrimary,
  primaryContainer = Color(0xFFDDECE8),
  onPrimaryContainer = Color(0xFF0E3E37),
  secondary = CeladonColors.LightSecondary,
  onSecondary = Color.White,
  background = CeladonColors.LightStage,
  onBackground = CeladonColors.LightInk,
  surface = CeladonColors.LightCard,
  onSurface = CeladonColors.LightInk,
  surfaceVariant = CeladonColors.LightSubtle,
  onSurfaceVariant = CeladonColors.LightSecondary,
  outline = CeladonColors.LightBorder,
  outlineVariant = CeladonColors.LightBorderSubtle,
  error = CeladonColors.LightDanger,
  onError = Color.White,
)

private val DarkColors = darkColorScheme(
  primary = CeladonColors.DarkPrimary,
  onPrimary = CeladonColors.DarkOnPrimary,
  primaryContainer = Color(0xFF1D3B36),
  onPrimaryContainer = Color(0xFFC6F0E7),
  secondary = CeladonColors.DarkSecondary,
  onSecondary = CeladonColors.DarkFrame,
  background = CeladonColors.DarkStage,
  onBackground = CeladonColors.DarkInk,
  surface = CeladonColors.DarkCard,
  onSurface = CeladonColors.DarkInk,
  surfaceVariant = CeladonColors.DarkSubtle,
  onSurfaceVariant = CeladonColors.DarkSecondary,
  outline = CeladonColors.DarkBorder,
  outlineVariant = CeladonColors.DarkBorderSubtle,
  error = CeladonColors.DarkDangerSolid,
  onError = Color.White,
)

private val BigHeroShapes = Shapes(
  small = RoundedCornerShape(8.dp),
  medium = RoundedCornerShape(12.dp),
  large = RoundedCornerShape(16.dp),
  extraLarge = RoundedCornerShape(22.dp),
)

object BigHeroTheme {
  val palette: CeladonPalette
    @Composable get() = LocalCeladonPalette.current
}

@Composable
fun BigHeroTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  content: @Composable () -> Unit,
) {
  val palette = if (darkTheme) DarkPalette else LightPalette
  CompositionLocalProvider(LocalCeladonPalette provides palette) {
    MaterialTheme(
      colorScheme = if (darkTheme) DarkColors else LightColors,
      shapes = BigHeroShapes,
      content = content,
    )
  }
}
