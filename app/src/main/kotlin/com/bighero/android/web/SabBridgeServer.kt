package com.bighero.android.web

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Localhost-only (127.0.0.1) synchronous HTTP/1.1 Keep-Alive RPC bridge implementing SyncMessenger
 * over SharedArrayBuffer + Atomics.notify (Main Thread /call) and Atomics.wait (Worker /wait).
 *
 * Hardened against localhost DoS with bounded worker threads, bounded HTTP header/line sizes,
 * authenticated OPTIONS preflight, bounded channel counts, and stale-request cleanup on timeout.
 */
class SabBridgeServer {
  private val running = AtomicBoolean(false)
  private var serverSocket: ServerSocket? = null
  private var acceptThread: Thread? = null
  private var executor: ExecutorService? = null

  val token: String = UUID.randomUUID().toString().replace("-", "")
  var port: Int = 0
    private set

  private class Channel {
    val reqQueue = LinkedBlockingQueue<ByteArray>(MAX_CHANNEL_QUEUE_DEPTH)
    val replyQueue = LinkedBlockingQueue<ByteArray>(MAX_CHANNEL_QUEUE_DEPTH)
    val everWaited = AtomicBoolean(false)
    @Volatile var lastActiveAt: Long = System.currentTimeMillis()
  }

  private val channels = ConcurrentHashMap<String, Channel>()
  @Volatile private var lastEvictAt: Long = System.currentTimeMillis()

  fun start() {
    if (!running.compareAndSet(false, true)) return
    val ss = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
    serverSocket = ss
    port = ss.localPort

    val threadIdx = AtomicInteger(1)
    val factory = ThreadFactory { r ->
      Thread(r, "bh-sab-worker-${threadIdx.getAndIncrement()}").apply { isDaemon = true }
    }
    val pool = ThreadPoolExecutor(
      4,
      MAX_WORKER_THREADS,
      60L,
      TimeUnit.SECONDS,
      SynchronousQueue(),
      factory,
    )
    executor = pool

    val acceptor = Thread({
      while (running.get()) {
        try {
          val client = ss.accept()
          try {
            pool.execute { handleClient(client) }
          } catch (_: RejectedExecutionException) {
            runCatching { client.close() }
          }
        } catch (_: Exception) {
          if (!running.get()) break
        }
      }
    }, "bh-sab-accept").apply { isDaemon = true }
    acceptThread = acceptor
    acceptor.start()
  }

  fun stop() {
    if (!running.compareAndSet(true, false)) return
    runCatching { serverSocket?.close() }
    serverSocket = null
    acceptThread?.interrupt()
    acceptThread = null
    executor?.shutdownNow()
    executor = null
    channels.clear()
  }

  private fun getOrCreateChannel(chanId: String): Channel? {
    val now = System.currentTimeMillis()
    if (channels.size > 32 && (now - lastEvictAt > 30_000L || channels.size >= MAX_CHANNELS)) {
      lastEvictAt = now
      for ((k, ch) in channels) {
        if (now - ch.lastActiveAt > CHANNEL_IDLE_TTL_MS && ch.reqQueue.isEmpty() && ch.replyQueue.isEmpty()) {
          channels.remove(k, ch)
        }
      }
    }
    channels[chanId]?.let {
      it.lastActiveAt = now
      return it
    }
    if (channels.size >= MAX_CHANNELS) return null
    return channels.computeIfAbsent(chanId) { Channel() }.also { it.lastActiveAt = now }
  }

