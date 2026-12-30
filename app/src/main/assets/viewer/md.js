/* Nothing is read below marked's floor. The card is already up, and the library in the
   head either did not parse, below Chromium 84, or would fail on its first document,
   below 93: issue #31, where this said "marked is not defined" instead. See
   vwWebViewTooOld in app.js. */
if (!vwWebViewTooOld("Markdown files")) {
  vwFetchDoc("text")
    .then(function (txt) {
      marked.use(vwMath.extension);
      var prepared = vwMdPrepare(txt);
      var html = marked.parse(prepared.text, { gfm: true, breaks: false });
      if (prepared.front) html = prepared.front + html;
      var content = document.getElementById("content");
      DOMPurify.addHook("uponSanitizeAttribute", notAHook);
      content.innerHTML = DOMPurify.sanitize(html, PURIFY);
      pointPicturesBeside(content);
      markToDos(content);
      vwMdEnhance(content);
      vwMdLinks(content);
      vwMdReading(content);
      if (window.vwMdExtras) vwMdExtras(content);
      // Code reads left to right in a document of any language, unless the code
      // itself says otherwise.
      content.querySelectorAll("pre, code").forEach(function (el) {
        if (!el.hasAttribute("dir") && !el.parentElement.closest("pre[dir], code[dir]")) el.dir = "ltr";
      });
      return Promise.all([vwMath.draw(content), vwMermaid.draw(content)]).then(function () {
        content.dir = vwMostlyRightToLeft(proseText(content)) ? "rtl" : "ltr";
        vwStatusDone();
        vwSpot.keep(function () { return content; });
        vwMdAnchor(content);
      });
    })
    .catch(function (e) { vwOpenFailed("Could not render this Markdown file", String(e)); });
}

/* The file's HTML shares the page with Reader's card and title bar, so it may not bring a
   stylesheet. Nor may it name an element as one of Reader's own hooks, such as vwFindParts:
   the browser answers that name with the element wherever the page has set none. Other ids
   stay, since a link to a place in the file goes by them. */
var PURIFY = { FORBID_TAGS: ["style"] };
function notAHook(node, data) {
  if ((data.attrName === "id" || data.attrName === "name") && /^vw/i.test(data.attrValue)) data.keepAttr = false;
}

/* GitHub shows one of a light and a dark logo, by these endings; md.html hides the other. The
   pictures are then pointed beside the file, which app.js does for the HTML page too. */
function pointPicturesBeside(root) {
  root.querySelectorAll("img[src]").forEach(function (img) {
    var only = /#gh-(dark|light)-mode-only$/.exec(img.getAttribute("src"));
    if (only) img.setAttribute("data-vw-only", only[1]);
  });
  vwPointPicturesBeside(root);
}

/* A to-do item, which md.html draws with its checkbox in place of the bullet, as GitHub does (#89).
   marked puts the box first in the item, or first in its first paragraph when the list is loose. */
function markToDos(root) {
  root.querySelectorAll("li > input[type=checkbox]:first-child, li > p:first-child > input[type=checkbox]:first-child")
    .forEach(function (box) {
      if (!box.previousSibling) box.closest("li").classList.add("vw-todo");
    });
}

/* The text that decides the document's direction, up to VW_DIRECTION_SAMPLE characters of it.
   Code is left out, since it is mostly Latin whatever language surrounds it, and so is anything
   the author gave its own dir, as that part keeps its direction anyway. */
function proseText(root) {
  var walk = document.createTreeWalker(root, NodeFilter.SHOW_TEXT), node, parts = [], length = 0;
  while (length < VW_DIRECTION_SAMPLE && (node = walk.nextNode())) {
    if (!node.parentElement.closest("[dir]")) {
      parts.push(node.data);
      length += node.data.length;
    }
  }
  return parts.join("").slice(0, VW_DIRECTION_SAMPLE);
}

/* read.me parity pack, fresh logic: YAML frontmatter as a styled block,
   ==highlight==, GitHub callouts, footnotes, code colours with copy buttons,
   and a contents list from the headings. */
