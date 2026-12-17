package com.bighero.android.web

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.bighero.android.data.SecurityUtils
import com.bighero.android.model.Account
import com.bighero.android.model.AccountLoadState
import com.bighero.android.model.DEFAULT_GAME_URL
import com.bighero.android.model.LoginTokenCookie
import com.bighero.android.model.LoginTokenStorageBag
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlin.random.Random

data class RippleEvent(val id: Long, val rx: Float, val ry: Float)

/**
 * Custom WebView that keeps Chromium's WebContents in VISIBLE state even when the Activity
 * is backgrounded or the screen is locked, preventing timer/WebSocket/rAF freeze.
 */
class KeepAliveWebView(context: Context) : WebView(context) {
  private var pendingInitialUrl: String? = null
  private val initialLoadHandler = Handler(Looper.getMainLooper())
  private var initialLoadFallback: Runnable? = null
  var onViewportSizeChanged: ((Int, Int) -> Unit)? = null

  fun loadInitialUrlWhenLaidOut(url: String) {
    cancelPendingInitialLoad()
    if (width > 0 && height > 0) {
      loadUrl(url)
      return
    }
    pendingInitialUrl = url
    val fallback = Runnable { flushPendingInitialLoad() }
    initialLoadFallback = fallback
    initialLoadHandler.postDelayed(fallback, 250L)
  }

  private fun flushPendingInitialLoad() {
    val url = pendingInitialUrl ?: return
    pendingInitialUrl = null
    initialLoadFallback?.let { initialLoadHandler.removeCallbacks(it) }
    initialLoadFallback = null
    loadUrl(url)
  }

  fun cancelPendingInitialLoad() {
    pendingInitialUrl = null
    initialLoadFallback?.let { initialLoadHandler.removeCallbacks(it) }
    initialLoadFallback = null
  }

  override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
    super.onSizeChanged(w, h, ow, oh)
    if (w > 0 && h > 0) {
      if (pendingInitialUrl != null) {
        flushPendingInitialLoad()
      }
      if (w != ow || h != oh) {
        onViewportSizeChanged?.invoke(w, h)
      }
    }
  }

  override fun stopLoading() {
    cancelPendingInitialLoad()
    super.stopLoading()
  }

  override fun destroy() {
    cancelPendingInitialLoad()
    super.destroy()
  }

  override fun onWindowVisibilityChanged(visibility: Int) {
    super.onWindowVisibilityChanged(View.VISIBLE)
  }

  override fun onVisibilityChanged(changedView: View, visibility: Int) {
    super.onVisibilityChanged(changedView, if (changedView === this) View.VISIBLE else visibility)
  }
}

/**
 * Manages hardware-accelerated, isolated System WebView instances per account.
 * Includes:
 * - Reduced Chrome UA + Client Hints
 * - Per-account Multi-Profile Cookie / LocalStorage / IndexedDB / OPFS isolation + 3rd-party cookies
 * - SabBridgeServer + GamePreloadScript (SharedArrayBuffer + Atomics + Wasm OOM fallback)
 */
