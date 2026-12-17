package com.bighero.android.web

/**
 * Document-start preload script injected into Android System WebView (and automatically
 * prepended into every spawned Web Worker) to run Alipay Game Center (wanyiwan.top) Unity Wasm:
 *
 * 1. FakeSharedArrayBuffer / WorkerSharedArrayBuffer + Atomics.wait / Atomics.notify backed by
 *    SabBridgeServer (127.0.0.1 sync XHR bridge), with 8MB cap, lightweight { __gbSab } postMessage
 *    marshalling, and explicit ArrayBuffer.prototype byteLength/slice descriptors on prototype.
 * 2. WebAssembly.Memory / compile / instantiate / instantiateStreaming OOM fallback that rewrites
 *    Wasm Memory Section (ID = 5) max pages (8192 -> 6144 -> 4096 -> 2048 -> 1024) on 32-bit WebView.
 * 3. OPFS FileSystemFileHandle.prototype.createWritable() polyfill via Worker createSyncAccessHandle().
 * 4. Background keep-alive visibility spoofing & wanyiwan.top #game-iframe mobile fullscreen CSS.
 */
object GamePreloadScript {

  fun build(
    bridgePort: Int,
    bridgeToken: String,
    initRenderScale: Float = 1.5f,
    fullscreenCssWidth: Int = 0,
    fullscreenCssHeight: Int = 0,
  ): String {
    val bridgeBase = "http://127.0.0.1:$bridgePort"
    val corePrelude = buildCorePrelude(bridgeBase, bridgeToken)
    val escapedPrelude = jsStringLiteral(corePrelude)
    val safeInitScale = if (initRenderScale.isFinite() && initRenderScale > 0f) initRenderScale else 0f
    val safeFullW = fullscreenCssWidth.coerceAtLeast(0)
    val safeFullH = fullscreenCssHeight.coerceAtLeast(0)

    return """
      (function() {
        if (window.__bhPreloadInstalled) return;
        window.__bhPreloadInstalled = true;

        // 0. Power-saving DPR cap + WebGL MSAA disable + Background Audio suspend
        try {
          var nativeDpr = Number(window.devicePixelRatio) || 1;
          var renderScale = $safeInitScale;
          var targetVw = $safeFullW;
          var targetVh = $safeFullH;
          try {
            if (window.top && window.top !== window && typeof window.top.__bhRenderScale === 'number') {
              renderScale = window.top.__bhRenderScale;
            }
            if (window.top && window.top !== window && typeof window.top.__bhTargetVw === 'number') {
              targetVw = window.top.__bhTargetVw;
              targetVh = window.top.__bhTargetVh || 0;
            }
          } catch (_) {}
          window.__bhRenderScale = renderScale;
          window.__bhTargetVw = targetVw;
          window.__bhTargetVh = targetVh;

          var applyDprGetter = function(win) {
            if (!win || win.__bhDprPatched) return;
            win.__bhDprPatched = true;
            var baseDpr = Number(win.devicePixelRatio) || nativeDpr || 1;
            try {
              Object.defineProperty(win, 'devicePixelRatio', {
                configurable: true,
                get: function() {
                  var s = window.__bhRenderScale;
                  return (s > 0 && s < baseDpr) ? s : baseDpr;
                },
                set: function(_) {}
              });
            } catch (_) {}
          };
          applyDprGetter(window);

          var skipGpu = false;
          try {
            if (window.top && window.top !== window && typeof window.top.__bhSkipGpu === 'boolean') {
              skipGpu = window.top.__bhSkipGpu;
            }
          } catch (_) {}
          window.__bhSkipGpu = skipGpu;
          window.__bhKeepDrawAt = 0;
          window.__bhKeepDrawUntil = 0;

          // 游戏加载后会清理子窗口的全局属性，保留通信对象和绘制状态。
          var gameTop = window.top;
          var isWanyiwanHost = location.hostname === 'wanyiwan.top' || location.hostname.endsWith('.wanyiwan.top');
          var isTopDocument = window === gameTop;
          var gameBridge = window.__bhBridge;
          var stageSent = false;
          var readySent = false;
          var reportStageVisible = function() {
            if (stageSent || readySent) return;
            if (isTopDocument && isWanyiwanHost &&
                !document.documentElement.classList.contains('__bh_game_active')) {
              window.__bhPendingStageVisible = true;
              return;
            }
            if (isTopDocument) {
              window.__bhPendingStageVisible = false;
              if (gameBridge) gameBridge.postMessage(JSON.stringify({ type: 'stage_ready' }));
            } else {
              gameTop.postMessage({ __bhChildStageVisible: true }, '*');
            }
            stageSent = true;
          };
          window.__bhReportStageVisible = reportStageVisible;

          var reportGameReady = function(nativeSabFlag) {
            if (readySent || (isTopDocument && isWanyiwanHost && !stageSent)) return;
            var nativeSab = typeof nativeSabFlag === 'boolean' ? nativeSabFlag : !window.__bhSabActive;
            if (isTopDocument) {
              if (gameBridge) gameBridge.postMessage(JSON.stringify({ type: 'ready', nativeSab: nativeSab }));
            } else {
              gameTop.postMessage({ __bhChildReady: true, nativeSab: nativeSab }, '*');
            }
            readySent = true;
            if (releaseDirs) releaseDirs();
          };
          window.__bhReportReady = reportGameReady;

          var instrumentWebGlCtx = function(ctx) {
            if (!ctx || ctx.__bhGlCtxPatched) return ctx;
            ctx.__bhGlCtxPatched = true;
            ctx.__bhBoundFb = null;
            var drawFrameCount = 0;
            var lastCountedFrameTs = 0;
            try {
              if (typeof ctx.bindFramebuffer === 'function') {
                var origBindFb = ctx.bindFramebuffer;
                ctx.bindFramebuffer = function(target, fb) {
                  // Only track DRAW / general framebuffer target (0x8D40 = FRAMEBUFFER, 0x8CA9 = DRAW_FRAMEBUFFER)
                  if (target === 0x8D40 || target === 0x8CA9) {
                    this.__bhBoundFb = fb || null;
                  }
                  return origBindFb.apply(this, arguments);
                };
              }
              var countVisibleFrame = function(gl) {
                var ts = Date.now();
                if (ts - lastCountedFrameTs < 12 || gl.__bhBoundFb) return;
                lastCountedFrameTs = ts;
                var canvas = gl.canvas;
                if (!canvas || !canvas.isConnected || !canvas.clientWidth || !canvas.clientHeight) return;
                drawFrameCount++;
                if (drawFrameCount === 1 || drawFrameCount === 20) {
                  var win = canvas.ownerDocument.defaultView;
                  if (win && typeof win.__bhSyncCanvasAspect === 'function') win.__bhSyncCanvasAspect();
                  if (drawFrameCount === 1) reportStageVisible();
                  else reportGameReady();
                }
              };
              var shouldSkipDefaultFbo = function(gl) {
                if (!window.__bhSkipGpu || gl.__bhBoundFb) return false;
                var now = Date.now();
                if (now <= window.__bhKeepDrawUntil) return false;
                if (now - window.__bhKeepDrawAt >= 10000) {
                  window.__bhKeepDrawAt = now;
                  window.__bhKeepDrawUntil = now + 24;
                  return false;
                }
                return true;
              };
              var wrapDrawMethod = function(name) {
                var orig = ctx[name];
                if (typeof orig !== 'function') return;
                ctx[name] = function() {
                  if (shouldSkipDefaultFbo(this)) return;
                  var result = orig.apply(this, arguments);
                  if (!readySent && name !== 'clear') countVisibleFrame(this);
                  return result;
                };
              };
              wrapDrawMethod('drawArrays');
              wrapDrawMethod('drawElements');
              wrapDrawMethod('drawArraysInstanced');
              wrapDrawMethod('drawElementsInstanced');
              wrapDrawMethod('clear');
            } catch (_) {}
            return ctx;
          };

          // Disable expensive 4x MSAA on mobile WebGL when power-saving renderScale is active,
          // and attach lightweight readiness probe + background default-FBO GPU draw-skip.
          var patchWebGlContext = function(win) {
            try {
              var proto = win && win.HTMLCanvasElement && win.HTMLCanvasElement.prototype;
              if (!proto || proto.__bhGlPatched) return;
              proto.__bhGlPatched = true;
              var origGetCtx = proto.getContext;
              proto.getContext = function(type, attrs) {
                var isGl = (type === 'webgl' || type === 'webgl2' || type === 'experimental-webgl');
                var ctx;
                if (isGl && window.__bhRenderScale > 0) {
                  var nextAttrs = (attrs && typeof attrs === 'object') ? Object.assign({}, attrs) : {};
                  nextAttrs.antialias = false;
                  nextAttrs.powerPreference = 'low-power';
                  ctx = origGetCtx.call(this, type, nextAttrs);
                } else {
                  ctx = origGetCtx.apply(this, arguments);
                }
                if (isGl && ctx) {
                  instrumentWebGlCtx(ctx);
                  try {
                    if (typeof win.__bhSyncCanvasAspect === 'function') {
                      win.__bhSyncCanvasAspect();
                      setTimeout(win.__bhSyncCanvasAspect, 100);
                      setTimeout(win.__bhSyncCanvasAspect, 500);
                      setTimeout(win.__bhSyncCanvasAspect, 1500);
                    }
                  } catch (_) {}
                }
                return ctx;
              };
            } catch (_) {}
          };
          patchWebGlContext(window);

          var patchVisibilityOn = function(win) {
            if (!win || win.__bhVisPatched) return;
            win.__bhVisPatched = true;
            try {
              var doc = win.document;
              if (doc) {
                Object.defineProperty(doc, 'hidden', { get: function() { return false; }, configurable: true });
                Object.defineProperty(doc, 'visibilityState', { get: function() { return 'visible'; }, configurable: true });
                Object.defineProperty(doc, 'webkitHidden', { get: function() { return false; }, configurable: true });
                Object.defineProperty(doc, 'webkitVisibilityState', { get: function() { return 'visible'; }, configurable: true });
                doc.hasFocus = function() { return true; };
              }
              var blockedDoc = { visibilitychange: 1, webkitvisibilitychange: 1, freeze: 1 };
              var blockedWin = { blur: 1, pagehide: 1, freeze: 1 };
              if (win.Document && win.Document.prototype && !win.Document.prototype.__bhAddPatched) {
                win.Document.prototype.__bhAddPatched = true;
                var origDAdd = win.Document.prototype.addEventListener;
                win.Document.prototype.addEventListener = function(type, listener, options) {
                  if (blockedDoc[type]) return;
                  return origDAdd.call(this, type, listener, options);
                };
              }
              if (win.Window && win.Window.prototype && !win.Window.prototype.__bhAddPatched) {
                win.Window.prototype.__bhAddPatched = true;
                var origWAdd = win.Window.prototype.addEventListener;
                win.Window.prototype.addEventListener = function(type, listener, options) {
                  if (blockedWin[type]) return;
                  return origWAdd.call(this, type, listener, options);
                };
              }
            } catch (_) {}
          };

          // Track AudioContexts & media elements so background / screen-off accounts suspend DSP wakeups
          var audioContexts = [];
          var isMuted = false;
          try {
            if (window.top && window.top !== window && typeof window.top.__bhMuted === 'boolean') {
              isMuted = window.top.__bhMuted;
            }
          } catch (_) {}
          window.__bhMuted = isMuted;

          var wrapAudioCtxOn = function(win, name) {
            try {
              var Orig = win && win[name];
              if (typeof Orig !== 'function' || Orig.__bhWrapped) return;
              var Wrapped = function(opts) {
                var ctx = opts !== undefined ? new Orig(opts) : new Orig();
                if (audioContexts.length > 16) {
                  audioContexts = audioContexts.filter(function(c) { return c && c.state !== 'closed'; });
                }
                audioContexts.push(ctx);
                if (window.__bhMuted && ctx && typeof ctx.suspend === 'function') {
                  try { ctx.suspend(); } catch (_) {}
                }
                return ctx;
              };
              Wrapped.prototype = Orig.prototype;
              Wrapped.__bhWrapped = true;
              try { Object.setPrototypeOf(Wrapped, Orig); } catch (_) {}
              win[name] = Wrapped;
            } catch (_) {}
          };
          wrapAudioCtxOn(window, 'AudioContext');
          wrapAudioCtxOn(window, 'webkitAudioContext');

          var isPaladinxHost = false;
          try {
            isPaladinxHost = (
              window !== window.top &&
              (location.pathname.indexOf('/web') === 0 ||
                location.href.indexOf('paladinx') !== -1 ||
                location.href.indexOf('lyraBaseUrl') !== -1)
            );
          } catch (_) {}

          // Full runtime bridge ONLY for same-origin about:blank iframes inside the paladinx host,
          // where WebViewCompat.addDocumentStartJavaScript does not auto-run.
          // Never run this on normal game iframes (#game-iframe), which already receive GamePreloadScript natively.
          var bridgeSameOriginChildWindow = function(cw) {
            if (!isPaladinxHost || !cw || cw === window) return;
            var cwHref = '';
            try {
              cwHref = String(cw.location.href || '');
            } catch (_) {
              return;
            }
            if (cwHref !== '' && cwHref !== 'about:blank' && cwHref !== (location.origin + '/')) return;
            applyDprGetter(cw);
            // 游戏通过浏览器视口初始化画布；桌面 UA 下 innerWidth 和 screen 会大于实际移动 WebView 视口。
            try {
              var gameScreen = cw.screen;
              var nativeScreenWidth = Number(gameScreen.width) || 0;
              var nativeScreenHeight = Number(gameScreen.height) || 0;
              var viewportDimension = function(property, targetProperty, fallbackDimension) {
                var root = cw.document && cw.document.documentElement;
                var rootSize = root && root[property];
                var targetSize = Number(window[targetProperty]) || 0;
                return Math.round(rootSize || targetSize || fallbackDimension);
              };
              var screenViewportWidth = function() {
                return viewportDimension('clientWidth', '__bhTargetVw', nativeScreenWidth);
              };
              var screenViewportHeight = function() {
                return viewportDimension('clientHeight', '__bhTargetVh', nativeScreenHeight);
              };
              Object.defineProperty(gameScreen, 'width', {
                configurable: true,
                enumerable: true,
                get: screenViewportWidth
              });
              Object.defineProperty(gameScreen, 'height', {
                configurable: true,
                enumerable: true,
                get: screenViewportHeight
              });
              if (Object.getOwnPropertyDescriptor(cw, 'innerWidth').configurable) {
                Object.defineProperty(cw, 'innerWidth', {
                  configurable: true,
                  get: function() { return screenViewportWidth(); }
                });
              }
              if (Object.getOwnPropertyDescriptor(cw, 'innerHeight').configurable) {
                Object.defineProperty(cw, 'innerHeight', {
                  configurable: true,
                  get: function() { return screenViewportHeight(); }
                });
              }
            } catch (_) {}
            cw.__bhSkipGpu = window.__bhSkipGpu;
            patchWebGlContext(cw);
            wrapAudioCtxOn(cw, 'AudioContext');
            wrapAudioCtxOn(cw, 'webkitAudioContext');

            // Share our own throttled requestAnimationFrame (__bhWrappedRaf) — NEVER window.requestAnimationFrame,
            // because paladinx's runtime.bundle.js overwrites f0's window.requestAnimationFrame with a pauseable
            // stub (IB ? a.set : c) that gets stuck paused and freezes the canvas render loop!
            try {
              if (window.__bhWrappedRaf && cw.requestAnimationFrame !== window.__bhWrappedRaf) {
                cw.requestAnimationFrame = window.__bhWrappedRaf;
                cw.cancelAnimationFrame = window.__bhWrappedCaf;
                cw.webkitRequestAnimationFrame = window.__bhWrappedRaf;
                cw.webkitCancelAnimationFrame = window.__bhWrappedCaf;
              }
            } catch (_) {}

            // Bridge SAB / Atomics / Worker / OPFS polyfills if missing in about:blank
            try {
              if (typeof cw.SharedArrayBuffer === 'undefined' && window.SharedArrayBuffer) {
                cw.SharedArrayBuffer = window.SharedArrayBuffer;
                cw.Atomics = window.Atomics;
              }
              if (window.Worker && window.Worker.__bhWrapped && cw.Worker && !cw.Worker.__bhWrapped) {
                cw.Worker = window.Worker;
              }
              if (cw.FileSystemFileHandle && !cw.FileSystemFileHandle.prototype.createWritable &&
                  window.FileSystemFileHandle && window.FileSystemFileHandle.prototype.createWritable) {
                cw.FileSystemFileHandle.prototype.createWritable = window.FileSystemFileHandle.prototype.createWritable;
              }
            } catch (_) {}

            // Re-bridge BEFORE any script inside document.write() executes!
            // Calling origWrite on an un-opened about:blank implicitly resets Window/Document in C++ and executes
            // inline <script> tags BEFORE origWrite returns — so we must open & bridge FIRST.
            try {
              if (cw.Document && cw.Document.prototype && !cw.Document.prototype.__bhOpenPatched) {
                cw.Document.prototype.__bhOpenPatched = true;
                var origOpen = cw.Document.prototype.open;
                var origWrite = cw.Document.prototype.write;
                var origWriteln = cw.Document.prototype.writeln;
                var origClose = cw.Document.prototype.close;
                cw.Document.prototype.open = function() {
                  var docRes = origOpen.apply(this, arguments);
                  this.__bhIsOpen = true;
                  try { bridgeSameOriginChildWindow(cw); } catch (_) {}
                  return docRes;
                };
                cw.Document.prototype.write = function() {
                  if (!this.__bhIsOpen) {
                    origOpen.call(this);
                    this.__bhIsOpen = true;
                    try { bridgeSameOriginChildWindow(cw); } catch (_) {}
                  }
                  var docRes = origWrite.apply(this, arguments);
                  try { bridgeSameOriginChildWindow(cw); } catch (_) {}
                  return docRes;
                };
                cw.Document.prototype.writeln = function() {
                  if (!this.__bhIsOpen) {
                    origOpen.call(this);
                    this.__bhIsOpen = true;
                    try { bridgeSameOriginChildWindow(cw); } catch (_) {}
                  }
                  var docRes = origWriteln.apply(this, arguments);
                  try { bridgeSameOriginChildWindow(cw); } catch (_) {}
                  return docRes;
                };
                if (typeof origClose === 'function') {
                  cw.Document.prototype.close = function() {
                    this.__bhIsOpen = false;
                    var closeRes = origClose.apply(this, arguments);
                    try { bridgeSameOriginChildWindow(cw); } catch (_) {}
                    return closeRes;
                  };
                }
              }
            } catch (_) {}

            // Remap touch/pointer/mouse coordinates in paladinx about:blank when canvas backing size (e.g. 788x1400)
            // differs from its CSS box (e.g. 411x811) without CSS transform scaling.
            try {
              if (cw.EventTarget && cw.EventTarget.prototype && !cw.EventTarget.prototype.__bhTouchScaled) {
                cw.EventTarget.prototype.__bhTouchScaled = true;
                var scaleEvents = {
                  touchstart: 1, touchmove: 1, touchend: 1, touchcancel: 1,
                  pointerdown: 1, pointermove: 1, pointerup: 1, pointercancel: 1,
                  mousedown: 1, mousemove: 1, mouseup: 1, click: 1
                };
                var cachedCanvas = null;
                var cachedScale = null;
                var cachedScaleAt = 0;
                var invalidateCanvasScale = function() { cachedScaleAt = 0; };
                try { cw.addEventListener('resize', invalidateCanvasScale); } catch (_) {}
                try { cw.addEventListener('__bhAspectSynced', invalidateCanvasScale); } catch (_) {}
                var getCanvasScale = function() {
                  try {
                    var now = Date.now();
                    if (cachedCanvas && cachedCanvas.isConnected && now - cachedScaleAt < 400) {
                      return cachedScale;
                    }
                    var c = (cachedCanvas && cachedCanvas.isConnected)
                      ? cachedCanvas
                      : (cw.document && cw.document.querySelector('canvas'));
                    cachedCanvas = c || null;
                    cachedScaleAt = now;
                    if (!c) { cachedScale = null; return null; }
                    var r = c.getBoundingClientRect();
                    if (!r || r.width <= 0 || r.height <= 0 || c.width <= 0 || c.height <= 0) {
                      cachedScale = null;
                      return null;
                    }
                    // Check if paladinx uses unscaled 1:1 logical coordinates (c.width / dpr vs r.width)
                    // Note: paladinx sets c.width = 788, c.height = 1400 with internal dpr = 1 while r is 411x811.
                    var sx = c.width / r.width;
                    var sy = c.height / r.height;
                    if (Math.abs(sx - 1) < 0.05 && Math.abs(sy - 1) < 0.05) {
                      cachedScale = null;
                      return null;
                    }
                    cachedScale = { sx: sx, sy: sy, left: r.left, top: r.top };
                    return cachedScale;
                  } catch (_) { return null; }
                };
                var wrapTouch = function(t, sc) {
                  if (!t || typeof t !== 'object') return t;
                  return new Proxy(t, {
                    get: function(target, prop) {
                      if (prop === 'clientX' || prop === 'pageX' || prop === 'screenX' || prop === 'x') return (target.clientX - sc.left) * sc.sx;
                      if (prop === 'clientY' || prop === 'pageY' || prop === 'screenY' || prop === 'y') return (target.clientY - sc.top) * sc.sy;
                      var v = Reflect.get(target, prop);
                      return typeof v === 'function' ? v.bind(target) : v;
                    }
                  });
                };
                var wrapTouchList = function(list, sc) {
                  if (!list) return list;
                  var arr = [];
                  for (var i = 0; i < list.length; i++) {
                    arr.push(wrapTouch(list[i], sc));
                  }
                  arr.item = function(idx) { return arr[idx] || null; };
                  return arr;
                };
                var wrapEvent = function(ev, sc) {
                  if (!ev || typeof ev !== 'object') return ev;
                  return new Proxy(ev, {
                    get: function(target, prop) {
                      if (prop === 'offsetX') return target.offsetX * sc.sx;
                      if (prop === 'offsetY') return target.offsetY * sc.sy;
                      if (prop === 'clientX' || prop === 'pageX' || prop === 'x') return (target[prop] - sc.left) * sc.sx;
                      if (prop === 'clientY' || prop === 'pageY' || prop === 'y') return (target[prop] - sc.top) * sc.sy;
                      if (prop === 'touches' || prop === 'changedTouches' || prop === 'targetTouches') {
                        return wrapTouchList(target[prop], sc);
                      }
                      var v = Reflect.get(target, prop);
                      return typeof v === 'function' ? v.bind(target) : v;
                    }
                  });
                };
                var origCwAdd = cw.EventTarget.prototype.addEventListener;
                var origCwRem = cw.EventTarget.prototype.removeEventListener;
                var cwMap = new WeakMap();
                cw.EventTarget.prototype.addEventListener = function(type, listener, opts) {
                  if (scaleEvents[type] && typeof listener === 'function') {
                    var byType = cwMap.get(listener);
                    if (!byType) {
                      byType = Object.create(null);
                      cwMap.set(listener, byType);
                    }
                    var wrapped = byType[type];
                    if (!wrapped) {
                      wrapped = function(ev) {
                        var sc = getCanvasScale();
                        return listener.call(this, sc ? wrapEvent(ev, sc) : ev);
                      };
                      byType[type] = wrapped;
                    }
                    return origCwAdd.call(this, type, wrapped, opts);
                  }
                  return origCwAdd.call(this, type, listener, opts);
                };
                cw.EventTarget.prototype.removeEventListener = function(type, listener, opts) {
                  if (scaleEvents[type]) {
                    var byType = cwMap.get(listener);
                    if (byType && byType[type]) {
                      var w = byType[type];
                      delete byType[type];
                      return origCwRem.call(this, type, w, opts);
                    }
                  }
                  return origCwRem.call(this, type, listener, opts);
                };
              }
            } catch (_) {}

            // Run visibility/addEventListener filter AFTER EventTarget touch-scaling wrap so Document/Window listeners chain through it
            patchVisibilityOn(cw);

            // Ensure about:blank child document never applies CSS zoom/transform/oversized body that shifts touch coords,
            // and fit fixed-ratio canvases (e.g. 9:16 paladinx) fully inside the viewport without cropping or stretching.
            try {
              var cdoc = cw.document;
              if (cdoc && !cdoc.getElementById('__bh_child_fit')) {
                var chost = cdoc.head || cdoc.documentElement;
                if (chost) {
                  var cst = cdoc.createElement('style');
                  cst.id = '__bh_child_fit';
                  cst.textContent = 'html, body { margin: 0 !important; padding: 0 !important; width: 100% !important; height: 100% !important; overflow: hidden !important; background: #000 !important; zoom: 1 !important; transform: none !important; touch-action: none !important; user-select: none !important; -webkit-user-select: none !important; -webkit-touch-callout: none !important; } canvas { touch-action: none !important; }';
                  chost.appendChild(cst);
                }
              }
              if (!cw.__bhAspectPatched) {
                cw.__bhAspectPatched = true;
                var applyingAspect = false;
                var observedCanvas = null;
                var aspectCanvasObs = null;
                var syncCanvasAspect = function() {
                  if (applyingAspect) return;
                  try {
                    var doc = cw.document;
                    if (!doc) return;
                    var c = doc.querySelector('canvas');
                    if (!c || c.width <= 0 || c.height <= 0) return;
                    if (c !== observedCanvas && typeof MutationObserver !== 'undefined') {
                      if (aspectCanvasObs) {
                        try { aspectCanvasObs.disconnect(); } catch (_) {}
                      }
                      observedCanvas = c;
                      aspectCanvasObs = new MutationObserver(function() {
                        if (!applyingAspect) syncCanvasAspect();
                      });
                      // 只监听游戏修改的画布缓冲区尺寸，避免适配器写入 style 后再次触发自身。
                      aspectCanvasObs.observe(c, { attributes: true, attributeFilter: ['width', 'height'] });
                    }
                    // Desktop UA 下 innerWidth 可能是布局虚拟宽度（如 788px），实际可见区域以根节点尺寸为准。
                    var vw = (doc.documentElement && doc.documentElement.clientWidth) || cw.innerWidth || 0;
                    var vh = (doc.documentElement && doc.documentElement.clientHeight) || cw.innerHeight || 0;
                    if (vw <= 0 || vh <= 0) return;
                    var canvasRatio = c.width / c.height;
                    var viewRatio = vw / vh;
                    var ratioDiff = Math.abs(canvasRatio - viewRatio) / canvasRatio;
                    applyingAspect = true;
                    try {
                      if (ratioDiff <= 0.02) {
                        if (c.__bhAspectFitted) {
                          c.style.removeProperty('position');
                          c.style.removeProperty('left');
                          c.style.removeProperty('top');
                          c.style.setProperty('width', '100%', 'important');
                          c.style.setProperty('height', '100%', 'important');
                          c.__bhAspectFitted = false;
                        }
                      } else {
                        var targetW, targetH;
                        if (viewRatio < canvasRatio) {
                          targetW = vw;
                          targetH = vw / canvasRatio;
                        } else {
                          targetH = vh;
                          targetW = vh * canvasRatio;
                        }
                        var left = (vw - targetW) / 2;
                        var top = (vh - targetH) / 2;
                        var leftPx = left.toFixed(2) + 'px';
                        var topPx = top.toFixed(2) + 'px';
                        var widthPx = targetW.toFixed(2) + 'px';
                        var heightPx = targetH.toFixed(2) + 'px';
                        var inlinePxMatches = function(value, target) {
                          var normalized = String(value || '').trim();
                          if (normalized.slice(-2) !== 'px') return false;
                          var actual = parseFloat(normalized);
                          return isFinite(actual) && Math.abs(actual - target) < 0.5;
                        };
                        if (
                          c.style.position !== 'fixed' ||
                          !inlinePxMatches(c.style.left, left) ||
                          !inlinePxMatches(c.style.top, top) ||
                          !inlinePxMatches(c.style.width, targetW) ||
                          !inlinePxMatches(c.style.height, targetH)
                        ) {
                          c.style.setProperty('position', 'fixed', 'important');
                          c.style.setProperty('left', leftPx, 'important');
                          c.style.setProperty('top', topPx, 'important');
                          c.style.setProperty('width', widthPx, 'important');
                          c.style.setProperty('height', heightPx, 'important');
                          c.style.setProperty('max-width', 'none', 'important');
                          c.style.setProperty('max-height', 'none', 'important');
                          c.style.setProperty('margin', '0', 'important');
                          c.style.setProperty('transform', 'none', 'important');
                        }
                        c.__bhAspectFitted = true;
                      }
                    } finally {
                      applyingAspect = false;
                    }
                    try { cw.dispatchEvent(new Event('__bhAspectSynced')); } catch (_) {}
                  } catch (_) {
                    applyingAspect = false;
                  }
                };
                cw.__bhSyncCanvasAspect = syncCanvasAspect;
                try { cw.addEventListener('resize', syncCanvasAspect); } catch (_) {}
                try { window.addEventListener('resize', syncCanvasAspect); } catch (_) {}
                cw.__bhAttachAspectObservers = function() {
                  try {
                    var curDoc = cw.document;
                    var curEl = curDoc && curDoc.documentElement;
                    if (!curEl || cw.__bhObservedDocEl === curEl) return;
                    if (cw.__bhDomAspectObs) {
                      try { cw.__bhDomAspectObs.disconnect(); } catch (_) {}
                    }
                    if (cw.__bhResizeAspectObs) {
                      try { cw.__bhResizeAspectObs.disconnect(); } catch (_) {}
                    }
                    cw.__bhObservedDocEl = curEl;
                    if (typeof MutationObserver !== 'undefined') {
                      var domObs = new MutationObserver(function() {
                        if (!observedCanvas || !observedCanvas.isConnected) {
                          syncCanvasAspect();
                        }
                      });
                      domObs.observe(curEl, { childList: true, subtree: true });
                      cw.__bhDomAspectObs = domObs;
                    }
                  } catch (_) {}
                };
                cw.__bhAttachAspectObservers();
                syncCanvasAspect();
                setTimeout(syncCanvasAspect, 300);
                setTimeout(syncCanvasAspect, 1200);
              } else {
                if (typeof cw.__bhAttachAspectObservers === 'function') {
                  cw.__bhAttachAspectObservers();
                }
                if (typeof cw.__bhSyncCanvasAspect === 'function') {
                  cw.__bhSyncCanvasAspect();
                }
              }
            } catch (_) {}
          };
          window.__bhBridgeChildWin = bridgeSameOriginChildWindow;

          var inspectInsertedNode = function(node) {
            if (!isPaladinxHost || !node || node.nodeType !== 1) return;
            try {
              if (node.tagName === 'IFRAME') {
                if (node.contentWindow) bridgeSameOriginChildWindow(node.contentWindow);
                if (!node.__bhLoadHooked) {
                  node.__bhLoadHooked = true;
                  node.addEventListener('load', function() {
                    try { if (node.contentWindow) bridgeSameOriginChildWindow(node.contentWindow); } catch (_) {}
                  });
                }
                return;
              }
              if (typeof node.querySelectorAll === 'function') {
                var list = node.querySelectorAll('iframe');
                for (var i = 0; i < list.length; i++) {
                  inspectInsertedNode(list[i]);
                }
              }
            } catch (_) {}
          };

          var patchChildIframes = function() {
            if (!isPaladinxHost) return;
            try {
              var frames = document.querySelectorAll('iframe');
              for (var i = 0; i < frames.length; i++) {
                inspectInsertedNode(frames[i]);
              }
            } catch (_) {}
          };
          window.__bhPatchChildIframes = patchChildIframes;

          if (isPaladinxHost) {
            try {
              var origAppend = Node.prototype.appendChild;
              Node.prototype.appendChild = function(node) {
                var res = origAppend.call(this, node);
                inspectInsertedNode(node);
                return res;
              };
              var origInsertBefore = Node.prototype.insertBefore;
              Node.prototype.insertBefore = function(node, ref) {
                var res = origInsertBefore.call(this, node, ref);
                inspectInsertedNode(node);
                return res;
              };
              var origReplaceChild = Node.prototype.replaceChild;
              Node.prototype.replaceChild = function(node, old) {
                var res = origReplaceChild.call(this, node, old);
                inspectInsertedNode(node);
                return res;
              };
              if (typeof Element !== 'undefined' && Element.prototype.append) {
                var origElAppend = Element.prototype.append;
                Element.prototype.append = function() {
                  var res = origElAppend.apply(this, arguments);
                  for (var i = 0; i < arguments.length; i++) inspectInsertedNode(arguments[i]);
                  return res;
                };
              }
            } catch (_) {}
          }

          window.__bhSetRenderScale = function(scale) {
            var next = Number(scale) > 0 ? Number(scale) : 0;
            var changed = (window.__bhRenderScale !== next);
            window.__bhRenderScale = next;
            patchChildIframes();
            try {
              var frames = document.querySelectorAll('iframe');
              for (var i = 0; i < frames.length; i++) {
                var cw = frames[i].contentWindow;
                if (!cw) continue;
                try {
                  if (typeof cw.__bhSetRenderScale === 'function') {
                    cw.__bhSetRenderScale(next);
                    continue;
                  }
                } catch (_) {}
                try { cw.postMessage({ __bhRenderScale: next }, '*'); } catch (_) {}
              }
            } catch (_) {}
            if (changed) {
              try { window.dispatchEvent(new Event('resize')); } catch (_) {}
            }
          };

          var syncMediaMute = function(muted) {
            var aliveContexts = [];
            for (var i = 0; i < audioContexts.length; i++) {
              var ctx = audioContexts[i];
              if (!ctx || ctx.state === 'closed') continue;
              aliveContexts.push(ctx);
              try {
                if (muted && ctx.state === 'running') ctx.suspend();
                else if (!muted && ctx.state === 'suspended') ctx.resume();
              } catch (_) {}
            }
            audioContexts = aliveContexts;
            var muteDocMedia = function(doc) {
              if (!doc) return;
              try {
                var els = doc.querySelectorAll('audio, video');
                for (var j = 0; j < els.length; j++) {
                  els[j].muted = !!muted;
                }
              } catch (_) {}
            };
            muteDocMedia(document);
            try {
              var frames = document.querySelectorAll('iframe');
              for (var f = 0; f < frames.length; f++) {
                try { muteDocMedia(frames[f].contentDocument); } catch (_) {}
              }
            } catch (_) {}
          };

          window.__bhSetSkipGpu = function(skip) {
            var flag = !!skip;
            window.__bhSkipGpu = flag;
            skipGpu = flag;
            if (!flag) {
              // Ensure immediate full draw on foreground resume
              window.__bhKeepDrawAt = 0;
              window.__bhKeepDrawUntil = Date.now() + 100;
            }
            patchChildIframes();
            try {
              var frames = document.querySelectorAll('iframe');
              for (var i = 0; i < frames.length; i++) {
                var cw = frames[i].contentWindow;
                if (!cw) continue;
                try {
                  cw.__bhSkipGpu = flag;
                  if (typeof cw.__bhSetSkipGpu === 'function') {
                    cw.__bhSetSkipGpu(flag);
                    continue;
                  }
                } catch (_) {}
                try { cw.postMessage({ __bhSkipGpu: flag }, '*'); } catch (_) {}
              }
            } catch (_) {}
          };

          window.__bhSetMuted = function(muted) {
            var flag = !!muted;
            window.__bhMuted = flag;
            isMuted = flag;
            patchChildIframes();
            syncMediaMute(flag);
            try {
              var frames = document.querySelectorAll('iframe');
              for (var i = 0; i < frames.length; i++) {
                var cw = frames[i].contentWindow;
                if (!cw) continue;
                try {
                  if (typeof cw.__bhSetMuted === 'function') {
                    cw.__bhSetMuted(flag);
                    continue;
                  }
                } catch (_) {}
                try { cw.postMessage({ __bhMuted: flag }, '*'); } catch (_) {}
              }
            } catch (_) {}
          };
        } catch (_) {}

        var __BH_PRELUDE_SRC = $escapedPrelude;

        // Execute SAB + Atomics + Wasm OOM core prelude in Main Thread
        $corePrelude

        // Intercept Worker constructor so every Worker gets the same SAB/Atomics/Wasm prelude
        // and exchanges FakeSharedArrayBuffer via lightweight { __gbSab, byteLength } markers.
        try {
          if (typeof Worker !== 'undefined' && !Worker.__bhWrapped && window.__bhSabActive) {
            var OrigWorker = Worker;
            window.__bhOrigWorker = OrigWorker;
            var encodeMsg = window.__bhEncodeSab;
            var decodeMsg = window.__bhDecodeSab;

            function PatchedWorker(scriptURL, options) {
              var resolvedUrl = '';
              try {
                resolvedUrl = new URL(String(scriptURL), location.href).href;
              } catch (_) {
                resolvedUrl = String(scriptURL);
              }
              var isModule = !!(options && options.type === 'module');
              var loaderLine = isModule
                ? ('import(' + JSON.stringify(resolvedUrl) + ').catch(function(e){ console.error("[BigHeroWorker] import failed:", e); });')
                : ('importScripts(' + JSON.stringify(resolvedUrl) + ');');
              var wrappedSrc = __BH_PRELUDE_SRC + '\n' + loaderLine;
              var blob = new Blob([wrappedSrc], { type: 'application/javascript' });
              var blobUrl = URL.createObjectURL(blob);
              var w = options ? new OrigWorker(blobUrl, options) : new OrigWorker(blobUrl);
              setTimeout(function() { try { URL.revokeObjectURL(blobUrl); } catch (_) {} }, 5000);

              var origPost = w.postMessage.bind(w);
              w.postMessage = function(msg, transfer) {
                var cleanTransfer = transfer;
                if (Array.isArray(transfer)) {
                  cleanTransfer = transfer.filter(function(item) { return !(item && item.__gbSab); });
                }
                var encoded = encodeMsg(msg);
                return cleanTransfer ? origPost(encoded, cleanTransfer) : origPost(encoded);
              };

              var userOnMessage = null;
              Object.defineProperty(w, 'onmessage', {
                configurable: true,
                get: function() { return userOnMessage; },
                set: function(fn) {
                  userOnMessage = fn;
                }
              });
              // Use addEventListener wrapper for both onmessage and addEventListener('message')
              var listenerMap = new WeakMap();
              var origAdd = w.addEventListener.bind(w);
              var origRem = w.removeEventListener.bind(w);
              var wrapEvent = function(ev) {
                try {
                  var decoded = decodeMsg(ev.data);
                  if (decoded !== ev.data) {
                    return new MessageEvent('message', {
                      data: decoded,
                      origin: ev.origin,
                      lastEventId: ev.lastEventId,
                      source: ev.source,
                      ports: ev.ports
                    });
                  }
                } catch (_) {}
                return ev;
              };
              origAdd('message', function(ev) {
                if (typeof userOnMessage === 'function') {
                  userOnMessage.call(w, wrapEvent(ev));
                }
              });
              w.addEventListener = function(type, listener, opts) {
                if (type === 'message' && typeof listener === 'function') {
                  var wrapped = function(ev) { return listener.call(w, wrapEvent(ev)); };
                  listenerMap.set(listener, wrapped);
                  return origAdd(type, wrapped, opts);
                }
                return origAdd(type, listener, opts);
              };
              w.removeEventListener = function(type, listener, opts) {
                if (type === 'message' && listenerMap.has(listener)) {
                  var wrapped = listenerMap.get(listener);
                  listenerMap.delete(listener);
                  return origRem(type, wrapped, opts);
                }
                return origRem(type, listener, opts);
              };
              return w;
            }
            PatchedWorker.prototype = OrigWorker.prototype;
            PatchedWorker.__bhWrapped = true;
            window.Worker = PatchedWorker;
            console.log('[BigHero] Worker interceptor installed');
          }
        } catch (e) {
          console.warn('[BigHero] Worker wrap error:', e);
        }

        // OPFS createWritable() polyfill for Android Chromium WebView
        try {
          if (typeof FileSystemFileHandle !== 'undefined' && !FileSystemFileHandle.prototype.createWritable) {
            var workerCode = [
              'self.onmessage = async function(e) {',
              '  var id = e.data.id, handle = e.data.handle, buf = e.data.buf;',
              '  try {',
              '    var ah = await handle.createSyncAccessHandle();',
              '    try {',
              '      ah.truncate(0);',
              '      if (buf && buf.byteLength > 0) ah.write(new Uint8Array(buf), { at: 0 });',
              '      ah.flush();',
              '    } finally {',
              '      ah.close();',
              '    }',
              '    self.postMessage({ id: id, ok: true });',
              '  } catch (err) {',
              '    self.postMessage({ id: id, ok: false, err: String(err) });',
              '  }',
              '};'
            ].join('\n');
            var opfsWorker = null;
            var opfsSeq = 0;
            var opfsPending = new Map();
            var ensureOpfsWorker = function() {
              if (opfsWorker) return opfsWorker;
              var blob = new Blob([workerCode], { type: 'application/javascript' });
              var opfsBlobUrl = URL.createObjectURL(blob);
              var W = window.__bhOrigWorker || Worker;
              opfsWorker = new W(opfsBlobUrl);
              setTimeout(function() { try { URL.revokeObjectURL(opfsBlobUrl); } catch (_) {} }, 5000);
              opfsWorker.onmessage = function(e) {
                var cb = opfsPending.get(e.data.id);
                if (!cb) return;
                opfsPending.delete(e.data.id);
                if (e.data.ok) cb.resolve(); else cb.reject(new Error(e.data.err || 'OPFS write failed'));
              };
              return opfsWorker;
            };
            var toUint8 = async function(data) {
              if (data == null) return new Uint8Array(0);
              if (data instanceof Uint8Array) return data;
              if (ArrayBuffer.isView(data)) return new Uint8Array(data.buffer, data.byteOffset, data.byteLength);
              if (data instanceof ArrayBuffer) return new Uint8Array(data);
              if (typeof Blob !== 'undefined' && data instanceof Blob) return new Uint8Array(await data.arrayBuffer());
              if (typeof data === 'string') return new TextEncoder().encode(data);
              return new Uint8Array(0);
            };
            FileSystemFileHandle.prototype.createWritable = async function(options) {
              var handle = this;
              var keep = !!(options && options.keepExistingData);
              var buf = new Uint8Array(0);
              if (keep) {
                try {
                  var existing = await handle.getFile();
                  buf = new Uint8Array(await existing.arrayBuffer());
                } catch (_) {}
              }
              var pos = 0;
              var ensureCap = function(len) {
                if (len <= buf.length) return;
                var next = new Uint8Array(len);
                next.set(buf, 0);
                buf = next;
              };
              return {
                write: async function(chunk) {
                  if (chunk && typeof chunk === 'object' && typeof chunk.type === 'string') {
                    if (chunk.type === 'seek') { pos = Math.max(0, Number(chunk.position) || 0); return; }
                    if (chunk.type === 'truncate') {
                      var sz = Math.max(0, Number(chunk.size) || 0);
                      var trimmed = new Uint8Array(sz);
                      trimmed.set(buf.subarray(0, Math.min(sz, buf.length)), 0);
                      buf = trimmed;
                      if (pos > sz) pos = sz;
                      return;
                    }
                    if (chunk.type === 'write') {
                      if (typeof chunk.position === 'number') pos = Math.max(0, chunk.position);
                      chunk = chunk.data;
                    }
                  }
                  var bytes = await toUint8(chunk);
                  ensureCap(pos + bytes.length);
                  buf.set(bytes, pos);
                  pos += bytes.length;
                },
                seek: async function(position) { pos = Math.max(0, Number(position) || 0); },
                truncate: async function(size) {
                  var sz = Math.max(0, Number(size) || 0);
                  var trimmed = new Uint8Array(sz);
                  trimmed.set(buf.subarray(0, Math.min(sz, buf.length)), 0);
                  buf = trimmed;
                  if (pos > sz) pos = sz;
                },
                abort: async function() {},
                close: async function() {
                  var w = ensureOpfsWorker();
                  var id = ++opfsSeq;
                  var copy = buf.slice().buffer;
                  await new Promise(function(resolve, reject) {
                    opfsPending.set(id, { resolve: resolve, reject: reject });
                    w.postMessage({ id: id, handle: handle, buf: copy }, [copy]);
                  });
                }
              };
            };
          }
        } catch (e) {}

        // Background keep-alive visibility spoofing + off-screen rAF Worker heartbeat
        try {
          var origWinAdd = Window.prototype.addEventListener;
          patchVisibilityOn(window);

          // Dynamic rAF throttler (background FPS saving) + off-screen Worker heartbeat
          var ownOrigRaf = window.requestAnimationFrame ? window.requestAnimationFrame.bind(window) : null;
          var ownOrigCaf = window.cancelAnimationFrame ? window.cancelAnimationFrame.bind(window) : null;
          if (ownOrigRaf && !window.__bhNativeRaf) {
            window.__bhNativeRaf = ownOrigRaf;
            window.__bhNativeCaf = ownOrigCaf;
          }
          // In Android WebView, Chromium can stall native rAF on sandboxed paladinx /web iframes while
          // window.top's VSync rAF keeps ticking at 60fps. Use window.top.__bhNativeRaf for paladinx!
          var origRaf = ownOrigRaf;
          var origCaf = ownOrigCaf;
          try {
            if (isPaladinxHost && window.top && window.top !== window && typeof window.top.__bhNativeRaf === 'function') {
              origRaf = window.top.__bhNativeRaf;
              origCaf = window.top.__bhNativeCaf;
            }
          } catch (_) {}
          if (origRaf && !window.__bhRafKeepAlive) {
            window.__bhRafKeepAlive = true;
            var bgFps = 0;
            try {
              if (window.top && window.top !== window && typeof window.top.__bhBgFps === 'number') {
                bgFps = window.top.__bhBgFps > 0 ? window.top.__bhBgFps : 0;
              }
            } catch (_) {}
            window.__bhBgFps = bgFps;

            var rafPending = new Map();
            var bgQueue = new Map();
            var bgTimer = null;
            var lastBgTick = 0;
            var rafSeq = 1;
            var lastNativeRafAt = Date.now();

            var getNow = function() {
              return (typeof performance !== 'undefined' && performance.now) ? performance.now() : Date.now();
            };

            var runBgBatch = function() {
              if (bgQueue.size === 0) return;
              lastBgTick = getNow();
              var entries = Array.from(bgQueue.entries());
              bgQueue.clear();
              var ts = getNow();
              for (var i = 0; i < entries.length; i++) {
                try { entries[i][1](ts); } catch (_) {}
              }
            };

            var scheduleBgTimer = function() {
              if (bgTimer !== null || bgQueue.size === 0 || bgFps <= 0) return;
              var interval = Math.max(16, Math.round(1000 / bgFps));
              var wait = Math.max(0, interval - (getNow() - lastBgTick));
              bgTimer = setTimeout(function() {
                bgTimer = null;
                runBgBatch();
                if (bgQueue.size > 0 && bgFps > 0) scheduleBgTimer();
              }, wait);
            };

            var flushBgToForeground = function() {
              if (bgTimer !== null) {
                clearTimeout(bgTimer);
                bgTimer = null;
              }
              if (bgQueue.size === 0) return;
              var entries = Array.from(bgQueue.entries());
              bgQueue.clear();
              for (var i = 0; i < entries.length; i++) {
                (function(id, fn) {
                  var nativeId = origRaf(function(ts) {
                    lastNativeRafAt = Date.now();
                    var cb = rafPending.get(id);
                    if (!cb) return;
                    rafPending.delete(id);
                    rafPending.delete('n_' + id);
                    cb(ts);
                  });
                  rafPending.set(id, fn);
                  rafPending.set('n_' + id, nativeId);
                })(entries[i][0], entries[i][1]);
              }
            };

            var propagateBgFps = function(fps) {
              if (typeof window.__bhPatchChildIframes === 'function') {
                window.__bhPatchChildIframes();
              }
              try {
                var frames = document.querySelectorAll('iframe');
                for (var i = 0; i < frames.length; i++) {
                  var cw = frames[i].contentWindow;
                  if (!cw) continue;
                  try {
                    if (typeof cw.__bhSetBgFps === 'function') {
                      cw.__bhSetBgFps(fps);
                      continue;
                    }
                  } catch (_) {}
                  try { cw.postMessage({ __bhBgFps: fps }, '*'); } catch (_) {}
                }
              } catch (_) {}
            };

            var tickWorker = null;
            var currentWorkerMs = 0;
            var syncTickWorker = function() {
              var desiredMs = (bgFps > 0 && bgQueue.size > 0)
                ? Math.max(16, Math.round(1000 / bgFps))
                : 0;
              if (desiredMs === currentWorkerMs) return;
              if (desiredMs > 0 && !tickWorker) {
                try {
                  var tickWorkerSrc = [
                    'var tid = 0;',
                    'self.onmessage = function(e) {',
                    '  var ms = Number(e.data) || 0;',
                    '  if (tid) { clearInterval(tid); tid = 0; }',
                    '  if (ms > 0) { tid = setInterval(function(){ postMessage(1); }, ms); }',
                    '};'
                  ].join('\n');
                  var W = window.__bhOrigWorker || Worker;
                  var tickBlobUrl = URL.createObjectURL(new Blob([tickWorkerSrc], { type: 'application/javascript' }));
                  tickWorker = new W(tickBlobUrl);
                  setTimeout(function() { try { URL.revokeObjectURL(tickBlobUrl); } catch (_) {} }, 5000);
                  tickWorker.onmessage = function() {
                    if (bgFps > 0 && bgQueue.size > 0) {
                      var interval = Math.max(16, Math.round(1000 / bgFps));
                      if (getNow() - lastBgTick >= interval - 12) {
                        if (bgTimer !== null) {
                          clearTimeout(bgTimer);
                          bgTimer = null;
                        }
                        runBgBatch();
                      }
                    }
                    syncTickWorker();
                  };
                } catch (_) {}
              }
              currentWorkerMs = desiredMs;
              if (tickWorker) {
                try { tickWorker.postMessage(desiredMs); } catch (_) {}
              }
            };

            window.__bhSetBgFps = function(fps) {
              var next = Number(fps) > 0 ? Number(fps) : 0;
              window.__bhBgFps = next;
              if (bgFps !== next) {
                bgFps = next;
                if (bgFps <= 0) {
                  syncTickWorker();
                  flushBgToForeground();
                } else {
                  if (rafPending.size > 0) {
                    var moved = [];
                    rafPending.forEach(function(val, key) {
                      if (typeof key === 'number' && typeof val === 'function') moved.push([key, val]);
                    });
                    for (var m = 0; m < moved.length; m++) {
                      var mid = moved[m][0];
                      var mfn = moved[m][1];
                      var mnid = rafPending.get('n_' + mid);
                      rafPending.delete(mid);
                      rafPending.delete('n_' + mid);
                      if (mnid !== undefined && origCaf) {
                        try { origCaf(mnid); } catch (_) {}
                      }
                      bgQueue.set(mid, mfn);
                    }
                  }
                  scheduleBgTimer();
                  syncTickWorker();
                }
              }
              propagateBgFps(next);
            };

            origWinAdd.call(window, 'message', function(ev) {
              if (!ev || !ev.data || typeof ev.data !== 'object') return;
              if (typeof ev.data.__bhBgFps === 'number' && typeof window.__bhSetBgFps === 'function') {
                window.__bhSetBgFps(ev.data.__bhBgFps);
              }
              if (typeof ev.data.__bhMuted === 'boolean' && typeof window.__bhSetMuted === 'function') {
                window.__bhSetMuted(ev.data.__bhMuted);
              }
              if (typeof ev.data.__bhRenderScale === 'number' && typeof window.__bhSetRenderScale === 'function') {
                window.__bhSetRenderScale(ev.data.__bhRenderScale);
              }
              if (typeof ev.data.__bhSkipGpu === 'boolean' && typeof window.__bhSetSkipGpu === 'function') {
                window.__bhSetSkipGpu(ev.data.__bhSkipGpu);
              }
              if (typeof ev.data.__bhViewportW === 'number' && typeof ev.data.__bhViewportH === 'number' &&
                  typeof window.__bhSetViewportSize === 'function') {
                window.__bhSetViewportSize(ev.data.__bhViewportW, ev.data.__bhViewportH);
              }
              if (ev.data.__bhChildStageVisible || ev.data.__bhChildReady) {
                var gameFrame = document.querySelector('iframe#game-iframe, iframe.__bh_game_iframe');
                if (!gameFrame || ev.source !== gameFrame.contentWindow) return;
              }
              if (ev.data.__bhChildStageVisible === true && typeof window.__bhReportStageVisible === 'function') {
                window.__bhReportStageVisible();
              }
              if (ev.data.__bhChildReady === true && typeof window.__bhReportReady === 'function') {
                window.__bhReportReady(ev.data.nativeSab);
              }
            });

            var wrappedRaf = function(cb) {
              if (typeof cb !== 'function') return origRaf(cb);
              var id = rafSeq++;
              if (bgFps > 0) {
                bgQueue.set(id, cb);
                scheduleBgTimer();
                syncTickWorker();
                return id;
              }
              var nativeId = origRaf(function(ts) {
                lastNativeRafAt = Date.now();
                var fn = rafPending.get(id);
                if (!fn) return;
                rafPending.delete(id);
                rafPending.delete('n_' + id);
                fn(ts);
              });
              rafPending.set(id, cb);
              rafPending.set('n_' + id, nativeId);
              return id;
            };
            var wrappedCaf = function(id) {
              bgQueue.delete(id);
              var nid = rafPending.get('n_' + id);
              rafPending.delete(id);
              rafPending.delete('n_' + id);
              if (nid !== undefined && origCaf) {
                try { origCaf(nid); } catch (_) {}
              }
            };
            window.__bhWrappedRaf = wrappedRaf;
            window.__bhWrappedCaf = wrappedCaf;
            window.requestAnimationFrame = wrappedRaf;
            window.cancelAnimationFrame = wrappedCaf;
            try {
              window.webkitRequestAnimationFrame = wrappedRaf;
              window.webkitCancelAnimationFrame = wrappedCaf;
            } catch (_) {}
            if (typeof window.__bhPatchChildIframes === 'function') {
              window.__bhPatchChildIframes();
            }
          }
        } catch (_) {}

        // Mobile layout adapter for wanyiwan.top (both top shell & inner /web paladinx host):
        // auto-fit the game iframe to 100vw x 100vh with transform reset so canvas matches viewport 1:1.
        // Note: use distinct variable names so we never shadow the outer `isPaladinxHost` closure!
        try {
          var fitIsTopShell = (window === window.top && isWanyiwanHost);
          var fitIsPaladinxHost = (window !== window.top && isWanyiwanHost && location.pathname.indexOf('/web') === 0);
          if (fitIsTopShell || fitIsPaladinxHost) {
            // 启动时同一批资源会逐级重复打开父目录。仅复用当前页面内成功读取的目录，文件照常读写。
            if (fitIsTopShell && window.FileSystemDirectoryHandle) {
              var dirs = FileSystemDirectoryHandle.prototype;
              var openDir = dirs.getDirectoryHandle;
              var removeEntry = dirs.removeEntry;
              var children = new WeakMap();
              var lookupDir = async function(name, options) {
                if (children && options && options.create) children.delete(this);
                if (!children || typeof name !== 'string' || (options && options.create)) {
                  return openDir.apply(this, arguments);
                }
                var byName = children.get(this);
                if (!byName) {
                  byName = new Map();
                  children.set(this, byName);
                }
                if (byName.has(name)) return byName.get(name);
                var handle = await openDir.apply(this, arguments);
                byName.set(name, handle);
                return handle;
              };
              var invalidateDirs = function() {
                if (children) children = new WeakMap();
                return removeEntry.apply(this, arguments);
              };
              dirs.getDirectoryHandle = lookupDir;
              dirs.removeEntry = invalidateDirs;
              var releaseDirs = function() {
                children = null;
                if (dirs.getDirectoryHandle === lookupDir) dirs.getDirectoryHandle = openDir;
                if (dirs.removeEntry === invalidateDirs) dirs.removeEntry = removeEntry;
              };
              setTimeout(releaseDirs, 90000);
            }
            // 只复用带版本标识的公开资源包。账号各自使用浏览器缓存，保留原响应和跨域头。
            if (fitIsTopShell && window.fetch && window.caches) {
              var originalFetch = window.fetch.bind(window);
              var packageUrl = /^https:\/\/mdn[.]alipayobjects[.]com\/gamecenteruprod_pkg\/afts\/file\/[A-Za-z0-9_-]{32}$/;
              var isFreshPackage = function(response) {
                if (!response || response.status !== 200 || response.redirected) return false;
                var headers = response.headers;
                var policy = headers.get('cache-control') || '';
                var maxAge = /(?:^|,)\s*max-age=(\d+)/i.exec(policy);
                var date = Date.parse(headers.get('date'));
                return maxAge && !/no-store|no-cache|private/i.test(policy) &&
                  headers.get('content-type') === 'application/octet-stream' &&
                  Number(headers.get('content-length')) > 0 &&
                  Date.now() < date + Number(maxAge[1]) * 1000;
              };
              var fetchPackage = async function(url, request) {
                var cache;
                try {
                  cache = await caches.open('bh-game-packages-v1');
                  var cached = await cache.match(url);
                  if (isFreshPackage(cached)) return cached;
                  if (cached) await cache.delete(url);
                } catch (err) {
                  console.warn('[BigHero] Package cache unavailable', err.name);
                }
                var response = await originalFetch(request);
                if (cache && isFreshPackage(response)) {
                  cache.put(url, response.clone()).then(async function() {
                    var keys = await cache.keys();
                    for (var i = 0; i < keys.length - 2; i++) await cache.delete(keys[i]);
                  }).catch(function(err) { console.warn('[BigHero] Package cache write failed', err.name); });
                }
                return response;
              };
              window.fetch = function(input, init) {
                var url = typeof input === 'string' ? input : input && input.url;
                if (packageUrl.test(url)) {
                  var rawMethod = (init && init.method) || (typeof input !== 'string' && input && input.method) || 'GET';
                  var hasBody = (init && init.body != null) || (typeof input !== 'string' && input && input.body != null);
                  if (String(rawMethod).toUpperCase() === 'GET' && !hasBody) {
                    var req = null;
                    try { req = new Request(input, init); } catch (_) {}
                    if (req) {
                      if (req.method === 'GET' && req.credentials !== 'include' && !req.headers.has('Range') &&
                          !req.headers.has('Authorization') && req.cache === 'default' && !req.signal.aborted) {
                        return fetchPackage(url, req);
                      }
                      return originalFetch(req);
                    }
                  }
                }
                return originalFetch.apply(null, arguments);
              };
            }
            var ensureNoZoomViewport = function() {
              try {
                var head = document.head || document.documentElement;
                if (!head) return;
                var vp = document.querySelector('meta[name="viewport"]');
                var content = 'width=device-width, initial-scale=1.0, maximum-scale=1.0, minimum-scale=1.0, user-scalable=no, viewport-fit=cover';
                if (!vp) {
                  vp = document.createElement('meta');
                  vp.name = 'viewport';
                  vp.content = content;
                  head.appendChild(vp);
                } else if (String(vp.content || '').indexOf('viewport-fit=cover') === -1 || String(vp.content || '').indexOf('user-scalable=no') === -1) {
                  vp.content = content;
                }
              } catch (_) {}
            };
            var applyViewportVars = function() {
              try {
                var root = document.documentElement;
                if (!root) return;
                var w = Number(window.__bhTargetVw) || 0;
                var h = Number(window.__bhTargetVh) || 0;
                if (w > 0 && h > 0) {
                  // 若当前处于横屏但传入的是竖屏物理尺寸，自动按方向对调。
                  var curW = window.innerWidth || 0;
                  var curH = window.innerHeight || 0;
                  if (curW > 0 && curH > 0 && ((curW > curH) !== (w > h))) {
                    var tmp = w; w = h; h = tmp;
                  }
                  root.style.setProperty('--bh-vw', Math.abs(curW - w) <= 1 ? '100vw' : w + 'px');
                  root.style.setProperty('--bh-vh', Math.abs(curH - h) <= 1 ? '100vh' : h + 'px');
                  root.classList.toggle('__bh_portrait', fitIsTopShell && h > w);
                } else {
                  root.classList.remove('__bh_portrait');
                  root.style.removeProperty('--bh-vw');
                  root.style.removeProperty('--bh-vh');
                }
              } catch (_) {}
            };
            window.__bhSetViewportSize = function(w, h) {
              var nextW = Number(w) > 0 ? Math.round(Number(w)) : 0;
              var nextH = Number(h) > 0 ? Math.round(Number(h)) : 0;
              var changed = (window.__bhTargetVw !== nextW || window.__bhTargetVh !== nextH);
              window.__bhTargetVw = nextW;
              window.__bhTargetVh = nextH;
              applyViewportVars();
              try {
                var frames = document.querySelectorAll('iframe');
                for (var i = 0; i < frames.length; i++) {
                  var fw = frames[i].contentWindow;
                  if (!fw) continue;
                  try { fw.postMessage({ __bhViewportW: nextW, __bhViewportH: nextH }, '*'); } catch (_) {}
                  try {
                    if (typeof fw.__bhSyncCanvasAspect === 'function') fw.__bhSyncCanvasAspect();
                    if (changed) fw.dispatchEvent(new Event('resize'));
                  } catch (_) {}
                }
              } catch (_) {}
              if (changed) {
                try { window.dispatchEvent(new Event('resize')); } catch (_) {}
              }
            };
            var ensureFitStyle = function() {
              ensureNoZoomViewport();
              applyViewportVars();
              if (document.getElementById('__bh_mobile_fit')) return;
              var host = document.head || document.documentElement;
              if (!host) return;
              var st = document.createElement('style');
              st.id = '__bh_mobile_fit';
              st.textContent = [
                'html, body { touch-action: manipulation !important; -webkit-text-size-adjust: 100% !important; }',
                'html.__bh_game_active, body.__bh_game_active { margin: 0 !important; padding: 0 !important; width: var(--bh-vw, 100vw) !important; height: var(--bh-vh, 100vh) !important; overflow: hidden !important; background: #000 !important; touch-action: none !important; user-select: none !important; -webkit-user-select: none !important; -webkit-touch-callout: none !important; }',
                '.__bh_fit_ancestor { position: static !important; transform: none !important; filter: none !important; backdrop-filter: none !important; perspective: none !important; contain: none !important; margin: 0 !important; padding: 0 !important; border: none !important; max-width: none !important; max-height: none !important; width: var(--bh-vw, 100vw) !important; height: var(--bh-vh, 100vh) !important; overflow: visible !important; }',
                'html:not(.__bh_login_open) iframe#game-iframe, iframe.__bh_game_iframe { position: fixed !important; top: 0 !important; left: 0 !important; right: 0 !important; bottom: 0 !important; width: var(--bh-vw, 100vw) !important; height: var(--bh-vh, 100vh) !important; max-width: var(--bh-vw, 100vw) !important; max-height: var(--bh-vh, 100vh) !important; min-width: var(--bh-vw, 100vw) !important; min-height: var(--bh-vh, 100vh) !important; margin: 0 !important; padding: 0 !important; transform: none !important; z-index: 2147483647 !important; border: none !important; background: #000 !important; touch-action: none !important; }',
                'html.__bh_login_open [class*="page-"] > [class*="imageContainer-"] { display: none !important; }',
                'html.__bh_login_open [class*="page-"] > [class*="container-"] { min-width: 0 !important; width: 100vw !important; max-width: 100vw !important; overflow-y: auto !important; }',
                'html.__bh_login_open [class*="page-"] [class*="contentTop-"] { height: auto !important; }',
                'html.__bh_login_open [class*="page-"] [class*="title-"] { margin-top: 72px !important; margin-bottom: 24px !important; font-size: 22px !important; padding: 0 16px !important; }'
              ].join('\n');
              host.appendChild(st);
            };
            var isLoginRoute = function() {
              try {
                var p = String(location.pathname || '').toLowerCase();
                return p === '/login' || p.indexOf('/login/') === 0 || p === '/autologin' || p.indexOf('/autologin/') === 0;
              } catch (_) {
                return false;
              }
            };
            var hasVisibleLoginOverlay = function() {
              if (isLoginRoute()) return true;
              try {
                var list = document.querySelectorAll('iframe');
                for (var i = 0; i < list.length; i++) {
                  var f = list[i];
                  var s = String(f.src || '').toLowerCase();
                  if (s.indexOf('alipay.com') !== -1 || s.indexOf('login') !== -1 || s.indexOf('oauth') !== -1 || s.indexOf('qrcode') !== -1) {
                    var r = f.getBoundingClientRect();
                    if (r && r.width > 40 && r.height > 40) return true;
                  }
                }
              } catch (_) {}
              return false;
            };
            var clearGameFit = function() {
              try {
                if (document.documentElement) document.documentElement.classList.remove('__bh_game_active');
                if (document.body) document.body.classList.remove('__bh_game_active');
                var activeFrames = document.querySelectorAll('iframe.__bh_game_iframe');
                for (var i = 0; i < activeFrames.length; i++) {
                  activeFrames[i].classList.remove('__bh_game_iframe');
                  activeFrames[i].__bhWatchingPaint = false;
                }
                var ancestors = document.querySelectorAll('.__bh_fit_ancestor');
                for (var j = 0; j < ancestors.length; j++) {
                  ancestors[j].classList.remove('__bh_fit_ancestor');
                }
              } catch (_) {}
            };
            var loginNotified = false;
            var notifyLoginOverlay = function() {
              if (loginNotified) return;
              loginNotified = true;
              try {
                if (window.__bhBridge && typeof window.__bhBridge.postMessage === 'function') {
                  window.__bhBridge.postMessage(JSON.stringify({ type: 'login' }));
                }
              } catch (_) {}
            };
            var findGameIframe = function() {
              if (fitIsTopShell) {
                if (hasVisibleLoginOverlay()) {
                  if (document.documentElement) document.documentElement.classList.add('__bh_login_open');
                  notifyLoginOverlay();
                  return null;
                }
                if (document.documentElement) document.documentElement.classList.remove('__bh_login_open');
                if (loginNotified) {
                  loginNotified = false;
                  stageSent = false;
                  readySent = false;
                  window.__bhPendingStageVisible = false;
                  fitDoneCount = 0;
                  if (gameBridge) gameBridge.postMessage(JSON.stringify({ type: 'loading' }));
                }
                var byId = document.getElementById('game-iframe');
                if (byId) {
                  var idSrc = String(byId.src || '').toLowerCase();
                  if (idSrc && idSrc.indexOf('alipay.com') === -1 && idSrc.indexOf('login') === -1) {
                    return byId;
                  }
                }
                var list = document.querySelectorAll('iframe');
                for (var i = 0; i < list.length; i++) {
                  var f = list[i];
                  var s = String(f.src || '');
                  if (s.indexOf('paladinx') !== -1 || s.indexOf('lyraBaseUrl') !== -1 || s.indexOf('wanyiwan.top/web') !== -1) {
                    return f;
                  }
                }
                return null;
              }
              var innerList = document.querySelectorAll('iframe');
              for (var j = 0; j < innerList.length; j++) {
                var sf = innerList[j];
                if (sf.id === 'paladinx') continue;
                var z = Number(sf.style && sf.style.zIndex);
                if (z < 0) continue;
                if (z === 5 || sf.classList.contains('__bh_game_iframe')) return sf;
                try {
                  if (sf.contentDocument && sf.contentDocument.querySelector('canvas')) return sf;
                } catch (_) {}
              }
              return null;
            };
            // /gameIframe 和 /web 都可能绕过绘制回调。启动时从嵌套页面找到游戏画布，避免页面入口差异卡住就绪状态。
            var findGameCanvas = function(rootDoc) {
              var visitedDocs = [];
              var findInDocument = function(doc, depth) {
                if (!doc || depth > 8 || visitedDocs.indexOf(doc) !== -1) return null;
                visitedDocs.push(doc);
                try {
                  var mainCanvas = doc.querySelector('#game-container canvas.main, canvas.main');
                  if (mainCanvas && mainCanvas.isConnected && mainCanvas.width > 0 && mainCanvas.height > 0) {
                    return mainCanvas;
                  }
                  var canvases = doc.querySelectorAll('canvas');
                  for (var i = 0; i < canvases.length; i++) {
                    var candidate = canvases[i];
                    if (candidate.isConnected && candidate.width >= 64 && candidate.height >= 64) return candidate;
                  }
                  var frames = doc.querySelectorAll('iframe');
                  for (var j = 0; j < frames.length; j++) {
                    try {
                      var nestedCanvas = findInDocument(frames[j].contentDocument, depth + 1);
                      if (nestedCanvas) return nestedCanvas;
                    } catch (_) {}
                  }
                } catch (_) {}
                return null;
              };
              return findInDocument(rootDoc, 0);
            };
            var watchFirstPaint = function(frame) {
              if (!fitIsTopShell || frame.__bhWatchingPaint) return;
              frame.__bhWatchingPaint = true;
              var sample = document.createElement('canvas');
              sample.width = 8;
              sample.height = 12;
              var ctx = sample.getContext('2d', { willReadFrequently: true });
              var hits = 0;
              var lastCanvas = null;
              var check = function() {
                if (!frame.isConnected || readySent) return;
                var canvas = null;
                try { canvas = findGameCanvas(frame.contentDocument); } catch (_) {}
                if (canvas !== lastCanvas) {
                  hits = 0;
                  lastCanvas = canvas;
                  sample.width = 8;
                }
                var frameWidth = frame.clientWidth;
                var frameHeight = frame.clientHeight;
                var gameAspect = canvas && canvas.height > 0 ? canvas.width / canvas.height : 0;
                // 允许按等比例放大的画布超过视口边缘，避免竖屏画布被误判为未完成加载。
                var expectedWidth = gameAspect > 0 ? Math.min(frameWidth, frameHeight * gameAspect) : 0;
                var expectedHeight = gameAspect > 0 ? Math.min(frameHeight, frameWidth / gameAspect) : 0;
                if (!ctx || !canvas || !canvas.width || !canvas.height || frameWidth <= 0 || frameHeight <= 0 || loginNotified ||
                    canvas.clientHeight < expectedHeight * 0.8 || canvas.clientWidth < expectedWidth * 0.8) {
                  setTimeout(check, 500);
                  return;
                }
                if (!stageSent) reportStageVisible();
                var canvasWindow = canvas.ownerDocument.defaultView || frame.contentWindow;
                if (!canvasWindow || typeof canvasWindow.requestAnimationFrame !== 'function') {
                  setTimeout(check, 900);
                  return;
                }
                // 子窗口重载会取消上一帧的回调，保留低频重试，直到出现画面或页面被移除。
                var retry = setTimeout(function() {
                  retry = null;
                  check();
                }, 2500);
                canvasWindow.requestAnimationFrame(function() {
                  if (retry === null) return;
                  clearTimeout(retry);
                  retry = null;
                  if (readySent || !frame.isConnected) return;
                  if (!canvas.isConnected || loginNotified) {
                    setTimeout(check, 500);
                    return;
                  }
                  try {
                    ctx.clearRect(0, 0, 8, 12);
                    ctx.drawImage(canvas, 0, 0, 8, 12);
                    var pixels = ctx.getImageData(0, 0, 8, 12).data;
                  } catch (err) {
                    // 游戏可能使用跨域纹理，浏览器会禁止读取像素，但此时画布已经实际参与绘制。
                    if (err.name === 'SecurityError') {
                      reportGameReady();
                      return;
                    }
                    lastCanvas = null;
                    console.warn('[BigHero] Paint probe failed', err.name);
                    setTimeout(check, 900);
                    return;
                  }
                  var bright = 0;
                  for (var i = 0; i < pixels.length; i += 4) {
                    if (pixels[i] + pixels[i + 1] + pixels[i + 2] > 100 && pixels[i + 3] > 100) bright++;
                  }
                  hits = bright >= 12 ? hits + 1 : 0;
                  if (hits >= 2) {
                    reportGameReady();
                    return;
                  }
                  setTimeout(check, hits ? 80 : 900);
                });
              };
              setTimeout(check, 300);
            };
            var fitObs = null;
            var fitPollId = 0;
            var fitRunning = false;
            var fitDoneCount = 0;
            var applyGameFit = function() {
              if (fitRunning) return;
              fitRunning = true;
              try {
              if (typeof window.__bhPatchChildIframes === 'function') {
                window.__bhPatchChildIframes();
              }
              var iframe = findGameIframe();
              if (!iframe) {
                if (fitIsTopShell) clearGameFit();
                return;
              }
              ensureFitStyle();
              var newlyFitted = false;
              if (!iframe.classList.contains('__bh_game_iframe')) {
                iframe.classList.add('__bh_game_iframe');
                newlyFitted = true;
              }
              if (document.documentElement && !document.documentElement.classList.contains('__bh_game_active')) {
                document.documentElement.classList.add('__bh_game_active');
              }
              if (document.body && !document.body.classList.contains('__bh_game_active')) {
                document.body.classList.add('__bh_game_active');
              }
              var p = iframe.parentElement;
              while (p && p !== document.body && p !== document.documentElement) {
                if (!p.classList.contains('__bh_fit_ancestor')) {
                  p.classList.add('__bh_fit_ancestor');
                }
                p = p.parentElement;
              }
              watchFirstPaint(iframe);
              if (newlyFitted) {
                try {
                  var fw = iframe.contentWindow;
                  if (fw) {
                    if (window.__bhTargetVw > 0 && window.__bhTargetVh > 0) {
                      fw.postMessage({ __bhViewportW: window.__bhTargetVw, __bhViewportH: window.__bhTargetVh }, '*');
                    }
                    fw.dispatchEvent(new Event('resize'));
                  }
                } catch (_) {}
              }
              if (fitIsTopShell && window.__bhPendingStageVisible && typeof window.__bhReportStageVisible === 'function') {
                window.__bhReportStageVisible();
              }
              // Disconnect MutationObserver once fitted and stop polling after stabilization so idle JS stays asleep
              fitDoneCount++;
              if (fitDoneCount >= 3 && fitObs) {
                try { fitObs.disconnect(); } catch (_) {}
                fitObs = null;
              }
              if (fitDoneCount >= 5 && fitPollId && (!fitIsTopShell || readySent)) {
                clearInterval(fitPollId);
                fitPollId = 0;
              }
              } finally {
                fitRunning = false;
              }
            };
            var scheduleGameFit = function() {
              applyGameFit();
            };
            var ensureFitWatchers = function() {
              if (!fitObs && typeof MutationObserver !== 'undefined') {
                fitObs = new MutationObserver(scheduleGameFit);
                fitObs.observe(document.documentElement || document, { childList: true, subtree: true });
              }
              if (!fitPollId) {
                fitPollId = setInterval(applyGameFit, 2000);
              }
            };
            ensureFitStyle();
            ensureFitWatchers();
            if (fitIsTopShell && window.history && !window.history.__bhRouteHooked) {
              window.history.__bhRouteHooked = true;
              var onSpaRouteChange = function() {
                ensureFitWatchers();
                setTimeout(applyGameFit, 0);
              };
              ['pushState', 'replaceState'].forEach(function(fnName) {
                var origFn = window.history[fnName];
                if (typeof origFn === 'function') {
                  window.history[fnName] = function() {
                    var res = origFn.apply(this, arguments);
                    onSpaRouteChange();
                    return res;
                  };
                }
              });
              window.addEventListener('popstate', onSpaRouteChange);
            }
            if (document.readyState === 'loading') {
              document.addEventListener('DOMContentLoaded', applyGameFit, { once: true });
            } else {
              applyGameFit();
            }
            window.addEventListener('resize', scheduleGameFit);
          }
        } catch (_) {}
      })();
    """.trimIndent()
  }

