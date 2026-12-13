package com.bighero.android.web

import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Experimental COOP/COEP response-header proxy for game HTML documents so Android System WebView
 * can enable `window.crossOriginIsolated = true` and native `SharedArrayBuffer` without needing
 * SabBridgeServer's synchronous localhost XHR bridge.
 *
 * Safety guarantees:
 * - Only intercepts HTML documents on game hosts (`wanyiwan.top/game*` and `wanyiwan.top/web*`),
 *   never touching third-party login domains (`alipay.com`, `taobao.com`, etc.).
 * - Never follows HTTP 3xx redirects (returns null so Chromium handles auth redirects natively).
 * - Forwards Cookie header and writes back all Set-Cookie headers to CookieManager.
 * - On any error or non-HTML response, returns null so Chromium falls back seamlessly.
 */
object CoopDocumentProxy {
  private const val MAX_HTML_BYTES = 4 * 1024 * 1024
  private const val CONNECT_TIMEOUT_MS = 8_000
  private const val READ_TIMEOUT_MS = 15_000

  private val STATIC_ASSET_EXTENSIONS = listOf(
    ".js", ".mjs", ".css", ".wasm", ".data", ".bin", ".bundle", ".assetbundle", ".unityweb",
    ".png", ".jpg", ".jpeg", ".webp", ".gif", ".svg", ".ico",
    ".mp3", ".ogg", ".wav", ".m4a", ".mp4",
    ".ttf", ".otf", ".woff", ".woff2", ".json", ".xml", ".zip", ".gz", ".br",
  )

  data class FetchResult(
    val mimeType: String,
    val charset: String,
    val statusCode: Int,
    val reasonPhrase: String,
    val headers: Map<String, String>,
    val body: ByteArray,
  ) {
    fun toWebResourceResponse(): WebResourceResponse {
      return WebResourceResponse(
        mimeType,
        charset,
        statusCode,
        reasonPhrase,
        headers,
        ByteArrayInputStream(body),
      )
    }
  }

  /**
   * Determines whether a request is a game HTML document eligible for COOP/COEP header injection.
   */
  fun isEligibleGameDocument(
    scheme: String?,
    host: String?,
    path: String?,
    acceptHeader: String?,
    isForMainFrame: Boolean,
  ): Boolean {
    if (scheme?.lowercase() != "https") return false
    val h = host?.lowercase() ?: return false
    if (h != "wanyiwan.top" && !h.endsWith(".wanyiwan.top")) return false

    val p = path?.lowercase().orEmpty()
    if (!p.startsWith("/game") && !p.startsWith("/web")) return false
    if (STATIC_ASSET_EXTENSIONS.any { p.endsWith(it) }) return false

    val accept = acceptHeader?.lowercase().orEmpty()
    return isForMainFrame || accept.contains("text/html")
  }

  /**
   * Fetches the HTML document with cookies, propagates Set-Cookie back via [onSetCookies],
   * and attaches COOP/COEP/CORP headers. Returns null on redirect/non-HTML/network error.
   */
  fun fetchWithCoopHeaders(
    urlStr: String,
    requestHeaders: Map<String, String>?,
    cookieHeader: String?,
    onSetCookies: (List<String>) -> Unit,
  ): FetchResult? {
    val conn = runCatching {
      (URL(urlStr).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        // Never swallow redirects (e.g. OAuth/Alipay login redirects): let Chromium handle 3xx natively
        instanceFollowRedirects = false
        requestHeaders?.forEach { (k, v) ->
          val lower = k.lowercase()
          if (lower == "user-agent" || lower == "accept" || lower == "accept-language" || lower == "referer") {
            setRequestProperty(k, v)
          }
        }
        if (!cookieHeader.isNullOrBlank()) {
          setRequestProperty("Cookie", cookieHeader)
        }
      }
    }.getOrNull() ?: return null

    try {
      val status = conn.responseCode
      // Sync any Set-Cookie headers even before deciding whether to return null
      val setCookies = extractSetCookieHeaders(conn.headerFields)
      if (setCookies.isNotEmpty()) {
        onSetCookies(setCookies)
      }

      if (status != HttpURLConnection.HTTP_OK) return null
      val rawContentType = conn.contentType?.lowercase().orEmpty()
      if (!rawContentType.contains("text/html")) return null

      val charset = parseCharset(conn.contentType) ?: "utf-8"
      val out = ByteArrayOutputStream(32 * 1024)
      var total = 0
      conn.inputStream.use { input ->
        val buf = ByteArray(16 * 1024)
        while (true) {
          val n = input.read(buf)
          if (n <= 0) break
          total += n
          if (total > MAX_HTML_BYTES) return null
          out.write(buf, 0, n)
        }
      }
      val bodyBytes = out.toByteArray()

      val respHeaders = LinkedHashMap<String, String>()
      conn.headerFields.forEach { (k, values) ->
        if (k == null || values.isNullOrEmpty()) return@forEach
        val lower = k.lowercase()
        // Drop hop-by-hop, encoding/length, cookie (already synced), and old isolation headers
        if (lower in SKIP_RESPONSE_HEADERS) return@forEach
        respHeaders[k] = values.joinToString(", ")
      }
      respHeaders["Cross-Origin-Opener-Policy"] = "same-origin"
      respHeaders["Cross-Origin-Embedder-Policy"] = "credentialless"
      respHeaders["Cross-Origin-Resource-Policy"] = "cross-origin"
      respHeaders["Content-Length"] = bodyBytes.size.toString()

      return FetchResult(
        mimeType = "text/html",
        charset = charset,
        statusCode = 200,
        reasonPhrase = "OK",
        headers = respHeaders,
        body = bodyBytes,
      )
    } catch (_: Exception) {
      return null
    } finally {
      conn.disconnect()
    }
  }

  private fun extractSetCookieHeaders(headerFields: Map<String?, List<String>>): List<String> {
    val result = mutableListOf<String>()
    for ((k, values) in headerFields) {
      if (k != null && k.equals("Set-Cookie", ignoreCase = true)) {
        result.addAll(values)
      }
    }
    return result
  }

  private fun parseCharset(contentType: String?): String? {
    if (contentType.isNullOrBlank()) return null
    val match = CHARSET_REGEX.find(contentType) ?: return null
    return match.groupValues.getOrNull(1)?.trim()?.trim('"', '\'')?.takeIf { it.isNotEmpty() }
  }

  private val CHARSET_REGEX = Regex("charset\\s*=\\s*([^;\\s]+)", RegexOption.IGNORE_CASE)

  private val SKIP_RESPONSE_HEADERS = setOf(
    "set-cookie",
    "content-encoding",
    "content-length",
    "transfer-encoding",
    "connection",
    "keep-alive",
    "cross-origin-opener-policy",
    "cross-origin-embedder-policy",
    "cross-origin-resource-policy",
  )
}
