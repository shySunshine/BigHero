package com.bighero.android.timer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread
import kotlin.math.abs

class ServerClockSyncTest {

  @Test
  fun msUntilNextSecond_alignsToWholeSecondBoundary() {
    assertEquals(1_008L, ServerClockSync.msUntilNextSecond(1_700_000_000_000L))
    assertEquals(508L, ServerClockSync.msUntilNextSecond(1_700_000_000_500L))
    assertEquals(158L, ServerClockSync.msUntilNextSecond(1_700_000_000_850L))
    assertEquals(15L, ServerClockSync.msUntilNextSecond(1_700_000_000_999L))
  }

  @Test
  fun parseMillisecondTimestamp_parsesTaobaoPayloadAndRejectsInvalid() {
    val payload = """{"api":"mtop.common.getTimestamp","v":"*","ret":["SUCCESS::接口调用成功"],"data":{"t":"1765559513482"}}"""
    assertEquals(1765559513482L, ServerClockSync.parseMillisecondTimestamp(payload))
    assertEquals(1765559513482L, ServerClockSync.parseMillisecondTimestamp("""{"t":1765559513482}"""))
    assertNull(ServerClockSync.parseMillisecondTimestamp("""{"t":"12345"}"""))
    assertNull(ServerClockSync.parseMillisecondTimestamp("not json"))
  }

  @Test
  fun parseHttpDateToEpochMs_parsesRfc1123DateHeader() {
    val parsed = ServerClockSync.parseHttpDateToEpochMs("Sun, 13 Dec 2026 08:00:00 GMT")
    assertNotNull(parsed)
    val expected = Instant.parse("2026-12-13T08:00:00Z").toEpochMilli()
    assertEquals(expected, parsed)
    assertNull(ServerClockSync.parseHttpDateToEpochMs("invalid-date"))
  }

  @Test
  fun sampleMillisecondEndpoint_measuresSimulatedServerOffsetAccurately() {
    val simulatedOffsetMs = 2_350L
    ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
      val worker = thread(start = true, isDaemon = true) {
        repeat(2) {
          server.accept().use { socket ->
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            while (true) {
              val line = reader.readLine() ?: break
              if (line.isEmpty()) break
            }
            val serverNow = System.currentTimeMillis() + simulatedOffsetMs
            val body = """{"data":{"t":"$serverNow"}}"""
            val resp = buildString {
              append("HTTP/1.1 200 OK\r\n")
              append("Content-Type: application/json\r\n")
              append("Content-Length: ${body.toByteArray().size}\r\n")
              append("Connection: close\r\n\r\n")
              append(body)
            }
            socket.getOutputStream().write(resp.toByteArray())
            socket.getOutputStream().flush()
          }
        }
      }

      val measured = ServerClockSync.sampleMillisecondEndpoint("http://127.0.0.1:${server.localPort}/time")
      worker.join(2_000)
      assertNotNull("Expected non-null offset from local timestamp server", measured)
      assertTrue(
        "Expected offset near +${simulatedOffsetMs}ms, got ${measured}ms",
        abs(measured!! - simulatedOffsetMs) < 200L,
      )
    }
  }

  @Test
  fun sampleHttpDateHeader_measuresOffsetFromHeadResponse() {
    val simulatedOffsetMs = -3_000L
    ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
      val worker = thread(start = true, isDaemon = true) {
        server.accept().use { socket ->
          val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
          while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
          }
          val serverInstant = Instant.ofEpochMilli(System.currentTimeMillis() + simulatedOffsetMs)
          val dateStr = DateTimeFormatter.RFC_1123_DATE_TIME.format(serverInstant.atOffset(ZoneOffset.UTC))
          val resp = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Date: $dateStr\r\n")
            append("Content-Length: 0\r\n")
            append("Connection: close\r\n\r\n")
          }
          socket.getOutputStream().write(resp.toByteArray())
          socket.getOutputStream().flush()
        }
      }

      val measured = ServerClockSync.sampleHttpDateHeader("http://127.0.0.1:${server.localPort}/")
      worker.join(2_000)
      assertNotNull("Expected non-null offset from HTTP Date header", measured)
      // HTTP Date is 1-second quantized (+500ms midpoint compensation -> ±600ms bound)
      assertTrue(
        "Expected offset near ${simulatedOffsetMs}ms, got ${measured}ms",
        abs(measured!! - simulatedOffsetMs) < 800L,
      )
    }
  }
}
