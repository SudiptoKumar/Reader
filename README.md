<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="icon/reader-logo-dark.png" />
    <img src="icon/reader-logo-light.png" width="120" alt="Reader logo" />
  </picture>
</p>

<h1 align="center">Reader</h1>

<p align="center"><strong>Open a document. Private, offline, small.</strong></p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/Kotlin-native-7F52FF" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Offline-no%20internet%20permission-185ABD" alt="Offline" />
  <img src="https://img.shields.io/badge/License-MIT-blue" alt="MIT" />
</p>

Reader opens your files on your phone. Nothing is uploaded. The app has no internet permission, no account, no ads and no tracking.

## Screenshots

Layout previews of the app screens. Real phone screenshots replace these after device testing.

| Home, dark | Home, light | Settings |
| --- | --- | --- |
| <img src="screenshots/phone-home.png" width="240" alt="Reader home, dark theme" /> | <img src="screenshots/phone-home-light.png" width="240" alt="Reader home, light theme" /> | <img src="screenshots/phone-settings.png" width="240" alt="Reader settings with Show app icon" /> |

| Word | Excel | Files |

| --- | --- | --- |
| <img src="screenshots/phone-word.png" width="240" alt="Word document" /> | <img src="screenshots/phone-excel.png" width="240" alt="Excel spreadsheet" /> | <img src="screenshots/phone-files.png" width="240" alt="Folder list with file type icons" /> |

## Features

- Word DOCX and DOC, Excel XLSX and XLS with sheet tabs, PowerPoint PPTX
- PDF, ODT, ODS, RTF, EPUB, Markdown, text and code files
- Photos, video, audio, ZIP, RAR, 7z and TAR archives, STL and GLB models, DXF drawings and DWG previews
- MOBI and AZW books, PSD and TIFF pictures
- Open With from any file manager, plus a built-in file picker
- Recently opened files and granted folders, kept on the device
- Find in document, pinch zoom, night mode, resume where you left off
- Light and dark theme in the Decks design framework, led by the logo blue
- Universal Docs 4-sheet logo everywhere: launcher, splash, home, About and notifications, white tile in light and dark tile in dark
- Optional hidden app icon: turn off Show app icon in Settings and files still open with Reader
- File type icons from a bundled icon pack in folders, recents, search and archives
- Edit text, Markdown, code, CSV and HTML with live colours, formatting bars, find and replace, undo and redo
- Markdown contents list, callouts, footnotes and code copy buttons
- Code files with syntax colours
- Present mode for PowerPoint and PDF: one slide or page at a time, tap or swipe
- Export the current slide as a PNG image, copy all text, first and last page
- Open HTML in your browser from the menu

## How it works

You pick a file, or tap it in your file manager and choose Reader. Android hands Reader only that file. Documents render offline in a locked-down viewer inside the app. Reader never asks for storage permission and cannot phone home, because it does not hold the internet permission.

## Privacy and safety

- Zero permissions requested
- No internet permission, no analytics, no accounts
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
- `icon` - Reader logo (light, dark, transparent and full-bleed, PNG and SVG)

## Credits

Reader is based on [Gander](https://github.com/mokshablr/gander) by Arjun Maniyani, used under the MIT licence. The original copyright and licence notices are kept in this repository: see [LICENSE](LICENSE) and [docs/licences.md](docs/licences.md) for the bundled viewer libraries.

## Author

Sudipto Kumar - [GitHub](https://github.com/SudiptoKumar)
