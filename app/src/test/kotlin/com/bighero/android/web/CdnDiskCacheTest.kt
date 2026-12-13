package com.bighero.android.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Executors

class CdnDiskCacheTest {
  @get:Rule
  val tempFolder = TemporaryFolder()

  @Test
  fun isCacheableParts_allowsOnlyHttps4399ImmutableAssets() {
    assertTrue(CdnDiskCache.isCacheableParts("https", "cdn.me4399.com", "/game/main.wasm"))
    assertTrue(CdnDiskCache.isCacheableParts("https", "res.4399.com", "/assets/hero.assetbundle"))
    assertTrue(CdnDiskCache.isCacheableParts("https", "img.me4399.com", "/ui/bg.webp"))

    // Reject cleartext HTTP (MITM cache poisoning defense)
    assertFalse(CdnDiskCache.isCacheableParts("http", "cdn.me4399.com", "/game/main.wasm"))
    // Reject mutable manifests/HTML/JSON
    assertFalse(CdnDiskCache.isCacheableParts("https", "cdn.me4399.com", "/config/version.json"))
    assertFalse(CdnDiskCache.isCacheableParts("https", "cdn.me4399.com", "/index.html"))
    // Reject unrelated domains & loopback
    assertFalse(CdnDiskCache.isCacheableParts("https", "evil.com", "/game/main.wasm"))
    assertFalse(CdnDiskCache.isCacheableParts("https", "127.0.0.1", "/game/main.wasm"))
  }

  @Test
  fun shouldBlockTelemetryParts_blocksAlipayTracertAndMdap() {
    assertTrue(CdnDiskCache.shouldBlockTelemetryParts("tracert.alipay.com", "/log"))
    assertTrue(CdnDiskCache.shouldBlockTelemetryParts("ur.alipay.com", "/api/tracert/v1"))
    assertTrue(CdnDiskCache.shouldBlockTelemetryParts("mdap.alipay.com", "/report"))
    assertTrue(CdnDiskCache.shouldBlockTelemetryParts("hm.baidu.com", "/hm.js"))
    assertTrue(CdnDiskCache.shouldBlockTelemetryParts("log.mmstat.com", "/eg.js"))
    assertTrue(CdnDiskCache.shouldBlockTelemetryParts("s9.cnzz.com", "/z_stat.php"))
    assertTrue(CdnDiskCache.shouldBlockTelemetryParts("www.google-analytics.com", "/collect"))

    assertFalse(CdnDiskCache.shouldBlockTelemetryParts("ur.alipay.com", "/login"))
    assertFalse(CdnDiskCache.shouldBlockTelemetryParts("www.wanyiwan.top", "/game/123"))
  }

  @Test
  fun trimCacheNow_evictsOldestLruFilesDownToTargetSize() {
    val dir = tempFolder.newFolder("lru_cache")
    val cache = CdnDiskCache(
      cacheDir = dir,
      clockMs = { 0L },
      maxCacheBytes = 250L,
      targetCacheBytes = 150L,
    )
    try {
      val f1 = File(dir, "oldest.bin").apply { writeBytes(ByteArray(100)); setLastModified(1000L) }
      val f2 = File(dir, "middle.bin").apply { writeBytes(ByteArray(100)); setLastModified(2000L) }
      val f3 = File(dir, "newest.bin").apply { writeBytes(ByteArray(100)); setLastModified(3000L) }

      cache.trimCacheNow()

      assertFalse("Oldest entry should be evicted", f1.exists())
      assertFalse("Second oldest should be evicted to reach target 150B", f2.exists())
      assertTrue("Newest entry should be preserved", f3.exists())
    } finally {
      cache.shutdown()
    }
  }

  @Test
  fun downloadToCache_supportsContentLengthAndChunkedAndRejectsTruncated() {
    val dir = tempFolder.newFolder("dl_cache")
    val cache = CdnDiskCache(cacheDir = dir, clockMs = { 0L })
    val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    val port = server.localPort
    val pool = Executors.newSingleThreadExecutor()

    pool.execute {
      while (!server.isClosed) {
        val sock = runCatching { server.accept() }.getOrNull() ?: break
        sock.use { s ->
          val reader = s.getInputStream().bufferedReader()
          val reqLine = reader.readLine().orEmpty()
          while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
          }
          val out = s.getOutputStream()
          when {
            reqLine.contains("/fixed.wasm") -> {
              val body = "WASM_FIXED_PAYLOAD".toByteArray()
              out.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
              out.write(body)
            }
            reqLine.contains("/chunked.wasm") -> {
              out.write(
                (
                  "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n" +
                    "5\r\nHELLO\r\n6\r\n_CHUNK\r\n0\r\n\r\n"
                  ).toByteArray(),
              )
            }
            reqLine.contains("/truncated.wasm") -> {
              // Claim 100 bytes but close after 5 bytes
              out.write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\nConnection: close\r\n\r\nSHORT".toByteArray())
            }
            else -> {
              out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            }
          }
          out.flush()
        }
      }
    }

    try {
      val fixedUrl = "http://127.0.0.1:$port/fixed.wasm"
      assertTrue(cache.downloadToCache(fixedUrl))
      val fixedFile = File(dir, "${CdnDiskCache.sha256Hex(fixedUrl)}.bin")
      assertEquals("WASM_FIXED_PAYLOAD", fixedFile.readText())

      val chunkedUrl = "http://127.0.0.1:$port/chunked.wasm"
      assertTrue(cache.downloadToCache(chunkedUrl))
      val chunkedFile = File(dir, "${CdnDiskCache.sha256Hex(chunkedUrl)}.bin")
      assertEquals("HELLO_CHUNK", chunkedFile.readText())

      val truncUrl = "http://127.0.0.1:$port/truncated.wasm"
      assertFalse(cache.downloadToCache(truncUrl))
      assertFalse(File(dir, "${CdnDiskCache.sha256Hex(truncUrl)}.bin").exists())

      val notFoundUrl = "http://127.0.0.1:$port/missing.wasm"
      assertFalse(cache.downloadToCache(notFoundUrl))

      // Verify no .tmp files left behind
      assertTrue(dir.listFiles { f -> f.name.contains(".tmp.") }.orEmpty().isEmpty())
    } finally {
      cache.shutdown()
      runCatching { server.close() }
      pool.shutdownNow()
    }
  }
}