  private fun handleClient(socket: Socket) {
    socket.use { sock ->
      sock.tcpNoDelay = true
      sock.soTimeout = 70_000
      val input = BufferedInputStream(sock.getInputStream(), 16 * 1024)
      val output = BufferedOutputStream(sock.getOutputStream(), 16 * 1024)

      // HTTP/1.1 persistent connection loop
      while (running.get()) {
        val requestLine = try {
          readLineAsciiBounded(input, MAX_LINE_BYTES)
        } catch (_: Exception) {
          null
        } ?: break
        if (requestLine.isEmpty()) continue

        val parts = requestLine.split(' ')
        if (parts.size < 2) break
        val method = parts[0].uppercase()
        val rawTarget = parts[1]

        var contentLength = 0
        var closeRequested = false
        var headerCount = 0
        var malformed = false
        while (true) {
          val line = try {
            readLineAsciiBounded(input, MAX_LINE_BYTES)
          } catch (_: Exception) {
            malformed = true
            null
          } ?: return
          if (line.isEmpty()) break
          headerCount++
          if (headerCount > MAX_HEADERS) {
            malformed = true
            break
          }
          val colon = line.indexOf(':')
          if (colon > 0) {
            val k = line.substring(0, colon).trim().lowercase()
            val v = line.substring(colon + 1).trim()
            if (k == "content-length") {
              val parsedLen = v.toIntOrNull()
              if (parsedLen == null || parsedLen < 0 || parsedLen > MAX_BUFFER_BYTES) {
                malformed = true
                break
              }
              contentLength = parsedLen
            } else if (k == "connection" && v.equals("close", ignoreCase = true)) {
              closeRequested = true
            }
          }
        }
        if (malformed) {
          writeResponse(output, 400, "text/plain", "bad request".toByteArray(), keepAlive = false)
          break
        }

        val qIdx = rawTarget.indexOf('?')
        val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val isCallPath = path == "/call/$token"
        val isWaitPath = path == "/wait/$token"

        // Enforce token authentication BEFORE handling OPTIONS or reading body
        if (!isCallPath && !isWaitPath) {
          writeResponse(output, 403, "text/plain", "forbidden".toByteArray(), keepAlive = false)
          break
        }

        val keepAlive = !closeRequested
        if (method == "OPTIONS") {
          writeResponse(output, 204, "text/plain", ByteArray(0), keepAlive = keepAlive)
          if (!keepAlive) break
          continue
        }

        val body = if (contentLength > 0) readExact(input, contentLength) else ByteArray(0)
        val query = if (qIdx >= 0) parseQuery(rawTarget.substring(qIdx + 1)) else emptyMap()

        if (isCallPath) {
          handleCall(query, body, output, keepAlive)
        } else {
          handleWait(query, body, output, keepAlive)
        }
        if (!keepAlive) break
      }
    }
  }

