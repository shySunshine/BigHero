package com.bighero.android

import android.app.Application
import android.os.Build
import android.webkit.WebView

/**
 * Custom Application that configures an isolated WebView data directory suffix for each
 * dedicated renderer slot process (`:slot1`, `:slot2`, `:slot3`) BEFORE any WebView is created.
 * Main process (Slot 0) keeps the default data directory so existing single-process logins are preserved.
 */
class BigHeroApplication : Application() {
  override fun onCreate() {
    super.onCreate()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      val procName = getProcessName().orEmpty()
      val suffix = procName.substringAfter(':', "")
      if (suffix.startsWith("slot")) {
        runCatching { WebView.setDataDirectorySuffix(suffix) }
      }
    }
  }
}