function vwMdPrepare(txt) {
  var front = "";
  var m = /^---\n([\s\S]*?)\n---\n?/.exec(txt);
  if (m) {
    txt = txt.slice(m[0].length);
    front = '<pre class="vw-frontmatter">' +
      m[1].replace(/&/g, "&amp;").replace(/</g, "&lt;") + "</pre>";
  }
  txt = txt.replace(/==([^=\n]+)==/g, "<mark>$1</mark>");
  /* Row 21: bare [[note]] and [[note|label]] links open the note beside this file. */
  txt = txt.replace(/\[\[([^\]|#]+)(?:#([^\]|]+))?(?:\|([^\]]+))?\]\]/g,
    function (_, note, anchor, label) {
      var target = note.trim();
      if (!/\.(md|markdown|mdx|mkd)$/i.test(target)) target += ".md";
      if (anchor) target += "#" + anchor.trim().toLowerCase().replace(/\s+/g, "-");
      return "[" + (label || note.trim()) + "](" + target.replace(/\s/g, "%20") + ")";
    });
  var notes = {};
  /* Footnote definitions, with indented continuation lines (row 15). */
  txt = txt.replace(/^\[\^([^\]]+)\]:\s*(.+(?:\n[ \t]+.+)*)$/gm, function (_, id, body) {
    notes[id] = body.replace(/\n[ \t]+/g, " ");
    return "";
  });
  var order = [];
  txt = txt.replace(/\[\^([^\]]+)\]/g, function (_, id) {
    if (!notes[id]) return "[^" + id + "]";
    if (order.indexOf(id) < 0) order.push(id);
    var n = order.indexOf(id) + 1;
    return '<sup><a id="fnref-' + n + '" class="vw-footnote-ref" href="#fn-' + n + '">' + n + "</a></sup>";
  });
  if (order.length) {
    txt += "\n\n---\n\n" + order.map(function (id, i) {
      return '<p id="fn-' + (i + 1) + '"><small>' + (i + 1) + ". " + notes[id] +
        ' <a class="vw-footnote-back" href="#fnref-' + (i + 1) + '">\u21a9</a></small></p>';
    }).join("\n");
  }
  return { text: txt, front: front };
}

var vwMdHeadings = [];
var vwMdContentsSaid = "";
var vwMdContentsKept = [];
window.vwPageCommand = function (msg) {
  if (msg.charAt(0) !== "e") return;
  var entry = vwContentsEntry(vwMdContentsKept, msg);
  var head = entry && vwMdHeadings[entry.place - 1];
  if (head) head.scrollIntoView();
};
window.vwPortReady = function () {
  if (vwMdContentsSaid && window.vwFind) vwFind.post(vwMdContentsSaid);
};

function vwMdEnhance(content) {
  content.querySelectorAll("blockquote").forEach(function (quote) {
    var first = quote.querySelector("p");
    var m = first && /^\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*/.exec(first.textContent);
    if (!m) return;
    quote.classList.add("vw-callout", "vw-callout-" + m[1].toLowerCase());
    first.textContent = first.textContent.replace(m[0], "");
    var label = document.createElement("strong");
    label.textContent = m[1].charAt(0) + m[1].slice(1).toLowerCase();
    quote.insertBefore(label, quote.firstChild);
  });
  content.querySelectorAll("pre code").forEach(function (code) {
    var lang = (code.className.match(/language-([\w-]+)/) || [])[1];
    if (window.hljs && lang && hljs.getLanguage(lang)) {
      try { code.innerHTML = hljs.highlight(code.textContent, { language: lang, ignoreIllegals: true }).value; } catch (e) {}
    }
    var pre = code.closest("pre");
    if (!pre || pre.querySelector(".vw-copy-code")) return;
    if (lang) {
      var label = document.createElement("span");
      label.className = "vw-code-lang";
      label.textContent = lang;
      pre.classList.add("vw-has-lang");
      pre.appendChild(label);
    }
    var button = document.createElement("button");
    button.type = "button";
    button.className = "vw-copy-code";
    button.textContent = "Copy";
    button.addEventListener("click", function () {
      var text = code.textContent;
      if (navigator.clipboard) navigator.clipboard.writeText(text);
      button.textContent = "Copied";
      setTimeout(function () { button.textContent = "Copy"; }, 1500);
    });
    pre.appendChild(button);
  });
  vwMdHeadings = Array.from(content.querySelectorAll("h1,h2,h3,h4,h5,h6"));
  if (vwMdHeadings.length > 1) {
    var top = Math.min.apply(null, vwMdHeadings.map(function (h) { return Number(h.tagName[1]); }));
    var sent = vwContents(vwMdHeadings.map(function (h, i) {
      return { depth: Number(h.tagName[1]) - top, place: i + 1, title: h.textContent };
    }));
    vwMdContentsSaid = sent.message;
    vwMdContentsKept = sent.kept;
    if (vwMdContentsSaid && window.vwFind) vwFind.post(vwMdContentsSaid);
  }
}

/* Emoji shortcodes (clean-room, offline). Mermaid blocks are drawn by md-mermaid.js. */
window.vwMdExtras = function (content) {
  var emoji = window.VW_EMOJI || {};
  function walk(node) {
    if (node.nodeType === 3) {
      node.textContent = node.textContent.replace(/:([a-z0-9_+-]+):/g, function (m, k) {
        return emoji[k] || m;
      });
      return;
    }
    if (node.nodeType !== 1 || /CODE|PRE/.test(node.tagName)) return;
    Array.from(node.childNodes).forEach(walk);
  }
  walk(content);
};

/* A link to another Markdown file beside this one, such as [next](guide/start.md)
   or [up](../README.md#install). The app opens that file in a viewer of its own
   (PortMessage.MdLink), so Back comes back here. Only a relative path ending in
   a Markdown extension is taken: a website, a mail address and a jump within
   this page keep the behaviour they already had, and any other relative file
   stays plain navigation the app refuses, as before. The path is checked again
   in the app, against the folder this file was opened from. */
var VW_MD_LINK = /^(?![a-z][a-z0-9+.-]*:)(?!\/\/)(?!\/)([^?#]+\.(?:md|markdown|mdx|mkd))(?:[?#].*)?$/i;
function vwMdLinks(content) {
  content.querySelectorAll("a[href]").forEach(function (link) {
    var href = link.getAttribute("href") || "";
    if (!VW_MD_LINK.test(href.trim())) return;
    link.classList.add("vw-md-link");
    link.addEventListener("click", function (event) {
      event.preventDefault();
      vwTellApp("mdlink " + encodeURIComponent(href.trim()));
    });
  });
}

/* Headings get GitHub-style ids where the file gave them none, so a link to
   other.md#install, or to #install in this file, lands on the heading. */
function vwMdHeadingIds(content) {
  var seen = {};
  content.querySelectorAll("h1,h2,h3,h4,h5,h6").forEach(function (head) {
    if (head.id) { seen[head.id] = true; return; }
    var slug = head.textContent.trim().toLowerCase()
      .replace(/[^\p{L}\p{N} _-]/gu, "")
      .replace(/ /g, "-");
    if (!slug) return;
    var id = slug, n = 0;
    while (seen[id]) { n += 1; id = slug + "-" + n; }
    seen[id] = true;
    head.id = id;
  });
}

function vwMdAnchor(content) {
  vwMdHeadingIds(content);
  var anchor = vwParams.get("anchor");
  if (!anchor) return;
  var target = document.getElementById(anchor) ||
    content.querySelector('a[name="' + CSS.escape(anchor) + '"]');
  if (target) target.scrollIntoView();
}

/* Rows 15/21/23/25/50/51: footnote sheet, anchor offer bar, wrap and font
   settings, pinch-to-font-size and jump top/bottom for Markdown. */
function vwMdReading(content) {
  if (vwParams.get("wrap") === "0") document.body.classList.add("vw-nowrap");
  if (vwParams.get("amoled") === "1") document.body.classList.add("vw-amoled");
  var font = vwParams.get("font");
  if (font === "book" || font === "modern") {
    document.body.classList.add("vw-font-" + font);
  }
  content.querySelectorAll("a.vw-footnote-ref").forEach(function (link) {
    link.addEventListener("click", function (event) {
      event.preventDefault();
      var target = document.getElementById(link.getAttribute("href").slice(1));
      if (!target) return;
      var old = document.getElementById("vw-footnote-sheet");
      if (old) old.remove();
      var sheet = document.createElement("div");
      sheet.id = "vw-footnote-sheet";
      sheet.setAttribute("role", "dialog");
      var close = document.createElement("button");
      close.type = "button";
      close.textContent = "Close";
      close.addEventListener("click", function () { sheet.remove(); });
      var body = document.createElement("div");
      body.textContent = target.textContent.replace(/\u21a9\s*$/, "");
      sheet.appendChild(close);
      sheet.appendChild(body);
      document.body.appendChild(sheet);
    });
  });
  /* Anchor links offer a jump bar instead of jumping unseen (row 21). */
  content.querySelectorAll('a[href^="#"]').forEach(function (link) {
    if (link.classList.contains("vw-footnote-ref") ||
        link.classList.contains("vw-footnote-back")) return;
    link.addEventListener("click", function (event) {
      var id = link.getAttribute("href").slice(1);
      var target = id && document.getElementById(id);
      if (!target) return;
      event.preventDefault();
      var old = document.getElementById("vw-anchor-bar");
      if (old) old.remove();
      var bar = document.createElement("div");
      bar.id = "vw-anchor-bar";
      var words = document.createElement("span");
      words.textContent = "Jump to " + (target.textContent || id).trim().slice(0, 60) + "?";
      words.style.flex = "1";
      var go = document.createElement("button");
      go.type = "button";
      go.textContent = "Jump";
      go.addEventListener("click", function () {
        bar.remove();
        target.scrollIntoView({ behavior: "smooth" });
      });
      var stay = document.createElement("button");
      stay.type = "button";
      stay.textContent = "Stay";
      stay.addEventListener("click", function () { bar.remove(); });
      bar.appendChild(words);
      bar.appendChild(go);
      bar.appendChild(stay);
      document.body.appendChild(bar);
      setTimeout(function () { bar.remove(); }, 6000);
    });
  });
  /* Jump top/bottom (row 25). */
  var jump = document.createElement("div");
  jump.id = "vw-jump";
  [["\u2191", "Jump to top", 0], ["\u2193", "Jump to bottom", -1]].forEach(function (spec) {
    var button = document.createElement("button");
    button.type = "button";
    button.textContent = spec[0];
    button.setAttribute("aria-label", spec[1]);
    button.addEventListener("click", function () {
      window.scrollTo({
        top: spec[2] === 0 ? 0 : document.body.scrollHeight,
        behavior: "smooth"
      });
    });
    jump.appendChild(button);
  });
  document.body.appendChild(jump);
  /* Pinch changes the reading font size, 0.85x to 1.6x (row 25), the same
     scale the text-size setting uses. Two fingers only; one finger scrolls. */
  var pinchStart = 0;
  var fontScale = 1;
  var baseSize = 15;
  document.addEventListener("touchstart", function (event) {
    if (event.touches.length === 2) {
      var dx = event.touches[0].clientX - event.touches[1].clientX;
      var dy = event.touches[0].clientY - event.touches[1].clientY;
      pinchStart = Math.hypot(dx, dy);
    }
  }, { passive: true });
  document.addEventListener("touchmove", function (event) {
    if (event.touches.length !== 2 || !pinchStart) return;
    var dx = event.touches[0].clientX - event.touches[1].clientX;
    var dy = event.touches[0].clientY - event.touches[1].clientY;
    var scale = Math.hypot(dx, dy) / pinchStart;
    var next = Math.min(1.6, Math.max(0.85, fontScale * scale));
    content.style.fontSize = (baseSize * next) + "px";
    event.preventDefault();
  }, { passive: false });
  document.addEventListener("touchend", function (event) {
    if (event.touches.length < 2 && pinchStart) {
      fontScale = Math.min(1.6, Math.max(0.85,
        (parseFloat(content.style.fontSize) || baseSize) / baseSize));
      pinchStart = 0;
    }
  }, { passive: true });
}