class WebViewPool(private val appContext: Context) {
  private val mainHandler = Handler(Looper.getMainLooper())
  private val views = ConcurrentHashMap<String, WebView>()
  private val sabBridge = SabBridgeServer().apply { start() }
  private val cdnCache = CdnDiskCache(appContext)
  private val isDebuggableApp: Boolean =
    (appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

  var onRendererCrashed: ((List<String>) -> Unit)? = null

  private val _lastRipple = MutableStateFlow<RippleEvent?>(null)
  val lastRipple: StateFlow<RippleEvent?> = _lastRipple.asStateFlow()
  private val _loadStates = MutableStateFlow<Map<String, AccountLoadState>>(emptyMap())
  val loadStates: StateFlow<Map<String, AccountLoadState>> = _loadStates.asStateFlow()
  private var clearRippleRunnable: Runnable? = null
  private val pendingStorageRestore = ConcurrentHashMap<String, Pair<Long, Map<String, LoginTokenStorageBag>>>()
  private val readyDeferreds = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
  private val readyTimeoutRunnables = ConcurrentHashMap<String, Runnable>()
  private val storageJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
  private val appliedFpsByAccount = LinkedHashMap<String, Int>()
  private val appliedMuteByAccount = LinkedHashMap<String, Boolean>()
  private val appliedScaleByAccount = LinkedHashMap<String, Float>()
  private val appliedSkipGpuByAccount = LinkedHashMap<String, Boolean>()
  @Volatile private var activeAccountId: String? = null
  private var appInForeground: Boolean = true
  private var isScreenLocked: Boolean = false
  private var backgroundFps: Int = 5
  private var screenOffFps: Int = 2
  private var renderScale: Float = 1.5f
  private var backgroundSkipGpu: Boolean = true
  @Volatile private var nativeSabMode: Boolean = false
  @Volatile private var fullscreenMode: Boolean = true
  @Volatile private var clickingMinFpsByAccount: Map<String, Int> = emptyMap()
  private val inFlightClicks = ConcurrentHashMap<String, AtomicInteger>()
  private val lastClickEventTimeMs = ConcurrentHashMap<String, Long>()
  private val lastRippleAtMs = AtomicLong(0L)
  private var cachedPreloadKey: String? = null
  private var cachedPreloadScript: String? = null

  fun clearRipple() {
    clearRippleRunnable?.let { mainHandler.removeCallbacks(it) }
    clearRippleRunnable = null
    _lastRipple.value = null
  }

  val isMultiProfileSupported: Boolean
    get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

  fun getSystemWebViewVersion(): String {
    return runCatching {
      val pkg = WebViewCompat.getCurrentWebViewPackage(appContext)
      if (pkg != null) "Chromium ${pkg.versionName} (SAB 桥接 :${sabBridge.port})" else "未知"
    }.getOrDefault("未知")
  }

  fun runningAccountIds(): Set<String> = views.keys.toSet()

  fun getOrCreate(account: Account, desktopMode: Boolean = true): WebView {
    views[account.id]?.let { return it }
    markAccountLoading(account.id)
    val wv = createWebView(account, desktopMode)
    views[account.id] = wv
    cdnCache.pausePrefetch(10_000L)
    mainHandler.post { refreshAllRuntimePolicies() }
    return wv
  }

  private fun markAccountLoading(accountId: String) {
    readyTimeoutRunnables.remove(accountId)?.let { mainHandler.removeCallbacks(it) }
    if (readyDeferreds[accountId]?.isActive != true) readyDeferreds[accountId] = CompletableDeferred()
    _loadStates.update { it + (accountId to AccountLoadState.LOADING) }

    // 慢网只提示重试，不能用超时信号揭开还没画出内容的页面。
    val fallback = Runnable {
      if (_loadStates.value[accountId]?.isLoading == true) {
        _loadStates.update { it + (accountId to AccountLoadState.DELAYED) }
      }
    }
    readyTimeoutRunnables[accountId] = fallback
    mainHandler.postDelayed(fallback, READY_FALLBACK_TIMEOUT_MS)
  }

  private fun markAccountEntering(accountId: String) {
    if (!views.containsKey(accountId)) return
    val state = _loadStates.value[accountId]
    if (state == AccountLoadState.LOADING) {
      _loadStates.update { it + (accountId to AccountLoadState.ENTERING) }
    }
  }

  private fun markAccountLogin(accountId: String) {
    readyTimeoutRunnables.remove(accountId)?.let { mainHandler.removeCallbacks(it) }
    readyDeferreds[accountId]?.complete(Unit)
    if (!views.containsKey(accountId)) return
    if (_loadStates.value[accountId] != AccountLoadState.LOGIN) {
      _loadStates.update { it + (accountId to AccountLoadState.LOGIN) }
    }
    mainHandler.post { refreshAllRuntimePolicies() }
  }

  private fun markAccountReady(accountId: String) {
    readyTimeoutRunnables.remove(accountId)?.let { mainHandler.removeCallbacks(it) }
    readyDeferreds[accountId]?.complete(Unit)
    if (!views.containsKey(accountId)) return
    if (_loadStates.value[accountId] != AccountLoadState.READY) {
      _loadStates.update { it + (accountId to AccountLoadState.READY) }
    }
    mainHandler.post { refreshAllRuntimePolicies() }
  }

  /**
   * Suspends until [accountId] reaches READY/LOGIN or [timeoutMs] elapses.
   * Used by `startAllAccounts` to serialize heavy Wasm compilations and prevent load-screen stalls.
   */
  suspend fun awaitReady(accountId: String, timeoutMs: Long = 20_000L): Boolean {
    val state = _loadStates.value[accountId]
    if (state == AccountLoadState.READY || state == AccountLoadState.LOGIN) return true
    val deferred = readyDeferreds[accountId] ?: return true
    return withTimeoutOrNull(timeoutMs) {
      deferred.await()
      true
    } ?: false
  }

  private fun refreshAllRuntimePolicies() {
    for ((id, wv) in views) {
      applyRuntimePolicyForView(id, wv, force = false)
    }
  }

  private fun computeFullscreenCssSize(): Pair<Int, Int> {
    val density = appContext.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
    val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    val (physW, physH) = if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val b = wm.currentWindowMetrics.bounds
      b.width() to b.height()
    } else if (wm != null) {
      val dm = DisplayMetrics()
      @Suppress("DEPRECATION")
      wm.defaultDisplay?.getRealMetrics(dm)
      dm.widthPixels to dm.heightPixels
    } else {
      val dm = appContext.resources.displayMetrics
      dm.widthPixels to dm.heightPixels
    }
    if (physW <= 0 || physH <= 0) return 0 to 0
    return (physW / density).roundToInt().coerceAtLeast(1) to (physH / density).roundToInt().coerceAtLeast(1)
  }

  private fun pushViewportSizeToWebView(wv: WebView) {
    val density = appContext.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
    val (cssW, cssH) = if (fullscreenMode) {
      if (wv.width > 0 && wv.height > 0) {
        (wv.width / density).roundToInt() to (wv.height / density).roundToInt()
      } else {
        computeFullscreenCssSize()
      }
    } else {
      0 to 0
    }
    runCatching {
      wv.evaluateJavascript("window.__bhSetViewportSize && window.__bhSetViewportSize($cssW,$cssH);", null)
    }
  }

  private fun getOrBuildPreloadScript(): String {
    val (fullW, fullH) = if (fullscreenMode) computeFullscreenCssSize() else (0 to 0)
    val key = "${sabBridge.port}:${sabBridge.token}:$renderScale:$fullW:$fullH"
    val existing = cachedPreloadScript
    if (existing != null && cachedPreloadKey == key) return existing
    val built = GamePreloadScript.build(sabBridge.port, sabBridge.token, renderScale, fullW, fullH)
    cachedPreloadKey = key
    cachedPreloadScript = built
    return built
  }

  fun get(accountId: String): WebView? = views[accountId]

  fun isViewVisible(accountId: String): Boolean {
    val view = views[accountId] ?: return false
    return view.isAttachedToWindow && view.isShown && view.alpha > 0f && view.width > 1 && view.height > 1
  }

