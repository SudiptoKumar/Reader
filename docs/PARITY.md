# Reader 1.4.0 parity matrix

148 rows: Decks 52, PDF Viewer 34, read.me 62. GPL-3.0-or-later, as Karn
approved. No version goes to Karn until this is 100%; this file states the
exact counts and the exact blockers, and a row is only PASS with code and a
test or a named proof behind it.

## Counts after the integration of 2026-12-30

Merged into reader-1.4.0: read.me parity 9950282 (56 PASS, 6 PARTIAL,
0 MISSING of 62), Decks parity 28a9102 (52 of 52 claimed), PDF parity
d251e49 (rows claimed closed), then the closing pass below.

- Decks 52 rows: 52 PASS claimed by the branch, to be confirmed by the
  viewer tests and screenshots in this integration.
- PDF Viewer 34 rows: 32 PASS, 2 INTENTIONAL (below), 0 PARTIAL,
  0 MISSING, after point-scale zoom and dialog restore.
- read.me 62 rows: 62 PASS in code after the closing pass, with the
  device proofs named below still outstanding. Code PASS is not device
  PASS: TalkBack navigation, HTML sibling resources on a phone, and
  Markdown print-to-PDF with images and Mermaid have not been seen on
  Karn's phone, so 100% is NOT claimed until those proofs exist.

## Intentional deviations (Karn's Reader identity orders win)

- PDF row 31, dynamic colour: Reader keeps its own logo colours and home
  design on Karn's order. No Material You dynamic colour. Intentional,
  not a gap to close.
- PDF row 32, hidden launcher: Reader's icon is shown by default with a
  Show app icon switch in Settings (hide works, files still open, the way
  back is written in Settings), and Reader keeps its home library. Karn's
  home order wins over PDF Viewer's no-home, hidden-by-default model.
  Intentional, not a gap to close.

## The read.me 6 partials, closed in code

1. Large-file search ceiling: find.js counted at most 10,000 matches.
   Matches are now packed one number each and every match is counted;
   only painting is windowed. The editor likewise counts every match and
   paints a window around the current one.
2. HTML sibling resources: the CSP was verified (the srcdoc frame inherits
   the outer policy, whose 'self' is the app host, and the inner policy
   names only the /beside path), and the rewriting was fixed: resource
   tags only (a link to another page is no longer rewritten), quoted and
   unquoted values, srcset, poster, CSS url() and @import in style
   elements and attributes. Device proof outstanding.
3. Editor colours: a TextMate-order tokenizer (EditorColours) replaces
   the regex painting: comments and strings own their text, per-kind
   rules for Markdown, markup, CSS, data files and code, types,
   functions, properties, annotations, hex and exponent numbers. Unit
   tested.
4. TalkBack navigation: HTML tabs are a real tablist (roles, aria-controls,
   roving tabindex, arrow keys), document landmarks on the Markdown and
   HTML pages, diagram figures and SVGs labelled. Device TalkBack proof
   outstanding.
5. Locales: read.me's 8 (English, Deutsch, Español, Français, हिन्दी,
   Italiano, Українська, 中文简体) plus Bangla, each 275 of 275 strings
   and 9 of 9 plurals, in the language picker and locale config.
6. Markdown PDF: print rules fit images and Mermaid diagrams to the page
   unsplit with colours kept, hide the diagram bar and floating controls,
   and turn a dark-screen diagram over for paper. Print proof
   outstanding.

## PDF closing rows

- Zoom semantics: 100% is now the page at its point size (1pt = 1/72in =
  96/72 CSS px), as PDF Viewer counts. The fitted width a document opens
  at reports its point-scale percentage; presets, typed zoom and the
  readout all speak point scale.
- Dialog restore: the zoom, custom-zoom (with typed text) and properties
  dialogs return after rotation or process reclaim. The password dialog
  is never saved; the page asks again when it reloads locked.