  private fun handleCall(query: Map<String, String>, body: ByteArray, output: OutputStream, keepAlive: Boolean) {
    val chanId = query["chan"]?.takeIf { it.isNotBlank() && it.length <= 128 }
      ?: return writeResponse(output, 400, "text/plain", "missing chan".toByteArray(), keepAlive = keepAlive)
    val ch = getOrCreateChannel(chanId)
      ?: return writeResponse(output, 429, "text/plain", "too many channels".toByteArray(), keepAlive = false)

    // Discard any orphaned reply from a previous timed-out call so responses stay synchronized
    ch.replyQueue.clear()
    if (!ch.reqQueue.offer(body)) {
      ch.reqQueue.poll()
      ch.reqQueue.offer(body)
    }

    // Never freeze the JS Main Thread for 30s if no Worker has attached to this channel yet
    val pollMs = if (ch.everWaited.get()) 8_000L else 1_500L
    val reply = try {
      ch.replyQueue.poll(pollMs, TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
      null
    }

    if (reply != null) {
      writeResponse(
        output,
        200,
        "application/octet-stream",
        reply,
        mapOf("X-SAB-Woken" to "1"),
        keepAlive = keepAlive,
      )
    } else {
      // Remove unconsumed request on timeout to prevent memory leak and next-wait RPC desync
      ch.reqQueue.remove(body)
      writeResponse(
        output,
        200,
        "application/octet-stream",
        ByteArray(0),
        mapOf("X-SAB-Woken" to "0"),
        keepAlive = keepAlive,
      )
    }
  }

  private fun handleWait(query: Map<String, String>, body: ByteArray, output: OutputStream, keepAlive: Boolean) {
    val chanId = query["chan"]?.takeIf { it.isNotBlank() && it.length <= 128 }
      ?: return writeResponse(output, 400, "text/plain", "missing chan".toByteArray(), keepAlive = keepAlive)
    val hasReply = query["hasReply"] == "1"
    val timeoutMs = query["timeout"]?.toLongOrNull()?.coerceIn(1L, 60_000L) ?: 60_000L
    val ch = getOrCreateChannel(chanId)
      ?: return writeResponse(output, 429, "text/plain", "too many channels".toByteArray(), keepAlive = false)
    ch.everWaited.set(true)

    if (hasReply) {
      if (!ch.replyQueue.offer(body)) {
        ch.replyQueue.poll()
        ch.replyQueue.offer(body)
      }
    }

    val nextReq = try {
      ch.reqQueue.poll(timeoutMs, TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
      null
    }

    if (nextReq != null) {
      writeResponse(
        output,
        200,
        "application/octet-stream",
        nextReq,
        mapOf("X-SAB-Result" to "ok"),
        keepAlive = keepAlive,
      )
    } else {
      writeResponse(
        output,
        200,
        "application/octet-stream",
        ByteArray(0),
        mapOf("X-SAB-Result" to "timed-out"),
        keepAlive = keepAlive,
      )
    }
  }

  private fun writeResponse(
    output: OutputStream,
    status: Int,
    contentType: String,
    body: ByteArray,
    extraHeaders: Map<String, String> = emptyMap(),
    keepAlive: Boolean = true,
  ) {
    val reason = when (status) {
      200 -> "OK"
      204 -> "No Content"
      400 -> "Bad Request"
      403 -> "Forbidden"
      429 -> "Too Many Requests"
      else -> "OK"
    }
    val sb = StringBuilder(384)
    sb.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
    sb.append("Content-Type: ").append(contentType).append("\r\n")
    sb.append("Content-Length: ").append(body.size).append("\r\n")
    sb.append("Access-Control-Allow-Origin: *\r\n")
    sb.append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
    sb.append("Access-Control-Allow-Headers: *\r\n")
    sb.append("Access-Control-Expose-Headers: X-SAB-Result, X-SAB-Woken\r\n")
    sb.append("Access-Control-Allow-Private-Network: true\r\n")
    sb.append("Access-Control-Max-Age: 86400\r\n")
    sb.append("Cache-Control: no-store\r\n")
    if (keepAlive) {
      sb.append("Connection: keep-alive\r\n")
      sb.append("Keep-Alive: timeout=65, max=1000\r\n")
    } else {
      sb.append("Connection: close\r\n")
    }
    for ((k, v) in extraHeaders) {
      sb.append(k).append(": ").append(v).append("\r\n")
    }
    sb.append("\r\n")
    output.write(sb.toString().toByteArray(Charsets.US_ASCII))
    if (body.isNotEmpty()) {
      output.write(body)
    }
    output.flush()
  }

  private fun readLineAsciiBounded(input: BufferedInputStream, maxBytes: Int): String? {
    val out = ByteArrayOutputStream(128)
    var b = input.read()
    if (b == -1) return null
    var count = 0
    while (b != -1) {
      if (b == '\n'.code) break
      if (b != '\r'.code) {
        count++
        if (count > maxBytes) {
          throw IllegalArgumentException("HTTP line exceeds limit ($maxBytes)")
        }
        out.write(b)
      }
      b = input.read()
    }
    return out.toString("US-ASCII")
  }

  private fun readExact(input: BufferedInputStream, length: Int): ByteArray {
    val buf = ByteArray(length)
    var read = 0
    while (read < length) {
      val n = input.read(buf, read, length - read)
      if (n <= 0) break
      read += n
    }
    return if (read == length) buf else buf.copyOf(read)
  }

  private fun parseQuery(qs: String): Map<String, String> {
    val map = LinkedHashMap<String, String>()
    for (part in qs.split('&')) {
      val eq = part.indexOf('=')
      if (eq > 0) {
        map[part.substring(0, eq)] = part.substring(eq + 1)
      }
    }
    return map
  }

  companion object {
    private const val MAX_BUFFER_BYTES = 32 * 1024 * 1024
    private const val MAX_LINE_BYTES = 8 * 1024
    private const val MAX_HEADERS = 64
    private const val MAX_WORKER_THREADS = 32
    private const val MAX_CHANNELS = 128
    private const val MAX_CHANNEL_QUEUE_DEPTH = 4
    private const val CHANNEL_IDLE_TTL_MS = 300_000L
  }
}
