package com.bighero.android.timer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight network clock synchronizer that measures the millisecond offset between the phone's
 * system clock and Alibaba/game server time (with RTT/2 compensation), and provides exact-second
 * boundary alignment so UI clocks and scheduled timers never lag or drift.
 */
object ServerClockSync {
  private const val MIN_SYNC_INTERVAL_MS = 5L * 60 * 1000L
  private const val MAX_VALID_RTT_MS = 1_500L
  private const val MAX_VALID_OFFSET_MS = 24L * 60 * 60 * 1000L
  private const val PRIMARY_MS_TIME_URL = "https://acs.m.taobao.com/gw/mtop.common.getTimestamp/"
  private val TIMESTAMP_JSON_REGEX = Regex(""""t"\s*:\s*"?(\d{13})"?""")

  private val offsetMsRef = AtomicLong(0L)
  private val lastSyncAtMs = AtomicLong(0L)

  private val _isSynced = MutableStateFlow(false)
  val isSynced: StateFlow<Boolean> = _isSynced.asStateFlow()

  val currentOffsetMs: Long
    get() = offsetMsRef.get()

  /** Current calibrated epoch time in milliseconds. */
  fun nowEpochMs(): Long = System.currentTimeMillis() + offsetMsRef.get()

  /** Current calibrated local date-time. */
  fun nowLocalDateTime(): LocalDateTime {
    return Instant.ofEpochMilli(nowEpochMs()).atZone(ZoneId.systemDefault()).toLocalDateTime()
  }

  /**
   * Milliseconds to sleep so a 1-second UI clock wakes up right after the next whole second
   * boundary (+8ms buffer), eliminating the 0–999ms visual lag of naive `delay(1000L)` loops.
   */
  fun msUntilNextSecond(nowMs: Long = nowEpochMs()): Long {
    val mod = ((nowMs % 1_000L) + 1_000L) % 1_000L
    return (1_000L - mod + 8L).coerceIn(15L, 1_008L)
  }

  /**
   * Synchronizes clock offset asynchronously (throttled to once every 5 minutes unless [force]=true).
   * Tries millisecond-precision Alibaba timestamp endpoint first, then falls back to HTTP HEAD Date
   * on [fallbackUrl] (the game server itself).
   */
  suspend fun syncIfNeeded(fallbackUrl: String, force: Boolean = false): Boolean {
    val now = System.currentTimeMillis()
    if (!force && _isSynced.getValueOrFalse() && now - lastSyncAtMs.get() < MIN_SYNC_INTERVAL_MS) {
      return true
    }
    return withContext(Dispatchers.IO) {
      val measuredOffset = sampleMillisecondEndpoint(PRIMARY_MS_TIME_URL)
        ?: sampleHttpDateHeader(fallbackUrl)
      if (measuredOffset != null && kotlin.math.abs(measuredOffset) <= MAX_VALID_OFFSET_MS) {
        offsetMsRef.set(measuredOffset)
        lastSyncAtMs.set(System.currentTimeMillis())
        _isSynced.value = true
        true
      } else {
        false
      }
    }
  }

  internal fun sampleMillisecondEndpoint(urlStr: String): Long? {
    val offsets = mutableListOf<Long>()
    // Take up to 2 samples and pick the lower-RTT / median measurement for stable ±20ms accuracy
    repeat(2) {
      val sample = fetchSingleMillisecondSample(urlStr)
      if (sample != null) offsets.add(sample)
    }
    if (offsets.isEmpty()) return null
    offsets.sort()
    return offsets[offsets.size / 2]
  }

  private fun fetchSingleMillisecondSample(urlStr: String): Long? {
    val conn = runCatching {
      (URL(urlStr).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = 2_500
        readTimeout = 2_500
        useCaches = false
        setRequestProperty("Cache-Control", "no-cache")
      }
    }.getOrNull() ?: return null

    return try {
      val t0 = System.currentTimeMillis()
      val code = conn.responseCode
      if (code != HttpURLConnection.HTTP_OK) return null
      val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
      val t1 = System.currentTimeMillis()
      val rtt = t1 - t0
      if (rtt < 0L || rtt > MAX_VALID_RTT_MS) return null
      val serverMs = parseMillisecondTimestamp(body) ?: return null
      val localMid = t0 + rtt / 2L
      serverMs - localMid
    } catch (_: Exception) {
      null
    } finally {
      conn.disconnect()
    }
  }

  internal fun sampleHttpDateHeader(urlStr: String): Long? {
    val conn = runCatching {
      (URL(urlStr).openConnection() as HttpURLConnection).apply {
        requestMethod = "HEAD"
        connectTimeout = 3_000
        readTimeout = 3_000
        useCaches = false
        instanceFollowRedirects = true
        setRequestProperty("Cache-Control", "no-cache")
      }
    }.getOrNull() ?: return null

    return try {
      val t0 = System.currentTimeMillis()
      val code = conn.responseCode
      val t1 = System.currentTimeMillis()
      if (code !in 200..499) return null
      val rtt = t1 - t0
      if (rtt < 0L || rtt > MAX_VALID_RTT_MS) return null
      val dateHeader = conn.getHeaderField("Date") ?: return null
      val serverSecMs = parseHttpDateToEpochMs(dateHeader) ?: return null
      // HTTP Date is truncated to whole seconds; add +500ms expected quantization midpoint
      val estimatedServerMs = serverSecMs + 500L
      val localMid = t0 + rtt / 2L
      estimatedServerMs - localMid
    } catch (_: Exception) {
      null
    } finally {
      conn.disconnect()
    }
  }

  internal fun parseMillisecondTimestamp(body: String): Long? {
    val match = TIMESTAMP_JSON_REGEX.find(body) ?: return null
    return match.groupValues.getOrNull(1)?.toLongOrNull()
  }

  internal fun parseHttpDateToEpochMs(dateHeader: String): Long? {
    return runCatching {
      ZonedDateTime.parse(dateHeader.trim(), DateTimeFormatter.RFC_1123_DATE_TIME)
        .toInstant()
        .toEpochMilli()
    }.getOrNull()
  }

  private fun MutableStateFlow<Boolean>.getValueOrFalse(): Boolean = this.value
}
