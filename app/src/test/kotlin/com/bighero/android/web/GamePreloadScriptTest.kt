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
    // Fixed-ratio canvas scaling + accurate offsetX/offsetY touch scaling
    val normalized = script.replace(Regex("\\s+"), " ")
    assertTrue(script.contains("cw.__bhSyncCanvasAspect = syncCanvasAspect;"))
    assertTrue(script.contains("var vw = (doc.documentElement && doc.documentElement.clientWidth) || cw.innerWidth || 0;"))
    assertTrue(script.contains("var vh = (doc.documentElement && doc.documentElement.clientHeight) || cw.innerHeight || 0;"))
    assertTrue(normalized.contains("if (viewRatio < canvasRatio) { targetW = vw; targetH = vw / canvasRatio;"))
    assertTrue(normalized.contains("} else { targetH = vh; targetW = vh * canvasRatio;"))
    assertTrue(script.contains("get: function() { return screenViewportWidth(); }"))
    assertTrue(script.contains("get: function() { return screenViewportHeight(); }"))
    assertFalse(script.contains("3.4vw"))
    assertFalse(script.contains("box-reflect"))
    assertTrue(script.contains("attributeFilter: ['width', 'height']"))
    assertFalse(script.contains("attributeFilter: ['width', 'height', 'style']"))
    assertTrue(script.contains("Math.abs(actual - target) < 0.5"))
    assertFalse(script.contains("resObs.observe(curEl)"))
    assertTrue(script.contains("var expectedWidth = gameAspect > 0 ? Math.min(frameWidth, frameHeight * gameAspect) : 0;"))
    assertTrue(script.contains("var expectedHeight = gameAspect > 0 ? Math.min(frameHeight, frameWidth / gameAspect) : 0;"))
    assertTrue(script.contains("if (prop === 'offsetX') return target.offsetX * sc.sx;"))
    assertTrue(script.contains("type: 'stage_ready'"))
  }

  @Test
  fun build_watchFirstPaintClearsRetryBeforeProbeAndChecksRafBeforeSchedulingRetry() {
    val script = GamePreloadScript.build(18080, "test")
    val probe = script.substringAfter("var watchFirstPaint = function(frame)").substringBefore("var fitObs = null;")
    val rafGuard = probe.indexOf("typeof canvasWindow.requestAnimationFrame !== 'function'")
    val retryDecl = probe.indexOf("var retry = setTimeout")
    val rafEntry = probe.indexOf("canvasWindow.requestAnimationFrame(function()")
    val clearRetry = probe.indexOf("clearTimeout(retry);", startIndex = rafEntry)
    val drawImage = probe.indexOf("ctx.drawImage(canvas", startIndex = rafEntry)

    assertTrue(rafGuard in 0 until retryDecl)
    assertTrue(clearRetry in rafEntry until drawImage)
    assertFalse(probe.contains("if (err.name !== 'SecurityError')"))
  }

  @Test
  fun build_packageFetchWrapperGuardsNonGetOrBodyRequestsAndReusesConstructedRequest() {
    val script = GamePreloadScript.build(18080, "test")
    val wrapper = script.substringAfter("window.fetch = function(input, init)").substringBefore("var ensureNoZoomViewport")

    assertTrue(wrapper.contains("var hasBody ="))
    assertTrue(wrapper.contains("String(rawMethod).toUpperCase() === 'GET' && !hasBody"))
    assertTrue(wrapper.contains("try { req = new Request(input, init); } catch (_) {}"))
    assertTrue(wrapper.contains("return fetchPackage(url, req);"))
    assertTrue(wrapper.contains("return originalFetch(req);"))
  }

  @Test
  fun build_preservesWorkerReplyFlagUntilSentAndResetsItBeforeNextRequest() {
    val script = GamePreloadScript.build(18080, "test")
    val wait = script.substringAfterLast("wait: function(ta, idx, expected, timeout)")
    val send = wait.indexOf("syncXhrBinary('POST', url, hasReply ? replySlice : null)")
    val reset = wait.indexOf("i32[1] = 0")
    val receive = wait.indexOf("copyBytesInto(ta.buffer, res.bytes)")

    // 回复使用共享内存视图，提前清零会使主线程把成功的文件查询误判为超时。
    assertTrue(send >= 0 && send < reset && reset < receive)
  }

  @Test
  fun build_normalizesNonFiniteOrNonPositiveRenderScaleToZero() {
    val nanScript = GamePreloadScript.build(1234, "tok", Float.NaN)
    assertTrue(nanScript.contains("var renderScale = 0.0;"))

    val negScript = GamePreloadScript.build(1234, "tok", -1f)
    assertTrue(negScript.contains("var renderScale = 0.0;"))

    val fsScript = GamePreloadScript.build(1234, "tok", 1.5f, fullscreenCssWidth = 411, fullscreenCssHeight = 915)
    assertTrue(fsScript.contains("var targetVw = 411;"))
    assertTrue(fsScript.contains("var targetVh = 915;"))
    assertTrue(fsScript.contains("window.__bhSetViewportSize = function(w, h)"))
    assertTrue(fsScript.contains("html:not(.__bh_login_open) iframe#game-iframe"))
  }

  @Test
  fun build_detectsLoginRoutesAndSpaHistoryTransitions() {
    val script = GamePreloadScript.build(18080, "test")

    assertTrue(script.contains("var isLoginRoute = function()"))
    assertTrue(script.contains("p === '/login' || p.indexOf('/login/') === 0 || p === '/autologin' || p.indexOf('/autologin/') === 0"))
    assertTrue(script.contains("if (isLoginRoute()) return true;"))
    assertTrue(script.contains("window.history.__bhRouteHooked = true;"))
    assertTrue(script.contains("['pushState', 'replaceState'].forEach"))
    assertTrue(script.contains("window.addEventListener('popstate', onSpaRouteChange)"))
    assertTrue(script.contains("activeFrames[i].__bhWatchingPaint = false;"))
  }
}