  fun allRunningViews(): Map<String, WebView> = HashMap(views)

  fun reload(accountId: String) {
    val wv = views[accountId] ?: return
    markAccountLoading(accountId)
    wv.reload()
  }

  fun loadUrl(accountId: String, url: String) {
    val safeUrl = SecurityUtils.sanitizeGameUrl(url) ?: return
    views[accountId]?.loadUrl(safeUrl)
  }

  fun updateThrottlePolicy(
    activeId: String?,
    inForeground: Boolean,
    isScreenLocked: Boolean = false,
    bgFps: Int,
    offScreenFps: Int = 2,
    scale: Float = 1.5f,
    skipGpu: Boolean = true,
    nativeSab: Boolean = false,
    fullscreenMode: Boolean = true,
    clickingMinFps: Map<String, Int> = emptyMap(),
  ) {
    val sanitizedBgFps = bgFps.coerceAtLeast(0)
    val sanitizedOffScreenFps = offScreenFps.coerceAtLeast(0)
    val sanitizedScale = if (scale.isFinite() && scale > 0f) scale else 0f
    val applyPolicy = {
      val fullscreenChanged = this.fullscreenMode != fullscreenMode
      activeAccountId = activeId
      appInForeground = inForeground
      this.isScreenLocked = isScreenLocked
      backgroundFps = sanitizedBgFps
      screenOffFps = sanitizedOffScreenFps
      renderScale = sanitizedScale
      backgroundSkipGpu = skipGpu
      nativeSabMode = nativeSab
      this.fullscreenMode = fullscreenMode
      clickingMinFpsByAccount = clickingMinFps
      refreshAllRuntimePolicies()
      if (fullscreenChanged) {
        views.values.forEach { pushViewportSizeToWebView(it) }
      }
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
      applyPolicy()
    } else {
      mainHandler.post(applyPolicy)
    }
  }

  private fun hasAnyLoadingAccount(): Boolean {
    return _loadStates.value.values.any {
      it.isLoading
    }
  }

  private fun desiredFpsFor(accountId: String): Int {
    val st = _loadStates.value[accountId]
    val isLoading = st?.isLoading == true
    // Never throttle an account to 1fps while it is still compiling Wasm / loading game assets!
    if (isLoading) return 0

    val clickFloor = clickingMinFpsByAccount[accountId] ?: 0
    val baseFps = when {
      !appInForeground || isScreenLocked -> if (screenOffFps > 0) screenOffFps else backgroundFps
      accountId == activeAccountId -> 0
      hasAnyLoadingAccount() -> 1
      else -> backgroundFps
    }
    if (baseFps == 0) return 0
    return if (clickFloor > baseFps) clickFloor else baseFps
  }

  private fun desiredMutedFor(accountId: String): Boolean {
    val effectiveForeground = appInForeground && !isScreenLocked
    return !effectiveForeground || accountId != activeAccountId
  }

  private fun desiredSkipGpuFor(accountId: String): Boolean {
    if (!backgroundSkipGpu) return false
    val st = _loadStates.value[accountId]
    val isLoading = st?.isLoading == true
    if (isLoading) return false
    val effectiveForeground = appInForeground && !isScreenLocked
    return !effectiveForeground || accountId != activeAccountId
  }

  private fun applyRuntimePolicyForView(accountId: String, wv: WebView, force: Boolean) {
    val targetFps = desiredFpsFor(accountId)
    val targetMuted = desiredMutedFor(accountId)
    val targetScale = renderScale
    val targetSkipGpu = desiredSkipGpuFor(accountId)

    val fpsChanged = force || appliedFpsByAccount[accountId] != targetFps
    val muteChanged = force || appliedMuteByAccount[accountId] != targetMuted
    val scaleChanged = force || appliedScaleByAccount[accountId] != targetScale
    val skipGpuChanged = force || appliedSkipGpuByAccount[accountId] != targetSkipGpu

    if (!fpsChanged && !muteChanged && !scaleChanged && !skipGpuChanged) return

    appliedFpsByAccount[accountId] = targetFps
    appliedMuteByAccount[accountId] = targetMuted
    appliedScaleByAccount[accountId] = targetScale
    appliedSkipGpuByAccount[accountId] = targetSkipGpu

    val js = buildString {
      if (fpsChanged) append("window.__bhSetBgFps&&window.__bhSetBgFps($targetFps);")
      if (muteChanged) append("window.__bhSetMuted&&window.__bhSetMuted($targetMuted);")
      if (scaleChanged) append("window.__bhSetRenderScale&&window.__bhSetRenderScale($targetScale);")
      if (skipGpuChanged) append("window.__bhSetSkipGpu&&window.__bhSetSkipGpu($targetSkipGpu);")
    }
    if (js.isNotEmpty()) {
      wv.evaluateJavascript(js, null)
    }
  }

  fun stop(accountId: String) {
    readyTimeoutRunnables.remove(accountId)?.let { mainHandler.removeCallbacks(it) }
    readyDeferreds.remove(accountId)?.cancel()
    inFlightClicks.remove(accountId)
    lastClickEventTimeMs.remove(accountId)
    _loadStates.update { it - accountId }
    appliedFpsByAccount.remove(accountId)
    appliedMuteByAccount.remove(accountId)
    appliedScaleByAccount.remove(accountId)
    appliedSkipGpuByAccount.remove(accountId)
    val wv = views.remove(accountId) ?: return
    (wv.parent as? ViewGroup)?.removeView(wv)
    wv.onPause()
    wv.stopLoading()
    wv.webChromeClient = null
    wv.webViewClient = WebViewClient()
    wv.destroy()
    mainHandler.post { refreshAllRuntimePolicies() }
  }

