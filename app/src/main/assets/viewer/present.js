/* Present mode, Decks and PDF Viewer parity: one slide or page at a time,
   full screen, tap or swipe for next and previous, counter shown, double tap
   or the Exit button leaves. Works on PPTXjs slides (.slide) and PDF pages
   (.pg). The app turns landscape on for slides and restores it on exit. */
(function () {
  var items = [];
  var at = 0;
  var bar = null;
  var on = false;

  function collect() {
    items = Array.from(document.querySelectorAll("#result .slide, .pg"));
    return items.length;
  }

  function show() {
    items.forEach(function (el, i) {
      el.style.display = i === at ? "" : "none";
      if (i === at) el.scrollIntoView({ block: "center" });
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
    at = Math.max(0, Math.min(items.length - 1, start || 0));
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