  /**
   * Core prelude executed in BOTH the Main Thread and every spawned Web Worker.
   */
  private fun buildCorePrelude(bridgeBase: String, bridgeToken: String): String {
    return """
      (function(G) {
        if (G.__bhCorePreludeInstalled) return;
        G.__bhCorePreludeInstalled = true;

        var BRIDGE_BASE = "$bridgeBase";
        var BRIDGE_TOKEN = "$bridgeToken";
        var IS_WORKER = (typeof WorkerGlobalScope !== 'undefined' && G instanceof WorkerGlobalScope);
        var MAX_SAB_BYTES = 8 * 1024 * 1024; // Cap at 8MB to preserve 32-bit WebView virtual address space
        var sabSeq = 0;
        var sabRegistry = new Map();

        function allocAB(requestedBytes) {
          var target = Math.min(Math.max(0, Number(requestedBytes) || 0), MAX_SAB_BYTES);
          var fallbacks = [target, 8 * 1024 * 1024, 4 * 1024 * 1024, 2 * 1024 * 1024, 1024 * 1024];
          for (var i = 0; i < fallbacks.length; i++) {
            var sz = Math.min(target, fallbacks[i]);
            try {
              return new ArrayBuffer(sz);
            } catch (_) {}
          }
          return new ArrayBuffer(65536);
        }

        function attachSabMeta(ab, chanId) {
          Object.defineProperty(ab, '__gbSabId', { value: chanId, enumerable: false, configurable: true });
          Object.defineProperty(ab, '__gbSab', { value: true, enumerable: false, configurable: true });
          sabRegistry.set(chanId, ab);
          return ab;
        }

        function syncXhrBinary(method, url, bodyBytes) {
          var xhr = new XMLHttpRequest();
          xhr.open(method, url, false);
          if (IS_WORKER) {
            try { xhr.responseType = 'arraybuffer'; } catch (_) {}
          } else {
            try { xhr.overrideMimeType('text/plain; charset=x-user-defined'); } catch (_) {}
          }
          xhr.send(bodyBytes || null);
          var outBytes = null;
          if (IS_WORKER && xhr.response instanceof ArrayBuffer) {
            outBytes = new Uint8Array(xhr.response);
          } else if (typeof xhr.responseText === 'string' && xhr.responseText.length > 0) {
            var txt = xhr.responseText;
            outBytes = new Uint8Array(txt.length);
            for (var i = 0; i < txt.length; i++) {
              outBytes[i] = txt.charCodeAt(i) & 0xff;
            }
          }
          return {
            status: xhr.status,
            bytes: outBytes,
            result: xhr.getResponseHeader ? xhr.getResponseHeader('X-SAB-Result') : null,
            woken: xhr.getResponseHeader ? Number(xhr.getResponseHeader('X-SAB-Woken') || 0) : 0
          };
        }

        function copyBytesInto(targetAb, srcBytes) {
          if (!srcBytes || srcBytes.byteLength === 0) return;
          var dst = new Uint8Array(targetAb);
          var len = Math.min(dst.byteLength, srcBytes.byteLength);
          dst.set(srcBytes.subarray(0, len), 0);
        }

        // 1. Polyfill SharedArrayBuffer + Atomics when unavailable
        if (typeof G.SharedArrayBuffer === 'undefined') {
          G.__bhSabActive = true;

          function FakeSharedArrayBuffer(byteLength) {
            var ab = allocAB(byteLength);
            var chanId = (IS_WORKER ? 'w_' : 'm_') + (++sabSeq) + '_' + Math.random().toString(36).slice(2, 8);
            return attachSabMeta(ab, chanId);
          }
          FakeSharedArrayBuffer.prototype = Object.create(ArrayBuffer.prototype);
          FakeSharedArrayBuffer.prototype.constructor = FakeSharedArrayBuffer;

          // Explicitly define byteLength and slice on FakeSharedArrayBuffer.prototype.
          // byteLength getter MUST throw TypeError for regular ArrayBuffers so WebIDL's
          // isSharedArrayBuffer(buf) check (c.call(buf)) only returns true for actual SABs!
          try {
            var blDesc = Object.getOwnPropertyDescriptor(ArrayBuffer.prototype, 'byteLength');
            var origBlGet = blDesc && blDesc.get;
            if (origBlGet) {
              Object.defineProperty(FakeSharedArrayBuffer.prototype, 'byteLength', {
                configurable: true,
                enumerable: false,
                get: function() {
                  if (!this || !this.__gbSab) {
                    throw new TypeError('Method get SharedArrayBuffer.prototype.byteLength called on incompatible receiver');
                  }
                  return origBlGet.call(this);
                }
              });
            }
            var sliceDesc = Object.getOwnPropertyDescriptor(ArrayBuffer.prototype, 'slice');
            if (sliceDesc) Object.defineProperty(FakeSharedArrayBuffer.prototype, 'slice', sliceDesc);
            Object.defineProperty(FakeSharedArrayBuffer, Symbol.hasInstance, {
              value: function(inst) {
                return !!(inst && inst.__gbSab);
              }
            });
          } catch (_) {}

          G.SharedArrayBuffer = FakeSharedArrayBuffer;

          function getChanId(ta) {
            return ta && ta.buffer && ta.buffer.__gbSabId ? ta.buffer.__gbSabId : null;
          }

          function sliceActivePayload(ab) {
            var u8 = new Uint8Array(ab);
            if (u8.byteLength < 16) return u8;
            var i32 = new Int32Array(ab, 0, 4);
            var payloadLen = i32[2] | 0;
            if (payloadLen >= 0 && 16 + payloadLen <= u8.byteLength) {
              return u8.subarray(0, 16 + payloadLen);
            }
            return u8;
          }

          var PatchedAtomics = {
            isLockFree: function(size) { return size === 1 || size === 2 || size === 4; },
            load: function(ta, idx) {
              return ta[idx];
            },
            store: function(ta, idx, val) {
              ta[idx] = val;
              return val;
            },
            add: function(ta, idx, val) {
              var old = ta[idx];
              ta[idx] = old + val;
              return old;
            },
            sub: function(ta, idx, val) {
              var old = ta[idx];
              ta[idx] = old - val;
              return old;
            },
            and: function(ta, idx, val) {
              var old = ta[idx];
              ta[idx] = old & val;
              return old;
            },
            or: function(ta, idx, val) {
              var old = ta[idx];
              ta[idx] = old | val;
              return old;
            },
            xor: function(ta, idx, val) {
              var old = ta[idx];
              ta[idx] = old ^ val;
              return old;
            },
            exchange: function(ta, idx, val) {
              var old = ta[idx];
              ta[idx] = val;
              return old;
            },
            compareExchange: function(ta, idx, expected, replacement) {
              var old = ta[idx];
              if (old === expected) {
                ta[idx] = replacement;
              }
              return old;
            },
            notify: function(ta, idx, count) {
              var chanId = getChanId(ta);
              if (!chanId) return 0;
              try {
                var reqSlice = sliceActivePayload(ta.buffer);
                var res = syncXhrBinary(
                  'POST',
                  BRIDGE_BASE + '/call/' + BRIDGE_TOKEN + '?chan=' + encodeURIComponent(chanId),
                  reqSlice
                );
                if (res.bytes && res.bytes.byteLength > 0) {
                  copyBytesInto(ta.buffer, res.bytes);
                }
                return res.woken || 1;
              } catch (e) {
                console.error('[BigHero] Atomics.notify XHR error:', e);
                return 0;
              }
            },
            wake: function(ta, idx, count) {
              return PatchedAtomics.notify(ta, idx, count);
            },
            wait: function(ta, idx, expected, timeout) {
              var chanId = getChanId(ta);
              if (!chanId) return ta[idx] === expected ? 'timed-out' : 'not-equal';
              if (ta[idx] !== expected) return 'not-equal';
              var i32 = new Int32Array(ta.buffer, 0, 4);
              var hasReply = (i32[1] === 1);
              var replySlice = hasReply ? sliceActivePayload(ta.buffer) : null;

              var deadline = (timeout === undefined || !isFinite(timeout)) ? Infinity : (Date.now() + Number(timeout));
              while (true) {
                var remain = deadline === Infinity ? 60000 : Math.max(1, Math.min(60000, deadline - Date.now()));
                var url = BRIDGE_BASE + '/wait/' + BRIDGE_TOKEN
                  + '?chan=' + encodeURIComponent(chanId)
                  + '&hasReply=' + (hasReply ? '1' : '0')
                  + '&timeout=' + (remain | 0);
                try {
                  var res = syncXhrBinary('POST', url, hasReply ? replySlice : null);
                  // 回复视图与原缓冲区共享内存，必须在发送后、写入下一条请求前清除完成标志。
                  if (hasReply) i32[1] = 0;
                  hasReply = false;
                  replySlice = null;
                  if (res.result === 'ok') {
                    if (res.bytes && res.bytes.byteLength > 0) {
                      copyBytesInto(ta.buffer, res.bytes);
                    }
                    return 'ok';
                  }
                  if (deadline !== Infinity && Date.now() >= deadline) {
                    return 'timed-out';
                  }
                } catch (_) {
                  return 'timed-out';
                }
              }
            }
          };
          G.Atomics = PatchedAtomics;

          // Recursive SAB marker encoder/decoder for postMessage (avoids cloning ArrayBuffer)
          function encodeSab(val, seen) {
            if (!val || typeof val !== 'object') return val;
            if (val.__gbSab && val.__gbSabId) {
              return { __gbSab: val.__gbSabId, byteLength: val.byteLength };
            }
            if (ArrayBuffer.isView(val) && val.buffer && val.buffer.__gbSab) {
              return val;
            }
            if (!seen) seen = new WeakMap();
            if (seen.has(val)) return seen.get(val);
            if (Array.isArray(val)) {
              var changed = false;
              var out = new Array(val.length);
              seen.set(val, out);
              for (var i = 0; i < val.length; i++) {
                var enc = encodeSab(val[i], seen);
                if (enc !== val[i]) changed = true;
                out[i] = enc;
              }
              return changed ? out : val;
            }
            var proto = Object.getPrototypeOf(val);
            if (proto === Object.prototype || proto === null) {
              var objChanged = false;
              var copy = {};
              seen.set(val, copy);
              var keys = Object.keys(val);
              for (var k = 0; k < keys.length; k++) {
                var key = keys[k];
                var v = encodeSab(val[key], seen);
                if (v !== val[key]) objChanged = true;
                copy[key] = v;
              }
              return objChanged ? copy : val;
            }
            return val;
          }

          function decodeSab(val, seen) {
            if (!val || typeof val !== 'object') return val;
            if (typeof val.__gbSab === 'string' && typeof val.byteLength === 'number') {
              var chanId = val.__gbSab;
              var ab = sabRegistry.get(chanId);
              if (!ab) {
                ab = attachSabMeta(allocAB(val.byteLength), chanId);
              }
              return ab;
            }
            if (!seen) seen = new WeakMap();
            if (seen.has(val)) return seen.get(val);
            if (Array.isArray(val)) {
              var changed = false;
              var out = new Array(val.length);
              seen.set(val, out);
              for (var i = 0; i < val.length; i++) {
                var dec = decodeSab(val[i], seen);
                if (dec !== val[i]) changed = true;
                out[i] = dec;
              }
              return changed ? out : val;
            }
            var proto = Object.getPrototypeOf(val);
            if (proto === Object.prototype || proto === null) {
              var objChanged = false;
              var copy = {};
              seen.set(val, copy);
              var keys = Object.keys(val);
              for (var k = 0; k < keys.length; k++) {
                var key = keys[k];
                var v = decodeSab(val[key], seen);
                if (v !== val[key]) objChanged = true;
                copy[key] = v;
              }
              return objChanged ? copy : val;
            }
            return val;
          }

          G.__bhEncodeSab = encodeSab;
          G.__bhDecodeSab = decodeSab;

          // Patch Worker-side postMessage & onmessage / addEventListener('message')
          if (IS_WORKER) {
            var origWorkerPost = G.postMessage.bind(G);
            G.postMessage = function(msg, transfer) {
              var cleanTransfer = transfer;
              if (Array.isArray(transfer)) {
                cleanTransfer = transfer.filter(function(item) { return !(item && item.__gbSab); });
              }
              var encoded = encodeSab(msg);
              return cleanTransfer ? origWorkerPost(encoded, cleanTransfer) : origWorkerPost(encoded);
            };
            var wListenerMap = new WeakMap();
            var origWAdd = G.addEventListener.bind(G);
            var origWRem = G.removeEventListener.bind(G);
            var wrapWEv = function(ev) {
              try {
                var decoded = decodeSab(ev.data);
                if (decoded !== ev.data) {
                  return new MessageEvent('message', { data: decoded, ports: ev.ports });
                }
              } catch (_) {}
              return ev;
            };
            var userWOnMsg = null;
            origWAdd('message', function(ev) {
              if (typeof userWOnMsg === 'function') userWOnMsg.call(G, wrapWEv(ev));
            });
            try {
              Object.defineProperty(G, 'onmessage', {
                configurable: true,
                get: function() { return userWOnMsg; },
                set: function(fn) { userWOnMsg = fn; }
              });
            } catch (_) {}
            G.addEventListener = function(type, listener, opts) {
              if (type === 'message' && typeof listener === 'function') {
                var wrapped = function(ev) { return listener.call(G, wrapWEv(ev)); };
                wListenerMap.set(listener, wrapped);
                return origWAdd(type, wrapped, opts);
              }
              return origWAdd(type, listener, opts);
            };
            G.removeEventListener = function(type, listener, opts) {
              if (type === 'message' && wListenerMap.has(listener)) {
                var wrapped = wListenerMap.get(listener);
                wListenerMap.delete(listener);
                return origWRem(type, wrapped, opts);
              }
              return origWRem(type, listener, opts);
            };
          }
        }

        // 2. WebAssembly OOM Protection for 32-bit WebView render processes
        try {
          if (typeof WebAssembly !== 'undefined' && !WebAssembly.__bhOomPatched) {
            WebAssembly.__bhOomPatched = true;
            var PAGE_STEPS = [8192, 6144, 4096, 2048, 1024];

            function isOomErr(err) {
              var msg = String(err && err.message || err || '');
              return /out of memory|cannot allocate|memory/i.test(msg);
            }

            function readU32(bytes, state) {
              var res = 0, shift = 0;
              while (state.pos < bytes.length) {
                var b = bytes[state.pos++];
                res |= (b & 0x7f) << shift;
                if ((b & 0x80) === 0) break;
                shift += 7;
              }
              return res >>> 0;
            }

            function writeU32(out, val) {
              var v = val >>> 0;
              do {
                var b = v & 0x7f;
                v >>>= 7;
                if (v !== 0) b |= 0x80;
                out.push(b);
              } while (v !== 0);
            }

            // Rewrite Wasm Memory Section (Section ID = 5) max pages using chunked Uint8Array assembly
            // (zero JS Array boxing so 50MB+ Wasm files never trigger secondary OOM during OOM recovery)
            function patchWasmMemorySection(rawBytes, maxPages) {
              var bytes = rawBytes instanceof Uint8Array ? rawBytes : new Uint8Array(rawBytes);
              if (bytes.length < 8 || bytes[0] !== 0x00 || bytes[1] !== 0x61 || bytes[2] !== 0x73 || bytes[3] !== 0x6d) {
                return bytes;
              }
              var chunks = [bytes.subarray(0, 8)];
              var totalLen = 8;
              var state = { pos: 8 };
              var patched = false;
              while (state.pos < bytes.length) {
                var secHeaderStart = state.pos;
                var secId = bytes[state.pos++];
                var secLen = readU32(bytes, state);
                var secStart = state.pos;
                var secEnd = Math.min(secStart + secLen, bytes.length);
                if (secId === 5) {
                  var pState = { pos: secStart };
                  var count = readU32(bytes, pState);
                  var newPayload = [];
                  writeU32(newPayload, count);
                  for (var i = 0; i < count; i++) {
                    var flags = bytes[pState.pos++];
                    var initPages = readU32(bytes, pState);
                    var hasMax = (flags & 0x01) !== 0;
                    var origMax = hasMax ? readU32(bytes, pState) : maxPages;
                    var clampedInit = Math.min(initPages, maxPages);
                    var clampedMax = Math.min(origMax, maxPages);
                    var nextFlags = (flags & ~0x02) | 0x01; // clear shared bit if needed, keep hasMax
                    newPayload.push(nextFlags);
                    writeU32(newPayload, clampedInit);
                    writeU32(newPayload, Math.max(clampedInit, clampedMax));
                  }
                  var secHdr = [5];
                  writeU32(secHdr, newPayload.length);
                  var secChunk = new Uint8Array(secHdr.length + newPayload.length);
                  secChunk.set(secHdr, 0);
                  secChunk.set(newPayload, secHdr.length);
                  chunks.push(secChunk);
                  totalLen += secChunk.byteLength;
                  patched = true;
                } else {
                  var rawChunk = bytes.subarray(secHeaderStart, secEnd);
                  chunks.push(rawChunk);
                  totalLen += rawChunk.byteLength;
                }
                state.pos = secEnd;
              }
              if (!patched) return bytes;
              var out = new Uint8Array(totalLen);
              var offset = 0;
              for (var c = 0; c < chunks.length; c++) {
                out.set(chunks[c], offset);
                offset += chunks[c].byteLength;
              }
              return out;
            }

            var OrigMemory = WebAssembly.Memory;
            WebAssembly.Memory = function PatchedMemory(desc) {
              try {
                return new OrigMemory(desc);
              } catch (e) {
                if (!isOomErr(e) && !(desc && desc.shared)) throw e;
                for (var i = 0; i < PAGE_STEPS.length; i++) {
                  var cap = PAGE_STEPS[i];
                  try {
                    var nextDesc = {
                      initial: Math.min(desc.initial || 256, cap),
                      maximum: Math.min(desc.maximum || cap, cap)
                    };
                    return new OrigMemory(nextDesc);
                  } catch (_) {}
                }
                throw e;
              }
            };
            WebAssembly.Memory.prototype = OrigMemory.prototype;

            var origCompile = WebAssembly.compile.bind(WebAssembly);
            var origInstantiate = WebAssembly.instantiate.bind(WebAssembly);
            var origInstantiateStreaming = WebAssembly.instantiateStreaming ? WebAssembly.instantiateStreaming.bind(WebAssembly) : null;
            var moduleBytesMap = new WeakMap();

            WebAssembly.compile = async function(bytes) {
              var u8 = bytes instanceof Uint8Array ? bytes : (ArrayBuffer.isView(bytes) ? new Uint8Array(bytes.buffer, bytes.byteOffset, bytes.byteLength) : new Uint8Array(bytes));
              try {
                var mod = await origCompile(u8);
                moduleBytesMap.set(mod, u8);
                return mod;
              } catch (e) {
                if (!isOomErr(e)) throw e;
                for (var i = 0; i < PAGE_STEPS.length; i++) {
                  try {
                    var patched = patchWasmMemorySection(u8, PAGE_STEPS[i]);
                    var mod2 = await origCompile(patched);
                    moduleBytesMap.set(mod2, patched);
                    return mod2;
                  } catch (_) {}
                }
                throw e;
              }
            };

            WebAssembly.instantiate = async function(first, imports) {
              var isModule = (first instanceof WebAssembly.Module);
              try {
                var okInst = await origInstantiate(first, imports);
                // Release cached 30-80MB raw Wasm bytes immediately once instantiation succeeds!
                if (isModule) moduleBytesMap.delete(first);
                return okInst;
              } catch (e) {
                if (!isOomErr(e)) throw e;
                var raw = isModule ? moduleBytesMap.get(first) : (
                  first instanceof Uint8Array ? first :
                  (ArrayBuffer.isView(first) ? new Uint8Array(first.buffer, first.byteOffset, first.byteLength) : new Uint8Array(first))
                );
                if (!raw) throw e;
                for (var i = 0; i < PAGE_STEPS.length; i++) {
                  try {
                    var patched = patchWasmMemorySection(raw, PAGE_STEPS[i]);
                    var mod = await origCompile(patched);
                    var inst = await origInstantiate(mod, imports);
                    if (isModule) moduleBytesMap.delete(first);
                    moduleBytesMap.delete(mod);
                    // Critical: return { module, instance } when input was bytes, instance when input was Module
                    return isModule ? inst : { module: mod, instance: inst };
                  } catch (_) {}
                }
                throw e;
              }
            };

            if (origInstantiateStreaming) {
              WebAssembly.instantiateStreaming = async function(respPromise, imports) {
                var resp = await respPromise;
                var respUrl = resp && typeof resp.url === 'string' ? resp.url : '';
                // Avoid cloning 30-80MB Wasm responses on the happy path when resp.url can be re-fetched on rare OOM.
                // If resp has no URL (e.g. synthetic Blob/ArrayBuffer Response), clone and cancel immediately on success.
                var clone = respUrl ? null : resp.clone();
                try {
                  var res = await origInstantiateStreaming(Promise.resolve(resp), imports);
                  if (clone && clone.body && typeof clone.body.cancel === 'function') {
                    clone.body.cancel().catch(function() {});
                  }
                  return res;
                } catch (e) {
                  if (!isOomErr(e)) {
                    if (clone && clone.body && typeof clone.body.cancel === 'function') {
                      clone.body.cancel().catch(function() {});
                    }
                    throw e;
                  }
                  var buf = clone
                    ? await clone.arrayBuffer()
                    : await (await fetch(respUrl)).arrayBuffer();
                  return await WebAssembly.instantiate(buf, imports);
                }
              };
            }
          }
        } catch (e) {}
      })(typeof self !== 'undefined' ? self : window);
    """.trimIndent()
  }

  private fun jsStringLiteral(s: String): String {
    val sb = StringBuilder(s.length + 64)
    sb.append('"')
    for (ch in s) {
      when (ch) {
        '\\' -> sb.append("\\\\")
        '"' -> sb.append("\\\"")
        '\n' -> sb.append("\\n")
        '\r' -> sb.append("\\r")
        '\t' -> sb.append("\\t")
        '\u2028' -> sb.append("\\u2028")
        '\u2029' -> sb.append("\\u2029")
        else -> sb.append(ch)
      }
    }
    sb.append('"')
    return sb.toString()
  }
}
