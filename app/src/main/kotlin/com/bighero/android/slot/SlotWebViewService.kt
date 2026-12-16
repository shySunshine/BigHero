package com.bighero.android.slot

import android.app.Service
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.SurfaceControlViewHost
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.bighero.android.model.Account
import com.bighero.android.model.AccountLoadState
import com.bighero.android.model.LoginTokenCookie
import com.bighero.android.model.LoginTokenStorageBag
import com.bighero.android.web.WebViewPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Isolated WebView host service running in its own process (`:slot1`, `:slot2`, `:slot3`).
 * Each process gets its own Chromium sandboxed renderer process, V8 heap, and WebView data dir
 * (`BigHeroApplication` calls `WebView.setDataDirectorySuffix("slotN")` at process startup).
 * Renders live WebViews directly into MainActivity's SurfaceView via SurfaceControlViewHost (API 30+).
 */
abstract class BaseSlotWebViewService : Service() {
  private val mainHandler = Handler(Looper.getMainLooper())
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

  private lateinit var webPool: WebViewPool
  private lateinit var stageContainer: FrameLayout
  private var surfaceHost: SurfaceControlViewHost? = null
  private var displayedAccountId: String? = null
  private var lastWidth: Int = 1080
  private var lastHeight: Int = 1920
  @Volatile private var callback: ISlotCallback? = null

  override fun onCreate() {
    super.onCreate()
    val dm = resources.displayMetrics
    lastWidth = dm.widthPixels.coerceAtLeast(360)
    lastHeight = dm.heightPixels.coerceAtLeast(640)

    webPool = WebViewPool(applicationContext)
    stageContainer = FrameLayout(applicationContext).apply {
      layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
      )
    }

    webPool.onRendererCrashed = { crashedIds ->
      runCatching { callback?.onRendererCrashed(crashedIds.toTypedArray()) }
    }

    scope.launch {
      var prevStates: Map<String, AccountLoadState> = emptyMap()
      webPool.loadStates.collect { states ->
        val cb = callback ?: return@collect
        for ((id, st) in states) {
          if (prevStates[id] != st) {
            runCatching { cb.onLoadStateChanged(id, st.ordinal) }
          }
        }
        for (removedId in prevStates.keys - states.keys) {
          runCatching { cb.onLoadStateChanged(removedId, AccountLoadState.IDLE.ordinal) }
        }
        prevStates = states
      }
    }

