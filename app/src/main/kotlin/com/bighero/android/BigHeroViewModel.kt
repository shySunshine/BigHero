package com.bighero.android

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bighero.android.clicker.AutoClickerEngine
import com.bighero.android.data.AppStore
import com.bighero.android.data.SecurityUtils
import com.bighero.android.model.Account
import com.bighero.android.model.AccountLoadState
import com.bighero.android.model.AppSettings
import com.bighero.android.model.ClickPoint
import com.bighero.android.model.ClickerConfig
import com.bighero.android.model.ClickerPreset
import com.bighero.android.model.DEFAULT_GAME_URL
import com.bighero.android.model.LoginTokenAccountMeta
import com.bighero.android.model.LoginTokenPayload
import com.bighero.android.service.KeepAliveService
import com.bighero.android.slot.SlotAllocator
import com.bighero.android.timer.ServerClockSync
import com.bighero.android.timer.TimerScheduler
import com.bighero.android.timer.TimerState
import com.bighero.android.web.AccountRuntimeRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BigHeroUiState(
  val isInitialized: Boolean = false,
  val accounts: List<Account> = emptyList(),
  val activeAccountId: String? = null,
  val runningAccountIds: Set<String> = emptySet(),
  val clickingAccountIds: Set<String> = emptySet(),
  val clickerConfig: ClickerConfig = ClickerConfig(),
  val settings: AppSettings = AppSettings(),
  val isPickingPoints: Boolean = false,
  val isScreenLocked: Boolean = false,
  val darkTheme: Boolean = false,
  val webViewVersion: String = "",
  val multiProfileSupported: Boolean = false,
  val multiProcessSupported: Boolean = false,
  val reloadNonce: Int = 0,
  val toastMessage: String? = null,
) {
  val activeAccount: Account?
    get() = accounts.find { it.id == activeAccountId }

  val currentPreset: ClickerPreset
    get() {
      val pid = (activeAccountId?.let { clickerConfig.accountPresets[it] }) ?: clickerConfig.activePresetId
      return clickerConfig.presets.find { it.id == pid } ?: clickerConfig.presets.first()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class BigHeroViewModel(application: Application) : AndroidViewModel(application) {
  private val store = AppStore(application)
  private val diskDispatcher = Dispatchers.IO.limitedParallelism(1)
  val runtime = AccountRuntimeRouter(application)
  private val clickerEngine = AutoClickerEngine(runtime)

  private val _uiState = MutableStateFlow(BigHeroUiState())
  val uiState: StateFlow<BigHeroUiState> = _uiState.asStateFlow()

  private val _darkTheme = MutableStateFlow(false)
  val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

  // Decoupled & throttled click counts flow: avoids full-tree Compose recomposition & FGS IPC storms
  private val _clickerCounts = MutableStateFlow<Map<String, Long>>(emptyMap())
  val clickerCounts: StateFlow<Map<String, Long>> = _clickerCounts.asStateFlow()

  val accountLoadStates: StateFlow<Map<String, AccountLoadState>> = runtime.loadStates

  private val timerScheduler = TimerScheduler(
    workDispatcher = Dispatchers.Main.immediate,
    onTriggerStart = { accountId, autoLockScreen ->
      handleTimerTriggerStart(accountId, autoLockScreen)
    },
    onTriggerStop = { accountId ->
      handleTimerTriggerStop(accountId)
    },
  )
  val timerState: StateFlow<TimerState> = timerScheduler.state

  private var appInForeground: Boolean = true
  private var startAllJob: Job? = null
  private var timerLaunchJob: Job? = null

  init {
    viewModelScope.launch {
      var lastEmitMs = 0L
      var lastKeys: Set<String> = emptySet()
      clickerEngine.runningCounts.collect { counts ->
        val keys = counts.keys
        val keysChanged = keys != lastKeys
        val now = SystemClock.elapsedRealtime()
        if (keysChanged || now - lastEmitMs >= CLICK_COUNT_UI_THROTTLE_MS) {
          lastEmitMs = now
          _clickerCounts.value = counts
        }
        if (keysChanged) {
          lastKeys = keys.toSet()
          _uiState.update { it.copy(clickingAccountIds = lastKeys) }
          syncThrottlePolicy()
          syncKeepAliveService()
        }
      }
    }

    // Isolated crash recovery: only affected slot's accounts are stopped; other processes stay alive!
    runtime.onAccountsCrashed = { crashedIds ->
      startAllJob?.cancel()
      startAllJob = null
      crashedIds.forEach { clickerEngine.stop(it) }
      val crashedSet = crashedIds.toSet()
      val timerTarget = timerScheduler.state.value.targetAccountId
      if (timerScheduler.state.value.isActive && (timerTarget == null || crashedSet.contains(timerTarget))) {
        timerScheduler.cancel(stopIfRunning = false)
      }
      val activeId = _uiState.value.activeAccountId
      if (activeId != null && crashedSet.contains(activeId)) {
        runtime.clearRipple()
      }
      _uiState.update {
        it.copy(
          runningAccountIds = runtime.runningAccountIds(),
          isPickingPoints = if (activeId != null && crashedSet.contains(activeId)) false else it.isPickingPoints,
        )
      }
      syncKeepAliveService()
      if (activeId != null && crashedSet.contains(activeId)) {
        showToast("手机运行空间不足，已自动重连当前账号")
        startAccount(activeId)
      } else {
        showToast("手机运行空间不足，已暂停后台账号")
      }
    }

    // Load persisted state off Main thread so cold start Activity.onCreate is never blocked by disk I/O
    viewModelScope.launch {
      val loaded = withContext(diskDispatcher) {
        val rawAccounts = store.loadAccounts()
        val (slottedAccounts, migrated) = SlotAllocator.ensureSlotsAssigned(rawAccounts)
        if (migrated) {
          store.saveAccounts(slottedAccounts)
        }
        Triple(
          slottedAccounts,
          store.loadClickerConfig(),
          store.loadSettings(),
        )
      }
      val (accounts, clicker, settings) = loaded
      val firstId = accounts.firstOrNull()?.id
      val wvVersion = withContext(Dispatchers.Default) { runtime.getSystemWebViewVersion() }
      val multiProfile = runtime.isMultiProfileSupported
      val multiProcess = runtime.isMultiProcessSupported

      _darkTheme.value = settings.darkTheme
      _uiState.value = BigHeroUiState(
        isInitialized = true,
        accounts = accounts,
        activeAccountId = firstId,
        clickerConfig = clicker,
        settings = settings,
        darkTheme = settings.darkTheme,
        webViewVersion = wvVersion,
        multiProfileSupported = multiProfile,
        multiProcessSupported = multiProcess,
      )

      syncThrottlePolicy()
      if (firstId != null) {
        startAccount(firstId)
      }
      // Calibrate network/server clock quietly in background for exact second-precision timers
      launch {
        ServerClockSync.syncIfNeeded(settings.defaultUrl)
      }
    }
  }

  fun refreshServerClock() {
    val url = _uiState.value.activeAccount?.url ?: _uiState.value.settings.defaultUrl
    viewModelScope.launch {
      ServerClockSync.syncIfNeeded(url)
    }
  }

  private fun saveAccountsAsync(accounts: List<Account>) {
    viewModelScope.launch(diskDispatcher) { store.saveAccounts(accounts) }
  }

  private fun saveClickerConfigAsync(config: ClickerConfig) {
    viewModelScope.launch(diskDispatcher) { store.saveClickerConfig(config) }
  }

  private fun saveSettingsAsync(settings: AppSettings) {
    viewModelScope.launch(diskDispatcher) { store.saveSettings(settings) }
  }

  fun clearToast() {
    _uiState.update { it.copy(toastMessage = null) }
  }

  private fun showToast(msg: String) {
    _uiState.update { it.copy(toastMessage = msg) }
  }

  fun setDarkTheme(dark: Boolean) {
    val nextSettings = _uiState.value.settings.copy(darkTheme = dark)
    saveSettingsAsync(nextSettings)
    _darkTheme.value = dark
    _uiState.update { it.copy(darkTheme = dark, settings = nextSettings) }
  }

  fun toggleDarkTheme() {
    setDarkTheme(!_uiState.value.darkTheme)
  }

  fun setAppInForeground(inForeground: Boolean) {
    if (appInForeground == inForeground) return
    appInForeground = inForeground
    syncThrottlePolicy()
    syncKeepAliveService()
  }

  fun setScreenLocked(locked: Boolean) {
    if (_uiState.value.isScreenLocked == locked) return
    _uiState.update {
      it.copy(
        isScreenLocked = locked,
        isPickingPoints = if (locked) false else it.isPickingPoints,
      )
    }
    if (locked) {
      runtime.clearRipple()
    }
    syncThrottlePolicy()
    syncKeepAliveService()
  }

  fun scheduleClickerTimer(
    hour: Int,
    minute: Int,
    second: Int,
    durationSeconds: Long,
    autoLockScreen: Boolean,
  ) {
    val st = _uiState.value
    val acc = st.activeAccount
    if (acc == null) {
      showToast("请先添加一个账号")
      return
    }
    if (st.currentPreset.points.isEmpty()) {
      showToast("请先设置点击位置后再定时启动")
      return
    }

    val (_, isTomorrow) = timerScheduler.scheduleAtClockTime(
      hour = hour,
      minute = minute,
      second = second,
      durationSeconds = durationSeconds,
      autoLockScreen = autoLockScreen,
      accountId = acc.id,
      accountName = acc.name,
    )
    val dayText = if (isTomorrow) "明日" else "今日"
    val timeText = "%02d:%02d:%02d".format(
      hour.coerceIn(0, 23),
      minute.coerceIn(0, 59),
      second.coerceIn(0, 59),
    )
    val durTip = TimerScheduler.formatDurationLabel(durationSeconds)
    showToast("已定时：$dayText $timeText 启动连点（$durTip）")
  }

  fun startTimerNow() {
    timerScheduler.startNow()
  }

  fun cancelTimer() {
    timerLaunchJob?.cancel()
    timerLaunchJob = null
    timerScheduler.cancel(stopIfRunning = true)
    showToast("已取消定时启动")
  }

  private fun handleTimerTriggerStart(
    accountId: String?,
    autoLockScreen: Boolean,
  ): Boolean {
    val st = _uiState.value
    val targetId = accountId ?: st.activeAccountId ?: return false
    if (!runtime.isRunning(targetId)) {
      val targetAcc = st.accounts.find { it.id == targetId } ?: return false
      timerLaunchJob?.cancel()
      timerLaunchJob = viewModelScope.launch {
        runtime.startAccount(targetAcc, st.settings.desktopMode, st.settings.multiProcessMode)
        _uiState.update {
          it.copy(
            activeAccountId = targetId,
            runningAccountIds = runtime.runningAccountIds(),
          )
        }
        syncThrottlePolicy()
        syncKeepAliveService()
        // Wait for game WebGL canvas readiness before starting auto-clicks
        runtime.awaitReady(targetId, timeoutMs = 15_000L)
        val ts = timerScheduler.state.value
        if (!ts.isActive || (ts.targetAccountId != null && ts.targetAccountId != targetId)) {
          return@launch
        }
        if (runtime.isRunning(targetId)) {
          startClickerForAccount(targetId)
          if (autoLockScreen) setScreenLocked(true)
        }
      }
      showToast("定时已到，正在启动账号并等待游戏就绪")
      return true
    }
    val ok = startClickerForAccount(targetId)
    if (ok) {
      if (autoLockScreen) setScreenLocked(true)
      showToast("定时已到，自动连点已开启")
    }
    return ok
  }

  private fun handleTimerTriggerStop(accountId: String?) {
    val targetId = accountId ?: _uiState.value.activeAccountId
    if (targetId != null) {
      clickerEngine.stop(targetId)
    } else {
      clickerEngine.stopAll()
    }
    runtime.clearRipple()
    showToast("定时结束，已自动停止连点")
  }

  private fun presetForAccount(cfg: ClickerConfig, accountId: String): ClickerPreset? {
    val pid = cfg.accountPresets[accountId] ?: cfg.activePresetId
    return cfg.presets.find { it.id == pid } ?: cfg.presets.firstOrNull()
  }

  private fun minFpsForClickerInterval(intervalMs: Long): Int = when {
    intervalMs <= 35L -> 30
    intervalMs <= 100L -> 20
    intervalMs <= 250L -> 12
    else -> 8
  }

  private fun startClickerForAccount(id: String): Boolean {
    // Pin this account's current preset in accountPresets so creating/switching presets on another
    // account can never hijack or stop this account's running auto-clicker.
    val st = _uiState.value
    if (!st.clickerConfig.accountPresets.containsKey(id)) {
      val resolvedPid = presetForAccount(st.clickerConfig, id)?.id ?: st.clickerConfig.activePresetId
      val pinnedCfg = st.clickerConfig.copy(
        accountPresets = st.clickerConfig.accountPresets + (id to resolvedPid),
      )
      saveClickerConfigAsync(pinnedCfg)
      _uiState.update { it.copy(clickerConfig = pinnedCfg) }
    }

    val res = clickerEngine.start(
      accountId = id,
      presetProvider = { presetForAccount(_uiState.value.clickerConfig, id) },
      showRippleProvider = {
        val cur = _uiState.value
        cur.clickerConfig.showRipple && !cur.isScreenLocked && cur.activeAccountId == id
      },
    )
    if (res.isFailure) {
      showToast(res.exceptionOrNull()?.message ?: "无法开启连点")
      return false
    }
    return true
  }

  private fun syncThrottlePolicy() {
    val st = _uiState.value
    // When app black-screen lock mode is active, treat all accounts as power-saving background
    // so only essential heartbeat & logic stay running to prevent disconnects.
    val effectiveForeground = appInForeground && !st.isScreenLocked
    val clickingMinFps = buildMap {
      for (accId in st.clickingAccountIds) {
        val iv = presetForAccount(st.clickerConfig, accId)?.intervalMs ?: 300L
        put(accId, minFpsForClickerInterval(iv))
      }
    }
    runtime.updateThrottlePolicy(
      activeId = st.activeAccountId,
      inForeground = effectiveForeground,
      bgFps = st.settings.backgroundFps,
      offScreenFps = st.settings.screenOffFps,
      scale = st.settings.renderScale,
      skipGpu = st.settings.backgroundSkipGpu || st.isScreenLocked,
      nativeSab = st.settings.nativeSabMode,
      clickingMinFps = clickingMinFps,
    )
  }

  fun selectAccount(accountId: String) {
    _uiState.value.accounts.find { it.id == accountId } ?: return
    runtime.clearRipple()
    _uiState.update { it.copy(activeAccountId = accountId, isPickingPoints = false) }
    if (!runtime.isRunning(accountId)) {
      startAccount(accountId)
    } else {
      syncThrottlePolicy()
    }
  }

  fun startAccount(accountId: String) {
    val st = _uiState.value
    val acc = st.accounts.find { it.id == accountId } ?: return
    if (!runtime.isRunning(accountId) && st.runningAccountIds.size >= st.settings.maxConcurrent) {
      showToast("已达到最大同时在线上限（${st.settings.maxConcurrent} 个），请先停止其他账号或在设置中调高")
      return
    }
    viewModelScope.launch {
      runtime.startAccount(acc, st.settings.desktopMode, st.settings.multiProcessMode)
      _uiState.update {
        it.copy(
          activeAccountId = accountId,
          runningAccountIds = runtime.runningAccountIds(),
        )
      }
      syncThrottlePolicy()
      syncKeepAliveService()
    }
  }

  fun startAllAccounts() {
    val st = _uiState.value
    if (st.accounts.isEmpty()) {
      showToast("暂无可启动的账号")
      return
    }
    val max = st.settings.maxConcurrent
    val curRunning = runtime.runningAccountIds()
    if (curRunning.size >= max) {
      showToast("已达到最大同时在线上限（$max 个）")
      return
    }
    val candidates = st.accounts.filter { !runtime.isRunning(it.id) }.take(max - curRunning.size)
    if (candidates.isEmpty()) {
      showToast("全部账号均已在线")
      return
    }

    startAllJob?.cancel()
    startAllJob = viewModelScope.launch {
      // Strictly serialize startups (shorter wait when accounts run in distinct isolated processes)
      val multiProc = _uiState.value.settings.multiProcessMode && runtime.isMultiProcessSupported
      candidates.forEachIndexed { idx, acc ->
        val latest = _uiState.value
        if (runtime.runningAccountIds().size >= latest.settings.maxConcurrent) return@forEachIndexed
        if (!runtime.isRunning(acc.id)) {
          if (candidates.size > 1) {
            showToast("正在启动第 ${idx + 1}/${candidates.size} 个账号「${acc.name}」...")
          }
          runtime.startAccount(acc, latest.settings.desktopMode, latest.settings.multiProcessMode)
          val running = runtime.runningAccountIds()
          val nextActive = latest.activeAccountId?.takeIf { running.contains(it) } ?: acc.id
          _uiState.update {
            it.copy(
              activeAccountId = nextActive,
              runningAccountIds = running,
            )
          }
          syncThrottlePolicy()
          syncKeepAliveService()
          if (idx < candidates.lastIndex) {
            if (multiProc) {
              // Isolated processes compile Wasm in parallel across CPU cores; brief 2.5s stagger avoids I/O spike
              delay(2_500L)
            } else {
              runtime.awaitReady(acc.id, timeoutMs = 20_000L)
              delay(1_200L)
            }
          }
        }
      }
      val finalRunning = runtime.runningAccountIds().size
      showToast("已按序启动账号（在线 $finalRunning/${_uiState.value.settings.maxConcurrent}）")
    }
  }

  fun stopAccount(accountId: String) {
    startAllJob?.cancel()
    startAllJob = null
    if (timerScheduler.state.value.isActive && timerScheduler.state.value.targetAccountId == accountId) {
      timerLaunchJob?.cancel()
      timerLaunchJob = null
      timerScheduler.cancel(stopIfRunning = false)
    }
    clickerEngine.stop(accountId)
    runtime.clearRipple()
    runtime.stopAccount(accountId)
    val remainingRunning = runtime.runningAccountIds()
    _uiState.update {
      // If stopping the currently visible account while other accounts are still online,
      // switch activeAccountId to one of the remaining running accounts so GameWebViewStage
      // stays mounted and background local WebViews are never detached from the Window.
      val nextActive = if (it.activeAccountId == accountId && remainingRunning.isNotEmpty()) {
        it.accounts.firstOrNull { acc -> remainingRunning.contains(acc.id) }?.id ?: remainingRunning.first()
      } else {
        it.activeAccountId
      }
      it.copy(
        activeAccountId = nextActive,
        runningAccountIds = remainingRunning,
        isPickingPoints = if (it.activeAccountId == accountId) false else it.isPickingPoints,
      )
    }
    syncThrottlePolicy()
    syncKeepAliveService()
  }

  fun reloadActiveAccount() {
    val st = _uiState.value
    val id = st.activeAccountId ?: return
    val acc = st.accounts.find { it.id == id } ?: return
    // Hard-recreate WebView instance so even a stuck renderer / frozen iframe / leaked Wasm heap recovers 100% cleanly
    if (timerScheduler.state.value.isActive && timerScheduler.state.value.targetAccountId == id) {
      timerScheduler.cancel(stopIfRunning = false)
    }
    clickerEngine.stop(id)
    runtime.clearRipple()
    viewModelScope.launch {
      if (runtime.isRunning(id)) {
        runtime.flushCookies(id)
        runtime.stopAccount(id)
      }
      runtime.startAccount(acc, st.settings.desktopMode, st.settings.multiProcessMode)
      _uiState.update {
        it.copy(
          runningAccountIds = runtime.runningAccountIds(),
          reloadNonce = it.reloadNonce + 1,
        )
      }
      syncThrottlePolicy()
      syncKeepAliveService()
      showToast("正在重新加载「${acc.name}」")
    }
  }

  fun addAccount(name: String, note: String, url: String) {
    val st = _uiState.value
    val rawCandidate = url.trim().ifBlank { st.settings.defaultUrl }
    val cleanUrl = SecurityUtils.sanitizeGameUrl(rawCandidate)
    if (cleanUrl == null) {
      showToast("请输入正确的游戏地址")
      return
    }
    val assignedSlot = SlotAllocator.allocateNextSlot(st.accounts)
    val acc = Account(
      id = store.newId(),
      name = name.trim().ifBlank { "账号 ${st.accounts.size + 1}" },
      note = note.trim(),
      url = cleanUrl,
      slotIndex = assignedSlot,
    )
    val next = st.accounts + acc
    saveAccountsAsync(next)
    _uiState.update { it.copy(accounts = next) }
    startAccount(acc.id)
    showToast("已创建并启动「${acc.name}」")
  }

  fun deleteAccount(accountId: String) {
    startAllJob?.cancel()
    startAllJob = null
    if (timerScheduler.state.value.isActive && timerScheduler.state.value.targetAccountId == accountId) {
      timerScheduler.cancel(stopIfRunning = false)
    }
    clickerEngine.stop(accountId)
    val st = _uiState.value
    val targetAcc = st.accounts.find { it.id == accountId }
    runtime.stopAccount(accountId)
    if (targetAcc != null) {
      viewModelScope.launch {
        runtime.clearAccountData(targetAcc, st.settings.multiProcessMode)
      }
    }
    val next = st.accounts.filterNot { it.id == accountId }
    saveAccountsAsync(next)

    val nextActive = if (st.activeAccountId == accountId) next.firstOrNull()?.id else st.activeAccountId
    var nextClickerCfg = st.clickerConfig
    if (nextClickerCfg.accountPresets.containsKey(accountId)) {
      nextClickerCfg = nextClickerCfg.copy(accountPresets = nextClickerCfg.accountPresets - accountId)
      saveClickerConfigAsync(nextClickerCfg)
    }

    _uiState.update {
      it.copy(
        accounts = next,
        activeAccountId = nextActive,
        clickerConfig = nextClickerCfg,
        runningAccountIds = runtime.runningAccountIds(),
      )
    }
    syncKeepAliveService()
    showToast("账号已删除")
  }

  fun renameAccount(accountId: String, name: String, note: String) {
    val cleanName = name.trim()
    if (cleanName.isBlank()) {
      showToast("账号名称不能为空")
      return
    }
    val cleanNote = note.trim()
    val next = _uiState.value.accounts.map { acc ->
      if (acc.id == accountId) acc.copy(name = cleanName, note = cleanNote) else acc
    }
    saveAccountsAsync(next)
    _uiState.update { it.copy(accounts = next) }
    showToast("账号已重命名为「$cleanName」")
  }

  fun exportActiveLoginToken(onReady: (String) -> Unit) {
    val st = _uiState.value
    val acc = st.activeAccount ?: run {
      showToast("请先选择一个账号")
      return
    }
    viewModelScope.launch {
      val cookies = runtime.exportCookies(acc, st.settings.multiProcessMode)
      val storage = runtime.exportStorage(acc, st.settings.multiProcessMode)
      if (cookies.isEmpty() && storage.isEmpty()) {
        showToast("当前账号还没有可导出的登录信息，请先登录游戏")
        return@launch
      }
      val token = withContext(Dispatchers.Default) {
        store.encodeLoginToken(
          LoginTokenPayload(
            v = 1,
            app = "BigHero",
            exportedAt = System.currentTimeMillis(),
            account = LoginTokenAccountMeta(
              name = acc.name,
              note = acc.note,
              url = acc.url,
            ),
            accountName = acc.name,
            accountNote = acc.note,
            url = acc.url,
            cookies = cookies,
            storage = storage,
          ),
        )
      }
      onReady(token)
      showToast("已复制「${acc.name}」的登录码")
    }
  }

  suspend fun inspectLoginTokenAsync(rawToken: String): Result<LoginTokenPayload> {
    return withContext(Dispatchers.Default) {
      store.parseLoginToken(rawToken)
    }
  }

  fun importLoginToken(rawToken: String, targetName: String, overwriteActive: Boolean) {
    viewModelScope.launch {
      val parsed = withContext(Dispatchers.Default) { store.parseLoginToken(rawToken) }
      if (parsed.isFailure) {
        showToast(parsed.exceptionOrNull()?.message ?: "登录信息解析失败")
        return@launch
      }
      val payload = parsed.getOrThrow()
      val st = _uiState.value
      val safePayloadUrl = SecurityUtils.sanitizeGameUrl(payload.resolvedUrl)
        ?: SecurityUtils.sanitizeGameUrl(st.settings.defaultUrl)
        ?: DEFAULT_GAME_URL

      val targetAcc = if (overwriteActive && st.activeAccount != null) {
        st.activeAccount!!
      } else {
        val acc = Account(
          id = store.newId(),
          name = targetName.trim().ifBlank { payload.resolvedName.ifBlank { "导入账号 ${st.accounts.size + 1}" } },
          note = payload.resolvedNote,
          url = safePayloadUrl,
          slotIndex = SlotAllocator.allocateNextSlot(st.accounts),
        )
        val next = st.accounts + acc
        saveAccountsAsync(next)
        _uiState.update { it.copy(accounts = next) }
        acc
      }

      if (runtime.isRunning(targetAcc.id)) {
        stopAccount(targetAcc.id)
      }
      runtime.importLoginState(
        account = targetAcc,
        multiProcessMode = _uiState.value.settings.multiProcessMode,
        cookies = payload.cookies,
        storage = payload.storage,
      )
      startAccount(targetAcc.id)
      showToast("已导入「${targetAcc.name}」")
    }
  }

  // ---------- Auto-Clicker Controls ----------
  fun toggleClickerForActive() {
    val id = _uiState.value.activeAccountId ?: return
    // Only cancel an active scheduled timer when manually toggling that SAME target account,
    // so toggling Account B never cancels Account A's waiting timer or running stop-countdown.
    val ts = timerScheduler.state.value
    if (ts.isActive && (ts.targetAccountId == null || ts.targetAccountId == id)) {
      timerLaunchJob?.cancel()
      timerLaunchJob = null
      timerScheduler.cancel(stopIfRunning = false)
    }
    if (clickerEngine.isRunning(id)) {
      clickerEngine.stop(id)
      runtime.clearRipple()
    } else {
      startClickerForAccount(id)
    }
  }

  fun stopAllClickers() {
    timerLaunchJob?.cancel()
    timerLaunchJob = null
    if (timerScheduler.state.value.isActive) {
      timerScheduler.cancel(stopIfRunning = false)
    }
    clickerEngine.stopAll()
    runtime.clearRipple()
    showToast("已停止全部连点")
  }

  fun setPickingPoints(active: Boolean) {
    val id = _uiState.value.activeAccountId
    if (active && (id == null || !runtime.isRunning(id))) {
      showToast("请先启动当前账号后再选点")
      return
    }
    if (active && id != null && clickerEngine.isRunning(id)) {
      clickerEngine.stop(id)
      runtime.clearRipple()
      showToast("选点期间已暂停当前账号连点")
    }
    _uiState.update { it.copy(isPickingPoints = active) }
  }

  fun addClickPoint(rx: Float, ry: Float) {
    val st = _uiState.value
    val preset = st.currentPreset
    val pt = ClickPoint(id = store.newId(), rx = rx.coerceIn(0f, 1f), ry = ry.coerceIn(0f, 1f))
    updatePreset(preset.copy(points = preset.points + pt))
  }

  fun undoLastClickPoint() {
    val preset = _uiState.value.currentPreset
    if (preset.points.isEmpty()) return
    updatePreset(preset.copy(points = preset.points.dropLast(1)))
  }

  fun deleteClickPoint(pointId: String) {
    val preset = _uiState.value.currentPreset
    updatePreset(preset.copy(points = preset.points.filterNot { it.id == pointId }))
  }

  fun clearClickPoints() {
    val preset = _uiState.value.currentPreset
    updatePreset(preset.copy(points = emptyList()))
  }

  fun selectPreset(presetId: String) {
    val st = _uiState.value
    val oldFallback = st.clickerConfig.activePresetId
    val preserved = st.clickerConfig.accountPresets.toMutableMap()
    // Preserve other accounts that were implicitly using the old global fallback
    for (acc in st.accounts) {
      if (acc.id != st.activeAccountId && !preserved.containsKey(acc.id)) {
        preserved[acc.id] = oldFallback
      }
    }
    st.activeAccountId?.let { preserved[it] = presetId }
    val nextCfg = st.clickerConfig.copy(activePresetId = presetId, accountPresets = preserved)
    saveClickerConfigAsync(nextCfg)
    _uiState.update { it.copy(clickerConfig = nextCfg) }
  }

  fun createPreset(name: String) {
    val st = _uiState.value
    val p = ClickerPreset(
      id = store.newId(),
      name = name.trim().ifBlank { "方案 ${st.clickerConfig.presets.size + 1}" },
    )
    val oldFallback = st.clickerConfig.activePresetId
    val preserved = st.clickerConfig.accountPresets.toMutableMap()
    for (acc in st.accounts) {
      if (acc.id != st.activeAccountId && !preserved.containsKey(acc.id)) {
        preserved[acc.id] = oldFallback
      }
    }
    st.activeAccountId?.let { preserved[it] = p.id }
    val nextCfg = st.clickerConfig.copy(
      presets = st.clickerConfig.presets + p,
      activePresetId = p.id,
      accountPresets = preserved,
    )
    saveClickerConfigAsync(nextCfg)
    _uiState.update { it.copy(clickerConfig = nextCfg) }
  }

  fun renameCurrentPreset(name: String) {
    val trimmed = name.trim()
    if (trimmed.isBlank()) return
    val cur = _uiState.value.currentPreset
    updatePreset(cur.copy(name = trimmed))
    showToast("方案已重命名为「$trimmed」")
  }

  fun deleteCurrentPreset() {
    val st = _uiState.value
    if (st.clickerConfig.presets.size <= 1) {
      showToast("至少保留一个连点方案")
      return
    }
    val cur = st.currentPreset
    val remain = st.clickerConfig.presets.filterNot { it.id == cur.id }
    val cleanedMappings = st.clickerConfig.accountPresets.filterValues { it != cur.id }
    val nextCfg = st.clickerConfig.copy(
      presets = remain,
      activePresetId = remain.first().id,
      accountPresets = cleanedMappings,
    )
    saveClickerConfigAsync(nextCfg)
    _uiState.update { it.copy(clickerConfig = nextCfg) }
  }

  fun updatePresetParams(intervalMs: Long, jitterPct: Int, offsetPx: Int) {
    val cur = _uiState.value.currentPreset
    val sanitized = cur.copy(
      intervalMs = intervalMs.coerceIn(1L, 60000L),
      jitterPct = jitterPct.coerceIn(0, 50),
      offsetPx = offsetPx.coerceIn(0, 30),
    )
    if (sanitized == cur) return
    updatePreset(sanitized)
    if (_uiState.value.clickingAccountIds.isNotEmpty()) {
      syncThrottlePolicy()
    }
  }

  fun setShowRipple(enabled: Boolean) {
    val nextCfg = _uiState.value.clickerConfig.copy(showRipple = enabled)
    saveClickerConfigAsync(nextCfg)
    _uiState.update { it.copy(clickerConfig = nextCfg) }
  }

  fun updateSettings(next: AppSettings) {
    val prev = _uiState.value.settings
    val safeDefaultUrl = SecurityUtils.sanitizeGameUrl(next.defaultUrl) ?: prev.defaultUrl
    val sanitized = next.copy(defaultUrl = safeDefaultUrl)
    if (sanitized == prev) return

    saveSettingsAsync(sanitized)
    _darkTheme.value = sanitized.darkTheme
    _uiState.update { it.copy(settings = sanitized, darkTheme = sanitized.darkTheme) }
    syncThrottlePolicy()
    syncKeepAliveService()
    if (sanitized.multiProcessMode != prev.multiProcessMode && _uiState.value.runningAccountIds.isNotEmpty()) {
      showToast("多开防卡顿设置已更新，重启账号后生效")
    } else if (sanitized.desktopMode != prev.desktopMode && _uiState.value.runningAccountIds.isNotEmpty()) {
      showToast("电脑版画面设置已更新，刷新后生效")
    } else if (sanitized.nativeSabMode != prev.nativeSabMode && _uiState.value.runningAccountIds.isNotEmpty()) {
      showToast("游戏加载加速已更新，刷新后生效")
    }
  }

  private fun updatePreset(updated: ClickerPreset) {
    val st = _uiState.value
    val nextPresets = st.clickerConfig.presets.map { if (it.id == updated.id) updated else it }
    val nextCfg = st.clickerConfig.copy(presets = nextPresets)
    saveClickerConfigAsync(nextCfg)
    _uiState.update { it.copy(clickerConfig = nextCfg) }
  }

  private fun syncKeepAliveService() {
    val st = _uiState.value
    KeepAliveService.sync(
      context = getApplication(),
      enabled = st.settings.keepAliveEnabled,
      online = st.runningAccountIds.size,
      clicking = st.clickingAccountIds.size,
      inBackground = !appInForeground || st.isScreenLocked,
    )
  }

  override fun onCleared() {
    startAllJob?.cancel()
    startAllJob = null
    timerLaunchJob?.cancel()
    timerLaunchJob = null
    timerScheduler.shutdown()
    clickerEngine.shutdown()
    runtime.shutdown()
    KeepAliveService.sync(
      context = getApplication(),
      enabled = false,
      online = 0,
      clicking = 0,
      inBackground = false,
    )
    super.onCleared()
  }

  companion object {
    private const val CLICK_COUNT_UI_THROTTLE_MS = 200L
  }
}
