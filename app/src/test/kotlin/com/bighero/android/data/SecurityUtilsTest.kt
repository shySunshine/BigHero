package com.bighero.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class SecurityUtilsTest {

  @Test
  fun sanitizeGameUrl_acceptsValidHttpAndHttpsAndBareDomains() {
    assertEquals(
      "https://www.wanyiwan.top/game/123",
      SecurityUtils.sanitizeGameUrl("https://www.wanyiwan.top/game/123"),
    )
    assertEquals(
      "http://example.com/play",
      SecurityUtils.sanitizeGameUrl("  http://example.com/play  "),
    )
    assertEquals(
      "https://www.wanyiwan.top/game/123",
      SecurityUtils.sanitizeGameUrl("www.wanyiwan.top/game/123"),
    )
  }

  @Test
  fun sanitizeGameUrl_rejectsDangerousSchemesAndControlChars() {
    assertNull(SecurityUtils.sanitizeGameUrl(""))
    assertNull(SecurityUtils.sanitizeGameUrl("   "))
    assertNull(SecurityUtils.sanitizeGameUrl("file:///data/data/com.bighero.android/files/bighero/accounts.json"))
    assertNull(SecurityUtils.sanitizeGameUrl("javascript:alert(1)"))
    assertNull(SecurityUtils.sanitizeGameUrl("JAVASCRIPT:alert(1)"))
    assertNull(SecurityUtils.sanitizeGameUrl("content://com.bighero.provider/secrets"))
    assertNull(SecurityUtils.sanitizeGameUrl("data:text/html,<script>alert(1)</script>"))
    assertNull(SecurityUtils.sanitizeGameUrl("intent://scan/#Intent;end"))
    assertNull(SecurityUtils.sanitizeGameUrl("https://example.com/a\r\nb"))
    assertNull(SecurityUtils.sanitizeGameUrl("https://example.com/with space"))
  }

  @Test
  fun normalizeOrigin_stripsDefaultPortsAndRejectsPathsOrBadSchemes() {
    assertEquals("https://www.wanyiwan.top", SecurityUtils.normalizeOrigin("https://www.wanyiwan.top"))
    assertEquals("https://www.wanyiwan.top", SecurityUtils.normalizeOrigin("https://WWW.WANYIWAN.TOP:443/"))
    assertEquals("http://example.com", SecurityUtils.normalizeOrigin("http://example.com:80"))
    assertEquals("https://example.com:8443", SecurityUtils.normalizeOrigin("https://example.com:8443"))

    assertNull(SecurityUtils.normalizeOrigin("https://example.com/path"))
    assertNull(SecurityUtils.normalizeOrigin("https://example.com?q=1"))
    assertNull(SecurityUtils.normalizeOrigin("file:///etc/hosts"))
    assertNull(SecurityUtils.normalizeOrigin("javascript:void(0)"))
  }

  @Test
  fun isSafeCookieHeaderComponent_blocksCrlfNulAndSemicolon() {
    assertTrue(SecurityUtils.isSafeCookieHeaderComponent("session_id"))
    assertTrue(SecurityUtils.isSafeCookieHeaderComponent("/game/path"))
    assertFalse(SecurityUtils.isSafeCookieHeaderComponent(""))
    assertFalse(SecurityUtils.isSafeCookieHeaderComponent("abc; Domain=evil.com"))
    assertFalse(SecurityUtils.isSafeCookieHeaderComponent("abc\r\nSet-Cookie: x=1"))
    assertFalse(SecurityUtils.isSafeCookieHeaderComponent("abc\u0000def"))
  }

  @Test
  fun isAllowedCookieDomain_allowsTrustedAndTargetRejectsThirdParty() {
    val gameUrl = "https://www.wanyiwan.top/game/123"
    assertTrue(SecurityUtils.isAllowedCookieDomain("www.wanyiwan.top", gameUrl))
    assertTrue(SecurityUtils.isAllowedCookieDomain(".wanyiwan.top", gameUrl))
    assertTrue(SecurityUtils.isAllowedCookieDomain("auth.alipay.com", gameUrl))
    assertTrue(SecurityUtils.isAllowedCookieDomain("cdn.me4399.com", gameUrl))

    // Custom game URL root domain is also allowed
    assertTrue(SecurityUtils.isAllowedCookieDomain("play.mygame.org", "https://sub.mygame.org/run"))

    // Arbitrary untrusted domains must be rejected
    assertFalse(SecurityUtils.isAllowedCookieDomain("evil.com", gameUrl))
    assertFalse(SecurityUtils.isAllowedCookieDomain("notwanyiwan.top", gameUrl))
    assertFalse(SecurityUtils.isAllowedCookieDomain("google.com", gameUrl))
    assertFalse(SecurityUtils.isAllowedCookieDomain("", gameUrl))
  }

  @Test
  fun buildAllowedPreloadOrigins_neverUsesWildcardAll() {
    val rules = SecurityUtils.buildAllowedPreloadOrigins("https://www.wanyiwan.top/game/123")
    assertFalse(rules.contains("*"))
    assertTrue(rules.contains("https://www.wanyiwan.top"))
    assertTrue(rules.contains("https://*.wanyiwan.top"))
    assertTrue(rules.contains("https://*.me4399.com"))
    assertTrue(rules.contains("https://*.alipay.com"))
  }

  @Test
  fun gunzipBounded_decompressesNormalAndRejectsZipBomb() {
    val normal = "hello-bighero-token".toByteArray(Charsets.UTF_8)
    val compressed = gzip(normal)
    assertEquals("hello-bighero-token", SecurityUtils.gunzipBounded(compressed, 1024).toString(Charsets.UTF_8))

    // Create a highly compressible 256 KB payload that compresses to < 1 KB, then enforce a 4 KB limit
    val bombPayload = ByteArray(256 * 1024) { 'A'.code.toByte() }
    val bombCompressed = gzip(bombPayload)
    assertTrue("Compressed payload should be tiny", bombCompressed.size < 2048)

    var threw = false
    try {
      SecurityUtils.gunzipBounded(bombCompressed, maxBytes = 4096)
    } catch (e: IllegalArgumentException) {
      threw = true
      assertTrue(e.message.orEmpty().contains("超出安全限制"))
    }
    assertTrue("Expected gzip bomb to throw IllegalArgumentException", threw)
  }

  private fun gzip(data: ByteArray): ByteArray {
    val bos = ByteArrayOutputStream()
    GZIPOutputStream(bos).use { it.write(data) }
    return bos.toByteArray()
  }
}
