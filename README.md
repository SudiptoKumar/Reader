<div align="center">

<img src="icon/reader.png" alt="Reader app icon" width="128" height="128">

# Reader

**Open Word and Excel files from your phone - offline, private, and small.**

Reader is a lightweight Android viewer for local office documents. Open DOCX, XLSX, CSV and more, read clean pages and sheets, search inside, and export PDF through Android print. Everything happens on your device: no account, no cloud upload, no internet permission.

<p>
  <a href="https://github.com/SudiptoKumar/Reader/releases"><strong>Download Reader for Android</strong></a>
  &nbsp;·&nbsp;
  <a href="https://github.com/SudiptoKumar/Reader/issues">Report a bug</a>
</p>

<img alt="License: MIT" src="https://img.shields.io/badge/License-MIT-B95230?style=for-the-badge">
<img alt="Platform: Android" src="https://img.shields.io/badge/Platform-Android-191B17?style=for-the-badge&logo=android&logoColor=white">
<img alt="Offline" src="https://img.shields.io/badge/Offline-No%20internet%20permission-191B17?style=for-the-badge">

</div>

---

## Screenshots

<table>
  <tr>
    <td align="center"><img src="screenshots/phone-home.png" alt="Reader home screen" width="100%"><br><sub>Home</sub></td>
    <td align="center"><img src="screenshots/phone-word.png" alt="Reader Word document view" width="100%"><br><sub>Word document</sub></td>
    <td align="center"><img src="screenshots/phone-excel.png" alt="Reader Excel sheet view" width="100%"><br><sub>Excel sheet</sub></td>
    <td align="center"><img src="screenshots/phone-home-light.png" alt="Reader home screen, light theme" width="100%"><br><sub>Home, light</sub></td>
  </tr>
</table>

<sub>Screenshots show the Reader interface with sample documents at phone width.</sub>

## Features

- **Word view** - DOCX pages with headings, bold, italic, underline, lists, tables and images.
- **Excel view** - XLSX sheet tabs, clean tables, sideways scroll for wide sheets.
- **More formats** - CSV, ODT, ODS and RTF open in the same app.
- **Old files honest** - DOC and XLS open as plain text view, with a clear note that layout may not match.
- **Open from anywhere** - pick a file in the app, or tap a Word or Excel file in your file manager and choose Reader.
- **Recent files** - reopen recent documents while Android saved permission remains valid.
- **Search inside** - find words in the open document with highlight and count.
- **Zoom** - pinch zoom plus - and + text size controls.
- **Light and dark themes** - switch from the top bar, choice is remembered.
- **Export PDF** - Export button sends the document to Android print, save as PDF from there.
- **Offline by design** - no internet permission in the manifest, documents are processed on-device.

## How it works

- Reader is a native Android Java app hosting a local WebView. Its interface reuses the same simple design framework as Decks: warm paper and ink, persimmon accent, square corners, brand row, one choose-file bar, recent list, viewer header and bottom zoom controls.
- The WebView loads only bundled HTML, CSS and JavaScript from app assets. No CDN, no online converter.
- Office parsers are own code in the bundled viewer: zip reading, DOCX and XLSX XML rendering, CSV, ODT, ODS and RTF handling.
- Android Storage Access Framework provides access to the file you select. A temporary cache copy is used for rendering.
- Document content is escaped before display, external navigation is blocked, and a strict content security policy runs in the viewer.

## Privacy and safety

- Files are never uploaded. The app has no internet permission.
- No account, no analytics, no ads.
- Recent history stores only file names, references and times in app-private preferences.
- Files over 25 MB are refused with a clear message.

## Limitations

- Rendering is a clean reading view, not a full Microsoft Office clone. Complex layouts, animations, macros and embedded objects may differ.
- Password protected files cannot open.
- Excel shows values, not live formulas. Charts are not rendered in this version.
- Very large sheets show the first 2000 rows.

## Tech stack

- Android Java, min SDK 26, target SDK 36
- Android WebView with bundled HTML, CSS and JavaScript viewer
- Own office parsers, no third-party viewer library
- Gradle with Android Gradle Plugin, GitHub Actions for builds

## Build from source

Requirements: JDK 17 and Android SDK Platform 36.

```bash
git clone https://github.com/SudiptoKumar/Reader.git
cd Reader
bash gradlew :app:assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`. Release builds are signed with the project permanent key, restored in GitHub Actions from repository secrets. Keep your own keystore private, never commit it.

## Project structure

- `app/src/main/java/io/github/sudiptokumar/reader/` - Android activity and native bridge
- `app/src/main/assets/viewer/` - viewer interface and office parsers
- `app/src/main/res/` - Android resources and launcher icons
- `icon/` - Reader logo artwork and variants
- `screenshots/` - interface screenshots used in this README

## Family

Reader sits beside Decks for PowerPoint, PDF Viewer for PDF, and read.me for Markdown and code. One small offline app per file family, no heavy all-in-one suite.

## Author

**Sudipto Kumar**

- GitHub: [github.com/SudiptoKumar](https://github.com/SudiptoKumar)
- Portfolio: [sudiptokumar.vercel.app](https://sudiptokumar.vercel.app)

---

Reader - your documents, on your device, ready to read.