  fun stopAll() {
    val ids = views.keys.toList()
    ids.forEach { stop(it) }
  }

  fun shutdown() {
    mainHandler.removeCallbacksAndMessages(null)
    clearRippleRunnable = null
    inFlightClicks.clear()
    lastClickEventTimeMs.clear()
    lastRippleAtMs.set(0L)
    readyTimeoutRunnables.clear()
    readyDeferreds.values.forEach { it.cancel() }
    readyDeferreds.clear()
    _loadStates.value = emptyMap()
    stopAll()
    cdnCache.shutdown()
    sabBridge.stop()
  }

  fun clearAccountData(accountId: String) {
    val wasRunning = views[accountId]
    if (wasRunning != null) {
      wasRunning.clearCache(true)
      wasRunning.clearHistory()
    }
    val cm = getCookieManagerFor(accountId)
    cm.removeAllCookies(null)
    cm.flush()
    if (isMultiProfileSupported) {
      runCatching {
        val profile = ProfileStore.getInstance().getProfile(profileName(accountId))
        profile?.webStorage?.deleteAllData()
      }
    }
  }

  fun getCookieManagerFor(accountId: String): CookieManager {
    if (isMultiProfileSupported) {
      val profile = runCatching {
        ProfileStore.getInstance().getOrCreateProfile(profileName(accountId))
      }.getOrNull()
      if (profile != null) return profile.cookieManager
    }
    return CookieManager.getInstance()
  }

  fun exportCookies(accountId: String, url: String): List<LoginTokenCookie> {
    val cm = getCookieManagerFor(accountId)
    val parsedUri = runCatching { URI(url) }.getOrNull()
    val host = parsedUri?.host?.takeIf { it.isNotBlank() } ?: "www.wanyiwan.top"
    val scheme = parsedUri?.scheme?.takeIf { it == "http" || it == "https" } ?: "https"
    val rootHost = SecurityUtils.rootDomain(host)
    val candidateUrls = linkedSetOf(
      url,
      "$scheme://$host/",
      "$scheme://$rootHost/",
      "https://www.wanyiwan.top/",
      "https://wanyiwan.top/",
      "https://auth.alipay.com/",
      "https://my.alipay.com/",
      "https://www.alipay.com/",
      "https://alipay.com/",
      "https://passport.4399.com/",
      "https://www.4399.com/",
      "https://4399.com/",
      "https://me4399.com/",
    )
    val byName = LinkedHashMap<String, LoginTokenCookie>()
    for (u in candidateUrls) {
      val raw = cm.getCookie(u).orEmpty()
      if (raw.isBlank()) continue
      val cookieDomain = runCatching { URI(u).host }.getOrNull().orEmpty().ifBlank { host }
      raw.split(";").forEach { pair ->
        val idx = pair.indexOf('=')
        if (idx <= 0) return@forEach
        val name = pair.substring(0, idx).trim()
        val value = pair.substring(idx + 1).trim()
        if (name.isNotEmpty() && !byName.containsKey(name)) {
          byName[name] = LoginTokenCookie(
            name = name,
            value = value,
            domain = cookieDomain,
            path = "/",
            secure = scheme == "https",
            httpOnly = false,
            hostOnly = true,
            url = u,
          )
        }
      }
    }
    return byName.values.toList()
  }

  suspend fun exportStorage(accountId: String): Map<String, LoginTokenStorageBag> {
    val wv = views[accountId] ?: return emptyMap()
    val deferred = CompletableDeferred<Map<String, LoginTokenStorageBag>>()
    mainHandler.post {
      val script = """
        (function(){
          try {
            var origin = window.location && window.location.origin;
            if (!origin || !/^https?:\/\//i.test(origin)) return "{}";
            var local = {}, sess = {};
            try {
              for (var i = 0; i < window.localStorage.length; i++) {
                var k = window.localStorage.key(i);
                if (k != null && !k.startsWith('__bh_restored_')) {
                  var v = window.localStorage.getItem(k);
                  if (v != null && v.length <= 262144) local[k] = v;
                }
              }
            } catch(e) {}
            try {
              for (var j = 0; j < window.sessionStorage.length; j++) {
                var sk = window.sessionStorage.key(j);
                if (sk != null && !sk.startsWith('__bh_restored_')) {
                  var sv = window.sessionStorage.getItem(sk);
                  if (sv != null && sv.length <= 262144) sess[sk] = sv;
                }
              }
            } catch(e) {}
            var out = {};
            if (Object.keys(local).length > 0 || Object.keys(sess).length > 0) {
              out[origin] = { local: local, session: sess };
            }
            return JSON.stringify(out);
          } catch(e) { return "{}"; }
        })();
      """.trimIndent()
      wv.evaluateJavascript(script) { raw ->
        val result = runCatching {
          if (raw.isNullOrBlank() || raw == "null") {
            emptyMap()
          } else {
            val unquoted = storageJson.decodeFromString<String>(raw)
            storageJson.decodeFromString<Map<String, LoginTokenStorageBag>>(unquoted)
          }
        }.getOrDefault(emptyMap())
        deferred.complete(result)
      }
    }
    return withTimeoutOrNull(2500L) { deferred.await() } ?: emptyMap()
  }

