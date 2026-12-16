package com.bighero.android.slot

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.SurfaceControlViewHost
import androidx.core.os.BundleCompat
import com.bighero.android.model.Account
import com.bighero.android.model.AccountLoadState
import com.bighero.android.model.LoginTokenCookie
import com.bighero.android.model.LoginTokenStorageBag
import com.bighero.android.web.RippleEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * Main-process Binder client managing a single remote WebView slot process (`:slot1`, `:slot2`, `:slot3`).
 * Automatically binds on demand, tracks per-slot accounts, and isolates process crashes so
 * a crash in `:slotN` never affects Slot 0 or other slots.
 */
class RemoteSlotClient(
  private val appContext: Context,
  val slotIndex: Int,
  private val onLoadStateChanged: (accountId: String, state: AccountLoadState) -> Unit,
  private val onRipple: (RippleEvent?) -> Unit,
  private val onSlotCrashed: (slotIndex: Int, affectedAccountIds: List<String>) -> Unit,
) {
  private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
  private val lock = Any()
  private val hostedAccountIds = ConcurrentHashMap.newKeySet<String>()

  @Volatile private var service: ISlotService? = null
  private var bound = false
  private var connectDeferred: CompletableDeferred<ISlotService?>? = null

  private val callback = object : ISlotCallback.Stub() {
    override fun onLoadStateChanged(accountId: String, state: Int) {
      val parsed = AccountLoadState.entries.getOrNull(state) ?: AccountLoadState.IDLE
      if (parsed == AccountLoadState.IDLE) {
        hostedAccountIds.remove(accountId)
      }
      onLoadStateChanged(accountId, parsed)
    }

    override fun onRipple(id: Long, rx: Float, ry: Float) {
      if (id < 0L) onRipple(null) else onRipple(RippleEvent(id, rx, ry))
    }

    override fun onRendererCrashed(affectedIds: Array<out String>?) {
      val ids = affectedIds?.toList().orEmpty().ifEmpty { hostedAccountIds.toList() }
      hostedAccountIds.removeAll(ids.toSet())
      if (ids.isNotEmpty()) {
        onSlotCrashed(slotIndex, ids)
      }
    }
  }

  private val connection = object : ServiceConnection {
    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
      val svc = ISlotService.Stub.asInterface(binder)
      runCatching { svc?.setCallback(callback) }
      val deferred = synchronized(lock) {
        service = svc
        connectDeferred
      }
      deferred?.complete(svc)
    }

    override fun onServiceDisconnected(name: ComponentName?) {
      handleRemoteProcessDeath("onServiceDisconnected")
    }

    override fun onBindingDied(name: ComponentName?) {
      handleRemoteProcessDeath("onBindingDied")
    }
  }

  private fun handleRemoteProcessDeath(reason: String) {
    Log.e(TAG, "Remote slot :slot$slotIndex died ($reason)")
    val affected = hostedAccountIds.toList()
    hostedAccountIds.clear()
    synchronized(lock) {
      service = null
      connectDeferred?.complete(null)
      connectDeferred = null
    }
    if (affected.isNotEmpty()) {
      onSlotCrashed(slotIndex, affected)
    }
  }

  private fun serviceClassForSlot(): Class<out BaseSlotWebViewService> = when (slotIndex) {
    1 -> Slot1Service::class.java
    2 -> Slot2Service::class.java
    3 -> Slot3Service::class.java
    else -> throw IllegalArgumentException("Unsupported remote slotIndex=$slotIndex")
  }

  suspend fun ensureConnected(timeoutMs: Long = 6_000L): ISlotService? {
    service?.let { return it }
    val deferred = synchronized(lock) {
      service?.let { return it }
      connectDeferred ?: CompletableDeferred<ISlotService?>().also { d ->
        connectDeferred = d
        if (!bound) {
          val intent = Intent(appContext, serviceClassForSlot())
          val flags = Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT
          bound = runCatching { appContext.bindService(intent, connection, flags) }.getOrDefault(false)
          if (!bound) {
            d.complete(null)
            connectDeferred = null
          }
        }
      }
    }
    return withTimeoutOrNull(timeoutMs) { deferred.await() }
  }

  fun isHosting(accountId: String): Boolean = hostedAccountIds.contains(accountId)

  fun hostedAccounts(): Set<String> = hostedAccountIds.toSet()

  suspend fun startAccount(account: Account, desktopMode: Boolean): Boolean {
    val svc = ensureConnected() ?: return false
    return withContext(Dispatchers.IO) {
      runCatching {
        hostedAccountIds.add(account.id)
        svc.startAccount(account.id, account.name, account.note, account.url, desktopMode)
        true
      }.getOrElse {
        hostedAccountIds.remove(account.id)
        false
      }
    }
  }

  fun stopAccount(accountId: String) {
    hostedAccountIds.remove(accountId)
    val svc = service ?: return
    runCatching { svc.stopAccount(accountId) }
    if (hostedAccountIds.isEmpty()) {
      unbind()
    }
  }

  fun updateThrottlePolicy(
    activeId: String?,
    inForeground: Boolean,
    isScreenLocked: Boolean = false,
    bgFps: Int,
    offScreenFps: Int,
    renderScale: Float,
    skipGpu: Boolean,
    nativeSab: Boolean,
    fullscreenMode: Boolean,
    clickingMinFps: Map<String, Int> = emptyMap(),
  ) {
    val svc = service ?: return
    val ids = clickingMinFps.keys.toTypedArray()
    val fpsArr = IntArray(ids.size) { clickingMinFps[ids[it]] ?: 0 }
    runCatching {
      svc.updateThrottlePolicy(activeId, inForeground, isScreenLocked, bgFps, offScreenFps, renderScale, skipGpu, nativeSab, fullscreenMode, ids, fpsArr)
    }.onFailure { Log.w(TAG, "Failed to update slot policy", it) }
  }

  fun dispatchClick(
    accountId: String,
    rx: Float,
    ry: Float,
    offsetPx: Int,
    showRipple: Boolean,
  ): Boolean {
    val svc = service ?: return false
    return try {
      svc.dispatchClick(accountId, rx, ry, offsetPx, showRipple)
    } catch (e: android.os.RemoteException) {
      Log.w(TAG, "Click dispatch failed", e)
      false
    }
  }

  fun clearRipple() {
    val svc = service ?: return
    runCatching { svc.clearRipple() }
  }

  suspend fun clearAccountData(accountId: String) {
    val svc = ensureConnected() ?: return
    withContext(Dispatchers.IO) {
      runCatching { svc.clearAccountData(accountId) }
    }
  }

  suspend fun attachSurface(
    accountId: String,
    hostToken: IBinder,
    displayId: Int,
    width: Int,
    height: Int,
  ): SurfaceControlViewHost.SurfacePackage? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    val svc = ensureConnected() ?: return null
    return withContext(Dispatchers.IO) {
      runCatching {
        val bundle = svc.attachSurface(accountId, hostToken, displayId, width, height) ?: return@runCatching null
        bundle.classLoader = SurfaceControlViewHost.SurfacePackage::class.java.classLoader
        BundleCompat.getParcelable(
          bundle,
          BaseSlotWebViewService.KEY_SURFACE_PACKAGE,
          SurfaceControlViewHost.SurfacePackage::class.java,
        )
      }.getOrNull()
    }
  }

  fun resizeSurface(width: Int, height: Int) {
    val svc = service ?: return
    runCatching { svc.resizeSurface(width, height) }
  }

  fun detachSurface() {
    val svc = service ?: return
    runCatching { svc.detachSurface() }
  }

  suspend fun exportCookies(accountId: String, url: String): List<LoginTokenCookie> {
    val svc = ensureConnected() ?: return emptyList()
    return withContext(Dispatchers.IO) {
      runCatching {
        val raw = svc.exportCookiesJson(accountId, url).orEmpty()
        json.decodeFromString<List<LoginTokenCookie>>(raw)
      }.getOrDefault(emptyList())
    }
  }

  suspend fun exportStorage(accountId: String): Map<String, LoginTokenStorageBag> {
    val svc = ensureConnected() ?: return emptyMap()
    return withContext(Dispatchers.IO) {
      runCatching {
        val raw = svc.exportStorageJson(accountId).orEmpty()
        json.decodeFromString<Map<String, LoginTokenStorageBag>>(raw)
      }.getOrDefault(emptyMap())
    }
  }

  suspend fun importLoginState(
    accountId: String,
    fallbackUrl: String,
    cookies: List<LoginTokenCookie>,
    storage: Map<String, LoginTokenStorageBag>,
  ) {
    val svc = ensureConnected() ?: return
    withContext(Dispatchers.IO) {
      runCatching {
        svc.importLoginStateJson(
          accountId,
          fallbackUrl,
          json.encodeToString(cookies),
          json.encodeToString(storage),
        )
      }
    }
  }

  fun unbind() {
    val wasBound: Boolean
    val svc: ISlotService?
    synchronized(lock) {
      wasBound = bound
      svc = service
      bound = false
      service = null
      connectDeferred?.complete(null)
      connectDeferred = null
    }
    hostedAccountIds.clear()
    runCatching { svc?.stopAll() }
    if (wasBound) {
      runCatching { appContext.unbindService(connection) }
    }
  }

  companion object {
    private const val TAG = "BigHeroSlotClient"
  }
}
