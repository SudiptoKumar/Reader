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
      if (window.vwMdExtras) vwMdExtras(content);
      // Code reads left to right in a document of any language, unless the code
      // itself says otherwise.
      content.querySelectorAll("pre, code").forEach(function (el) {
        if (!el.hasAttribute("dir") && !el.parentElement.closest("pre[dir], code[dir]")) el.dir = "ltr";
      });
      return vwMath.draw(content).then(function () {
        content.dir = vwMostlyRightToLeft(proseText(content)) ? "rtl" : "ltr";
        vwStatusDone();
        vwSpot.keep(function () { return content; });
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
  var notes = {};
  txt = txt.replace(/^\[\^([^\]]+)\]:\s*(.+)$/gm, function (_, id, body) {
    notes[id] = body;
    return "";
  });
  var order = [];
  txt = txt.replace(/\[\^([^\]]+)\]/g, function (_, id) {
    if (!notes[id]) return "[^" + id + "]";
    if (order.indexOf(id) < 0) order.push(id);
    var n = order.indexOf(id) + 1;
    return '<sup><a href="#fn-' + n + '">' + n + "</a></sup>";
  });
  if (order.length) {
    txt += "\n\n---\n\n" + order.map(function (id, i) {
      return '<p id="fn-' + (i + 1) + '"><small>' + (i + 1) + ". " + notes[id] + "</small></p>";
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

/* Emoji shortcodes + mermaid fallback block (clean-room, offline). */
window.vwMdExtras = function (content) {
  var emoji = {smile:"😊",heart:"❤️",check:"✅",x:"❌",warning:"⚠️",star:"⭐",
    fire:"🔥",book:"📖",bulb:"💡",rocket:"🚀",tada:"🎉",thumbsup:"👍",
    pray:"🙏",eyes:"👀",memo:"📝",link:"🔗",lock:"🔒",key:"🔑"};
  function walk(node) {
    if (node.nodeType === 3) {
      node.textContent = node.textContent.replace(/:([a-z_]+):/g, function (m, k) {
        return emoji[k] || m;
      });
      return;
    }
    if (node.nodeType !== 1 || /CODE|PRE/.test(node.tagName)) return;
    Array.from(node.childNodes).forEach(walk);
  }
  content.querySelectorAll("code.language-mermaid").forEach(function (code) {
    var box = document.createElement("div");
    box.className = "vw-mermaid";
    box.style.cssText = "border:1px solid #8884;border-radius:8px;padding:12px;white-space:pre-wrap;font-family:monospace";
    box.textContent = "Diagram\n" + code.textContent;
    code.closest("pre").replaceWith(box);
  });
  walk(content);
};