  suspend fun importLoginState(
    accountId: String,
    fallbackUrl: String,
    cookies: List<LoginTokenCookie>,
    storage: Map<String, LoginTokenStorageBag>,
  ): Pair<Int, Int> {
    val cm = getCookieManagerFor(accountId)
    cm.setAcceptCookie(true)

    // Clear stale cookies first so old session never conflicts with imported login
    val cleared = CompletableDeferred<Unit>()
    mainHandler.post {
      cm.removeAllCookies { cleared.complete(Unit) }
    }
    withTimeoutOrNull(2000L) { cleared.await() }

    val nowSec = System.currentTimeMillis() / 1000.0
    var importedCookies = 0
    val pendingCallbacks = mutableListOf<CompletableDeferred<Boolean>>()

    for (c in cookies) {
      val name = c.name.trim()
      if (!SecurityUtils.isSafeCookieHeaderComponent(name)) continue
      if (c.value.isNotEmpty() && !SecurityUtils.isSafeCookieHeaderComponent(c.value, allowSemicolon = false)) {
        continue
      }
      val exp = c.expirationDate
      if (exp != null && exp > 0.0 && exp <= nowSec) continue

      val rawDomain = c.domain.trim()
      val host = when {
        rawDomain.isNotBlank() -> rawDomain.trimStart('.')
        c.url.isNotBlank() -> runCatching { URI(c.url).host }.getOrNull().orEmpty()
        else -> runCatching { URI(fallbackUrl).host }.getOrNull().orEmpty()
      }
      if (host.isBlank() || !SecurityUtils.isAllowedCookieDomain(host, fallbackUrl)) continue
      if (rawDomain.isNotBlank() && !SecurityUtils.isSafeCookieHeaderComponent(rawDomain)) continue

      val isHostPrefix = name.startsWith("__Host-")
      val isSecurePrefix = name.startsWith("__Secure-")
      val sameSiteLower = c.sameSite?.trim()?.lowercase()
      val isNoneSameSite = sameSiteLower == "no_restriction" || sameSiteLower == "none"
      val secure = c.secure || isHostPrefix || isSecurePrefix || isNoneSameSite
      val rawPath = c.path.takeIf { it.startsWith("/") && SecurityUtils.isSafeCookieHeaderComponent(it) } ?: "/"
      val cookiePath = if (isHostPrefix) "/" else rawPath
      val targetUrl = "${if (secure) "https" else "http"}://$host$cookiePath"

      val sb = StringBuilder("$name=${c.value}; Path=$cookiePath")
      if (!isHostPrefix && c.hostOnly != true && rawDomain.isNotBlank()) {
        sb.append("; Domain=$rawDomain")
      }
      if (secure) sb.append("; Secure")
      if (c.httpOnly) sb.append("; HttpOnly")
      when (sameSiteLower) {
        "no_restriction", "none" -> sb.append("; SameSite=None")
        "lax" -> sb.append("; SameSite=Lax")
        "strict" -> sb.append("; SameSite=Strict")
      }
      if (exp != null && exp > nowSec) {
        val maxAge = (exp - nowSec).toLong().coerceAtLeast(1L)
        sb.append("; Max-Age=$maxAge")
      }

      val done = CompletableDeferred<Boolean>()
      pendingCallbacks.add(done)
      val header = sb.toString()
      mainHandler.post {
        cm.setCookie(targetUrl, header) { ok -> done.complete(ok) }
      }
    }

    withTimeoutOrNull(4000L) {
      for (d in pendingCallbacks) {
        if (d.await()) importedCookies++
      }
    }
    mainHandler.post { cm.flush() }

    val validStorage = LinkedHashMap<String, LoginTokenStorageBag>()
    for ((rawOrigin, bag) in storage) {
      val normOrigin = SecurityUtils.normalizeOrigin(rawOrigin) ?: continue
      val originHost = runCatching { URI(normOrigin).host }.getOrNull().orEmpty()
      if (!SecurityUtils.isAllowedCookieDomain(originHost, fallbackUrl)) continue
      if (bag.local.isNotEmpty() || bag.session.isNotEmpty()) {
        validStorage[normOrigin] = bag
      }
    }
    if (validStorage.isNotEmpty()) {
      pendingStorageRestore[accountId] = System.currentTimeMillis() to validStorage
    } else {
      pendingStorageRestore.remove(accountId)
    }

    return importedCookies to validStorage.size
  }

  /**
   * Builds a single-origin storage restore script so credentials for Origin A are NEVER injected
   * into or visible from Origin B or untrusted third-party frames.
   */
  private fun buildSingleOriginStorageRestoreScript(importId: Long, bag: LoginTokenStorageBag): String {
    val encoded = storageJson.encodeToString(bag)
    return """
      (function(){
        try {
          var bag = $encoded;
          if (!bag) return;
          var flagKey = '__bh_restored_$importId';
          try {
            if (window.sessionStorage && window.sessionStorage.getItem(flagKey) === '1') return;
          } catch(e) {}
          if (bag.local && window.localStorage) {
            try {
              window.localStorage.clear();
              Object.keys(bag.local).forEach(function(k){
                try { window.localStorage.setItem(k, String(bag.local[k])); } catch(e) {}
              });
            } catch(e) {}
          }
          if (bag.session && window.sessionStorage) {
            try {
              window.sessionStorage.clear();
              Object.keys(bag.session).forEach(function(k){
                try { window.sessionStorage.setItem(k, String(bag.session[k])); } catch(e) {}
              });
            } catch(e) {}
          }
          try { if (window.sessionStorage) window.sessionStorage.setItem(flagKey, '1'); } catch(e) {}
        } catch(e) {}
      })();
    """.trimIndent()
  }

