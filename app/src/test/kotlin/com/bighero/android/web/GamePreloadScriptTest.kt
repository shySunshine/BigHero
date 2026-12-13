package com.bighero.android.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GamePreloadScriptTest {

  @Test
  fun build_containsHardenedWasmMemoryHandlingAndNoShadowingBugs() {
    val script = GamePreloadScript.build(bridgePort = 18080, bridgeToken = "tok_abc123", initRenderScale = 1.5f)

    assertTrue(script.contains("http://127.0.0.1:18080"))
    assertTrue(script.contains("tok_abc123"))
    assertTrue(script.contains("var renderScale = 1.5;"))

    // Wasm memory leak fixes: releases moduleBytesMap after instantiation & avoids unconditional clone leak
    assertTrue(script.contains("moduleBytesMap.delete(first)"))
    assertTrue(script.contains("clone.body.cancel()"))

    // Chunked Uint8Array Wasm section patching (no JS Array byte-by-byte push)
    assertTrue(script.contains("var chunks = [bytes.subarray(0, 8)]"))
    assertFalse(script.contains("out.push(bytes[k])"))

    // No var isPaladinxHost shadowing bug in mobile layout adapter
    assertTrue(script.contains("var fitIsPaladinxHost"))
    // Polling terminates after stabilization
    assertTrue(script.contains("clearInterval(fitPollId)"))
    // Blob URLs are revoked
    assertTrue(script.contains("URL.revokeObjectURL"))
    // Zero-copy subarray for SAB payload slicing
    assertTrue(script.contains("u8.subarray(0, 16 + payloadLen)"))
    // Dead code removed
    assertFalse(script.contains("/sync/"))
    assertFalse(script.contains("__lookupSetter__"))

    // Phase A & B: WebGL readiness probe + background default-FBO GPU draw-skip
    assertTrue(script.contains("window.__bhBridge"))
    assertTrue(script.contains("window.__bhSetSkipGpu"))
    assertTrue(script.contains("0x8D40"))
    assertTrue(script.contains("drawElementsInstanced"))

    // Zoom lock & double-tap suppression
    assertTrue(script.contains("user-scalable=no"))
    assertTrue(script.contains("touch-action: none !important"))
    // Background tickWorker supports higher clicking floor FPS (> 5fps)
    assertTrue(script.contains("Math.max(16, Math.round(1000 / bgFps))"))
  }

  @Test
  fun build_normalizesNonFiniteOrNonPositiveRenderScaleToZero() {
    val nanScript = GamePreloadScript.build(1234, "tok", Float.NaN)
    assertTrue(nanScript.contains("var renderScale = 0.0;"))

    val negScript = GamePreloadScript.build(1234, "tok", -1f)
    assertTrue(negScript.contains("var renderScale = 0.0;"))
  }
}
