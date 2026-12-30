# Changelog

## Unreleased

- Excel and PowerPoint icons are the reference pages again everywhere: the green sheet-grid page and the orange slide-chart page, with no tiny .XLSX/PPTX band or extension text in the artwork; the grid and chart are enlarged to fill the page. ODS and ODP follow the same rule.
- The logo's tile is white under the 4 sheets everywhere, light and dark alike: launcher, splash, home, About, legacy icons and the README art. The dark tile is gone.
- Text/code view in dark theme: the line-number gutter no longer stays a white strip; it follows light, dark and AMOLED, with readable numbers. The editor gutter does the same.
- Settings gains a Developer section: the GitHub icon and Sudipto Kumar, tapping opens the author's GitHub page; no URL is shown.

## 1.4.1

- Check for updates in About: tap Check and Reader asks GitHub Releases for the latest version, shows short notes when one is newer, and Download APK opens the release asset in the browser so Android's installer asks first. This is the app's only network call and its only permission (internet); files stay offline and nothing is uploaded.

- Home header: no stray 3-dot overflow peeking beside the gear. New file now lives only in a folder's overflow; theme and gear are the only home header tools.

- PDF, Excel and PowerPoint icons replaced everywhere (folder, recents, search, About grid, welcome and filter tiles share the one format icon): the icon pack's red Acrobat PDF page, green X Excel page and orange P PowerPoint page on the white tile, with no tiny .XLSX/.PPTX label in the artwork. Word and Markdown keep their reference icons.
- About dialog: the huge empty gap after Show app icon is gone (the language row stretched vertically) and the format grid rows no longer stretch. The licence paragraph, Portfolio, Made by, Open-source licences, Report an issue, Follow on X and Buy me a coffee rows are removed from the app; licences stay in the repository (LICENSE, NOTICE, docs/licences.md).

- Home empty state: the "Open with > Reader" tip is gone from the first-run block and from the end of the home list. The supported-format icon grid now shows centred in the empty area above Add a folder, with no extra subtext.

- PDF icon redrawn as the reference red page with a white swirl loop and PDF label everywhere it appears (folder, recents, search, About grid, welcome and filter tiles all share the one format icon), and the About and folder screenshots re-shot at Version 1.4.0 with the real icons.

- Parity closing pass: search counts every match on a large file (no 10,000 ceiling), HTML sibling scripts, styles, images, fonts and media load beside the file in JavaScript mode, the editor colours by a TextMate-order tokenizer, TalkBack gets a real HTML tablist and document landmarks, Reader speaks read.me's eight languages plus Bangla in full, Markdown prints images and Mermaid diagrams whole to PDF, PDF zoom counts in point scale (100% is the page at its own size), and the PDF zoom and properties dialogs return after rotation. Dynamic colour and the hidden-by-default launcher stay Reader's own by design; see docs/PARITY.md.

- PDF reading now follows PDF Viewer row for row: Open document from inside the viewer, Continuous scroll and One page checkmarks in PDF Viewer's menu order, a tap on the page puts the title bar away and brings it back, the selection bar stands over the top with Copy all and Copy, Copy all copies every page's text with a blank line between pages, zoom steps PDF Viewer's presets from 20% to 1000% with a minus, percentage and plus row, a one-page swipe turns on PDF Viewer's own test and animation, the password prompt has Cancel, Properties shows every field in PDF Viewer's order with a dash where the file says nothing, a password-locked PDF prints as the file it is, there is no rubber-band overscroll, and debug builds gain Toggle text layer visibility and Crash WebView. The search bar and its query survive process death.

## 1.4.0

- read.me parity, second pass: new Markdown/text file creation, EDIT intent, folder new/updated marks with age and Mark all seen, Markdown-only folder tree, draft orphan recovery and save-copy choices, external-change overwrite and deleted-file dialogs, allow-editing by re-picking the same file, CRLF preservation, editor size tiers, and the full editor settings (open in edit mode, formatting bar, editor text size). Code view gains line numbers and a wrap toggle that is also a setting; Markdown gains the full emoji shortcode set, footnote tap sheet with back-links, [[note]] links, anchor jump offer, contents fold/unfold with collapse/expand all, fenced-code language labels, pinch-to-font-size, jump top/bottom, styled details and tap-to-zoom Mermaid. HTML gains Code/Preview/Browser tabs and sibling-resource serving in JavaScript mode. Search gains match case, copy all reads the whole file, themes gain AMOLED and theme-at-night, the three read.me font sets are bundled, full-screen reading, confirm before exit, update-age and rating prompts, and Settings gains open-source licences, report issue, X, portfolio and coffee links.
- Decks parity for presentations: the header shows the slide count (or "Some slide content could not be rendered") with Present, Export and Open; the bottom control bar steps slides with the count between the buttons, disabled at the ends, and zooms in 10% steps with the percent shown. Loading reads with a percent, decks over the 250 MB safety limit and packages past Decks' zip limits are refused with Decks' messages, slides and media load lazily, and the error card offers Choose another file. Export is Decks' sheet (format cards, 4-column slide chips, Select all / Clear selection, "N of M selected", progress bar mirroring the cover, sheet back with the result after Close, Back cancels), saving to Downloads/Decks/<Presentation>/<n>.png or .jpg and Downloads/Decks/<Presentation>.pdf at 960 points wide, on Android 9 and older too. Present and Export put the slide, scroll and zoom back as they were. A presentation tapped while Reader is open reopens in the same screen, and About gains the Portfolio link.

