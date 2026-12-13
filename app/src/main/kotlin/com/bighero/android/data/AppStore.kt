package com.bighero.android.data

import android.content.Context
import com.bighero.android.model.Account
import com.bighero.android.model.AppSettings
import com.bighero.android.model.ClickerConfig
import com.bighero.android.model.ClickerPreset
import com.bighero.android.model.DEFAULT_GAME_URL
import com.bighero.android.model.LOGIN_TOKEN_PREFIX
import com.bighero.android.model.LoginTokenPayload
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.zip.GZIPOutputStream

class AppStore(baseDir: File) {
  constructor(context: Context) : this(File(context.filesDir, "bighero"))

  private val dir = baseDir.apply { mkdirs() }
  private val accountsFile = File(dir, "accounts.json")
  private val clickerFile = File(dir, "clicker.json")
  private val settingsFile = File(dir, "settings.json")
  private val ioLock = Any()

  val json = Json {
    ignoreUnknownKeys = true
    prettyPrint = false
    encodeDefaults = true
  }

  fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(10)

  fun loadAccounts(): List<Account> {
    val loaded = readJson<List<Account>>(accountsFile).orEmpty()
    if (loaded.isNotEmpty()) return loaded
    val initial = listOf(Account(id = newId(), name = "账号 1", note = "", url = DEFAULT_GAME_URL))
    saveAccounts(initial)
    return initial
  }

  fun saveAccounts(accounts: List<Account>) {
    writeJson(accountsFile, accounts)
  }

  fun loadClickerConfig(): ClickerConfig {
    val loaded = readJson<ClickerConfig>(clickerFile)
    if (loaded != null && loaded.presets.isNotEmpty()) return loaded
    val initial = ClickerConfig(
      presets = listOf(ClickerPreset(id = "default", name = "默认方案")),
      activePresetId = "default",
    )
    saveClickerConfig(initial)
    return initial
  }

  fun saveClickerConfig(config: ClickerConfig) {
    writeJson(clickerFile, config)
  }

  fun loadSettings(): AppSettings {
    return readJson<AppSettings>(settingsFile) ?: AppSettings()
  }

  fun saveSettings(settings: AppSettings) {
    writeJson(settingsFile, settings)
  }

  /**
   * Parse PC-compatible BHLOGIN1:<base64(gzip(json))> login token with strict size caps
   * to prevent Gzip-bomb OOM attacks.
   */
  fun parseLoginToken(raw: String): Result<LoginTokenPayload> {
    if (raw.length > SecurityUtils.MAX_RAW_TOKEN_CHARS) {
      return Result.failure(IllegalArgumentException("登录码体积过大，已拒绝解析"))
    }
    val cleaned = raw.replace(ZERO_WIDTH_REGEX, "").trim()
    if (!cleaned.startsWith(LOGIN_TOKEN_PREFIX)) {
      return Result.failure(IllegalArgumentException("登录码格式无效"))
    }
    return runCatching {
      val b64 = cleaned.removePrefix(LOGIN_TOKEN_PREFIX).replace(WHITESPACE_REGEX, "")
      val compressed = Base64.getDecoder().decode(b64)
      val plainBytes = SecurityUtils.gunzipBounded(compressed, SecurityUtils.MAX_DECOMPRESSED_TOKEN_BYTES)
      json.decodeFromString<LoginTokenPayload>(plainBytes.toString(Charsets.UTF_8))
    }.recoverCatching { err ->
      if (err is IllegalArgumentException && err.message?.contains("超出安全限制") == true) {
        throw err
      }
      throw IllegalArgumentException("登录码不完整或已被截断，请确认复制完整或从文件导入")
    }
  }

  /**
   * Encode Android cookies/storage into PC-compatible BHLOGIN1: login token.
   */
  fun encodeLoginToken(payload: LoginTokenPayload): String {
    val text = json.encodeToString(payload)
    val bos = ByteArrayOutputStream()
    GZIPOutputStream(bos).use { it.write(text.toByteArray(Charsets.UTF_8)) }
    val b64 = Base64.getEncoder().encodeToString(bos.toByteArray())
    return LOGIN_TOKEN_PREFIX + b64
  }

  private inline fun <reified T> readJson(file: File): T? = synchronized(ioLock) {
    if (!file.exists()) return null
    runCatching { json.decodeFromString<T>(file.readText(Charsets.UTF_8)) }.getOrNull()
  }

  private inline fun <reified T> writeJson(file: File, value: T) = synchronized(ioLock) {
    runCatching {
      if (!dir.exists()) dir.mkdirs()
      val tmp = File(dir, "${file.name}.${System.nanoTime()}.tmp")
      try {
        tmp.writeText(json.encodeToString(value), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
          // On Windows or rare filesystems where renameTo fails over existing target, copy safely
          tmp.copyTo(file, overwrite = true)
        }
      } finally {
        if (tmp.exists()) runCatching { tmp.delete() }
      }
    }
  }

  companion object {
    private val ZERO_WIDTH_REGEX = Regex("[\\u200B-\\u200D\\uFEFF]")
    private val WHITESPACE_REGEX = Regex("\\s+")
  }
}
