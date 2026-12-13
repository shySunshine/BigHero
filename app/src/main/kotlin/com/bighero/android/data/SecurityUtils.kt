package com.bighero.android.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.zip.GZIPInputStream

/**
 * Security helpers for URL validation, cookie sanitization, origin allowlisting,
 * and bounded GZIP decompression (zip-bomb defense).
 */
object SecurityUtils {
  const val MAX_RAW_TOKEN_CHARS: Int = 4 * 1024 * 1024 // 4 MB Base64 text cap
  const val MAX_DECOMPRESSED_TOKEN_BYTES: Int = 4 * 1024 * 1024 // 4 MB plain JSON cap

  private val TRUSTED_COOKIE_ROOT_DOMAINS = setOf(
    "wanyiwan.top",
    "4399.com",
    "me4399.com",
    "4399wan.com",
    "4399api.com",
    "alipay.com",
    "alipayobjects.com",
    "alicdn.com",
    "taobao.com",
    "tmall.com",
    "aliyun.com",
    "alibaba.com",
  )

  private val TRUSTED_PRELOAD_HOSTS = listOf(
    "wanyiwan.top",
    "me4399.com",
    "4399.com",
    "4399wan.com",
    "4399api.com",
    "alipay.com",
    "alipayobjects.com",
    "alicdn.com",
  )

  /**
   * Validates and normalizes a game URL. Only http:// and https:// URLs with a valid non-empty
   * host are accepted. Rejects file://, javascript:, content:, data:, intent:, etc.
   */
  fun sanitizeGameUrl(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.any { it == '\r' || it == '\n' || it == '\u0000' || it.isWhitespace() }) return null

    val hasScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(trimmed)
    val candidate = if (hasScheme) trimmed else "https://$trimmed"

    val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "http" && scheme != "https") return null
    val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
    if (host.any { it.isWhitespace() || it == ';' || it == '/' }) return null
    return candidate
  }

  /**
   * Validates that an origin string is strictly `http(s)://host[:port]` with no path/query/fragment.
   */
  fun normalizeOrigin(rawOrigin: String): String? {
    val trimmed = rawOrigin.trim()
    if (trimmed.isEmpty() || trimmed.any { it == '\r' || it == '\n' || it == '\u0000' || it.isWhitespace() }) {
      return null
    }
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "http" && scheme != "https") return null
    val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    if (!uri.rawPath.isNullOrEmpty() && uri.rawPath != "/") return null
    if (uri.rawQuery != null || uri.rawFragment != null) return null
    val portPart = when {
      uri.port <= 0 -> ""
      scheme == "https" && uri.port == 443 -> ""
      scheme == "http" && uri.port == 80 -> ""
      else -> ":${uri.port}"
    }
    return "$scheme://$host$portPart"
  }

  fun rootDomain(host: String): String {
    val clean = host.trim().trim('.').lowercase()
    val parts = clean.split('.').filter { it.isNotEmpty() }
    return if (parts.size >= 2) parts.takeLast(2).joinToString(".") else clean
  }

  /**
   * Checks whether a cookie header component is free from CRLF / NUL / semicolon injection.
   */
  fun isSafeCookieHeaderComponent(value: String, allowSemicolon: Boolean = false): Boolean {
    if (value.isEmpty()) return false
    for (ch in value) {
      if (ch == '\r' || ch == '\n' || ch == '\u0000') return false
      if (!allowSemicolon && ch == ';') return false
    }
    return true
  }

  /**
   * Allows importing cookies only for the target game's root domain or trusted game/login domains.
   */
  fun isAllowedCookieDomain(cookieHost: String, targetGameUrl: String): Boolean {
    val cleanHost = cookieHost.trim().trimStart('.').lowercase()
    if (cleanHost.isEmpty() || cleanHost.any { it.isWhitespace() || it == ';' || it == '/' || it == '\r' || it == '\n' }) {
      return false
    }
    val allowedRoots = HashSet(TRUSTED_COOKIE_ROOT_DOMAINS)
    runCatching { URI(targetGameUrl).host }.getOrNull()
      ?.takeIf { it.isNotBlank() }
      ?.let { allowedRoots.add(rootDomain(it)) }

    return allowedRoots.any { root ->
      cleanHost == root || cleanHost.endsWith(".$root")
    }
  }

  /**
   * Builds origin rules for WebViewCompat.addDocumentStartJavaScript so the preload script
   * (and its SabBridge token) is never injected into arbitrary untrusted third-party frames.
   */
  fun buildAllowedPreloadOrigins(accountUrl: String): Set<String> {
    val rules = LinkedHashSet<String>()
    for (domain in TRUSTED_PRELOAD_HOSTS) {
      rules.add("https://$domain")
      rules.add("https://*.$domain")
    }
    val uri = runCatching { URI(accountUrl) }.getOrNull()
    val scheme = uri?.scheme?.lowercase()
    val host = uri?.host?.lowercase()?.takeIf { it.isNotBlank() }
    if ((scheme == "https" || scheme == "http") && host != null) {
      val portPart = if (uri.port > 0) ":${uri.port}" else ""
      rules.add("$scheme://$host$portPart")
      val root = rootDomain(host)
      if (root.contains('.')) {
        rules.add("$scheme://$root")
        rules.add("$scheme://*.$root")
      }
    }
    return rules
  }

  /**
   * Decompresses a GZIP byte array with a strict upper bound to prevent Gzip-bomb OOM attacks.
   */
  fun gunzipBounded(compressed: ByteArray, maxBytes: Int = MAX_DECOMPRESSED_TOKEN_BYTES): ByteArray {
    val out = ByteArrayOutputStream(minOf(compressed.size * 2, 16 * 1024).coerceAtLeast(256))
    val buf = ByteArray(8 * 1024)
    var total = 0
    GZIPInputStream(ByteArrayInputStream(compressed)).use { gis ->
      while (true) {
        val n = gis.read(buf)
        if (n <= 0) break
        total += n
        if (total > maxBytes) {
          throw IllegalArgumentException("登录码解压体积超出安全限制")
        }
        out.write(buf, 0, n)
      }
    }
    return out.toByteArray()
  }
}
