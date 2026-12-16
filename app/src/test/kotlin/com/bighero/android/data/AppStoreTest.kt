package com.bighero.android.data

import com.bighero.android.model.Account
import com.bighero.android.model.AppSettings
import com.bighero.android.model.ClickPoint
import com.bighero.android.model.ClickerConfig
import com.bighero.android.model.ClickerPreset
import com.bighero.android.model.LOGIN_TOKEN_PREFIX
import com.bighero.android.model.LoginTokenCookie
import com.bighero.android.model.LoginTokenPayload
import com.bighero.android.model.LoginTokenStorageBag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream

class AppStoreTest {
  @get:Rule
  val tempFolder = TemporaryFolder()

  @Test
  fun accountsSettingsClicker_persistAndReloadWithoutTmpLeaks() {
    val dir = tempFolder.newFolder("bighero_test")
    val store = AppStore(dir)

    // Defaults auto-created
    val defaultAccounts = store.loadAccounts()
    assertEquals(1, defaultAccounts.size)

    val customAccounts = listOf(
      Account(id = "a1", name = "大号", note = "主线", url = "https://www.wanyiwan.top/game/1"),
      Account(id = "a2", name = "小号", note = "挂机", url = "https://www.wanyiwan.top/game/2"),
    )
    store.saveAccounts(customAccounts)
    assertEquals(customAccounts, store.loadAccounts())

    val customSettings = AppSettings(
      maxConcurrent = 5,
      fullscreenMode = false,
      darkTheme = true,
      backgroundFps = 2,
      renderScale = 1.0f,
      screenOffFps = 1,
    )
    store.saveSettings(customSettings)
    assertEquals(customSettings, store.loadSettings())

    val customClicker = ClickerConfig(
      presets = listOf(
        ClickerPreset(
          id = "p1",
          name = "副本连点",
          intervalMs = 250L,
          jitterPct = 10,
          offsetPx = 4,
          points = listOf(ClickPoint(id = "pt1", rx = 0.5f, ry = 0.7f)),
        ),
      ),
      activePresetId = "p1",
      accountPresets = mapOf("a1" to "p1"),
      showRipple = false,
    )
    store.saveClickerConfig(customClicker)
    assertEquals(customClicker, store.loadClickerConfig())

    val leftoverTmps = dir.listFiles { f -> f.name.endsWith(".tmp") }.orEmpty()
    assertTrue("No temporary files should remain after atomic writes", leftoverTmps.isEmpty())
  }

  @Test
  fun clickerConfig_ignoresLegacyAlarmField() {
    val dir = tempFolder.newFolder("legacy_alarm")
    val store = AppStore(dir)
    dir.resolve("clicker.json").writeText(
      """{"presets":[{"id":"legacy","name":"旧方案"}],"activePresetId":"legacy","alarm":{"accountId":"a1","hour":12,"minute":30,"second":5,"durationSeconds":5,"repeatDaily":true,"targetEpochMs":1800000000000}}""",
    )
    val loaded = store.loadClickerConfig()
    assertEquals("legacy", loaded.activePresetId)
    assertEquals(1, loaded.presets.size)
  }

  @Test
  fun encodeAndParseLoginToken_roundTripsWithZeroWidthAndWhitespace() {
    val store = AppStore(tempFolder.newFolder("token_test"))
    val payload = LoginTokenPayload(
      v = 1,
      app = "BigHero",
      exportedAt = 123456789L,
      accountName = "测试号",
      accountNote = "三区",
      url = "https://www.wanyiwan.top/game/abc",
      cookies = listOf(
        LoginTokenCookie(name = "sid", value = "secret123", domain = ".wanyiwan.top", secure = true),
      ),
      storage = mapOf(
        "https://www.wanyiwan.top" to LoginTokenStorageBag(
          local = mapOf("token" to "xyz"),
          session = mapOf("tab" to "1"),
        ),
      ),
    )

    val encoded = store.encodeLoginToken(payload)
    assertTrue(encoded.startsWith(LOGIN_TOKEN_PREFIX))

    // Simulate chat app inserting zero-width spaces and line breaks
    val mangled = "\uFEFF  ${encoded.substring(0, 20)}\n  \u200B${encoded.substring(20)}  "
    val parsed = store.parseLoginToken(mangled)
    assertTrue(parsed.isSuccess)
    val decoded = parsed.getOrThrow()
    assertEquals("测试号", decoded.resolvedName)
    assertEquals("三区", decoded.resolvedNote)
    assertEquals(1, decoded.cookies.size)
    assertEquals("secret123", decoded.cookies.first().value)
    assertEquals("xyz", decoded.storage["https://www.wanyiwan.top"]?.local?.get("token"))
  }

  @Test
  fun parseLoginToken_rejectsInvalidFormatTruncatedAndGzipBomb() {
    val store = AppStore(tempFolder.newFolder("token_bad_test"))

    assertTrue(store.parseLoginToken("NOT_A_TOKEN:abc").isFailure)
    assertTrue(store.parseLoginToken("${LOGIN_TOKEN_PREFIX}!!!invalid-base64!!!").isFailure)

    // Craft a Gzip bomb whose decompressed payload exceeds MAX_DECOMPRESSED_TOKEN_BYTES (4 MB)
    val huge = ByteArray(SecurityUtils.MAX_DECOMPRESSED_TOKEN_BYTES + 1024) { ' '.code.toByte() }
    val bos = ByteArrayOutputStream()
    GZIPOutputStream(bos).use { it.write(huge) }
    val bombToken = LOGIN_TOKEN_PREFIX + Base64.getEncoder().encodeToString(bos.toByteArray())

    val result = store.parseLoginToken(bombToken)
    assertTrue("Gzip bomb token must fail safely", result.isFailure)
    assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("超出安全限制"))
  }
}
