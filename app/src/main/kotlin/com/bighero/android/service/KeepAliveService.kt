package com.bighero.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.bighero.android.MainActivity

class KeepAliveService : Service() {
  private var wakeLock: PowerManager.WakeLock? = null
  private var lastOnline: Int = 0
  private var lastClicking: Int = 0

  override fun onCreate() {
    super.onCreate()
    ensureChannel()
    activeInstance = this
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent == null) {
      // Do not keep an orphan service + wakelock alive after OS process restart with 0 accounts.
      stopSelf()
      return START_NOT_STICKY
    }
    val online = intent.getIntExtra(EXTRA_ONLINE, 0)
    val clicking = intent.getIntExtra(EXTRA_CLICKING, 0)
    val inBackground = intent.getBooleanExtra(EXTRA_IN_BACKGROUND, false)

    lastOnline = online
    lastClicking = clicking
    startForeground(NOTIFICATION_ID, buildNotification(online, clicking))

    if (online <= 0) {
      releaseWakeLock()
      stopSelf()
      return START_NOT_STICKY
    }

    updateWakeLock(shouldHold = inBackground && online > 0)
    return START_NOT_STICKY
  }

  /**
   * Android 15+ (API 35+) enforces a 6-hour/24h runtime limit for `dataSync` foreground services.
   * Stopping cleanly inside onTimeout prevents RemoteServiceException crashes.
   */
  override fun onTimeout(startId: Int, fgsType: Int) {
    Log.w(TAG, "Foreground service dataSync timeout reached (startId=$startId, fgsType=$fgsType); stopping cleanly")
    releaseWakeLock()
    stopSelf()
  }

  override fun onDestroy() {
    if (activeInstance === this) {
      activeInstance = null
    }
    lastSyncState = null
    releaseWakeLock()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun updateInProcess(online: Int, clicking: Int, inBackground: Boolean) {
    if (online <= 0) {
      releaseWakeLock()
      stopSelf()
      return
    }
    if (online != lastOnline || clicking != lastClicking) {
      lastOnline = online
      lastClicking = clicking
      val nm = getSystemService(NotificationManager::class.java)
      runCatching { nm?.notify(NOTIFICATION_ID, buildNotification(online, clicking)) }
    }
    updateWakeLock(shouldHold = inBackground && online > 0)
  }

  private fun updateWakeLock(shouldHold: Boolean) {
    if (shouldHold) {
      val wl = wakeLock ?: run {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BigHero::KeepAlive").apply {
          setReferenceCounted(false)
          wakeLock = this
        }
      }
      if (!wl.isHeld) {
        // Bounded to 5.5h to stay within Android 15+ dataSync 6h FGS window and avoid unbounded battery drain.
        runCatching { wl.acquire(WAKELOCK_TIMEOUT_MS) }
      }
    } else {
      releaseWakeLock()
    }
  }

  private fun releaseWakeLock() {
    val wl = wakeLock ?: return
    if (wl.isHeld) {
      runCatching { wl.release() }
    }
    wakeLock = null
  }

  private fun ensureChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel = NotificationChannel(
        CHANNEL_ID,
        "大大英雄后台挂机保活",
        NotificationManager.IMPORTANCE_LOW,
      ).apply {
        description = "保持游戏账号在后台持续在线与连点"
        setShowBadge(false)
      }
      val nm = getSystemService(NotificationManager::class.java)
      nm.createNotificationChannel(channel)
    }
  }

  private fun buildNotification(online: Int, clicking: Int): Notification {
    val openIntent = Intent(this, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val pi = PendingIntent.getActivity(
      this,
      0,
      openIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val content = buildString {
      append("在线账号：$online 个")
      if (clicking > 0) append(" · $clicking 个连点中")
    }
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_media_play)
      .setContentTitle("大大英雄正在后台挂机")
      .setContentText(content)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(pi)
      .build()
  }

  private data class SyncState(
    val enabled: Boolean,
    val online: Int,
    val clicking: Int,
    val inBackground: Boolean,
  )

  companion object {
    private const val TAG = "BigHeroKeepAlive"
    private const val CHANNEL_ID = "bighero_keep_alive"
    private const val NOTIFICATION_ID = 1001
    private const val EXTRA_ONLINE = "online"
    private const val EXTRA_CLICKING = "clicking"
    private const val EXTRA_IN_BACKGROUND = "in_background"
    private const val WAKELOCK_TIMEOUT_MS = 5 * 60 * 60 * 1000L + 30 * 60 * 1000L

    @Volatile private var activeInstance: KeepAliveService? = null
    @Volatile private var lastSyncState: SyncState? = null

    fun sync(
      context: Context,
      enabled: Boolean,
      online: Int,
      clicking: Int,
      inBackground: Boolean = false,
    ) {
      val next = SyncState(enabled, online, clicking, inBackground)
      val prev = lastSyncState
      val running = activeInstance
      if (prev == next && ((enabled && online > 0) == (running != null))) {
        return
      }
      lastSyncState = next

      val shouldRun = enabled && online > 0
      if (shouldRun) {
        if (running != null) {
          // Update notification & wakelock directly in-process with zero startForegroundService IPC
          running.updateInProcess(online, clicking, inBackground)
          return
        }
        val intent = Intent(context, KeepAliveService::class.java).apply {
          putExtra(EXTRA_ONLINE, online)
          putExtra(EXTRA_CLICKING, clicking)
          putExtra(EXTRA_IN_BACKGROUND, inBackground)
        }
        runCatching { ContextCompat.startForegroundService(context, intent) }
          .onFailure {
            // Reset so a future foreground transition can retry cleanly
            lastSyncState = null
          }
      } else {
        if (running != null) {
          running.releaseWakeLock()
          running.stopSelf()
        } else {
          val intent = Intent(context, KeepAliveService::class.java)
          runCatching { context.stopService(intent) }
        }
      }
    }
  }
}