  /**
   * Root-free, Accessibility-free native touch click dispatched directly to target account's WebView.
   * Uses the synchronous mainHandler (obeying VSync sync barriers) and cap=1 backpressure so
   * high-frequency clicks do not preempt frame rendering or build up a main-thread backlog.
   */
  fun dispatchClick(
    accountId: String,
    rx: Float,
    ry: Float,
    offsetPx: Int,
    showRipple: Boolean,
  ): Boolean {
    val wv = views[accountId] ?: return false
    val counter = inFlightClicks.computeIfAbsent(accountId) { AtomicInteger(0) }
    while (true) {
      val cur = counter.get()
      if (cur >= MAX_IN_FLIGHT_CLICKS) return false
      if (counter.compareAndSet(cur, cur + 1)) break
    }

    val posted = mainHandler.post {
      try {
        if (views[accountId] !== wv) return@post
        val w = wv.width
        val h = wv.height
        if (w <= 0 || h <= 0) return@post

        val dx = if (offsetPx > 0) Random.nextInt(-offsetPx, offsetPx + 1) else 0
        val dy = if (offsetPx > 0) Random.nextInt(-offsetPx, offsetPx + 1) else 0
        val x = (w * rx + dx).coerceIn(1f, (w - 1).toFloat())
        val y = (h * ry + dy).coerceIn(1f, (h - 1).toFloat())

        // Strictly monotonic timestamps (never in the future!) so 1ms..15ms intervals never cause
        // backward eventTime inversion or future-clock drift in Chromium's GestureProvider.
        val now = SystemClock.uptimeMillis()
        val prevTs = lastClickEventTimeMs[accountId] ?: 0L
        val ts = if (now >= prevTs) now else prevTs
        lastClickEventTimeMs[accountId] = ts

        val down = MotionEvent.obtain(ts, ts, MotionEvent.ACTION_DOWN, x, y, 0).apply {
          source = InputDevice.SOURCE_TOUCHSCREEN
        }
        val up = MotionEvent.obtain(ts, ts, MotionEvent.ACTION_UP, x, y, 0).apply {
          source = InputDevice.SOURCE_TOUCHSCREEN
        }
        wv.dispatchTouchEvent(down)
        wv.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()

        if (showRipple && accountId == activeAccountId && appInForeground && !isScreenLocked) {
          val prevRipple = lastRippleAtMs.get()
          if (now - prevRipple >= RIPPLE_MIN_INTERVAL_MS && lastRippleAtMs.compareAndSet(prevRipple, now)) {
            val evt = RippleEvent(
              id = now,
              rx = (x / w).coerceIn(0f, 1f),
              ry = (y / h).coerceIn(0f, 1f),
            )
            _lastRipple.value = evt
            clearRippleRunnable?.let { mainHandler.removeCallbacks(it) }
            val r = Runnable {
              if (_lastRipple.value?.id == evt.id) {
                _lastRipple.value = null
              }
            }
            clearRippleRunnable = r
            mainHandler.postDelayed(r, 360L)
          }
        }
      } finally {
        counter.decrementAndGet()
      }
    }
    if (!posted) {
      counter.decrementAndGet()
      return false
    }
    return true
  }

  private fun profileName(accountId: String): String = "acc_$accountId"

  private fun detectChromeMajor(defaultUa: String): String {
    val match = CHROME_MAJOR_REGEX.find(defaultUa)
    return match?.groupValues?.getOrNull(1) ?: "134"
  }

  @SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
  private fun createWebView(account: Account, desktopMode: Boolean): WebView {
    if (isDebuggableApp) {
      WebView.setWebContentsDebuggingEnabled(true)
    }
    val safeUrl = SecurityUtils.sanitizeGameUrl(account.url) ?: DEFAULT_GAME_URL

    val wv = KeepAliveWebView(appContext)
    wv.onViewportSizeChanged = { _, _ ->
      if (views[account.id] === wv) {
        pushViewportSizeToWebView(wv)
      }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      // Use RENDERER_PRIORITY_IMPORTANT with waivedWhenNotVisible = false so OS doesn't kill hang-up,
      // while our JS rAF/Audio throttler drops background power usage to near-zero.
      runCatching { wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false) }
    }
    wv.layoutParams = ViewGroup.LayoutParams(
      ViewGroup.LayoutParams.MATCH_PARENT,
      ViewGroup.LayoutParams.MATCH_PARENT,
    )

    if (isMultiProfileSupported) {
      runCatching { WebViewCompat.setProfile(wv, profileName(account.id)) }
    }

    val cm = getCookieManagerFor(account.id)
    cm.setAcceptCookie(true)
    cm.setAcceptThirdPartyCookies(wv, true)

    val ws = wv.settings
    val rawUa = ws.userAgentString.orEmpty()
    val chromeMajor = detectChromeMajor(rawUa)

    ws.apply {
      javaScriptEnabled = true
      domStorageEnabled = true
      @Suppress("DEPRECATION")
      databaseEnabled = true
      @Suppress("DEPRECATION")
      setGeolocationEnabled(false)
      allowFileAccess = false
      allowContentAccess = false
      @Suppress("DEPRECATION")
      allowFileAccessFromFileURLs = false
      @Suppress("DEPRECATION")
      allowUniversalAccessFromFileURLs = false
      mediaPlaybackRequiresUserGesture = false
      javaScriptCanOpenWindowsAutomatically = true
      useWideViewPort = true
      loadWithOverviewMode = true
      mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
      cacheMode = WebSettings.LOAD_DEFAULT
      setSupportZoom(false)
      builtInZoomControls = false
      displayZoomControls = false

      userAgentString = if (desktopMode) {
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeMajor.0.0.0 Safari/537.36"
      } else {
        // Reduced Mobile Chrome UA: remove '; wv' and 'Version/4.0' so bowser Chrome >= 91 check passes
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeMajor.0.0.0 Mobile Safari/537.36"
      }
    }