- Present is full screen now, as in Decks and PDF Viewer: the title bar and the phone's bars go, a deck turns landscape and a PDF to its page's way round, and the slide or page fits whole on black with no counter until Back stands Exit and the count up. A PDF page follows your finger as you swipe, fades as it goes, snaps back on a small pull, and the next page arrives from the side. Export captures the whole slide fitted the same way behind an opaque cover with a slim loading line and percent, so no slide flashes while it is captured, and its PDF text is selectable word by word, fitted to each visible word.
- The editor now matches read.me: dark top bar (read, search, contents, save, undo, redo, menu, close), file name row, line numbers beside monospace text, Search and Replace with match case and Replace All, and the B I T list checkbox link formatting bar above the keyboard with a More row (code, quote, table, strikethrough, divider, indent, outdent, HTML tag shortcuts), the same screen for TXT, Markdown, code, CSV and HTML. The formatting and list-continuation rules are copied from read.me with their GPL headers kept.
- About gains a supported-formats grid: twenty-four real format icons in four columns, PDF swirl first, no empty cell, plus a plain licence line. The welcome grid and the file-type filter now show the same real icons instead of letter badges, and the PDF icon's swirl is redrawn finer.
- Reader is now GPL-3.0-or-later, with the full licence in LICENSE, short credits in NOTICE, and Gander (MIT) and PilcrowMD (GPL-3.0-or-later) notices kept in docs/licences.md. The README tells the full story: Gander, read.me, Decks and PDF Viewer united in one viewer.

## 1.3.0

- New logo everywhere: the Universal Docs 4-sheet mark replaces the blue tile in the launcher (adaptive, round, legacy and monochrome), splash, home brand row, About, notification icon and README. White tile in light, dark tile in dark.
- Markdown: Mermaid diagrams render in the page, relative links open the linked note, and CSV gains a raw view. HTML preview gains a per-document JavaScript toggle, off by default.
- Bangla: main screens translated (values-bn), the rest falls back to English.
- Slides: export picks slides with checkboxes, PowerPoint shows a slide counter, and PPT/ODP decks export too, with resolution and quality choices.
- More formats open: RAR and 7z archives (stored and common methods), MOBI books, PSD and TIFF images, DWG preview, GLB 3D models, and tar with gz, bz2 or xz. Compressed RAR, full DWG, GLB textures, material colours and animation, DRM or HUFF/CDIC MOBI, JPEG/CCITT TIFF and PPMd or AES 7z are not supported yet and say so in the app.

## 1.1.0

- File lists use the icon pack Karn supplied: all 916 preview icons embedded, mapped by file type and folder name.
- More file types open: wider code, image, audio, video, sheet and archive extensions; unknown text opens as text, unknown binary shows a clean unsupported screen.
- Code and Markdown fences get syntax colours and a copy button; Markdown gains callouts, frontmatter, highlight marks and a contents list.
- Editor for text, Markdown, code, CSV and HTML: live colours, formatting and HTML shortcut bars, find and replace, undo and redo, save and save copy. Non-UTF-8 files are save-copy only.
- Present mode for PowerPoint and PDF with tap and swipe, First and Last page, Copy all text, Open in browser for HTML, Export slide as image.

## 1.0.2

- File lists show the default system icon for each file type instead of generic letter tiles.
- Universal opening: Reader is offered for every file type in Open with and the share sheet, Markdown included; unknown text opens as text.
- About is clean and short: version, description, Show app icon switch and Made by Sudipto Kumar. The Made by row is clickable with no link shown.

## 1.0.1

- New logo: white page on a blue tile, zoomed out so the whole tile sits inside the circle icon mask.
- Blue-led light and dark theme from the logo colours.
- Settings: Show app icon switch. Hidden Reader still opens files from Open with.
- Cleaner settings gear icon.

## 1.0.0

- First Reader release, based on Gander (MIT) by Arjun Maniyani.
- Decks design framework, blue document icon, light and dark theme.
- Offline viewer for documents, spreadsheets, slides, PDF, books, photos, video, audio, archives and more.
