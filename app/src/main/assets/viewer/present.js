/* Present mode, exactly as Decks presents a deck and PDF Viewer presents a
   PDF. The slide or page is cloned onto a black stage that fills the screen
   (Decks' present-mode in viewer.js/viewer.css) and scaled to fit whole,
   centred, nothing cut. The app hides its title bar and the phone's bars,
   turns a deck to sensor landscape and a PDF to the page's own way round,
   and restores both on exit. No counter and no Exit stand over the slide
   until Back is pressed; Back again puts them away. A deck steps on a tap
   on the left or right half or a swipe (Decks), a PDF on a swipe only and
   leaves on a double tap (PDF Viewer), its page following the finger as
   PDF Viewer's does. Works on PPTXjs slides (.slide),
   the slide sections of a legacy PowerPoint or OpenDocument outline
   (.vw-slide) and PDF pages (.pg). */
(function () {
  var items = [];
  var at = 0;
  var startAt = 0;
  var on = false;
  var pdf = false;
  var controls = false;
  var stage = null;
  var stageInner = null;
  var overlay = null;
  var counterEl = null;
  var prevBtn = null;
  var nextBtn = null;
  var savedScroll = null;
  var savedZoom = 100;
  var savedOverflow = "";
  var drawnSignature = "";
  var baseSize = [0, 0];
  var pollTimer = 0;
  var dragging = false;
  var animating = false;
  var swipeTimer = 0;

  function collect() {
    items = Array.from(document.querySelectorAll("#result .slide, .vw-slide, .pg"));
    pdf = items.length > 0 && items[0].classList.contains("pg");
    return items.length;
  }

  /* How many of this page's CSS px make one dp on the phone, as app.js
     works it out for --vw-top: the layout is 980 px wide whatever the
     screen, so Decks' overlay sizes are multiplied by this or they arrive
     a third of the size Decks draws them. */
  function perDp() {
    var vv = window.visualViewport;
    var across = vv && vv.scale > 0 ? vv.width * vv.scale : 0;
    var scale = across > 0 && window.innerWidth > 0 ? window.innerWidth / across : 1;
    return Math.max(1, Math.min(3, scale));
  }

  /* A slide or page cloned and scaled to fit the screen whole, Decks'
     renderPresentSlide and captureFullSlideToPdf. A canvas clone carries
     no picture, so each canvas is copied across by hand. The clone takes
     no taps: the stage reads them as Decks' present screen does. */
  window.vwFitClone = function (el) {
    var wasDisplay = el.style.display;
    var wasVisibility = el.style.visibility;
    if (wasDisplay === "none") {
      el.style.visibility = "hidden";
      el.style.display = "";
    }
    var rect = el.getBoundingClientRect();
    var zoomed = el.closest && el.closest("#result") && window.vwZoomValue
      ? window.vwZoomValue() / 100 : 1;
    var baseWidth = rect.width / zoomed;
    var baseHeight = rect.height / zoomed;
    if (wasDisplay === "none") {
      el.style.display = wasDisplay;
      el.style.visibility = wasVisibility;
    }
    if (!(baseWidth > 0 && baseHeight > 0)) return null;
    var fit = Math.min(window.innerWidth / baseWidth, window.innerHeight / baseHeight);
    var wrap = document.createElement("div");
    wrap.className = "vw-present-slide";
    wrap.style.cssText =
      "flex:none;position:relative;overflow:hidden;background:#fff;width:" +
      baseWidth * fit + "px;height:" + baseHeight * fit + "px";
    var clone = el.cloneNode(true);
    clone.removeAttribute("id");
    clone.querySelectorAll("[id]").forEach(function (node) { node.removeAttribute("id"); });
    var from = el.querySelectorAll("canvas");
    var into = clone.querySelectorAll("canvas");
    for (var i = 0; i < Math.min(from.length, into.length); i++) {
      into[i].width = from[i].width;
      into[i].height = from[i].height;
      if (from[i].width > 0 && from[i].height > 0) {
        try { into[i].getContext("2d").drawImage(from[i], 0, 0); } catch (e) { /* blank page */ }
      }
    }
    /* Media held back by lazy loading (pptx.js) stands in the clone whole:
       Present and Export never show a slide with its pictures missing. */
    clone.querySelectorAll("img[data-vw-lazy-src]").forEach(function (img) {
      img.src = img.getAttribute("data-vw-lazy-src");
      img.removeAttribute("data-vw-lazy-src");
    });
    clone.style.display = "block";
    clone.style.width = baseWidth + "px";
    clone.style.height = baseHeight + "px";
    clone.style.margin = "0";
    clone.style.transformOrigin = "top left";
    clone.style.transform = "scale(" + fit + ")";
    clone.style.pointerEvents = "none";
    wrap.appendChild(clone);
    wrap._vwBase = [baseWidth, baseHeight];
    return wrap;
  };

  function signature(el) {
    return Array.from(el.querySelectorAll("canvas"))
      .map(function (c) { return c.width + "x" + c.height; }).join(",");
  }

  function setControls(visible) {
    controls = visible;
    if (overlay) {
      overlay.style.opacity = visible ? "1" : "0";
      overlay.style.pointerEvents = visible ? "auto" : "none";
    }
  }

  function buildStage() {
    var s = perDp();
    stage = document.createElement("section");
    stage.id = "vw-present";
    stage.setAttribute("aria-label", pdf ? "Presentation mode" : "Presentation mode");
    stage.style.cssText =
      "position:fixed;inset:0;z-index:9999;background:#000;color:#fff;" +
      "overflow:hidden;touch-action:" + (pdf ? "none" : "pan-y");
    stageInner = document.createElement("div");
    stageInner.style.cssText =
      "position:absolute;inset:0;display:flex;align-items:center;justify-content:center";
    overlay = document.createElement("div");
    overlay.id = "vw-present-overlay";
    overlay.style.cssText =
      "position:absolute;left:0;right:0;top:0;display:flex;align-items:center;" +
      "justify-content:space-between;gap:" + 12 * s + "px;padding:" + 14 * s + "px " +
      16 * s + "px;background:linear-gradient(180deg,rgba(0,0,0,.55),transparent);" +
      "opacity:0;pointer-events:none;transition:opacity .25s ease;" +
      "font-family:Roboto,sans-serif";
    var exit = document.createElement("button");
    exit.type = "button";
    exit.id = "vw-present-exit";
    exit.setAttribute("aria-label", "Exit presentation");
    exit.innerHTML =
      '<svg viewBox="0 0 24 24" aria-hidden="true" style="width:' + 16 * s + "px;height:" +
      16 * s + 'px;fill:none;stroke:currentColor;stroke-width:2.2;stroke-linecap:round">' +
      '<path d="m6 6 12 12M18 6 6 18"/></svg><span>Exit</span>';
    exit.style.cssText =
      "display:flex;align-items:center;gap:" + 7 * s + "px;border:" + Math.max(1, s) +
      "px solid rgba(255,255,255,.35);background:rgba(0,0,0,.45);color:#fff;" +
      "border-radius:999px;padding:" + 9 * s + "px " + 14 * s + "px;font:inherit;" +
      "font-size:" + 13 * s + "px;font-weight:700;min-height:" + 42 * s + "px";
    exit.addEventListener("click", function (e) {
      e.stopPropagation();
      window.vwPresentExit();
    });
    counterEl = document.createElement("span");
    counterEl.id = "vw-present-counter";
    counterEl.style.cssText =
      "font-size:" + 13 * s + "px;font-weight:700;letter-spacing:" + 0.4 * s +
      "px;text-shadow:0 " + s + "px " + 6 * s + "px rgba(0,0,0,.8)";
    var nav = document.createElement("span");
    nav.style.cssText = "display:flex;gap:" + 8 * s + "px";
    function navButton(id, label, text, delta) {
      var button = document.createElement("button");
      button.type = "button";
      button.id = id;
      button.setAttribute("aria-label", label);
      button.textContent = text;
      button.style.cssText =
        "width:" + 42 * s + "px;height:" + 42 * s + "px;border-radius:50%;border:" +
        Math.max(1, s) + "px solid rgba(255,255,255,.35);background:rgba(0,0,0,.45);" +
        "color:#fff;font-size:" + 26 * s + "px;line-height:1;display:grid;place-items:center";
      button.addEventListener("click", function (e) {
        e.stopPropagation();
        step(delta, true);
      });
      return button;
    }
    prevBtn = navButton("vw-present-prev", "Previous slide", "‹", -1);
    nextBtn = navButton("vw-present-next", "Next slide", "›", 1);
    if (pdf) {
      /* PDF Viewer's Back overlay is Exit and the count, no prev/next. The
         count stands under Exit at the top end, as its page indicator does
         beside the Exit button. */
      overlay.style.justifyContent = "flex-end";
      var stack = document.createElement("span");
      stack.style.cssText =
        "display:flex;flex-direction:column;align-items:flex-end;gap:" + 8 * s + "px";
      stack.appendChild(exit);
      stack.appendChild(counterEl);
      overlay.appendChild(stack);
    } else {
      nav.appendChild(prevBtn);
      nav.appendChild(nextBtn);
      overlay.appendChild(exit);
      overlay.appendChild(counterEl);
      overlay.appendChild(nav);
    }
    stage.appendChild(stageInner);
    stage.appendChild(overlay);
    document.body.appendChild(stage);
  }

  function show(enterDirection) {
    if (!on || !stage) return;
    if (window.vwPresentWant) window.vwPresentWant(at);
    var wrap = window.vwFitClone(items[at]);
    if (wrap) baseSize = wrap._vwBase;
    stageInner.replaceChildren();
    if (wrap) stageInner.appendChild(wrap);
    if (wrap && enterDirection) {
      /* The page stepped to arrives from the side the swipe came from,
         as PDF Viewer's next page does. */
      wrap.style.willChange = "transform, opacity";
      wrap.style.transition = "none";
      wrap.style.transform = "translateX(" + (-enterDirection * 70 * perDp()) + "px)";
      wrap.style.opacity = "0.3";
      requestAnimationFrame(function () {
        if (!on || !wrap.isConnected) { animating = false; return; }
        wrap.style.transition = "transform 220ms ease-out, opacity 220ms ease-out";
        wrap.style.transform = "translateX(0px)";
        wrap.style.opacity = "1";
        swipeTimer = setTimeout(function () {
          animating = false;
          wrap.style.transition = "";
          wrap.style.transform = "";
          wrap.style.opacity = "";
          wrap.style.willChange = "";
        }, 230);
      });
    }
    drawnSignature = signature(items[at]);
    counterEl.textContent = (at + 1) + " / " + items.length;
    prevBtn.disabled = at <= 0;
    nextBtn.disabled = at >= items.length - 1;
    prevBtn.style.opacity = prevBtn.disabled ? ".35" : "";
    nextBtn.style.opacity = nextBtn.disabled ? ".35" : "";
    if (pdf && window.vwPresentSync) window.vwPresentSync(at);
  }

  function step(delta, keepControls) {
    if (!on) return;
    if (!keepControls) setControls(false);
    var target = Math.max(0, Math.min(items.length - 1, at + delta));
    if (target === at) return;
    at = target;
    show();
  }

  function stageWrap() {
    return stageInner && stageInner.firstChild;
  }

  /* A small pull, or a swipe past the first or last page, settles back
     where it started, as PDF Viewer's page does. */
  function snapBack() {
    var wrap = stageWrap();
    if (!wrap) return;
    wrap.style.transition = "transform 180ms ease-out, opacity 180ms ease-out";
    wrap.style.transform = "translateX(0px)";
    wrap.style.opacity = "1";
    swipeTimer = setTimeout(function () {
      if (!wrap.isConnected) return;
      wrap.style.transition = "";
      wrap.style.transform = "";
      wrap.style.opacity = "";
      wrap.style.willChange = "";
    }, 190);
  }

  /* A PDF swipe that turns the page: the page on show leaves the way the
     finger threw it, then the next one arrives from the other side. The
     timings and distances are PDF Viewer's. */
  function pdfSwipe(delta) {
    if (!on || animating) return;
    setControls(false);
    var target = at + delta;
    if (target < 0 || target >= items.length) { snapBack(); return; }
    animating = true;
    var direction = delta > 0 ? -1 : 1;
    var wrap = stageWrap();
    var finish = function () {
      if (!on) { animating = false; return; }
      at = target;
      show(direction);
      if (!stageWrap()) animating = false;
    };
    if (wrap) {
      wrap.style.willChange = "transform, opacity";
      wrap.style.transition = "transform 160ms ease-in, opacity 160ms ease-in";
      wrap.style.transform =
        "translateX(" + (direction * window.innerWidth * 0.55) + "px)";
      wrap.style.opacity = "0.15";
      swipeTimer = setTimeout(finish, 165);
    } else {
      finish();
    }
  }

  window.vwPresent = function (start) {
    if (on) return items.length;
    if (!collect()) return 0;
    on = true;
    window.vwPresentActive = true;
    at = (start === undefined || start === null || start < 0)
      ? (window.vwCurrentSlide ? window.vwCurrentSlide() : 0)
      : Math.max(0, Math.min(items.length - 1, start));
    startAt = at;
    savedScroll = [window.scrollX, window.scrollY];
    savedZoom = window.vwZoomValue ? window.vwZoomValue() : 100;
    savedOverflow = document.documentElement.style.overflow;
    document.documentElement.style.overflow = "hidden";
    buildStage();
    setControls(false);
    if (window.vwSlideCounterRefresh) window.vwSlideCounterRefresh();
    show();
    window.scrollTo(0, 0);
    /* A PDF page stepped to may still be drawing; when its picture lands,
       clone it again so the stage does not keep the blank. */
    pollTimer = setInterval(function () {
      if (!on || dragging || animating) return;
      if (signature(items[at]) !== drawnSignature) show();
    }, 300);
    return items.length;
  };

  window.vwPresentExit = function () {
    if (!on) return;
    on = false;
    window.vwPresentActive = false;
    dragging = animating = false;
    clearTimeout(swipeTimer);
    clearInterval(pollTimer);
    setControls(false);
    if (stage) stage.remove();
    stage = stageInner = overlay = counterEl = prevBtn = nextBtn = null;
    document.documentElement.style.overflow = savedOverflow;
    if (pdf) {
      /* PDF Viewer leaves the reader on the page presented to. */
      if (window.vwPresentSync) window.vwPresentSync(at);
      if (window.vwReapplyPageMode) window.vwReapplyPageMode();
      if (window.vwPresentLand) window.vwPresentLand(at);
    } else if (savedScroll) {
      /* Decks puts the deck back where Present was opened from: the slide,
         the scroll and the zoom it was left at. */
      if (window.vwZoom) window.vwZoom(savedZoom);
      window.scrollTo(savedScroll[0], savedScroll[1]);
    }
    savedScroll = null;
    if (window.vwSlideCounterRefresh) window.vwSlideCounterRefresh();
    // the app polls vwPresentState and restores orientation and chrome
  };

  /* Back, as Decks' handleBack and PDF Viewer's BackHandler: the first
     press stands Exit and the count over the slide, the next puts them
     away. It never leaves Present by itself. */
  window.vwPresentBack = function () {
    if (!on) return false;
    setControls(!controls);
    return true;
  };

  window.vwPresentState = function () {
    return JSON.stringify({
      active: on, pdf: pdf, controls: controls,
      at: at, count: items.length, w: baseSize[0], h: baseSize[1],
      dragging: dragging, animating: animating
    });
  };

  var touchX = null;
  var touchY = null;
  var touchAt = 0;
  var suppressClickUntil = 0;
  var lastTapAt = 0;
  document.addEventListener("touchstart", function (e) {
    if (!on) return;
    touchX = e.touches.length === 1 ? e.touches[0].clientX : null;
    touchY = e.touches.length === 1 ? e.touches[0].clientY : null;
    touchAt = Date.now();
    dragging = false;
  }, true);
  /* PDF Viewer follows the finger instead of letting the WebView pan: the
     page moves at 0.85 of the finger and fades as it goes. */
  document.addEventListener("touchmove", function (e) {
    if (!on || !pdf || animating || touchX === null || e.touches.length !== 1) return;
    if (e.target.closest && e.target.closest("button")) return;
    var dx = e.touches[0].clientX - touchX;
    var dy = e.touches[0].clientY - touchY;
    if (Math.abs(dx) > 8 * perDp() && Math.abs(dx) > Math.abs(dy)) {
      e.preventDefault();
      dragging = true;
      var wrap = stageWrap();
      if (wrap) {
        wrap.style.willChange = "transform, opacity";
        wrap.style.transition = "none";
        wrap.style.transform = "translateX(" + (dx * 0.85) + "px)";
        wrap.style.opacity =
          String(Math.max(0.35, 1 - Math.abs(dx) / window.innerWidth));
      }
    }
  }, { capture: true, passive: false });
  document.addEventListener("touchcancel", function () {
    if (!on || !pdf) return;
    touchX = touchY = null;
    if (dragging) snapBack();
    dragging = false;
  }, true);
  document.addEventListener("touchend", function (e) {
    if (!on || touchX === null || !e.changedTouches.length) return;
    var dx = e.changedTouches[0].clientX - touchX;
    var dy = e.changedTouches[0].clientY - touchY;
    var wasDragging = dragging;
    touchX = touchY = null;
    dragging = false;
    if (pdf) {
      if (animating) return;
      /* PDF Viewer: a double tap leaves, a swipe turns the page. */
      if (Math.abs(dx) < 20 * perDp() && Math.abs(dy) < 20 * perDp()) {
        var now = Date.now();
        if (now - lastTapAt < 350) {
          lastTapAt = 0;
          suppressClickUntil = now + 450;
          window.vwPresentExit();
        } else {
          lastTapAt = now;
        }
        return;
      }
      if (Math.abs(dx) > 60 * perDp() && Math.abs(dy) < 80 * perDp() && Date.now() - touchAt < 800) {
        suppressClickUntil = Date.now() + 450;
        pdfSwipe(dx < 0 ? 1 : -1);
      } else if (wasDragging) {
        snapBack();
      }
      return;
    }
    if (Math.abs(dx) > 56 * perDp()) {
      suppressClickUntil = Date.now() + 450;
      step(dx < 0 ? 1 : -1);
    }
  }, true);
  document.addEventListener("click", function (e) {
    if (!on || Date.now() < suppressClickUntil) return;
    if (!stage || !stage.contains(e.target)) return;
    if (e.target.closest && e.target.closest("button")) return;
    /* A PDF does not turn on a tap; only a deck does, left half back and
       right half on, as Decks reads it. */
    if (pdf) return;
    step(e.clientX / Math.max(1, window.innerWidth) < 0.5 ? -1 : 1);
  }, true);
  /* Turning the phone, or the app turning it for Present, refits the slide. */
  window.addEventListener("resize", function () {
    if (!on) return;
    dragging = animating = false;
    clearTimeout(swipeTimer);
    var wasControls = controls;
    if (stage) stage.remove();
    buildStage();
    setControls(wasControls);
    show();
  });
})();

