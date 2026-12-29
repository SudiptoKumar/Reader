/* Present mode, Decks and PDF Viewer parity: one slide or page at a time,
   full screen, tap or swipe for next and previous, counter shown, double tap
   or the Exit button leaves. Works on PPTXjs slides (.slide), the slide
   sections of a legacy PowerPoint or OpenDocument outline (.vw-slide) and
   PDF pages (.pg). The app turns landscape on for slides and restores it
   on exit. */
(function () {
  var items = [];
  var at = 0;
  var bar = null;
  var on = false;

  function collect() {
    items = Array.from(document.querySelectorAll("#result .slide, .vw-slide, .pg"));
    return items.length;
  }

  function show() {
    items.forEach(function (el, i) {
      el.style.display = i === at ? "" : "none";
      if (i === at) {
        var tall = el.getBoundingClientRect().height > window.innerHeight;
        el.scrollIntoView({ block: tall ? "start" : "center" });
      }
    });
    if (bar) bar.textContent = (at + 1) + " / " + items.length + "   Exit";
  }

  function step(delta) {
    at = Math.max(0, Math.min(items.length - 1, at + delta));
    show();
  }

  window.vwPresent = function (start) {
    if (!collect()) return 0;
    on = true;
    window.vwPresentActive = true;
    at = (start === undefined || start === null || start < 0) ? (window.vwCurrentSlide ? window.vwCurrentSlide() : 0) : Math.max(0, Math.min(items.length - 1, start));
    document.body.style.background = "#000";
    if (!bar) {
      bar = document.createElement("button");
      bar.type = "button";
      bar.style.cssText =
        "position:fixed;right:16px;bottom:16px;z-index:9999;padding:10px 16px;" +
        "border:0;border-radius:999px;background:rgba(0,0,0,.65);color:#fff;" +
        "font:500 15px Roboto,sans-serif";
      bar.addEventListener("click", function (e) {
        e.stopPropagation();
        window.vwPresentExit();
      });
      document.body.appendChild(bar);
    }
    bar.style.display = "";
    if (window.vwSlideCounterRefresh) window.vwSlideCounterRefresh();
    show();
    return items.length;
  };

  window.vwPresentExit = function () {
    if (!on) return;
    on = false;
    window.vwPresentActive = false;
    items.forEach(function (el) { el.style.display = ""; });
    document.body.style.background = "";
    if (bar) bar.style.display = "none";
    if (window.vwReapplyPageMode) window.vwReapplyPageMode();
    if (window.vwSlideCounterRefresh) window.vwSlideCounterRefresh();
    // the app polls vwPresentActive and restores orientation
  };

  var touchX = null;
  var suppressClickUntil = 0;
  document.addEventListener("touchstart", function (e) {
    if (on) touchX = e.changedTouches[0].clientX;
  }, true);
  document.addEventListener("touchend", function (e) {
    if (!on || touchX === null) return;
    var dx = e.changedTouches[0].clientX - touchX;
    touchX = null;
    if (Math.abs(dx) > 60) {
      suppressClickUntil = Date.now() + 400;
      step(dx < 0 ? 1 : -1);
    }
  }, true);
  document.addEventListener("click", function (e) {
    if (!on || e.target === bar) return;
    if (Date.now() < suppressClickUntil) return;
    if (e.target.closest && e.target.closest("a,button,input,select,textarea")) return;
    step(e.clientX > window.innerWidth / 3 ? 1 : -1);
  }, true);
  document.addEventListener("dblclick", function () {
    if (on) {
      suppressClickUntil = Date.now() + 400;
      window.vwPresentExit();
    }
  }, true);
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
  window.vwCurrentSlide = function () {
    var list = slides();
    if (!list.length) return 0;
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
  function scrollToSlide(el) {
    var tall = el.getBoundingClientRect().height > window.innerHeight;
    el.scrollIntoView({ block: tall ? "start" : "center" });
  }
  window.vwGoSlide = function (i) {
    var s = slides(); if (!s.length) return 0;
    i = Math.max(0, Math.min(s.length - 1, i));
    scrollToSlide(s[i]);
    return i;
  };
  var zoom = 100;
  window.vwZoom = function (pct) {
    zoom = Math.max(50, Math.min(300, pct || 100));
    var r = document.querySelector("#result") || document.body;
    r.style.transformOrigin = "top center";
    r.style.transform = zoom === 100 ? "" : "scale(" + zoom / 100 + ")";
    return zoom;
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
    if (!list.length || window.vwPresentActive || exporting) {
      if (counter) counter.style.display = "none";
      return;
    }
    if (!counter) {
      counter = document.createElement("div");
      counter.id = "vw-slide-counter";
      counter.setAttribute("aria-hidden", "true");
      counter.style.cssText =
        "position:fixed;right:16px;bottom:16px;z-index:9998;padding:8px 14px;" +
        "border-radius:999px;background:rgba(0,0,0,.65);color:#fff;" +
        "font:500 15px Roboto,sans-serif;pointer-events:none";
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

  window.vwExportShow = function (i) {
    exporting = true;
    refreshCounter();
    var s = slides();
    s.forEach(function (el, j) { el.style.display = j === i ? "" : "none"; });
    if (s[i]) scrollToSlide(s[i]);
    return s.length;
  };
  window.vwExportDone = function () {
    exporting = false;
    slides().forEach(function (el) { el.style.display = ""; });
    queueCounter();
  };
  /* Slide text lines with rects relative to the slide, for selectable PDF text. */
  window.vwSlideText = function (i) {
    var s = slides()[i]; if (!s) return "[]";
    var base = s.getBoundingClientRect(), out = [];
    s.querySelectorAll("div,span,p,li,td,th,h1,h2,h3").forEach(function (el) {
      var t = (el.innerText || "").trim();
      if (!t || Array.from(el.children).some(function(c){return (c.innerText||'').trim();})) return;
      var r = el.getBoundingClientRect();
      if (r.width < 4 || r.height < 4) return;
      out.push({ t: t.slice(0, 300), x: (r.left - base.left) / base.width,
        y: (r.top - base.top) / base.height, w: r.width / base.width,
        h: r.height / base.height });
    });
    return JSON.stringify(out.slice(0, 200));
  };
  window.vwSlideRect = function (i) {
    var s = slides()[i]; if (!s) return "";
    var r = s.getBoundingClientRect();
    return [r.left, r.top, r.width, r.height, window.innerWidth, window.innerHeight].join(",");
  };
})();
