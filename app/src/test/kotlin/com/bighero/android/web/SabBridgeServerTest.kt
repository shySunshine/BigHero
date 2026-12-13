package com.bighero.android.web

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SabBridgeServerTest {
  private lateinit var server: SabBridgeServer

  @Before
  fun setUp() {
    server = SabBridgeServer()
    server.start()
  }

  @After
  fun tearDown() {
    server.stop()
  }

  @Test
  fun rejectsUnauthenticatedRequestsIncludingOptions() {
    val badCall = URL("http://127.0.0.1:${server.port}/call/wrongtoken?chan=c1").openConnection() as HttpURLConnection
    badCall.requestMethod = "POST"
    assertEquals(403, badCall.responseCode)
    badCall.disconnect()

    val badOpt = URL("http://127.0.0.1:${server.port}/call/wrongtoken?chan=c1").openConnection() as HttpURLConnection
    badOpt.requestMethod = "OPTIONS"
    assertEquals(403, badOpt.responseCode)
    badOpt.disconnect()

    val okOpt = URL("http://127.0.0.1:${server.port}/call/${server.token}?chan=c1").openConnection() as HttpURLConnection
    okOpt.requestMethod = "OPTIONS"
    assertEquals(204, okOpt.responseCode)
    okOpt.disconnect()
  }

  @Test
  fun callAndWait_exchangesBinaryPayloadsSynchronously() {
    val pool = Executors.newFixedThreadPool(2)
    val reqBytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
    val replyBytes = byteArrayOf(9, 8, 7, 6)

    try {
      // Worker waits on chan=c1, receives reqBytes, then sends back replyBytes via second /wait?hasReply=1
      val workerFuture = pool.submit(
        Callable {
          val w1 = (URL("http://127.0.0.1:${server.port}/wait/${server.token}?chan=c1&hasReply=0&timeout=3000")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
          }
          val received = w1.inputStream.use { it.readBytes() }
          val w1Res = w1.getHeaderField("X-SAB-Result")
          w1.disconnect()

          val w2 = (URL("http://127.0.0.1:${server.port}/wait/${server.token}?chan=c1&hasReply=1&timeout=100")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            outputStream.use { it.write(replyBytes) }
          }
          w2.inputStream.use { it.readBytes() }
          w2.disconnect()

          w1Res to received
        },
      )

      // Give worker a moment to attach to /wait
      Thread.sleep(100L)

      val callConn = (URL("http://127.0.0.1:${server.port}/call/${server.token}?chan=c1")
        .openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        doOutput = true
        outputStream.use { it.write(reqBytes) }
      }
      assertEquals(200, callConn.responseCode)
      assertEquals("1", callConn.getHeaderField("X-SAB-Woken"))
      val gotReply = callConn.inputStream.use { it.readBytes() }
      callConn.disconnect()

      val (w1Res, workerGotReq) = workerFuture.get(5, TimeUnit.SECONDS)
      assertEquals("ok", w1Res)
      assertArrayEquals(reqBytes, workerGotReq)
      assertArrayEquals(replyBytes, gotReply)
    } finally {
      pool.shutdownNow()
    }
  }

  @Test
  fun callTimeout_cleansStaleRequestSoNextWaitDoesNotDesync() {
    // 1. Send a /call when no worker is listening -> times out in ~1500ms with X-SAB-Woken: 0
    val callConn = (URL("http://127.0.0.1:${server.port}/call/${server.token}?chan=stale_chan")
      .openConnection() as HttpURLConnection).apply {
      requestMethod = "POST"
      doOutput = true
      outputStream.use { it.write("STALE_REQ".toByteArray()) }
    }
    assertEquals(200, callConn.responseCode)
    assertEquals("0", callConn.getHeaderField("X-SAB-Woken"))
    callConn.inputStream.use { it.readBytes() }
    callConn.disconnect()

    // 2. Subsequent /wait should NOT receive the stale timed-out request
    val waitConn = (URL("http://127.0.0.1:${server.port}/wait/${server.token}?chan=stale_chan&hasReply=0&timeout=150")
      .openConnection() as HttpURLConnection).apply {
      requestMethod = "POST"
      doOutput = true
    }
    assertEquals(200, waitConn.responseCode)
    assertEquals("timed-out", waitConn.getHeaderField("X-SAB-Result"))
    assertEquals(0, waitConn.inputStream.use { it.readBytes() }.size)
    waitConn.disconnect()
  }

  @Test
  fun rejectsOversizedRequestLineAndExcessiveHeadersWithoutCrashing() {
    // Oversized line (> 8KB)
    Socket("127.0.0.1", server.port).use { sock ->
      sock.soTimeout = 2000
      val hugeLine = "GET /" + "a".repeat(12_000) + " HTTP/1.1\r\n\r\n"
      sock.getOutputStream().write(hugeLine.toByteArray())
      sock.getOutputStream().flush()
      val firstByte = BufferedInputStream(sock.getInputStream()).read()
      // Server should close socket cleanly (EOF = -1) or return 400
      assertTrue(firstByte == -1 || firstByte == 'H'.code)
    }

    // Too many headers (> 64)
    Socket("127.0.0.1", server.port).use { sock ->
      sock.soTimeout = 2000
      val sb = StringBuilder("OPTIONS /call/${server.token} HTTP/1.1\r\n")
      for (i in 1..80) {
        sb.append("X-Header-").append(i).append(": val\r\n")
      }
      sb.append("\r\n")
      sock.getOutputStream().write(sb.toString().toByteArray())
      sock.getOutputStream().flush()
      val resp = sock.getInputStream().bufferedReader().readLine().orEmpty()
      assertTrue("Expected 400 Bad Request, got: $resp", resp.contains("400"))
    }

    // Server must still serve valid requests afterwards
    val okOpt = URL("http://127.0.0.1:${server.port}/call/${server.token}?chan=health").openConnection() as HttpURLConnection
    okOpt.requestMethod = "OPTIONS"
    assertEquals(204, okOpt.responseCode)
    okOpt.disconnect()
  }
}
