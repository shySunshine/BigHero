package com.bighero.android

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bighero.android.ui.BigHeroApp
import com.bighero.android.ui.theme.BigHeroTheme

class MainActivity : ComponentActivity() {
  private val viewModel: BigHeroViewModel by viewModels()

  private val notifPermissionLauncher = registerForActivityResult(
    ActivityResultContracts.RequestPermission(),
  ) { /* Optional notification permission for KeepAliveService */ }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    requestHighestSameResolutionRefreshRate()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val granted = ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.POST_NOTIFICATIONS,
      ) == PackageManager.PERMISSION_GRANTED
      if (!granted) {
        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
      }
    }

    setContent {
      // Collect only darkTheme with lifecycle awareness so unrelated UI state changes never recompose root
      val darkTheme by viewModel.darkTheme.collectAsStateWithLifecycle()
      LaunchedEffect(darkTheme) {
        val barStyle = if (darkTheme) {
          SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
          SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
      }
      BigHeroTheme(darkTheme = darkTheme) {
        BigHeroApp(viewModel = viewModel)
      }
    }
  }

  override fun onStart() {
    super.onStart()
    viewModel.setAppInForeground(true)
  }

  override fun onStop() {
    viewModel.setAppInForeground(false)
    super.onStop()
  }

  private fun requestHighestSameResolutionRefreshRate() {
    runCatching {
      val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        this.display
      } else {
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay
      } ?: getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY) ?: return
      val currentMode = display.mode ?: return
      val bestMode = display.supportedModes
        .filter {
          it.physicalWidth == currentMode.physicalWidth &&
            it.physicalHeight == currentMode.physicalHeight
        }
        .maxByOrNull { it.refreshRate } ?: return
      if (bestMode.modeId != currentMode.modeId && bestMode.refreshRate > currentMode.refreshRate) {
        val lp = window.attributes
        lp.preferredDisplayModeId = bestMode.modeId
        window.attributes = lp
      }
    }
  }
}
