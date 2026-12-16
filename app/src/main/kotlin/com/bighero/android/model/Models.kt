package com.bighero.android.model

import kotlinx.serialization.Serializable

const val DEFAULT_GAME_URL = "https://www.wanyiwan.top/game/xxyx2060170000354938"
const val LOGIN_TOKEN_PREFIX = "BHLOGIN1:"

@Serializable
data class Account(
  val id: String,
  val name: String,
  val note: String = "",
  val url: String = DEFAULT_GAME_URL,
  // 持久化进程槽位（0 = 主进程，1..3 = 独立子进程 :slot1..:slot3；-1 表示待分配）
  val slotIndex: Int = -1,
)

@Serializable
data class ClickPoint(
  val id: String,
  val rx: Float,
  val ry: Float,
)

@Serializable
data class ClickerPreset(
  val id: String,
  val name: String,
  val intervalMs: Long = 300L,
  val jitterPct: Int = 15,
  val offsetPx: Int = 3,
  val points: List<ClickPoint> = emptyList(),
)

@Serializable
data class ClickerConfig(
  val presets: List<ClickerPreset> = listOf(
    ClickerPreset(id = "default", name = "默认方案"),
  ),
  val activePresetId: String = "default",
  val accountPresets: Map<String, String> = emptyMap(),
  val showRipple: Boolean = true,
)

enum class AccountLoadState {
  IDLE,
  LOADING,
  ENTERING,
  READY,
  LOGIN,
  DELAYED,
  ERROR;

  val isLoading: Boolean get() = this == LOADING || this == ENTERING || this == DELAYED
}

@Serializable
data class AppSettings(
  val defaultUrl: String = DEFAULT_GAME_URL,
  val maxConcurrent: Int = 3,
  val keepAliveEnabled: Boolean = true,
  val desktopMode: Boolean = true,
  // 全屏游戏模式：隐藏系统栏并将工具栏收起为可拖动悬浮按钮
  val fullscreenMode: Boolean = true,
  val darkTheme: Boolean = false,
  val backgroundFps: Int = 5,
  // 渲染倍率（devicePixelRatio 上限）：0 = 原生超清；1.5 = 均衡省电（默认）；1.0 = 极致省电
  val renderScale: Float = 1.5f,
  // 锁屏 / 切出应用时全部账号的帧率
  val screenOffFps: Int = 2,
  // 后台/锁屏挂机时跳过不可见画面的 WebGL GPU 绘制（仅保留逻辑与心跳，大幅省电降温）
  val backgroundSkipGpu: Boolean = true,
  // 实验性：对游戏主文档注入 COOP/COEP 响应头激活原生 SharedArrayBuffer（兼容失败自动回退本地桥接）
  val nativeSabMode: Boolean = false,
  // 多进程隔离渲染（Android 11+，默认关闭以保留所有既有账号的本地登录态；开启后 2-4 号运行在独立进程）
  val multiProcessMode: Boolean = false,
)

@Serializable
data class LoginTokenAccountMeta(
  val name: String = "",
  val note: String = "",
  val url: String = "",
)

@Serializable
data class LoginTokenStorageBag(
  val local: Map<String, String> = emptyMap(),
  val session: Map<String, String> = emptyMap(),
)

@Serializable
data class LoginTokenCookie(
  val name: String,
  val value: String,
  val domain: String = "",
  val path: String = "/",
  val secure: Boolean = true,
  val httpOnly: Boolean = false,
  val hostOnly: Boolean? = null,
  val sameSite: String? = null,
  val expirationDate: Double? = null,
  val url: String = "",
)

@Serializable
data class LoginTokenPayload(
  val v: Int = 1,
  val app: String = "BigHero",
  val exportedAt: Long = 0L,
  val account: LoginTokenAccountMeta? = null,
  val accountName: String = "",
  val accountNote: String = "",
  val url: String = DEFAULT_GAME_URL,
  val cookies: List<LoginTokenCookie> = emptyList(),
  val storage: Map<String, LoginTokenStorageBag> = emptyMap(),
) {
  val resolvedName: String
    get() = account?.name?.ifBlank { accountName } ?: accountName

  val resolvedNote: String
    get() = account?.note?.ifBlank { accountNote } ?: accountNote

  val resolvedUrl: String
    get() = account?.url?.ifBlank { url } ?: url
}
