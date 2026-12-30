"use strict";

/*
 * Mermaid diagrams in Markdown (```mermaid blocks), drawn by the bundled
 * Mermaid library (MIT, lib/mermaid.min.js, 2.7 MB, about 0.79 MB in the
 * APK). It is loaded only for a file that has a diagram, as KaTeX is for a
 * file that has a formula, so other Markdown pays nothing for it at runtime.
 *
 * securityLevel "strict" is Mermaid's own sanitising mode: labels are
 * encoded, click bindings and links in the diagram are not honoured. The
 * SVG it returns is still cleaned here before it goes on the page, since
 * the diagram text came from the file. A diagram Mermaid cannot read, or
 * one past the size limits below, keeps its source on show instead, and
 * every drawn diagram has a Source button that swaps back to it.
 */
var vwMermaid = (function () {
  var MAX_SOURCE = 200000;
  var MAX_DIAGRAMS = 50;
  var loading = null;
  var counter = 0;

  function load() {
    if (window.mermaid) return Promise.resolve();
    if (loading) return loading;
    loading = new Promise(function (resolve, reject) {
      var js = document.createElement("script");
      js.src = "lib/mermaid.min.js";
      js.onload = resolve;
      js.onerror = reject;
      document.head.appendChild(js);
    });
    return loading;
  }

  /* Takes script, handlers and javascript: links out of Mermaid's SVG. */
  function clean(box) {
    box.querySelectorAll("script, iframe, object, embed, form").forEach(function (el) {
      el.remove();
    });
    box.querySelectorAll("*").forEach(function (el) {
      Array.from(el.attributes || []).forEach(function (attr) {
        var name = attr.name.toLowerCase();
        if (name.indexOf("on") === 0) el.removeAttribute(attr.name);
        if ((name === "href" || name === "xlink:href") &&
            /^\s*(javascript|data|vbscript):/i.test(attr.value)) {
          el.removeAttribute(attr.name);
        }
      });
    });
  }

  function figureFor(code) {
    var source = code.textContent.replace(/\n$/, "");
    var figure = document.createElement("figure");
    figure.className = "vw-mermaid";
    figure.dir = "ltr";
    figure.setAttribute("aria-label", "Diagram");

    var bar = document.createElement("div");
    bar.className = "vw-mermaid-bar";
    var label = document.createElement("span");
    label.textContent = "Diagram";
    var toggle = document.createElement("button");
    toggle.type = "button";
    toggle.className = "vw-mermaid-toggle";
    toggle.textContent = "Source";
    toggle.setAttribute("aria-pressed", "false");
    bar.appendChild(label);
    bar.appendChild(toggle);

    var diagram = document.createElement("div");
    diagram.className = "vw-mermaid-diagram";
    var pre = document.createElement("pre");
    pre.className = "vw-mermaid-source";
    var sourceCode = document.createElement("code");
    sourceCode.textContent = source;
    pre.appendChild(sourceCode);
    pre.hidden = true;

    diagram.addEventListener("click", function () {
      var svg = diagram.querySelector("svg");
      if (!svg) return;
      var zoom = document.createElement("div");
      zoom.id = "vw-diagram-zoom";
      var inner = document.createElement("div");
      inner.className = "vw-zoom-inner";
      var copy = svg.cloneNode(true);
      copy.style.width = "200%";
      inner.appendChild(copy);
      var close = document.createElement("button");
      close.type = "button";
      close.textContent = "Close";
      close.addEventListener("click", function () { zoom.remove(); });
      zoom.appendChild(inner);
      zoom.appendChild(close);
      document.body.appendChild(zoom);
    });
    toggle.addEventListener("click", function () {
      var showSource = pre.hidden;
      pre.hidden = !showSource;
      diagram.hidden = showSource;
      toggle.textContent = showSource ? "Diagram" : "Source";
      toggle.setAttribute("aria-pressed", showSource ? "true" : "false");
    });

    figure.appendChild(bar);
    figure.appendChild(diagram);
    figure.appendChild(pre);
    code.closest("pre").replaceWith(figure);
    return { figure: figure, diagram: diagram, pre: pre, toggle: toggle, source: source };
  }

  function showSource(item, note) {
    item.diagram.hidden = true;
    item.pre.hidden = false;
    item.toggle.textContent = "Diagram";
    item.toggle.setAttribute("aria-pressed", "true");
    item.toggle.disabled = true;
    if (note) {
      var p = document.createElement("p");
      p.className = "vw-mermaid-note";
      p.textContent = note;
      item.figure.insertBefore(p, item.pre);
    }
  }

  function draw(root) {
    var codes = Array.from(root.querySelectorAll("code.language-mermaid"));
    if (!codes.length) return Promise.resolve();
    var items = codes.map(figureFor);
    var drawable = items.filter(function (item, i) {
      if (i >= MAX_DIAGRAMS || item.source.length > MAX_SOURCE) {
        showSource(item, "This diagram is too large to draw here. Its source is shown.");
        return false;
      }
      return true;
    });
    if (!drawable.length) return Promise.resolve();
    return load().then(function () {
      var dark = window.matchMedia &&
        window.matchMedia("(prefers-color-scheme: dark)").matches;
      document.body.classList.toggle("vw-print-invert-diagrams", !!dark);
      window.mermaid.initialize({
        startOnLoad: false,
        securityLevel: "strict",
        // A diagram that cannot be read keeps its source; Mermaid's own
        // error picture would otherwise be left at the foot of the page.
        suppressErrorRendering: true,
        theme: dark ? "dark" : "default",
        fontFamily: "inherit",
        flowchart: { useMaxWidth: true },
        sequence: { useMaxWidth: true }
      });
      var chain = Promise.resolve();
      drawable.forEach(function (item) {
        chain = chain.then(function () {
          counter += 1;
          return window.mermaid.render("vw-mermaid-" + counter, item.source)
            .then(function (result) {
              item.diagram.innerHTML = result.svg;
              clean(item.diagram);
              var svg = item.diagram.querySelector("svg");
              if (svg) {
                svg.setAttribute("role", "img");
                svg.setAttribute("aria-label", "Diagram");
                svg.removeAttribute("height");
                svg.style.maxWidth = "100%";
                svg.style.height = "auto";
              }
            })
            .catch(function () {
              showSource(item, "This diagram could not be drawn. Its source is shown.");
            });
        });
      });
      return chain;
    }, function () {
      drawable.forEach(function (item) {
        showSource(item, "The diagram renderer could not be loaded. Its source is shown.");
      });
    });
  }

  return { draw: draw };
})();
