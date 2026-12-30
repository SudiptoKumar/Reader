"use strict";

/*
 * A web page saved as a file, .html or .htm, drawn as a browser draws it but with nothing in it
 * that runs or reaches out. Issue #93.
 *
 * DOMPurify, which the Markdown and book pages already carry, takes out script, event handlers,
 * frames and embedded objects. The page is drawn in a shadow tree, as a book's chapter is, so
 * that its stylesheets style it and nothing of Reader's around it: the card, the search
 * highlights and the room left for the title bar. The page's policy still refuses anything from
 * off the phone, and Reader has no internet permission besides, so a picture or a font the page
 * names on a website is not drawn. One named by a path from the file's own folder is, when the
 * file was opened from a folder added in Reader, as a Markdown file's pictures are.
 *
 * A link to a website, an email address or a phone number is kept, and a tap on it is offered
 * to the reader by the app, as in the other documents (#91). A link within the page scrolls to
 * its place, and a link to another file is plain text.
 */
(function () {
  /*
   * What DOMPurify takes out beyond its own list. Stylesheets are read before it runs and put in
   * the shadow tree as they are; a linked one names a file Reader was not given. The rest would
   * load another page or a plugin, or change where addresses lead. Forms stay, to look as they
   * do, and send nothing: form-action is 'none'.
   */
  var PURIFY = {
    RETURN_DOM_FRAGMENT: true,
    // An id named "title" or "forms" is safe in a shadow tree: see the note in epub.js
    SANITIZE_DOM: false,
    FORBID_TAGS: ["style", "link", "meta", "base", "iframe", "frame", "frameset", "object",
      "embed", "portal"],
    FORBID_ATTR: ["ping", "action", "formaction", "autofocus"]
  };

  /* The attributes of the page's own html and body elements that are kept on the copies. */
  var OWN = ["class", "id", "dir", "lang", "style", "bgcolor", "text"];

  /*
   * Under the page's stylesheets, which may overrule any of it. all: initial keeps Reader's own
   * font and colours from being inherited, so a page that sets none looks as it would in a
   * browser. The search highlights are here because a shadow tree does not see the page's.
   */
  var BASE_CSS = [
    ":host { all: initial; display: block; color-scheme: light; color: #000000; }",
    "html, body { display: block; }",
    "body { margin: 8px; }",
    "img, video { max-width: 100%; height: auto; }",
    "::highlight(vw-find) { background-color: rgba(255, 213, 79, 0.45); }",
    "::highlight(vw-find-active) { background-color: rgba(255, 145, 0, 0.62); }"
  ].join("\n");

  /* How far into the file a <meta charset> is looked for, as a browser looks */
  var PRESCAN_BYTES = 1024;

  /*
   * The encoding a page is read in: its byte order mark, else what its own meta element says,
   * else the code page Reader guessed (TextEncoding.kt), else UTF-8.
   */
  function encodingOf(bytes, guessed) {
    if (bytes.length >= 3 && bytes[0] === 0xEF && bytes[1] === 0xBB && bytes[2] === 0xBF) return "utf-8";
    var marked = vwEncodingOf(bytes, null);
    if (marked !== "utf-8") return marked;
    var head = "";
    for (var i = 0; i < Math.min(bytes.length, PRESCAN_BYTES); i++) head += String.fromCharCode(bytes[i]);
    var said = /<meta[^>]*?charset\s*=\s*["']?\s*([\w.:-]+)/i.exec(head);
    if (said) {
      var label = said[1].toLowerCase();
      // A page saved as UTF-16 that says so is read by its mark above; one with no mark is not
      // really UTF-16, as a browser also decides
      if (label.indexOf("utf-16") !== 0) {
        try {
          new TextDecoder(label);
          return label;
        } catch (e) { /* a name this engine does not know: fall through to the guess */ }
      }
    }
    return guessed || "utf-8";
  }

  function read() {
    return fetch(vwDocUrl() + "?encoding=guess").then(function (r) {
      if (!r.ok) throw new Error("Could not read the file (HTTP " + r.status + ")");
      var guessed = r.headers.get("X-Reader-Encoding");
      return r.arrayBuffer().then(function (buf) { return vwShowBusy(buf, buf.byteLength); })
        .then(function (buf) {
          var bytes = new Uint8Array(buf);
          return vwDecoder(encodingOf(bytes, guessed)).decode(bytes);
        });
    });
  }

  /* A copy of [from], the page's html or body element, as [tag] with the attributes in OWN. */
  function own(tag, from) {
    var el = document.createElement(tag);
    if (!from) return el;
    OWN.forEach(function (name) {
      var value = from.getAttribute(name);
      if (value !== null) el.setAttribute(name, value);
    });
    return el;
  }

  /*
   * The colour behind the page, put behind the whole screen as a browser puts it, from the body
   * or else the html element. Where neither sets one the screen stays white.
   */
  function paintGround(html, body) {
    [body, html].some(function (el) {
      var ground = getComputedStyle(el).backgroundColor;
      if (!ground || ground === "transparent" || /^rgba\(.*,\s*0\)$/.test(ground)) return false;
      document.body.style.background = ground;
      return true;
    });
  }

  /* A link within the page, to an id or to an anchor's name, scrolls to it in the shadow tree */
  function followWithin(shadow, event) {
    var link = event.target.closest ? event.target.closest("a[href], a[*|href]") : null;
    if (!link) return;
    var href = vwLinkAddress(link);
    if (href.charAt(0) !== "#") return;
    event.preventDefault();
    var id = href.slice(1);
    try { id = decodeURIComponent(id); } catch (ignored) { /* a bare percent sign, as written */ }
    if (!id) return window.scrollTo(0, 0);
    var to = shadow.getElementById(id) || shadow.querySelector('a[name="' + CSS.escape(id) + '"]');
    if (to) to.scrollIntoView();
    // The top of the page wherever nothing in it is called that, as in a browser
    else if (id.toLowerCase() === "top") window.scrollTo(0, 0);
  }

  function draw(source) {
    var doc = new DOMParser().parseFromString(source, "text/html");
    var styles = [];
    doc.querySelectorAll("style").forEach(function (el) {
      styles.push({ css: el.textContent, media: el.media });
      el.remove();
    });

    var host = document.getElementById("content");
    var shadow = host.attachShadow({ mode: "open" });
    var sheet = document.createElement("style");
    sheet.textContent = BASE_CSS;
    shadow.appendChild(sheet);
    styles.forEach(function (style) {
      var el = document.createElement("style");
      el.media = style.media;
      el.textContent = style.css;
      shadow.appendChild(el);
    });

    var html = own("html", doc.documentElement);
    var body = own("body", doc.body);
    var content = DOMPurify.sanitize(doc.body, PURIFY);
    vwDisarmLinks(content);
    vwPointPicturesBeside(content);
    body.appendChild(content);
    html.appendChild(body);
    shadow.appendChild(html);

    shadow.addEventListener("click", function (e) { followWithin(shadow, e); });
    shadow.addEventListener("submit", function (e) { e.preventDefault(); });
    paintGround(html, body);

    // The one part find.js searches, which it cannot reach through the shadow tree by itself
    window.vwFindParts = {
      count: function () { return 1; },
      root: function () { return body; },
      show: function () { return body; },
      shown: function () { return 0; }
    };
    return body;
  }

  /*
   * The page with its JavaScript, when the reader asked for it from the menu
   * (js=1 on the URL, off unless asked, and only for this file). The file is
   * framed whole in a sandboxed srcdoc copy: allow-scripts and nothing else,
   * so it runs in an opaque origin that cannot reach this page, the app's
   * channel or the document beside it, cannot navigate the viewer or open
   * popups, and its own policy below refuses it the network, other frames
   * and forms. Inline script and handlers run; a script the file names by
   * address, beside it or on a website, does not load. Find in page does
   * not search inside the frame.
   */
  /* Sibling resources only (row 33): the app's own host path /beside, which
     DocumentServer answers solely beside this file and solely in JS mode.
     No other host is named, so the network stays refused. */
  var BESIDE = "https://appassets.androidplatform.net/beside";
  var JS_CSP = "default-src 'none'; script-src 'unsafe-inline' 'unsafe-eval' data: blob: " +
    BESIDE + "; style-src 'unsafe-inline' data: " + BESIDE + "; img-src data: blob: " +
    BESIDE + "; font-src data: blob: " + BESIDE + "; media-src data: blob: " + BESIDE +
    "; connect-src 'none'; frame-src 'none'; object-src 'none'; " +
    "form-action 'none'; base-uri 'none'; worker-src blob:";

  function besideUrl(address) {
    return BESIDE + "?resource=1&path=" + encodeURIComponent(address);
  }

  /* Point every sibling resource at /beside. Only resource-bearing tags and
     attributes: a link to another page keeps its address (the frame cannot
     navigate to it, as before), and text that merely looks like markup in a
     script or a comment is left alone by matching whole tags. Quoted and
     unquoted values, srcset candidates, poster, and url() in style elements
     and style attributes are all covered; anything vwBesideTheFile refuses
     (web, absolute, data:, fragment) is left as written for the policy. */
  function pointSiblings(source) {
    function attr(tag, name, rewrite) {
      var re = new RegExp("(\\b" + name + "\\s*=\\s*)(\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", "i");
      return tag.replace(re, function (all, before, _q, dq, sq, bare) {
        var value = dq !== undefined ? dq : sq !== undefined ? sq : bare;
        var quote = dq !== undefined ? '"' : sq !== undefined ? "'" : "";
        return before + quote + rewrite(value) + quote;
      });
    }
    function one(value) {
      var v = value.trim();
      return vwBesideTheFile(v) ? besideUrl(v) : value;
    }
    function srcset(value) {
      if (/data:/i.test(value)) return value;
      return value.split(",").map(function (candidate) {
        var parts = candidate.trim().split(/\s+/);
        if (parts[0] && vwBesideTheFile(parts[0])) parts[0] = besideUrl(parts[0]);
        return parts.join(" ");
      }).join(", ");
    }
    function css(text) {
      return text.replace(/url\(\s*(?:"([^"]*)"|'([^']*)'|([^)]*))\s*\)/gi,
        function (all, dq, sq, bare) {
          var v = (dq !== undefined ? dq : sq !== undefined ? sq : bare).trim();
          return vwBesideTheFile(v) ? 'url("' + besideUrl(v) + '")' : all;
        }).replace(/@import\s+(?:"([^"]*)"|'([^']*)')/gi, function (all, dq, sq) {
          var v = dq !== undefined ? dq : sq;
          return vwBesideTheFile(v) ? '@import "' + besideUrl(v) + '"' : all;
        });
    }
    source = source.replace(/<style\b[^>]*>([\s\S]*?)<\/style\s*>/gi,
      function (all, body) {
        var open = all.indexOf(">") + 1;
        return all.slice(0, open) + css(body) + "</style>";
      });
    return source.replace(
      /<(script|link|img|source|video|audio|track|input|embed)\b[^>]*>/gi,
      function (tag) {
        tag = attr(tag, "src", one);
        tag = attr(tag, "href", one);
        tag = attr(tag, "poster", one);
        tag = attr(tag, "srcset", srcset);
        tag = attr(tag, "style", css);
        return tag;
      }
    ).replace(/<[a-z][^>]*\bstyle\s*=[^>]*>/gi, function (tag) {
      return attr(tag, "style", css);
    });
  }

  function drawWithJs(source) {
    source = pointSiblings(source);
    var meta = '<meta http-equiv="Content-Security-Policy" content="' + JS_CSP + '">';
    var framed = /<head[^>]*>/i.test(source)
      ? source.replace(/<head[^>]*>/i, function (head) { return head + meta; })
      : meta + source;
    var host = document.getElementById("content");
    var frame = document.createElement("iframe");
    frame.id = "vw-js-frame";
    frame.title = vwName;
    frame.setAttribute("sandbox", "allow-scripts");
    frame.srcdoc = framed;
    host.appendChild(frame);
    window.vwFindParts = {
      count: function () { return 1; },
      root: function () { return host; },
      show: function () { return host; },
      shown: function () { return 0; }
    };
    return host;
  }

  /* Row 32 tabs: Code is the coloured source, Preview the drawn page,
     Browser hands the file to the app's Open in browser action. */
  function setUpTabs(source) {
    if (vwParams.get("wrap") === "0") document.body.classList.add("vw-nowrap");
    var code = document.getElementById("vw-html-code");
    var content = document.getElementById("content");
    if (window.hljs && hljs.getLanguage("xml") && source.length <= 400000) {
      try {
        code.innerHTML = hljs.highlight(source, { language: "xml", ignoreIllegals: true }).value;
      } catch (e) { code.textContent = source; }
    } else {
      code.textContent = source;
    }
    var tabButtons = Array.from(document.querySelectorAll("#vw-html-tabs button"));
    tabButtons.forEach(function (button, index) {
      button.addEventListener("keydown", function (event) {
        var step = event.key === "ArrowRight" ? 1 : event.key === "ArrowLeft" ? -1 : 0;
        if (!step) return;
        event.preventDefault();
        var next = tabButtons[(index + step + tabButtons.length) % tabButtons.length];
        next.focus();
        next.click();
      });
      button.addEventListener("click", function () {
        var tab = button.getAttribute("data-tab");
        if (tab === "browser") {
          vwTellApp("browser");
          return;
        }
        document.querySelectorAll("#vw-html-tabs button").forEach(function (other) {
          other.setAttribute("aria-selected", other === button ? "true" : "false");
          other.tabIndex = other === button ? 0 : -1;
        });
        code.hidden = tab !== "code";
        content.hidden = tab !== "preview";
        window.scrollTo(0, 0);
      });
    });
  }

  read()
    .then(function (source) {
      setUpTabs(source);
      return vwParams.get("js") === "1" ? drawWithJs(source) : draw(source);
    })
    .then(function (body) {
      vwStatusDone();
      vwSpot.keep(function () { return body; });
    })
    .catch(function (e) { vwOpenFailed("Could not show this web page", String(e)); });
})();
