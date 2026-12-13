package com.bighero.android.web

import android.content.Context
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Non-blocking, staggered cross-account strong disk cache for immutable HTTPS 4399 CDN game assets
 * (.assetbundle, .wasm, .unityweb, .bin, .data, images, audio, fonts).
 *
 * Design:
 * - Cache HIT: served immediately from local FileInputStream (< 0.1ms) with immutable Cache-Control
 *   headers, shared across all Multi-Profile accounts so 2nd/3rd/4th accounts skip re-downloading.
 *   Updates lastModified lazily (throttled to 10 min) so cache eviction behaves as LRU.
 * - Cache MISS: returns `null` immediately so Chromium streams the asset at 100% bandwidth, and
 *   queues a low-priority background warm-up that ONLY runs after a 3.5s quiet window, using
 *   standard HTTP gzip compression and atomic temp-file rename.
 */
class CdnDiskCache(
  private val cacheDir: File,
  private val legacyCacheDir: File? = null,
  private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
  private val maxCacheBytes: Long = MAX_CACHE_BYTES,
  private val targetCacheBytes: Long = TARGET_CACHE_BYTES,
) {
  constructor(appContext: Context) : this(
    cacheDir = File(appContext.cacheDir, "bighero_cdn_cache_v2"),
    legacyCacheDir = File(appContext.cacheDir, "bighero_cdn_cache"),
  )

  private data class PrefetchJob(
    val urlStr: String,
    val key: String,
    val dataFile: File,
    val userAgent: String?,
    val referer: String?,
  )

  private val inFlight = ConcurrentHashMap.newKeySet<String>()
  private val prefetchQueue = ConcurrentLinkedQueue<PrefetchJob>()
  private val queuedCount = AtomicInteger(0)
  private val drainScheduled = AtomicBoolean(false)
  private val lastMissAtMs = AtomicLong(0L)
  private val pausedUntilMs = AtomicLong(0L)
  private val writeCounter = AtomicInteger(0)
  private val isShutdown = AtomicBoolean(false)

  private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
    Thread({
      runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
      r.run()
    }, "bh-cdn-cache").apply { isDaemon = true }
  }

  val hitCount = AtomicInteger(0)
  val missCount = AtomicInteger(0)

  init {
    cacheDir.mkdirs()
    legacyCacheDir?.let { legacy ->
      scheduler.execute {
        runCatching {
          if (legacy.exists()) {
            legacy.deleteRecursively()
          }
        }
      }
    }
  }

  fun shutdown() {
    if (isShutdown.compareAndSet(false, true)) {
      prefetchQueue.clear()
      inFlight.clear()
      scheduler.shutdownNow()
    }
  }

  fun pausePrefetch(durationMs: Long) {
    val target = clockMs() + durationMs.coerceAtLeast(0L)
    while (true) {
      val cur = pausedUntilMs.get()
      if (target <= cur) break
      if (pausedUntilMs.compareAndSet(cur, target)) break
    }
  }

  fun shouldBlockTelemetry(uri: Uri): Boolean {
    return shouldBlockTelemetryParts(uri.host, uri.path)
  }

  fun emptyResponse(): WebResourceResponse {
    return WebResourceResponse(
      "text/plain",
      "utf-8",
      204,
      "No Content",
      mapOf(
        "Access-Control-Allow-Origin" to "*",
        "Cache-Control" to "public, max-age=86400",
      ),
      ByteArrayInputStream(ByteArray(0)),
    )
  }

  fun isCacheable(uri: Uri): Boolean {
    return isCacheableParts(uri.scheme, uri.host, uri.path)
  }

  fun fetchOrCache(urlStr: String, requestHeaders: Map<String, String>?): WebResourceResponse? {
    if (isShutdown.get()) return null
    val key = sha256Hex(urlStr)
    val dataFile = File(cacheDir, "$key.bin")

    // Fast non-blocking path: serve immediately from shared local disk cache (< 0.1ms)
    if (dataFile.exists() && dataFile.length() > 0L) {
      return runCatching {
        val resp = buildResponse(guessMime(urlStr), dataFile)
        hitCount.incrementAndGet()
        touchLruAsync(dataFile)
        resp
      }.getOrNull()
    }

    // Cache miss: DO NOT block WebView's IO thread and DO NOT compete with foreground scene downloads.
    // Record miss timestamp and queue for quiet-window background warm-up.
    missCount.incrementAndGet()
    lastMissAtMs.set(clockMs())

    if (queuedCount.get() < MAX_PREFETCH_QUEUE && inFlight.add(key)) {
      val ua = requestHeaders?.get("User-Agent")
      val referer = requestHeaders?.get("Referer")
      prefetchQueue.offer(PrefetchJob(urlStr, key, dataFile, ua, referer))
      queuedCount.incrementAndGet()
      scheduleDrain(QUIET_DELAY_MS)
    }
    return null
  }

  private fun touchLruAsync(file: File) {
    val now = System.currentTimeMillis()
    if (now - file.lastModified() > LRU_TOUCH_INTERVAL_MS && !isShutdown.get()) {
      runCatching {
        scheduler.execute { runCatching { file.setLastModified(now) } }
      }
    }
  }

  private fun scheduleDrain(delayMs: Long) {
    if (isShutdown.get()) return
    if (drainScheduled.compareAndSet(false, true)) {
      runCatching {
        scheduler.schedule({ drainStep() }, delayMs.coerceAtLeast(200L), TimeUnit.MILLISECONDS)
      }.onFailure {
        drainScheduled.set(false)
      }
    }
  }

  private fun drainStep() {
    drainScheduled.set(false)
    if (isShutdown.get() || prefetchQueue.isEmpty()) return

    val now = clockMs()
    val quietRemain = QUIET_DELAY_MS - (now - lastMissAtMs.get())
    val pauseRemain = pausedUntilMs.get() - now
    val waitMs = maxOf(quietRemain, pauseRemain)
    if (waitMs > 0L) {
      scheduleDrain(waitMs + 150L)
      return
    }

    val job = prefetchQueue.poll() ?: return
    queuedCount.decrementAndGet()
    try {
      downloadToCache(job.urlStr, job.key, job.dataFile, job.userAgent, job.referer)
    } finally {
      inFlight.remove(job.key)
    }

    if (prefetchQueue.isNotEmpty() && !isShutdown.get()) {
      // Gentle spacing between background downloads so disk/network never spike
      scheduleDrain(180L)
    }
  }

  internal fun downloadToCache(
    urlStr: String,
    key: String = sha256Hex(urlStr),
    dataFile: File = File(cacheDir, "$key.bin"),
    userAgent: String? = null,
    referer: String? = null,
  ): Boolean {
    if (dataFile.exists() && dataFile.length() > 0L) return true
    val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
      requestMethod = "GET"
      connectTimeout = 8_000
      readTimeout = 25_000
      instanceFollowRedirects = true
      setRequestProperty("Accept", "*/*")
      // Do NOT force Accept-Encoding: identity; let HttpURLConnection transparently negotiate gzip
      // to cut download traffic by 50-75% on .wasm/.data/.assetbundle transfers.
      if (!userAgent.isNullOrBlank()) setRequestProperty("User-Agent", userAgent)
      if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
    }
    val pid = runCatching { Process.myPid() }.getOrDefault(0)
    val tmpFile = File(cacheDir, "$key.tmp.$pid.${System.nanoTime()}")
    try {
      if (conn.responseCode != HttpURLConnection.HTTP_OK) return false
      val contentLen = conn.contentLengthLong
      if (contentLen > MAX_SINGLE_FILE_BYTES) return false

      var copied = 0L
      conn.inputStream.use { input ->
        tmpFile.outputStream().use { out ->
          val buf = ByteArray(32 * 1024)
          while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            copied += n
            if (copied > MAX_SINGLE_FILE_BYTES) {
              return false
            }
            out.write(buf, 0, n)
          }
        }
      }
      // If Content-Length is known and response wasn't transparently decompressed (gzip sets contentLength=-1 on Android),
      // verify exact byte count; for chunked/gzip responses require non-empty clean EOF.
      if (copied <= 0L) return false
      if (contentLen > 0L && copied != contentLen) return false

      // Atomic commit only — never fall back to non-atomic copyTo() which could serve a half-written file
      if (!tmpFile.renameTo(dataFile)) {
        return false
      }
      if (writeCounter.incrementAndGet() % 40 == 0) {
        trimCacheNow()
      }
      return true
    } catch (_: Exception) {
      return false
    } finally {
      if (tmpFile.exists()) {
        runCatching { tmpFile.delete() }
      }
      conn.disconnect()
    }
  }

  private fun buildResponse(mime: String, file: File): WebResourceResponse {
    val headers = mapOf(
      "Access-Control-Allow-Origin" to "*",
      "Access-Control-Allow-Methods" to "GET, HEAD, OPTIONS",
      "Access-Control-Allow-Headers" to "*",
      "Cross-Origin-Resource-Policy" to "cross-origin",
      "Cache-Control" to "public, max-age=31536000, immutable",
      "Content-Length" to file.length().toString(),
    )
    return WebResourceResponse(
      mime,
      if (mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json")) "utf-8" else null,
      200,
      "OK",
      headers,
      FileInputStream(file),
    )
  }

  internal fun trimCacheNow() {
    runCatching {
      val files = cacheDir.listFiles { f -> f.isFile && f.name.endsWith(".bin") } ?: return
      var total = files.sumOf { it.length() }
      if (total <= maxCacheBytes) return
      // Evict least-recently-used entries first (lastModified updated on cache hits)
      files.sortBy { it.lastModified() }
      for (f in files) {
        if (total <= targetCacheBytes) break
        val len = f.length()
        if (f.delete()) total -= len
      }
    }
  }

  companion object {
    private const val QUIET_DELAY_MS = 3_500L
    private const val MAX_PREFETCH_QUEUE = 240
    private const val MAX_SINGLE_FILE_BYTES = 64L * 1024 * 1024
    private const val MAX_CACHE_BYTES = 500L * 1024 * 1024
    private const val TARGET_CACHE_BYTES = 380L * 1024 * 1024
    private const val LRU_TOUCH_INTERVAL_MS = 10L * 60 * 1000L
    private val HEX = "0123456789abcdef".toCharArray()

    private val SHA256_TL: ThreadLocal<MessageDigest> = ThreadLocal.withInitial {
      MessageDigest.getInstance("SHA-256")
    }

    internal fun shouldBlockTelemetryParts(host: String?, path: String?): Boolean {
      val h = host?.lowercase() ?: return false
      val p = path?.lowercase() ?: ""
      return h == "tracert.alipay.com" ||
        (h == "ur.alipay.com" && p.contains("tracert")) ||
        h == "mdap.alipay.com" ||
        h == "log.mmstat.com" ||
        h == "gm.mmstat.com" ||
        h == "hm.baidu.com" ||
        h == "cnzz.com" ||
        h.endsWith(".cnzz.com") ||
        h == "www.google-analytics.com" ||
        h == "google-analytics.com" ||
        h == "www.googletagmanager.com"
    }

    /**
     * Strong-cache immutable static assets ONLY over HTTPS on 4399 game CDN (prevents cleartext MITM poisoning).
     * Strictly exclude .json/.html/.xml/config endpoints so version manifests are never stale.
     */
    internal fun isCacheableParts(scheme: String?, host: String?, path: String?): Boolean {
      if (scheme?.lowercase() != "https") return false
      val h = host?.lowercase() ?: return false
      if (h == "127.0.0.1" || h == "localhost") return false
      val p = path?.lowercase() ?: return false

      if (h.endsWith(".me4399.com") || h.endsWith(".4399.com")) {
        return p.endsWith(".assetbundle") ||
          p.endsWith(".unityweb") ||
          p.endsWith(".wasm") ||
          p.endsWith(".bin") ||
          p.endsWith(".data") ||
          p.endsWith(".bundle") ||
          p.endsWith(".ab") ||
          p.endsWith(".png") ||
          p.endsWith(".jpg") ||
          p.endsWith(".jpeg") ||
          p.endsWith(".webp") ||
          p.endsWith(".ktx") ||
          p.endsWith(".ktx2") ||
          p.endsWith(".astc") ||
          p.endsWith(".pvr") ||
          p.endsWith(".mp3") ||
          p.endsWith(".ogg") ||
          p.endsWith(".wav") ||
          p.endsWith(".m4a") ||
          p.endsWith(".ttf") ||
          p.endsWith(".otf") ||
          p.endsWith(".woff2")
      }
      return false
    }

    internal fun guessMime(url: String): String {
      val lower = url.substringBefore('?').lowercase()
      return when {
        lower.endsWith(".js") -> "application/javascript"
        lower.endsWith(".css") -> "text/css"
        lower.endsWith(".wasm") -> "application/wasm"
        lower.endsWith(".json") -> "application/json"
        lower.endsWith(".zip") -> "application/zip"
        lower.endsWith(".png") -> "image/png"
        lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
        lower.endsWith(".webp") -> "image/webp"
        lower.endsWith(".mp3") -> "audio/mpeg"
        lower.endsWith(".ogg") -> "audio/ogg"
        lower.endsWith(".wav") -> "audio/wav"
        lower.endsWith(".m4a") -> "audio/mp4"
        lower.endsWith(".ttf") -> "font/ttf"
        lower.endsWith(".otf") -> "font/otf"
        lower.endsWith(".woff2") -> "font/woff2"
        else -> "application/octet-stream"
      }
    }

    internal fun sha256Hex(s: String): String {
      val md = SHA256_TL.get()!!
      md.reset()
      val digest = md.digest(s.toByteArray(Charsets.UTF_8))
      val sb = StringBuilder(digest.size * 2)
      for (b in digest) {
        sb.append(HEX[(b.toInt() ushr 4) and 0xf])
        sb.append(HEX[b.toInt() and 0xf])
      }
      return sb.toString()
    }
  }
}
