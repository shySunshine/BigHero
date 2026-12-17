package com.bighero.android.web

import android.content.Context
import android.os.Build
import android.os.IBinder
import android.view.SurfaceControlViewHost
import android.webkit.WebView
import com.bighero.android.clicker.ClickDispatcher
import com.bighero.android.model.Account
import com.bighero.android.model.AccountLoadState
import com.bighero.android.model.LoginTokenCookie
import com.bighero.android.model.LoginTokenStorageBag
import com.bighero.android.slot.RemoteSlotClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Unified multi-process WebView runtime facade:
 * - Slot 0 (or API < 30 / single-process mode): runs in Main process via [localPool]
 * - Slots 1..3 (API 30+ with multiProcessMode=true): run in dedicated `:slot1`..`:slot3` processes
 *   via [RemoteSlotClient] + SurfaceControlViewHost, giving each account its own Chromium renderer
 *   process, V8 heap, and crash boundary.
 */
class AccountRuntimeRouter(private val appContext: Context) : ClickDispatcher {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  val localPool = WebViewPool(appContext)

  private val remoteClients = ConcurrentHashMap<Int, RemoteSlotClient>()
  private val activeSlotByAccount = ConcurrentHashMap<String, Int>()
  private val remoteReadyDeferreds = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

  private val _loadStates = MutableStateFlow<Map<String, AccountLoadState>>(emptyMap())
  val loadStates: StateFlow<Map<String, AccountLoadState>> = _loadStates.asStateFlow()

  private val _lastRipple = MutableStateFlow<RippleEvent?>(null)
  val lastRipple: StateFlow<RippleEvent?> = _lastRipple.asStateFlow()

  @Volatile private var attachedRemoteSlot: Int? = null
  @Volatile private var lastStageWidth: Int = 0
  @Volatile private var lastStageHeight: Int = 0

  /** Invoked when either local renderer or a specific remote slot process crashes. */
  var onAccountsCrashed: ((affectedIds: List<String>) -> Unit)? = null

  val isMultiProcessSupported: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

  val isMultiProfileSupported: Boolean
    get() = localPool.isMultiProfileSupported

  init {
    localPool.onRendererCrashed = { crashedIds ->
      crashedIds.forEach { activeSlotByAccount.remove(it) }
      _loadStates.update { it - crashedIds.toSet() }
      onAccountsCrashed?.invoke(crashedIds)
    }

    scope.launch {
      localPool.loadStates.collect { localMap ->
        _loadStates.update { current ->
          val remoteOnly = current.filterKeys { (activeSlotByAccount[it] ?: 0) > 0 }
          remoteOnly + localMap
        }
      }
    }

    scope.launch {
      localPool.lastRipple.collect { rp ->
        _lastRipple.value = rp
      }
    }
  }

  fun getSystemWebViewVersion(): String = localPool.getSystemWebViewVersion()

  fun runningAccountIds(): Set<String> = activeSlotByAccount.keys.toSet()

  override fun isRunning(accountId: String): Boolean = activeSlotByAccount.containsKey(accountId)

  fun isViewVisible(accountId: String): Boolean {
    val slot = activeSlotByAccount[accountId] ?: return false
    return if (slot == 0) localPool.isViewVisible(accountId) else attachedRemoteSlot == slot
  }

  fun isRemoteRunning(accountId: String): Boolean = (activeSlotByAccount[accountId] ?: 0) > 0

  fun runningSlotOf(accountId: String): Int? = activeSlotByAccount[accountId]

  fun localRunningViews(): Map<String, WebView> = localPool.allRunningViews()

  private fun resolvedSlotFor(account: Account, multiProcessMode: Boolean): Int {
    return if (isMultiProcessSupported && multiProcessMode && account.slotIndex in 1..3) {
      account.slotIndex
    } else {
      0
    }
  }

  private fun getOrCreateRemoteClient(slotIndex: Int): RemoteSlotClient {
    return remoteClients.computeIfAbsent(slotIndex) { idx ->
      RemoteSlotClient(
        appContext = appContext,
        slotIndex = idx,
        onLoadStateChanged = { accountId, state ->
          if (state == AccountLoadState.IDLE) {
            remoteReadyDeferreds.remove(accountId)?.complete(Unit)
            _loadStates.update { it - accountId }
          } else {
            _loadStates.update { it + (accountId to state) }
            if (state == AccountLoadState.READY || state == AccountLoadState.LOGIN) {
              remoteReadyDeferreds[accountId]?.complete(Unit)
            }
          }
        },
        onRipple = { rp ->
          _lastRipple.value = rp
        },
        onSlotCrashed = { crashedSlot, affectedIds ->
          if (attachedRemoteSlot == crashedSlot) {
            attachedRemoteSlot = null
          }
          affectedIds.forEach { id ->
            activeSlotByAccount.remove(id)
            remoteReadyDeferreds.remove(id)?.complete(Unit)
          }
          _loadStates.update { it - affectedIds.toSet() }
          scope.launch { onAccountsCrashed?.invoke(affectedIds) }
        },
      )
    }
  }

