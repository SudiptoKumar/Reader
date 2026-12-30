var content = document.getElementById("content");
/* Prose reads the way most of its letters do, decided once, from the first page that has any,
   so showing more never turns the file round. Code, data, subtitles and playlists stay left to
   right, which their layout depends on. */
var findsDirection = ["", "txt", "log", "nfo"].indexOf(vwExt) >= 0;
// An engine below Chromium 64 can't tell scripts apart, so there the first letter decides.
if (findsDirection && vwMostlyRightToLeft("a") === null) {
  content.dir = "auto";
  findsDirection = false;
}
var more = document.getElementById("more");
/* Rows 27/28/50/51/54: settings arrive on the URL from the app. */
if (vwParams.get("wrap") === "0") document.body.classList.add("vw-nowrap");
if (vwParams.get("amoled") === "1") document.body.classList.add("vw-amoled");
var vwFontSet = vwParams.get("font");
if (vwFontSet === "book" || vwFontSet === "modern") {
  document.body.classList.add("vw-font-" + vwFontSet);
}
var gutter = document.getElementById("gutter");
var lineCount = 0;
function showLines() {
  if (!gutter || vwParams.get("lines") === "0") return;
  gutter.hidden = false;
  var out = "";
  for (var i = 1; i <= lineCount; i++) out += i + "\n";
  gutter.textContent = out;
}
var moreNote = document.getElementById("moreNote");
var moreBtn = document.getElementById("moreBtn");
var doc = null;
var shown = 0;
var firstPage = true;
/* Letters drawn so far, which a place to reopen at may lie beyond */
var drawn = 0;

/* Append rather than reassign textContent: the whole document would otherwise
   be reserialised on every page. */
function showPage() {
  moreBtn.disabled = true;
  return doc.next().then(function (page) {
    var text = page.text;

    /* A .json file is more often than not written with no spacing at all, and
       arrives as one unbroken line. Lay it out, but only when it opens, and
       only up to the size worth drawing: a file that fits VW_JSON_MAX arrived
       whole, while a later page can be small enough to parse on its own and
       would leave the reader a document half laid out and half not. Anything
       that does not parse is shown as it is. */
    if (firstPage && text.length <= VW_JSON_MAX && vwExt === "json") {
      var laid = vwFormatJson(text);
      if (laid !== null) text = laid;
    }
    firstPage = false;

    if (findsDirection) {
      // A sample tells as well as the whole page, which can run to megabytes
      var rtl = vwMostlyRightToLeft(text.slice(0, VW_DIRECTION_SAMPLE));
      if (rtl !== null) {
        content.dir = rtl ? "rtl" : "ltr";
        findsDirection = false;
      }
    }

    if ((vwExt === "csv" || vwExt === "tsv") && text.length <= 400000) {
      /* Row 31: raw CSV/TSV coloured: quoted fields green, delimiters dim. */
      var span2 = document.createElement("span");
      var delim = vwExt === "tsv" ? "\t" : ",";
      span2.innerHTML = text
        .replace(/&/g, "&amp;").replace(/</g, "&lt;")
        .replace(/"([^"\n]*)"/g, '<span class="hljs-string">"$1"</span>')
        .split(delim).join('<span class="hljs-comment">' + delim + "</span>");
      content.appendChild(span2);
    } else if (true) {
    var lang = VW_CODE_LANG[vwExt];
    if (lang && window.hljs && hljs.getLanguage(lang) && text.length <= 400000) {
      var span = document.createElement("span");
      try { span.innerHTML = hljs.highlight(text, { language: lang, ignoreIllegals: true }).value; }
      catch (e) { span.textContent = text; }
      content.appendChild(span);
    } else {
      content.appendChild(document.createTextNode(text));
    }
    }
    drawn += text.length;
    lineCount += (text.match(/\n/g) || []).length + (drawn === text.length ? 1 : 0);
    showLines();
    shown += page.bytes;
    if (page.done) {
      more.hidden = true;
    } else {
      moreNote.textContent = "Showing the first " + vwFormatSize(shown) + " of this file.";
      more.hidden = false;
      moreBtn.disabled = false;
    }
  });
}

/* Row 30: search covers the whole file, drawing the rest (to a 25M-char
   ceiling a phone can hold) before find.js counts again. Copy all already
   reads the whole file in the app. */
window.vwSearchWhole = function () {
  if (!doc || more.hidden || drawn > 25000000) return Promise.resolve();
  return showPage().then(function () { return window.vwSearchWhole(); });
};

