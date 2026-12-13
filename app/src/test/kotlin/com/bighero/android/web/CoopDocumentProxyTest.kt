package com.bighero.android.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

class CoopDocumentProxyTest {

  @Test
  fun isEligibleGameDocument_matchesOnlyHttpsWanyiwanGameHtml() {
    assertTrue(
      CoopDocumentProxy.isEligibleGameDocument(
        scheme = "https",
        host = "www.wanyiwan.top",
        path = "/game/xxyx2060170000354938",
        acceptHeader = "text/html,application/xhtml+xml",
        isForMainFrame = true,
      ),
    )
    assertTrue(
      CoopDocumentProxy.isEligibleGameDocument(
        scheme = "https",
        host = "www.wanyiwan.top",
        path = "/web/index",
        acceptHeader = "text/html",
        isForMainFrame = false,
      ),
    )

    // Never intercept login / third-party hosts
    assertFalse(
      CoopDocumentProxy.isEligibleGameDocument(
        scheme = "https",
        host = "auth.alipay.com",
        path = "/game/login",
        acceptHeader = "text/html",
        isForMainFrame = true,
      ),
    )
    // Never intercept static assets or non-HTML APIs
    assertFalse(
      CoopDocumentProxy.isEligibleGameDocument(
        scheme = "https",
        host = "www.wanyiwan.top",
        path = "/web/runtime.bundle.js",
        acceptHeader = "*/*",
        isForMainFrame = false,
      ),
    )
    assertFalse(
      CoopDocumentProxy.isEligibleGameDocument(
        scheme = "http",
        host = "www.wanyiwan.top",
        path = "/game/123",
        acceptHeader = "text/html",
        isForMainFrame = true,
      ),
    )
  }

  @Test
  fun fetchWithCoopHeaders_injectsIsolationHeadersSyncsCookiesAndSkipsRedirects() {
    val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    val port = server.localPort
    val pool = Executors.newSingleThreadExecutor()
    val receivedCookieHeader = AtomicReference<String?>(null)

    pool.execute {
      while (!server.isClosed) {
        val sock = runCatching { server.accept() }.getOrNull() ?: break
        sock.use { s ->
          val reader = s.getInputStream().bufferedReader()
          val reqLine = reader.readLine().orEmpty()
          while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Cookie:", ignoreCase = true)) {
              receivedCookieHeader.set(line.substringAfter(':').trim())
            }
          }
          val out = s.getOutputStream()
          when {
            reqLine.contains("/game/play") -> {
              val body = "<!doctype html><html><body>OK</body></html>".toByteArray()
              out.write(
                (
                  "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: text/html; charset=utf-8\r\n" +
                    "Set-Cookie: sid=fresh123; Path=/; Secure\r\n" +
                    "Set-Cookie: uid=u42; Path=/\r\n" +
                    "Content-Length: ${body.size}\r\n" +
                    "Connection: close\r\n\r\n"
                  ).toByteArray(),
              )
              out.write(body)
            }
            reqLine.contains("/game/redirect") -> {
              out.write(
                (
                  "HTTP/1.1 302 Found\r\n" +
                    "Location: https://auth.alipay.com/login\r\n" +
                    "Set-Cookie: pre=1; Path=/\r\n" +
                    "Content-Length: 0\r\n" +
                    "Connection: close\r\n\r\n"
                  ).toByteArray(),
              )
            }
            else -> {
              val json = "{\"ok\":true}".toByteArray()
              out.write(
                (
                  "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${json.size}\r\n" +
                    "Connection: close\r\n\r\n"
                  ).toByteArray(),
              )
              out.write(json)
            }
          }
          out.flush()
        }
      }
    }

    try {
      // 1. HTML document -> returns 200 with COOP/COEP/CORP headers and writes back Set-Cookie
      val syncedCookies = mutableListOf<String>()
      val okRes = CoopDocumentProxy.fetchWithCoopHeaders(
        urlStr = "http://127.0.0.1:$port/game/play",
        requestHeaders = mapOf("User-Agent" to "BigHeroTest", "Accept" to "text/html"),
        cookieHeader = "existing=abc",
        onSetCookies = { syncedCookies.addAll(it) },
      )
      assertNotNull(okRes)
      assertEquals("existing=abc", receivedCookieHeader.get())
      assertEquals("text/html", okRes!!.mimeType)
      assertEquals("utf-8", okRes.charset)
      assertEquals("same-origin", okRes.headers["Cross-Origin-Opener-Policy"])
      assertEquals("credentialless", okRes.headers["Cross-Origin-Embedder-Policy"])
      assertEquals("cross-origin", okRes.headers["Cross-Origin-Resource-Policy"])
      assertTrue(okRes.body.toString(Charsets.UTF_8).contains("<body>OK</body>"))
      assertEquals(2, syncedCookies.size)
      assertTrue(syncedCookies.any { it.contains("sid=fresh123") })

      // 2. 302 Redirect -> returns null so Chromium handles login redirect natively, still syncs Set-Cookie
      val redirCookies = mutableListOf<String>()
      val redirRes = CoopDocumentProxy.fetchWithCoopHeaders(
        urlStr = "http://127.0.0.1:$port/game/redirect",
        requestHeaders = null,
        cookieHeader = null,
        onSetCookies = { redirCookies.addAll(it) },
      )
      assertNull(redirRes)
      assertEquals(1, redirCookies.size)

      // 3. Non-HTML JSON -> returns null
      val jsonRes = CoopDocumentProxy.fetchWithCoopHeaders(
        urlStr = "http://127.0.0.1:$port/game/api",
        requestHeaders = null,
        cookieHeader = null,
        onSetCookies = {},
      )
      assertNull(jsonRes)
    } finally {
      runCatching { server.close() }
      pool.shutdownNow()
    }
  }
}