    // Trim Safe Browsing IPC overhead for whitelisted game WebViews
    if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
      runCatching { WebSettingsCompat.setSafeBrowsingEnabled(ws, false) }
    }

    // Complete Client Hints metadata
    if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
      runCatching {
        val brands = listOf(
          UserAgentMetadata.BrandVersion.Builder()
            .setBrand("Chromium")
            .setMajorVersion(chromeMajor)
            .setFullVersion("$chromeMajor.0.0.0")
            .build(),
          UserAgentMetadata.BrandVersion.Builder()
            .setBrand("Google Chrome")
            .setMajorVersion(chromeMajor)
            .setFullVersion("$chromeMajor.0.0.0")
            .build(),
          UserAgentMetadata.BrandVersion.Builder()
            .setBrand("Not-A.Brand")
            .setMajorVersion("99")
            .setFullVersion("99.0.0.0")
            .build(),
        )
        val meta = UserAgentMetadata.Builder()
          .setBrandVersionList(brands)
          .setFullVersion("$chromeMajor.0.0.0")
          .setPlatform(if (desktopMode) "Windows" else "Android")
          .setPlatformVersion(if (desktopMode) "10.0.0" else "14.0.0")
          .setArchitecture(if (desktopMode) "x86" else "arm")
          .setBitness(64)
          .setMobile(!desktopMode)
          .build()
        WebSettingsCompat.setUserAgentMetadata(ws, meta)
      }
    }

    val allowedOrigins = SecurityUtils.buildAllowedPreloadOrigins(safeUrl)

    // Inject SAB + Atomics + Wasm OOM + OPFS + RenderScale + WebGL Draw-Skip preload ONLY into trusted origins
    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
      runCatching {
        val dynamicPreload = getOrBuildPreloadScript()
        WebViewCompat.addDocumentStartJavaScript(wv, dynamicPreload, allowedOrigins)
      }
      pendingStorageRestore.remove(account.id)?.let { (importId, storageMap) ->
        for ((origin, bag) in storageMap) {
          runCatching {
            val restoreJs = buildSingleOriginStorageRestoreScript(importId, bag)
            WebViewCompat.addDocumentStartJavaScript(wv, restoreJs, setOf(origin))
          }
        }
      }
    }

    // Receive lightweight game readiness signals from trusted origins (replaces blind load timers)
    if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
      runCatching {
        WebViewCompat.addWebMessageListener(wv, "__bhBridge", allowedOrigins) { _, message, _, mainFrame, _ ->
          if (!mainFrame || views[account.id] !== wv) return@addWebMessageListener
          val type = message.data?.takeIf { it.length <= 128 }?.let { raw ->
            runCatching { org.json.JSONObject(raw).optString("type") }.getOrNull()
          }
          when (type) {
            "ready" -> markAccountReady(account.id)
            "stage_ready" -> markAccountEntering(account.id)
            "login" -> markAccountLogin(account.id)
            "loading" -> markAccountLoading(account.id)
            else -> return@addWebMessageListener
          }
          if (isDebuggableApp) Log.i("BigHeroWeb", "Game stage $type")
        }
      }
    }

    wv.webChromeClient = object : WebChromeClient() {
      override fun onConsoleMessage(msg: ConsoleMessage?): Boolean {
        if (isDebuggableApp && msg != null) {
          val text = msg.message().orEmpty()
          if (msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR || text.contains("[BigHero]")) {
            Log.w("BigHeroWeb", "[${msg.messageLevel()}] $text (${msg.sourceId()}:${msg.lineNumber()})")
          }
        }
        return true
      }
    }

    wv.webViewClient = object : WebViewClient() {
      override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
        if (request == null) return null
        val uri = request.url ?: return null
        val host = uri.host
        if (host == "127.0.0.1" || host == "localhost") return null
        if (cdnCache.shouldBlockTelemetry(uri)) {
          return cdnCache.emptyResponse()
        }
        val isGet = request.method.equals("GET", ignoreCase = true)
        if (isGet && nativeSabMode && CoopDocumentProxy.isEligibleGameDocument(
            scheme = uri.scheme,
            host = host,
            path = uri.path,
            acceptHeader = request.requestHeaders?.get("Accept"),
            isForMainFrame = request.isForMainFrame,
          )
        ) {
          val urlStr = uri.toString()
          val cookieHeader = runCatching { cm.getCookie(urlStr) }.getOrNull()
          val coopRes = CoopDocumentProxy.fetchWithCoopHeaders(
            urlStr = urlStr,
            requestHeaders = request.requestHeaders,
            cookieHeader = cookieHeader,
            onSetCookies = { setCookies ->
              setCookies.forEach { hdr -> runCatching { cm.setCookie(urlStr, hdr) } }
            },
          )
          if (coopRes != null) {
            return coopRes.toWebResourceResponse()
          }
        }
        if (isGet &&
          request.requestHeaders?.containsKey("Range") != true &&
          cdnCache.isCacheable(uri)
        ) {
          return cdnCache.fetchOrCache(uri.toString(), request.requestHeaders)
        }
        return null
      }

      override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val uri = request?.url ?: return false
        val scheme = uri.scheme?.lowercase()
        return scheme != "http" && scheme != "https"
      }

      override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
        super.onPageStarted(view, url, favicon)
        if (views[account.id] !== view) return
        if (isLoginPageUrl(url)) {
          markAccountLogin(account.id)
        } else if (_loadStates.value[account.id] != AccountLoadState.LOADING) {
          markAccountLoading(account.id)
        }
      }

      override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        super.doUpdateVisitedHistory(view, url, isReload)
        if (view == null || views[account.id] !== view) return
        if (isLoginPageUrl(url)) {
          markAccountLogin(account.id)
        } else if (_loadStates.value[account.id] == AccountLoadState.LOGIN) {
          if (isWanyiwanGamePageUrl(url)) {
            markAccountLoading(account.id)
          } else {
            markAccountReady(account.id)
          }
        }
      }

      override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        if (view == null || views[account.id] !== view) return
        applyRuntimePolicyForView(account.id, view, force = true)
        pushViewportSizeToWebView(view)
        if (isLoginPageUrl(url)) {
          if (_loadStates.value[account.id] != AccountLoadState.ERROR) {
            markAccountLogin(account.id)
          }
          return
        }
        val finishedHost = url?.let { runCatching { URI(it).host.orEmpty() }.getOrNull() }.orEmpty()
        val isWanyiwanGame = if (finishedHost.isNotEmpty()) {
          isWanyiwanGamePageUrl(url)
        } else {
          isWanyiwanGamePageUrl(safeUrl)
        }
        if (!isWanyiwanGame && finishedHost.isNotEmpty() && _loadStates.value[account.id] != AccountLoadState.ERROR) {
          markAccountReady(account.id)
        }
      }

      override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        Log.e("BigHeroWeb", "WebView renderer process gone (didCrash=${detail?.didCrash()}) — recovering without app crash")
        mainHandler.post {
          val affectedIds = views.keys.toList()
          views.values.forEach { deadWv ->
            runCatching {
              (deadWv.parent as? ViewGroup)?.removeView(deadWv)
              deadWv.destroy()
            }
          }
          views.clear()
          inFlightClicks.clear()
          lastClickEventTimeMs.clear()
          readyTimeoutRunnables.values.forEach { mainHandler.removeCallbacks(it) }
          readyTimeoutRunnables.clear()
          readyDeferreds.values.forEach { it.cancel() }
          readyDeferreds.clear()
          _loadStates.value = emptyMap()
          appliedFpsByAccount.clear()
          appliedMuteByAccount.clear()
          appliedScaleByAccount.clear()
          appliedSkipGpuByAccount.clear()
          if (affectedIds.isNotEmpty()) {
            onRendererCrashed?.invoke(affectedIds)
          }
        }
        return true
      }

      private fun showLoadFailure(view: WebView?, request: WebResourceRequest?) {
        if (request?.isForMainFrame == true && views[account.id] === view) {
          _loadStates.update { it + (account.id to AccountLoadState.ERROR) }
        }
      }

      override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
        super.onReceivedError(view, request, error)
        showLoadFailure(view, request)
        if (isDebuggableApp) {
          Log.e("BigHeroWeb", "NetErr ${error?.errorCode} ${error?.description} url=${request?.url}")
        } else {
          Log.w("BigHeroWeb", "NetErr ${error?.errorCode} host=${request?.url?.host}")
        }
      }

      override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
        super.onReceivedHttpError(view, request, errorResponse)
        showLoadFailure(view, request)
        if (isDebuggableApp) {
          Log.e("BigHeroWeb", "HttpErr ${errorResponse?.statusCode} url=${request?.url}")
        } else {
          Log.w("BigHeroWeb", "HttpErr ${errorResponse?.statusCode} host=${request?.url?.host}")
        }
      }
    }

    wv.loadInitialUrlWhenLaidOut(safeUrl)
    return wv
  }

  companion object {
    private val CHROME_MAJOR_REGEX = Regex("""Chrome/(\d+)""")
    private const val READY_FALLBACK_TIMEOUT_MS = 25_000L
    private const val RIPPLE_MIN_INTERVAL_MS = 250L
    private const val MAX_IN_FLIGHT_CLICKS = 1

    private val KNOWN_LOGIN_HOSTS = setOf(
      "auth.alipay.com",
      "my.alipay.com",
      "openauth.alipay.com",
      "passport.4399.com",
      "ptlogin.4399.com",
    )

    internal fun isLoginPageUrl(url: String?): Boolean {
      if (url.isNullOrBlank()) return false
      val uri = runCatching { URI(url) }.getOrNull() ?: return false
      val scheme = uri.scheme?.lowercase() ?: return false
      if (scheme != "http" && scheme != "https") return false
      val host = uri.host?.lowercase().orEmpty()
      if (host.isEmpty()) return false
      val path = uri.path?.lowercase().orEmpty()
      val root = SecurityUtils.rootDomain(host)
      if (root == "wanyiwan.top") {
        return path == "/login" ||
          path.startsWith("/login/") ||
          path == "/autologin" ||
          path.startsWith("/autologin/")
      }
      if (host in KNOWN_LOGIN_HOSTS) return true
      return host.startsWith("auth.") ||
        host.startsWith("login.") ||
        host.startsWith("passport.") ||
        host.startsWith("oauth.") ||
        host.startsWith("openauth.")
    }

    internal fun isWanyiwanGamePageUrl(url: String?): Boolean {
      if (url.isNullOrBlank()) return false
      val uri = runCatching { URI(url) }.getOrNull() ?: return false
      val host = uri.host?.lowercase().orEmpty()
      if (SecurityUtils.rootDomain(host) != "wanyiwan.top") return false
      if (isLoginPageUrl(url)) return false
      val path = uri.path?.lowercase().orEmpty()
      return path != "/home" &&
        !path.startsWith("/home/") &&
        path != "/portal" &&
        !path.startsWith("/portal/")
    }
  }
}