/* Decks export, zoom and the normal-view slide counter. A slide is a PPTXjs
   slide or one outline section (.vw-slide) of a legacy PowerPoint or
   OpenDocument deck, so Present, stepping, the counter and Export all count
   the same slides the same way. */
(function () {
  function slides() {
    return Array.from(document.querySelectorAll("#result .slide, .vw-slide"));
  }
  window.vwSlideCount = function () { return slides().length; };
  var pendingSlide = -1;
  var pendingUntil = 0;
  window.vwCurrentSlide = function () {
    var list = slides();
    if (!list.length) return 0;
    /* Decks sets the current slide the moment a step is asked for, while
       the smooth scroll is still travelling to it. */
    if (pendingSlide >= 0 && Date.now() < pendingUntil) {
      return Math.min(pendingSlide, list.length - 1);
    }
    // At the very top the first slide is the one being read, even when a
    // short outline deck fits the screen whole and its last slide sits
    // nearer the middle
    if (window.scrollY <= 2) return 0;
    // At the very bottom the last slide is the one being read, even when
    // the deck is too short for it to reach the middle of the screen
    var docHeight = Math.max(document.body.scrollHeight,
      document.documentElement.scrollHeight);
    if (window.scrollY + window.innerHeight >= docHeight - 2) {
      return list.length - 1;
    }
    var mid = window.innerHeight / 2, best = 0, bestD = 1e18;
    for (var i = 0; i < list.length; i++) {
      var r = list[i].getBoundingClientRect();
      // The slide the middle of the screen is inside, which for a tall
      // outline slide stays the answer until it has really been left;
      // otherwise the slide whose nearest edge is nearest the middle
      if (r.top <= mid && r.bottom >= mid) return i;
      var d = r.bottom < mid ? mid - r.bottom : r.top - mid;
      if (d < bestD) { bestD = d; best = i; }
    }
    return best;
  };
  window.vwGoSlide = function (i, instant) {
    var s = slides(); if (!s.length) return 0;
    i = Math.max(0, Math.min(s.length - 1, i));
    pendingSlide = i;
    pendingUntil = Date.now() + 800;
    /* Decks' moveSlide: smooth, to the slide's start. A restore after
       Present or Export asks for instant instead. */
    s[i].scrollIntoView({ behavior: instant ? "instant" : "smooth", block: "start" });
    return i;
  };
  var zoom = 100;
  window.vwZoomValue = function () { return zoom; };
  function applyZoom(next) {
    var was = zoom;
    zoom = Math.max(100, Math.min(250, next));
    var r = document.querySelector("#result") || document.body;
    /* From the top left, not the top centre: scaling about the centre
       pushes the left half of a zoomed slide to negative x, where no
       scroll can reach it. The scroll is then moved by the same ratio
       about the middle of the screen, so the place being read stays
       put and every part of the slide can be panned to. */
    r.style.transformOrigin = "0 0";
    r.style.transform = zoom === 100 ? "" : "scale(" + zoom / 100 + ")";
    if (was !== zoom && was > 0) {
      var ratio = zoom / was;
      window.scrollTo(
        (window.scrollX + window.innerWidth / 2) * ratio - window.innerWidth / 2,
        (window.scrollY + window.innerHeight / 2) * ratio - window.innerHeight / 2);
    }
    if (window.vwZoomLabel) window.vwZoomLabel(Math.round(zoom));
    return zoom;
  }
  window.vwZoom = function (pct) { return applyZoom(pct || 100); };
  /* Decks' zoom buttons: 10 percent a step, 190ms, cubic ease-out. */
  var zoomFrame = 0;
  window.vwZoomStep = function (delta) {
    if (zoomFrame) cancelAnimationFrame(zoomFrame);
    var from = zoom, to = Math.max(100, Math.min(250, from + delta));
    var started = performance.now(), duration = 190;
    var animate = function (now) {
      var t = Math.min(1, (now - started) / duration);
      var eased = 1 - Math.pow(1 - t, 3);
      applyZoom(from + (to - from) * eased);
      if (t < 1) zoomFrame = requestAnimationFrame(animate); else zoomFrame = 0;
    };
    zoomFrame = requestAnimationFrame(animate);
    return to;
  };
  /* Everything the native control bar and header read, in one poll. */
  window.vwDeckState = function () {
    var list = slides();
    /* The label speaks for both zooms: the buttons' transform and a
       pinch, which the WebView owns and which narrows the visual
       viewport below the layout width. Decks' label went stale after
       a pinch; this one does not. zoom stays the buttons' own value,
       which is what Present and Export restore. */
    var vv = window.visualViewport;
    var pinch = vv && vv.width > 0 ? window.innerWidth / vv.width : 1;
    return JSON.stringify({
      at: list.length ? window.vwCurrentSlide() : 0,
      count: list.length,
      zoom: Math.round(zoom),
      label: Math.round(zoom * pinch),
      missing: document.querySelectorAll(".vw-missing").length
    });
  };

  /* The counter in normal view: "3 / 12" at the foot of the screen,
     following the scroll. Present mode has its own bar in the same place
     and Export draws the view, so the counter stands aside for both. */
  var counter = null;
  var exporting = false;
  var queued = false;
  function refreshCounter() {
    queued = false;
    var list = slides();
    if (!list.length || window.vwPresentActive || exporting || window.vwNativeControls) {
      if (counter) counter.style.display = "none";
      return;
    }
    if (!counter) {
      counter = document.createElement("div");
      counter.id = "vw-slide-counter";
      counter.setAttribute("aria-hidden", "true");
      var vv = window.visualViewport;
      var across = vv && vv.scale > 0 ? vv.width * vv.scale : 0;
      var s = across > 0 ? Math.max(1, Math.min(3, window.innerWidth / across)) : 1;
      counter.style.cssText =
        "position:fixed;right:" + 16 * s + "px;bottom:" + 16 * s + "px;z-index:9998;" +
        "padding:" + 8 * s + "px " + 14 * s + "px;border-radius:999px;" +
        "background:rgba(0,0,0,.65);color:#fff;font:500 " + 15 * s +
        "px Roboto,sans-serif;pointer-events:none";
      document.body.appendChild(counter);
    }
    counter.style.display = "";
    counter.textContent = (window.vwCurrentSlide() + 1) + " / " + list.length;
  }
  function queueCounter() {
    if (queued) return;
    queued = true;
    if (window.requestAnimationFrame) requestAnimationFrame(refreshCounter);
    else refreshCounter();
  }
  window.vwSlideCounterRefresh = refreshCounter;
  window.addEventListener("scroll", queueCounter, { passive: true });
  window.addEventListener("resize", queueCounter);
  /* Slides arrive after this script on every deck page, so look again until
     they are there; after that the scroll listener is enough. */
  var tries = 0;
  (function waitForSlides() {
    refreshCounter();
    if (!slides().length && tries++ < 75) setTimeout(waitForSlides, 400);
  })();

  /* Export stands the slide on the same black fit stage Present uses, as
     Decks' captureFullSlideToPdf does, so the whole slide is captured
     whatever its size or the zoom the deck was left at, and nothing of the
     deck around it. The app crops the stage's slide box out of the view. */
  var exportStage = null;
  var exportWrap = null;
  window.vwExportReady = false;
  window.vwExportShow = function (i) {
    exporting = true;
    window.vwExportReady = false;
    refreshCounter();
    var s = slides();
    if (exportStage) exportStage.remove();
    exportStage = exportWrap = null;
    if (!s[i] || !window.vwFitClone) return s.length;
    exportWrap = window.vwFitClone(s[i]);
    if (!exportWrap) return s.length;
    exportStage = document.createElement("div");
    exportStage.id = "vw-export-stage";
    exportStage.style.cssText =
      "position:fixed;inset:0;z-index:9998;background:#000;display:flex;" +
      "align-items:center;justify-content:center;overflow:hidden";
    exportStage.appendChild(exportWrap);
    document.body.appendChild(exportStage);
    /* Ready only once the stage has been drawn, two frames on, as Decks
       waits before capturing; the app polls this with a 15s timeout. */
    requestAnimationFrame(function () {
      requestAnimationFrame(function () { window.vwExportReady = true; });
    });
    return s.length;
  };
  window.vwExportDone = function () {
    exporting = false;
    window.vwExportReady = false;
    if (exportStage) exportStage.remove();
    exportStage = exportWrap = null;
    queueCounter();
  };
  /* Slide text runs for selectable PDF text: one run per word with its
     exact visual box, as Decks extracts them. A PPTXjs slide wraps its
     words in elements a tag list never named, and its renderer can shrink
     text with an autofit transform, so the computed font size is the
     design size, not the size on show. A Range rect is the true visual
     box, so the effective size is rect height x design size / line
     height, and the baseline sits at half-leading plus the font ascent
     inside that box. The app fits each word's width exactly, so the
     selection highlight lands on the visible word. x and w are fractions
     of the slide width; y, h, s (size) and b (baseline offset) are
     fractions of its height. Any failure returns an empty list: the
     image page still exports. */
  window.vwSlideText = function (i) {
    var s = exportWrap ? exportWrap.firstChild : slides()[i];
    if (!s) return "[]";
    var base = exportWrap ? exportWrap.getBoundingClientRect()
      : s.getBoundingClientRect();
    if (!(base.width > 0 && base.height > 0)) return "[]";
    var words = [];
    try {
      var measureCtx = document.createElement("canvas").getContext("2d");
      var walker = document.createTreeWalker(s, NodeFilter.SHOW_TEXT);
      var seen = {};
      var node;
      while ((node = walker.nextNode()) && words.length < 1200) {
        var raw = node.nodeValue || "";
        if (!raw.trim()) continue;
        var parent = node.parentElement;
        if (!parent) continue;
        var style = getComputedStyle(parent);
        if (style.display === "none" || style.visibility === "hidden") continue;
        var designSize = parseFloat(style.fontSize) || 16;
        var lineHeight = parseFloat(style.lineHeight);
        if (!lineHeight || isNaN(lineHeight)) lineHeight = designSize * 1.2;
        var ascentRatio = 0.8;
        try {
          measureCtx.font = style.fontStyle + " " + style.fontWeight + " " +
            designSize + "px " + style.fontFamily;
          var metrics = measureCtx.measureText("Ag");
          if (metrics.fontBoundingBoxAscent > 0) {
            ascentRatio = Math.min(1.2,
              Math.max(0.5, metrics.fontBoundingBoxAscent / designSize));
          }
        } catch (e) { /* keep the fallback ratio */ }
        var pattern = /\S+/g;
        var match;
        while ((match = pattern.exec(raw)) !== null && words.length < 1200) {
          var range = document.createRange();
          range.setStart(node, match.index);
          range.setEnd(node, match.index + match[0].length);
          var r = range.getBoundingClientRect();
          if (!(r.width > 0 && r.height > 0)) continue;
          if (r.right < base.left || r.left > base.right ||
              r.bottom < base.top || r.top > base.bottom) continue;
          var size = r.height * designSize / lineHeight;
          var baseline = (r.height - size) / 2 + ascentRatio * size;
          var word = {
            t: match[0],
            x: (r.left - base.left) / base.width,
            y: (r.top - base.top) / base.height,
            w: r.width / base.width,
            h: r.height / base.height,
            s: size / base.height,
            b: baseline / base.height
          };
          if (!(word.w > 0 && word.h > 0 && word.s > 0)) continue;
          var key = word.t + "|" + Math.round(word.x * base.width * 2) +
            "|" + Math.round(word.y * base.height * 2);
          if (seen[key]) continue;
          seen[key] = true;
          words.push(word);
        }
      }
    } catch (e) {
      return "[]";
    }
    /* Reading order for copy: cluster words into visual lines, lines
       top to bottom, words left to right. A word that is not last on
       its line carries sp, so the app draws a trailing space after it
       (not measured into its width) and copied text keeps its breaks. */
    var lines = [];
    words.forEach(function (word) {
      var line = null;
      for (var k = 0; k < lines.length; k++) {
        if (Math.abs(lines[k].top - word.y) <
            Math.max(2 / base.height, word.h * 0.5)) { line = lines[k]; break; }
      }
      if (line) line.words.push(word);
      else lines.push({ top: word.y, words: [word] });
    });
    lines.sort(function (a, b) { return a.top - b.top; });
    var runs = [];
    lines.forEach(function (line) {
      line.words.sort(function (a, b) { return a.x - b.x; });
      line.words.forEach(function (word, index) {
        if (index < line.words.length - 1) word.sp = 1;
        runs.push(word);
      });
    });
    return JSON.stringify(runs.slice(0, 1200));
  };
  window.vwSlideRect = function (i) {
    var s = exportWrap || slides()[i]; if (!s) return "";
    var r = s.getBoundingClientRect();
    return [r.left, r.top, r.width, r.height, window.innerWidth, window.innerHeight].join(",");
  };
})();