    scope.launch {
      webPool.lastRipple.collect { rp ->
        val cb = callback ?: return@collect
        if (rp != null) {
          runCatching { cb.onRipple(rp.id, rp.rx, rp.ry) }
        } else {
          runCatching { cb.onRipple(-1L, 0f, 0f) }
        }
      }
    }
  }

  override fun onBind(intent: Intent?): IBinder = binder

  override fun onDestroy() {
    runOnMainBlocking(3_000L) {
      releaseSurfaceHostLocked()
      webPool.shutdown()
    }
    scope.cancel()
    super.onDestroy()
  }

  private fun syncContainerViewsLocked(activeId: String?) {
    displayedAccountId = activeId
    val running = webPool.allRunningViews()
    for (i in stageContainer.childCount - 1 downTo 0) {
      val child = stageContainer.getChildAt(i)
      if (running.values.none { it === child }) {
        stageContainer.removeViewAt(i)
      }
    }
    for ((id, wv) in running) {
      if (wv.parent !== stageContainer) {
        (wv.parent as? ViewGroup)?.removeView(wv)
        stageContainer.addView(
          wv,
          FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
          ),
        )
      }
      val isVisible = (activeId != null && id == activeId)
      val targetAlpha = if (isVisible) 1f else 0f
      if (wv.alpha != targetAlpha) wv.alpha = targetAlpha
      if (wv.isFocusable != isVisible) wv.isFocusable = isVisible
      if (wv.isFocusableInTouchMode != isVisible) wv.isFocusableInTouchMode = isVisible
    }
    val activeWv = activeId?.let { running[it] }
    if (activeWv != null && (stageContainer.childCount == 0 || stageContainer.getChildAt(stageContainer.childCount - 1) !== activeWv)) {
      activeWv.bringToFront()
    }
    // Ensure offscreen WebViews always have valid measured bounds for Unity canvas & AutoClicker
    if (surfaceHost == null) {
      layoutContainerOffscreenLocked(lastWidth, lastHeight)
    }
  }

  private fun layoutContainerOffscreenLocked(w: Int, h: Int) {
    if (w <= 0 || h <= 0) return
    val wSpec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
    val hSpec = View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
    stageContainer.measure(wSpec, hSpec)
    stageContainer.layout(0, 0, w, h)
  }

  private fun releaseSurfaceHostLocked() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val oldHost = surfaceHost
      surfaceHost = null
      if (oldHost != null) {
        // Detach stageContainer BEFORE releasing host so live WebViews stay intact in background
        (stageContainer.parent as? ViewGroup)?.removeView(stageContainer)
        runCatching { oldHost.release() }
        layoutContainerOffscreenLocked(lastWidth, lastHeight)
      }
    }
  }

  private fun <T> runOnMainBlocking(timeoutMs: Long = 5_000L, block: () -> T): T? {
    if (Looper.myLooper() == Looper.getMainLooper()) {
      return runCatching(block).getOrNull()
    }
    val result = AtomicReference<T?>()
    val latch = CountDownLatch(1)
    mainHandler.post {
      try {
        result.set(block())
      } catch (t: Throwable) {
        Log.e(TAG, "Slot main-thread task failed", t)
      } finally {
        latch.countDown()
      }
    }
    runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }
    return result.get()
  }

  private val binder = object : ISlotService.Stub() {
    override fun setCallback(cb: ISlotCallback?) {
      callback = cb
      if (cb != null) {
        val current = webPool.loadStates.value
        for ((id, st) in current) {
          runCatching { cb.onLoadStateChanged(id, st.ordinal) }
        }
      }
    }

    override fun startAccount(
      accountId: String,
      name: String,
      note: String,
      url: String,
      desktopMode: Boolean,
    ) {
      runOnMainBlocking {
        val acc = Account(id = accountId, name = name, note = note, url = url)
        webPool.getOrCreate(acc, desktopMode)
        syncContainerViewsLocked(displayedAccountId ?: accountId)
      }
    }

    override fun stopAccount(accountId: String) {
      runOnMainBlocking {
        webPool.stop(accountId)
        val nextDisplayed = if (displayedAccountId == accountId) null else displayedAccountId
        syncContainerViewsLocked(nextDisplayed)
      }
    }

    override fun stopAll() {
      runOnMainBlocking {
        releaseSurfaceHostLocked()
        webPool.stopAll()
        syncContainerViewsLocked(null)
      }
    }

    override fun updateThrottlePolicy(
      activeId: String?,
      inForeground: Boolean,
      isScreenLocked: Boolean,
      bgFps: Int,
      offScreenFps: Int,
      renderScale: Float,
      skipGpu: Boolean,
      nativeSab: Boolean,
      fullscreenMode: Boolean,
      clickingAccountIds: Array<out String>?,
      clickingMinFps: IntArray?,
    ) {
      val fpsMap = LinkedHashMap<String, Int>()
      if (clickingAccountIds != null && clickingMinFps != null) {
        val count = minOf(clickingAccountIds.size, clickingMinFps.size)
        for (i in 0 until count) {
          fpsMap[clickingAccountIds[i]] = clickingMinFps[i]
        }
      }
      webPool.updateThrottlePolicy(
        activeId = activeId,
        inForeground = inForeground,
        isScreenLocked = isScreenLocked,
        bgFps = bgFps,
        offScreenFps = offScreenFps,
        scale = renderScale,
        skipGpu = skipGpu,
        nativeSab = nativeSab,
        fullscreenMode = fullscreenMode,
        clickingMinFps = fpsMap,
      )
    }

    override fun dispatchClick(
      accountId: String,
      rx: Float,
      ry: Float,
      offsetPx: Int,
      showRipple: Boolean,
    ): Boolean {
      return webPool.dispatchClick(accountId, rx, ry, offsetPx, showRipple)
    }

    override fun clearRipple() {
      mainHandler.post { webPool.clearRipple() }
    }

    override fun clearAccountData(accountId: String) {
      runOnMainBlocking { webPool.clearAccountData(accountId) }
    }

    override fun attachSurface(
      accountId: String,
      hostToken: IBinder?,
      displayId: Int,
      width: Int,
      height: Int,
    ): Bundle? {
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || hostToken == null || width <= 0 || height <= 0) {
        return null
      }
      return runOnMainBlocking(6_000L) {
        lastWidth = width
        lastHeight = height
        releaseSurfaceHostLocked()
        syncContainerViewsLocked(accountId)

        val dm = getSystemService(DisplayManager::class.java)
        val display = dm?.getDisplay(displayId) ?: dm?.getDisplay(Display.DEFAULT_DISPLAY)
          ?: return@runOnMainBlocking null
        val displayCtx = createDisplayContext(display)
        (stageContainer.parent as? ViewGroup)?.removeView(stageContainer)

        val host = SurfaceControlViewHost(displayCtx, display, hostToken)
        host.setView(stageContainer, width, height)
        surfaceHost = host

        val pkg = host.surfacePackage ?: return@runOnMainBlocking null
        Bundle().apply { putParcelable(KEY_SURFACE_PACKAGE, pkg) }
      }
    }

    override fun resizeSurface(width: Int, height: Int) {
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || width <= 0 || height <= 0) return
      mainHandler.post {
        lastWidth = width
        lastHeight = height
        val host = surfaceHost
        if (host != null) {
          runCatching { host.relayout(width, height) }
        } else {
          layoutContainerOffscreenLocked(width, height)
        }
      }
    }

    override fun detachSurface() {
      mainHandler.post {
        releaseSurfaceHostLocked()
      }
    }

    override fun exportCookiesJson(accountId: String, url: String): String {
      return runCatching {
        val cookies = webPool.exportCookies(accountId, url)
        json.encodeToString(cookies)
      }.getOrDefault("[]")
    }

    override fun exportStorageJson(accountId: String): String {
      return runCatching {
        val storage = runBlocking { webPool.exportStorage(accountId) }
        json.encodeToString(storage)
      }.getOrDefault("{}")
    }

    override fun importLoginStateJson(
      accountId: String,
      fallbackUrl: String,
      cookiesJson: String,
      storageJson: String,
    ) {
      runCatching {
        val cookies = json.decodeFromString<List<LoginTokenCookie>>(cookiesJson)
        val storage = json.decodeFromString<Map<String, LoginTokenStorageBag>>(storageJson)
        runBlocking {
          webPool.importLoginState(accountId, fallbackUrl, cookies, storage)
        }
      }
    }
  }

  companion object {
    private const val TAG = "BigHeroSlotSvc"
    const val KEY_SURFACE_PACKAGE = "surface_pkg"
  }
}

class Slot1Service : BaseSlotWebViewService()
class Slot2Service : BaseSlotWebViewService()
class Slot3Service : BaseSlotWebViewService()