  suspend fun startAccount(
    account: Account,
    desktopMode: Boolean,
    multiProcessMode: Boolean,
  ): Boolean {
    if (isRunning(account.id)) return true
    val targetSlot = resolvedSlotFor(account, multiProcessMode)
    if (targetSlot == 0) {
      withContext(Dispatchers.Main.immediate) {
        localPool.getOrCreate(account, desktopMode)
        activeSlotByAccount[account.id] = 0
      }
      return true
    }

    val client = getOrCreateRemoteClient(targetSlot)
    remoteReadyDeferreds[account.id] = CompletableDeferred()
    _loadStates.update { it + (account.id to AccountLoadState.LOADING) }

    // If this account was previously logged in via Main process and the remote slot has no cookies yet,
    // automatically migrate its cookies before loading so the user doesn't have to log in again.
    runCatching {
      val remoteCookies = client.exportCookies(account.id, account.url)
      if (remoteCookies.isEmpty()) {
        val localCookies = localPool.exportCookies(account.id, account.url)
        if (localCookies.isNotEmpty()) {
          client.importLoginState(account.id, account.url, localCookies, emptyMap())
        }
      }
    }

    val started = client.startAccount(account, desktopMode)
    if (started) {
      activeSlotByAccount[account.id] = targetSlot
      val sw = lastStageWidth
      val sh = lastStageHeight
      if (sw > 0 && sh > 0) {
        client.resizeSurface(sw, sh)
      }
      return true
    }

    // Seamless fallback to local main-process WebViewPool if remote slot bind fails
    remoteReadyDeferreds.remove(account.id)?.cancel()
    withContext(Dispatchers.Main.immediate) {
      localPool.getOrCreate(account, desktopMode)
      activeSlotByAccount[account.id] = 0
    }
    return true
  }

  suspend fun awaitReady(accountId: String, timeoutMs: Long = 20_000L): Boolean {
    val slot = activeSlotByAccount[accountId] ?: return true
    if (slot == 0) {
      return localPool.awaitReady(accountId, timeoutMs)
    }
    val state = _loadStates.value[accountId]
    if (state == AccountLoadState.READY || state == AccountLoadState.LOGIN) return true
    val deferred = remoteReadyDeferreds[accountId] ?: return true
    return withTimeoutOrNull(timeoutMs) {
      deferred.await()
      true
    } ?: false
  }

  fun stopAccount(accountId: String) {
    val slot = activeSlotByAccount.remove(accountId) ?: return
    remoteReadyDeferreds.remove(accountId)?.cancel()
    _loadStates.update { it - accountId }
    if (slot == 0) {
      localPool.stop(accountId)
    } else {
      remoteClients[slot]?.stopAccount(accountId)
    }
  }

  fun flushCookies(accountId: String) {
    val slot = activeSlotByAccount[accountId] ?: return
    if (slot == 0) {
      runCatching { localPool.getCookieManagerFor(accountId).flush() }
    }
  }

  fun updateStageSize(width: Int, height: Int) {
    if (width <= 0 || height <= 0) return
    if (lastStageWidth == width && lastStageHeight == height) return
    lastStageWidth = width
    lastStageHeight = height
    for ((_, client) in remoteClients) {
      client.resizeSurface(width, height)
    }
  }

  fun updateThrottlePolicy(
    activeId: String?,
    inForeground: Boolean,
    isScreenLocked: Boolean = false,
    bgFps: Int,
    offScreenFps: Int,
    scale: Float,
    skipGpu: Boolean,
    nativeSab: Boolean,
    fullscreenMode: Boolean = true,
    clickingMinFps: Map<String, Int> = emptyMap(),
  ) {
    localPool.updateThrottlePolicy(
      activeId = activeId,
      inForeground = inForeground,
      isScreenLocked = isScreenLocked,
      bgFps = bgFps,
      offScreenFps = offScreenFps,
      scale = scale,
      skipGpu = skipGpu,
      nativeSab = nativeSab,
      fullscreenMode = fullscreenMode,
      clickingMinFps = clickingMinFps,
    )
    for ((_, client) in remoteClients) {
      client.updateThrottlePolicy(
        activeId = activeId,
        inForeground = inForeground,
        isScreenLocked = isScreenLocked,
        bgFps = bgFps,
        offScreenFps = offScreenFps,
        renderScale = scale,
        skipGpu = skipGpu,
        nativeSab = nativeSab,
        fullscreenMode = fullscreenMode,
        clickingMinFps = clickingMinFps,
      )
    }
  }