moreBtn.addEventListener("click", function () {
  showPage().catch(function (e) { vwError("Could not read the rest of this file", String(e), true); });
});

/* Draws more of the file until [past] letters of it are on the page, or all of it is */
function drawTo(past) {
  if (drawn >= past || more.hidden) return Promise.resolve();
  return showPage().then(function () { return drawTo(past); });
}

vwOpenText()
  .then(function (d) {
    doc = d;
    return showPage();
  })
  .then(function () {
    vwStatusDone();
    vwSpot.keep(function () { return content; }, {
      reach: drawTo,
      whole: function () { return more.hidden; }
    });
  })
  .catch(function (e) { vwOpenFailed("Could not read this file", String(e)); });

/* Code files get syntax colours (highlight.js, BSD-3-Clause), by extension.
   Plain text, logs and subtitles stay plain, as read.me keeps them readable. */
/* Row 26: grammars highlight.js's common bundle lacks, registered in its
   own shape so Dart, Scala, Groovy, Haskell, Erlang, Elixir and Clojure
   colour as themselves instead of a neighbour. */
if (window.hljs && hljs.registerLanguage) {
  var vwGrammar = function (keywords, lineComment) {
    return function () {
      return {
        keywords: keywords,
        contains: [
          hljs.HASH_COMMENT_MODE,
          hljs.QUOTE_STRING_MODE,
          hljs.NUMBER_MODE,
          { className: "comment", begin: lineComment, end: "$" }
        ]
      };
    };
  };
  var extra = {
    dart: "class extends implements mixin enum abstract final const void int double bool String var dynamic async await yield return if else for while switch case break continue new this super import export library part show hide",
    scala: "class object trait extends with type val var def lazy implicit override private protected sealed abstract final case match if else for while yield return import package new this super throw try catch finally",
    groovy: "class interface trait extends implements def var final static void int long double boolean char byte short float if else for while switch case break continue return new this super import package in as instanceof throw try catch finally",
    haskell: "module import qualified as hiding data type newtype class instance where let in case of if then else do return deriving infix infixl infixr foreign",
    erlang: "module export import record define ifdef endif case of when if receive after begin end try catch throw fun and or xor not div rem band bor bxor bsl bsr",
    elixir: "defmodule def defp defmodule alias import require use case cond if unless when do end fn receive after rescue catch throw raise in and or not nil true false",
    clojure: "def defn defmacro let fn if do loop recur quote var throw try catch finally new set monitor-enter monitor-exit ns in-ns refer require import"
  };
  Object.keys(extra).forEach(function (name) {
    if (!hljs.getLanguage(name)) {
      hljs.registerLanguage(name, vwGrammar(extra[name],
        name === "haskell" ? "--" : name === "clojure" ? ";" :
        name === "erlang" || name === "elixir" ? "%|#" : "//"));
    }
  });
}
var VW_CODE_LANG = {
  kt: "kotlin", kts: "kotlin", java: "java", py: "python", pyw: "python",
  js: "javascript", mjs: "javascript", cjs: "javascript", jsx: "javascript",
  ts: "typescript", tsx: "typescript", css: "css", scss: "scss", less: "less",
  html: "xml", htm: "xml", xhtml: "xml", xml: "xml", svg: "xml", vue: "xml",
  json: "json", jsonc: "json", yaml: "yaml", yml: "yaml", toml: "ini",
  ini: "ini", cfg: "ini", conf: "ini", properties: "ini", editorconfig: "ini",
  sh: "bash", bash: "bash", zsh: "bash", fish: "bash", ps1: "bash",
  c: "c", h: "c", cpp: "cpp", cc: "cpp", cxx: "cpp", hpp: "cpp", hh: "cpp",
  cs: "csharp", rs: "rust", go: "go", rb: "ruby", gemspec: "ruby",
  rake: "ruby", php: "php", sql: "sql", swift: "swift", dart: "dart",
  lua: "lua", pl: "perl", pm: "perl", scala: "scala", hs: "haskell", erl: "erlang", ex: "elixir", exs: "elixir", clj: "clojure", cljs: "clojure",
  r: "r", jl: "python", gradle: "java", groovy: "groovy", cmake: "ini",
  diff: "diff", patch: "diff", md: "markdown", markdown: "markdown",
  dockerfile: "bash", makefile: "makefile", mk: "makefile",
  m: "objectivec", mm: "objectivec", vb: "vbnet", bas: "vbnet",
  graphql: "graphql", gql: "graphql", wat: "wasm", env: "bash",
  gitignore: "bash", csv: "plaintext", tsv: "plaintext"
};
