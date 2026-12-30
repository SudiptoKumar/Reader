<p align="center">
  <img src="icon/reader-logo-light.png" width="120" alt="Reader logo" />
</p>

<h1 align="center">Reader</h1>

<p align="center"><strong>Open a document. Private, offline, small.</strong></p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/Kotlin-native-7F52FF" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Offline-files%20stay%20on%20device-185ABD" alt="Offline" />
  <img src="https://img.shields.io/badge/License-GPL--3.0--or--later-blue" alt="GPL-3.0-or-later" />
</p>

Reader opens your files on your phone. Nothing is uploaded. No account, no ads and no tracking. Internet is used only when you tap Check for updates.

Reader is one viewer with a family story. It began as [Gander](https://github.com/mokshablr/gander) by Arjun Maniyani, whose offline document engine still powers it. Onto that base came the Markdown, text, code, CSV and HTML reading and editing of read.me, Sudipto Kumar's fork of [PilcrowMD](https://github.com/pilcrowmd/pilcrow) by pleree, plus the slide presenting of Decks and the PDF reading of PDF Viewer, Karn's own apps. Four readers, one app: every file opens here, privately, on the device.

Reader is free and open source under GPL-3.0-or-later, the same freedom PilcrowMD gave its readers, passed on with the source. Gander's MIT notice stays intact, as it should. See [LICENSE](LICENSE), [NOTICE](NOTICE) and [docs/licences.md](docs/licences.md).

## Screenshots

Layout previews of the app screens. Real phone screenshots replace these after device testing.

| Home, dark | Home, light | Settings |
| --- | --- | --- |
| <img src="screenshots/phone-home.png" width="240" alt="Reader home, dark theme" /> | <img src="screenshots/phone-home-light.png" width="240" alt="Reader home, light theme" /> | <img src="screenshots/phone-settings.png" width="240" alt="Reader settings with Show app icon" /> |

| Word | Excel | Files |
| --- | --- | --- |
| <img src="screenshots/phone-word.png" width="240" alt="Word document" /> | <img src="screenshots/phone-excel.png" width="240" alt="Excel spreadsheet" /> | <img src="screenshots/phone-files.png" width="240" alt="Folder list with file type icons" /> |

| PDF Present swipe | Export progress | Deck Present |
| --- | --- | --- |
| <img src="screenshots/phone-pdf-present-swipe.png" width="240" alt="PDF page following the finger in Present" /> | <img src="screenshots/phone-export-progress.png" width="240" alt="Export cover with loading line and percent" /> | <img src="screenshots/phone-ppt-present.png" width="240" alt="Slide fitted whole in Present" /> |

| Editor, light | Editor, dark | About: supported formats |
| --- | --- | --- |
| <img src="screenshots/editor-light.png" width="240" alt="Reader editor, light theme, with formatting bar" /> | <img src="screenshots/editor-dark.png" width="240" alt="Reader editor, dark theme, with formatting bar" /> | <img src="screenshots/phone-about.png" width="240" alt="About Reader with the supported formats icon grid, PDF first" /> |

| Home: format icons |  |  |
| --- | --- | --- |
| <img src="screenshots/phone-home-icons.png" width="240" alt="Reader home welcome grid with real format icons" /> |  |  |

## Features

- Word DOCX and DOC, Excel XLSX and XLS with sheet tabs, PowerPoint PPTX
- PDF, ODT, ODS, RTF, EPUB, Markdown, text and code files
- Photos, video, audio, ZIP, RAR, 7z and TAR archives, STL and GLB models, DXF drawings and DWG previews
- MOBI and AZW books, PSD and TIFF pictures
- Open With from any file manager, plus a built-in file picker
- Recently opened files and granted folders, kept on the device
- Find in document, pinch zoom, night mode, resume where you left off
- Light and dark theme in the Decks design framework, led by the logo blue
- Universal Docs 4-sheet logo everywhere: launcher, splash, home, About and notifications, white tile under the sheets in light and dark alike
- Optional hidden app icon: turn off Show app icon in Settings and files still open with Reader
- File type icons from a bundled icon pack in folders, recents, search and archives
- Edit text, Markdown, code, CSV and HTML in the read.me editor design: dark top bar, line numbers, live colours, B I T list checkbox link formatting bar with a More row (code, quote, table, strikethrough, divider, indent, outdent, HTML tags), Search and Replace with match case, contents jump, undo and redo
- Markdown contents list, callouts, footnotes and code copy buttons
- Code files with syntax colours
- Present mode for PowerPoint and PDF: one slide or page at a time, tap or swipe; a PDF page follows your finger and settles back on a small pull
- PDF reading as in PDF Viewer: continuous or one page, tap to hide the title bar, selection Copy and Copy all, zoom presets from 20% to 1000%, rotate, outline, document properties, Open document from inside the viewer, and no rubber-band overscroll
- Export picked slides as PNG or JPG images or one PDF with selectable text, behind an opaque cover with a loading line and percent, so no slide flashes while it is captured
- Open HTML in your browser from the menu
- About shows every supported format as its real file icon in one grid, PDF first
- English and Bangla interface
- Check for updates in About: asks GitHub Releases and offers a direct APK download when a newer release is published
- Settings Developer row links to Sudipto Kumar on GitHub

## How it works

You pick a file, or tap it in your file manager and choose Reader. Android hands Reader only that file. Documents render offline in a locked-down viewer inside the app. Reader never asks for storage permission. Its one permission is internet, used only when you tap Check for updates in About, which asks GitHub for the latest release; your files stay offline and nothing is uploaded.

## Privacy and safety

- No storage permission, no analytics, no accounts
- Internet permission only for the tap-to-check GitHub update check; documents never leave the phone
- Files stay on your phone
- Document scripts never run

## Tech stack

- Kotlin Android app, minimum Android 8.0
- Sandboxed WebView document viewers with bundled open source libraries
- GitHub Actions build and unit tests

## Setup

Build with JDK 21 and the Android SDK (platform 36):

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

## Project structure

- `app/src/main/java` - Kotlin app code
- `app/src/main/assets/viewer` - offline document viewers
- `app/src/main/res` - Decks-framework theme, layouts and icon
- `screenshots` - phone screenshots
- `icon` - Reader logo (white tile, transparent and full-bleed, PNG and SVG)

## The story

- **Gander** by Arjun Maniyani (MIT) is the foundation: the offline document engine and much of the careful engineering.
- **read.me**, Sudipto Kumar's rebranded fork of **PilcrowMD** by pleree (GPL-3.0-or-later), brings the Markdown, text, code, CSV and HTML reading and editing.
- **Decks** and **PDF Viewer**, Karn's own apps, bring slide presenting and PDF reading.
- Reader unites all four in one viewer, so one app opens the document, the sheet, the slides, the book, the photo and the archive, with nothing uploaded.

## Licence

Reader is free and open source software under the GNU General Public License, version 3 or (at your option) any later version (GPL-3.0-or-later). You may use, study, share and improve it, and the same freedom passes on to everyone who receives it.

- Full licence text: [LICENSE](LICENSE)
- Short credits for Gander, PilcrowMD, Decks, PDF Viewer and the bundled libraries: [NOTICE](NOTICE)
- Every bundled library notice in full: [docs/licences.md](docs/licences.md)
- Contributions are welcome under the same licence: [CONTRIBUTING.md](CONTRIBUTING.md)

## Author

Sudipto Kumar - [GitHub](https://github.com/SudiptoKumar)