  override fun dispatchClick(
    accountId: String,
    rx: Float,
    ry: Float,
    offsetPx: Int,
    showRipple: Boolean,
  ): Boolean {
    val slot = activeSlotByAccount[accountId] ?: return false
    return if (slot == 0) {
      localPool.dispatchClick(accountId, rx, ry, offsetPx, showRipple)
    } else {
      remoteClients[slot]?.dispatchClick(accountId, rx, ry, offsetPx, showRipple) ?: false
    }
  }

  fun clearRipple() {
    localPool.clearRipple()
    for ((_, client) in remoteClients) {
      client.clearRipple()
    }
    _lastRipple.value = null
  }

  suspend fun clearAccountData(account: Account, multiProcessMode: Boolean) {
    val slot = resolvedSlotFor(account, multiProcessMode)
    if (slot == 0) {
      withContext(Dispatchers.Main.immediate) {
        localPool.clearAccountData(account.id)
      }
    } else {
      getOrCreateRemoteClient(slot).clearAccountData(account.id)
    }
  }

  suspend fun attachRemoteSurface(
    accountId: String,
    hostToken: IBinder,
    displayId: Int,
    width: Int,
    height: Int,
  ): SurfaceControlViewHost.SurfacePackage? {
    val slot = activeSlotByAccount[accountId] ?: return null
    if (slot <= 0) return null

    // Detach any other slot currently holding a SurfaceControlViewHost
    val prevSlot = attachedRemoteSlot
    if (prevSlot != null && prevSlot != slot) {
      remoteClients[prevSlot]?.detachSurface()
    }
    attachedRemoteSlot = null
    val surface = remoteClients[slot]?.attachSurface(accountId, hostToken, displayId, width, height)
    if (surface != null) attachedRemoteSlot = slot
    return surface
  }

  fun resizeRemoteSurface(accountId: String, width: Int, height: Int) {
    val slot = activeSlotByAccount[accountId] ?: return
    if (slot > 0) {
      remoteClients[slot]?.resizeSurface(width, height)
    }
  }

  fun detachRemoteSurface(accountId: String? = null) {
    val targetSlot = accountId?.let { activeSlotByAccount[it] } ?: attachedRemoteSlot
    if (targetSlot != null && targetSlot > 0) {
      remoteClients[targetSlot]?.detachSurface()
      if (attachedRemoteSlot == targetSlot) {
        attachedRemoteSlot = null
      }
    }
  }

  suspend fun exportCookies(account: Account, multiProcessMode: Boolean): List<LoginTokenCookie> {
    val slot = activeSlotByAccount[account.id] ?: resolvedSlotFor(account, multiProcessMode)
    return if (slot == 0) {
      localPool.exportCookies(account.id, account.url)
    } else {
      getOrCreateRemoteClient(slot).exportCookies(account.id, account.url)
    }
  }

  suspend fun exportStorage(account: Account, multiProcessMode: Boolean): Map<String, LoginTokenStorageBag> {
    val slot = activeSlotByAccount[account.id] ?: resolvedSlotFor(account, multiProcessMode)
    return if (slot == 0) {
      localPool.exportStorage(account.id)
    } else {
      getOrCreateRemoteClient(slot).exportStorage(account.id)
    }
  }

  suspend fun importLoginState(
    account: Account,
    multiProcessMode: Boolean,
    cookies: List<LoginTokenCookie>,
    storage: Map<String, LoginTokenStorageBag>,
  ) {
    val slot = resolvedSlotFor(account, multiProcessMode)
    if (slot == 0) {
      localPool.importLoginState(account.id, account.url, cookies, storage)
    } else {
      getOrCreateRemoteClient(slot).importLoginState(account.id, account.url, cookies, storage)
    }
  }

  fun shutdown() {
    activeSlotByAccount.clear()
    remoteReadyDeferreds.values.forEach { it.cancel() }
    remoteReadyDeferreds.clear()
    for ((_, client) in remoteClients) {
      client.unbind()
    }
    remoteClients.clear()
    localPool.shutdown()
    scope.cancel()
  }
}
